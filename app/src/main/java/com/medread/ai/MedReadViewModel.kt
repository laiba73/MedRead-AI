package com.medread.ai

import android.app.Application
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageProxy
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.medread.ai.core.ExpiryDate
import com.medread.ai.core.FrameQuality
import com.medread.ai.core.FrameQualityAnalyzer
import com.medread.ai.core.MedicineParser
import com.medread.ai.core.ResultMessages
import com.medread.ai.core.ScanAccumulator
import com.medread.ai.core.ScanDecision
import com.medread.ai.core.ScanState
import com.medread.ai.core.ScanStateMachine
import com.medread.ai.core.SpokenResult
import com.medread.ai.core.TapAction
import com.medread.ai.core.VoiceCommand
import com.medread.ai.core.VoiceSetupMessages
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Small bridge the camera preview installs so the ViewModel can control the torch without owning CameraX. */
fun interface TorchController {
    fun setTorch(enabled: Boolean, onResult: (Boolean) -> Unit)
}

enum class StatusTone { NORMAL, URGENT }

data class UiState(
    val scanState: ScanState = ScanState.IDLE,
    val statusText: String = ResultMessages.READY,
    val statusTone: StatusTone = StatusTone.NORMAL,
    val torchOn: Boolean = false,
    val cameraReady: Boolean = false,
    val microphonePermissionGranted: Boolean = false,
    val microphoneDenied: Boolean = false,
    val ttsSetupMissing: Boolean = false,
    val speechSetupMissing: Boolean = false,
    val voiceListening: Boolean = false,
)

/**
 * Owns the scan state machine, OCR pipeline, speech output and offline voice-command loop.
 *
 * Camera frames arrive on a CameraX analyzer thread; everything that changes UI state, TTS or the state
 * machine is marshalled to the main thread. A monotonically increasing scan session id makes sure late OCR
 * results from a stopped or timed-out scan can never be spoken.
 */
class MedReadViewModel(application: Application) : AndroidViewModel(application) {
    private val parser = MedicineParser()
    private val stateMachine = ScanStateMachine()
    private val accumulator = ScanAccumulator(parser)
    private val textRecognizer: TextRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private val speech = SpeechController(application, viewModelScope, object : SpeechController.Listener {
        override fun onOfflineTtsAvailabilityChanged(available: Boolean) {
            _uiState.update { it.copy(ttsSetupMissing = !available) }
        }

        override fun onCompletingSpeechFinished(utteranceId: String) {
            onSpeechFinished()
        }
    })

    private val voice = VoiceCommandController(application, viewModelScope, object : VoiceCommandController.Listener {
        override fun onVoiceCommand(command: VoiceCommand) {
            handleVoiceCommand(command)
        }

        override fun onListeningChanged(listening: Boolean) {
            _uiState.update { it.copy(voiceListening = listening) }
        }

        override fun onSpeechSetupUnavailable() {
            handleSpeechSetupUnavailable()
        }

        override fun onMicrophonePermissionLost() {
            lastKnownMicPermission = false
            _uiState.update {
                it.copy(
                    microphonePermissionGranted = false,
                    microphoneDenied = true,
                    speechSetupMissing = false,
                    voiceListening = false,
                )
            }
            pendingSpeechSetupAnnouncement = false
        }
    })

    private val scanLock = Any()
    private var sessionCounter = 0L
    private var activeSessionId = 0L
    private var scanningActive = false // guarded by scanLock
    private var qualityEpoch = 0L // guarded by scanLock; bumped whenever a frame is rejected
    private val ocrInFlight = AtomicBoolean(false)
    private var scanJob: Job? = null

    private var pendingSpeechSetupAnnouncement = false
    private var lastResultMessage: String? = null
    private var lastResultTone: StatusTone = StatusTone.NORMAL
    private var torchController: TorchController? = null
    private var appInForeground = false
    private var lastKnownMicPermission: Boolean? = null

    private val vibrator: Vibrator? = getApplication<Application>().let { app ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            app.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            app.getSystemService(Vibrator::class.java)
        }
    }

    init {
        speech.start(announceSetupIfMissing = true)
    }
    // ------------------------------------------------------------------ lifecycle, permissions, camera bridge

    fun onAppForeground(foreground: Boolean) {
        appInForeground = foreground
        voice.setForeground(foreground)
        if (foreground) {
            speech.refreshOfflineVoice(announceIfMissing = false)
            if (_uiState.value.microphonePermissionGranted) retrySpeechRecognition()
        } else {
            stopActiveWork()
        }
    }

    fun onMicrophonePermissionChanged(granted: Boolean) {
        if (lastKnownMicPermission == granted) return
        lastKnownMicPermission = granted
        voice.setMicrophonePermission(granted)
        if (!granted) {
            pendingSpeechSetupAnnouncement = false
            _uiState.update {
                it.copy(
                    microphonePermissionGranted = false,
                    microphoneDenied = true,
                    speechSetupMissing = false,
                    voiceListening = false,
                )
            }
            return
        }
        _uiState.update {
            it.copy(
                microphonePermissionGranted = true,
                microphoneDenied = false,
                speechSetupMissing = false,
                voiceListening = false,
            )
        }
        if (appInForeground) retrySpeechRecognition()
    }

    /** Retry button for the offline-voice notice: re-checks TTS voices and restarts speech recognition. */
    fun retryVoiceSetup() {
        if (!speech.isReady) {
            speech.retryInitialize()
        } else {
            speech.refreshOfflineVoice(announceIfMissing = true)
        }
        if (_uiState.value.microphonePermissionGranted && appInForeground) {
            retrySpeechRecognition()
        }
    }

    private fun retrySpeechRecognition() {
        if (!appInForeground || !_uiState.value.microphonePermissionGranted) return
        pendingSpeechSetupAnnouncement = false
        _uiState.update { it.copy(speechSetupMissing = false, voiceListening = false) }
        voice.setForeground(true)
        voice.setMicrophonePermission(true)
        voice.resetAndStart()
    }

    private fun handleSpeechSetupUnavailable() {
        val wasMissing = _uiState.value.speechSetupMissing
        _uiState.update { it.copy(speechSetupMissing = true, voiceListening = false) }
        if (!wasMissing) {
            pendingSpeechSetupAnnouncement = true
            announceSpeechSetupInstructionsIfIdle()
        }
    }

    private fun announceSpeechSetupInstructionsIfIdle() {
        if (!pendingSpeechSetupAnnouncement) return
        if (stateMachine.state != ScanState.IDLE) return
        if (!appInForeground) return
        pendingSpeechSetupAnnouncement = false
        speech.speakTransient(VoiceSetupMessages.SPEECH_MISSING)
    }

    fun onCameraBound(controller: TorchController) {
        torchController = controller
        _uiState.update { it.copy(cameraReady = true) }
    }

    fun onCameraUnbound() {
        torchController = null
        _uiState.update { it.copy(cameraReady = false, torchOn = false) }
    }

    fun onCameraUnavailable() {
        torchController = null
        _uiState.update {
            it.copy(
                cameraReady = false,
                torchOn = false,
                statusText = CAMERA_UNAVAILABLE,
                statusTone = StatusTone.NORMAL,
            )
        }
        if (stateMachine.state == ScanState.IDLE && appInForeground) {
            speech.speakTransient(CAMERA_UNAVAILABLE)
        }
    }

    // ------------------------------------------------------------------ vibration

    private fun vibrateScan() {
        vibrate(longArrayOf(0L, 45L), null)
    }

    private fun vibrateUrgent() {
        vibrate(
            longArrayOf(0L, 450L, 180L, 450L, 180L, 700L),
            intArrayOf(0, 255, 0, 255, 0, 255),
        )
    }

    private fun vibrate(pattern: LongArray, amplitudes: IntArray?) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = if (amplitudes != null) {
                    VibrationEffect.createWaveform(pattern, amplitudes, -1)
                } else {
                    VibrationEffect.createWaveform(pattern, -1)
                }
                v.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(pattern, -1)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Vibration failed", e)
        }
    }
    // ------------------------------------------------------------------ touch and voice triggers

    /** Tap anywhere on the camera preview: start a scan, cancel a scan, or silence speech immediately. */
    fun onPreviewTap() {
        when (stateMachine.onTap()) {
            TapAction.START_SCAN -> beginScanAfterTransition()
            TapAction.CANCEL_SCAN, TapAction.STOP_SPEECH -> stopByUser()
        }
    }

    fun onScanButton() {
        if (stateMachine.state != ScanState.IDLE) return
        if (stateMachine.requestScan()) beginScanAfterTransition()
    }

    fun onRepeatButton() {
        repeatLastResult()
    }

    fun onTorchButton() {
        requestTorch(!_uiState.value.torchOn)
    }

    private fun handleVoiceCommand(command: VoiceCommand) {
        when (command) {
            VoiceCommand.SCAN -> onScanButton()
            VoiceCommand.REPEAT -> onRepeatButton()
            VoiceCommand.TORCH_ON -> requestTorch(true)
            VoiceCommand.TORCH_OFF -> requestTorch(false)
            VoiceCommand.STOP -> stopByUser()
        }
    }

    // ------------------------------------------------------------------ scan lifecycle

    /** Called after the state machine has already transitioned IDLE -> SCANNING. */
    private fun beginScanAfterTransition() {
        val session: Long
        synchronized(scanLock) {
            accumulator.reset()
            qualityEpoch = 0L
            sessionCounter += 1L
            activeSessionId = sessionCounter
            scanningActive = true
            session = activeSessionId
        }
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            delay(SCAN_TIMEOUT_MS)
            onScanTimeout(session)
        }
        speech.interrupt()
        _uiState.update {
            it.copy(
                scanState = stateMachine.state,
                statusText = ResultMessages.SCANNING_STATUS,
                statusTone = StatusTone.NORMAL,
            )
        }
        vibrateScan()
        speech.speakTransient(ResultMessages.SCANNING)
    }

    private fun onScanTimeout(session: Long) {
        val stillActive = synchronized(scanLock) { scanningActive && activeSessionId == session }
        if (!stillActive) return
        finishScanWith(ResultMessages.unsafe())
    }

    private fun finishScanWith(spoken: SpokenResult) {
        scanJob?.cancel()
        scanJob = null
        synchronized(scanLock) {
            activeSessionId = 0L
            scanningActive = false
            qualityEpoch = 0L
            accumulator.reset()
        }
        if (!stateMachine.requestResultSpeech()) return
        val tone = if (spoken.expired) StatusTone.URGENT else StatusTone.NORMAL
        lastResultMessage = spoken.text
        lastResultTone = tone
        _uiState.update {
            it.copy(scanState = stateMachine.state, statusText = spoken.text, statusTone = tone)
        }
        if (spoken.expired) vibrateUrgent()
        speech.speakCompleting(spoken.text)
    }

    private fun cancelScanSession() {
        scanJob?.cancel()
        scanJob = null
        synchronized(scanLock) {
            activeSessionId = 0L
            scanningActive = false
            qualityEpoch = 0L
            accumulator.reset()
        }
    }

    /** Stops any active scan or speech and returns the state machine to IDLE. */
    private fun stopActiveWork() {
        stateMachine.stop()
        cancelScanSession()
        speech.interrupt()
        pendingSpeechSetupAnnouncement = false
        _uiState.update {
            it.copy(
                scanState = stateMachine.state,
                statusText = ResultMessages.READY,
                statusTone = StatusTone.NORMAL,
                voiceListening = false,
            )
        }
    }

    /** User-requested Stop (voice) or tap during scanning/speaking. TTS is silenced immediately. */
    private fun stopByUser() {
        stopActiveWork()
        _uiState.update { it.copy(statusText = ResultMessages.STOPPED, statusTone = StatusTone.NORMAL) }
    }

    // ------------------------------------------------------------------ repeat and torch

    private fun repeatLastResult() {
        val message = lastResultMessage
        if (message == null) {
            // The summary is spoken without locking the state machine so a scan can still start immediately.
            if (stateMachine.state == ScanState.IDLE) {
                _uiState.update {
                    it.copy(statusText = ResultMessages.NO_RESULT_TO_REPEAT, statusTone = StatusTone.NORMAL)
                }
                speech.speakTransient(ResultMessages.NO_RESULT_TO_REPEAT)
            }
            return
        }
        if (!stateMachine.requestRepeatSpeech()) return
        val tone = lastResultTone
        _uiState.update { it.copy(scanState = stateMachine.state, statusText = message, statusTone = tone) }
        if (tone == StatusTone.URGENT) vibrateUrgent()
        speech.speakCompleting(message)
    }

    private fun requestTorch(desired: Boolean) {
        if (_uiState.value.torchOn == desired) return
        val controller = torchController
        if (controller == null) {
            announceTorchUnavailable()
            return
        }
        controller.setTorch(desired) { success -> runOnMain { onTorchResult(desired, success) } }
    }

    private fun onTorchResult(desired: Boolean, success: Boolean) {
        if (torchController == null) return // Camera was unbound while the torch request was in flight.
        if (success) {
            _uiState.update { it.copy(torchOn = desired) }
        } else {
            announceTorchUnavailable()
        }
    }

    private fun announceTorchUnavailable() {
        if (stateMachine.state != ScanState.IDLE) return
        _uiState.update { it.copy(statusText = ResultMessages.TORCH_UNAVAILABLE, statusTone = StatusTone.NORMAL) }
        speech.speakTransient(ResultMessages.TORCH_UNAVAILABLE)
    }
    // ------------------------------------------------------------------ OCR pipeline (CameraX analyzer thread -> main)

    /**
     * Receives every CameraX analysis frame. Frames are only processed while a scan is active; blurry,
     * dark or over-exposed frames reset the two-frame stability streak and are closed immediately.
     */
    @OptIn(ExperimentalGetImage::class)
    fun onCameraFrame(imageProxy: ImageProxy) {
        val session: Long
        val epoch: Long
        synchronized(scanLock) {
            if (!scanningActive) {
                imageProxy.close()
                return
            }
            session = activeSessionId
            epoch = qualityEpoch
        }

        val quality = evaluateQuality(imageProxy)
        if (!quality.acceptable) {
            synchronized(scanLock) {
                if (scanningActive && activeSessionId == session) {
                    accumulator.onRejectedFrame()
                    // Any OCR still in flight was captured before this blurry frame, so its result
                    // must not count as part of the new consecutive-frame streak.
                    qualityEpoch++
                }
            }
            imageProxy.close()
            return
        }
        if (!ocrInFlight.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }
        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            ocrInFlight.set(false)
            imageProxy.close()
            return
        }
        val inputImage = try {
            InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
        } catch (e: Exception) {
            Log.w(TAG, "Could not wrap camera frame for OCR", e)
            ocrInFlight.set(false)
            imageProxy.close()
            return
        }
        try {
            textRecognizer.process(inputImage)
                .addOnSuccessListener { text -> handleOcrSuccess(session, epoch, text) }
                .addOnFailureListener { error ->
                    Log.w(TAG, "OCR failed", error)
                    handleOcrFailure(session, epoch)
                }
                .addOnCompleteListener {
                    ocrInFlight.set(false)
                    imageProxy.close()
                }
        } catch (e: Exception) {
            Log.w(TAG, "OCR could not be started", e)
            ocrInFlight.set(false)
            imageProxy.close()
        }
    }

    private fun evaluateQuality(imageProxy: ImageProxy): FrameQuality {
        return try {
            val yPlane = imageProxy.planes[0]
            val buffer = yPlane.buffer.duplicate()
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)
            FrameQualityAnalyzer.analyzeLuma(
                luma = bytes,
                width = imageProxy.width,
                height = imageProxy.height,
                rowStride = yPlane.rowStride,
                pixelStride = yPlane.pixelStride,
            )
        } catch (e: Exception) {
            Log.w(TAG, "Frame quality evaluation failed", e)
            FrameQuality(0f, 0f, acceptable = false)
        }
    }

    private fun handleOcrSuccess(session: Long, epoch: Long, text: Text) {
        runOnMain { processOcrResult(session, epoch, text) }
    }

    private fun handleOcrFailure(session: Long, epoch: Long) {
        runOnMain {
            val rejected = synchronized(scanLock) {
                if (scanningActive && activeSessionId == session && qualityEpoch == epoch) {
                    accumulator.onRejectedFrame()
                    qualityEpoch++
                    true
                } else {
                    false
                }
            }
            if (rejected && stateMachine.state == ScanState.SCANNING) {
                _uiState.update { it.copy(statusText = ResultMessages.HOLD_STEADY_STATUS) }
            }
        }
    }

    private fun processOcrResult(session: Long, epoch: Long, text: Text) {
        val mlLines: List<Text.Line> = text.textBlocks.flatMap { block -> block.lines }
        val lines = mlLines.map { it.text.trim() }.filter { it.isNotEmpty() }
        val confidence = aggregateConfidence(mlLines)
        val decision: ScanDecision? = synchronized(scanLock) {
            if (!scanningActive || activeSessionId != session || qualityEpoch != epoch) {
                null
            } else {
                accumulator.onFrame(lines, confidence, LocalDate.now())
            }
        }
        if (decision == null) return

        when (decision) {
            ScanDecision.Pending -> Unit
            ScanDecision.RejectedLowConfidence -> {
                if (isActiveSession(session) && stateMachine.state == ScanState.SCANNING) {
                    _uiState.update { it.copy(statusText = ResultMessages.HOLD_STEADY_STATUS) }
                }
            }
            is ScanDecision.Accepted -> {
                if (isActiveSession(session)) {
                    val spoken = ResultMessages.forMedicine(
                        name = decision.medicineName,
                        expiry = decision.expiry,
                        today = LocalDate.now(),
                    )
                    finishScanWith(spoken)
                }
            }
            is ScanDecision.Unsafe -> {
                if (isActiveSession(session)) finishScanWith(ResultMessages.unsafe())
            }
        }
    }

    /**
     * Averages the OCR confidences that the engine actually reports (0..1). Some bundled-model builds leave
     * every Line confidence at 0; in that case null is returned so the accumulator relies on the sharpness
     * gate and two-frame stability instead of rejecting every frame.
     */
    private fun aggregateConfidence(lines: List<Text.Line>): Float? {
        val reported = lines.map { it.confidence }.filter { it.isFinite() && it > 0f }
        if (reported.isEmpty()) return null
        return reported.map { it.coerceAtMost(1f) }.average().toFloat()
    }

    private fun isActiveSession(session: Long): Boolean = synchronized(scanLock) {
        scanningActive && activeSessionId == session
    }

    private fun onSpeechFinished() {
        if (stateMachine.onSpeechFinished()) {
            _uiState.update { it.copy(scanState = stateMachine.state) }
            announceSpeechSetupInstructionsIfIdle()
        }
    }

    private fun runOnMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else mainHandler.post(action)
    }

    override fun onCleared() {
        scanJob?.cancel()
        voice.destroy()
        speech.shutdown()
        textRecognizer.close()
        super.onCleared()
    }

    companion object {
        private const val TAG = "MedReadViewModel"
        private const val SCAN_TIMEOUT_MS = 10_000L
        private const val CAMERA_UNAVAILABLE =
            "Camera could not start. Close other camera apps and restart MedRead AI."
    }
}
