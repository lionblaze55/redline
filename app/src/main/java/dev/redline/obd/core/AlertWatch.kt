package dev.redline.obd.core

import dev.redline.obd.core.data.AlertRule
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/** Fired when a value crosses an alert threshold. */
data class AlertEvent(val rule: AlertRule, val value: Double, val time: Long)

/**
 * Notices when a value crosses an alert's threshold.
 *
 * Each rule fires once on crossing, then stays quiet until the value has come back 2% past the
 * threshold, so a value hovering around the limit doesn't beep continuously.
 *
 * Playing the sound is AlertPlayer's job, and showing the banner is AlertBanner's.
 */
class AlertWatch {
    // Rule id -> currently past its threshold. Checked from the poll loop and from phone-sensor
    // callbacks, so it must be thread-safe.
    private val tripped = ConcurrentHashMap<String, Boolean>()

    /** The alerts set off by these new readings. */
    fun check(rules: List<AlertRule>, update: Map<String, Double>, time: Long): List<AlertEvent> = rules.mapNotNull { r ->
        val v = update[r.key]?.takeIf { r.enabled && !it.isNaN() } ?: return@mapNotNull null
        val margin = abs(r.threshold) * 0.02
        val over = if (r.above) v >= r.threshold else v <= r.threshold
        val clear = if (r.above) v < r.threshold - margin else v > r.threshold + margin
        val was = tripped[r.id] == true
        if (clear && was) tripped[r.id] = false
        if (over && !was) { tripped[r.id] = true; AlertEvent(r, v, time) } else null
    }

    /** Forget what has fired, so a new connection starts fresh. */
    fun reset() = tripped.clear()
}
