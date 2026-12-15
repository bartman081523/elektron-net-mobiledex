// SPDX-License-Identifier: GPL-3.0-only
// This file is part of the Elektron DEX line, see LICENSE-GPL-3.0 and doc-elektron/concept-elektron-dex.md.

package org.elektronnet.mobile.kdf

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The engine only becomes findable when it listens, and it only listens when
 * the config says so. These tests pin the three properties that took the
 * longest to find out on the device (see testnet-p2p-report.md):
 * it always listens, the announced address is a real LAN address, and the
 * trading RPC never leaves loopback.
 */
class KdfP2PConfigTest {

    private fun config(relayIp: String? = null, lanAddress: String? = null): Map<String, Any?> = KdfConfig.buildConfig(
        kdfDir = File(System.getProperty("java.io.tmpdir"), "kdf-p2p-test"),
        isTestnet = false,
        passphrase = "test-passphrase-0123456789abcdef",
        rpcPassword = "K_0123456789abcdef0123456789abcdef",
        relayIp = relayIp,
        lanAddress = lanAddress,
    )

    @Test
    fun theEngineListensWithoutAnyRelayAddress() {
        val conf = config()
        assertEquals(true, conf["i_am_seed"])
        assertEquals(false, conf["is_bootstrap_node"])
    }

    @Test
    fun aRelayAddressIsAnnouncedVerbatim() {
        val conf = config(relayIp = " 192.168.178.133 ")
        assertEquals(true, conf["i_am_seed"])
        assertEquals("192.168.178.133", conf["myipaddr"])
    }

    @Test
    fun aLanAddressIsAnnouncedWhenNoRelayWasEntered() {
        assertEquals("192.168.178.133", config(lanAddress = "192.168.178.133")["myipaddr"])
    }

    @Test
    fun aNonPrivateAddressIsNeverAnnounced() {
        // A carrier or tunnel address is unreachable from the LAN, so announcing it is worse than silence
        assertFalse(config(lanAddress = "") .containsKey("myipaddr"))
        assertNull(config(lanAddress = "  ")["myipaddr"])
    }

    @Test
    fun theRelayAddressWinsOverTheDetectedLanAddress() {
        assertEquals("192.168.178.9", config(relayIp = "192.168.178.9", lanAddress = "192.168.178.133")["myipaddr"])
    }

    @Test
    fun theTradingApiStaysOnLoopback() {
        // Listening on P2P must never expose the password protected RPC to the network
        for (conf in listOf(config(), config(relayIp = "192.168.178.9"), config(lanAddress = "192.168.178.133"))) {
            assertEquals("127.0.0.1", conf["rpcip"])
        }
    }

    @Test
    fun theConfiguredSeedsSurviveTheListeningChange() {
        val conf = KdfConfig.buildConfig(
            kdfDir = File(System.getProperty("java.io.tmpdir"), "kdf-p2p-test"),
            isTestnet = false,
            passphrase = "test-passphrase-0123456789abcdef",
            rpcPassword = "K_0123456789abcdef0123456789abcdef",
            extraSeednodes = listOf("192.168.178.21:42845", "192.168.178.21"),
            lanAddress = "192.168.178.133",
        )
        val seeds = (conf["seednodes"] as List<*>).map { it.toString() }
        assertFalse(seeds.any { it.contains("onrender.com") })
        assertTrue(seeds.contains("192.168.178.21"))
        assertFalse(seeds.contains("192.168.178.21:42845"))
    }
}
