/*
 * Tests for update checking (core/update/Updates.kt): version comparison, picking the releases
 * newer than the installed one, trimming the notes the release workflow appends, and the small
 * Markdown renderer used for the changelog.
 */
package dev.redline.obd

import dev.redline.obd.core.update.ReleaseInfo
import dev.redline.obd.core.update.Updates
import dev.redline.obd.ui.components.markdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
    @Test
    fun `versions compare numerically`() {
        assertTrue(Updates.compare("v0.4.10", "0.4.9") > 0)
        assertTrue(Updates.compare("0.5.0", "0.4.12") > 0)
        assertEquals(0, Updates.compare("v1.2", "1.2.0"))
        assertEquals(0, Updates.compare("1.0.0-beta", "1.0.0"))
        assertTrue(Updates.compare("0.4.1", "0.4.2") < 0)
    }

    @Test
    fun `nothing newer gives null`() {
        val r = listOf(ReleaseInfo("v0.4.2", "", null, ""), ReleaseInfo("v0.4.1", "", null, ""))
        assertNull(Updates.newer(r, "0.4.2"))
    }

    @Test
    fun `newer releases are listed newest first`() {
        val r = listOf(
            ReleaseInfo("v0.4.1", "old", null, ""),
            ReleaseInfo("v0.4.3", "three", "https://x/redline.apk", "https://x/v0.4.3"),
            ReleaseInfo("v0.4.2", "two", null, ""),
        )
        val u = Updates.newer(r, "0.4.1")!!
        assertEquals("v0.4.3", u.latest.version)
        assertEquals(listOf("v0.4.3", "v0.4.2"), u.changelog.map { it.first })
    }

    @Test
    fun `install and checksum lines are cut from the notes`() {
        val body = "### Added\n- Thing\n\n**Install:** download it\n\nSHA-256: `abc`\n\nEnjoying Redline? Ko-fi"
        assertEquals("### Added\n- Thing", Updates.cleanNotes(body))
        assertEquals("Just notes", Updates.cleanNotes("Just notes\n"))
    }

    @Test
    fun `markdown keeps text and drops syntax`() {
        val s = markdown("### Changed\n- **Faster** polling, see [docs](https://x)\n- `calc.grade` added").text
        assertEquals("Changed\n• Faster polling, see docs\n• calc.grade added", s)
    }
}
