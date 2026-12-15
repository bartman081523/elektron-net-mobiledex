package org.elektronnet.mobile.node

import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkPortsTest {
    @Test
    fun keepsPreferredNodePortsWhenFree() {
        val ports = NetworkPorts.Testnet.resolveNodePorts(
            preferredRpc = 48332,
            preferredP2p = 48333,
            isLoopbackFree = { true },
            isAnyFree = { true },
        )
        assertEquals(NodePorts(rpc = 48332, p2p = 48333), ports)
    }

    @Test
    fun stepsAwayWhenAnotherWalletHoldsDefaultPortsAndOnionSocket() {
        val busyLoopback = setOf(48332, 48334)
        val busyAny = setOf(48333)
        val ports = NetworkPorts.Testnet.resolved { true }.resolveNodePorts(
            preferredRpc = 48332,
            preferredP2p = 48333,
            isLoopbackFree = { it !in busyLoopback },
            isAnyFree = { it !in busyAny },
        )
        assertEquals(NodePorts(rpc = 48342, p2p = 48343), ports)
    }

    @Test
    fun avoidsPortThatCollidesWithOnionPortOrResolvedTorI2p() {
        val resolvedNet = NetworkPorts(torSocks = 19060, torControl = 19061, i2pSam = 17666)
        // Simulate 48333 bound on any, 48344 (+1 of 48343) busy on loopback -> must step to 48353
        val busyLoopback = setOf(48332, 48344)
        val busyAny = setOf(48333)
        val ports = resolvedNet.resolveNodePorts(
            preferredRpc = 48332,
            preferredP2p = 48333,
            isLoopbackFree = { it !in busyLoopback },
            isAnyFree = { it !in busyAny },
        )
        assertEquals(NodePorts(rpc = 48342, p2p = 48353), ports)
    }
}
