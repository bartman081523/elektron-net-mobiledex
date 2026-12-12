// SPDX-License-Identifier: GPL-3.0-only
// This file is part of the Elektron DEX line, see LICENSE-GPL-3.0 and doc-elektron/concept-elektron-dex.md.

package org.elektronnet.mobile.kdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanAddressTest {

    @Test
    fun picksThePrivateAddressOutOfTheDeviceAddresses() {
        assertEquals("192.168.178.133", LanAddress.pick(listOf("127.0.0.1", "192.168.178.133")))
        assertEquals("10.0.2.15", LanAddress.pick(listOf("10.0.2.15")))
        assertEquals("172.16.5.4", LanAddress.pick(listOf("172.16.5.4")))
        assertEquals("172.31.5.4", LanAddress.pick(listOf("172.31.5.4")))
    }

    @Test
    fun refusesAddressesThatAreNotOnTheLocalNetwork() {
        // A carrier address or a public one cannot be reached from the WLAN and would poison myipaddr
        assertNull(LanAddress.pick(listOf("100.64.1.2", "8.8.8.8", "fe80::1")))
        assertNull(LanAddress.pick(listOf("172.15.0.1", "172.32.0.1")))
        assertNull(LanAddress.pick(emptyList()))
        assertNull(LanAddress.pick(listOf("", "  ")))
    }

    @Test
    fun understandsThePrivateRangesOfRfc1918() {
        assertTrue(LanAddress.isPrivateV4("192.168.0.1"))
        assertTrue(LanAddress.isPrivateV4("10.255.255.254"))
        assertTrue(LanAddress.isPrivateV4("172.16.0.1"))
        assertTrue(LanAddress.isPrivateV4("172.31.255.254"))
        assertFalse(LanAddress.isPrivateV4("172.32.0.1"))
        assertFalse(LanAddress.isPrivateV4("192.169.0.1"))
        assertFalse(LanAddress.isPrivateV4("11.0.0.1"))
        assertFalse(LanAddress.isPrivateV4("not-an-address"))
        assertFalse(LanAddress.isPrivateV4("192.168.1"))
        assertFalse(LanAddress.isPrivateV4("192.168.1.256"))
    }

    @Test
    fun keepsTheOrderOfTheInterfaces() {
        // The first private address wins, so a stable interface order gives a stable announcement
        assertEquals("10.1.1.1", LanAddress.pick(listOf("10.1.1.1", "192.168.1.1")))
    }
}
