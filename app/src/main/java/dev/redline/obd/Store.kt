package dev.redline.obd

import android.content.Context
import androidx.core.content.edit
import dev.redline.obd.core.can.Dbc
import dev.redline.obd.core.data.AlertRule
import dev.redline.obd.core.data.AppSettings
import dev.redline.obd.core.data.AutoDash
import dev.redline.obd.core.data.CustomPid
import dev.redline.obd.core.data.DashPage
import dev.redline.obd.core.data.FuelType
import dev.redline.obd.core.data.VehicleProfile
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Everything the user configures, persisted in the "redline" SharedPreferences file:
 * settings (one key per field), custom PIDs, vehicle profiles and alert rules (each a JSON array
 * under one key), and one dashboard per vehicle. The loaded DBC file is kept as filesDir/current.dbc.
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

    private val _pages = MutableStateFlow<List<DashPage>>(emptyList())
    /** The active vehicle's dashboard (see "dashboards" below). */
    val pages: StateFlow<List<DashPage>> = _pages.asStateFlow()
    private val _dashIsAuto = MutableStateFlow(true)

    private val _custom = MutableStateFlow(loadCustom())
    val customPids: StateFlow<List<CustomPid>> = _custom.asStateFlow()

    /** Change settings with a copy function, e.g. `store.update { it.copy(imperial = false) }`. */
    fun update(f: (AppSettings) -> AppSettings) {
        val before = _settings.value.activeProfile
        val s = f(_settings.value)
        _settings.value = s
        prefs.edit {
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
        }
        if (s.activeProfile != before) refreshDash()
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

    // ------------------------------------------------------------------ dashboards (one per vehicle)

    /**
     * Each vehicle profile has its own dashboard. It starts on Auto (pages built by [AutoDash] from
     * the sensors that car reported the last time it was connected) and becomes a stored, editable
     * layout once customized. [pages] is always the active vehicle's dashboard; switching vehicle
     * switches it.
     *
     * Stored as two JSON objects keyed by profile id: "dashboards" (customized layouts only) and
     * "detected" (supported PIDs last seen, which Auto is built from).
     */
    private val customDash: MutableMap<String, List<DashPage>> = loadCustomDash()
    private val detected: MutableMap<String, Set<Int>> = loadDetected()
    /** Sensors of the simulator while it's connected. Never saved, so it can't overwrite a real car's. */
    private var simulated: Set<Int>? = null

    /** True while the active vehicle's dashboard is the Auto one. */
    val dashIsAuto: StateFlow<Boolean> get() = _dashIsAuto

    private fun autoPages(p: VehicleProfile, live: Boolean) =
        AutoDash.build((if (live) simulated else null) ?: detected[p.id], p)

    /** The dashboard of any vehicle, customized or Auto. */
    @Synchronized fun pagesFor(profileId: String): List<DashPage> {
        val p = _profiles.value.firstOrNull { it.id == profileId } ?: return emptyList()
        return customDash[p.id] ?: autoPages(p, live = p.id == activeProfile().id)
    }

    @Synchronized private fun refreshDash() {
        val p = activeProfile()
        val custom = customDash[p.id]
        _dashIsAuto.value = custom == null
        _pages.value = custom ?: autoPages(p, live = true)
    }

    private fun saveDash() {
        val o = JSONObject()
        for ((id, pages) in customDash) o.put(id, DashFile.pagesToJson(pages))
        prefs.edit { putString("dashboards", o.toString()) }
    }

    /**
     * Save the active vehicle's dashboard. If it was on Auto, this is what customizes it: from now
     * on it's a stored layout that no longer follows the detected sensors.
     */
    @Synchronized fun setPages(p: List<DashPage>) {
        customDash[activeProfile().id] = p
        saveDash(); refreshDash()
    }

    /** Turn the Auto layout into this vehicle's own editable copy. */
    @Synchronized fun customizeDash() { if (_dashIsAuto.value) setPages(DashFile.copy(_pages.value)) }

    /** Drop the active vehicle's customized layout and go back to Auto. */
    @Synchronized fun resetDashToAuto() {
        customDash.remove(activeProfile().id)
        saveDash(); refreshDash()
    }

    /** Replace the active vehicle's dashboard with a copy of another vehicle's. */
    @Synchronized fun copyDashFrom(profileId: String) {
        val src = pagesFor(profileId)
        if (src.isNotEmpty()) setPages(DashFile.copy(src))
    }

    /**
     * Called when a car has been connected and its sensor list read. Auto dashboards are rebuilt
     * from it. With [remember] false (the simulator) it only lasts until [clearSimulated].
     */
    @Synchronized fun setDetected(supported: Set<Int>, remember: Boolean = true) {
        if (remember) {
            simulated = null
            val id = activeProfile().id
            if (detected[id] != supported) {
                detected[id] = supported
                val o = JSONObject()
                for ((k, v) in detected) o.put(k, JSONArray(v.sorted()))
                prefs.edit { putString("detected", o.toString()) }
            }
        } else simulated = supported
        refreshDash()
    }

    /** The sensor list remembered for a saved car from the last time it was connected, if any. */
    @Synchronized fun detectedFor(profileId: String): Set<Int>? = detected[profileId]

    @Synchronized fun clearSimulated() { if (simulated != null) { simulated = null; refreshDash() } }

    /**
     * Layouts by profile id. Versions before 0.5.0 had one dashboard for every vehicle ("pages");
     * it becomes the dashboard of the vehicle that was active, and the others start on Auto.
     */
    private fun loadCustomDash(): MutableMap<String, List<DashPage>> {
        val out = HashMap<String, List<DashPage>>()
        val raw = prefs.getString("dashboards", null)
        if (raw != null) runCatching {
            val o = JSONObject(raw)
            for (id in o.keys()) runCatching { out[id] = DashFile.pagesFromJson(o.getJSONArray(id)) }
        } else prefs.getString("pages", null)?.let { legacy ->
            runCatching { out[prefs.getString("activeProfile", "default") ?: "default"] = DashFile.pagesFromJson(JSONArray(legacy)) }
        }
        return out
    }

    private fun loadDetected(): MutableMap<String, Set<Int>> {
        val out = HashMap<String, Set<Int>>()
        runCatching {
            val o = JSONObject(prefs.getString("detected", null) ?: return out)
            for (id in o.keys()) { val a = o.getJSONArray(id); out[id] = (0 until a.length()).map { a.getInt(it) }.toSet() }
        }
        return out
    }

    companion object {
        /** Short random id for pages, tiles, PIDs and rules. Only needs to be unique within this install. */
        fun newId() = UUID.randomUUID().toString().take(8)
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
        prefs.edit { putString("custom", arr.toString()) }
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
            put("turbo", p.turbo); put("year", p.year); put("spec", p.spec); put("voltageOffset", p.voltageOffset)
        })
        prefs.edit { putString("profiles", arr.toString()) }
        // A deleted vehicle takes its dashboard with it; a changed one (turbo ticked) may change Auto.
        synchronized(this) {
            val ids = l.map { it.id }.toSet()
            if (customDash.keys.retainAll(ids)) saveDash()
            detected.keys.retainAll(ids)
        }
        refreshDash()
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
                        turbo = o.optBoolean("turbo"), year = o.optInt("year"), spec = o.optString("spec"),
                        voltageOffset = o.optDouble("voltageOffset", 0.0),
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
        prefs.edit { putString("alerts", arr.toString()) }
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

    private val dbcFile get() = File(context.filesDir, "current.dbc")
    private val _dbc = MutableStateFlow(loadDbc())
    val dbc: StateFlow<Dbc?> = _dbc.asStateFlow()

    /**
     * Load a DBC file (or remove it with null). The text is kept so it survives restarts and re-parsed on
     * launch.
     */
    fun setDbc(name: String, text: String?) {
        if (text == null) { dbcFile.delete(); prefs.edit { remove("dbcName") }; _dbc.value = null; return }
        dbcFile.writeText(text)
        prefs.edit { putString("dbcName", name) }
        _dbc.value = Dbc.parse(name, text)
    }

    private fun loadDbc(): Dbc? = runCatching {
        if (!dbcFile.exists()) null else Dbc.parse(prefs.getString("dbcName", "DBC") ?: "DBC", dbcFile.readText())
    }.getOrNull()

    // Everything the dashboard depends on is loaded by now.
    init { refreshDash() }
}
