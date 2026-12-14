package org.elektronnet.mobile.wallet

import org.junit.Assert.assertEquals
import org.junit.Test

class RebroadcastTest {
    private class Fake(val list: List<Map<String, Any?>>) : WalletRpc {
        val sent = mutableListOf<String>()
        override fun call(method: String, params: Any, wallet: String?): Any? = when (method) {
            "listtransactions" -> list
            "gettransaction" -> mapOf("hex" to "hex-" + (params as List<*>)[0])
            "sendrawtransaction" -> { sent += (params as List<*>)[0].toString(); "id" }
            else -> null
        }
    }

    @Test
    fun announcesOnlyUnconfirmedSends() {
        val rpc = Fake(listOf(
            mapOf("txid" to "a", "category" to "send", "confirmations" to 0),
            mapOf("txid" to "a", "category" to "send", "confirmations" to 0),
            mapOf("txid" to "b", "category" to "send", "confirmations" to 3),
            mapOf("txid" to "c", "category" to "receive", "confirmations" to 0),
            mapOf("txid" to "d", "category" to "send", "confirmations" to 0, "abandoned" to true),
        ))
        assertEquals(1, Rebroadcast(rpc).run("w"))
        assertEquals(listOf("hex-a"), rpc.sent)
    }
}
