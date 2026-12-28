package dev.redline.obd.core

import dev.redline.obd.core.data.SessionData
import dev.redline.obd.core.perf.DriveAnalysis
import kotlinx.coroutines.delay

/**
 * Plays a recorded drive back in time order, as if the car were sending it now.
 * [ObdManager.startReplay] feeds the readings into the same place live ones go, so dashboards, graphs
 * and alerts behave exactly as they did on the drive.
 */
class DriveReplay(data: SessionData, private val speed: Float) {
    private class Reading(val atMs: Long, val key: String, val value: Double)

    // GPS coordinates and the raw barometer aren't gauge values, so they're left out.
    private val readings = data.series
        .filterKeys { !it.startsWith("gps.lat") && !it.startsWith("gps.lon") && it != DriveAnalysis.BARO_RAW }
        .flatMap { (key, s) -> s.first.indices.map { Reading(s.first[it], key, s.second[it].toDouble()) } }
        .sortedBy { it.atMs }

    val isEmpty: Boolean get() = readings.isEmpty()

    /**
     * Play to the end, then return. [publish] gets the readings as they come due, and [progress] how
     * far along we are, from 0 to 1. A speed of 2 plays twice as fast.
     */
    suspend fun play(publish: (Map<String, Double>) -> Unit, progress: (Float) -> Unit) {
        val end = readings.last().atMs.coerceAtLeast(1)
        val started = System.currentTimeMillis()
        var next = 0
        while (next < readings.size) {
            val position = ((System.currentTimeMillis() - started) * speed).toLong()
            val due = HashMap<String, Double>()
            while (next < readings.size && readings[next].atMs <= position) { due[readings[next].key] = readings[next].value; next++ }
            if (due.isNotEmpty()) publish(due)
            progress((position.toFloat() / end).coerceIn(0f, 1f))
            delay(50)
        }
    }
}
