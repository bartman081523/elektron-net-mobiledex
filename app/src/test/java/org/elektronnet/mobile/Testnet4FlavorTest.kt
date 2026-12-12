// SPDX-License-Identifier: GPL-3.0-only
// This file is part of the Elektron DEX line, see LICENSE-GPL-3.0 and doc-elektron/concept-elektron-dex.md.

package org.elektronnet.mobile

import org.elektronnet.mobile.node.Chain
import org.elektronnet.mobile.wallet.AddressCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The testnet flavor moved from the dead Testnet3 to Testnet4. The values below
 * come from the node itself: `elektrond -testnet4 getblockchaininfo` reports the
 * chain as testnet4, the P2P port is 48333 and the RPC port 48332
 * (doc-elektron/guideline-distribution-and-signing.md).
 *
 * The test source set is shared by both flavors, so the assertions about the
 * testnet flavor run only in the testnet build.
 */
class Testnet4FlavorTest {

    private fun onTestnetFlavor() = assumeTrue("testnet flavor only", ChainConfig.isTestnet)

    @Test
    fun theTestnetFlavorRunsOnTestnet4() {
        onTestnetFlavor()
        assertEquals("testnet", ChainConfig.chain)
        assertEquals("-testnet4", ChainConfig.nodeChainArg)
        assertEquals("node-testnet4", ChainConfig.datadirName)
    }

    @Test
    fun theChainArgumentReachesTheNode() {
        onTestnetFlavor()
        val chain = Chain.fromBuildName(ChainConfig.chain)
        assertEquals(ChainConfig.nodeChainArg, chain.arg)
        assertEquals("testnet4", chain.subdir)
    }

    @Test
    fun portsAreTheTestnet4Ports() {
        onTestnetFlavor()
        assertEquals(48333, ChainConfig.p2pPort)
        assertEquals(48332, ChainConfig.rpcPort)
    }

    @Test
    fun theEngineKeepsItsOwnPortSoBothFlavorsCanRunTogether() {
        // mainnet 7825, testnet 7823: the two engines must not collide on one phone
        assertEquals(if (ChainConfig.isTestnet) 7823 else 7825, org.elektronnet.mobile.kdf.KdfConfig.DEFAULT_RPC_PORT)
    }

    @Test
    fun theAddressPrefixMatchesTheBundledNode() {
        // Measured on 2026-12-12: the node from our fork v4.0.7 derives tbe1q... on
        // Testnet4, and the v4.0.6 node it replaced derived tb1q... and was rejected.
        assertEquals("tbe", AddressCheck.TESTNET_HRP)
        onTestnetFlavor()
        assertEquals("tbe", ChainConfig.bech32Hrp)
    }

    @Test
    fun thePublicTestnet4PeerIsUsed() {
        onTestnetFlavor()
        assertEquals(listOf("testnet4.phtn.space"), ChainConfig.testnet4Peers)
    }

    @Test
    fun theOldTestnet3ChainIsNotTouched() {
        onTestnetFlavor()
        // The previous chain stays on disk as an archive, the new one lives next to it
        assertFalse(Chain.fromBuildName(ChainConfig.chain).subdir == "testnet3")
        assertFalse(ChainConfig.datadirName == "node-testnet")
    }

    @Test
    fun theMainnetFlavorAnnouncesNoTestnetPeers() {
        assumeTrue("mainnet flavor only", !ChainConfig.isTestnet)
        assertTrue(ChainConfig.testnet4Peers.isEmpty())
        assertEquals("", ChainConfig.nodeChainArg)
        assertEquals("node", ChainConfig.datadirName)
    }
}
