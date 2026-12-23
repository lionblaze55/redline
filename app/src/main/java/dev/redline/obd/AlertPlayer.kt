/* Sounds and speaks alerts when an alert rule trips. */
package dev.redline.obd

import android.media.AudioManager
import android.media.ToneGenerator
import android.speech.tts.TextToSpeech
import dev.redline.obd.core.AlertEvent
import dev.redline.obd.core.data.MetricCatalog
import dev.redline.obd.core.data.UnitFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Plays a tone and/or speaks when an alert threshold is crossed, e.g. "Coolant temperature high,
 * 232 degrees". Text-to-speech is created on the first alert, not at startup, so it costs nothing
 * for people who never set an alert.
 */
class AlertPlayer(private val app: RedlineApp) {
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val tone by lazy { runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90) }.getOrNull() }

    fun start(scope: CoroutineScope) {
        scope.launch {
            app.obd.alerts.collect { e -> withContext(Dispatchers.Main) { play(e) } }
        }
    }

    /** The spoken text for an alert. Unit symbols are replaced with words so TTS reads them naturally. */
    fun describe(e: AlertEvent): String {
        val s = app.store.settings.value
        val fmt = UnitFormatter(s)
        val m = MetricCatalog.find(e.rule.key, app.store.customPids.value) ?: return "Alert"
        val unitWord = when (fmt.unit(m)) {
            "°F" -> "degrees"; "°C" -> "degrees"; "V" -> "volts"; "mph" -> "miles per hour"; "km/h" -> "kilometres per hour"
            "psi" -> "p s i"; "rpm" -> "r p m"; "%" -> "percent"; else -> fmt.unit(m)
        }
        return "${m.name} ${if (e.rule.above) "high" else "low"}, ${fmt.format(m, e.value)} $unitWord"
    }

    private fun play(e: AlertEvent) {
        val s = app.store.settings.value
        if (s.alertSounds) tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 400)
        if (s.alertVoice) {
            val text = describe(e)
            val t = tts
            if (t == null) {
                tts = TextToSpeech(app) { status ->
                    ttsReady = status == TextToSpeech.SUCCESS
                    if (ttsReady) { tts?.language = Locale.getDefault(); speak(text) }
                }
            } else if (ttsReady) speak(text)
        }
    }

    private fun speak(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "alert-${System.nanoTime()}")
    }
}
