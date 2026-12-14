package org.elektronnet.mobile.wallet

import java.math.BigDecimal

data class Balances(val trustedLep: Long, val pendingLep: Long, val immatureLep: Long, val usedLep: Long = 0L) {
    // The node counts a mining reward that is still immature as "used" when it went to an address that was used before.
    // Whoever mines to one address has all rewards there, so immature coins would show as available. immatureRewardsLep is the
    // sum of the immature rewards of the transaction list, the part the node did not report as immature is moved back.
    fun withImmatureRewards(immatureRewardsLep: Long): Balances {
        val hidden = (immatureRewardsLep - immatureLep).coerceIn(0L, usedLep)
        return if (hidden == 0L) this else copy(immatureLep = immatureLep + hidden, usedLep = usedLep - hidden)
    }
}

enum class TxKind { Received, Sent, Moved, Mined }

enum class TxStatus { Pending, Confirming, Confirmed, Conflicted, Abandoned }

data class TxItem(
    val txid: String,
    val kind: TxKind,
    val netLep: Long,
    val feeLep: Long?,
    val confirmations: Int,
    val timeSeconds: Long,
    val address: String?,
    val label: String?,
    val abandoned: Boolean,
    val immature: Boolean,
) {
    val status: TxStatus
        get() = when {
            abandoned -> TxStatus.Abandoned
            confirmations < 0 -> TxStatus.Conflicted
            confirmations == 0 -> TxStatus.Pending
            // a mining reward is spendable only after COINBASE_MATURITY blocks, the node says when with its immature category
            immature -> TxStatus.Confirming
            confirmations < CONFIRMED_AT -> TxStatus.Confirming
            else -> TxStatus.Confirmed
        }

    // the number of confirmations the status is counted against
    val confirmationsNeeded: Int get() = if (immature || kind == TxKind.Mined) COINBASE_MATURITY else CONFIRMED_AT

    companion object {
        const val CONFIRMED_AT = 6
        // consensus: a mining reward cannot be spent before 100 blocks are on top of it
        const val COINBASE_MATURITY = 100
    }
}

class WalletReader(private val rpc: WalletRpc, private val walletName: String = WalletBootstrap.DEFAULT_WALLET) {
    /** Hands a raw transaction to this node; returns the txid. */
    fun broadcast(txHex: String): String = rpc.call("sendrawtransaction", listOf(txHex), null).toString()

    fun balances(): Balances {
        val mine = (rpc.call("getbalances", emptyList<Any?>(), walletName) as Map<*, *>)["mine"] as Map<*, *>
        val balances = Balances(lep(mine["trusted"]), lep(mine["untrusted_pending"]), lep(mine["immature"]), lep(mine["used"]))
        if (balances.usedLep == 0L) return balances
        return balances.withImmatureRewards(immatureRewards())
    }

    private fun immatureRewards(): Long {
        val entries = rpc.call("listtransactions", listOf("*", ENTRY_WINDOW, 0), walletName) as List<*>
        return entries.map { it as Map<*, *> }.filter { it["category"] == "immature" }.sumOf { lep(it["amount"]) }
    }

    fun transactions(limit: Int = DEFAULT_LIMIT): List<TxItem> {
        val entries = rpc.call("listtransactions", listOf("*", ENTRY_WINDOW, 0), walletName) as List<*>
        return group(entries.map { it as Map<*, *> }).reversed().sortedByDescending { it.timeSeconds }.take(limit)
    }

    fun messages(txid: String): List<String> {
        val info = rpc.call("gettransaction", listOf(txid, true, true), walletName) as? Map<*, *> ?: return emptyList()
        val outputs = (info["decoded"] as? Map<*, *>)?.get("vout") as? List<*> ?: return emptyList()
        return outputs.mapNotNull { out ->
            (((out as? Map<*, *>)?.get("scriptPubKey")) as? Map<*, *>)?.takeIf { it["type"] == "nulldata" }?.get("hex")?.toString()?.let(EmbeddedMessage::fromScript)
        }.take(MAX_MESSAGES)
    }

    fun allTransactions(pageSize: Int = PAGE_SIZE): List<TxItem> {
        val pages = ArrayList<List<Map<*, *>>>()
        var skip = 0
        repeat(MAX_PAGES) {
            val page = (rpc.call("listtransactions", listOf("*", pageSize, skip), walletName) as List<*>).map { it as Map<*, *> }
            pages.add(page)
            if (page.size < pageSize) return build(pages)
            skip += pageSize
        }
        return build(pages)
    }

    private fun build(pages: List<List<Map<*, *>>>): List<TxItem> =
        group(pages.asReversed().flatten()).reversed().sortedByDescending { it.timeSeconds }

    companion object {
        const val PAGE_SIZE = 500
        private const val MAX_PAGES = 100
        const val DEFAULT_LIMIT = 100
        private const val MAX_MESSAGES = 3
        private const val ENTRY_WINDOW = 1000

        fun lep(value: Any?): Long = when (value) {
            null -> 0L
            is BigDecimal -> value.movePointRight(8).setScale(0, java.math.RoundingMode.HALF_UP).longValueExact()
            is Long -> value * Amount.LEP_PER_ELEK
            is Int -> value.toLong() * Amount.LEP_PER_ELEK
            is Double -> BigDecimal(value.toString()).movePointRight(8).setScale(0, java.math.RoundingMode.HALF_UP).longValueExact()
            else -> 0L
        }

        fun group(entries: List<Map<*, *>>): List<TxItem> = entries.groupBy { it["txid"].toString() }.map { (txid, rows) ->
            val sends = rows.filter { it["category"] == "send" }
            val receives = rows.filter { it["category"] == "receive" }
            val generated = rows.filter { it["category"] == "generate" || it["category"] == "immature" || it["category"] == "orphan" }
            val fee = sends.firstNotNullOfOrNull { it["fee"] }?.let { lep(it) }
            val sendSum = sends.sumOf { lep(it["amount"]) }
            val receiveSum = receives.sumOf { lep(it["amount"]) }
            val generatedSum = generated.sumOf { lep(it["amount"]) }
            val net = sendSum + receiveSum + generatedSum + (fee ?: 0L)
            val kind = when {
                generated.isNotEmpty() -> TxKind.Mined
                sends.isNotEmpty() && receives.isNotEmpty() && sendSum + receiveSum == 0L -> TxKind.Moved
                sends.isNotEmpty() -> TxKind.Sent
                else -> TxKind.Received
            }
            val first = rows.first()
            val shown = when (kind) {
                TxKind.Sent -> sends.first()
                TxKind.Received -> receives.first()
                else -> first
            }
            TxItem(
                txid = txid,
                kind = kind,
                netLep = net,
                feeLep = fee?.let { -it },
                confirmations = (first["confirmations"] as? Number)?.toInt() ?: 0,
                timeSeconds = (first["time"] as? Number)?.toLong() ?: 0L,
                address = shown["address"]?.toString(),
                label = shown["label"]?.toString()?.takeIf { it.isNotEmpty() },
                abandoned = sends.any { it["abandoned"] == true },
                immature = generated.any { it["category"] == "immature" },
            )
        }
    }
}
