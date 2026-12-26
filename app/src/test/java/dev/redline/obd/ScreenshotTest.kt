/*
 * Renders every main screen with Robolectric (native graphics) against the simulator and saves
 * PNGs to app/build/screens. Used to produce the README and website screenshots, and handy for
 * checking layout changes without a device.
 *
 * Skipped by default because it downloads an Android runtime and takes a few minutes. Run it with:
 *   ./gradlew :app:testDebugUnitTest -Pscreens=true --tests '*ScreenshotTest*'
 */
package dev.redline.obd

import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onFirst
import androidx.test.core.app.ApplicationProvider
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.data.ThemeMode
import dev.redline.obd.core.transport.ConnectTarget
import dev.redline.obd.ui.RedlineRoot
import dev.redline.obd.ui.Tab
import dev.redline.obd.ui.screens.SessionViewer
import dev.redline.obd.ui.theme.RedlineTheme
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp

/**
 * Renders real screens against the simulator and writes PNGs to app/build/screens.
 * Skipped unless run with -Pscreens=true.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h860dp-xhdpi")
class ScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val out = File(System.getProperty("user.dir"), "build/screens").apply { mkdirs() }

    private fun pump(ms: Long) {
        var left = ms
        while (left > 0) {
            Thread.sleep(100)
            rule.mainClock.advanceTimeBy(100)
            shadowOf(Looper.getMainLooper()).idle()
            left -= 100
        }
    }

    private fun shot(name: String) {
        pump(300)
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(bmp)) }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Like [shot], but also draws dialogs and menus, which live in their own windows, over the screen. */
    private fun shotWithWindows(name: String) {
        pump(300)
        val root = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        rule.runOnUiThread {
            root.draw(canvas)
            @Suppress("UNCHECKED_CAST")
            val views = Class.forName("android.view.WindowManagerGlobal").let { c ->
                val g = c.getMethod("getInstance").invoke(null)
                (c.getDeclaredField("mViews").apply { isAccessible = true }.get(g) as List<android.view.View>)
            }
            views.filter { it !== root }.forEach { v ->
                val full = v.width >= root.width && v.height >= root.height
                if (!full) canvas.drawColor(0x99000000.toInt())
                val lp = v.layoutParams as? android.view.WindowManager.LayoutParams
                // Menus are anchored (they carry x/y); dialogs are centred.
                val anchored = lp != null && (lp.gravity and android.view.Gravity.TOP) == android.view.Gravity.TOP && (lp.x != 0 || lp.y != 0)
                canvas.save()
                if (anchored) canvas.translate(lp!!.x.toFloat(), lp.y.toFloat())
                else canvas.translate(((root.width - v.width) / 2).toFloat(), ((root.height - v.height) / 2).toFloat())
                v.draw(canvas); canvas.restore()
            }
        }
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun click(text: String, substring: Boolean = false) {
        pump(200)
        rule.onAllNodesWithText(text, substring = substring).onFirst().performClick()
        pump(300)
    }

    private fun scrollTo(text: String) {
        pump(200)
        runCatching { rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(text, substring = true)) }
        pump(300)
    }

    private fun connectDemo(app: RedlineApp, legacy: Boolean = false, j1939: Boolean = false) {
        // The simulated car is a turbo petrol, so say so and the Auto dashboard shows boost.
        if (!j1939) app.store.setProfiles(listOf(dev.redline.obd.core.data.VehicleProfile("default", "My car", turbo = true)))
        app.obd.connect(ConnectTarget.Demo(legacy, j1939))
        val deadline = System.currentTimeMillis() + 40_000
        while (app.obd.state.value !is ConnState.Connected && System.currentTimeMillis() < deadline) Thread.sleep(100)
    }

    private sealed class Screen {
        data class Root(val tab: Tab, val drive: Boolean = false, val theme: ThemeMode = ThemeMode.DARK,
                        val sub: String? = null, val perfTab: Int = 0, val monitor: Boolean = false) : Screen()
        data class Session(val id: String) : Screen()
        data object Diag : Screen()
    }

    private fun screens(): Boolean = System.getProperty("screens") == "true"

    @Test fun phoneScreens() {
        Assume.assumeTrue(screens())
        rule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<RedlineApp>()
        app.store.update { it.copy(recordSessions = true) }
        connectDemo(app)
        var screen by mutableStateOf<Screen>(Screen.Root(Tab.DASH))
        rule.setContent {
            when (val s = screen) {
                is Screen.Root -> key(s) {
                    RedlineTheme(s.theme) {
                        RedlineRoot(app, onImmersive = {}, initialTab = s.tab, initialDrive = s.drive, initialSub = s.sub, perfTab = s.perfTab, autoMonitor = s.monitor)
                    }
                }
                is Screen.Session -> RedlineTheme(ThemeMode.DARK) { SessionViewer(app, s.id, onBack = {}) }
                Screen.Diag -> RedlineTheme(ThemeMode.DARK) {
                    val p = app.obd.adapterInfo!!.protocol
                    androidx.compose.foundation.layout.Column(
                        androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF0B0D10)).statusBarsPadding().padding(horizontal = 16.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())
                    ) {
                        dev.redline.obd.ui.screens.ModulesSection(app, p, autoScan = true)
                        dev.redline.obd.ui.screens.TestResultsSection(app, p, autoRead = true)
                    }
                }
            }
        }
        pump(14_000)
        shot("01-dashboard")
        // A real car Redline hasn't seen before (the question is raised directly; the simulator never asks).
        app.store.setProfiles(app.store.profiles.value + dev.redline.obd.core.data.VehicleProfile("civic", "2012 Honda Civic", spec = "1.8 L, 4 cyl, automatic"))
        app.cars.onCarIdentified("2HGFB2F50CH000000", setOf(0x0C, 0x0D), dev.redline.obd.core.transport.ConnectTarget.Wifi("192.168.0.10", 35000))
        pump(600); shotWithWindows("01d-which-car")
        app.cars.onDisconnected(); app.store.setProfiles(app.store.profiles.value.filter { it.id != "civic" }); pump(600)
        // Tapping a gauge explains it; the Engine page has the longest labels (for checking, not published).
        click("COOLANT"); shotWithWindows("01b-gauge-explained"); click("Close")
        click("Engine"); pump(1_500); shot("01c-dashboard-engine"); click("Drive"); pump(800)
        screen = Screen.Root(Tab.DASH, theme = ThemeMode.LIGHT); pump(1_500); shot("02-dashboard-light")
        // Edit mode (for checking the layout; not published).
        screen = Screen.Root(Tab.DASH); pump(800)
        rule.onNodeWithContentDescription("Choose car").performClick(); pump(600); shotWithWindows("02d-car-menu")
        rule.onAllNodesWithText("My car").onLast().performClick(); pump(400)
        rule.onNodeWithContentDescription("Dashboard options").performClick(); pump(600); shotWithWindows("02e-dash-menu")
        click("Share"); pump(400) // closes the menu; the share sheet itself doesn't exist under test
        rule.onNodeWithContentDescription("Edit layout").performClick(); pump(500); shotWithWindows("02f-customize")
        click("Customize"); pump(1_200)
        rule.onAllNodesWithContentDescription("Remove gauge").onFirst().performClick(); pump(500); shot("02b-dashboard-edit")
        rule.onNodeWithText("Undo remove").performClick(); pump(300)
        rule.onNodeWithContentDescription("Done").performClick(); pump(800)
        app.store.resetDashToAuto(); pump(500)
        screen = Screen.Root(Tab.LIVE); pump(6_000); shot("03-live")
        // Pinned and hidden sensors (not published to the site; for checking the layout).
        app.store.update { it.copy(pinnedSensors = listOf("01.05", "01.0B"), hiddenSensors = setOf("01.0F", "01.11", "01.04")) }
        pump(3_000); shot("03b-live-pinned")
        app.store.update { it.copy(pinnedSensors = emptyList(), hiddenSensors = emptySet()) }
        screen = Screen.Root(Tab.DIAG); pump(4_000); shot("04-diagnose")
        screen = Screen.Diag; pump(25_000); shot("05-modules-and-tests")
        screen = Screen.Root(Tab.MORE); pump(800); shot("07-more")
        screen = Screen.Root(Tab.MORE, sub = "PERF", perfTab = 0); pump(1_500); shot("08-performance")
        screen = Screen.Root(Tab.MORE, sub = "ALERTS"); pump(800); shot("09-alerts")
        app.store.setDbc("redline-demo.dbc", File("src/main/assets/redline-demo.dbc").readText())
        screen = Screen.Root(Tab.MORE, sub = "CAN", monitor = true); pump(4_000); shot("10-can-monitor")
        screen = Screen.Root(Tab.MORE, sub = "VEHICLES"); pump(1_500); shot("11-vehicles")
        screen = Screen.Root(Tab.MORE, sub = "INTEGRATIONS"); pump(800); shot("12-integrations")
        app.store.setCustom(dev.redline.obd.core.data.TorqueCsv.import("""
            Name,ShortName,ModeAndPID,Equation,Min Value,Max Value,Units,Header
            Transmission fluid temp,ATF,221940,A-40,-40,150,°C,7E1
            Knock retard cyl 1,KR1,22199A,signed(A)/2,-10,10,°,7E0
            Turbo wastegate duty,WG,221F45,A*100/255,0,100,%,7E0
            Battery state of charge,SOC,22F40D,(A*256+B)/100,0,100,%,7E4
        """.trimIndent()) { dev.redline.obd.Store.newId() }.pids)
        screen = Screen.Root(Tab.MORE, sub = "CUSTOM"); pump(800); shot("13-custom-pids")
        screen = Screen.Root(Tab.DASH, drive = true); pump(5_000); shot("14-drive-mode-portrait")

        app.obd.disconnect()
        pump(800)
        val id = app.obd.sessions.list().firstOrNull()?.id
        screen = Screen.Root(Tab.LOGS); pump(1_500); shot("15-logs")
        if (id != null) { screen = Screen.Session(id); pump(2_500); shot("16-session") }
    }

    /** The year / make / model picker, walked through to a 1998 Volvo S70 T5. */
    @Test fun vehiclePicker() {
        Assume.assumeTrue(screens())
        val app = ApplicationProvider.getApplicationContext<RedlineApp>()
        val fmt = dev.redline.obd.core.data.UnitFormatter(app.store.settings.value)
        var result by mutableStateOf<dev.redline.obd.core.data.VehicleProfile?>(null)
        rule.setContent {
            RedlineTheme(ThemeMode.DARK) {
                dev.redline.obd.ui.screens.VehiclePickerDialog(fmt, "", onDismiss = {}, onPicked = { result = it }, onManual = {})
            }
        }
        pump(6_000); shotWithWindows("40-picker-year")
        scrollTo("1998"); click("1998"); scrollTo("Volvo"); click("Volvo"); shotWithWindows("41-picker-model")
        click("S70"); shotWithWindows("42-picker-engine")
        click("2.3 L 5-cyl turbo, premium fuel · Manual 5-spd"); shotWithWindows("43-picker-confirm")
        rule.onAllNodesWithText("Add this car").onLast().performClick(); pump(300)
        org.junit.Assert.assertEquals("1998 Volvo S70", result?.name)
    }

    /** The Logs list with drives from two cars, the simulator and one old unassigned drive. */
    @Test fun logsByCar() {
        Assume.assumeTrue(screens())
        val app = ApplicationProvider.getApplicationContext<RedlineApp>()
        app.store.setProfiles(listOf(
            dev.redline.obd.core.data.VehicleProfile("s70", "1998 Volvo S70", turbo = true),
            dev.redline.obd.core.data.VehicleProfile("civic", "2012 Honda Civic"),
        ))
        val dir = File(app.filesDir, "sessions").apply { mkdirs() }
        val day = 86_400_000L
        val now = System.currentTimeMillis()
        listOf(
            listOf("a", now - 2 * 3_600_000, 1260, 14.2, 1.31, 96.0, "carId=s70\ncar=1998 Volvo S70"),
            listOf("b", now - day, 2400, 31.0, 2.02, 113.0, "carId=civic\ncar=2012 Honda Civic"),
            listOf("c", now - 2 * day, 540, 4.1, 0.52, 61.0, "carId=s70\ncar=1998 Volvo S70"),
            listOf("d", now - 3 * day, 90, 1.8, 0.12, 120.0, "carId=simulator\ncar=Simulator"),
            listOf("e", now - 9 * day, 1500, 18.5, 1.6, 104.0, ""),
        ).forEach { r ->
            val id = r[0]; val start = r[1]; val dur = r[2]; val km = r[3]; val fuel = r[4]; val top = r[5]; val car = r[6]
            File(dir, "$id.properties").writeText("start=$start\nduration=$dur\ndistance=$km\nfuel=$fuel\nmaxSpeed=$top\nkeys=01.0C;01.0D\n$car\n")
            File(dir, "$id.csv").writeText("t_ms,key,value\n0,01.0C,900\n")
        }
        rule.setContent { RedlineTheme(ThemeMode.DARK) { RedlineRoot(app, onImmersive = {}, initialTab = Tab.LOGS) } }
        pump(1_500); shot("50-logs-by-car")
        click("1998 Volvo S70 · 2"); shot("51-logs-one-car")
        click("Select"); click("All"); shot("52-logs-select")
    }

    /** The update popup and the Settings › Updates section, with a made-up newer release. */
    @Test fun updates() {
        Assume.assumeTrue(screens())
        val app = ApplicationProvider.getApplicationContext<RedlineApp>()
        val info = dev.redline.obd.core.update.Updates.newer(listOf(
            dev.redline.obd.core.update.ReleaseInfo("v0.5.0", "### Added\n- Something new on the dashboard.\n- **Faster** polling on K-line cars.\n\n### Fixed\n- A crash when the adapter drops mid-scan.\n\n**Install:** download", "https://example.com/redline.apk", "https://example.com"),
            dev.redline.obd.core.update.ReleaseInfo("v0.4.3", "### Fixed\n- Units on the trip page.", null, ""),
        ), "0.4.2")!!
        app.updates.setStateForTest(UpdateChecker.State.Available(info), popup = true)
        var settingsView by mutableStateOf(false)
        rule.setContent {
            RedlineTheme(ThemeMode.DARK) {
                if (!settingsView) RedlineRoot(app, onImmersive = {}, initialTab = Tab.DASH)
                else androidx.compose.foundation.layout.Column(
                    androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF0B0D10)).statusBarsPadding()
                        .padding(horizontal = 16.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())
                ) { dev.redline.obd.ui.components.UpdateSettings(app) }
            }
        }
        pump(1_500); shot("30-update-popup")
        shotWithWindows("30-update-popup")
        rule.onNodeWithText("Later").performClick(); pump(500)
        settingsView = true
        pump(800); shot("31-update-settings")
        app.updates.setStateForTest(UpdateChecker.State.Idle)
    }

    /** The drive viewer's terrain and fuel section, on a synthetic 25-minute hilly drive with a barometer. */
    @Test fun terrainSection() {
        Assume.assumeTrue(screens())
        val app = ApplicationProvider.getApplicationContext<RedlineApp>()
        val secs = 1500
        val t = LongArray(secs) { it * 1000L }
        val speed = FloatArray(secs) { i -> (55 + 25 * kotlin.math.sin(i / 140.0) + 10 * kotlin.math.sin(i / 23.0)).toFloat().coerceAtLeast(0f) }
        val alt = FloatArray(secs) { i -> (310 + 70 * kotlin.math.sin(i / 260.0) + 25 * kotlin.math.sin(i / 75.0)).toFloat() }
        val rpm = FloatArray(secs) { i -> 900 + speed[i] * 30 }
        val km = speed.sum() / 3600.0
        val summary = dev.redline.obd.core.data.SessionSummary("terrain", System.currentTimeMillis(), secs.toLong(), km, km * 0.078, speed.max().toDouble(),
            "", "Demo", "ISO 9141-2", listOf("01.0D", "01.0C", "baro.alt"), 0)
        val data = dev.redline.obd.core.data.SessionData(summary, mapOf("01.0D" to (t to speed), "01.0C" to (t to rpm), "baro.alt" to (t to alt)))
        val fmt = dev.redline.obd.core.data.UnitFormatter(app.store.settings.value)
        rule.setContent {
            RedlineTheme(ThemeMode.DARK) {
                androidx.compose.foundation.layout.Column(
                    androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF0B0D10)).statusBarsPadding()
                        .padding(horizontal = 16.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())
                ) {
                    dev.redline.obd.ui.screens.DriveTerrainSection(app, data, fmt)
                }
            }
        }
        pump(1_500)
        shot("17-terrain")
    }

    @Test fun performanceTabs() {
        Assume.assumeTrue(screens())
        rule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<RedlineApp>()
        connectDemo(app)
        var tab by mutableStateOf(3)
        rule.setContent { key(tab) { RedlineTheme(ThemeMode.DARK) { RedlineRoot(app, onImmersive = {}, initialTab = Tab.MORE, initialSub = "PERF", perfTab = tab) } } }
        pump(9_000)
        shot("18-performance-dyno")
        tab = 1; pump(52_000); shot("19-performance-quarter")
        app.obd.disconnect()
    }

    @Test @Config(qualifiers = "w860dp-h400dp-land-xhdpi")
    fun driveModeLandscape() {
        Assume.assumeTrue(screens())
        rule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<RedlineApp>()
        connectDemo(app, legacy = true)
        rule.setContent { RedlineTheme(ThemeMode.DARK) { RedlineRoot(app, onImmersive = {}, initialDrive = true) } }
        pump(8_000)
        shot("20-drive-mode-landscape-kline")
        app.obd.disconnect()
    }

    @Test fun truck() {
        Assume.assumeTrue(screens())
        rule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<RedlineApp>()
        connectDemo(app, j1939 = true)
        var tab by mutableStateOf(Tab.DASH)
        rule.setContent { key(tab) { RedlineTheme(ThemeMode.DARK) { RedlineRoot(app, onImmersive = {}, initialTab = tab) } } }
        pump(6_000)
        shot("21-j1939-dashboard")
        tab = Tab.DIAG; pump(5_000); shot("22-j1939-codes")
        app.obd.disconnect()
    }

    @Test fun connectSheet() {
        Assume.assumeTrue(screens())
        rule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<RedlineApp>()
        rule.setContent { RedlineTheme(ThemeMode.DARK) { dev.redline.obd.ui.screens.ConnectSheet(app, onDismiss = {}) } }
        pump(2_000)
        val wmg = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
        val f = wmg.javaClass.getDeclaredField("mViews").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") val views = (f.get(wmg) as List<android.view.View>).toList()
        val base = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        rule.runOnUiThread {
            for (v in views) {
                if (v.width == 0) continue
                val loc = IntArray(2); v.getLocationOnScreen(loc)
                canvas.save(); canvas.translate(loc[0].toFloat(), loc[1].toFloat()); v.draw(canvas); canvas.restore()
            }
        }
        File(out, "17-connect-sheet.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
