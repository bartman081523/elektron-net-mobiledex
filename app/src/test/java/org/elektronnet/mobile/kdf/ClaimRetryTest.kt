package org.elektronnet.mobile.kdf

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClaimRetryTest {

    @Test
    fun aBalanceAnswerAsksForTheSweep() {
        assertTrue(ClaimRetry.isInsufficientFunds("Not enough balance to send 0.2 tELEK"))
        assertTrue(ClaimRetry.isInsufficientFunds("insufficient funds for fee"))
        assertTrue(ClaimRetry.isInsufficientFunds("KDF RPC error HTTP 500: lp_coins:123] Balance is too low"))
    }

    @Test
    fun otherFailuresKeepTheirReason() {
        // the wallet is not ready, a wrong coin name, a transport problem: a sweep would not help
        assertFalse(ClaimRetry.isInsufficientFunds("coin tELEK is not enabled"))
        assertFalse(ClaimRetry.isInsufficientFunds("Wallet not ready"))
        assertFalse(ClaimRetry.isInsufficientFunds("connection refused"))
        assertFalse(ClaimRetry.isInsufficientFunds(null))
        assertFalse(ClaimRetry.isInsufficientFunds(""))
    }
}
