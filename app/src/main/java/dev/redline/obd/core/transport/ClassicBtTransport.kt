package dev.redline.obd.core.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/**
 * Bluetooth Classic (SPP / RFCOMM). Covers the vast majority of ELM327 dongles, OBDLink LX/MX,
 * Vgate iCar 2, Veepeak Mini, Konnwei and every no-name blue/clear clone.
 *
 * Cheap clones are notorious for refusing one socket type and accepting another, so we try, in order:
 *  1. secure SPP socket (SDP lookup)
 *  2. insecure SPP socket (no encryption/authentication – many clones need this)
 *  3. raw RFCOMM channel 1 via reflection (clones with a broken SDP record)
 */
@SuppressLint("MissingPermission")
class ClassicBtTransport(
    private val adapter: BluetoothAdapter,
    private val address: String,
    private val name: String,
    private val log: (String) -> Unit,
) : Transport {

    override val description get() = "$name ($address)"
    override val incoming = Channel<ByteArray>(Channel.UNLIMITED)

    @Volatile private var socket: BluetoothSocket? = null
    private var out: OutputStream? = null
    private var reader: Thread? = null

    override val isOpen get() = socket?.isConnected == true

    override suspend fun connect() = withContext(Dispatchers.IO) {
        val device: BluetoothDevice = try {
            adapter.getRemoteDevice(address)
        } catch (e: IllegalArgumentException) {
            throw TransportException("Invalid Bluetooth address $address")
        }
        // Discovery hammers the radio and makes RFCOMM connects fail or crawl.
        runCatching { adapter.cancelDiscovery() }

        val attempts: List<Pair<String, () -> BluetoothSocket>> = listOf(
            "secure SPP" to { device.createRfcommSocketToServiceRecord(SPP_UUID) },
            "insecure SPP" to { device.createInsecureRfcommSocketToServiceRecord(SPP_UUID) },
            "RFCOMM channel 1" to {
                val m = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                m.invoke(device, 1) as BluetoothSocket
            },
        )
        var lastError: Throwable? = null
        for ((label, factory) in attempts) {
            val s = try { factory() } catch (t: Throwable) { lastError = t; continue }
            try {
                log("BT: trying $label")
                s.connect()
                socket = s
                out = s.outputStream
                startReader(s.inputStream)
                log("BT: connected via $label")
                return@withContext
            } catch (e: IOException) {
                lastError = e
                log("BT: $label failed: ${e.message}")
                runCatching { s.close() }
                delay(300) // some stacks need a moment before the next socket
            }
        }
        throw TransportException(
            "Couldn't open a Bluetooth connection to $name. Make sure the adapter is plugged in, " +
                "the ignition is on, and it's paired (PIN is usually 1234 or 0000).",
            lastError,
        )
    }

    private fun startReader(input: InputStream) {
        reader = Thread({
            val buf = ByteArray(1024)
            try {
                while (!Thread.currentThread().isInterrupted) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n > 0) incoming.trySend(buf.copyOf(n))
                }
            } catch (_: IOException) {
            } finally {
                incoming.close(TransportException("Bluetooth link closed"))
            }
        }, "bt-reader").apply { isDaemon = true; start() }
    }

    override suspend fun write(data: ByteArray) = withContext(Dispatchers.IO) {
        val o = out ?: throw TransportException("Not connected")
        try {
            o.write(data); o.flush()
        } catch (e: IOException) {
            throw TransportException("Bluetooth write failed", e)
        }
    }

    override fun close() {
        reader?.interrupt()
        runCatching { socket?.close() }
        socket = null
        out = null
    }

    companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}
