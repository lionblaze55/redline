package dev.redline.obd.core

import dev.redline.obd.core.data.AlertRule
import dev.redline.obd.core.data.CustomPid
import dev.redline.obd.core.obd.Calculated
import dev.redline.obd.core.obd.Pids

/**
 * What one poll cycle should ask the car for: [fast] PIDs every cycle, [slow] ones (fuel level,
 * ambient temperature...) every eighth cycle, [customs] every second cycle, and a few [background]
 * ones in rotation while recording.
 *
 * Kept apart from ObdManager because it is pure: the same inputs always give the same plan, which
 * makes "why is this sensor (not) being read?" something a unit test can answer.
 */
class PollPlan(
    val fast: List<Int>, val slow: List<Int>, val customs: List<CustomPid>,
    /**
     * While a drive is being recorded: every other sensor the car has, so the log holds all of them
     * and not only what happened to be on screen. [Rotation] decides which of them get
     * the spare room in each cycle.
     */
    val background: List<Int> = emptyList(),
) {
    companion object {
        /** Read on every recorded drive whatever is on screen, so every log has the basics. */
        private val CORE = listOf(0x0C, 0x0D, 0x05, 0x04, 0x11)

        /**
         * Work out which PIDs to request.
         *
         * [keys] are the values wanted on screen right now. Standard keys ("01.xx") map straight to
         * a PID. Calculated keys pull in their inputs, choosing the best source the car supports:
         * AFR prefers commanded lambda (PID 44) over the wide-band sensor (PID 24), and fuel figures
         * use the fuel-rate PID (5E) when present, else airflow (MAF 10, or MAP/RPM/IAT for
         * speed-density). PIDs the car didn't report in [supported] are dropped, so no time is wasted
         * on NO DATA replies.
         *
         * Two things are read even when off screen: sensors with an enabled alert in [alerts]
         * (otherwise the alert couldn't fire; CAN signals excepted, since listening for those replaces
         * polling), and, while [recording], the core set plus whatever fuel use is worked out from, so
         * a drive's fuel figure covers the whole drive. While recording, every remaining sensor the
         * car supports goes in [background].
         */
        fun of(keys: Set<String>, supported: Set<Int>, customs: List<CustomPid>, alerts: List<AlertRule>, recording: Boolean): PollPlan {
            val wanted = LinkedHashSet<Int>()
            val needAir = { if (0x10 in supported) wanted += 0x10 else wanted.addAll(listOf(0x0B, 0x0C, 0x0F)) }
            val needFuel = { if (0x5E in supported) wanted += 0x5E else needAir() }
            val all = keys + alerts.filter { it.enabled && !it.key.startsWith("can.") }.map { it.key }
            for (k in all) {
                when {
                    k.startsWith("01.") -> k.substring(3).toIntOrNull(16)?.let { wanted += it }
                    k == Calculated.BOOST.key -> { wanted += 0x0B; wanted += 0x33 }
                    k == Calculated.BOOST_EST.key -> wanted.addAll(listOf(0x10, 0x0C, 0x0F, 0x33))
                    k == Calculated.AFR.key -> wanted += if (0x44 in supported) 0x44 else 0x24
                    k == Calculated.POWER.key || k == Calculated.MAF_EST.key -> needAir()
                    k == Calculated.TORQUE_EST.key -> { wanted += 0x62; wanted += 0x63 }
                    k == Calculated.RANGE.key -> { wanted += 0x2F; wanted += 0x0D; needFuel() }
                    k == Calculated.SPEED_ERROR.key || k == Calculated.GRADE.key -> wanted += 0x0D
                    k in Calculated.NEEDS_FUEL || k.startsWith("trip.") -> { needFuel(); wanted += 0x0D }
                }
            }
            if (recording) { wanted += CORE; needFuel() }
            // Airflow is asked for straight after RPM. Boost, power and fuel are worked out from the two
            // together, and on a slow K-line car readings taken half a second apart don't describe the
            // same moment when the revs are changing.
            if (0x0C in wanted && 0x10 in wanted) { wanted.remove(0x10); wanted.remove(0x0C); wanted += 0x0C; wanted += 0x10 }
            val usable = wanted.filter { it in supported }
            val slow = usable.filter { Pids.byPid[it]?.slow == true }
            val background = if (recording) supported.filter { it in Pids.byPid && it !in wanted }.sorted() else emptyList()
            return PollPlan(usable - slow.toSet(), slow, customs.filter { it.key in all }, background)
        }

        /**
         * Engine speed and airflow. On a car that answers one sensor per request these two are read
         * every cycle and everything else takes turns, see [Rotation].
         */
        val LEAD = listOf(0x0C, 0x10)

        /**
         * How many background sensors one cycle can carry when [foreground] sensors are already in it.
         * A car that answers several sensors per request ([maxBatch] > 1) has free seats in its last
         * request, which cost nothing, and gets at least a few more. A car that answers one at a time
         * gets one a cycle.
         */
        fun backgroundBudget(foreground: Int, maxBatch: Int): Int =
            if (maxBatch > 1) ((maxBatch - foreground % maxBatch) % maxBatch).let { free -> if (free >= 2) free else free + maxBatch }
            else 1

        /**
         * Split [pids] into requests of up to [max] (at most six, the CAN limit). PIDs whose reply
         * length isn't known go one per request, because a combined reply couldn't be split.
         */
        fun batches(pids: List<Int>, max: Int): List<List<Int>> {
            val known = pids.filter { Pids.dataLength(it) != null }
            return known.chunked(max.coerceIn(1, 6)) + (pids - known.toSet()).map { listOf(it) }
        }
    }
}

/**
 * Decides whose turn it is when there isn't time to read every sensor in every cycle, giving more
 * turns to the sensors that are actually changing.
 *
 * Every sensor starts equal. Each time one is read, its turn comes round sooner if the value moved
 * (throttle, fuel trim, timing, oxygen sensors while driving) and later if it didn't (coolant once
 * warm, fuel level, barometric pressure), up to [maxInterval] times less often. Nobody has to say
 * which is which, and it adapts as conditions change: coolant temperature is busy during warm-up
 * and quiet afterwards.
 *
 * Used twice. While recording, for the sensors nobody is looking at, so the log gets all of them.
 * And on older cars that answer one sensor per request (about three readings a second in total),
 * for the gauges on screen too: engine speed and airflow are read every cycle and the rest take
 * turns, so a steady coolant gauge doesn't hold up the rev counter.
 */
class Rotation(private val maxInterval: Int = 8) {
    private var turn = 0L
    private val due = HashMap<Int, Long>()
    private val interval = HashMap<Int, Int>()
    private val last = HashMap<Int, Double>()

    /** The [n] sensors from [pids] whose turn is nearest. Always fills the room there is. */
    fun pick(pids: List<Int>, n: Int): List<Int> {
        if (pids.isEmpty() || n <= 0) return emptyList()
        turn++
        return pids.sortedWith(compareBy({ due[it] ?: 0L }, { it })).take(n).onEach {
            // Until its reading comes back, assume the slowest rate, so one that never answers doesn't hog a seat.
            due[it] = turn + (interval[it] ?: 1)
        }
    }

    /** The reading that came back for [pid]; null if the car didn't answer for it. */
    fun result(pid: Int, value: Double?) {
        val moved = value != null && last[pid].let { it == null || it != value }
        if (value != null) last[pid] = value
        val next = if (moved) 1 else minOf((interval[pid] ?: 1) * 2, maxInterval)
        interval[pid] = next
        due[pid] = turn + next
    }

    fun reset() { turn = 0; due.clear(); interval.clear(); last.clear() }
}
