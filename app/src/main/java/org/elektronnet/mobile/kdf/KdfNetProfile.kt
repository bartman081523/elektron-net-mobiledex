// SPDX-License-Identifier: GPL-3.0-only
// This file is part of the Elektron DEX line, see LICENSE-GPL-3.0 and doc-elektron/concept-elektron-dex.md.

package org.elektronnet.mobile.kdf

/** P2P seeds, indexer and relay role of this install. */
data class NetworkProfile(
    val seeds: List<String> = emptyList(),
    val electrum: List<String> = emptyList(),
    val relayIp: String? = null,
)

/**
 * Reads and writes the network profile of this install (`kdf/net.txt`), one
 * key per line: `seed=` (repeatable), `electrum=` (repeatable), `relay=`.
 * Kept free of Android types so the parsing is testable.
 */
object KdfNetProfile {

    fun parse(text: String): NetworkProfile {
        val seeds = mutableListOf<String>()
        val electrum = mutableListOf<String>()
        var relay: String? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val key = line.substringBefore('=', "").trim().lowercase()
            val value = line.substringAfter('=', "").trim()
            if (value.isEmpty()) continue
            when (key) {
                "seed", "seednode", "peer" -> if (value !in seeds) seeds += value
                "electrum", "electrum_server" -> if (value !in electrum) electrum += value
                "relay", "relay_ip" -> relay = value
            }
        }
        return NetworkProfile(seeds = seeds, electrum = electrum, relayIp = relay)
    }

    /** Round trip form for the settings screen; keeps the order the user sees. */
    fun render(profile: NetworkProfile): String = buildString {
        profile.seeds.filter { it.isNotBlank() }.forEach { appendLine("seed=" + it.trim()) }
        profile.electrum.filter { it.isNotBlank() }.forEach { appendLine("electrum=" + it.trim()) }
        profile.relayIp?.trim()?.takeIf { it.isNotEmpty() }?.let { appendLine("relay=$it") }
    }

    /** True when the line is a host:port pair the engine can dial. */
    fun validEndpoint(value: String): Boolean {
        val text = value.trim()
        val host = text.substringBeforeLast(':', "")
        val port = text.substringAfterLast(':', "")
        if (host.isEmpty() || port.isEmpty()) return false
        val number = port.toIntOrNull() ?: return false
        return number in 1..65535
    }

    /**
     * True when the engine accepts the line as a seednode.
     *
     * The engine's `RelayAddress::from_str` accepts exactly four shapes: a bare
     * IPv4 literal, a DNS name, `ws://host[:port]` and `wss://host[:port]`. It
     * has no IPv4-with-port form: the dial port follows from the netid, so
     * `192.168.1.5:43331` is rejected and the engine refuses to start at all.
     * The app used to pass such a line through silently, which then looked like
     * a dead engine instead of a typo.
     */
    fun validSeed(value: String): Boolean = seedProblem(value) == null

    /** Why the engine would reject this seed, or null when it accepts it. */
    fun seedProblem(value: String): SeedProblem? {
        val text = value.trim()
        if (text.isEmpty()) return SeedProblem.Empty
        if (text.startsWith("ws://") || text.startsWith("wss://")) {
            val rest = text.substringAfter("://")
            val host = rest.substringBefore(':').substringBefore('/')
            if (host.isEmpty()) return SeedProblem.Empty
            if (!rest.contains(':')) return null
            val port = rest.substringAfterLast(':')
            return if (port.toIntOrNull() in 1..65535) null else SeedProblem.BadPort
        }
        if (text == "127.0.0.1") return null
        if (IPV4.matches(text)) return null
        if (DNS.matches(text)) return null
        return if (text.contains(':')) SeedProblem.PortNotAllowed else SeedProblem.NotAnAddress
    }

    private val IPV4 = Regex("""^((25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)\.){3}(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)$""")

    /** The engine's own rule: at least one dot, label characters only, alphabetic top level. */
    private val DNS = Regex("^([a-z0-9]+(-[a-z0-9]+)*\\.)+[a-z]{2,}$", RegexOption.IGNORE_CASE)

    enum class PortKind { Rpc, Tcp, Wss }

    /**
     * The port the engine derives from the netid (`lp_ports` in
     * mm2src/mm2_main/src/lp_network.rs): base = (netid / 10) * 40 + 7783 +
     * netid % 10, then +10 for RPC, +20 for TCP and +30 for WSS. Measured on
     * both phones with netid 8888: 43321, 43331, 43341.
     */
    fun portForNetid(netid: Int, kind: PortKind): Int {
        val base = if (netid == 0) LP_RPCPORT else (netid / 10) * 40 + LP_RPCPORT + netid % 10
        return base + when (kind) {
            PortKind.Rpc -> 10
            PortKind.Tcp -> 20
            PortKind.Wss -> 30
        }
    }

    private const val LP_RPCPORT = 7783
}

/** Why the engine rejects a seed line. */
enum class SeedProblem { Empty, NotAnAddress, PortNotAllowed, BadPort }

