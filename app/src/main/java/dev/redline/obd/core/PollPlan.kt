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
     * and not only what happened to be on screen. They are read a few per cycle in rotation ([next]),
     * which costs the gauges on screen very little.
     */
    val background: List<Int> = emptyList(),
) {
    /**
     * The background sensors to read in cycle number [cycle]: [perCycle] of them, taking turns.
     * Cars that answer several sensors per request can afford more per cycle than an old K-line car
     * that answers one at a time.
     */
    fun next(cycle: Long, perCycle: Int): List<Int> {
        if (background.isEmpty() || perCycle <= 0) return emptyList()
        val n = minOf(perCycle, background.size)
        val start = ((cycle * n) % background.size).toInt()
        return List(n) { background[(start + it) % background.size] }
    }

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
         * Split [pids] into requests of up to [max] (at most six, the CAN limit). PIDs whose reply
         * length isn't known go one per request, because a combined reply couldn't be split.
         */
        fun batches(pids: List<Int>, max: Int): List<List<Int>> {
            val known = pids.filter { Pids.dataLength(it) != null }
            return known.chunked(max.coerceIn(1, 6)) + (pids - known.toSet()).map { listOf(it) }
        }
    }
}
