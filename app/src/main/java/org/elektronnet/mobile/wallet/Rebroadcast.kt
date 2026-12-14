package org.elektronnet.mobile.wallet

import org.elektronnet.mobile.node.RpcException

// A payment sent while the node had no peers sits in its mempool and reaches nobody. Sending the raw transaction again
// announces it to the peers once they are there; a transaction that is already known is accepted without an error.
class Rebroadcast(private val rpc: WalletRpc) {
    fun unconfirmedSends(walletName: String): List<String> = try {
        (rpc.call("listtransactions", listOf("*", 200), walletName) as List<*>).mapNotNull { entry ->
            val row = entry as? Map<*, *> ?: return@mapNotNull null
            val unconfirmed = ((row["confirmations"] as? Number)?.toInt() ?: 0) == 0
            val usable = row["abandoned"] != true && row["trusted"] != false
            if (unconfirmed && usable && row["category"] == "send") row["txid"]?.toString() else null
        }.distinct()
    } catch (e: RpcException) {
        emptyList()
    }

    fun run(walletName: String): Int {
        var sent = 0
        unconfirmedSends(walletName).forEach { txid ->
            try {
                val hex = (rpc.call("gettransaction", listOf(txid), walletName) as Map<*, *>)["hex"]?.toString() ?: return@forEach
                rpc.call("sendrawtransaction", listOf(hex), null)
                sent++
            } catch (e: RpcException) {
                // already confirmed, replaced or rejected: nothing to announce
            }
        }
        return sent
    }
}
