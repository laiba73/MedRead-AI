package com.medread.ai

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.medread.ai.core.VoiceCommand
import com.medread.ai.core.VoiceCommandParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Continuous, offline-preferring voice-command loop built on Android's [SpeechRecognizer].
 *
 * On Android 12+ it uses [SpeechRecognizer.createOnDeviceSpeechRecognizer], which can never use the
 * network. On older supported versions it requests [RecognizerIntent.EXTRA_PREFER_OFFLINE] and the app
 * has no INTERNET permission. Only a whole-utterance command from [VoiceCommandParser] is accepted.
 */
class VoiceCommandController(
    context: Context,
    private val scope: CoroutineScope,
    private val listener: Listener,
) {
    interface Listener {
        fun onVoiceCommand(command: VoiceCommand)
        fun onListeningChanged(listening: Boolean)
        fun onSpeechSetupUnavailable()
        fun onMicrophonePermissionLost()
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var foreground = false
    private var microphoneGranted = false
    private var setupUnavailable = false
    private var restartJob: Job? = null
    private var consecutiveClientErrors = 0

    fun setForeground(value: Boolean) {
        runOnMain {
            foreground = value
            if (!value) suspendListening()
        }
    }

    fun setMicrophonePermission(granted: Boolean) {
        runOnMain {
            microphoneGranted = granted
            if (!granted) suspendListening()
        }
    }

    /** Clears a previous setup failure, recreates the recognizer and starts listening if allowed. */
    fun resetAndStart() {
        runOnMain {
            restartJob?.cancel()
            restartJob = null
            setupUnavailable = false
            consecutiveClientErrors = 0
            destroyRecognizer()
            attemptStart()
        }
    }

    fun stop() {
        runOnMain { suspendListening() }
    }

    fun destroy() {
        restartJob?.cancel()
        restartJob = null
        destroyRecognizer()
        foreground = false
    }
    private fun canListen(): Boolean = foreground && microphoneGranted && !setupUnavailable

    private fun attemptStart() {
        if (!canListen() || listening) return
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            markSetupUnavailable()
            return
        }
        val r = ensureRecognizer()
        if (r == null) {
            markSetupUnavailable()
            return
        }
        try {
            r.startListening(buildIntent())
            listening = true
            listener.onListeningChanged(true)
        } catch (e: SecurityException) {
            Log.w(TAG, "Microphone permission missing", e)
            listening = false
            destroyRecognizer()
            listener.onListeningChanged(false)
            listener.onMicrophonePermissionLost()
        } catch (e: Exception) {
            Log.w(TAG, "SpeechRecognizer start failed", e)
            listening = false
            destroyRecognizer()
            listener.onListeningChanged(false)
            scheduleRestart(1200L)
        }
    }

    private fun ensureRecognizer(): SpeechRecognizer? {
        recognizer?.let { return it }
        val created = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
            } else {
                SpeechRecognizer.createSpeechRecognizer(appContext)
            }
        } catch (e: Exception) {
            Log.w(TAG, "SpeechRecognizer creation failed", e)
            null
        } ?: return null
        created.setRecognitionListener(recognitionListener)
        recognizer = created
        return created
    }

    private fun buildIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "en-US")
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 350L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 650L)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
    }
    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            runOnMain { consecutiveClientErrors = 0 }
        }

        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            runOnMain { listener.onListeningChanged(false) }
        }

        override fun onError(error: Int) {
            runOnMain { handleError(error) }
        }

        override fun onResults(results: Bundle?) {
            runOnMain { handleResults(results) }
        }

        override fun onPartialResults(partialResults: Bundle?) = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun handleResults(results: Bundle?) {
        listening = false
        listener.onListeningChanged(false)
        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
        if (!canListen()) return
        // Only the top hypothesis is used so an unrelated sentence containing a command word cannot trigger.
        val command = matches.firstOrNull()?.let { VoiceCommandParser.parse(it) }
        if (command != null) listener.onVoiceCommand(command)
        if (canListen()) scheduleRestart(350L)
    }

    private fun handleError(error: Int) {
        listening = false
        listener.onListeningChanged(false)
        if (!canListen()) return
        when (error) {
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> scheduleRestart(450L)

            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizer.ERROR_CLIENT -> {
                destroyRecognizer()
                consecutiveClientErrors++
                if (consecutiveClientErrors >= MAX_CLIENT_ERRORS) {
                    // Some devices report a generic client error forever when no on-device recognizer
                    // exists. Stop looping and show the offline-voice setup instructions instead.
                    markSetupUnavailable()
                } else {
                    scheduleRestart(1000L)
                }
            }

            SpeechRecognizer.ERROR_AUDIO -> scheduleRestart(1500L)

            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                destroyRecognizer()
                listener.onMicrophonePermissionLost()
            }

            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER,
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> markSetupUnavailable()

            else -> scheduleRestart(1500L)
        }
    }
    private fun markSetupUnavailable() {
        restartJob?.cancel()
        restartJob = null
        listening = false
        listener.onListeningChanged(false)
        if (!setupUnavailable) {
            setupUnavailable = true
            destroyRecognizer()
            listener.onSpeechSetupUnavailable()
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        restartJob?.cancel()
        restartJob = null
        if (!canListen()) return
        restartJob = scope.launch {
            delay(delayMs)
            attemptStart()
        }
    }

    private fun suspendListening() {
        restartJob?.cancel()
        restartJob = null
        listening = false
        listener.onListeningChanged(false)
        val r = recognizer
        recognizer = null
        if (r != null) {
            try {
                r.cancel()
            } catch (e: Exception) {
                Log.w(TAG, "Recognizer cancel failed", e)
            }
            try {
                r.destroy()
            } catch (e: Exception) {
                Log.w(TAG, "Recognizer destroy failed", e)
            }
        }
    }

    private fun destroyRecognizer() {
        val r = recognizer
        recognizer = null
        if (r != null) {
            try {
                r.cancel()
            } catch (_: Exception) {
                // Already stopped.
            }
            try {
                r.destroy()
            } catch (_: Exception) {
                // Already destroyed.
            }
        }
    }

    private fun runOnMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else mainHandler.post(action)
    }

    companion object {
        private const val TAG = "MedReadVoice"
        private const val MAX_CLIENT_ERRORS = 3
    }
}
