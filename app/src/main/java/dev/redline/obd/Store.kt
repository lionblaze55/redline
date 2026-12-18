package dev.redline.obd

import android.content.Context
import dev.redline.obd.core.can.Dbc
import dev.redline.obd.core.data.AlertRule
import dev.redline.obd.core.data.AppSettings
import dev.redline.obd.core.data.VehicleProfile
import dev.redline.obd.core.data.CustomPid
import dev.redline.obd.core.data.DashPage
import dev.redline.obd.core.data.EconomyUnit
import dev.redline.obd.core.data.FuelType
import dev.redline.obd.core.data.PressureUnit
import dev.redline.obd.core.data.ThemeMode
import dev.redline.obd.core.data.Tile
import dev.redline.obd.core.data.TileStyle
import dev.redline.obd.core.obd.ObdProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Everything the user configures, persisted in the "redline" SharedPreferences file:
 * settings (one key per field), and dashboard pages, custom PIDs, vehicle profiles and alert rules
 * (each a JSON array under one key). The loaded DBC file is kept as filesDir/current.dbc.
 *
 * Each kind of data is exposed as a StateFlow, so Compose screens and the ObdManager always see
 * the latest value, and every setter writes through to disk immediately.
 *
 * Format changes must stay backwards compatible: readers use optX() with defaults for anything
 * that might be missing, and fall back to defaults if a value can't be parsed at all, so an
 * update can never leave someone with a crashing app.
 */
class Store(private val context: Context) {
    private val prefs = context.getSharedPreferences("redline", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _pages = MutableStateFlow(loadPages())
    val pages: StateFlow<List<DashPage>> = _pages.asStateFlow()

    private val _custom = MutableStateFlow(loadCustom())
    val customPids: StateFlow<List<CustomPid>> = _custom.asStateFlow()

    /** Change settings with a copy function, e.g. `store.update { it.copy(imperial = false) }`. */
    fun update(f: (AppSettings) -> AppSettings) {
        val s = f(_settings.value)
        _settings.value = s
        prefs.edit().apply {
            putBoolean("imperial", s.imperial)
            putString("pressure", s.pressureUnit.name)
            putString("economy", s.economyUnit.name)
            putString("theme", s.theme.name)
            putString("protocol", s.protocol.name)
            putInt("adaptive", s.adaptiveTiming)
            putBoolean("multiPid", s.multiPid)
            putBoolean("targetEngine", s.targetEngine)
            putBoolean("fastResponses", s.fastResponses)
            putBoolean("slowAdapter", s.slowAdapter)
            putString("customInit", s.customInit)
            putBoolean("autoReconnect", s.autoReconnect)
            putBoolean("autoConnect", s.autoConnect)
            putBoolean("dashOnConnect", s.dashboardOnConnect)
            putBoolean("keepScreenOn", s.keepScreenOn)
            putBoolean("record", s.recordSessions)
            putBoolean("hud", s.hudMirror)
            putString("lastTarget", s.lastTarget)
            putString("activeProfile", s.activeProfile)
            putBoolean("gps", s.gpsLogging)
            putBoolean("gsensor", s.gSensor)
            putInt("mount", s.phoneMount)
            putBoolean("alertSounds", s.alertSounds)
            putBoolean("alertVoice", s.alertVoice)
            putString("autoStartDevice", s.autoStartDevice)
            putString("autoStartDeviceName", s.autoStartDeviceName)
            putBoolean("autoStop", s.autoStopOnDisconnect)
            putBoolean("broadcast", s.broadcastValues)
            putString("uploadUrl", s.uploadUrl)
            putInt("uploadInterval", s.uploadIntervalS)
            putString("widgetKeys", s.widgetKeys.joinToString(","))
            putString("pinnedSensors", s.pinnedSensors.joinToString(","))
            putString("hiddenSensors", s.hiddenSensors.joinToString(","))
            putBoolean("checkUpdatesOnLaunch", s.checkUpdatesOnLaunch)
            putBoolean("updatePopup", s.updatePopup)
        }.apply()
    }

    private inline fun <reified E : Enum<E>> enumPref(key: String, def: E): E =
        prefs.getString(key, null)?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: def

    /**
     * Every field falls back to AppSettings' default when its key is missing (fresh install or older
     * version).
     */
    private fun loadSettings(): AppSettings {
        val d = AppSettings()
        return AppSettings(
            imperial = prefs.getBoolean("imperial", d.imperial),
            pressureUnit = enumPref("pressure", d.pressureUnit),
            economyUnit = enumPref("economy", d.economyUnit),
            theme = enumPref("theme", d.theme),
            protocol = enumPref("protocol", d.protocol),
            adaptiveTiming = prefs.getInt("adaptive", d.adaptiveTiming),
            multiPid = prefs.getBoolean("multiPid", d.multiPid),
            targetEngine = prefs.getBoolean("targetEngine", d.targetEngine),
            fastResponses = prefs.getBoolean("fastResponses", d.fastResponses),
            slowAdapter = prefs.getBoolean("slowAdapter", d.slowAdapter),
            customInit = prefs.getString("customInit", d.customInit) ?: "",
            autoReconnect = prefs.getBoolean("autoReconnect", d.autoReconnect),
            autoConnect = prefs.getBoolean("autoConnect", d.autoConnect),
            dashboardOnConnect = prefs.getBoolean("dashOnConnect", d.dashboardOnConnect),
            keepScreenOn = prefs.getBoolean("keepScreenOn", d.keepScreenOn),
            recordSessions = prefs.getBoolean("record", d.recordSessions),
            hudMirror = prefs.getBoolean("hud", d.hudMirror),
            lastTarget = prefs.getString("lastTarget", null),
            activeProfile = prefs.getString("activeProfile", d.activeProfile) ?: d.activeProfile,
            gpsLogging = prefs.getBoolean("gps", d.gpsLogging),
            gSensor = prefs.getBoolean("gsensor", d.gSensor),
            phoneMount = prefs.getInt("mount", d.phoneMount),
            alertSounds = prefs.getBoolean("alertSounds", d.alertSounds),
            alertVoice = prefs.getBoolean("alertVoice", d.alertVoice),
            autoStartDevice = prefs.getString("autoStartDevice", "") ?: "",
            autoStartDeviceName = prefs.getString("autoStartDeviceName", "") ?: "",
            autoStopOnDisconnect = prefs.getBoolean("autoStop", d.autoStopOnDisconnect),
            broadcastValues = prefs.getBoolean("broadcast", d.broadcastValues),
            uploadUrl = prefs.getString("uploadUrl", "") ?: "",
            uploadIntervalS = prefs.getInt("uploadInterval", d.uploadIntervalS),
            widgetKeys = prefs.getString("widgetKeys", null)?.split(',')?.filter { it.isNotBlank() } ?: d.widgetKeys,
            pinnedSensors = prefs.getString("pinnedSensors", "")!!.split(',').filter { it.isNotBlank() },
            hiddenSensors = prefs.getString("hiddenSensors", "")!!.split(',').filter { it.isNotBlank() }.toSet(),
            checkUpdatesOnLaunch = prefs.getBoolean("checkUpdatesOnLaunch", d.checkUpdatesOnLaunch),
            updatePopup = prefs.getBoolean("updatePopup", d.updatePopup),
        )
    }

    // ------------------------------------------------------------------ dashboards

    /** Save dashboard pages: [{id, name, tiles: [{id, key, style, wide, warn?, alarm?}]}]. */
    fun setPages(p: List<DashPage>) {
        _pages.value = p
        val arr = JSONArray()
        for (page in p) {
            val tiles = JSONArray()
            for (t in page.tiles) tiles.put(JSONObject().apply {
                put("id", t.id); put("key", t.key); put("style", t.style.name); put("wide", t.wide)
                t.warn?.let { put("warn", it) }; t.alarm?.let { put("alarm", it) }
            })
            arr.put(JSONObject().apply { put("id", page.id); put("name", page.name); put("tiles", tiles) })
        }
        prefs.edit().putString("pages", arr.toString()).apply()
    }

    private fun loadPages(): List<DashPage> {
        val raw = prefs.getString("pages", null) ?: return defaultPages()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val ta = o.getJSONArray("tiles")
                DashPage(o.getString("id"), o.getString("name"), (0 until ta.length()).map { j ->
                    val t = ta.getJSONObject(j)
                    Tile(
                        id = t.getString("id"), key = t.getString("key"),
                        style = runCatching { TileStyle.valueOf(t.getString("style")) }.getOrDefault(TileStyle.DIAL),
                        wide = t.optBoolean("wide"),
                        warn = if (t.has("warn")) t.getDouble("warn") else null,
                        alarm = if (t.has("alarm")) t.getDouble("alarm") else null,
                    )
                })
            }
        }.getOrElse { defaultPages() }
    }

    companion object {
        /** Short random id for pages, tiles, PIDs and rules. Only needs to be unique within this install. */
        fun newId() = UUID.randomUUID().toString().take(8)

        /** The three pages a new install starts with: Drive, Engine and Trip. */
        fun defaultPages(): List<DashPage> = listOf(
            DashPage(newId(), "Drive", listOf(
                Tile(newId(), "01.0C", TileStyle.DIAL, alarm = 6000.0),
                Tile(newId(), "01.0D", TileStyle.DIAL),
                Tile(newId(), "calc.boost", TileStyle.DIAL),
                Tile(newId(), "01.05", TileStyle.BAR, warn = 104.0, alarm = 112.0),
                Tile(newId(), "calc.economy", TileStyle.DIGITAL),
                Tile(newId(), "adapter.voltage", TileStyle.DIGITAL),
            )),
            DashPage(newId(), "Engine", listOf(
                Tile(newId(), "01.04", TileStyle.BAR),
                Tile(newId(), "01.11", TileStyle.BAR),
                Tile(newId(), "01.0E", TileStyle.DIGITAL),
                Tile(newId(), "01.0F", TileStyle.DIGITAL),
                Tile(newId(), "01.06", TileStyle.GRAPH, wide = true),
                Tile(newId(), "01.10", TileStyle.DIGITAL),
                Tile(newId(), "01.07", TileStyle.DIGITAL),
            )),
            DashPage(newId(), "Trip", listOf(
                Tile(newId(), "trip.distance", TileStyle.DIGITAL),
                Tile(newId(), "trip.time", TileStyle.DIGITAL),
                Tile(newId(), "trip.economy", TileStyle.DIGITAL),
                Tile(newId(), "trip.avgspeed", TileStyle.DIGITAL),
                Tile(newId(), "trip.fuel", TileStyle.DIGITAL),
                Tile(newId(), "calc.fuelrate", TileStyle.DIGITAL),
                Tile(newId(), "01.0D", TileStyle.GRAPH, wide = true),
            )),
        )
    }

    // ------------------------------------------------------------------ custom PIDs

    fun setCustom(list: List<CustomPid>) {
        _custom.value = list
        val arr = JSONArray()
        for (c in list) arr.put(JSONObject().apply {
            put("id", c.id); put("name", c.name); put("short", c.short); put("request", c.request)
            put("header", c.header); put("equation", c.equation); put("min", c.min); put("max", c.max)
            put("unit", c.unit); put("decimals", c.decimals)
        })
        prefs.edit().putString("custom", arr.toString()).apply()
    }

    private fun loadCustom(): List<CustomPid> {
        val raw = prefs.getString("custom", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                CustomPid(
                    o.getString("id"), o.getString("name"), o.optString("short"), o.getString("request"),
                    o.optString("header"), o.getString("equation"), o.optDouble("min", 0.0), o.optDouble("max", 100.0),
                    o.optString("unit"), o.optInt("decimals", 1),
                )
            }
        }.getOrElse { emptyList() }
    }

    // ------------------------------------------------------------------ vehicle profiles

    private val _profiles = MutableStateFlow(loadProfiles())
    val profiles: StateFlow<List<VehicleProfile>> = _profiles.asStateFlow()

    /** The profile selected in Vehicles, or the first one if the selection was deleted. */
    fun activeProfile(): VehicleProfile =
        _profiles.value.firstOrNull { it.id == settings.value.activeProfile } ?: _profiles.value.first()

    fun setProfiles(list: List<VehicleProfile>) {
        val l = list.ifEmpty { listOf(VehicleProfile("default", "My car")) }
        _profiles.value = l
        val arr = JSONArray()
        for (p in l) arr.put(JSONObject().apply {
            put("id", p.id); put("name", p.name); put("fuel", p.fuelType.name); put("disp", p.displacementL)
            put("ve", p.volumetricEfficiency); put("tank", p.tankL); put("weight", p.weightKg); put("cda", p.cdA)
            put("crr", p.rollingResistance); put("vin", p.vin)
            put("fuelFactor", p.fuelModelFactor); put("fuelBaseline", p.fuelBaseline)
        })
        prefs.edit().putString("profiles", arr.toString()).apply()
    }

    /**
     * Versions before profiles existed stored only a global fuel type; it's carried into the default profile.
     */
    private fun loadProfiles(): List<VehicleProfile> {
        val raw = prefs.getString("profiles", null)
        val legacyFuel = prefs.getString("fuel", null)?.let { n -> FuelType.entries.firstOrNull { it.name == n } } ?: FuelType.GASOLINE
        val parsed = raw?.let {
            runCatching {
                val arr = JSONArray(it)
                (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    VehicleProfile(
                        id = o.getString("id"), name = o.getString("name"),
                        fuelType = runCatching { FuelType.valueOf(o.getString("fuel")) }.getOrDefault(FuelType.GASOLINE),
                        displacementL = o.optDouble("disp", 2.0), volumetricEfficiency = o.optDouble("ve", 0.85),
                        tankL = o.optDouble("tank", 60.0), weightKg = o.optDouble("weight", 1500.0),
                        cdA = o.optDouble("cda", 0.65), rollingResistance = o.optDouble("crr", 0.015), vin = o.optString("vin"),
                        fuelModelFactor = o.optDouble("fuelFactor", 1.0), fuelBaseline = o.optString("fuelBaseline"),
                    )
                }
            }.getOrNull()
        }
        return parsed?.takeIf { it.isNotEmpty() } ?: listOf(VehicleProfile("default", "My car", fuelType = legacyFuel))
    }

    // ------------------------------------------------------------------ alerts

    private val _alerts = MutableStateFlow(loadAlerts())
    val alerts: StateFlow<List<AlertRule>> = _alerts.asStateFlow()

    fun setAlerts(list: List<AlertRule>) {
        _alerts.value = list
        val arr = JSONArray()
        for (a in list) arr.put(JSONObject().apply {
            put("id", a.id); put("key", a.key); put("above", a.above); put("t", a.threshold); put("on", a.enabled)
        })
        prefs.edit().putString("alerts", arr.toString()).apply()
    }

    /**
     * New installs start with coolant over 110 °C and battery under 11.8 V switched on, and an over-rev rule
     * switched off.
     */
    private fun loadAlerts(): List<AlertRule> {
        val raw = prefs.getString("alerts", null) ?: return listOf(
            AlertRule("coolant", "01.05", above = true, threshold = 110.0),
            AlertRule("voltage", "adapter.voltage", above = false, threshold = 11.8),
            AlertRule("rpm", "01.0C", above = true, threshold = 6500.0, enabled = false),
        )
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                AlertRule(o.getString("id"), o.getString("key"), o.getBoolean("above"), o.getDouble("t"), o.optBoolean("on", true))
            }
        }.getOrElse { emptyList() }
    }

    // ------------------------------------------------------------------ DBC (CAN signal definitions)

    private val dbcFile get() = java.io.File(context.filesDir, "current.dbc")
    private val _dbc = MutableStateFlow(loadDbc())
    val dbc: StateFlow<Dbc?> = _dbc.asStateFlow()

    /**
     * Load a DBC file (or remove it with null). The text is kept so it survives restarts and re-parsed on
     * launch.
     */
    fun setDbc(name: String, text: String?) {
        if (text == null) { dbcFile.delete(); prefs.edit().remove("dbcName").apply(); _dbc.value = null; return }
        dbcFile.writeText(text)
        prefs.edit().putString("dbcName", name).apply()
        _dbc.value = Dbc.parse(name, text)
    }

    private fun loadDbc(): Dbc? = runCatching {
        if (!dbcFile.exists()) null else Dbc.parse(prefs.getString("dbcName", "DBC") ?: "DBC", dbcFile.readText())
    }.getOrNull()
}
