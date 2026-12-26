package com.medread.ai

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.medread.ai.core.VoiceSetupMessages
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Wraps Android's native [TextToSpeech] engine for offline English speech.
 *
 *  - Chooses an installed English voice that does not require a network connection when one exists.
 *  - Reports whether an offline English voice is available so the UI can show setup instructions.
 *  - Speaks exactly one completing utterance at a time (results, repeats) and reports when it finishes,
 *    fails, or a safety timeout elapses.
 *  - Speaks short transient prompts ("Scanning", setup instructions) that never lock the state machine.
 *
 * All public methods and listener callbacks run on the main thread.
 */
class SpeechController(
    context: Context,
    private val scope: CoroutineScope,
    private val listener: Listener,
) {
    interface Listener {
        fun onOfflineTtsAvailabilityChanged(available: Boolean)
        fun onCompletingSpeechFinished(utteranceId: String)
    }

    private data class PendingSpeech(val text: String, val utteranceId: String, val completing: Boolean)

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var initializing = false
    private var ready = false
    private var initFailed = false
    private var announceSetupOnNextInit = true
    private var offlineVoiceAvailable: Boolean? = null
    private var pending: PendingSpeech? = null
    private var completingUtteranceId: String? = null
    private var speechTimeoutJob: Job? = null
    private var utteranceCounter = 0L

    val isReady: Boolean get() = ready
    val hasFailed: Boolean get() = initFailed

    /** Starts the TTS engine. Must be called once from the main thread. */
    fun start(announceSetupIfMissing: Boolean = true) {
        if (initializing || ready) return
        announceSetupOnNextInit = announceSetupIfMissing
        initializing = true
        initFailed = false
        try {
            engine?.shutdown()
        } catch (_: Exception) {
            // Ignore shutdown problems from a previous failed engine.
        }
        engine = TextToSpeech(appContext) { status -> runOnMain { onInit(status) } }
    }
    /**
     * Speaks one completing utterance, replacing anything currently speaking. The listener is always
     * notified exactly once on the main thread (onDone, onError, immediate failure or safety timeout).
     */
    fun speakCompleting(text: String) {
        runOnMain {
            val utteranceId = "${++utteranceCounter}-completing"
            cancelTimeout()
            completingUtteranceId = utteranceId
            armTimeout(utteranceId)
            submit(PendingSpeech(text, utteranceId, completing = true))
        }
    }

    /** Speaks a short prompt. Only call while no completing utterance is in progress. */
    fun speakTransient(text: String) {
        runOnMain {
            cancelTimeout()
            completingUtteranceId = null
            val utteranceId = "${++utteranceCounter}-transient"
            submit(PendingSpeech(text, utteranceId, completing = false))
        }
    }

    /** Stops speech immediately, drops any pending utterance and invalidates pending callbacks. */
    fun interrupt() {
        runOnMain {
            cancelTimeout()
            completingUtteranceId = null
            pending = null
            try {
                engine?.stop()
            } catch (e: Exception) {
                Log.w(TAG, "TTS stop failed", e)
            }
        }
    }

    /** Re-checks installed voices, e.g. after returning from Android Settings. */
    fun refreshOfflineVoice(announceIfMissing: Boolean = false) {
        runOnMain {
            if (!ready) return@runOnMain
            val available = applyBestVoice()
            announceAvailability(available)
            if (!available && announceIfMissing && completingUtteranceId == null && pending == null) {
                speakTransientInternal(VoiceSetupMessages.TTS_MISSING)
            }
        }
    }

    /** Retries a failed TTS initialization. Does nothing when already ready or initializing. */
    fun retryInitialize() {
        runOnMain {
            if (ready || initializing) return@runOnMain
            start(announceSetupIfMissing = true)
        }
    }

    fun shutdown() {
        cancelTimeout()
        completingUtteranceId = null
        pending = null
        ready = false
        initializing = false
        try {
            engine?.stop()
            engine?.shutdown()
        } catch (e: Exception) {
            Log.w(TAG, "TTS shutdown failed", e)
        }
        engine = null
    }
    private fun onInit(status: Int) {
        initializing = false
        if (status != TextToSpeech.SUCCESS || engine == null) {
            ready = false
            initFailed = true
            announceAvailability(false)
            val dropped = pending
            pending = null
            if (dropped != null && dropped.completing) finishCompleting(dropped.utteranceId)
            return
        }
        ready = true
        initFailed = false
        installListener()
        val available = applyBestVoice()
        announceAvailability(available)
        val queued = pending
        pending = null
        when {
            queued != null -> enqueueNow(queued)
            available -> Unit
            announceSetupOnNextInit -> speakTransientInternal(VoiceSetupMessages.TTS_MISSING)
        }
    }

    private fun installListener() {
        engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                if (utteranceId != null) runOnMain { finishCompleting(utteranceId) }
            }

            @Suppress("DEPRECATION")
            override fun onError(utteranceId: String?) {
                if (utteranceId != null) runOnMain { finishCompleting(utteranceId) }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                if (utteranceId != null) runOnMain { finishCompleting(utteranceId) }
            }
        })
    }

    /** Picks an offline English voice when available. Returns true only when such a voice was applied. */
    private fun applyBestVoice(): Boolean {
        val tts = engine ?: return false
        val voices: Set<Voice>? = try {
            tts.voices
        } catch (e: Exception) {
            Log.w(TAG, "Unable to list TTS voices", e)
            null
        }
        val offlineEnglish = voices.orEmpty()
            .filter { it.locale.language.equals("en", ignoreCase = true) && !it.isNetworkConnectionRequired }
        val preferred = offlineEnglish.firstOrNull { it.locale.country.equals("US", ignoreCase = true) }
            ?: offlineEnglish.firstOrNull()
        if (preferred != null) {
            val applied = try {
                tts.setVoice(preferred) == TextToSpeech.SUCCESS
            } catch (e: Exception) {
                Log.w(TAG, "Unable to select offline voice", e)
                false
            }
            if (applied) return true
        }
        // Fall back to the default US language so at least some speech can be attempted. The voice is not
        // confirmed offline, so the caller still reports offline TTS as missing.
        try {
            tts.setLanguage(Locale.US)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to set TTS language", e)
        }
        return false
    }
    private fun speakTransientInternal(text: String) {
        cancelTimeout()
        completingUtteranceId = null
        submit(PendingSpeech(text, "${++utteranceCounter}-transient", completing = false))
    }

    private fun submit(speech: PendingSpeech) {
        val tts = engine
        if (!ready || tts == null) {
            if (initFailed) {
                if (speech.completing) finishCompleting(speech.utteranceId)
            } else {
                pending = speech
            }
            return
        }
        enqueueNow(speech)
    }

    private fun enqueueNow(speech: PendingSpeech) {
        val tts = engine
        if (!ready || tts == null) {
            if (speech.completing) finishCompleting(speech.utteranceId)
            return
        }
        val result = try {
            tts.speak(speech.text, TextToSpeech.QUEUE_FLUSH, Bundle(), speech.utteranceId)
        } catch (e: Exception) {
            Log.w(TAG, "TTS speak failed", e)
            TextToSpeech.ERROR
        }
        if (result == TextToSpeech.ERROR && speech.completing) {
            finishCompleting(speech.utteranceId)
        }
    }

    private fun finishCompleting(utteranceId: String) {
        if (completingUtteranceId != utteranceId) return
        completingUtteranceId = null
        cancelTimeout()
        if (pending?.utteranceId == utteranceId) pending = null
        listener.onCompletingSpeechFinished(utteranceId)
    }

    private fun armTimeout(utteranceId: String) {
        speechTimeoutJob?.cancel()
        speechTimeoutJob = scope.launch {
            delay(SPEECH_TIMEOUT_MS)
            runOnMain { finishCompleting(utteranceId) }
        }
    }

    private fun cancelTimeout() {
        speechTimeoutJob?.cancel()
        speechTimeoutJob = null
    }

    private fun announceAvailability(available: Boolean) {
        if (offlineVoiceAvailable == available) return
        offlineVoiceAvailable = available
        listener.onOfflineTtsAvailabilityChanged(available)
    }

    private fun runOnMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else mainHandler.post(action)
    }

    companion object {
        private const val TAG = "MedReadSpeech"
        private const val SPEECH_TIMEOUT_MS = 20_000L
    }
}
