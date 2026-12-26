package com.medread.ai

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService
import com.medread.ai.core.VoiceCommand
import com.medread.ai.core.VoiceCommandDeduper
import com.medread.ai.core.VoiceCommandParser
import com.medread.ai.core.VoskGrammar
import com.medread.ai.core.VoskHypothesis

/**
 * Continuous, fully offline voice-command loop built on Vosk (vosk-android) with the bundled
 * vosk-model-small-en-us model.
 *
 * The model is taken from assets and unpacked on first launch with Vosk's StorageService. The recognizer
 * is created with a grammar restricted to the accepted commands plus "[unk]", so only those commands
 * (or "[unk]") can ever be emitted. Audio is captured with AudioRecord through Vosk's SpeechService.
 * Listening is active only while the app is in the foreground and the microphone permission is granted.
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
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var speechService: SpeechService? = null
    private var listening = false
    private var foreground = false
    private var microphoneGranted = false
    private var modelReady = false
    private var restartJob: Job? = null
    private val deduper = VoiceCommandDeduper()

    companion object {
        private const val TAG = "MedReadVoice"
        private const val SAMPLE_RATE = 16000.0f
        private const val MODEL_ASSET = "model-en-us"
        private const val RESTART_DELAY_MS = 1000L
    }

    /**
     * Unpacks the bundled Vosk model from assets on first launch. Safe to call repeatedly.
     */
    fun start(context: Context) {
        if (modelReady) return
        val entries = try {
            context.applicationAssets.list(MODEL_ASSET)
        } catch (e: Exception) {
            null
        }
        if (entries.isNullOrEmpty()) return
        StorageService.unpack(
            context.applicationContext,
            MODEL_ASSET,
            "model",
            { model -> onModelReady(model) },
            { error -> Log.w(TAG, "Failed to unpack Vosk model", error) },
        )
    }

    fun setMicrophonePermission(granted: Boolean) {
        runOnMain {
            microphoneGranted = granted
            if (!granted) {
                stopListening()
                return
            }
            if (canListen() && !listening) attemptListening()
        }
    }

    fun setForeground(value: Boolean) {
        runOnMain {
            foreground = value
            if (!value) {
                stopListening()
            } else if (canListen() && !listening) {
                attemptListening()
            }
        }
    }

    fun destroy() {
        restartJob?.cancel()
        restartJob = null
        stopListening()
        try {
            recognizer?.close()
        } catch (_: Exception) {
            // Already closed.
        }
        recognizer = null
        model = null
        modelReady = false
    }

    private fun canListen(): Boolean = foreground && microphoneGranted && modelReady

    private fun onModelReady(model: Model) {
        this.model = model
        modelReady = true
        val recognizer = try {
            Recognizer(model, SAMPLE_RATE, VoskGrammar.json())
        } catch (e: Exception) {
            Log.w(TAG, "Failed to create Vosk recognizer", e)
            return
        }
        this.recognizer = recognizer
        if (canListen()) attemptListening()
    }

    private fun attemptListening() {
        if (!canListen() || listening) return
        val r = recognizer
        if (r == null) {
            scheduleRestartLater()
            return
        }
        val service = try {
            SpeechService(r, SAMPLE_RATE)
        } catch (e: Exception) {
            Log.w(TAG, "AudioRecord unavailable", e)
            scheduleRestartLater()
            return
        }
        try {
            service.startListening(object : RecognitionListener {
                override fun onPartialResult(hypothesis: String?) = Unit

                override fun onResult(hypothesis: String?) {
                    handleHypothesis(hypothesis)
                }

                override fun onFinalResult(hypothesis: String?) {
                    handleHypothesis(hypothesis)
                }

                override fun onError(exception: Exception?) {
                    recover()
                }

                override fun onTimeout() {
                    recover()
                }
            })
        } catch (e: Exception) {
            Log.w(TAG, "Failed to start Vosk listening", e)
            scheduleRestartLater()
            return
        }
        speechService = service
        listening = true
        listener.onListeningChanged(true)
    }

    private fun handleHypothesis(hypothesis: String?) {
        if (hypothesis == null) return
        val text = VoskHypothesis.text(hypothesis) ?: return
        val command = VoiceCommandParser.parse(text) ?: return
        if (!deduper.accept(command, SystemClock.elapsedRealtime())) return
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
        restartJob = scope.launch {
            delay(RESTART_DELAY_MS)
            attemptListening()
        }
    }

    private fun stopListening() {
        restartJob?.cancel()
        restartJob = null
        val service = speechService
        speechService = null
        listening = false
        listener.onListeningChanged(false)
        if (service != null) {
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
    }

    private fun runOnMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else mainHandler.post(action)
    }
}
