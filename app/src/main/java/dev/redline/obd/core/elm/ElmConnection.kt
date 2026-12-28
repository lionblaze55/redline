package dev.redline.obd.core.elm

import dev.redline.obd.core.transport.Transport
import dev.redline.obd.core.transport.TransportException
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** The adapter printed no prompt in time. */
class ElmTimeoutException(val command: String) : Exception("Adapter didn't answer \"$command\"")

/**
 * Command/response framing for ELM327-compatible interpreters (ELM327, STN11xx/21xx, and the
 * countless PIC18 clones). The protocol is simple: send ASCII + CR, read until the '>' prompt.
 * What makes real adapters hard is everything around that, and this class handles it:
 *  - responses fragmented across many reads (BLE notifications are 20 bytes)
 *  - stray NULs, LFs and leftover bytes from a previous timed-out command
 *  - echo still on (before ATE0 sticks, or on clones that ignore it)
 *  - an adapter that is still busy when we time out (we interrupt it and resync on the prompt)
 */
class ElmConnection(
    val transport: Transport,
    private val log: (String) -> Unit,
) {
    private val mutex = Mutex()
    private val buf = StringBuilder()

    /** Multiplier for every timeout; >1 for slow clones or K-line cars. */
    @Volatile var timeoutScale: Double = 1.0
    @Volatile var traffic: ((tx: String, rx: String) -> Unit)? = null

    /** Send one command and return the reply, without the prompt. Throws [ElmTimeoutException] if none comes. */
    suspend fun command(cmd: String, timeoutMs: Long = 2_000): String = mutex.withLock { exchange(cmd, timeoutMs) }

    /** Run several commands without other coroutines slipping requests in between (e.g. ATSH + request + restore). */
    suspend fun <T> batch(block: suspend Batch.() -> T): T = mutex.withLock { block(batchImpl) }

    /** Sends commands inside [batch], where nothing else can get in between. */
    interface Batch { suspend fun send(cmd: String, timeoutMs: Long = 2_000): String }

    private val batchImpl = object : Batch {
        override suspend fun send(cmd: String, timeoutMs: Long) = exchange(cmd, timeoutMs)
    }

    private suspend fun exchange(cmd: String, timeoutMs: Long): String {
        // Drop anything left over from an earlier, interrupted exchange.
        while (transport.incoming.tryReceive().isSuccess) { /* discard */ }
        buf.setLength(0)
        transport.write("$cmd\r".toByteArray(Charsets.US_ASCII))
        val limit = (timeoutMs * timeoutScale).toLong()
        val got = try {
            withTimeoutOrNull(limit) { readUntilPrompt() }
        } catch (e: ClosedReceiveChannelException) {
            throw TransportException("Adapter disconnected", e)
        }
        if (got == null) {
            log("timeout after ${limit}ms waiting for \"$cmd\" (partial: ${buf.toString().clean()})")
            resync()
            throw ElmTimeoutException(cmd)
        }
        val cleaned = stripEcho(cmd, got)
        traffic?.invoke(cmd, cleaned)
        return cleaned
    }

    private suspend fun readUntilPrompt(): String {
        while (true) {
            val chunk = transport.incoming.receive()
            for (b in chunk) {
                val c = (b.toInt() and 0xFF).toChar()
                when (c) {
                    '>' -> return buf.toString()
                    '\u0000' -> {}
                    else -> buf.append(c)
                }
            }
        }
    }

    /** A CR interrupts an adapter that's still searching; it prints STOPPED and a prompt. */
    private suspend fun resync() {
        try {
            transport.write("\r".toByteArray())
            buf.setLength(0)
            withTimeoutOrNull(1_500) { readUntilPrompt() }
        } catch (_: Exception) {
        }
        while (transport.incoming.tryReceive().isSuccess) { /* discard */ }
    }

    /**
     * Monitor-style commands (ATMA, ATMP) stream until interrupted. Send [cmd], collect lines for
     * [durationMs] (or until [until] returns true), then interrupt with a CR and resync on the prompt.
     * [onLine] sees lines as they arrive, for live decoding.
     */
    suspend fun capture(
        cmd: String,
        durationMs: Long,
        until: (() -> Boolean)? = null,
        onLine: ((String) -> Unit)? = null,
    ): List<String> = mutex.withLock {
        while (transport.incoming.tryReceive().isSuccess) { /* discard */ }
        transport.write("$cmd\r".toByteArray(Charsets.US_ASCII))
        val lines = mutableListOf<String>()
        val sb = StringBuilder()
        val end = System.currentTimeMillis() + durationMs
        var stoppedByAdapter = false
        fun take(c: Char) {
            if (c == '\r' || c == '\n') {
                val l = sb.toString().trim(); sb.setLength(0)
                if (l.isNotEmpty() && !l.equals(cmd, true)) { lines += l; onLine?.invoke(l) }
            } else if (c != '\u0000') sb.append(c)
        }
        try {
            loop@ while (System.currentTimeMillis() < end && until?.invoke() != true) {
                val chunk = withTimeoutOrNull(200) { transport.incoming.receive() } ?: continue
                for (b in chunk) {
                    val c = (b.toInt() and 0xFF).toChar()
                    if (c == '>') { stoppedByAdapter = true; break@loop }
                    take(c)
                }
            }
        } catch (e: ClosedReceiveChannelException) {
            throw TransportException("Adapter disconnected", e)
        }
        if (!stoppedByAdapter) {
            transport.write("\r".toByteArray())
            withTimeoutOrNull(1_500) {
                while (true) {
                    val chunk = transport.incoming.receive()
                    var done = false
                    for (b in chunk) {
                        val c = (b.toInt() and 0xFF).toChar()
                        if (c == '>') { done = true; break }
                        take(c)
                    }
                    if (done) break
                }
            }
        }
        take('\r')
        while (transport.incoming.tryReceive().isSuccess) { /* discard */ }
        traffic?.invoke(cmd, "(${lines.size} lines)")
        lines.filterNot { it == "STOPPED" || it == "OK" }
    }

    private fun stripEcho(cmd: String, raw: String): String {
        val lines = raw.split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        val norm = cmd.replace(" ", "").uppercase()
        if (lines.isNotEmpty() && lines[0].replace(" ", "").uppercase() == norm) lines.removeAt(0)
        return lines.joinToString("\n")
    }

    private fun String.clean() = replace("\r", "\\r").replace("\n", "\\n")
}
