package org.elektronnet.mobile.node

enum class AppChannel {
    Debug, Nightly, Release;

    companion object {
        fun fromBuildType(buildType: String): AppChannel = when (buildType.trim().lowercase()) {
            "debug" -> Debug
            "nightly" -> Nightly
            else -> Release
        }
    }
}

data class AppVersion(val node: List<Int>, val wallet: List<Int>, val candidate: Int? = null) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion): Int {
        val w = compareLists(wallet, other.wallet)
        if (w != 0) return w
        val n = compareLists(node, other.node)
        if (n != 0) return n
        // a release candidate is older than the release with the same numbers
        return (candidate ?: Int.MAX_VALUE).compareTo(other.candidate ?: Int.MAX_VALUE)
    }

    private fun compareLists(a: List<Int>, b: List<Int>): Int {
        for (i in 0 until maxOf(a.size, b.size)) {
            val c = (a.getOrElse(i) { 0 }).compareTo(b.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    companion object {
        private val TAG = Regex("""^v?(\d+(?:\.\d+){0,3})(?:-m(\d+(?:\.\d+){0,3}))?(?:-rc(\d+))?(?:-(debug|nightly|dev))?$""")

        fun parse(tag: String): AppVersion? {
            val m = TAG.matchEntire(tag.trim()) ?: return null
            fun nums(text: String?) = text?.takeIf { it.isNotEmpty() }?.split('.')?.map { it.toInt() } ?: emptyList()
            return AppVersion(nums(m.groupValues[1]), nums(m.groups[2]?.value), m.groups[3]?.value?.toInt())
        }
    }
}

// Debug/Test builds carry the public test key; Release candidates and Final releases carry the release key
enum class ReleaseKind { Debug, Test, Candidate, Final }

sealed interface UpdateResult {
    data class Newer(val tag: String, val kind: ReleaseKind, val downloadUrl: String? = null) : UpdateResult
    data object UpToDate : UpdateResult
    data object Unknown : UpdateResult
}

object UpdateCheck {
    const val RELEASES_URL = "https://api.github.com/repos/bartman081523/elektron-net-mobiledex/releases?per_page=30"
    const val RELEASE_URL = "https://github.com/bartman081523/elektron-net-mobiledex/releases/tag/"
    const val INTERVAL_MS = 24L * 60 * 60 * 1000
    const val RETRY_MS = 60L * 60 * 1000

    private const val TEST_TITLE = "test build"
    private const val DEBUG_TITLE = "debug"

    fun current(versionName: String, mobileVersion: String): AppVersion? =
        AppVersion.parse(versionName) ?: AppVersion.parse(mobileVersion)?.let { AppVersion(listOf(0), it.node) }

    fun kindOf(tag: String, prerelease: Boolean, title: String): ReleaseKind? {
        val version = AppVersion.parse(tag) ?: return null
        val trimmed = tag.trim().lowercase()
        return when {
            trimmed.endsWith("-debug") || (prerelease && title.contains(DEBUG_TITLE, ignoreCase = true)) -> ReleaseKind.Debug
            trimmed.endsWith("-nightly") || (prerelease && title.contains(TEST_TITLE, ignoreCase = true)) -> ReleaseKind.Test
            prerelease && version.candidate != null -> ReleaseKind.Candidate
            !prerelease && version.candidate == null -> ReleaseKind.Final
            else -> null
        }
    }

    fun offered(channel: AppChannel): Set<ReleaseKind> = when (channel) {
        AppChannel.Debug -> setOf(ReleaseKind.Debug)
        AppChannel.Nightly -> setOf(ReleaseKind.Test)
        AppChannel.Release -> setOf(ReleaseKind.Candidate, ReleaseKind.Final)
    }

    /**
     * Finds the APK asset matching the exact `(isTestnet, channel)` combination so
     * Testnet/Mainnet and Debug/Release never cross-offer one another.
     */
    fun matchingAssetUrl(release: Map<*, *>, isTestnet: Boolean, channel: AppChannel): String? {
        val assets = (release["assets"] as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }
        if (assets.isEmpty()) return null
        for (asset in assets) {
            val name = (asset["name"] as? String)?.trim()?.lowercase() ?: continue
            if (!name.endsWith(".apk")) continue
            val assetIsTestnet = name.contains("-testnet")
            if (assetIsTestnet != isTestnet) continue
            val assetIsDebug = name.contains("-debug")
            val assetIsNightly = name.contains("-nightly")
            val channelOk = when (channel) {
                AppChannel.Debug -> assetIsDebug && !assetIsNightly
                AppChannel.Nightly -> assetIsNightly || (!assetIsDebug && !assetIsNightly)
                AppChannel.Release -> !assetIsDebug && !assetIsNightly
            }
            if (!channelOk) continue
            val url = (asset["browser_download_url"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            if (url != null) return url
            return ""
        }
        return null
    }

    // Only the newest release matching the exact (isTestnet, buildType) variant is offered.
    fun evaluate(
        versionName: String,
        mobileVersion: String,
        releasesJson: String,
        isTestnet: Boolean,
        buildType: String,
    ): UpdateResult {
        val current = current(versionName, mobileVersion) ?: return UpdateResult.Unknown
        val channel = AppChannel.fromBuildType(buildType)
        val releases = (runCatching { Json.parse(releasesJson) as? List<*> }.getOrNull() ?: return UpdateResult.Unknown).mapNotNull { it as? Map<*, *> }
        val wanted = offered(channel)
        val best = releases
            .filter { it["draft"] != true }
            .mapNotNull { release ->
                val tag = release["tag_name"] as? String ?: return@mapNotNull null
                val kind = kindOf(tag, release["prerelease"] == true, release["name"] as? String ?: "") ?: return@mapNotNull null
                if (kind !in wanted) return@mapNotNull null
                val assetUrl = matchingAssetUrl(release, isTestnet, channel) ?: return@mapNotNull null
                val version = AppVersion.parse(tag) ?: return@mapNotNull null
                Triple(tag, kind, Pair(version, assetUrl.ifEmpty { RELEASE_URL + tag }))
            }
            .maxByOrNull { it.third.first } ?: return UpdateResult.Unknown
        return if (best.third.first > current) {
            UpdateResult.Newer(best.first, best.second, best.third.second)
        } else {
            UpdateResult.UpToDate
        }
    }

    // One check a day, after a failure the next try comes after an hour
    fun due(lastOkMs: Long, lastAttemptMs: Long, nowMs: Long): Boolean =
        nowMs - lastOkMs >= INTERVAL_MS && nowMs - lastAttemptMs >= RETRY_MS
}

object UpdateFetch {
    private const val MAX_BYTES = 1024 * 1024

    fun releases(timeoutMs: Int = 10_000): String {
        val connection = java.net.URL(UpdateCheck.RELEASES_URL).openConnection() as java.net.HttpURLConnection
        try {
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "ElektronDEX")
            if (connection.responseCode != 200) throw java.io.IOException("HTTP ${connection.responseCode}")
            return connection.inputStream.use { stream ->
                val out = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                var left = MAX_BYTES
                while (left > 0) {
                    val n = stream.read(chunk, 0, minOf(chunk.size, left))
                    if (n < 0) break
                    out.write(chunk, 0, n)
                    left -= n
                }
                out.toString(Charsets.UTF_8.name())
            }
        } finally {
            connection.disconnect()
        }
    }
}
