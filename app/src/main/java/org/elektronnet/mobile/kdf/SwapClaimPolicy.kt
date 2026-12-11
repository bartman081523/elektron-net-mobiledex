// SPDX-License-Identifier: GPL-3.0-only
// This file is part of the Elektron DEX line, see LICENSE-GPL-3.0 and doc-elektron/concept-elektron-dex.md.

package org.elektronnet.mobile.kdf

import java.math.BigDecimal

enum class ClaimAction {
    /** Move the received amount into the mapped wallet. */
    Claim,

    /** The coin could get a wallet, but the app has none (or several, none preferred): ask the user. */
    AskForWallet,

    /** The node does not carry that chain: the swap wallet stays the wallet. */
    KeepInMesh,
}

data class ClaimDecision(
    val action: ClaimAction,
    val coin: String,
    val amount: BigDecimal,
    val wallet: String? = null,
    /** Wallets of the coin the user may pick from when action is AskForWallet. */
    val candidates: List<String> = emptyList(),
)

/**
 * Decides what happens to the received side of a finished swap. Pure so the
 * rule can be tested without a node: the engine reports `my_*` as what this
 * wallet receives, `other_*` as what it paid.
 *
 * The result must reach the coin's own wallet without a manual step, so the
 * target comes from [ClaimTarget]: a mapped wallet, then the active wallet,
 * then the only wallet of that coin. The user is asked only when several
 * wallets of the coin exist and none of them is the preferred one.
 */
object SwapClaimPolicy {

    fun decide(
        swap: SwapStatus,
        claimed: Set<String>,
        wallets: List<ClaimWallet>,
        mapped: String?,
        activeWallet: String,
        canNodeHold: (String) -> Boolean,
    ): ClaimDecision? {
        if (swap.state != "Finished") return null
        if (swap.uuid in claimed) return null
        // the engine reports my_coin/my_amount as the side this wallet receives
        if (swap.myAmount <= BigDecimal.ZERO) return null
        val coin = swap.myCoin
        return when (val target = ClaimTarget.resolve(coin, wallets, mapped, activeWallet, canNodeHold(coin))) {
            is ClaimTarget.Resolved.Wallet -> ClaimDecision(ClaimAction.Claim, coin, swap.myAmount, target.name)
            is ClaimTarget.Resolved.Ask ->
                ClaimDecision(ClaimAction.AskForWallet, coin, swap.myAmount, candidates = target.candidates)
            is ClaimTarget.Resolved.KeepInMesh ->
                ClaimDecision(ClaimAction.KeepInMesh, coin, swap.myAmount)
        }
    }

    /** Only the received amount moves, the rest stays as float in the swap wallet. */
    fun amountText(amount: BigDecimal): String = amount.stripTrailingZeros().toPlainString()
}
