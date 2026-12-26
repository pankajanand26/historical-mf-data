package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.data.PortfolioLedger
import com.pankajanand.historicalmf.domain.PortfolioMath
import com.pankajanand.historicalmf.domain.PortfolioTransaction
import com.pankajanand.historicalmf.domain.TransactionPolicy
import com.pankajanand.historicalmf.domain.TxType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Canonical transaction shapes: (units, nav) is authoritative for BUY/SELL amounts,
 * DIVIDEND carries only cash and BONUS only units. Canonicalization is read-only —
 * the store keeps legacy rows untouched — and never fabricates, zeroes or drops fields.
 */
class TransactionCanonicalizationTest {

    private fun tx(
        id: Long,
        txType: TxType,
        date: String,
        amount: Double,
        nav: Double,
        units: Double,
        schemeCode: Int = 100,
        notes: String = ""
    ) = PortfolioTransaction(
        id = id,
        schemeCode = schemeCode,
        schemeName = "Test Fund",
        txType = txType,
        date = LocalDate.parse(date),
        amount = amount,
        nav = nav,
        units = units,
        notes = notes
    )

    private fun assertSameDouble(expected: Double, actual: Double) {
        if (expected.isNaN()) {
            assertTrue("expected NaN but was $actual", actual.isNaN())
        } else {
            assertEquals(expected, actual, 0.0)
        }
    }

    @Test
    fun validDriftedBuyAndSellCanonicalizeAmountToUnitsTimesNavPreservingOtherFields() {
        val buy = tx(1, TxType.BUY, "2025-01-01", amount = 900.0, nav = 30.0, units = 33.0, notes = "legacy drift")
        val canonicalBuy = TransactionPolicy.canonicalizeTransaction(buy)

        assertEquals(33.0 * 30.0, canonicalBuy.amount, 1e-9)
        assertEquals(buy.id, canonicalBuy.id)
        assertEquals(buy.date, canonicalBuy.date)
        assertEquals("legacy drift", canonicalBuy.notes)
        assertEquals(buy.schemeCode, canonicalBuy.schemeCode)
        assertEquals(33.0, canonicalBuy.units, 0.0)
        assertEquals(30.0, canonicalBuy.nav, 0.0)

        val sell = tx(2, TxType.SELL, "2025-02-01", amount = 6_100.0, nav = 120.0, units = 50.0)
        assertEquals(6_000.0, TransactionPolicy.canonicalizeTransaction(sell).amount, 1e-9)
    }

    @Test
    fun degenerateBuyKeepsLegacyFallbackAmountWithoutFabricatingOrZeroingFields() {
        // (units, nav) products that are zero, negative, NaN or infinite fall back to the
        // stored amount; units/nav/notes/id/date are preserved verbatim.
        val cases = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 500.0, nav = 0.0, units = 10.0),
            tx(2, TxType.BUY, "2025-01-01", amount = 500.0, nav = -30.0, units = 10.0),
            tx(3, TxType.BUY, "2025-01-01", amount = 500.0, nav = 30.0, units = 0.0),
            tx(4, TxType.BUY, "2025-01-01", amount = 500.0, nav = 30.0, units = -10.0),
            tx(5, TxType.BUY, "2025-01-01", amount = 500.0, nav = Double.NaN, units = 10.0),
            tx(6, TxType.BUY, "2025-01-01", amount = 500.0, nav = Double.POSITIVE_INFINITY, units = 10.0),
            tx(7, TxType.BUY, "2025-01-01", amount = 500.0, nav = 30.0, units = Double.NaN),
            tx(8, TxType.BUY, "2025-01-01", amount = 500.0, nav = 30.0, units = Double.NEGATIVE_INFINITY),
            // Overflowing units * nav product falls back instead of poisoning the amount.
            tx(9, TxType.BUY, "2025-01-01", amount = 500.0, nav = 1e308, units = 1e308)
        )
        for (row in cases) {
            val canonical = TransactionPolicy.canonicalizeTransaction(row)
            assertEquals(500.0, canonical.amount, 1e-9)
            assertSameDouble(row.units, canonical.units)
            assertSameDouble(row.nav, canonical.nav)
            assertEquals(row.id, canonical.id)
            assertEquals(row.date, canonical.date)
            assertEquals(row.notes, canonical.notes)
        }
    }

    @Test
    fun dividendCanonicalShapeZeroesNavAndUnitsAndKeepsAmount() {
        val dividend = tx(3, TxType.DIVIDEND, "2025-03-01", amount = 500.0, nav = 12.5, units = 4.0, notes = "payout")
        val canonical = TransactionPolicy.canonicalizeTransaction(dividend)

        assertEquals(500.0, canonical.amount, 1e-9)
        assertEquals(0.0, canonical.nav, 0.0)
        assertEquals(0.0, canonical.units, 0.0)
        assertEquals("payout", canonical.notes)
        assertEquals(3L, canonical.id)
    }

    @Test
    fun bonusCanonicalShapeZeroesAmountAndNavAndKeepsUnits() {
        val bonus = tx(4, TxType.BONUS, "2025-04-01", amount = 77.0, nav = 12.5, units = 25.0, notes = "allotment")
        val canonical = TransactionPolicy.canonicalizeTransaction(bonus)

        assertEquals(0.0, canonical.amount, 0.0)
        assertEquals(0.0, canonical.nav, 0.0)
        assertEquals(25.0, canonical.units, 0.0)
        assertEquals("allotment", canonical.notes)
        assertEquals(4L, canonical.id)
    }

    @Test
    fun transactionPolicyMatchesPortfolioMathCanonicalAmountEverywhere() {
        val rows = listOf(
            tx(1, TxType.BUY, "2025-01-01", amount = 900.0, nav = 30.0, units = 33.0),
            tx(2, TxType.SELL, "2025-02-01", amount = 6_100.0, nav = 120.0, units = 50.0),
            tx(3, TxType.DIVIDEND, "2025-03-01", amount = 500.0, nav = 0.0, units = 0.0),
            tx(4, TxType.BONUS, "2025-04-01", amount = 0.0, nav = 0.0, units = 25.0),
            tx(5, TxType.BUY, "2025-05-01", amount = 500.0, nav = 0.0, units = 10.0),
            tx(6, TxType.SELL, "2025-06-01", amount = 700.0, nav = -5.0, units = 10.0)
        )
        for (row in rows) {
            assertEquals(
                PortfolioMath.canonicalTradeAmount(row),
                TransactionPolicy.canonicalTradeAmount(row),
                0.0
            )
        }
    }

    @Test
    fun ledgerGetAllTransactionsReturnsCanonicalizedRowsWithoutTouchingTheStore() {
        val drifted = tx(1, TxType.BUY, "2025-01-01", amount = 900.0, nav = 30.0, units = 33.0, notes = "drifted")
        val degenerate = tx(2, TxType.BUY, "2025-01-02", amount = 500.0, nav = 0.0, units = 10.0, notes = "legacy")
        val dividend = tx(3, TxType.DIVIDEND, "2025-01-03", amount = 100.0, nav = 9.0, units = 3.0, notes = "payout")
        val store = FakePortfolioTransactionStore(listOf(drifted, degenerate, dividend))
        val ledger = PortfolioLedger(store)

        val all = ledger.getAllTransactions()

        assertEquals(3, all.size)
        val canonicalDrifted = all.first { it.id == 1L }
        assertEquals(33.0 * 30.0, canonicalDrifted.amount, 1e-9)
        assertEquals("drifted", canonicalDrifted.notes)

        val canonicalDegenerate = all.first { it.id == 2L }
        assertEquals(500.0, canonicalDegenerate.amount, 1e-9)
        assertEquals(10.0, canonicalDegenerate.units, 0.0)
        assertEquals("legacy", canonicalDegenerate.notes)

        val canonicalDividend = all.first { it.id == 3L }
        assertEquals(100.0, canonicalDividend.amount, 1e-9)
        assertEquals(0.0, canonicalDividend.nav, 0.0)
        assertEquals(0.0, canonicalDividend.units, 0.0)

        // Canonicalization is a read-time view: raw store rows stay untouched.
        assertEquals(900.0, store.transactions.first { it.id == 1L }.amount, 1e-9)
        assertEquals(9.0, store.transactions.first { it.id == 3L }.nav, 1e-9)
    }

    @Test
    fun ledgerWritesCanonicalRowsToStore() {
        val store = FakePortfolioTransactionStore()
        val ledger = PortfolioLedger(store)

        ledger.addTransaction(tx(0, TxType.BUY, "2025-01-01", amount = 123.0, nav = 30.0, units = 33.0))
        ledger.addTransaction(tx(0, TxType.SELL, "2025-01-02", amount = 456.0, nav = 120.0, units = 1.0))
        ledger.addTransaction(tx(0, TxType.DIVIDEND, "2025-01-03", amount = 100.0, nav = 9.0, units = 3.0))
        ledger.addTransaction(tx(0, TxType.BONUS, "2025-01-04", amount = 77.0, nav = 9.0, units = 2.0))

        // Stored rows already carry the canonical shape, so the canonical read view and
        // the persisted rows agree element-for-element.
        val stored = store.transactions.sortedBy { it.id }
        val viaLedger = ledger.getAllTransactions().sortedBy { it.id }
        assertEquals(stored, viaLedger)
        assertEquals(33.0 * 30.0, stored[0].amount, 1e-9)
        assertEquals(120.0, stored[1].amount, 1e-9)
        assertEquals(0.0, stored[2].nav, 0.0)
        assertEquals(0.0, stored[3].amount, 0.0)
    }

    @Test
    fun ledgerSellValidationIgnoresDegenerateLegacyBuyRows() {
        val store = FakePortfolioTransactionStore(
            listOf(
                tx(1, TxType.BUY, "2025-01-01", amount = 500.0, nav = 100.0, units = -50.0),
                tx(2, TxType.BUY, "2025-01-02", amount = 10_000.0, nav = 100.0, units = 100.0)
            )
        )
        val ledger = PortfolioLedger(store)

        // The degenerate BUY contributes nothing to the canonical replay: 80 of the 100
        // valid units can be sold, and the next sell is measured against the remaining
        // 20 units — not 70 as a naive (-50 + 100) replay would suggest.
        assertNull(ledger.addTransactionOrError(tx(0, TxType.SELL, "2025-01-15", 8_000.0, 100.0, 80.0)))
        assertEquals(
            "Cannot sell 101.0000 units: only 20.0000 units held on 2025-01-16.",
            ledger.addTransactionOrError(tx(0, TxType.SELL, "2025-01-16", 10_100.0, 100.0, 101.0))
        )
    }
}
