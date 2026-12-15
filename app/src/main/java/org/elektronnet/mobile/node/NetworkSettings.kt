package org.elektronnet.mobile.node

enum class TorRouting { Additional, AllTraffic }

enum class TorRole { Client, Relay, Exit }

enum class ExitPolicyKind { Reduced, Web }

data class TorSettings(
    val enabled: Boolean = false,
    val routing: TorRouting = TorRouting.Additional,
    val role: TorRole = TorRole.Client,
    val orPort: Int = DEFAULT_OR_PORT,
    val nickname: String = "",
    val contact: String = "",
    val bandwidthKbps: Int = DEFAULT_BANDWIDTH_KBPS,
    val monthlyLimitGb: Int = 0,
    val exitPolicy: ExitPolicyKind = ExitPolicyKind.Reduced,
    val keepAwake: Boolean = false,
) {
    fun normalized(): TorSettings = copy(
        orPort = orPort.coerceIn(MIN_PORT, MAX_PORT),
        nickname = nickname.filter { it.isLetterOrDigit() && it.code < 128 }.take(MAX_NICKNAME),
        contact = contact.filter { it != '\n' && it != '\r' && !it.isISOControl() }.take(MAX_CONTACT).trim(),
        bandwidthKbps = bandwidthKbps.coerceIn(MIN_BANDWIDTH_KBPS, MAX_BANDWIDTH_KBPS),
        monthlyLimitGb = monthlyLimitGb.coerceIn(0, MAX_MONTHLY_GB),
    )

    companion object {
        const val DEFAULT_OR_PORT = 9001
        const val DEFAULT_BANDWIDTH_KBPS = 256
        const val MIN_BANDWIDTH_KBPS = 75
        const val MAX_BANDWIDTH_KBPS = 8192
        const val MAX_MONTHLY_GB = 2048
        const val MAX_NICKNAME = 19
        const val MAX_CONTACT = 100
        const val MIN_PORT = 1024
        const val MAX_PORT = 65535
    }
}

data class I2pSettings(
    val enabled: Boolean = false,
    val acceptIncoming: Boolean = true,
    val transit: Boolean = false,
    val bandwidthKbps: Int = DEFAULT_BANDWIDTH_KBPS,
    val sharePercent: Int = DEFAULT_SHARE_PERCENT,
    val ipv6: Boolean = true,
) {
    fun normalized(): I2pSettings = copy(
        bandwidthKbps = bandwidthKbps.coerceIn(MIN_BANDWIDTH_KBPS, MAX_BANDWIDTH_KBPS),
        sharePercent = sharePercent.coerceIn(0, 100),
    )

    companion object {
        const val DEFAULT_BANDWIDTH_KBPS = 256
        const val MIN_BANDWIDTH_KBPS = 32
        const val MAX_BANDWIDTH_KBPS = 8192
        const val DEFAULT_SHARE_PERCENT = 50
    }
}

// A new installation starts with Tor and I2P switched on, an installation that existed before keeps what it had
object NetworkDefaults {
    fun initialSwitch(freshInstall: Boolean, alreadySet: Boolean): Boolean? = if (alreadySet) null else freshInstall
}

data class NetworkSettings(
    val tor: TorSettings = TorSettings(),
    val i2p: I2pSettings = I2pSettings(),
    val peers: List<String> = emptyList(),
) {
    fun normalized(): NetworkSettings = NetworkSettings(tor.normalized(), i2p.normalized(), peers.mapNotNull(PeerAddress::parse).distinct().take(MAX_PEERS))

    // peers added by hand: an anonymity network's peer only when that network is switched on,
    // a clearnet peer (a full node on the local network) always
    fun activePeers(): List<String> = normalized().peers.filter {
        when {
            PeerAddress.isOnion(it) -> tor.enabled
            PeerAddress.isI2p(it) -> i2p.enabled
            else -> true
        }
    }

    companion object {
        const val MAX_PEERS = 50
    }
}

data class NodePorts(
    val rpc: Int,
    val p2p: Int,
)

data class NetworkPorts(
    val torSocks: Int = 9050,
    val torControl: Int = 9051,
    val i2pSam: Int = 7656,
) {
    // Moves a port that another program already uses (Orbot, a system Tor, the other flavor) to the next free one
    fun resolved(isFree: (Int) -> Boolean = ::loopbackFree): NetworkPorts {
        val taken = mutableSetOf<Int>()
        fun pick(preferred: Int): Int {
            var port = preferred
            repeat(MAX_TRIES) {
                if (port !in taken && isFree(port)) return port.also { taken.add(it) }
                port += STEP
            }
            return preferred.also { taken.add(it) }
        }
        return NetworkPorts(pick(torSocks), pick(torControl), pick(i2pSam))
    }

    // Moves RPC and P2P (+1 Tor onion) off the chain defaults when another node already binds them
    fun resolveNodePorts(
        preferredRpc: Int,
        preferredP2p: Int,
        isLoopbackFree: (Int) -> Boolean = ::loopbackFree,
        isAnyFree: (Int) -> Boolean = ::anyFree,
    ): NodePorts {
        val taken = mutableSetOf(torSocks, torControl, i2pSam)
        fun pickLoopback(preferred: Int): Int {
            var port = preferred
            repeat(MAX_TRIES) {
                if (port <= MAX_PORT && port !in taken && isLoopbackFree(port)) {
                    return port.also { taken.add(it) }
                }
                port += STEP
            }
            return preferred.also { taken.add(it) }
        }
        fun pickP2p(preferred: Int): Int {
            var port = preferred
            repeat(MAX_TRIES) {
                if (
                    port + 1 <= MAX_PORT &&
                    port !in taken &&
                    (port + 1) !in taken &&
                    isAnyFree(port) &&
                    isLoopbackFree(port) &&
                    isLoopbackFree(port + 1)
                ) {
                    return port.also {
                        taken.add(it)
                        taken.add(it + 1)
                    }
                }
                port += STEP
            }
            return preferred.also { taken.add(it) }
        }
        return NodePorts(rpc = pickLoopback(preferredRpc), p2p = pickP2p(preferredP2p))
    }

    companion object {
        val Testnet = NetworkPorts(torSocks = 19050, torControl = 19051, i2pSam = 17656)
        private const val STEP = 10
        private const val MAX_TRIES = 50
        private const val MAX_PORT = 65535

        fun loopbackFree(port: Int): Boolean = try {
            java.net.ServerSocket().use {
                it.reuseAddress = false
                it.bind(java.net.InetSocketAddress(NetworkArgs.LOOPBACK, port))
            }
            true
        } catch (e: java.io.IOException) {
            false
        }

        fun anyFree(port: Int): Boolean = try {
            java.net.ServerSocket().use {
                it.reuseAddress = false
                it.bind(java.net.InetSocketAddress(port))
            }
            true
        } catch (e: java.io.IOException) {
            false
        }
    }
}
