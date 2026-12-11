package org.elektronnet.mobile.node

/**
 * Turns the text a user (or a QR code) supplies into the form handed to
 * `-addnode`.
 *
 * Three families are accepted:
 *  - Tor v3 onion (`<56 base32>.onion[:port]`)
 *  - I2P b32 (`<52 base32>.b32.i2p[:port]`, always port 0 - I2P has no ports)
 *  - clearnet: a dashed IPv4 literal or a DNS host name, each optionally with
 *    a port. This is what makes a full node on the local network usable as a
 *    peer: on the isolated test chain the public peer is pruned and only
 *    serves headers, so the phone needs a peer that can hand out blocks.
 */
object PeerAddress {
    private val ONION = Regex("^[a-z2-7]{56}\\.onion(?::([0-9]{1,5}))?$")
    private val I2P = Regex("^[a-z2-7]{52}\\.b32\\.i2p(?::[0-9]{1,5})?$")

    /** Dashed quad, each octet 0-255 without leading zeros. */
    private val IPV4 = Regex("^((25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])\\.){3}(25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])$")

    /** At least one dot, label characters only, alphabetic top level domain. */
    private val HOST = Regex("^([a-z0-9]([a-z0-9-]*[a-z0-9])?\\.)+[a-z]{2,}$")

    // returns the form handed to -addnode, or null when the text is not a peer address we accept
    fun parse(text: String): String? {
        val t = text.trim().lowercase()
        // anything with whitespace or control characters would split into extra node arguments
        if (t.isEmpty() || t.any { it.isWhitespace() || it.isISOControl() }) return null
        ONION.matchEntire(t)?.let { m ->
            val port = m.groupValues[1]
            return if (port.isEmpty() || port.toInt() in 1..65535) t else null
        }
        I2P.matchEntire(t)?.let { m ->
            // I2P destinations have no port; a port glued on is tolerated only
            // when it is a real one, otherwise the line is a typo.
            val port = t.substringAfter(':', "")
            if (port.isNotEmpty() && port.toIntOrNull() !in 1..65535) return null
            return t.substringBefore(':') + ":0"
        }
        return clearnet(t)
    }

    /** `host` or `host:port`, where host is an IPv4 literal or a DNS name. */
    private fun clearnet(text: String): String? {
        val host = text.substringBefore(':')
        val hasPort = text.contains(':')
        val port = text.substringAfter(':')
        if (hasPort) {
            val number = port.toIntOrNull() ?: return null
            if (number !in 1..65535) return null
        }
        // A name that looks like one of the anonymity networks but did not match
        // its strict pattern (wrong length, port 0, bad base32) is a typo, not a
        // clearnet host - treating it as clearnet would put a broken onion into
        // the clearnet peer list and hide the mistake.
        if (host.endsWith(".onion") || host.endsWith(".i2p")) return null
        return if (IPV4.matches(host) || HOST.matches(host)) text else null
    }

    fun isOnion(arg: String): Boolean = arg.contains(".onion")

    fun isI2p(arg: String): Boolean = arg.contains(".b32.i2p")

    /** A clearnet peer is neither of the two anonymity networks. */
    fun isClearnet(arg: String): Boolean = !isOnion(arg) && !isI2p(arg)

    fun shown(arg: String): String = arg.removeSuffix(":0")
}
