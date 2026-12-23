package dev.redline.obd.core.data

/**
 * The Auto dashboard: pages laid out from the sensors a car actually reports, so every gauge on
 * it shows something. A car is on Auto until its owner customizes it (Store.customizeDash).
 *
 * It's rebuilt whenever the sensor list or the vehicle profile changes. Tile and page ids are
 * derived from their content, so a rebuild that changes nothing leaves the layout untouched.
 *
 * To change what Auto shows, edit the three candidate lists below. Each list is in priority
 * order; a page takes the first [take] candidates the car supports.
 */
object AutoDash {
    private class Pick(
        val key: String, val style: TileStyle, val wide: Boolean = false,
        val warn: Double? = null, val alarm: Double? = null,
        /** Extra condition on top of "the car supports it". */
        val only: (VehicleProfile, Set<Int>) -> Boolean = { _, _ -> true },
    )

    private val DRIVE = listOf(
        Pick("01.0C", TileStyle.DIAL),
        Pick("01.0D", TileStyle.DIAL),
        Pick("calc.boost", TileStyle.DIAL, only = { p, _ -> p.turbo }),
        Pick("calc.boostest", TileStyle.DIAL, only = { p, _ -> p.turbo }),
        Pick("01.05", TileStyle.BAR, warn = 104.0, alarm = 112.0),
        Pick("01.5B", TileStyle.BAR),
        Pick("calc.economy", TileStyle.DIGITAL),
        Pick("adapter.voltage", TileStyle.DIGITAL),
        Pick("j1939.oilpress", TileStyle.DIGITAL),
        Pick("01.5C", TileStyle.DIGITAL),
        Pick("01.04", TileStyle.BAR),
        Pick("01.11", TileStyle.BAR),
        Pick("01.0F", TileStyle.DIGITAL),
    )
    private val ENGINE = listOf(
        Pick("01.04", TileStyle.BAR),
        Pick("01.11", TileStyle.BAR),
        Pick("01.0E", TileStyle.DIGITAL),
        Pick("01.0F", TileStyle.DIGITAL),
        Pick("01.06", TileStyle.GRAPH, wide = true),
        Pick("01.10", TileStyle.DIGITAL),
        Pick("calc.maf", TileStyle.DIGITAL),
        Pick("01.0B", TileStyle.DIGITAL, only = { p, _ -> !p.turbo }),
        Pick("01.07", TileStyle.DIGITAL),
        Pick("calc.afr", TileStyle.DIGITAL),
        Pick("01.5C", TileStyle.DIGITAL),
        Pick("01.0A", TileStyle.DIGITAL),
        Pick("01.23", TileStyle.DIGITAL),
        Pick("01.3C", TileStyle.DIGITAL),
        Pick("calc.power", TileStyle.DIGITAL),
        Pick("calc.torque", TileStyle.DIGITAL),
    )
    private val TRIP = listOf(
        Pick("trip.distance", TileStyle.DIGITAL),
        Pick("trip.time", TileStyle.DIGITAL),
        Pick("trip.economy", TileStyle.DIGITAL),
        Pick("trip.avgspeed", TileStyle.DIGITAL),
        Pick("trip.fuel", TileStyle.DIGITAL),
        Pick("calc.fuelrate", TileStyle.DIGITAL),
        Pick("01.2F", TileStyle.BAR),
        Pick("calc.range", TileStyle.DIGITAL),
        Pick("01.0D", TileStyle.GRAPH, wide = true),
    )

    /** What a car is assumed to report before it has ever been connected. */
    private val TYPICAL = setOf(0x04, 0x05, 0x06, 0x07, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11)

    /**
     * Build the pages for a car that reports [supported] (null if it has never been connected).
     * Pages that would hold fewer than two gauges are left out.
     */
    fun build(supported: Set<Int>?, p: VehicleProfile): List<DashPage> {
        val sup = supported ?: if (p.turbo) TYPICAL + 0x0B else TYPICAL
        fun ok(c: Pick) = c.only(p, sup) && MetricCatalog.find(c.key, emptyList())?.let { MetricCatalog.available(it, sup) } == true
        fun page(name: String, from: List<Pick>, take: Int, skip: Set<String> = emptySet()): DashPage {
            val tiles = from.filter { it.key !in skip && ok(it) }.take(take)
                .map { Tile("auto-$name-${it.key}", it.key, it.style, it.wide, it.warn, it.alarm) }
            return DashPage("auto-$name", name, tiles)
        }
        val drive = page("Drive", DRIVE, 6)
        val engine = page("Engine", ENGINE, 8, skip = drive.tiles.map { it.key }.toSet())
        val trip = page("Trip", TRIP, 9)
        return listOf(drive, engine, trip).filter { it.tiles.size >= 2 }
    }
}
