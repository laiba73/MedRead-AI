package com.medread.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioRecordingConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.medread.ai.core.VoiceCommand
import com.medread.ai.core.VoiceCommandParser
import com.medread.ai.core.VoskGrammar
import com.medread.ai.core.VoskHypothesis
import com.medread.ai.core.canStartVoiceListening
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService

/**
 * Continuous, fully offline voice-command loop built on Vosk (`vosk-android`) with the bundled
 * `vosk-model-small-en-us` model in `src/main/assets/model-en-us`.
 *
 *  - Unpacks the model on first launch via Vosk's [StorageService] (no network, no downloads).
 *  - Restricts the Vosk [Recognizer] grammar to the accepted commands plus `"[unk]"`.
 *  - Listens automatically only while the app is in the foreground AND both camera and microphone
 *    permissions are granted. Stops the microphone immediately when closed or minimised.
 *  - Protects against stale callbacks from stopped [SpeechService] instances and resets the
 *    recognizer before each restart.
 *  - Recovers automatically from microphone errors, timeouts, and audio interruptions (including
 *    recording silencing by calls or assistants) with bounded backoff.
 *  - Monitors accessibility playback (`USAGE_ASSISTANCE_ACCESSIBILITY`) so TalkBack speech does not
 *    trigger voice commands.
 *  - Forwards parsed commands to [Listener.onVoiceCommand]; gating and deduplication happen in the
 *    ViewModel's [com.medread.ai.core.ListeningStateTracker] so ignored echoes cannot suppress real
 *    commands spoken right after speech ends.
 */
class VosKVoiceController(
    context: Context,
    private val scope: CoroutineScope,
    private val listener: Listener,
) {
    interface Listener {
        fun onVoiceCommand(command: VoiceCommand)
        fun onListeningChanged(listening: Boolean)
        fun onMicrophonePermissionLost()
        fun onTalkBackSpeakingChanged(speaking: Boolean)
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var speechService: SpeechService? = null

    private var listening = false
    private var foreground = false
    private var cameraGranted = false
    private var microphoneGranted = false
    private var modelReady = false
    private var unpacking = false
    private var destroyed = false
    private var audioCallbacksRegistered = false
    private var wasRecordingSilenced = false
    private var talkBackPlaybackActive = false
    private var restartDelayMs = INITIAL_RESTART_DELAY_MS

    private var restartJob: Job? = null
    private var unpackRetryJob: Job? = null
    private var backoffResetJob: Job? = null

    private val recordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
            runOnMain { handleRecordingConfigChanged(configs) }
        }
    }

    private val playbackCallback: AudioManager.AudioPlaybackCallback? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            object : AudioManager.AudioPlaybackCallback() {
                override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
                    runOnMain { handlePlaybackConfigChanged(configs) }
                }
            }
        } else {
            null
        }

    companion object {
        private const val TAG = "MedReadVoice"
        private const val SAMPLE_RATE = 16000.0f
        private const val MODEL_ASSET = "model-en-us"
        private const val INITIAL_RESTART_DELAY_MS = 500L
        private const val MAX_RESTART_DELAY_MS = 3000L
        private const val STABLE_LISTEN_RESET_MS = 3000L
        private const val UNPACK_RETRY_DELAY_MS = 2000L
    }

    /**
     * Unpacks the bundled Vosk model from assets on first launch. Safe to call repeatedly.
     */
    fun start(context: Context = appContext) {
        runOnMain {
            if (destroyed || modelReady || unpacking) return@runOnMain
            val entries = try {
                context.assets.list(MODEL_ASSET)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to list bundled Vosk model assets", e)
                null
            }
            if (entries.isNullOrEmpty()) {
                Log.e(TAG, "Bundled Vosk model missing from assets/$MODEL_ASSET")
                return@runOnMain
            }
            unpacking = true
            try {
                StorageService.unpack(
                    appContext,
                    MODEL_ASSET,
                    "model",
                    { loadedModel -> runOnMain { onModelReady(loadedModel) } },
                    { error -> runOnMain { onModelUnpackFailed(error) } },
                )
            } catch (e: Exception) {
                onModelUnpackFailed(e)
            }
        }
    }

    fun setCameraPermission(granted: Boolean) {
        runOnMain {
            if (cameraGranted == granted) return@runOnMain
            cameraGranted = granted
            syncListeningState()
        }
    }

    fun setMicrophonePermission(granted: Boolean) {
        runOnMain {
            if (microphoneGranted == granted) return@runOnMain
            microphoneGranted = granted
            syncListeningState()
        }
    }

    fun setForeground(value: Boolean) {
        runOnMain {
            foreground = value
            if (value) {
                registerAudioCallbacks()
                if (!modelReady && !unpacking && !destroyed) start(appContext)
            } else {
                unregisterAudioCallbacks()
                setTalkBackPlayback(false)
            }
            syncListeningState()
        }
    }

    fun destroy() {
        runOnMain {
            destroyed = true
            unregisterAudioCallbacks()
            unpackRetryJob?.cancel()
            unpackRetryJob = null
            backoffResetJob?.cancel()
            backoffResetJob = null
            stopListening()
            try {
                recognizer?.close()
            } catch (_: Exception) {
                // Already closed.
            }
            recognizer = null
            try {
                model?.close()
            } catch (_: Exception) {
                // Already closed.
            }
            model = null
            modelReady = false
            unpacking = false
        }
    }

    private fun canListen(): Boolean = canStartVoiceListening(
        foreground = foreground,
        cameraGranted = cameraGranted,
        microphoneGranted = microphoneGranted,
        modelReady = modelReady,
        destroyed = destroyed,
    )

    private fun syncListeningState() {
        if (!canListen()) {
            stopListening()
        } else if (!listening) {
            attemptListening()
        }
    }

    private fun onModelReady(loadedModel: Model) {
        unpacking = false
        if (destroyed) {
            try {
                loadedModel.close()
            } catch (_: Exception) {
                // Ignore close error on teardown.
            }
            return
        }
        unpackRetryJob?.cancel()
        unpackRetryJob = null
        model = loadedModel
        modelReady = true
        syncListeningState()
    }

    private fun onModelUnpackFailed(error: Exception) {
        unpacking = false
        Log.w(TAG, "Failed to unpack Vosk model", error)
        if (destroyed || !foreground) return
        unpackRetryJob?.cancel()
        unpackRetryJob = scope.launch {
            delay(UNPACK_RETRY_DELAY_MS)
            runOnMain {
                if (!destroyed && foreground && !modelReady && !unpacking) {
                    start(appContext)
                }
            }
        }
    }

    private fun attemptListening() {
        if (!canListen() || listening) return
        val loadedModel = model ?: return
        // Recreate the Recognizer from the already-loaded Model on each session so stale partial audio
        // from an error or interruption can never leak into the new session.
        try {
            recognizer?.close()
        } catch (_: Exception) {
            // Already closed.
        }
        val r = try {
            Recognizer(loadedModel, SAMPLE_RATE, VoskGrammar.json())
        } catch (e: Exception) {
            Log.w(TAG, "Failed to create Vosk recognizer", e)
            recognizer = null
            scheduleRestartLater()
            return
        }
        recognizer = r
        val service = try {
            SpeechService(r, SAMPLE_RATE)
        } catch (e: SecurityException) {
            Log.w(TAG, "Microphone permission lost while creating SpeechService", e)
            microphoneGranted = false
            stopListening()
            listener.onMicrophonePermissionLost()
            return
        } catch (e: Exception) {
            Log.w(TAG, "AudioRecord unavailable", e)
            scheduleRestartLater()
            return
        }
        speechService = service
        listening = true
        val started = try {
            service.startListening(object : RecognitionListener {
                override fun onPartialResult(hypothesis: String?) = Unit

                override fun onResult(hypothesis: String?) {
                    if (isActiveService(service)) handleHypothesis(hypothesis)
                }

                override fun onFinalResult(hypothesis: String?) {
                    if (isActiveService(service)) handleHypothesis(hypothesis)
                }

                override fun onError(exception: Exception?) {
                    if (!isActiveService(service)) return
                    if (exception is SecurityException) {
                        Log.w(TAG, "Microphone permission lost during listening", exception)
                        microphoneGranted = false
                        stopListening()
                        listener.onMicrophonePermissionLost()
                        return
                    }
                    Log.w(TAG, "Vosk listening error; recovering", exception)
                    recover()
                }

                override fun onTimeout() {
                    if (!isActiveService(service)) return
                    recover()
                }
            })
        } catch (e: SecurityException) {
            Log.w(TAG, "Microphone permission lost while starting Vosk", e)
            speechService = null
            listening = false
            shutdownQuietly(service)
            microphoneGranted = false
            listener.onMicrophonePermissionLost()
            return
        } catch (e: Exception) {
            Log.w(TAG, "Failed to start Vosk listening", e)
            speechService = null
            listening = false
            shutdownQuietly(service)
            scheduleRestartLater()
            return
        }
        if (!started) {
            speechService = null
            listening = false
            shutdownQuietly(service)
            scheduleRestartLater()
            return
        }
        listener.onListeningChanged(true)
        backoffResetJob?.cancel()
        backoffResetJob = scope.launch {
            delay(STABLE_LISTEN_RESET_MS)
            runOnMain {
                if (isActiveService(service)) {
                    restartDelayMs = INITIAL_RESTART_DELAY_MS
                }
            }
        }
    }

    private fun isActiveService(service: SpeechService): Boolean =
        service === speechService && listening && !destroyed

    private fun handleHypothesis(hypothesis: String?) {
        if (hypothesis == null) return
        val text = VoskHypothesis.text(hypothesis) ?: return
        val command = VoiceCommandParser.parse(text) ?: return
        listener.onVoiceCommand(command)
    }

    /** Recovers from microphone errors and audio interruptions: stop and restart the listening session. */
    private fun recover() {
        stopListening()
        scheduleRestartLater()
    }

    private fun scheduleRestartLater() {
        if (!canListen()) return
        restartJob?.cancel()
        val delayMs = restartDelayMs
        restartDelayMs = (restartDelayMs * 2L).coerceAtMost(MAX_RESTART_DELAY_MS)
        restartJob = scope.launch {
            delay(delayMs)
            runOnMain { attemptListening() }
        }
    }

    private fun stopListening() {
        restartJob?.cancel()
        restartJob = null
        backoffResetJob?.cancel()
        backoffResetJob = null
        wasRecordingSilenced = false
        val service = speechService
        val wasListening = listening
        // Clear state BEFORE calling service.stop() so any synchronous/queued onFinalResult is ignored.
        speechService = null
        listening = false
        if (wasListening) {
            listener.onListeningChanged(false)
        }
        if (service != null) {
            shutdownQuietly(service)
        }
    }

    private fun shutdownQuietly(service: SpeechService) {
        try {
            service.stop()
        } catch (_: Exception) {
            // Already stopped.
        }
        try {
            service.shutdown()
        } catch (_: Exception) {
            // Already released.
        }
    }

    private fun registerAudioCallbacks() {
        if (audioCallbacksRegistered) return
        val am = audioManager ?: return
        try {
            am.registerAudioRecordingCallback(recordingCallback, mainHandler)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to register AudioRecordingCallback", e)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && playbackCallback != null) {
            try {
                am.registerAudioPlaybackCallback(playbackCallback, mainHandler)
                handlePlaybackConfigChanged(am.activePlaybackConfigurations)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to register AudioPlaybackCallback", e)
            }
        }
        audioCallbacksRegistered = true
    }

    private fun unregisterAudioCallbacks() {
        if (!audioCallbacksRegistered) return
        audioCallbacksRegistered = false
        val am = audioManager ?: return
        try {
            am.unregisterAudioRecordingCallback(recordingCallback)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to unregister AudioRecordingCallback", e)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && playbackCallback != null) {
            try {
                am.unregisterAudioPlaybackCallback(playbackCallback)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to unregister AudioPlaybackCallback", e)
            }
        }
    }

    private fun handleRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
        if (!canListen()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val silenced = configs.any { it.isClientSilenced }
            if (silenced) {
                wasRecordingSilenced = true
                Log.d(TAG, "Audio recording silenced by another app or call")
                return
            }
            if (wasRecordingSilenced) {
                wasRecordingSilenced = false
                Log.d(TAG, "Audio recording unsilenced; recovering Vosk listener")
                recover()
                return
            }
        }
        if (!listening && restartJob == null) {
            scheduleRestartLater()
        }
    }

    private fun handlePlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val accessibilityPlaying = configs.any { config ->
            try {
                config.audioAttributes?.usage == AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY
            } catch (_: Exception) {
                false
            }
        }
        setTalkBackPlayback(accessibilityPlaying)
    }

    private fun setTalkBackPlayback(active: Boolean) {
        if (talkBackPlaybackActive == active) return
        talkBackPlaybackActive = active
        listener.onTalkBackSpeakingChanged(active)
    }

    private fun runOnMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else mainHandler.post(action)
    }
}
