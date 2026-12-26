/*
 * Tests for CarLink: which saved car a connection belongs to, and so where its drive is filed.
 * A real ObdManager talks to the simulated car, but through a "Wi-Fi" target, so it is treated as
 * a real car and not as the simulator.
 */
package dev.redline.obd

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.ObdManager
import dev.redline.obd.core.data.SessionStore
import dev.redline.obd.core.data.VehicleProfile
import dev.redline.obd.core.transport.ConnectTarget
import dev.redline.obd.core.transport.DemoTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CarLinkTest {
    @get:Rule val tmp = TemporaryFolder()
    private val target = ConnectTarget.Wifi("192.168.0.10", 35000)

    private class Rig(val store: Store, val obd: ObdManager, val cars: CarLink, val scope: CoroutineScope)

    private fun rig(): Rig {
        val store = Store(ApplicationProvider.getApplicationContext<Context>())
        store.setProfiles(listOf(VehicleProfile("matrix", "Matrix"), VehicleProfile("civic", "Civic")))
        store.update { it.copy(activeProfile = "matrix", recordSessions = true) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        lateinit var cars: CarLink
        val obd = ObdManager(
            scope, { _, _ -> DemoTransport(legacyKLine = false, realisticTiming = false) },
            { store.settings.value }, { emptyList() }, SessionStore(tmp.root), profile = { store.activeProfile() },
            onLinkChanged = { up, _ -> if (!up) cars.onDisconnected() },
            onCarIdentified = { vin, pids, t -> cars.onCarIdentified(vin, pids, t) },
        )
        cars = CarLink(store, { obd }, scope)
        return Rig(store, obd, cars, scope)
    }

    private suspend fun Rig.connect() {
        obd.connect(target)
        withTimeout(20_000) { obd.state.first { it is ConnState.Connected } }
    }

    /** The car the drive being recorded is filed under, once the summary on disk says [want]. */
    private suspend fun Rig.filedUnder(want: String) = withTimeout(15_000) {
        while (obd.sessions.list().firstOrNull { it.id == obd.recordingId }?.carId != want) delay(50)
    }

    @Test fun `an unknown car is asked about, and the drive follows the car that is chosen`() = runBlocking {
        val r = rig()
        try {
            r.connect()
            // The car reports a VIN neither saved car has: the question is raised, nothing is assumed for good.
            val vin = withTimeout(10_000) { r.cars.asking.first { it != null } }!!.vin
            r.filedUnder("matrix") // the selected car, until told otherwise
            // Choosing another car at the top of the dashboard moves the drive with it.
            r.store.update { it.copy(activeProfile = "civic") }
            r.filedUnder("civic")
            assertTrue("switching alone doesn't link the VIN", r.store.profiles.value.all { it.vin.isBlank() })
            // Answering the question links the VIN, so the car is recognised from then on.
            r.cars.thisIs("civic")
            assertNull(r.cars.asking.value)
            assertEquals(vin, r.store.profiles.value.first { it.id == "civic" }.vin)

            r.obd.disconnect()
            r.store.update { it.copy(activeProfile = "matrix") }
            r.connect()
            withTimeout(10_000) { r.store.settings.first { it.activeProfile == "civic" } }
            assertNull("a recognised car isn't asked about", r.cars.asking.value)
            r.filedUnder("civic")
        } finally { r.obd.disconnect(); r.scope.cancel() }
    }

    @Test fun `not now keeps the selected car and stops asking for this connection`() = runBlocking {
        val r = rig()
        try {
            r.connect()
            withTimeout(10_000) { r.cars.asking.first { it != null } }
            r.cars.notNow()
            assertNull(r.cars.asking.value)
            assertTrue(r.store.profiles.value.all { it.vin.isBlank() })
            r.filedUnder("matrix")
        } finally { r.obd.disconnect(); r.scope.cancel() }
    }

    // Cars too old to report a VIN are told apart by their sensor lists.
    private val s70 = setOf(0x04, 0x05, 0x0C, 0x0D, 0x10, 0x11)
    private val celica = setOf(0x04, 0x05, 0x06, 0x07, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11)

    private fun oldCars(): Rig = rig().also { r ->
        r.store.setProfiles(listOf(VehicleProfile("s70", "S70"), VehicleProfile("celica", "Celica"), VehicleProfile("civic", "Civic", vin = "2HGFB2F50CH000000")))
        // Each has been connected once before, so its sensors are known.
        r.store.update { it.copy(activeProfile = "s70") }; r.store.setDetected(s70)
        r.store.update { it.copy(activeProfile = "celica") }; r.store.setDetected(celica)
    }

    @Test fun `a car with no VIN is recognised by its sensors`() {
        val r = oldCars()
        try {
            // Celica selected, S70 plugged in: its sensor list matches the S70 and nothing else.
            r.cars.onCarIdentified(null, s70, target)
            assertEquals("s70", r.store.settings.value.activeProfile)
            assertNull(r.cars.asking.value)
            // Plugging the same car in again changes nothing.
            r.cars.onCarIdentified("", s70, target)
            assertEquals("s70", r.store.settings.value.activeProfile)
            // A VIN car selected, then an old car connected: still found by its sensors.
            r.store.update { it.copy(activeProfile = "civic") }
            r.cars.onCarIdentified(null, celica, target)
            assertEquals("celica", r.store.settings.value.activeProfile)
        } finally { r.scope.cancel() }
    }

    @Test fun `sensors that match no saved car raise the question without saving anything`() {
        val r = oldCars()
        try {
            val stranger = setOf(0x0C, 0x0D, 0x2F)
            r.cars.onCarIdentified(null, stranger, target)
            assertEquals(CarLink.Ask("", null), r.cars.asking.value)
            assertEquals("the selected car keeps its own sensor list", celica, r.store.detectedFor("celica"))
            // A car that has never been connected is taken at the user's word.
            r.cars.notNow()
            r.store.setProfiles(r.store.profiles.value + VehicleProfile("new", "Project car"))
            r.store.update { it.copy(activeProfile = "new") }
            r.cars.onCarIdentified(null, stranger, target)
            assertNull(r.cars.asking.value)
            assertEquals(stranger, r.store.detectedFor("new"))
        } finally { r.scope.cancel() }
    }

    @Test fun `an unknown VIN car points at the saved car with the same sensors`() {
        val r = oldCars()
        try {
            r.cars.onCarIdentified("JT2BG22K1Y0000000", celica, target)
            assertEquals(CarLink.Ask("JT2BG22K1Y0000000", "celica"), r.cars.asking.value)
            r.cars.thisIs("celica")
            assertEquals("JT2BG22K1Y0000000", r.store.profiles.value.first { it.id == "celica" }.vin)
        } finally { r.scope.cancel() }
    }
}
