package dev.redline.obd.core.transport

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

/** Wi-Fi ELM327 adapters. Almost all of them sit at 192.168.0.10:35000 (some use 192.168.1.10). */
class WifiTransport(
    private val host: String,
    private val port: Int,
    private val log: (String) -> Unit,
) : Transport {
    override val description get() = "Wi-Fi $host:$port"
    override val incoming = Channel<ByteArray>(Channel.UNLIMITED)
    private var socket: Socket? = null
    private var out: OutputStream? = null

    override val isOpen get() = socket?.isConnected == true && socket?.isClosed == false

    override suspend fun connect() = withContext(Dispatchers.IO) {
        try {
            log("Wi-Fi: connecting to $host:$port")
            val s = Socket()
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(host, port), 6_000)
            socket = s
            out = s.getOutputStream()
            val input = s.getInputStream()
            Thread({
                val buf = ByteArray(1024)
                try {
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (n > 0) incoming.trySend(buf.copyOf(n))
                    }
                } catch (_: IOException) {
                } finally {
                    incoming.close(TransportException("Wi-Fi link closed"))
                }
            }, "wifi-reader").apply { isDaemon = true; start() }
            Unit
        } catch (e: IOException) {
            throw TransportException(
                "Couldn't reach $host:$port. Join the adapter's Wi-Fi network first " +
                    "(and turn off mobile data if Android keeps dropping it).", e,
            )
        }
    }

    override suspend fun write(data: ByteArray) = withContext(Dispatchers.IO) {
        try {
            out?.apply { write(data); flush() } ?: throw TransportException("Not connected")
            Unit
        } catch (e: IOException) {
            throw TransportException("Wi-Fi write failed", e)
        }
    }

    override fun close() {
        runCatching { socket?.close() }
        socket = null
    }
}
