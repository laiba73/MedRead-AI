package com.medread.ai

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import android.view.accessibility.AccessibilityManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Wraps Android's native [TextToSpeech] engine strictly for offline English speech.
 *
 *  - Selects ONLY an installed English voice with [Voice.isNetworkConnectionRequired] == false.
 *  - Never falls back to a default/potentially online voice via `setLanguage`. If no offline English
 *    voice exists, refuses to call `tts.speak` and reports availability as false so the UI shows a
 *    TalkBack-readable message and vibrates.
 *  - Tracks active speech for BOTH completing utterances (results, repeats) and transient prompts
 *    (launch greeting, "Scanning", permission/error guidance), including `onDone`, `onError`,
 *    `onStop`, `interrupt()`, and safety timeouts, so the voice gate can accept only "stop" while
 *    the app is speaking and resume shortly after speech ends, fails, or is cancelled.
 *  - Interrupts active TalkBack speech before speaking so both voices do not talk over each other.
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
        fun onSpeechActiveChanged(active: Boolean)
        fun onCompletingSpeechFinished(utteranceId: String)
    }

    private data class PendingSpeech(val text: String, val utteranceId: String, val completing: Boolean)

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val accessibilityManager =
        appContext.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager

    private val speechAudioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            Log.d(TAG, "Audio focus lost ($change); stopping current speech")
            interrupt()
        }
    }

    private var focusRequest: AudioFocusRequest? = null
    private var hasAudioFocus = false

    private var engine: TextToSpeech? = null
    private var initializing = false
    private var ready = false
    private var initFailed = false
    private var offlineVoiceAvailable: Boolean? = null
    private var pending: PendingSpeech? = null
    private var activeUtteranceId: String? = null
    private var activeUtteranceCompleting = false
    private var speechActive = false
    private var speechTimeoutJob: Job? = null
    private var utteranceCounter = 0L

    val isReady: Boolean get() = ready
    val hasFailed: Boolean get() = initFailed
    val hasOfflineVoice: Boolean get() = offlineVoiceAvailable == true

    /** Starts the TTS engine. Must be called once from the main thread. */
    fun start() {
        if (initializing || ready) return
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
     * notified exactly once on the main thread (onDone, onError, onStop, immediate failure, missing
     * offline voice, or safety timeout).
     */
    fun speakCompleting(text: String) {
        runOnMain {
            val utteranceId = "${++utteranceCounter}-completing"
            submit(PendingSpeech(text, utteranceId, completing = true))
        }
    }

    /** Speaks a short prompt using the offline TTS voice only. */
    fun speakTransient(text: String) {
        runOnMain {
            val utteranceId = "${++utteranceCounter}-transient"
            submit(PendingSpeech(text, utteranceId, completing = false))
        }
    }

    /** Stops speech immediately, drops any pending utterance, and invalidates active callbacks. */
    fun interrupt() {
        runOnMain {
            cancelTimeout()
            val hadActive = activeUtteranceId != null
            activeUtteranceId = null
            activeUtteranceCompleting = false
            pending = null
            try {
                engine?.stop()
            } catch (e: Exception) {
                Log.w(TAG, "TTS stop failed", e)
            }
            abandonAudioFocus()
            if (hadActive || speechActive) {
                setSpeechActive(false)
            }
        }
    }

    /** Re-checks installed offline English voices, e.g. when returning from Android Settings. */
    fun refreshOfflineVoice() {
        runOnMain {
            if (!ready) return@runOnMain
            val available = applyOfflineEnglishVoice()
            announceAvailability(available)
            if (!available && activeUtteranceId != null) {
                val id = activeUtteranceId!!
                finishActiveUtterance(id)
            }
        }
    }

    /** Retries a failed TTS initialization. Does nothing when already ready or initializing. */
    fun retryInitialize() {
        runOnMain {
            if (ready || initializing) return@runOnMain
            start()
        }
    }

    fun shutdown() {
        cancelTimeout()
        activeUtteranceId = null
        activeUtteranceCompleting = false
        pending = null
        ready = false
        initializing = false
        abandonAudioFocus()
        if (speechActive) {
            speechActive = false
            listener.onSpeechActiveChanged(false)
        }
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
            if (dropped != null && dropped.completing) {
                listener.onCompletingSpeechFinished(dropped.utteranceId)
            }
            setSpeechActive(false)
            return
        }
        ready = true
        initFailed = false
        try {
            engine?.setAudioAttributes(speechAudioAttributes)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to set TTS audio attributes", e)
        }
        installListener()
        val available = applyOfflineEnglishVoice()
        announceAvailability(available)
        val queued = pending
        pending = null
        if (queued != null) {
            if (available) {
                enqueueNow(queued)
            } else if (queued.completing) {
                listener.onCompletingSpeechFinished(queued.utteranceId)
            }
        }
    }

    private fun installListener() {
        engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (utteranceId == null) return
                runOnMain {
                    if (activeUtteranceId == utteranceId) {
                        setSpeechActive(true)
                    }
                }
            }

            override fun onDone(utteranceId: String?) {
                if (utteranceId != null) runOnMain { finishActiveUtterance(utteranceId) }
            }

            @Suppress("DEPRECATION")
            override fun onError(utteranceId: String?) {
                if (utteranceId != null) runOnMain { finishActiveUtterance(utteranceId) }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                if (utteranceId != null) runOnMain { finishActiveUtterance(utteranceId) }
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                if (utteranceId != null) runOnMain { finishActiveUtterance(utteranceId) }
            }
        })
    }

    /**
     * Picks ONLY an installed offline English voice (`!isNetworkConnectionRequired`).
     * Never falls back to `setLanguage(Locale.US)`, which may resolve to a network voice.
     */
    private fun applyOfflineEnglishVoice(): Boolean {
        val tts = engine ?: return false
        val voices: Set<Voice>? = try {
            tts.voices
        } catch (e: Exception) {
            Log.w(TAG, "Unable to list TTS voices", e)
            null
        }
        val offlineEnglish = voices.orEmpty().filter { voice ->
            voice.locale.language.equals("en", ignoreCase = true) && !voice.isNetworkConnectionRequired
        }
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
        return false
    }

    private fun submit(speech: PendingSpeech) {
        val tts = engine
        if (!ready || tts == null) {
            if (initFailed) {
                if (speech.completing) listener.onCompletingSpeechFinished(speech.utteranceId)
            } else {
                pending = speech
            }
            return
        }
        if (offlineVoiceAvailable != true) {
            // Strictly offline: do not speak when no offline English voice is installed.
            if (speech.completing) listener.onCompletingSpeechFinished(speech.utteranceId)
            return
        }
        enqueueNow(speech)
    }

    private fun enqueueNow(speech: PendingSpeech) {
        val tts = engine
        if (!ready || tts == null || offlineVoiceAvailable != true) {
            if (speech.completing) listener.onCompletingSpeechFinished(speech.utteranceId)
            return
        }
        cancelTimeout()
        activeUtteranceId = speech.utteranceId
        activeUtteranceCompleting = speech.completing
        setSpeechActive(true)
        armTimeout(speech.utteranceId, if (speech.completing) COMPLETING_TIMEOUT_MS else TRANSIENT_TIMEOUT_MS)

        interruptTalkBackIfActive()
        requestAudioFocus()

        val result = try {
            tts.speak(speech.text, TextToSpeech.QUEUE_FLUSH, Bundle(), speech.utteranceId)
        } catch (e: Exception) {
            Log.w(TAG, "TTS speak failed", e)
            TextToSpeech.ERROR
        }
        if (result == TextToSpeech.ERROR) {
            finishActiveUtterance(speech.utteranceId)
        }
    }

    private fun finishActiveUtterance(utteranceId: String) {
        if (activeUtteranceId != utteranceId) return
        val wasCompleting = activeUtteranceCompleting
        activeUtteranceId = null
        activeUtteranceCompleting = false
        cancelTimeout()
        if (pending?.utteranceId == utteranceId) pending = null
        abandonAudioFocus()
        setSpeechActive(false)
        if (wasCompleting) {
            listener.onCompletingSpeechFinished(utteranceId)
        }
    }

    private fun setSpeechActive(active: Boolean) {
        if (speechActive == active) return
        speechActive = active
        listener.onSpeechActiveChanged(active)
    }

    private fun armTimeout(utteranceId: String, timeoutMs: Long) {
        speechTimeoutJob?.cancel()
        speechTimeoutJob = scope.launch {
            delay(timeoutMs)
            runOnMain { finishActiveUtterance(utteranceId) }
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

    private fun interruptTalkBackIfActive() {
        val am = accessibilityManager ?: return
        try {
            val spokenEnabled = am.isEnabled && (
                am.isTouchExplorationEnabled ||
                    am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_SPOKEN).isNotEmpty()
                )
            if (spokenEnabled) {
                am.interrupt()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to interrupt accessibility speech", e)
        }
    }

    private fun requestAudioFocus() {
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val request = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(speechAudioAttributes)
                    .setOnAudioFocusChangeListener(focusChangeListener, mainHandler)
                    .build()
                    .also { focusRequest = it }
                hasAudioFocus = am.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            } else {
                @Suppress("DEPRECATION")
                hasAudioFocus = am.requestAudioFocus(
                    focusChangeListener,
                    AudioManager.STREAM_NOTIFICATION,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
                ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }
        } catch (e: Exception) {
            Log.w(TAG, "Audio focus request failed", e)
        }
    }

    private fun abandonAudioFocus() {
        if (!hasAudioFocus) return
        hasAudioFocus = false
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { am.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(focusChangeListener)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Audio focus abandon failed", e)
        }
    }

    private fun runOnMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else mainHandler.post(action)
    }

    companion object {
        private const val TAG = "MedReadSpeech"
        private const val COMPLETING_TIMEOUT_MS = 20_000L
        private const val TRANSIENT_TIMEOUT_MS = 10_000L
    }
}
