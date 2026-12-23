/* Connects when the phone links to the car's Bluetooth, and disconnects when that link ends. */
package dev.redline.obd

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.transport.ConnectTarget

/**
 * When the car's own Bluetooth (stereo or hands-free) connects, start talking to the OBD adapter;
 * when it disconnects, stop and save the log. OBD dongles never connect to the phone by
 * themselves, so the car's stereo is the reliable "I'm in the car" signal.
 *
 * Registered in the manifest for ACL_CONNECTED/ACL_DISCONNECTED, so it works even when the app
 * isn't running. It connects to the last adapter used (settings.lastTarget).
 */
class AutoStartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? RedlineApp ?: return
        val s = app.store.settings.value
        if (s.autoStartDevice.isBlank()) return
        @Suppress("DEPRECATION")
        val dev: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        if (dev?.address != s.autoStartDevice) return
        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> {
                val target = ConnectTarget.decode(s.lastTarget) ?: return
                if (app.obd.state.value is ConnState.Connected || app.obd.state.value is ConnState.Connecting) return
                app.obd.log("Car Bluetooth (${s.autoStartDeviceName.ifBlank { dev.address }}) connected: starting")
                runCatching { app.obd.connect(target) }
            }
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> if (s.autoStopOnDisconnect) {
                app.obd.log("Car Bluetooth disconnected: stopping and saving the log")
                app.obd.disconnect()
            }
        }
    }
}
