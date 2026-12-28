package dev.redline.obd.core.data

import dev.redline.obd.core.obd.Expression

/**
 * Reads and writes the community "Torque-format" PID CSV layout:
 * Name, ShortName, ModeAndPID, Equation, Min Value, Max Value, Units, Header
 * (extra columns such as diagnostic start/stop commands are ignored).
 * Redline ships no PID lists itself; users import files they've obtained.
 */
object TorqueCsv {

    /** The PIDs read, and the rows left out as (name, reason). */
    data class ImportResult(val pids: List<CustomPid>, val skipped: List<Pair<String, String>>)

    /** Read a file. [newId] gives each PID an id. */
    fun import(text: String, newId: () -> String): ImportResult {
        val out = mutableListOf<CustomPid>()
        val skipped = mutableListOf<Pair<String, String>>()
        for (raw in text.lineSequence()) {
            val line = raw.trim().removePrefix("\uFEFF") // byte-order mark that Excel adds to CSV files
            if (line.isEmpty() || line.startsWith("#")) continue
            val f = splitCsv(line)
            if (f.size < 4) continue
            if (f[0].equals("Name", true) && f[2].contains("PID", true)) continue // header row
            val name = f[0].trim()
            val request = f[2].trim().removePrefix("0x").removePrefix("0X").replace(" ", "").uppercase()
            val eq = f[3].trim()
            if (name.isEmpty()) continue
            if (request.length < 2 || request.length % 2 != 0 || !request.all { it in '0'..'9' || it in 'A'..'F' }) {
                skipped += name to "request \"${f[2]}\" isn't hex"; continue
            }
            if (eq.contains("Val{", true) || eq.contains("LOOKUP", true)) {
                skipped += name to "references other sensors or lookup tables"; continue
            }
            val err = Expression.validate(eq)
            if (err != null) { skipped += name to err; continue }
            val header = f.getOrNull(7)?.trim()?.removePrefix("0x")?.uppercase()?.takeIf { it.isNotEmpty() && it != "AUTO" } ?: ""
            out += CustomPid(
                id = newId(), name = name, short = f.getOrNull(1)?.trim().orEmpty().ifEmpty { name.take(10) },
                request = request, header = header, equation = eq,
                min = f.getOrNull(4)?.trim()?.toDoubleOrNull() ?: 0.0,
                max = f.getOrNull(5)?.trim()?.toDoubleOrNull() ?: 100.0,
                unit = f.getOrNull(6)?.trim().orEmpty(),
            )
        }
        return ImportResult(out, skipped)
    }

    /** Write [pids] in the same format. */
    fun export(pids: List<CustomPid>): String = buildString {
        append("Name,ShortName,ModeAndPID,Equation,Min Value,Max Value,Units,Header\n")
        for (p in pids) {
            append(listOf(p.name, p.short, p.request, p.equation, fmt(p.min), fmt(p.max), p.unit, p.header).joinToString(",") { q(it) })
            append('\n')
        }
    }

    private fun fmt(d: Double) = if (d == Math.rint(d)) d.toLong().toString() else d.toString()
    private fun q(s: String) = if (s.any { it == ',' || it == '"' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    private fun splitCsv(line: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { out += sb.toString(); sb.clear() }
                else -> sb.append(c)
            }
            i++
        }
        out += sb.toString()
        return out
    }
}
