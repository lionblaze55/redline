package dev.redline.obd.core.data

import java.io.BufferedWriter
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties

/**
 * Fixed-size ring buffer of (time, value) samples for sparklines and live graphs. 900 samples is
 * about a minute at typical poll rates. Primitive arrays and no allocation per sample, because
 * every live value is added here on every poll.
 */
class History(private val capacity: Int = 900) {
    private val t = LongArray(capacity)
    private val v = FloatArray(capacity)
    private var head = 0
    private var size = 0

    @Synchronized fun add(time: Long, value: Float) {
        t[head] = time; v[head] = value
        head = (head + 1) % capacity
        if (size < capacity) size++
    }

    /** Samples newer than [since], oldest first. */
    @Synchronized fun snapshot(since: Long = 0): Pair<LongArray, FloatArray> {
        val start = (head - size + capacity) % capacity
        var n = 0
        for (i in 0 until size) if (t[(start + i) % capacity] >= since) n++
        val ot = LongArray(n); val ov = FloatArray(n)
        var j = 0
        for (i in 0 until size) {
            val idx = (start + i) % capacity
            if (t[idx] >= since) { ot[j] = t[idx]; ov[j] = v[idx]; j++ }
        }
        return ot to ov
    }

    @Synchronized fun clear() { head = 0; size = 0 }
}

/** The metadata of one recorded drive, shown in the Logs list. Distances in km, fuel in litres. */
data class SessionSummary(
    val id: String,
    val start: Long,
    val durationS: Long,
    val distanceKm: Double,
    val fuelL: Double,
    val maxSpeedKmh: Double,
    val vehicle: String,
    val adapter: String,
    val protocol: String,
    val keys: List<String>,
    val sizeBytes: Long,
    /**
     * Which of the user's vehicles this drive belongs to: the profile's id, or
     * [SessionStore.SIMULATOR]. Empty on drives recorded before 0.5.1 (the Logs screen then falls
     * back to matching the VIN). [carName] is the name at the time, kept for cars deleted since.
     */
    val carId: String = "",
    val carName: String = "",
) {
    val title: String get() = SimpleDateFormat("EEE d MMM · HH:mm", Locale.getDefault()).format(Date(start))
}

/** A loaded recording: every key's samples as (milliseconds since start, value) arrays. */
class SessionData(val summary: SessionSummary, val series: Map<String, Pair<LongArray, FloatArray>>)

/**
 * Drive recordings, stored in the app's private files folder (filesDir/sessions).
 *
 * Each session is two files named after its start time (e.g. 20261211-153000):
 *  - <id>.csv: long-format samples, one per line: `t_ms,key,value` where t_ms is milliseconds
 *    since the start and value is in canonical units. Long format means the set of logged values
 *    can change mid-drive (switching dashboard pages) without breaking anything.
 *  - <id>.properties: summary (start, duration, distance, fuel, max speed, VIN, which vehicle,
 *    adapter, protocol and the list of keys). Rewritten every few seconds while recording, so a crash or
 *    force-stop still leaves a usable log.
 */
class SessionStore(private val dir: File) {
    init { dir.mkdirs() }

    /** Writes one session. Thread-safe: values arrive from the poll loop and the phone sensors. */
    inner class Recorder internal constructor(val id: String, private val start: Long) {
        private val data = File(dir, "$id.csv")
        private val writer: BufferedWriter = data.bufferedWriter()
        private var lastFlush = System.currentTimeMillis()
        private val keys = LinkedHashSet<String>()
        var maxSpeed = 0.0
        var distanceKm = 0.0
        var fuelL = 0.0
        var vehicle = ""
        var adapter = ""
        var protocol = ""
        /** The vehicle this drive belongs to; see [SessionSummary.carId]. */
        var carId = ""
        var carName = ""
        private var closed = false

        init { writer.write("t_ms,key,value\n") }

        @Synchronized fun record(time: Long, key: String, value: Double) {
            if (closed || value.isNaN() || value.isInfinite()) return
            keys += key
            try {
                writer.write((time - start).toString()); writer.write(","); writer.write(key); writer.write(",")
                writer.write(if (value == Math.rint(value) && kotlin.math.abs(value) < 1e9) value.toLong().toString() else String.format(Locale.US, "%.4f", value))
                writer.write("\n")
                val now = System.currentTimeMillis()
                if (now - lastFlush > 3_000) { writer.flush(); lastFlush = now; writeMeta(now) }
            } catch (e: IOException) {
                // Storage full or gone. Stop recording rather than let the error reach the poll loop,
                // where it would look like a lost connection and trigger reconnects.
                closed = true
                runCatching { writer.close() }
            }
        }

        /**
         * Close the recording. Sessions under 15 seconds or with no data are deleted, so a quick
         * connect/disconnect doesn't leave clutter. [endMs] is when the drive ended, which is earlier
         * than now when the car was switched off a while before the recording is closed.
         */
        @Synchronized fun finish(endMs: Long = System.currentTimeMillis()): SessionSummary? {
            if (closed) return null
            closed = true
            runCatching { writer.flush(); writer.close() }
            val now = endMs
            if (now - start < 15_000 || keys.isEmpty()) {
                // Too short to be useful (a quick connect/disconnect); don't clutter the list.
                data.delete(); File(dir, "$id.properties").delete(); return null
            }
            writeMeta(now)
            return summary(id)
        }

        private fun writeMeta(now: Long) {
            val p = Properties()
            p["start"] = start.toString()
            p["duration"] = ((now - start) / 1000).toString()
            p["distance"] = distanceKm.toString()
            p["fuel"] = fuelL.toString()
            p["maxSpeed"] = maxSpeed.toString()
            p["vehicle"] = vehicle
            p["adapter"] = adapter
            p["protocol"] = protocol
            p["carId"] = carId
            p["car"] = carName
            p["keys"] = keys.joinToString(";")
            File(dir, "$id.properties").outputStream().use { p.store(it, "Redline session") }
        }
    }

    /** Start a new recording, named after the current time. */
    fun startRecording(): Recorder {
        val now = System.currentTimeMillis()
        val base = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))
        // Two recordings can start in the same second (a quick reconnect); never overwrite the first.
        var id = base; var n = 2
        while (File(dir, "$id.csv").exists()) id = "$base-${n++}"
        return Recorder(id, now)
    }

    /** All recordings, newest first. */
    fun list(): List<SessionSummary> =
        dir.listFiles { f -> f.name.endsWith(".properties") }.orEmpty()
            .mapNotNull { summary(it.nameWithoutExtension) }
            .sortedByDescending { it.start }

    fun summary(id: String): SessionSummary? {
        val pf = File(dir, "$id.properties")
        if (!pf.exists()) return null
        val p = Properties()
        runCatching { pf.inputStream().use { p.load(it) } }.onFailure { return null }
        return SessionSummary(
            id = id,
            start = p.getProperty("start")?.toLongOrNull() ?: pf.lastModified(),
            durationS = p.getProperty("duration")?.toLongOrNull() ?: 0,
            distanceKm = p.getProperty("distance")?.toDoubleOrNull() ?: 0.0,
            fuelL = p.getProperty("fuel")?.toDoubleOrNull() ?: 0.0,
            maxSpeedKmh = p.getProperty("maxSpeed")?.toDoubleOrNull() ?: 0.0,
            vehicle = p.getProperty("vehicle") ?: "",
            adapter = p.getProperty("adapter") ?: "",
            protocol = p.getProperty("protocol") ?: "",
            keys = p.getProperty("keys")?.split(';')?.filter { it.isNotBlank() } ?: emptyList(),
            sizeBytes = File(dir, "$id.csv").length(),
            carId = p.getProperty("carId") ?: "",
            carName = p.getProperty("car") ?: "",
        )
    }

    /** Move a finished drive to another vehicle. Only the summary file changes. */
    fun setCar(id: String, carId: String, carName: String) {
        val pf = File(dir, "$id.properties")
        if (!pf.exists()) return
        val p = Properties()
        runCatching {
            pf.inputStream().use { p.load(it) }
            p["carId"] = carId; p["car"] = carName
            pf.outputStream().use { p.store(it, "Redline session") }
        }
    }

    companion object {
        /** [SessionSummary.carId] of drives recorded on the built-in simulator. */
        const val SIMULATOR = "simulator"
        /** Finest time step of an exported CSV. */
        private const val ROW_MS = 50L
    }

    /** Read a whole recording into memory, for the log viewer, replay and export. */
    fun load(id: String): SessionData? {
        val s = summary(id) ?: return null
        val f = File(dir, "$id.csv")
        if (!f.exists()) return null
        val tmp = HashMap<String, Pair<ArrayList<Long>, ArrayList<Float>>>()
        f.useLines { lines ->
            lines.drop(1).forEach { line ->
                val a = line.indexOf(','); val b = line.indexOf(',', a + 1)
                if (a <= 0 || b <= a) return@forEach
                val t = line.substring(0, a).toLongOrNull() ?: return@forEach
                val v = line.substring(b + 1).toFloatOrNull() ?: return@forEach
                val e = tmp.getOrPut(line.substring(a + 1, b)) { ArrayList<Long>() to ArrayList() }
                e.first += t; e.second += v
            }
        }
        return SessionData(s, tmp.mapValues { (_, p) -> p.first.toLongArray() to p.second.toFloatArray() })
    }

    fun delete(id: String) {
        File(dir, "$id.csv").delete(); File(dir, "$id.properties").delete()
    }

    /**
     * Wide CSV for spreadsheets: one column per sensor in display units, and a row whenever something new
     * was read. Readings within the same twentieth of a second (one reply from the car often holds six,
     * and the calculated values follow a moment later) share a row.
     * Between samples the last value is carried forward, but only for about four times that sensor's
     * usual gap between samples (at least 5 s). After that the cell is left empty, so a sensor that
     * stopped being read (another page was on screen, or the engine was switched off) shows as a gap
     * instead of a value that looks frozen.
     *
     * [info] is written first as "# Label: value" lines (car, date, adapter...), so a file that has
     * been shared or archived still says which car and drive it came from.
     */
    fun exportWide(
        data: SessionData, out: File, columns: List<Triple<String, String, (Double) -> Double>>,
        info: List<Pair<String, String>> = emptyList(),
    ) {
        val series = columns.mapNotNull { (key, header, conv) -> data.series[key]?.let { Triple(header, it, conv) } }
        val times = series.flatMap { it.second.first.map { t -> (t + ROW_MS - 1) / ROW_MS * ROW_MS } }.toSortedSet()
        val idx = IntArray(series.size)
        val last = DoubleArray(series.size) { Double.NaN }
        val lastT = LongArray(series.size)
        val hold = LongArray(series.size) { i ->
            val ts = series[i].second.first
            if (ts.size < 3) Long.MAX_VALUE
            else maxOf(5_000L, 4 * LongArray(ts.size - 1) { ts[it + 1] - ts[it] }.sorted()[(ts.size - 1) / 2])
        }
        out.parentFile?.mkdirs()
        out.bufferedWriter().use { w ->
            for ((label, value) in info) if (value.isNotBlank()) w.write("# $label: ${value.replace('\n', ' ')}\n")
            w.write("time_s," + series.joinToString(",") { "\"${it.first.replace("\"", "'")}\"" } + "\n")
            for (t in times) {
                for ((i, s) in series.withIndex()) {
                    val (ts, vs) = s.second
                    while (idx[i] < ts.size && ts[idx[i]] <= t) { last[i] = vs[idx[i]].toDouble(); lastT[i] = ts[idx[i]]; idx[i]++ }
                }
                w.write(String.format(Locale.US, "%.2f", t / 1000.0))
                for ((i, s) in series.withIndex()) {
                    w.write(",")
                    if (!last[i].isNaN() && t - lastT[i] <= hold[i]) w.write(String.format(Locale.US, "%.3f", s.third(last[i])))
                }
                w.write("\n")
            }
        }
    }
}
