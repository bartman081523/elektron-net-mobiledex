package org.elektronnet.mobile.node

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PeerAddressTest {
    private val onion = "a".repeat(56) + ".onion"
    private val i2p = "b".repeat(52) + ".b32.i2p"

    @Test
    fun acceptsOnionAddresses() {
        assertEquals(onion, PeerAddress.parse(onion))
        assertEquals("$onion:8333", PeerAddress.parse("  ${onion.uppercase()}:8333 "))
        assertNull(PeerAddress.parse("a".repeat(55) + ".onion"))
        assertNull(PeerAddress.parse("$onion:0"))
        assertNull(PeerAddress.parse("$onion:70000"))
        assertTrue(PeerAddress.isOnion(onion) && !PeerAddress.isI2p(onion) && !PeerAddress.isClearnet(onion))
    }

    @Test
    fun acceptsI2pAddressesWithPortZero() {
        assertEquals("$i2p:0", PeerAddress.parse(i2p))
        assertEquals("$i2p:0", PeerAddress.parse("$i2p:1234"))
        assertEquals(i2p, PeerAddress.shown("$i2p:0"))
        assertTrue(PeerAddress.isI2p("$i2p:0") && !PeerAddress.isOnion(i2p) && !PeerAddress.isClearnet("$i2p:0"))
    }

    @Test
    fun acceptsClearnetPeersSoALocalFullNodeCanBeOne() {
        // The isolated test chain has one public peer and it is pruned: it hands
        // out headers but never blocks. Without a clearnet peer the phone cannot
        // get past height 0, so an IPv4 literal with a port has to be accepted.
        assertEquals("192.168.178.21:48333", PeerAddress.parse("192.168.178.21:48333"))
        assertEquals("192.168.178.21:48333", PeerAddress.parse("  192.168.178.21:48333  "))
        assertEquals("127.0.0.1:48333", PeerAddress.parse("127.0.0.1:48333"))
        // a bare host is fine too, the node then dials the chain's default port
        assertEquals("192.168.178.21", PeerAddress.parse("192.168.178.21"))
        assertEquals("node.example.org:48333", PeerAddress.parse("Node.Example.org:48333"))
        assertEquals("node.example.org", PeerAddress.parse("node.example.org"))
        assertTrue(PeerAddress.isClearnet("192.168.178.21:48333"))
    }

    @Test
    fun rejectsAnythingThatIsNotAnAddress() {
        assertNull(PeerAddress.parse(""))
        assertNull(PeerAddress.parse("   "))
        assertNull(PeerAddress.parse("example"))
        assertNull(PeerAddress.parse("1.2.3.4:0"))
        assertNull(PeerAddress.parse("1.2.3.4:70000"))
        assertNull(PeerAddress.parse("1.2.3.4:abc"))
        assertNull(PeerAddress.parse("999.1.1.1:8333"))
        assertNull(PeerAddress.parse("1.2.3.4:8333 -connect=evil"))
        assertNull(PeerAddress.parse("1.2.3.4:8333\n-connect=evil"))
        assertNull(PeerAddress.parse("-connect=evil"))
        assertNull(PeerAddress.parse("example..org"))
        assertNull(PeerAddress.parse("example.c0m"))
        // a malformed anonymity address is a typo, never a clearnet host
        assertNull(PeerAddress.parse("short.onion"))
        assertNull(PeerAddress.parse("short.onion:8333"))
        assertNull(PeerAddress.parse("b".repeat(52) + ".b32.i2p:99999"))
    }

    @Test
    fun peersGoIntoTheNodeArgumentsWithoutTriggeringARestart() {
        val tor = TorSettings(enabled = true)
        val withPeers = NetworkSettings(tor, I2pSettings(enabled = true), listOf(onion, "$i2p:1", "junk", onion))
        val without = NetworkSettings(tor, I2pSettings(enabled = true))
        val config = NodeConfig(File("elektrond"), File("data"), Chain.Regtest, 18443, 18444, network = withPeers)
        val args = config.arguments()
        assertTrue("-addnode=$onion" in args)
        assertTrue("-addnode=$i2p:0" in args)
        assertEquals(2, args.count { it.startsWith("-addnode=") })
        assertEquals(config.networkArgs(), config.copy(network = without).networkArgs())
        assertFalse(config.copy(network = NetworkSettings(TorSettings(enabled = false), I2pSettings(enabled = true), listOf(onion))).arguments().any { it.startsWith("-addnode=") })
    }

    @Test
    fun aClearnetPeerIsUsedEvenWhenBothAnonymityNetworksAreOff() {
        // Otherwise a user who switched Tor and I2P off could never point the
        // node at a full node on the same LAN.
        val off = NetworkSettings(TorSettings(enabled = false), I2pSettings(enabled = false), listOf("192.168.178.21:48333"))
        assertEquals(listOf("192.168.178.21:48333"), off.activePeers())
        val config = NodeConfig(File("elektrond"), File("data"), Chain.Regtest, 18443, 18444, network = off)
        assertTrue("-addnode=192.168.178.21:48333" in config.arguments())
    }

    @Test
    fun anOnionPeerStillNeedsTorAndAnI2pPeerStillNeedsI2p() {
        val both = NetworkSettings(TorSettings(enabled = false), I2pSettings(enabled = false), listOf(onion, i2p))
        assertTrue(both.activePeers().isEmpty())
        val torOn = NetworkSettings(TorSettings(enabled = true), I2pSettings(enabled = false), listOf(onion, i2p))
        assertEquals(listOf(onion), torOn.activePeers())
    }
}

class PeerQrTest {
    @Test
    fun anUpperCaseAddressStillParsesSoItCanBeShownAsACompactQrCode() {
        val onion = "a".repeat(56) + ".onion:8333"
        assertEquals(onion, PeerAddress.parse(onion.uppercase()))
        val i2p = "b".repeat(52) + ".b32.i2p"
        assertEquals("$i2p:0", PeerAddress.parse(i2p.uppercase()))
    }
}
