package dev.redline.obd.core

import dev.redline.obd.core.data.AlertRule
import dev.redline.obd.core.data.CustomPid
import dev.redline.obd.core.obd.Calculated
import dev.redline.obd.core.obd.Pids

/**
 * Which sensors are wanted right now: [screen] ones somebody is looking at (or that an alert or a
 * calculated value needs), and [rest], everything else the car has, which is read too while a drive
 * is being recorded so the log holds all of it. [PollScheduler] decides the order.
 *
 * Kept apart from ObdManager because it is pure: the same inputs always give the same plan, which
 * makes "why is this sensor (not) being read?" something a unit test can answer.
 */
class PollPlan(val screen: List<Int>, val customs: List<CustomPid>, val rest: List<Int>) {
    val pids: Set<Int> = (screen + rest).toSet()

    companion object {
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
         * Sensors with an enabled alert in [alerts] count as on screen, otherwise the alert couldn't
         * fire (CAN signals excepted, since listening for those replaces polling).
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
            val screen = wanted.filter { it in supported }
            val rest = if (recording) supported.filter { it in Pids.byPid && it !in wanted }.sorted() else emptyList()
            return PollPlan(screen, customs.filter { it.key in all }, rest)
        }
    }
}

/**
 * One request to the car: either up to six standard PIDs, or one custom PID. [halfPair] is set when
 * engine speed was asked for on its own and airflow comes in the next request: nothing should be
 * calculated from the two until then.
 */
class PollRequest(val pids: List<Int>, val custom: CustomPid? = null, val halfPair: Boolean = false)

/**
 * Decides what the next request asks for. One rule for every car: each sensor has an interval, and
 * the sensor that has waited longest compared with its interval goes first.
 *
 *  - Engine speed with airflow, and road speed, have the shortest interval. Boost, power, fuel and
 *    distance are all worked out from them. Airflow always goes with engine speed (in the same
 *    request, or the very next one), because boost worked out from readings taken a second apart
 *    is wrong whenever the revs are changing.
 *  - Other sensors on screen come next, then the ones that are only being recorded.
 *  - A sensor whose value isn't changing waits up to [MAX_BACKOFF] times longer, until it moves. So
 *    a warm coolant gauge doesn't hold up the throttle, and nobody has to list which sensors are slow.
 *
 * A modern car answers up to six sensors per request, so nearly everything is read several times a
 * second. An older one answers one at a time, and the same rule shares out its three or four
 * readings a second.
 */
class PollScheduler {
    private var turn = 0L
    private var airNext: Int? = null
    private val asked = HashMap<String, Long>()
    private val backoff = HashMap<String, Int>()
    private val last = HashMap<String, Double>()

    /** The next request, holding up to [max] sensors. Null if nothing is wanted. */
    fun next(plan: PollPlan, max: Int): PollRequest? {
        turn++
        val air = AIRFLOW.firstOrNull { it in plan.pids && RPM in plan.pids }
        airNext?.let { airNext = null; if (it == air) return PollRequest(listOf(it)) }
        class Item(val key: String, val pid: Int, val custom: CustomPid?, interval: Int) {
            val urgency = asked[key]?.let { (turn - it).toDouble() / interval } ?: Double.MAX_VALUE
        }
        fun pid(pid: Int, base: Int): Item {
            val key = key(pid)
            return Item(key, pid, null, if (pid in LEAD) 1 else base * (backoff[key] ?: 1))
        }
        val items = (plan.screen.map { pid(it, ON_SCREEN) } +
            plan.customs.map { Item(it.key, 0, it, ON_SCREEN * (backoff[it.key] ?: 1)) } +
            plan.rest.map { pid(it, RECORDED) }).filter { it.custom != null || it.pid != air }.sortedByDescending { it.urgency }
        val first = items.firstOrNull() ?: return null
        // A custom PID, or one whose reply length isn't known, can't share a request.
        fun alone(i: Item) = i.custom != null || Pids.dataLength(i.pid) == null
        val room = max.coerceIn(1, 6)
        var chosen = if (alone(first)) listOf(first) else items.filterNot(::alone).take(room)
        val withAir = air != null && chosen.any { it.pid == RPM }
        if (withAir && room > 1) chosen = chosen.filter { it.pid == RPM } + chosen.filter { it.pid != RPM }.take(room - 2)
        for (i in chosen) asked[i.key] = turn
        if (first.custom != null) return PollRequest(emptyList(), first.custom)
        val pids = chosen.map { it.pid }
        if (!withAir) return PollRequest(pids)
        if (room > 1) return PollRequest(pids + air!!)
        airNext = air
        return PollRequest(pids, halfPair = true)
    }

    /** The reading that came back for [key]; null if the car didn't answer for it. */
    fun result(key: String, value: Double?) {
        val moved = value != null && last[key] != value
        if (value != null) last[key] = value
        backoff[key] = if (moved) 1 else minOf((backoff[key] ?: 1) * 2, MAX_BACKOFF)
    }

    /** Forget everything, for a new connection. */
    fun reset() { turn = 0; airNext = null; asked.clear(); backoff.clear(); last.clear() }

    companion object {
        private const val RPM = 0x0C
        /** Engine speed and road speed. */
        val LEAD = listOf(RPM, 0x0D)
        /** What goes with engine speed: the airflow meter, or manifold pressure on cars without one. */
        private val AIRFLOW = listOf(0x10, 0x0B)
        private const val ON_SCREEN = 2
        private const val RECORDED = 3
        private const val MAX_BACKOFF = 4
        fun key(pid: Int) = "01.%02X".format(pid)
    }
}
