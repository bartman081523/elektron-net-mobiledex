package org.elektronnet.mobile.node

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangelogDocTest {
    @Test
    fun parsesLatestSectionFromCanonicalChangelog() {
        val candidates = listOf(File("CHANGELOG.md"), File("../CHANGELOG.md"))
        val file = candidates.firstOrNull { it.isFile }
        assertNotNull("Repo root CHANGELOG.md must exist as Single Point of Responsibility", file)
        val entry = ChangelogDoc.latestEntry(file!!.readText())
        assertNotNull(entry)
        assertTrue(entry!!.heading.contains("m0.2.4"))
        assertTrue(entry.highlights.isNotEmpty())
        assertTrue(entry.highlights.any { it.contains("P2P", ignoreCase = true) })
    }

    @Test
    fun updateWelcomeTriggersOnlyWhenConfiguredAndVersionChanged() {
        val v1 = ChangelogDoc.currentVersionKey(400070203, "4.0.7-m0.2.3", "0.2.3")
        val v2 = ChangelogDoc.currentVersionKey(400070204, "4.0.7-m0.2.4", "0.2.4")

        // First-time install without wallet/node uses FirstRunScreen, not UpdateWelcome
        assertFalse(ChangelogDoc.shouldShowUpdateWelcome(isConfigured = false, lastSeenVersion = "", currentKey = v2))
        // Upgrade from older build without lastSeenVersion key triggers Welcome
        assertTrue(ChangelogDoc.shouldShowUpdateWelcome(isConfigured = true, lastSeenVersion = "", currentKey = v2))
        // Upgrade from v1 -> v2 triggers Welcome
        assertTrue(ChangelogDoc.shouldShowUpdateWelcome(isConfigured = true, lastSeenVersion = v1, currentKey = v2))
        // Same version stays silent
        assertFalse(ChangelogDoc.shouldShowUpdateWelcome(isConfigured = true, lastSeenVersion = v2, currentKey = v2))
    }

    @Test
    fun emptyOrHeaderlessMarkdownReturnsNull() {
        assertEquals(null, ChangelogDoc.latestEntry("# Title only\n\nNo sections yet."))
    }
}
