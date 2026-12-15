// SPDX-License-Identifier: GPL-3.0-only
// This file is part of the Elektron DEX line, see LICENSE-GPL-3.0 and doc-elektron/concept-elektron-dex.md.

package org.elektronnet.mobile.kdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A seed line the engine cannot parse makes the whole engine refuse to start,
 * and the app used to pass such a line through without a word. On the device
 * that looked like a dead engine, not like a typo: `seed=192.168.178.26:43331`
 * killed the start, `seed=192.168.178.26` worked (testnet4-bootstrap-blocker.md).
 *
 * The rules below are the engine's own (`RelayAddress::from_str` in
 * mm2src/mm2_p2p/src/relay_address.rs): a bare IPv4 literal, a DNS name,
 * `ws://host[:port]` or `wss://host[:port]` — nothing else.
 */
class KdfSeedValidationTest {

    @Test
    fun aBareIpAddressIsAccepted() {
        assertTrue(KdfNetProfile.validSeed("192.168.178.26"))
        assertTrue(KdfNetProfile.validSeed("10.0.0.5"))
        assertTrue(KdfNetProfile.validSeed("127.0.0.1"))
        assertTrue(KdfNetProfile.validSeed("  192.168.178.26  "))
    }

    @Test
    fun aHostNameIsAccepted() {
        assertTrue(KdfNetProfile.validSeed("testnet4.phtn.space"))
        assertTrue(KdfNetProfile.validSeed("elektron-market.onrender.com"))
        assertTrue(KdfNetProfile.validSeed("seed0.eleknet.org"))
    }

    @Test
    fun aWebSocketSeedCarriesItsOwnPort() {
        // The ws/wss forms are the one place the engine does take an explicit port
        assertTrue(KdfNetProfile.validSeed("wss://elektron-market.onrender.com:443"))
        assertTrue(KdfNetProfile.validSeed("ws://192.168.178.26:43331"))
        assertTrue(KdfNetProfile.validSeed("wss://elektron-market.onrender.com"))
        assertEquals(SeedProblem.BadPort, KdfNetProfile.seedProblem("wss://host.example:99999"))
    }

    @Test
    fun anIpWithAPortIsRejectedWithTheReason() {
        // The exact line that stopped the engine on the device
        assertEquals(SeedProblem.PortNotAllowed, KdfNetProfile.seedProblem("192.168.178.26:43331"))
        assertFalse(KdfNetProfile.validSeed("192.168.178.26:43331"))
        assertFalse(KdfNetProfile.validSeed("10.0.0.5:1234"))
    }

    @Test
    fun nonsenseIsRejected() {
        assertEquals(SeedProblem.Empty, KdfNetProfile.seedProblem(""))
        assertEquals(SeedProblem.Empty, KdfNetProfile.seedProblem("   "))
        assertEquals(SeedProblem.NotAnAddress, KdfNetProfile.seedProblem("not a seed"))
        assertEquals(SeedProblem.NotAnAddress, KdfNetProfile.seedProblem("192.168.178.256"))
        assertEquals(SeedProblem.NotAnAddress, KdfNetProfile.seedProblem("192.168.178"))
    }

    @Test
    fun theEnginePortFollowsFromTheNetid() {
        // Measured on both phones: netid 8888 binds tcp 43331 and wss 43341.
        // This is why a seed never carries a port in the bare form.
        assertEquals(43331, KdfNetProfile.portForNetid(8888, KdfNetProfile.PortKind.Tcp))
        assertEquals(43341, KdfNetProfile.portForNetid(8888, KdfNetProfile.PortKind.Wss))
        assertEquals(43321, KdfNetProfile.portForNetid(8888, KdfNetProfile.PortKind.Rpc))
        // mainnet netid 2: the same formula the engine uses
        assertEquals(7783 + 20 + 2, KdfNetProfile.portForNetid(2, KdfNetProfile.PortKind.Tcp))
    }

    @Test
    fun theFallbackSeedOfThisForkIsAcceptedAndNotCentralRelay() {
        assertTrue(KdfNetProfile.validSeed(KdfConfig.P2P_FALLBACK_SEED))
        assertFalse(KdfConfig.P2P_FALLBACK_SEED.contains("onrender.com"))
        assertTrue(KdfNetProfile.validSeed("testnet4.phtn.space"))
    }

    @Test
    fun anInvalidSeedIsDroppedAndTheValidOnesStay() {
        val mixed = listOf("192.168.178.26", "192.168.178.26:43331", "testnet4.phtn.space")
        val kept = mixed.filter { KdfNetProfile.validSeed(it) }
        assertEquals(listOf("192.168.178.26", "testnet4.phtn.space"), kept)
    }

    @Test
    fun aSeedWithoutAProblemReportsNull() {
        assertNull(KdfNetProfile.seedProblem("192.168.178.26"))
        assertNull(KdfNetProfile.seedProblem("wss://host.example:443"))
    }
}
