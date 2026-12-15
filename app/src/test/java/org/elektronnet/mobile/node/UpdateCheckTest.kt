package org.elektronnet.mobile.node

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {
    private fun release(
        tag: String,
        prerelease: Boolean,
        name: String = "Elektron DEX $tag",
        draft: Boolean = false,
        assets: List<String> = emptyList(),
    ): String {
        val assetJson = assets.joinToString(",") { assetName ->
            """{"name":"$assetName","browser_download_url":"https://github.com/bartman081523/elektron-net-mobiledex/releases/download/$tag/$assetName"}"""
        }
        return """{"tag_name":"$tag","prerelease":$prerelease,"draft":$draft,"name":"$name","assets":[$assetJson]}"""
    }

    private val matrixReleases = "[" + listOf(
        // Mainnet + Testnet release (non-debug)
        release(
            tag = "v4.0.7-m0.2.3",
            prerelease = false,
            assets = listOf("Elektron-Mobile-4.0.7-m0.2.3.apk", "Elektron-Mobile-4.0.7-m0.2.3-testnet.apk", "SHA256SUMS.txt"),
        ),
        release(
            tag = "v4.0.7-m0.2.4-rc1",
            prerelease = true,
            assets = listOf("Elektron-DEX-4.0.7-m0.2.4-rc1.apk", "Elektron-DEX-4.0.7-m0.2.4-rc1-testnet.apk"),
        ),
        release(
            tag = "v4.0.7-m0.2.4",
            prerelease = false,
            assets = listOf("Elektron-DEX-4.0.7-m0.2.4.apk", "Elektron-DEX-4.0.7-m0.2.4-testnet.apk"),
        ),
        // Mainnet + Testnet debug prereleases
        release(
            tag = "v4.0.7-m0.2.5-debug",
            prerelease = true,
            name = "Elektron DEX v4.0.7-m0.2.5-debug (debug test build)",
            assets = listOf("Elektron-DEX-4.0.7-m0.2.5-debug.apk", "Elektron-DEX-4.0.7-m0.2.5-testnet-debug.apk"),
        ),
        // Draft higher release must always be ignored
        release(
            tag = "v9.0.0-m9.9.9",
            prerelease = false,
            draft = true,
            assets = listOf("Elektron-DEX-9.0.0-m9.9.9.apk", "Elektron-DEX-9.0.0-m9.9.9-testnet.apk"),
        ),
    ).joinToString(",") + "]"

    @Test
    fun parsesNodeWalletCandidateAndDebugTags() {
        val v = AppVersion.parse("v4.0.4-m0.1.0")!!
        assertEquals(listOf(4, 0, 4), v.node)
        assertEquals(listOf(0, 1, 0), v.wallet)
        assertNull(v.candidate)
        assertEquals(2, AppVersion.parse("v4.0.4-m0.1.0-rc2")!!.candidate)
        assertEquals(listOf(0, 2, 5), AppVersion.parse("v4.0.7-m0.2.5-debug")!!.wallet)
        assertNull(AppVersion.parse("nightly"))
        assertNull(AppVersion.parse("v4.0.4-m0.1.0-beta"))
        assertTrue(AppVersion.parse("v4.0.4-m0.2.0")!! > AppVersion.parse("v4.0.9-m0.1.9")!!)
    }

    @Test
    fun aCandidateIsOlderThanItsReleaseAndNewerThanTheLastOne() {
        assertTrue(AppVersion.parse("4.0.5-m0.1.3-rc1")!! < AppVersion.parse("4.0.5-m0.1.3-rc2")!!)
        assertTrue(AppVersion.parse("4.0.5-m0.1.3-rc9")!! < AppVersion.parse("4.0.5-m0.1.3")!!)
        assertTrue(AppVersion.parse("4.0.5-m0.1.3-rc1")!! > AppVersion.parse("4.0.5-m0.1.2")!!)
    }

    @Test
    fun releasesAreToldApartByKind() {
        assertEquals(ReleaseKind.Debug, UpdateCheck.kindOf("v4.0.7-m0.2.5-debug", true, "Elektron DEX v4.0.7-m0.2.5-debug"))
        assertEquals(ReleaseKind.Test, UpdateCheck.kindOf("v4.0.5-m0.1.4-nightly", true, "Elektron DEX (test build)"))
        assertEquals(ReleaseKind.Candidate, UpdateCheck.kindOf("v4.0.5-m0.1.3-rc1", true, "Elektron DEX"))
        assertEquals(ReleaseKind.Final, UpdateCheck.kindOf("v4.0.5-m0.1.2", false, "Elektron DEX"))
        assertNull(UpdateCheck.kindOf("v4.0.5-m0.1.2", true, "Elektron DEX"))
        assertNull(UpdateCheck.kindOf("nightly", true, "x"))
    }

    @Test
    fun testnetReleaseMatchesOnlyNewerTestnetReleaseAndStaysSilentWhenCurrent() {
        val newer = UpdateCheck.evaluate("4.0.7-m0.2.3", "0.2.3", matrixReleases, isTestnet = true, buildType = "release")
        assertTrue(newer is UpdateResult.Newer)
        newer as UpdateResult.Newer
        assertEquals("v4.0.7-m0.2.4", newer.tag)
        assertEquals(ReleaseKind.Final, newer.kind)
        assertTrue(newer.downloadUrl!!.endsWith("Elektron-DEX-4.0.7-m0.2.4-testnet.apk"))
        assertFalse(newer.downloadUrl!!.contains("-debug"))

        // When already on 4.0.7-m0.2.4, higher debug release 4.0.7-m0.2.5-debug MUST be ignored
        assertEquals(
            UpdateResult.UpToDate,
            UpdateCheck.evaluate("4.0.7-m0.2.4", "0.2.4", matrixReleases, isTestnet = true, buildType = "release"),
        )
    }

    @Test
    fun mainnetReleaseMatchesOnlyNewerMainnetReleaseAndNeverTestnetOrDebug() {
        val newer = UpdateCheck.evaluate("4.0.7-m0.2.3", "0.2.3", matrixReleases, isTestnet = false, buildType = "release")
        assertTrue(newer is UpdateResult.Newer)
        newer as UpdateResult.Newer
        assertEquals("v4.0.7-m0.2.4", newer.tag)
        assertEquals(ReleaseKind.Final, newer.kind)
        assertTrue(newer.downloadUrl!!.endsWith("Elektron-DEX-4.0.7-m0.2.4.apk"))
        assertFalse(newer.downloadUrl!!.contains("-testnet"))
        assertFalse(newer.downloadUrl!!.contains("-debug"))

        assertEquals(
            UpdateResult.UpToDate,
            UpdateCheck.evaluate("4.0.7-m0.2.4", "0.2.4", matrixReleases, isTestnet = false, buildType = "release"),
        )
    }

    @Test
    fun testnetDebugMatchesOnlyNewerTestnetDebugAndIgnoresRelease() {
        val newer = UpdateCheck.evaluate("4.0.7-m0.2.4-debug", "0.2.4", matrixReleases, isTestnet = true, buildType = "debug")
        assertTrue(newer is UpdateResult.Newer)
        newer as UpdateResult.Newer
        assertEquals("v4.0.7-m0.2.5-debug", newer.tag)
        assertEquals(ReleaseKind.Debug, newer.kind)
        assertTrue(newer.downloadUrl!!.endsWith("Elektron-DEX-4.0.7-m0.2.5-testnet-debug.apk"))

        // Same version on testnet debug -> silent (UpToDate)
        assertEquals(
            UpdateResult.UpToDate,
            UpdateCheck.evaluate("4.0.7-m0.2.5-debug", "0.2.5", matrixReleases, isTestnet = true, buildType = "debug"),
        )
    }

    @Test
    fun mainnetDebugMatchesOnlyNewerMainnetDebugAndNeverTestnet() {
        val newer = UpdateCheck.evaluate("4.0.7-m0.2.4-debug", "0.2.4", matrixReleases, isTestnet = false, buildType = "debug")
        assertTrue(newer is UpdateResult.Newer)
        newer as UpdateResult.Newer
        assertEquals("v4.0.7-m0.2.5-debug", newer.tag)
        assertEquals(ReleaseKind.Debug, newer.kind)
        assertTrue(newer.downloadUrl!!.endsWith("Elektron-DEX-4.0.7-m0.2.5-debug.apk"))
        assertFalse(newer.downloadUrl!!.contains("-testnet"))

        // Same version -> silent
        assertEquals(
            UpdateResult.UpToDate,
            UpdateCheck.evaluate("4.0.7-m0.2.5-debug", "0.2.5", matrixReleases, isTestnet = false, buildType = "debug"),
        )
    }

    @Test
    fun releaseWithoutMatchingVariantAssetIsIgnoredEvenWithHigherTag() {
        val onlyMainnetDebug = "[" + release(
            tag = "v4.0.8-m0.3.0-debug",
            prerelease = true,
            name = "Elektron DEX v4.0.8-m0.3.0-debug (debug)",
            assets = listOf("Elektron-DEX-4.0.8-m0.3.0-debug.apk"),
        ) + "]"
        // Testnet Debug must NOT match a release lacking the -testnet-debug.apk asset
        assertEquals(
            UpdateResult.Unknown,
            UpdateCheck.evaluate("4.0.7-m0.2.5-debug", "0.2.5", onlyMainnetDebug, isTestnet = true, buildType = "debug"),
        )
        // Mainnet Release must NOT match a debug-only release
        assertEquals(
            UpdateResult.Unknown,
            UpdateCheck.evaluate("4.0.7-m0.2.4", "0.2.4", onlyMainnetDebug, isTestnet = false, buildType = "release"),
        )
    }

    @Test
    fun badInputIsUnknown() {
        assertEquals(UpdateResult.Unknown, UpdateCheck.evaluate("dev", "x", matrixReleases, isTestnet = true, buildType = "debug"))
        assertEquals(UpdateResult.Unknown, UpdateCheck.evaluate("4.0.4-m0.1.0", "0.1.0", "not json", isTestnet = true, buildType = "debug"))
        assertEquals(UpdateResult.Unknown, UpdateCheck.evaluate("4.0.4-m0.1.0", "0.1.0", "[]", isTestnet = true, buildType = "release"))
        assertEquals(
            UpdateResult.Unknown,
            UpdateCheck.evaluate(
                "4.0.4-m0.1.0",
                "0.1.0",
                "[" + release("v9.0.0-m0.1.0", false, draft = true, assets = listOf("Elektron-DEX-9.0.0-m0.1.0.apk")) + "]",
                isTestnet = false,
                buildType = "release",
            ),
        )
    }

    @Test
    fun checksHappenOnceADayAndRetryAfterAnHour() {
        val h = 60L * 60 * 1000
        assertTrue(UpdateCheck.due(0, 0, 100 * h))
        assertFalse(UpdateCheck.due(100 * h, 100 * h, 110 * h))
        assertTrue(UpdateCheck.due(100 * h, 100 * h, 124 * h))
        assertFalse(UpdateCheck.due(100 * h, 123 * h + h / 2, 124 * h))
        assertTrue(UpdateCheck.due(100 * h, 123 * h, 124 * h))
    }
}
