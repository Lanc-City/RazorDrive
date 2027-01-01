package com.razor.drive.data.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale

/**
 * Speaks turn-by-turn instructions during an active route. Use from the main thread only.
 *
 * Guidance is on by default: every active route calls [prepare] before the first instruction and
 * [speak] for each maneuver, and [stop] when the route ends.
 */
interface NavigationVoice {
    /** Makes sure the speech engine is ready before guidance begins. */
    fun prepare()

    /** Speaks an instruction now or after [delayMillis], replacing any instruction in progress. */
    fun speak(text: String, delayMillis: Long = 0L)

    /** Stops the instruction in progress, cancels a delayed one, and releases audio focus. */
    fun stop()

    companion object {
        /** Does nothing. Used where no speech engine is available, for example in unit tests. */
        val None: NavigationVoice = object : NavigationVoice {
            override fun prepare() = Unit
            override fun speak(text: String, delayMillis: Long) = Unit
            override fun stop() = Unit
        }
    }
}

/**
 * [NavigationVoice] backed by Android [TextToSpeech].
 *
 * The speech engine is created when the app starts, so it is ready long before an active route
 * begins. [prepare] creates it again if an earlier start failed. An instruction that arrives
 * before the engine is ready waits for it instead of getting lost.
 *
 * Each instruction requests transient audio focus that ducks music and releases it when the
 * instruction finishes or the route ends. Speech uses the navigation guidance audio usage. The
 * engine is app-scoped and lives until the process ends. Use from the main thread only.
 */
class AndroidNavigationVoice(context: Context) : NavigationVoice {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val guidanceAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focusRequest: AudioFocusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(guidanceAttributes)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener { }
            .build()

    private var tts: TextToSpeech? = null
    private var initStatus: Int? = null
    private var speechReady: Boolean = false
    private var pendingText: String? = null
    private var pendingSpeak: Runnable? = null
    private var activeUtteranceId: String? = null
    private var utteranceCount: Long = 0L
    private var hasAudioFocus: Boolean = false

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit

        override fun onDone(utteranceId: String?) = onUtteranceEnded(utteranceId)

        override fun onStop(utteranceId: String?, interrupted: Boolean) = onUtteranceEnded(utteranceId)

        @Suppress("OVERRIDE_DEPRECATION")
        override fun onError(utteranceId: String?) = onUtteranceEnded(utteranceId)

        override fun onError(utteranceId: String?, errorCode: Int) = onUtteranceEnded(utteranceId)
    }

    init {
        createEngine()
    }

    override fun prepare() {
        if (speechReady) return
        val failed = initStatus != null && initStatus != TextToSpeech.SUCCESS
        if (tts == null || failed) createEngine()
    }

    override fun speak(text: String, delayMillis: Long) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { speak(text, delayMillis) }
            return
        }
        cancelPendingSpeak()
        if (delayMillis > 0L) {
            val pending = Runnable {
                pendingSpeak = null
                speakNow(text)
            }
            pendingSpeak = pending
            mainHandler.postDelayed(pending, delayMillis)
        } else {
            speakNow(text)
        }
    }

    override fun stop() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { stop() }
            return
        }
        cancelPendingSpeak()
        pendingText = null
        activeUtteranceId = null
        tts?.stop()
        abandonAudioFocus()
        Log.i(TAG, "Navigation voice stopped")
    }

    /** Replaces the speech engine. Used at app start and when an earlier start failed. */
    private fun createEngine() {
        releaseEngine()
        val engine = TextToSpeech(appContext) { status ->
            mainHandler.post { onEngineInit(status) }
        }
        tts = engine
    }

    private fun releaseEngine() {
        speechReady = false
        initStatus = null
        tts?.shutdown()
        tts = null
    }

    private fun onEngineInit(status: Int) {
        initStatus = status
        Log.i(TAG, "TTS engine init status=$status")
        configureEngine()
        if (!speechReady) return
        val waiting = pendingText
        pendingText = null
        if (waiting != null) speakNow(waiting)
    }

    private fun configureEngine() {
        val engine = tts ?: return
        if (initStatus != TextToSpeech.SUCCESS) return
        engine.setAudioAttributes(guidanceAttributes)
        engine.setOnUtteranceProgressListener(progressListener)
        var language = engine.setLanguage(Locale.US)
        if (language == TextToSpeech.LANG_MISSING_DATA || language == TextToSpeech.LANG_NOT_SUPPORTED) {
            language = engine.setLanguage(Locale.ENGLISH)
        }
        speechReady = language != TextToSpeech.LANG_MISSING_DATA && language != TextToSpeech.LANG_NOT_SUPPORTED
    }

    private fun speakNow(text: String) {
        val engine = tts
        if (engine == null || !speechReady) {
            // Keep the newest instruction and speak it as soon as the engine is ready.
            pendingText = text
            prepare()
            return
        }
        val utteranceId = "razor-navigation-${++utteranceCount}"
        Log.i(TAG, "Navigation voice speak: $text")
        requestAudioFocus()
        val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (result == TextToSpeech.SUCCESS) {
            activeUtteranceId = utteranceId
        } else {
            Log.w(TAG, "TTS speak failed result=$result; rebuilding engine")
            activeUtteranceId = null
            abandonAudioFocus()
            pendingText = text
            releaseEngine()
            createEngine()
        }
    }

    private fun onUtteranceEnded(utteranceId: String?) {
        mainHandler.post {
            if (utteranceId == null || utteranceId == activeUtteranceId) {
                activeUtteranceId = null
                abandonAudioFocus()
            }
        }
    }

    private fun cancelPendingSpeak() {
        pendingSpeak?.let(mainHandler::removeCallbacks)
        pendingSpeak = null
    }

    private fun requestAudioFocus() {
        if (hasAudioFocus) return
        val result = audioManager.requestAudioFocus(focusRequest)
        hasAudioFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonAudioFocus() {
        if (!hasAudioFocus) return
        hasAudioFocus = false
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    private companion object {
        const val TAG = "RazorDriveVoice"
    }
}
