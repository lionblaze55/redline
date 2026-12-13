package dev.redline.obd.core.transport

import kotlinx.coroutines.channels.Channel

/**
 * A byte pipe to an OBD adapter. Every adapter type (Classic Bluetooth SPP, BLE GATT serial,
 * Wi-Fi TCP, the built-in simulator) is reduced to this so the ELM/STN layer above never cares
 * how bytes travel.
 */
interface Transport {
    /** Human readable, e.g. "OBDII (00:1D:A5:68:98:8B)". */
    val description: String

    /** Bytes arriving from the adapter, in order. */
    val incoming: Channel<ByteArray>

    /** Open the link. Throws [TransportException] with a user-facing message on failure. */
    suspend fun connect()

    suspend fun write(data: ByteArray)

    val isOpen: Boolean

    fun close()
}

class TransportException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** What the user picked on the connect screen. Serializable to a string so we can auto-reconnect. */
sealed class ConnectTarget {
    abstract val label: String
    abstract fun encode(): String

    data class Classic(val address: String, val name: String) : ConnectTarget() {
        override val label get() = name.ifBlank { address }
        override fun encode() = "classic|$address|$name"
    }

    data class Ble(val address: String, val name: String) : ConnectTarget() {
        override val label get() = name.ifBlank { address }
        override fun encode() = "ble|$address|$name"
    }

    data class Wifi(val host: String, val port: Int) : ConnectTarget() {
        override val label get() = "Wi-Fi $host:$port"
        override fun encode() = "wifi|$host|$port"
    }

    data class Demo(val legacyKLine: Boolean, val j1939: Boolean = false) : ConnectTarget() {
        override val label get() = when {
            j1939 -> "Simulator (J1939 truck)"
            legacyKLine -> "Simulator (ISO 9141 K-line)"
            else -> "Simulator (CAN)"
        }
        override fun encode() = "demo|$legacyKLine|$j1939"
    }

    companion object {
        fun decode(s: String?): ConnectTarget? {
            if (s.isNullOrBlank()) return null
            val p = s.split('|')
            if (p.size < 3) return null
            return when (p[0]) {
                "classic" -> Classic(p[1], p[2])
                "ble" -> Ble(p[1], p[2])
                "wifi" -> Wifi(p[1], p[2].toIntOrNull() ?: 35000)
                "demo" -> Demo(p[1].toBoolean(), p[2].toBoolean())
                else -> null
            }
        }
    }
}
