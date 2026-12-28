package dev.redline.obd.core.update

/*
 * Update checking: which published release (if any) is newer than the installed version, and
 * the changelog to show for it. Plain Kotlin so it's covered by JVM tests; the network call and
 * the JSON parsing live in UpdateChecker (app/Platform side).
 */

/** One published GitHub release. [notes] is the release body (Markdown). */
data class ReleaseInfo(val version: String, val notes: String, val apkUrl: String?, val pageUrl: String)

/** The newest release and the combined changelog of every release newer than the installed one. */
data class UpdateInfo(val latest: ReleaseInfo, val changelog: List<Pair<String, String>>)

/** The parts of the update check that need no network: comparing versions and reading GitHub's answer. */
object Updates {
    /**
     * Compares two version names like "0.4.2" or "v1.0.0-beta". Numeric parts are compared in
     * order and missing parts count as 0, so "1.2" == "1.2.0". Anything after a "-" or "+" is
     * ignored. Returns <0, 0 or >0 like compareTo.
     */
    fun compare(a: String, b: String): Int {
        fun parts(v: String) = v.trim().removePrefix("v").removePrefix("V")
            .substringBefore('-').substringBefore('+')
            .split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val x = parts(a); val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    /**
     * From the published releases (any order), picks those newer than [installed]. Returns null
     * when there's nothing newer.
     */
    fun newer(releases: List<ReleaseInfo>, installed: String): UpdateInfo? {
        val newer = releases.filter { compare(it.version, installed) > 0 }.sortedWith { a, b -> compare(b.version, a.version) }
        if (newer.isEmpty()) return null
        return UpdateInfo(newer.first(), newer.map { it.version to cleanNotes(it.notes) })
    }

    /**
     * Release notes without the install instructions, checksum and Ko-fi line the release
     * workflows add at the end (everything from the "**Install:**" or "**Download:**" line on).
     */
    fun cleanNotes(body: String): String {
        val lines = body.replace("\r\n", "\n").lines()
        val cut = lines.indexOfFirst { it.startsWith("**Install:**") || it.startsWith("**Download:**") }
        return (if (cut >= 0) lines.take(cut) else lines).joinToString("\n").trim()
    }
}
