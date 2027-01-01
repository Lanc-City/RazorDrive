package com.razor.drive.data.voice

import android.content.Context
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Log
import androidx.annotation.StringRes
import com.razor.drive.R
import com.razor.drive.model.DeFlockCamera
import com.razor.drive.model.RoadAlertCategory
import java.util.Locale

/** Speaks a short warning when the driver approaches a DeFlock camera or a live road alert. */
interface AlertVoice {
    /** Announces one approaching DeFlock camera. Speaks a short warning, or plays a chime. */
    fun announceCameraAhead(camera: DeFlockCamera)

    /** Announces one approaching live road alert of [category]. Speaks a short warning, or plays a chime. */
    fun announceRoadAlert(category: RoadAlertCategory)
}

/** Short spoken phrase for an approaching live road alert of [category]. */
@StringRes
fun alertSpeechRes(category: RoadAlertCategory): Int = when (category) {
    RoadAlertCategory.POLICE -> R.string.alert_speech_police
    RoadAlertCategory.SPEED_CAMERA -> R.string.alert_speech_speed_camera
    RoadAlertCategory.CRASH -> R.string.alert_speech_crash
    RoadAlertCategory.HAZARD -> R.string.alert_speech_hazard
    RoadAlertCategory.ROADWORKS -> R.string.alert_speech_roadworks
    RoadAlertCategory.CLOSURE -> R.string.alert_speech_closure
    RoadAlertCategory.TRAFFIC_JAM -> R.string.alert_speech_traffic_jam
}

/**
 * [AlertVoice] backed by Android [TextToSpeech]. The speech engine is created once and set to US
 * English. When the engine is not ready yet, or cannot use that language, a short notification tone
 * plays instead. Use from the main thread only.
 */
class AndroidAlertVoice(context: Context) : AlertVoice {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var initStatus: Int? = null
    private var speechReady = false

    init {
        val engine = TextToSpeech(appContext) { status ->
            initStatus = status
            configureSpeech()
        }
        tts = engine
        configureSpeech()
    }

    override fun announceCameraAhead(camera: DeFlockCamera) {
        Log.i(TAG, "Alert voice camera id=${camera.id}")
        speak(appContext.getString(R.string.camera_ahead_speech))
    }

    override fun announceRoadAlert(category: RoadAlertCategory) {
        Log.i(TAG, "Alert voice road category=${category.name}")
        speak(appContext.getString(alertSpeechRes(category)))
    }

    /** Releases the speech engine. */
    fun shutdown() {
        speechReady = false
        tts?.shutdown()
        tts = null
    }

    private fun speak(text: String) {
        val engine = tts
        if (speechReady && engine != null) {
            val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID)
            if (result == TextToSpeech.SUCCESS) return
        }
        playChime()
    }

    private fun configureSpeech() {
        val engine = tts ?: return
        if (initStatus != TextToSpeech.SUCCESS) return
        val language = engine.setLanguage(Locale.US)
        speechReady = language != TextToSpeech.LANG_MISSING_DATA && language != TextToSpeech.LANG_NOT_SUPPORTED
    }

    private fun playChime() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { playChime() }
            return
        }
        runCatching {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            RingtoneManager.getRingtone(appContext, uri)?.play()
            Log.i(TAG, "Alert voice fallback chime")
        }
    }

    private companion object {
        const val UTTERANCE_ID = "proximity-alert"
        const val TAG = "RazorDriveVoice"
    }
}
