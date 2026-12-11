// SPDX-License-Identifier: GPL-3.0-only
// This file is part of the Elektron DEX line, see LICENSE-GPL-3.0 and doc-elektron/concept-elektron-dex.md.

package org.elektronnet.mobile.kdf

import android.content.Context
import android.net.ConnectivityManager
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * The address the engine announces to other peers.
 *
 * The engine used to announce nothing unless the user typed a relay IP, which
 * meant it never listened for other phones (testnet-p2p-report.md). The address
 * has to be a private one: a carrier or tunnel address is either unreachable
 * from the LAN or wrong once the route changes, and the engine cannot recover
 * from a wrong myipaddr.
 */
object LanAddress {

    /**
     * Picks the LAN address out of the addresses the device holds: the first
     * private one in the given order, loopback excluded. Returns null when the
     * device has no private address, which leaves myipaddr unset rather than
     * announcing something unreachable.
     */
    fun pick(candidates: List<String>): String? = candidates
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() && isPrivateV4(it) }

    /** RFC 1918 addresses only; 172.16.0.0/12 means 172.16 through 172.31. */
    fun isPrivateV4(address: String): Boolean {
        val parts = address.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it < 0 || it > 255 }) return false
        return when (octets[0]) {
            10 -> true
            192 -> octets[1] == 168
            172 -> octets[1] in 16..31
            else -> false
        }
    }

    /** The addresses of this device that are up, in interface order. */
    fun candidates(): List<String> = try {
        NetworkInterface.getNetworkInterfaces()
            ?.toList()
            .orEmpty()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { iface -> iface.inetAddresses.toList().filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress } }
    } catch (_: Exception) {
        emptyList()
    }

    /** LAN address for the engine, or null when the phone is on mobile data only. */
    fun current(context: Context?): String? {
        pick(candidates())?.let { return it }
        // A VPN or a network that hides its interface still shows the address in LinkProperties
        val manager = context?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        val links = try {
            manager.allNetworks.mapNotNull { manager.getLinkProperties(it) }
        } catch (_: Exception) {
            return null
        }
        return pick(links.flatMap { it.linkAddresses.mapNotNull { link -> link.address.hostAddress } })
    }
}
