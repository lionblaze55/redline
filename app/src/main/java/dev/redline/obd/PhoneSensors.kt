/* The phone's own sensors as live values: GPS speed, altitude and position, barometer altitude and the G-meter. */
package dev.redline.obd

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.altitude.AltitudeConverter
import android.os.Build
import android.os.Bundle
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import dev.redline.obd.core.obd.Calculated
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Phone sensors that feed the same pipeline as the car: GPS speed and altitude (plus the route,
 * recorded as gps.lat/gps.lon for the log map) and a G-meter from the accelerometer.
 *
 * Reference counted: anything that needs the sensors calls [acquire] with its own name and
 * [release] when done (the service while connected, the performance screen while open), and the
 * sensors run only while at least one user remains. That keeps GPS off, and the battery happy,
 * when nobody needs it.
 */
class PhoneSensors(private val app: RedlineApp) : LocationListener, SensorEventListener {
    private val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val sm = app.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private var gpsOn = false
    private var accelOn = false
    private val users = HashSet<String>()

    // G-meter state
    private var gravity = FloatArray(3)
    private var hasLinear = false
    private var smoothLong = 0f
    private var smoothLat = 0f
    private var zeroLong = 0f
    private var zeroLat = 0f
    private var lastPublish = 0L

    // Barometer state. Pressure gives altitude changes accurate to about a metre, far steadier than
    // GPS altitude, but its absolute level drifts with the weather. So we take the shape from the
    // barometer and slowly pull its level towards GPS altitude (over a few minutes) whenever GPS
    // has a fix. Without GPS it still reads relative height, which is all grade and climb need.
    private var baroOn = false
    private var smoothHpa = Double.NaN
    private var baroOffset = Double.NaN
    private var anchorWeight = 0.0
    private var baroSince = 0L
    private var lastBaroPublish = 0L
    private var lastBaroRaw = Double.NaN
    private val baroListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val hpa = e.values[0].toDouble()
            if (hpa < 300 || hpa > 1100) return
            smoothHpa = if (smoothHpa.isNaN()) hpa else smoothHpa + 0.15 * (hpa - smoothHpa)
            val now = System.currentTimeMillis()
            if (now - lastBaroPublish < 1000) return
            lastBaroPublish = now
            val raw = SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, smoothHpa.toFloat()).toDouble()
            lastBaroRaw = raw
            app.obd.setBaroRaw(raw)
            // Until GPS has given the barometer its level, the reading can be 30 m or more off (it assumes
            // standard weather). With GPS on, wait up to 20 s for that before showing it.
            if (baroOffset.isNaN() && gpsOn && now - baroSince < 20_000) return
            val alt = raw + (baroOffset.takeIf { !it.isNaN() } ?: 0.0)
            app.obd.publishExternal(mapOf(Calculated.BARO_ALT.key to alt))
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }


    fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @Synchronized fun acquire(who: String) { users += who; update() }
    @Synchronized fun release(who: String) { users -= who; update() }

    /** Start or stop GPS and the accelerometer to match current users, settings and permissions. */
    @SuppressLint("MissingPermission")
    @Synchronized fun update() {
        val s = app.store.settings.value
        val want = users.isNotEmpty()
        val wantGps = want && s.gpsLogging && hasLocationPermission()
        if (wantGps && !gpsOn) {
            runCatching {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 0f, this, Looper.getMainLooper())
                gpsOn = true
            }
        } else if (!wantGps && gpsOn) {
            lm.removeUpdates(this); gpsOn = false
        }
        val wantAccel = want && s.gSensor
        if (wantAccel && !accelOn) {
            val lin = sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
            val acc = lin ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            if (acc != null) {
                hasLinear = lin != null
                sm.registerListener(this, acc, SensorManager.SENSOR_DELAY_GAME)
                accelOn = true
            }
        } else if (!wantAccel && accelOn) {
            sm.unregisterListener(this); accelOn = false
        }
        // The barometer needs no permission and uses very little power, so it runs whenever
        // anything is connected, giving grade and climb even with GPS logging off.
        if (want && !baroOn) {
            sm.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let {
                sm.registerListener(baroListener, it, SensorManager.SENSOR_DELAY_NORMAL)
                baroOn = true; baroSince = System.currentTimeMillis()
            }
        } else if (!want && baroOn) {
            sm.unregisterListener(baroListener); baroOn = false; smoothHpa = Double.NaN
            app.obd.setBaroRaw(Double.NaN)
        }
    }

    /**
     * Treat the current reading as zero (car stationary on level ground). Corrects for a phone mount
     * that isn't perfectly upright.
     */
    fun calibrate() { zeroLong = smoothLong + zeroLong; zeroLat = smoothLat + zeroLat }

    /**
     * GPS reports height above a mathematical ellipsoid, which differs from height above sea level
     * by up to 100 m depending on where you are (about 30 m across the eastern US). Android 14 and
     * later can convert it; the conversion reads a data file the first time, so it runs off the main
     * thread. Older versions keep the ellipsoid height.
     */
    override fun onLocationChanged(l: Location) {
        if (Build.VERSION.SDK_INT >= 34 && l.hasAltitude() && !l.hasMslAltitude()) {
            app.scope.launch(Dispatchers.IO) {
                runCatching { mslConverter.addMslAltitudeToLocation(app, l) }
                withContext(Dispatchers.Main) { onFix(l) }
            }
        } else onFix(l)
    }

    @delegate:RequiresApi(34)
    private val mslConverter by lazy { AltitudeConverter() }

    private fun onFix(l: Location) {
        val out = HashMap<String, Double>()
        if (l.hasSpeed()) out[Calculated.GPS_SPEED.key] = l.speed * 3.6
        if (l.hasAltitude()) {
            val alt = if (Build.VERSION.SDK_INT >= 34 && l.hasMslAltitude()) l.mslAltitudeMeters else l.altitude
            out[Calculated.GPS_ALT.key] = alt
            // Give the barometer its level from GPS. The first fixes after start-up are often tens of
            // metres out, so each fix is weighted by how accurate GPS says its height is, and the level
            // is the weighted average so far. Once settled, new fixes only nudge it (weather drift).
            val vAcc = if (Build.VERSION.SDK_INT >= 26 && l.hasVerticalAccuracy()) l.verticalAccuracyMeters.toDouble()
                else if (l.hasAccuracy()) l.accuracy * 1.5 else 30.0
            if (!lastBaroRaw.isNaN() && vAcc < 40) {
                val target = alt - lastBaroRaw
                val w = 1.0 / (vAcc.coerceAtLeast(2.0) * vAcc.coerceAtLeast(2.0))
                anchorWeight += w
                baroOffset = if (baroOffset.isNaN()) target else baroOffset + (w / anchorWeight).coerceAtLeast(0.005) * (target - baroOffset)
            }
        }
        app.obd.publishExternal(out)
        app.obd.record(mapOf("gps.lat" to l.latitude, "gps.lon" to l.longitude))
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    /**
     * Turn raw acceleration into longitudinal and lateral g. We prefer the linear-acceleration sensor
     * (gravity already removed); otherwise a low-pass filter estimates gravity. Values are smoothed
     * and published at most 10 times a second.
     */
    override fun onSensorChanged(e: SensorEvent) {
        val a = if (hasLinear) e.values.copyOf() else {
            // Remove gravity with a low-pass filter when there's no linear-acceleration sensor.
            for (i in 0..2) gravity[i] = 0.9f * gravity[i] + 0.1f * e.values[i]
            FloatArray(3) { e.values[it] - gravity[it] }
        }
        // Phone faces the driver: forward is out of the back of the phone (-Z).
        val long = -a[2] / 9.81f
        val lat = when (app.store.settings.value.phoneMount) {
            1 -> -a[1] / 9.81f   // landscape, top of phone to the left
            2 -> a[1] / 9.81f    // landscape, top to the right
            else -> a[0] / 9.81f // portrait
        }
        smoothLong = 0.85f * smoothLong + 0.15f * (long - zeroLong)
        smoothLat = 0.85f * smoothLat + 0.15f * (lat - zeroLat)
        val now = System.currentTimeMillis()
        if (now - lastPublish >= 100) {
            lastPublish = now
            app.obd.publishExternal(mapOf(Calculated.G_LONG.key to smoothLong.toDouble(), Calculated.G_LAT.key to smoothLat.toDouble()))
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
