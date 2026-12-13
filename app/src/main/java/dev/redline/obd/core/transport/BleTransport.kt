package dev.redline.obd.core.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Bluetooth Low Energy serial bridge. BLE OBD dongles expose a vendor "UART" service with one
 * characteristic for notifications (adapter -> phone) and one for writes (phone -> adapter).
 * There's no standard, so we check a table of known layouts and fall back to scanning every
 * service for a notify + write pair.
 *
 * Known layouts:
 *  - FFF0 / FFF1 notify / FFF2 write  — most clones, Konnwei, Veepeak BLE, vLinker variants
 *  - FFE0 / FFE1 notify+write         — HM-10 based clones
 *  - 18F0 / 2AF0 notify / 2AF1 write  — Vgate iCar Pro 2S, vLinker MC+/FS BLE
 *  - E7810A71-... / BEF8D6C9-...      — Vgate iCar Pro BLE 4.0
 *  - Nordic UART 6E400001             — DIY ESP32 / nRF bridges and some OBDLink firmware
 */
@SuppressLint("MissingPermission")
class BleTransport(
    private val context: Context,
    private val adapter: BluetoothAdapter,
    private val address: String,
    private val name: String,
    private val log: (String) -> Unit,
) : Transport {

    override val description get() = "$name ($address, BLE)"
    override val incoming = Channel<ByteArray>(Channel.UNLIMITED)

    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
    private var chunkSize = 20
    @Volatile private var open = false

    private var connected = CompletableDeferred<Boolean>()
    private var servicesFound = CompletableDeferred<Boolean>()
    private var descriptorWritten = CompletableDeferred<Boolean>()
    private var mtuChanged = CompletableDeferred<Int>()
    @Volatile private var writeDone: CompletableDeferred<Boolean>? = null
    private val writeLock = Mutex()

    override val isOpen get() = open

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                connected.complete(true)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connected.complete(false)
                if (open) {
                    open = false
                    incoming.close(TransportException("BLE link lost"))
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            servicesFound.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            mtuChanged.complete(if (status == BluetoothGatt.GATT_SUCCESS) mtu else 23)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            descriptorWritten.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            writeDone?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        // API 33+
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            incoming.trySend(value.copyOf())
        }

        // API < 33
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            c.value?.let { incoming.trySend(it.copyOf()) }
        }
    }

    override suspend fun connect() {
        val device: BluetoothDevice = adapter.getRemoteDevice(address)
        log("BLE: connecting to $name")
        val g = if (Build.VERSION.SDK_INT >= 23) {
            device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(context, false, callback)
        }
        gatt = g
        val ok = withTimeoutOrNull(12_000) { connected.await() } ?: false
        if (!ok) { close(); throw TransportException("$name didn't accept the BLE connection.") }

        // Larger MTU means fewer notification fragments for long responses (VIN, DTC lists).
        if (g.requestMtu(185)) {
            val mtu = withTimeoutOrNull(3_000) { mtuChanged.await() } ?: 23
            chunkSize = (mtu - 3).coerceIn(20, 180)
            log("BLE: MTU $mtu")
        }

        g.discoverServices()
        if (withTimeoutOrNull(10_000) { servicesFound.await() } != true) {
            close(); throw TransportException("Couldn't read services from $name.")
        }

        val (notify, write) = pickCharacteristics(g)
            ?: run {
                close()
                throw TransportException("$name doesn't expose a serial service this app recognises.")
            }
        log("BLE: notify=${notify.uuid.short()} write=${write.uuid.short()} (service ${notify.service.uuid.short()})")
        writeChar = write
        writeType =
            if (write.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0 &&
                write.properties and BluetoothGattCharacteristic.PROPERTY_WRITE == 0
            ) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT

        g.setCharacteristicNotification(notify, true)
        val cccd = notify.getDescriptor(CCCD)
        if (cccd != null) {
            val value = if (notify.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0)
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(cccd, value)
            } else {
                @Suppress("DEPRECATION")
                cccd.value = value
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
            withTimeoutOrNull(3_000) { descriptorWritten.await() }
        }
        open = true
    }

    private fun pickCharacteristics(g: BluetoothGatt): Pair<BluetoothGattCharacteristic, BluetoothGattCharacteristic>? {
        for (k in KNOWN) {
            val svc = g.getService(k.service) ?: continue
            val n = svc.getCharacteristic(k.notify) ?: continue
            val w = svc.getCharacteristic(k.write) ?: continue
            return n to w
        }
        // Generic fallback: first non-standard service with a notify/indicate and a write characteristic.
        for (svc in g.services) {
            if (svc.uuid.short() in STANDARD_SERVICES) continue
            val n = svc.characteristics.firstOrNull {
                it.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
            } ?: continue
            val w = svc.characteristics.firstOrNull {
                it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
            } ?: continue
            return n to w
        }
        return null
    }

    override suspend fun write(data: ByteArray) = writeLock.withLock {
        val g = gatt ?: throw TransportException("Not connected")
        val c = writeChar ?: throw TransportException("Not connected")
        var off = 0
        while (off < data.size) {
            val chunk = data.copyOfRange(off, minOf(data.size, off + chunkSize))
            off += chunk.size
            val done = CompletableDeferred<Boolean>()
            writeDone = done
            val started = if (Build.VERSION.SDK_INT >= 33) {
                // The API 33 overload returns a BluetoothStatusCodes value, not a GATT status.
                g.writeCharacteristic(c, chunk, writeType) == android.bluetooth.BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                c.writeType = writeType
                @Suppress("DEPRECATION")
                c.value = chunk
                @Suppress("DEPRECATION")
                g.writeCharacteristic(c)
            }
            if (!started) throw TransportException("BLE write rejected")
            // Write-without-response still gets a local callback on Android; don't wait forever if not.
            withTimeoutOrNull(if (writeType == BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) 200 else 2_000) {
                done.await()
            }
        }
    }

    override fun close() {
        open = false
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
        incoming.close()
    }

    private data class Layout(val service: UUID, val notify: UUID, val write: UUID)

    companion object {
        private fun u16(x: String) = UUID.fromString("0000$x-0000-1000-8000-00805f9b34fb")
        private val CCCD = u16("2902")
        private val KNOWN = listOf(
            Layout(u16("fff0"), u16("fff1"), u16("fff2")),
            Layout(u16("ffe0"), u16("ffe1"), u16("ffe1")),
            Layout(u16("18f0"), u16("2af0"), u16("2af1")),
            Layout(
                UUID.fromString("e7810a71-73ae-499d-8c15-faa9aef0c3f2"),
                UUID.fromString("bef8d6c9-9c21-4c9e-b632-bd58c1009f9f"),
                UUID.fromString("bef8d6c9-9c21-4c9e-b632-bd58c1009f9f"),
            ),
            Layout(
                UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e"),
                UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e"),
                UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e"),
            ),
        )
        private val STANDARD_SERVICES = setOf("1800", "1801", "180a", "180f", "1805")
        private fun UUID.short(): String {
            val s = toString()
            return if (s.endsWith("-0000-1000-8000-00805f9b34fb")) s.substring(4, 8) else s
        }

        /** Name heuristics for sorting scan results; non-matching devices are still listed. */
        fun looksLikeObd(name: String?): Boolean {
            val n = name?.lowercase() ?: return false
            return OBD_HINTS.any { n.contains(it) }
        }

        private val OBD_HINTS = listOf(
            "obd", "elm", "vlink", "v-link", "vgate", "icar", "veepeak", "konnwei", "kw9",
            "obdlink", "carista", "vlinker", "bafx", "panlong", "autophix", "launch", "thinkcar",
            "foxwell", "topdon", "lelink", "scan", "car", "ios-vlink", "android-vlink", "stn",
        )
    }
}
