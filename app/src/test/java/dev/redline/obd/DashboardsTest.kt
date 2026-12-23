/*
 * Tests for per-car dashboards: the Auto layout, the share format, how Store keeps one dashboard
 * per vehicle (including the upgrade from the single shared dashboard before 0.5.0), the vehicle
 * list behind the picker, and estimated boost.
 */
package dev.redline.obd

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.redline.obd.core.data.AutoDash
import dev.redline.obd.core.data.MetricCatalog
import dev.redline.obd.core.data.VehicleDb
import dev.redline.obd.core.data.VehicleProfile
import dev.redline.obd.core.perf.SpeedDensity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class DashboardsTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    // A late-90s K-line turbo car: airflow sensor, no manifold pressure sensor.
    private val oldTurbo = setOf(0x04, 0x05, 0x06, 0x07, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x14, 0x15)
    private val modern = oldTurbo + setOf(0x0B, 0x2F, 0x33, 0x44, 0x5C, 0x5E)

    private fun keys(supported: Set<Int>?, p: VehicleProfile) = AutoDash.build(supported, p).associate { it.name to it.tiles.map { t -> t.key } }

    @Test fun `auto only places gauges the car can fill`() {
        for (sup in listOf(oldTurbo, modern, setOf(0x0C, 0x0D))) for (turbo in listOf(false, true)) {
            for (page in AutoDash.build(sup, VehicleProfile("p", "Car", turbo = turbo))) for (t in page.tiles) {
                assertTrue("${t.key} on ${page.name}", MetricCatalog.available(MetricCatalog.find(t.key, emptyList())!!, sup))
            }
        }
    }

    @Test fun `a turbo car without a pressure sensor gets estimated boost`() {
        val k = keys(oldTurbo, VehicleProfile("p", "S70", turbo = true))
        assertTrue("calc.boostest" in k["Drive"]!!)
        assertFalse("calc.boost" in k["Drive"]!!)
        assertTrue(k["Drive"]!!.take(2) == listOf("01.0C", "01.0D"))
    }

    @Test fun `boost is real on a turbo with a sensor and absent on a non-turbo`() {
        assertTrue("calc.boost" in keys(modern, VehicleProfile("p", "T", turbo = true))["Drive"]!!)
        val na = keys(modern, VehicleProfile("p", "NA"))
        assertFalse(na.values.flatten().any { it.startsWith("calc.boost") })
        assertTrue("manifold pressure moves to the engine page", "01.0B" in na["Engine"]!!)
    }

    @Test fun `auto is stable and has no repeats between drive and engine`() {
        val p = VehicleProfile("p", "Car")
        assertEquals(AutoDash.build(modern, p), AutoDash.build(modern, p))
        val pages = AutoDash.build(modern, p)
        assertTrue(pages[0].tiles.map { it.key }.intersect(pages[1].tiles.map { it.key }.toSet()).isEmpty())
        assertTrue("never connected still gives a dashboard", AutoDash.build(null, p).size >= 2)
    }

    @Test fun `a shared dashboard survives the round trip with new ids`() {
        val pages = AutoDash.build(modern, VehicleProfile("p", "Car", turbo = true))
        val (name, back) = DashFile.decode(DashFile.encode("My S70", pages))!!
        assertEquals("My S70", name)
        assertEquals(pages.map { p -> p.name to p.tiles.map { listOf(it.key, it.style, it.wide, it.warn, it.alarm) } },
            back.map { p -> p.name to p.tiles.map { listOf(it.key, it.style, it.wide, it.warn, it.alarm) } })
        assertTrue(back.flatMap { it.tiles }.none { t -> pages.any { p -> p.tiles.any { it.id == t.id } } })
        assertNull(DashFile.decode("not json"))
        assertNull(DashFile.decode("{\"pages\": []}"))
        assertNull(DashFile.decode("{\"redline\": \"dashboard\", \"pages\": 7}"))
    }

    @Test fun `each car keeps its own dashboard`() {
        val store = Store(ctx)
        val a = VehicleProfile("a", "Volvo", turbo = true); val b = VehicleProfile("b", "Civic")
        store.setProfiles(listOf(a, b)); store.update { it.copy(activeProfile = "a") }
        store.setDetected(oldTurbo)
        assertTrue(store.dashIsAuto.value)
        assertTrue(store.pages.value[0].tiles.any { it.key == "calc.boostest" })

        store.customizeDash()
        assertFalse(store.dashIsAuto.value)
        val mine = store.pages.value.take(1)
        store.setPages(mine)

        store.update { it.copy(activeProfile = "b") }
        assertTrue("the Civic is still on Auto", store.dashIsAuto.value)
        assertFalse(store.pages.value.flatMap { it.tiles }.any { it.key.startsWith("calc.boost") })
        store.copyDashFrom("a")
        assertEquals(mine.map { it.tiles.map { t -> t.key } }, store.pages.value.map { it.tiles.map { t -> t.key } })
        assertNotEquals(mine[0].id, store.pages.value[0].id)
        store.resetDashToAuto()
        assertTrue(store.dashIsAuto.value)

        // Saved: a new Store reads the same state back.
        val again = Store(ctx)
        again.update { it.copy(activeProfile = "a") }
        assertEquals(mine, again.pages.value)
        assertTrue("sensors are remembered for Auto", again.pagesFor("a").isNotEmpty())
    }

    @Test fun `simulator sensors are not remembered`() {
        val store = Store(ctx)
        store.setDetected(setOf(0x0C, 0x0D, 0x05))
        val real = store.pages.value
        store.setDetected(modern, remember = false)
        assertNotEquals(real, store.pages.value)
        store.clearSimulated()
        assertEquals(real, store.pages.value)
    }

    @Test fun `the old single dashboard becomes the active car's`() {
        val prefs = ctx.getSharedPreferences("redline", Context.MODE_PRIVATE)
        val old = AutoDash.build(modern, VehicleProfile("x", "x")).take(1)
        prefs.edit().clear().putString("pages", DashFile.pagesToJson(old).toString()).putString("activeProfile", "default").commit()
        val store = Store(ctx)
        assertFalse(store.dashIsAuto.value)
        assertEquals(old, store.pages.value)
    }

    @Test fun `the vehicle list has the cars and fills in a profile`() {
        val db = ctx.assets.open("vehicles.bin").use { VehicleDb.load(it) }
        assertTrue(db.years.first() >= 2020 && db.years.last() == 1984)
        assertTrue("Volvo" in db.makes(1998))
        val t5 = db.options(1998, "Volvo", "S70").first { it.turbo && it.litres == 2.3 && it.transmission.startsWith("Manual") }
        val p = VehicleDb.profile(t5, "id", "VIN123")
        assertEquals("1998 Volvo S70", p.name)
        assertTrue(p.turbo); assertEquals(2.3, p.displacementL, 0.0); assertEquals("VIN123", p.vin)
        assertTrue("tank ${p.tankL}", p.tankL in 60.0..85.0)
        assertTrue("weight ${p.weightKg}", p.weightKg in 1450.0..1750.0)
        assertTrue("factor ${p.fuelModelFactor}", p.fuelModelFactor in 0.6..1.7)
        assertTrue(p.fuelBaseline.startsWith(VehicleDb.EPA_BASELINE))
        val civic = VehicleDb.profile(db.options(2012, "Honda", "Civic").first { it.litres == 1.8 }, "c")
        assertFalse(civic.turbo); assertTrue("tank ${civic.tankL}", civic.tankL in 42.0..55.0)
        assertTrue(db.models(2000, "Toyota").contains("Celica"))
    }

    @Test fun `estimated manifold pressure is airflow run backwards`() {
        val p = VehicleProfile("p", "T5", displacementL = 2.3, volumetricEfficiency = 0.9)
        val maf = SpeedDensity.mafGs(4500.0, 170.0, 40.0, p)
        assertEquals(170.0, SpeedDensity.mapKpa(maf, 4500.0, 40.0, p), 0.01)
        assertEquals(0.0, SpeedDensity.mapKpa(10.0, 0.0, 20.0, p), 0.0)
    }
}
