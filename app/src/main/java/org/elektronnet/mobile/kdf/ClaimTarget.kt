// SPDX-License-Identifier: GPL-3.0-only
// This file is part of the Elektron DEX line, see LICENSE-GPL-3.0 and doc-elektron/concept-elektron-dex.md.

package org.elektronnet.mobile.kdf

/**
 * One wallet the app owns, seen from the claim rule: the claim only needs the
 * name and the coin the wallet holds.
 */
data class ClaimWallet(val name: String, val coin: String)

/**
 * Which wallet receives a finished swap.
 *
 * The rule is deliberately narrow: a swap result must land in the wallet of
 * its own coin without any manual step. So the wallets the app owns are
 * searched for the swap's coin
 *
 * 1. an explicit "this coin belongs to that wallet" mapping wins,
 * 2. then the wallet this node calls its own for the coin (the active wallet),
 * 3. then the single wallet of that coin, when the app has exactly one,
 * 4. only when several wallets of the coin exist and none is marked active for
 *    it, the user picks.
 *
 * A coin the node cannot hold (an ETH side on a UTXO-only install, or a coin of
 * a chain this app never carries) stays in the mesh.
 */
object ClaimTarget {

    /**
     * Coins of the test network carry a leading `t` (`tELEK`, `tBTC`); the app's
     * wallets are named after the plain coin (`ELEK`, `BTC`). Both spellings mean
     * the same wallet, so the rule compares the chain-neutral ticker.
     */
    fun sameCoin(a: String, b: String): Boolean {
        val left = a.uppercase()
        val right = b.uppercase()
        if (left == right) return true
        return left.removePrefix("T") == right.removePrefix("T")
    }

    private fun holds(wallet: ClaimWallet, coin: String) = sameCoin(wallet.coin, coin)

    sealed interface Resolved {
        /** Move the received amount into this wallet. */
        data class Wallet(val name: String) : Resolved

        /** Several wallets of the coin, none preferred: ask which one. */
        data class Ask(val coin: String, val candidates: List<String>) : Resolved

        /** The node cannot hold the coin, the swap wallet stays the wallet. */
        data class KeepInMesh(val coin: String) : Resolved
    }

    fun resolve(
        coin: String,
        wallets: List<ClaimWallet>,
        mapped: String?,
        activeWallet: String,
        canNodeHold: Boolean,
    ): Resolved {
        val own = wallets.filter { holds(it, coin) }
        val byName = wallets.firstOrNull { it.name == mapped }
        if (byName != null && holds(byName, coin)) {
            return Resolved.Wallet(byName.name)
        }
        if (own.any { it.name == activeWallet }) return Resolved.Wallet(activeWallet)
        if (own.size == 1) return Resolved.Wallet(own.first().name)
        if (own.size > 1) return Resolved.Ask(coin, own.map { it.name })
        // no wallet of the coin: only a coin the node carries can get one
        return if (canNodeHold) Resolved.Ask(coin, emptyList()) else Resolved.KeepInMesh(coin)
    }
}
