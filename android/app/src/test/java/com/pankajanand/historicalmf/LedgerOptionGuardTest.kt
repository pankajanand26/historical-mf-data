package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.data.PortfolioLedger
import com.pankajanand.historicalmf.domain.PortfolioTransaction
import com.pankajanand.historicalmf.domain.TxType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/**
 * The DB-backed option-type guard on income/bonus entries: DIVIDEND is rejected for
 * Growth plans and BONUS for Growth/IDCW, while unknown/null/Other metadata soft-allows.
 * BUY/SELL never consult the resolver, and field/holdings validation errors always win
 * before the mismatch check.
 */
class LedgerOptionGuardTest {

    private fun tx(
        id: Long,
        txType: TxType,
        date: String,
        amount: Double,
        nav: Double,
        units: Double,
        schemeCode: Int = 100
    ) = PortfolioTransaction(
        id = id,
        schemeCode = schemeCode,
        schemeName = "Test Fund",
        txType = txType,
        date = LocalDate.parse(date),
        amount = amount,
        nav = nav,
        units = units
    )

    @Test
    fun dividendOnGrowthPlanIsRejectedWithExactMessage() {
        val store = FakePortfolioTransactionStore(
            listOf(tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0))
        )
        val ledger = PortfolioLedger(store) { code -> if (code == 100) "Growth" else null }

        val error = ledger.addTransactionOrError(tx(0, TxType.DIVIDEND, "2025-06-01", 500.0, 0.0, 0.0))

        assertEquals(
            "Growth plans reinvest income in NAV, so a cash dividend cannot be recorded for this plan. Choose an IDCW plan.",
            error
        )
        assertEquals(1, store.transactions.size)
    }

    @Test
    fun bonusOnGrowthAndIdcwIsRejectedWithExactMessage() {
        for (option in listOf("Growth", "IDCW")) {
            val store = FakePortfolioTransactionStore(
                listOf(tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0))
            )
            val ledger = PortfolioLedger(store) { option }

            val error = ledger.addTransactionOrError(tx(0, TxType.BONUS, "2025-06-01", 0.0, 0.0, 25.0))

            assertEquals(
                "Bonus units are allotted only under the Bonus option. Check that the selected fund is a Bonus plan.",
                error
            )
            assertEquals(1, store.transactions.size)
        }
    }

    @Test
    fun dividendAndBonusAreSoftAllowedForUnknownNullOrBlankOptions() {
        for (option in listOf(null, "", "   ", "Other", " other ", "Direct")) {
            val store = FakePortfolioTransactionStore(
                listOf(tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0))
            )
            val ledger = PortfolioLedger(store) { option }

            assertNull(ledger.addTransactionOrError(tx(0, TxType.DIVIDEND, "2025-06-01", 500.0, 0.0, 0.0)))
            assertNull(ledger.addTransactionOrError(tx(0, TxType.BONUS, "2025-07-01", 0.0, 0.0, 25.0)))
            assertEquals(3, store.transactions.size)
        }
    }

    @Test
    fun resolverReceivesTheTransactionSchemeCode() {
        val store = FakePortfolioTransactionStore(
            listOf(tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0, schemeCode = 100))
        )
        val requested = mutableListOf<Int>()
        val ledger = PortfolioLedger(store) { code ->
            requested.add(code)
            null
        }

        ledger.addTransactionOrError(tx(0, TxType.DIVIDEND, "2025-06-01", 500.0, 0.0, 0.0, schemeCode = 100))

        assertEquals(listOf(100), requested)
    }

    @Test
    fun buyAndSellNeverInvokeTheOptionResolver() {
        val store = FakePortfolioTransactionStore(
            listOf(tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0))
        )
        var resolverCalls = 0
        val ledger = PortfolioLedger(store) { code ->
            resolverCalls++
            throw IllegalStateException("resolver must not be invoked for BUY/SELL (scheme $code)")
        }

        // Valid BUY, oversell SELL and valid SELL all pass without consulting the resolver.
        assertEquals(2L, ledger.addTransaction(tx(0, TxType.BUY, "2025-02-01", 999.0, 100.0, 10.0)))
        assertEquals(
            "Cannot sell 150.0000 units: only 110.0000 units held on 2025-02-02.",
            ledger.addTransactionOrError(tx(0, TxType.SELL, "2025-02-02", 15_000.0, 100.0, 150.0))
        )
        assertNull(ledger.addTransactionOrError(tx(0, TxType.SELL, "2025-02-03", 5_000.0, 100.0, 50.0)))
        assertEquals(0, resolverCalls)
    }

    @Test
    fun fieldAndHoldingsErrorsWinBeforeOptionMismatch() {
        // Invalid amount for a DIVIDEND wins even though the resolver would mismatch.
        val held = FakePortfolioTransactionStore(
            listOf(tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0))
        )
        val heldLedger = PortfolioLedger(held) { "Growth" }
        assertEquals(
            "Enter a valid amount.",
            heldLedger.addTransactionOrError(tx(0, TxType.DIVIDEND, "2025-06-01", 0.0, 0.0, 0.0))
        )

        // BONUS with no holdings on the date wins over the mismatch too.
        val soldOut = FakePortfolioTransactionStore(
            listOf(
                tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0),
                tx(2, TxType.SELL, "2025-02-01", 12_000.0, 120.0, 100.0)
            )
        )
        val soldOutLedger = PortfolioLedger(soldOut) { "Growth" }
        assertEquals(
            "Cannot record bonus units: no units are held in this fund on 2025-03-01.",
            soldOutLedger.addTransactionOrError(tx(0, TxType.BONUS, "2025-03-01", 0.0, 0.0, 25.0))
        )

        // An otherwise-valid DIVIDEND then reports the mismatch.
        assertEquals(
            "Growth plans reinvest income in NAV, so a cash dividend cannot be recorded for this plan. Choose an IDCW plan.",
            heldLedger.addTransactionOrError(tx(0, TxType.DIVIDEND, "2025-06-01", 500.0, 0.0, 0.0))
        )
        assertEquals(1, held.transactions.size)
        assertEquals(2, soldOut.transactions.size)
    }
}
