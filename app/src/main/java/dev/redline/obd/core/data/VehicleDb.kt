package dev.redline.obd.core.data

import dev.redline.obd.core.perf.FuelModel
import java.io.InputStream
import java.util.Locale
import java.util.zip.GZIPInputStream

/**
 * The list behind the year / make / model picker: US-market cars and light trucks from the EPA's
 * fuel economy data, bundled as assets/vehicles.bin (built by tools/build_vehicle_db.py, which
 * documents the columns).
 *
 * The EPA data gives the engine, fuel and official mpg exactly. It has no weight, drag or tank
 * size, so [profile] estimates those from the size class and the mpg rating. They only feed the
 * dyno, expected fuel use and range, and the user can correct them under "Edit details".
 */
class VehicleDb private constructor(private val all: List<Entry>) {

    class Entry(
        val year: Int, val make: String, val model: String, val litres: Double, val cylinders: Int,
        /** G petrol, P petrol (premium), D diesel, E E85. */
        val fuel: Char,
        /** N naturally aspirated, T turbo, S supercharged. */
        val forced: Char,
        val sizeClass: Int, val mpg: Int, val transmission: String,
    ) {
        val turbo get() = forced != 'N'

        /** "2.3 L 5-cyl turbo · Manual 5-spd", as shown in the picker's last step and on the car. */
        val spec: String get() = buildString {
            append(String.format(Locale.US, "%.1f L %d-cyl", litres, cylinders))
            if (forced == 'T') append(" turbo") else if (forced == 'S') append(" supercharged")
            when (fuel) { 'D' -> append(" diesel"); 'P' -> append(", premium fuel"); 'E' -> append(" E85") }
            append(" · ").append(transmission)
        }
    }

    val years: List<Int> = all.map { it.year }.distinct().sortedDescending()
    fun makes(year: Int): List<String> = all.filter { it.year == year }.map { it.make }.distinct().sorted()
    fun models(year: Int, make: String): List<String> = all.filter { it.year == year && it.make == make }.map { it.model }.distinct().sorted()
    fun options(year: Int, make: String, model: String): List<Entry> =
        all.filter { it.year == year && it.make == make && it.model == model }.sortedWith(compareBy({ it.litres }, { it.forced }, { it.transmission }))

    companion object {
        fun load(gz: InputStream): VehicleDb = GZIPInputStream(gz).bufferedReader().useLines { lines ->
            val names = HashMap<String, String>() // makes and models repeat thousands of times; share the strings
            fun shared(s: String) = names.getOrPut(s) { s }
            VehicleDb(lines.mapNotNull { line ->
                val c = line.split('\t')
                if (c.size < 10) return@mapNotNull null
                runCatching {
                    Entry(c[0].toInt(), shared(c[1]), shared(c[2]), c[3].toDouble(), c[4].toInt(), c[5][0], c[6][0], c[7].toInt(), c[8].toInt(), shared(c[9]))
                }.getOrNull()
            }.toList())
        }

        /** Typical weight with a driver (kg) and drag area Cd·A (m²) for each EPA size class. */
        private val CLASS = arrayOf(
            1450.0 to 0.58, // 0 two-seaters
            1200.0 to 0.56, // 1 minicompact
            1230.0 to 0.60, // 2 subcompact
            1330.0 to 0.62, // 3 compact
            1580.0 to 0.65, // 4 midsize
            1850.0 to 0.70, // 5 large
            1450.0 to 0.64, // 6 small estate
            1700.0 to 0.69, // 7 midsize and large estate
            1750.0 to 0.90, // 8 small pickup
            2350.0 to 1.15, // 9 standard pickup
            1750.0 to 0.85, // 10 small SUV
            2350.0 to 1.05, // 11 standard SUV
            2050.0 to 0.95, // 12 minivan
            2500.0 to 1.30, // 13 van
            1950.0 to 0.95, // 14 special purpose
        )

        /**
         * A vehicle profile for [e]. Exact: name, engine size, fuel, turbo. Estimated:
         *  - weight: the size class's typical weight, nudged up or down with engine size;
         *  - drag area: typical for the size class;
         *  - tank: enough for about 400 miles at the EPA combined rating, which is what most cars are built around;
         *  - fuel model calibration: scaled so the physics model gives the EPA rating on a mixed test
         *    cycle, until the owner sets a baseline from a real drive.
         */
        fun profile(e: Entry, id: String, vin: String = ""): VehicleProfile {
            val (weight, cdA) = CLASS.getOrElse(e.sizeClass) { CLASS[4] }
            val fuel = when (e.fuel) { 'D' -> FuelType.DIESEL; 'E' -> FuelType.E85; else -> FuelType.GASOLINE }
            val epaL100 = 235.215 / e.mpg
            val base = VehicleProfile(
                id = id, name = "${e.year} ${e.make} ${e.model}", fuelType = fuel, displacementL = e.litres,
                volumetricEfficiency = if (e.turbo) 0.90 else 0.85,
                tankL = Math.round((400 * 1.609 / 100 * epaL100).coerceIn(30.0, 140.0)).toDouble(),
                weightKg = Math.round(weight * (0.90 + 0.05 * e.litres).coerceIn(0.92, 1.2) / 10) * 10.0,
                cdA = cdA, vin = vin, turbo = e.turbo, year = e.year, spec = e.spec,
            )
            val model = FuelModel.referenceL100(base)
            return base.copy(
                fuelModelFactor = if (model > 0) Math.round((epaL100 / model).coerceIn(0.6, 1.7) * 100) / 100.0 else 1.0,
                fuelBaseline = "$EPA_BASELINE ${e.mpg} mpg",
            )
        }

        /** [VehicleProfile.fuelBaseline] starts with this when the calibration came from the EPA rating. */
        const val EPA_BASELINE = "EPA rating,"
    }
}
