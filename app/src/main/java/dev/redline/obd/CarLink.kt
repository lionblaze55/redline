/*
 * Which saved car a connection belongs to. Everything that depends on that (the dashboard shown,
 * the car a drive is filed under, the sensor list remembered for Auto dashboards, the VIN a car is
 * recognised by) is decided here, so the rules are in one place.
 */
package dev.redline.obd

import dev.redline.obd.core.ConnState
import dev.redline.obd.core.transport.ConnectTarget
import dev.redline.obd.core.ObdManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * The rule the user sees: **the drive being recorded belongs to the car named at the top of the
 * dashboard**, and Redline does its best to make that the right car without being asked.
 *
 * - A car that reports a VIN one of the saved cars has: that car is selected automatically.
 * - A car that reports a VIN no saved car has: the UI asks once which car it is ([asking]). The
 *   answer ([thisIs]) links the VIN, so the question isn't asked for that car again.
 * - A car that reports no VIN (most cars before about 2005) is recognised by its sensor list
 *   instead, which is fixed for a given engine computer and is remembered per car. If the list
 *   matches the selected car, or the selected car has never been connected, nothing changes. If it
 *   matches exactly one other saved car, that car is selected. If it matches none, or several, the
 *   UI asks.
 * - While a question is open, the car's sensor list is used but not saved, so it can't end up
 *   stored under the wrong car.
 * - Choosing a different car while connected means "this is the car I'm plugged into": the drive
 *   being recorded moves to it, along with the sensor list. Nothing recorded is thrown away,
 *   because one connection is always one physical car (unplugging the adapter ends the drive).
 *
 * The simulator is never treated as one of the user's cars.
 */
class CarLink(private val store: Store, private val obd: () -> ObdManager, scope: CoroutineScope) {
    /**
     * An open "which car is this?" question. [vin] is the connected car's VIN ("" if it reports
     * none). [likely] is the saved car whose remembered sensors match, when exactly one does.
     */
    data class Ask(val vin: String, val likely: String?)

    private val _asking = MutableStateFlow<Ask?>(null)
    /** Set while the connected car hasn't been matched to a saved car and the user hasn't answered. */
    val asking: StateFlow<Ask?> = _asking

    // The connected car's supported sensors, kept so they can follow a change of car. Null when not
    // connected to a real car.
    @Volatile private var supported: Set<Int>? = null

    init {
        // Selecting another car, or renaming the selected one, while connected.
        scope.launch {
            combine(store.settings, store.profiles) { s, p -> s.activeProfile to p.firstOrNull { it.id == s.activeProfile }?.name }
                .distinctUntilChanged().drop(1).collect { carChanged() }
        }
    }

    /** From ObdManager, once a connection has read the car's VIN (if any) and sensor list. */
    fun onCarIdentified(vin: String?, pids: Set<Int>, target: ConnectTarget) {
        if (target is ConnectTarget.Demo) { store.setDetected(pids, remember = false); return }
        supported = pids
        val saved = store.profiles.value
        val v = vin?.takeIf { it.isNotBlank() }
        val byVin = v?.let { saved.firstOrNull { p -> p.vin == it } }
        // Saved cars not tied to a VIN whose remembered sensor list is exactly this car's.
        val bySensors = saved.filter { it.vin.isBlank() && store.detectedFor(it.id) == pids }
        val selected = store.activeProfile()
        fun select(id: String, how: String) {
            _asking.value = null
            if (id != selected.id) {
                store.update { it.copy(activeProfile = id) }
                obd().log("Recognised ${saved.first { it.id == id }.name} by its $how")
            }
            store.setDetected(pids, remember = true)
        }
        fun ask(why: String) {
            _asking.value = Ask(v ?: "", bySensors.singleOrNull()?.id)
            store.setDetected(pids, remember = false)
            obd().log(why)
        }
        when {
            byVin != null -> select(byVin.id, "VIN")
            v != null -> ask("This car's VIN isn't linked to any saved car yet")
            // No VIN from here on. The selected car fits if it isn't a VIN car and its sensors match or aren't known yet.
            selected.vin.isBlank() && store.detectedFor(selected.id).let { it == null || it == pids } -> select(selected.id, "sensors")
            bySensors.size == 1 -> select(bySensors[0].id, "sensors")
            else -> ask("This car's sensors don't match ${selected.name}, and it reports no VIN")
        }
    }

    /** The user says the connected car is the saved car [profileId]: remember its VIN and switch to it. */
    fun thisIs(profileId: String) {
        val vin = _asking.value?.vin?.takeIf { it.isNotBlank() }
        _asking.value = null
        if (vin != null) store.setProfiles(store.profiles.value.map { if (it.id == profileId) it.copy(vin = vin) else it })
        if (store.settings.value.activeProfile != profileId) store.update { it.copy(activeProfile = profileId) }
        carChanged()
        store.profiles.value.firstOrNull { it.id == profileId }?.let { obd().log("Linked this car to ${it.name}") }
    }

    /** The user doesn't want to say which car this is: carry on with the selected one. */
    fun notNow() {
        _asking.value = null
        carChanged()
    }

    /** The link has gone down. */
    fun onDisconnected() {
        supported = null
        _asking.value = null
        store.clearSimulated()
    }

    /** The selected car is now the connected one: move the live drive and the sensor list to it. */
    private fun carChanged() {
        val pids = supported ?: return
        if ((obd().state.value as? ConnState.Connected)?.target is ConnectTarget.Demo) return
        obd().retagRecording()
        store.setDetected(pids, remember = _asking.value == null)
    }
}
