package org.elektronnet.mobile.node

/**
 * Single Point of Responsibility helper for CHANGELOG.md bundled into `assets/docs/CHANGELOG.md`.
 */
object ChangelogDoc {
    const val CHANGELOG_URL = "https://github.com/bartman081523/elektron-net-mobiledex/blob/m1-swap-layer/CHANGELOG.md"
    const val ASSET_PATH = "docs/CHANGELOG.md"

    data class Entry(
        val heading: String,
        val highlights: List<String>,
    )

    fun currentVersionKey(versionCode: Int, versionName: String, mobileVersion: String): String =
        "$versionCode|$mobileVersion|$versionName"

    fun shouldShowUpdateWelcome(
        isConfigured: Boolean,
        lastSeenVersion: String,
        currentKey: String,
    ): Boolean = isConfigured && lastSeenVersion != currentKey

    fun latestEntry(markdown: String, maxBullets: Int = 8): Entry? {
        var heading: String? = null
        val bullets = mutableListOf<String>()
        for (rawLine in markdown.lineSequence()) {
            val line = rawLine.trim()
            if (line.startsWith("## ")) {
                if (heading != null) break
                heading = line.removePrefix("## ").trim()
                continue
            }
            if (heading != null && (line.startsWith("- ") || line.startsWith("* "))) {
                val cleaned = line.drop(2).trim().replace("**", "")
                if (cleaned.isNotEmpty()) {
                    bullets += cleaned
                    if (bullets.size >= maxBullets) break
                }
            }
        }
        val title = heading?.takeIf { it.isNotEmpty() } ?: return null
        return Entry(heading = title, highlights = bullets)
    }
}
