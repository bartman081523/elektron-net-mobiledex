// SPDX-License-Identifier: GPL-3.0-only
// This file is part of the Elektron DEX line, see LICENSE-GPL-3.0 and doc-elektron/concept-elektron-dex.md.

package org.elektronnet.mobile.kdf

/**
 * A withdraw of exactly the received amount keeps the rest of the swap wallet as
 * float, which is what we want. Coin networks charge a fee on top of the amount,
 * so the very same withdraw fails when the wallet holds only the received amount.
 *
 * Instead of guessing a fee, the failure itself is the signal: only a
 * "not enough balance" answer turns the move into a full sweep of that coin.
 */
object ClaimRetry {

    private val insufficient = listOf(
        "not enough",
        "insufficient",
        "balance is too low",
        "not sufficient",
    )

    fun isInsufficientFunds(message: String?): Boolean {
        val text = message?.lowercase() ?: return false
        return insufficient.any { text.contains(it) }
    }
}
