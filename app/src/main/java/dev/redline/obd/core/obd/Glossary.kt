package dev.redline.obd.core.obd

/**
 * Plain-language explanations of what each value is, shown when a gauge is tapped on the dashboard.
 *
 * Keep each one to a sentence or two that a driver who has never read a service manual can follow:
 * what it measures, and what a healthy reading looks like where that can be said for most cars.
 * A value with no entry here shows only its full name. To add one, add its key to [TEXT]; values
 * that come in numbered families (oxygen sensors, catalyst temperatures) are handled in [explain].
 */
object Glossary {
    private val TEXT: Map<String, String> = mapOf(
        "01.04" to "How hard the engine is working compared with the most it could do at this speed. Around 20–40% at idle, near 100% with your foot flat.",
        "01.05" to "Temperature of the engine coolant. Most cars settle between 80 and 105 °C (175–220 °F) once warm.",
        "01.06" to "How much fuel the engine computer is adding or taking away right now to keep the mixture correct. It swings around zero all the time; that's normal.",
        "01.07" to "The correction the engine computer has learned over time. Within about ±10% is healthy. A steady high positive number means the engine runs lean and fuel is being added to make up for it, often from an air leak, a dirty airflow sensor or weak fuel delivery.",
        "01.08" to "Short term fuel trim for the second bank of cylinders (V engines only). See short fuel trim.",
        "01.09" to "Long term fuel trim for the second bank of cylinders (V engines only). See long fuel trim.",
        "01.0A" to "Fuel pressure measured at the engine.",
        "01.0B" to "Air pressure inside the intake manifold. Low at idle (the engine is pulling a vacuum), close to outside air pressure at full throttle, and above it on a turbo car making boost.",
        "01.0C" to "How fast the engine is turning, in revolutions per minute.",
        "01.0D" to "Road speed as the car's own computer measures it. The dashboard speedometer usually reads a little higher than this.",
        "01.0E" to "How many degrees before the piston reaches the top the spark fires. It rises with revs and light throttle, and drops under heavy load or if the engine detects knock.",
        "01.0F" to "Temperature of the air going into the engine. Cooler air is denser and makes more power.",
        "01.10" to "How much air the engine is taking in, measured by the airflow sensor. Fuel use and the power estimate are worked out from it.",
        "01.11" to "How far open the throttle plate is. Many cars read 10–20% at idle rather than zero.",
        "01.1F" to "How long the engine has been running since it was last started.",
        "01.21" to "Distance driven with the check engine light on.",
        "01.22" to "Fuel pressure in the rail, compared with intake manifold pressure.",
        "01.23" to "Fuel pressure in the rail that feeds the injectors.",
        "01.2C" to "How far the engine computer is asking the exhaust gas recirculation valve to open.",
        "01.2D" to "Difference between the EGR opening that was asked for and what the valve actually did.",
        "01.2E" to "How much the system that burns off fuel-tank vapour is feeding into the engine.",
        "01.2F" to "Fuel tank level as the car reports it.",
        "01.30" to "How many times the engine has warmed up fully since trouble codes were last cleared.",
        "01.31" to "Distance driven since trouble codes were last cleared, or since the battery was disconnected.",
        "01.33" to "Outside air pressure, measured by the car. It falls as you climb.",
        "01.42" to "Battery voltage as the engine computer sees it. About 13.5–14.5 V with the engine running, 12.2–12.8 V with it off.",
        "01.43" to "How full the cylinders are getting on each intake stroke. It can pass 100% on turbo engines and briefly when the throttle snaps open.",
        "01.44" to "The mixture the engine computer is aiming for. 1.00 is the chemically ideal mix; below 1 is rich (extra fuel, under hard acceleration), above 1 is lean.",
        "01.45" to "Throttle opening measured from its learned closed position, so it reads about zero at idle.",
        "01.46" to "Outside air temperature, from the car's own sensor.",
        "01.47" to "A second sensor on the throttle plate. The engine computer compares it with the first one to catch a faulty sensor.",
        "01.48" to "A third sensor on the throttle plate, used as a cross-check.",
        "01.49" to "One of the sensors on the accelerator pedal. Cars have two that read differently on purpose, so a fault can be spotted.",
        "01.4A" to "The second sensor on the accelerator pedal. It reads differently from the first on purpose.",
        "01.4B" to "A third sensor on the accelerator pedal.",
        "01.4C" to "How far the engine computer is asking the electronic throttle to open.",
        "01.4D" to "How long the engine has run with the check engine light on.",
        "01.4E" to "Engine running time since trouble codes were last cleared.",
        "01.52" to "Share of ethanol in the fuel, on flex-fuel cars.",
        "01.59" to "Fuel pressure in the rail, as an absolute pressure.",
        "01.5A" to "How far the accelerator pedal is pressed.",
        "01.5B" to "Charge left in the hybrid battery.",
        "01.5C" to "Engine oil temperature. It warms up more slowly than coolant.",
        "01.5D" to "When fuel is injected, in degrees of crankshaft rotation before the piston reaches the top.",
        "01.5E" to "Fuel the engine is using right now, reported by the car itself.",
        "01.61" to "Torque the driver is asking for, as a percentage of the engine's maximum.",
        "01.62" to "Torque the engine is making, as a percentage of its maximum.",
        "01.63" to "The engine's maximum torque, which the two torque percentages are measured against.",
        "01.6F" to "Air pressure just before the turbocharger.",
        "01.70" to "Pressure after the turbocharger, as an absolute pressure (outside air pressure included).",
        "01.78" to "Temperature of the exhaust gas.",
        "01.79" to "Exhaust gas temperature on the second bank of cylinders.",
        "01.7C" to "Temperature of the diesel particulate filter. It gets very hot while the filter is cleaning itself.",
        "01.84" to "Temperature of the intake manifold itself.",
        "01.8E" to "Torque the engine uses up overcoming its own friction.",
        "01.A4" to "The gear the transmission is in.",
        "01.A6" to "The car's odometer reading.",
        "calc.boost" to "Intake pressure compared with outside air. Negative is vacuum (engine off boost or not turbocharged); positive is boost from the turbo or supercharger.",
        "calc.boostest" to "Boost worked out from airflow, revs and engine size, for cars that don't report intake pressure. It is rough: good for seeing when the turbo comes in, not for exact numbers.",
        "calc.fuelrate" to "Fuel the engine is using right now. Worked out from airflow unless the car reports it directly.",
        "calc.economy" to "Fuel economy at this moment. It jumps around a lot; the trip figure is the one to trust.",
        "calc.afr" to "The air-to-fuel mix the engine computer is aiming for. About 14.7 parts air to 1 part petrol is ideal; lower numbers are richer.",
        "calc.power" to "A rough estimate of the power the engine is making right now, from how much air it is using. Good for comparing, not a dyno figure.",
        "calc.maf" to "Airflow worked out from intake pressure, revs and engine size, for cars without an airflow sensor.",
        "calc.range" to "How far the fuel left in the tank should take you at this trip's average consumption.",
        "calc.torque" to "Engine torque, from the percentage and maximum the car reports.",
        "calc.grade" to "How steep the road is. Positive is uphill. Measured with the phone's barometer or GPS.",
        "calc.speederror" to "How far the car's speed reading is from GPS speed, averaged while you hold a steady speed. Positive means the car reads fast.",
        "adapter.voltage" to "Battery voltage measured by the OBD adapter at the diagnostic port. About 13.5–14.5 V with the engine running. Cheap adapters often read a few tenths low.",
        "trip.distance" to "Distance driven since the trip was last reset.",
        "trip.fuel" to "Fuel used since the trip was last reset.",
        "trip.economy" to "Average fuel economy since the trip was last reset.",
        "trip.time" to "Time connected to the car since the trip was last reset.",
        "trip.avgspeed" to "Average speed since the trip was last reset, stops included.",
        "trip.climb" to "Total height climbed since the trip was last reset.",
        "trip.descent" to "Total height descended since the trip was last reset.",
        "gps.speed" to "Speed from the phone's GPS.",
        "gps.alt" to "Height above sea level from the phone's GPS.",
        "baro.alt" to "Height above sea level from the phone's barometer, which is steadier than GPS.",
        "accel.long" to "Acceleration (positive) and braking (negative), measured by the phone. Mount the phone firmly for it to mean anything.",
        "accel.lat" to "Sideways force in corners, measured by the phone.",
        "j1939.oilpress" to "Engine oil pressure, from the truck's data bus.",
    )

    private const val O2_PLACES = "Sensors before the catalytic converter are used to control the mixture; the one after it checks that the converter is working."

    /** The explanation for the value with this metric key, or null if there isn't one. */
    fun explain(key: String): String? {
        TEXT[key]?.let { return it }
        val pid = key.removePrefix("01.").takeIf { it != key }?.toIntOrNull(16) ?: return null
        return when (pid) {
            in 0x14..0x1B -> "Voltage from an oxygen sensor in the exhaust. Before the catalytic converter it flips between about 0.1 and 0.9 V several times a second; after it, a healthy converter keeps it fairly steady. $O2_PLACES"
            in 0x24..0x2B -> "The mixture the engine is actually burning, measured by a wideband oxygen sensor. 1.00 is ideal, below 1 is rich, above 1 is lean. It reads lean when you lift off and fuel is cut."
            in 0x34..0x3B -> "The raw signal from a wideband oxygen sensor. Near zero when the mixture is ideal, positive when lean, negative when rich."
            in 0x3C..0x3F -> "Temperature of the catalytic converter. Typically 400–800 °C (750–1500 °F) in normal driving."
            0x67 -> TEXT["01.05"]
            0x68 -> TEXT["01.0F"]
            else -> null
        }
    }
}
