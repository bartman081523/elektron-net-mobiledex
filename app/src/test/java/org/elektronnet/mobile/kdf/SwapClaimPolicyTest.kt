package org.elektronnet.mobile.kdf

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwapClaimPolicyTest {

    private fun swap(
        uuid: String = "c84dcb0e-0fad-4a1e-8214-f21557799427",
        state: String = "Finished",
        myCoin: String = "tELEK",
        myAmount: String = "0.2",
        otherCoin: String = "tBTC",
        otherAmount: String = "0.00014",
    ) = SwapStatus(
        uuid = uuid,
        state = state,
        error = null,
        events = emptyList(),
        myCoin = myCoin,
        otherCoin = otherCoin,
        myAmount = BigDecimal(myAmount),
        otherAmount = BigDecimal(otherAmount),
        isPruned = false,
        secretHash = null,
    )

    private val defaultName = "elektrontestnet"
    private val oneWallet = listOf(ClaimWallet(defaultName, "ELEK"))
    private val utxo: (String) -> Boolean = { true }
    private val noChain: (String) -> Boolean = { false }

    private fun decide(
        swap: SwapStatus = swap(),
        claimed: Set<String> = emptySet(),
        wallets: List<ClaimWallet> = oneWallet,
        mapped: String? = null,
        active: String = defaultName,
        canHold: (String) -> Boolean = utxo,
    ) = SwapClaimPolicy.decide(swap, claimed, wallets, mapped, active, canHold)

    @Test
    fun finishedSwapMovesTheReceivedSide() {
        val decision = decide()!!
        assertEquals(ClaimAction.Claim, decision.action)
        assertEquals("tELEK", decision.coin)
        assertEquals(0, BigDecimal("0.2").compareTo(decision.amount))
        assertEquals(defaultName, decision.wallet)
    }

    @Test
    fun thePaidSideIsNeverClaimed() {
        val decision = decide()!!
        assertEquals("tELEK", decision.coin)
        assertEquals(false, decision.coin == "tBTC")
    }

    @Test
    fun runningSwapsAreIgnored() {
        assertNull(decide(swap = swap(state = "Running")))
        assertNull(decide(swap = swap(state = "MakerPaymentSpent")))
    }

    @Test
    fun refundedAndFailedAreNotClaimed() {
        assertNull(decide(swap = swap(state = "Failed")))
        assertNull(decide(swap = swap(state = "Refunded")))
    }

    @Test
    fun alreadyClaimedIsSkipped() {
        assertNull(decide(claimed = setOf("c84dcb0e-0fad-4a1e-8214-f21557799427")))
    }

    @Test
    fun zeroAmountIsSkipped() {
        assertNull(decide(swap = swap(myAmount = "0")))
        assertNull(decide(swap = swap(myAmount = "0.00000000")))
    }

    @Test
    fun coinWithoutWalletAsksWhenTheNodeCouldHoldIt() {
        val decision = decide(wallets = emptyList())!!
        assertEquals(ClaimAction.AskForWallet, decision.action)
        assertEquals("tELEK", decision.coin)
        assertTrue(decision.candidates.isEmpty())
    }

    @Test
    fun coinTheNodeCannotHoldStaysInTheMesh() {
        val decision = decide(
            swap = swap(myCoin = "SEPOLIAETH", myAmount = "0.5", otherCoin = "tELEK", otherAmount = "1"),
            wallets = emptyList(),
            canHold = noChain,
        )!!
        assertEquals(ClaimAction.KeepInMesh, decision.action)
        assertEquals("SEPOLIAETH", decision.coin)
    }

    /* ---- the result must land in the coin's own wallet without a manual step ---- */

    @Test
    fun theOnlyWalletOfTheCoinIsTakenWithoutAsking() {
        val decision = decide(wallets = oneWallet, active = "someOtherWallet")!!
        assertEquals(ClaimAction.Claim, decision.action)
        assertEquals(defaultName, decision.wallet)
    }

    @Test
    fun aWalletOfAnotherCoinIsNeverTheTarget() {
        // the app owns a BTC wallet only, the swap brought ELEK in
        val decision = decide(wallets = listOf(ClaimWallet("btc_vault", "BTC")))!!
        assertEquals(ClaimAction.AskForWallet, decision.action)
        assertNull(decision.wallet)
    }

    @Test
    fun theActiveWalletWinsOverAnotherWalletOfTheSameCoin() {
        val wallets = listOf(ClaimWallet("elektron", "ELEK"), ClaimWallet("elektron_2", "ELEK"))
        val decision = decide(wallets = wallets, active = "elektron_2")!!
        assertEquals(ClaimAction.Claim, decision.action)
        assertEquals("elektron_2", decision.wallet)
    }

    @Test
    fun severalWalletsOfTheCoinAskWhenNoneIsActive() {
        val wallets = listOf(ClaimWallet("elektron", "ELEK"), ClaimWallet("elektron_2", "ELEK"))
        val decision = decide(wallets = wallets, active = "btc_vault")!!
        assertEquals(ClaimAction.AskForWallet, decision.action)
        assertEquals(listOf("elektron", "elektron_2"), decision.candidates)
    }

    @Test
    fun anExplicitMappingWins() {
        val wallets = listOf(ClaimWallet("elektron", "ELEK"), ClaimWallet("elektron_2", "ELEK"))
        val decision = decide(wallets = wallets, mapped = "elektron", active = "elektron_2")!!
        assertEquals(ClaimAction.Claim, decision.action)
        assertEquals("elektron", decision.wallet)
    }

    @Test
    fun aMappingToAnotherCoinsWalletIsIgnored() {
        val wallets = listOf(ClaimWallet("elektron", "ELEK"), ClaimWallet("btc_vault", "BTC"))
        val decision = decide(wallets = wallets, mapped = "btc_vault", active = "elektron")!!
        assertEquals(ClaimAction.Claim, decision.action)
        assertEquals("elektron", decision.wallet)
    }

    @Test
    fun theTestnetTickerFindsTheWalletsPlainCoin() {
        // testnet swaps carry tELEK/tBTC, the wallets are named after ELEK/BTC
        val wallets = listOf(
            ClaimWallet("elektrontestnet", "ELEK"),
            ClaimWallet("btc_vault", "BTC"),
        )
        val elek = decide(swap = swap(myCoin = "tELEK"), wallets = wallets)!!
        assertEquals(ClaimAction.Claim, elek.action)
        assertEquals("elektrontestnet", elek.wallet)
        val btc = decide(swap = swap(myCoin = "tBTC"), wallets = wallets, active = "elektrontestnet")!!
        assertEquals(ClaimAction.Claim, btc.action)
        assertEquals("btc_vault", btc.wallet)
    }

    @Test
    fun amountTextDropsTrailingZeros() {
        assertEquals("0.2", SwapClaimPolicy.amountText(BigDecimal("0.20000000")))
        assertEquals("1", SwapClaimPolicy.amountText(BigDecimal("1.00000000")))
        assertEquals("0.00014", SwapClaimPolicy.amountText(BigDecimal("0.00014000")))
        assertEquals("12", SwapClaimPolicy.amountText(BigDecimal("12")))
    }
}
