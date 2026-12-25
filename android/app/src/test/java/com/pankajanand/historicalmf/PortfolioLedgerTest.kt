package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.data.PortfolioLedger
import com.pankajanand.historicalmf.domain.PortfolioTransaction
import com.pankajanand.historicalmf.domain.TxType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class PortfolioLedgerTest {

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
    fun addTransactionRejectsSellWithNoUnitsHeld() {
        val store = FakePortfolioTransactionStore()
        val ledger = PortfolioLedger(store)

        try {
            ledger.addTransaction(tx(0, TxType.SELL, "2025-01-01", 5_000.0, 100.0, 50.0))
            fail("Expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertEquals("Cannot sell: no units are held in this fund on 2025-01-01.", e.message)
        }
        assertTrue(store.transactions.isEmpty())
    }

    @Test
    fun addTransactionRejectsOversellAndReportsHeldUnits() {
        val store = FakePortfolioTransactionStore(
            listOf(tx(1, TxType.BUY, "2025-01-10", 1_000.0, 50.0, 20.0))
        )
        val ledger = PortfolioLedger(store)

        try {
            ledger.addTransaction(tx(0, TxType.SELL, "2025-01-10", 1_250.0, 50.0, 25.0))
            fail("Expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertEquals(
                "Cannot sell 25.0000 units: only 20.0000 units held on 2025-01-10.",
                e.message
            )
        }
        assertEquals(1, store.transactions.size)
    }

    @Test
    fun addTransactionRejectsBackdatedSellThatInvalidatesLaterSell() {
        val store = FakePortfolioTransactionStore(
            listOf(
                tx(1, TxType.BUY, "2025-01-01", 15_000.0, 100.0, 150.0),
                tx(2, TxType.SELL, "2025-02-01", 12_000.0, 120.0, 100.0)
            )
        )
        val ledger = PortfolioLedger(store)

        try {
            ledger.addTransaction(tx(0, TxType.SELL, "2025-01-15", 6_000.0, 100.0, 60.0))
            fail("Expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertEquals(
                "Cannot sell on 2025-01-15: it would leave only 90.0000 units for the SELL of " +
                    "100.0000 units on 2025-02-01.",
                e.message
            )
        }
        assertEquals(2, store.transactions.size)
    }

    @Test
    fun tryAddTransactionStoresValidSellAndReturnsNull() {
        val store = FakePortfolioTransactionStore(
            listOf(tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0))
        )
        val ledger = PortfolioLedger(store)

        assertEquals(1, store.transactions.size)
    }

    @Test
    fun addTransactionThrowsWhenInsertFails() {
        val store = FakePortfolioTransactionStore().apply { failInserts = true }
        val ledger = PortfolioLedger(store)

        try {
            ledger.addTransaction(tx(0, TxType.BUY, "2025-01-01", 1_000.0, 50.0, 20.0))
            fail("Expected IllegalStateException")
        } catch (e: IllegalStateException) {
            assertEquals("Could not save transaction.", e.message)
        }
        assertTrue(store.transactions.isEmpty())
    }

    @Test
    fun deleteTransactionReportsSellOrphanedByDeletingBuy() {
        val store = FakePortfolioTransactionStore(
            listOf(
                tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0),
                tx(2, TxType.SELL, "2025-02-01", 12_000.0, 120.0, 100.0)
            )
        )
        val ledger = PortfolioLedger(store)

        val invalidated = ledger.deleteTransaction(1)

        assertEquals(listOf(2L), invalidated.map { it.id })
        assertEquals(listOf(2L), store.transactions.map { it.id })
    }

    @Test
    fun deleteTransactionReportsNoInvalidatedSellsWhenUnitsRemain() {
        val store = FakePortfolioTransactionStore(
            listOf(
                tx(1, TxType.BUY, "2025-01-01", 6_000.0, 100.0, 60.0),
                tx(2, TxType.BUY, "2025-01-02", 6_000.0, 100.0, 60.0),
                tx(3, TxType.SELL, "2025-02-01", 5_000.0, 100.0, 50.0)
            )
        )
        val ledger = PortfolioLedger(store)

        val invalidated = ledger.deleteTransaction(1)

        assertTrue(invalidated.isEmpty())
        assertEquals(listOf(2L, 3L), store.transactions.map { it.id })
    }

    @Test
    fun deleteTransactionOfSellNeverInvalidatesLaterSells() {
        val store = FakePortfolioTransactionStore(
            listOf(
                tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0),
                tx(2, TxType.SELL, "2025-02-01", 5_000.0, 100.0, 50.0),
                tx(3, TxType.SELL, "2025-03-01", 5_000.0, 100.0, 50.0)
            )
        )
        val ledger = PortfolioLedger(store)

        val invalidated = ledger.deleteTransaction(2)

        assertTrue(invalidated.isEmpty())
        assertEquals(listOf(1L, 3L), store.transactions.map { it.id })
    }

    @Test
    fun addTransactionStoresBuyAndReturnsId() {
        val store = FakePortfolioTransactionStore()
        val ledger = PortfolioLedger(store)

        val id = ledger.addTransaction(tx(0, TxType.BUY, "2025-01-01", 1_000.0, 50.0, 20.0))

        assertEquals(1L, id)
        assertEquals(1, store.transactions.size)
        assertEquals(1L, store.transactions.single().id)
        assertEquals(TxType.BUY, store.transactions.single().txType)
    }

    @Test
    fun addTransactionOrErrorPropagatesInsertFailure() {
        val store = FakePortfolioTransactionStore().apply { failInserts = true }
        val ledger = PortfolioLedger(store)

        try {
            ledger.addTransactionOrError(tx(0, TxType.BUY, "2025-01-01", 1_000.0, 50.0, 20.0))
            fail("Expected IllegalStateException")
        } catch (e: IllegalStateException) {
            assertEquals("Could not save transaction.", e.message)
        }
        assertTrue(store.transactions.isEmpty())
    }

    @Test
    fun sameDateBuyAndSellValidationAllowsSell() {
        val store = FakePortfolioTransactionStore(
            listOf(tx(1, TxType.BUY, "2025-01-10", 1_000.0, 50.0, 20.0))
        )
        val ledger = PortfolioLedger(store)

        val error = ledger.addTransactionOrError(
            tx(0, TxType.SELL, "2025-01-10", 1_000.0, 50.0, 20.0)
        )

        assertNull(error)
        assertEquals(2, store.transactions.size)
    }

    @Test
    fun deleteTransactionOfMissingIdReturnsEmpty() {
        val store = FakePortfolioTransactionStore(
            listOf(tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0))
        )
        val ledger = PortfolioLedger(store)

        val invalidated = ledger.deleteTransaction(99)

        assertTrue(invalidated.isEmpty())
        assertEquals(listOf(1L), store.transactions.map { it.id })
    }

    @Test
    fun deleteTransactionReportsMultipleInvalidatedSells() {
        val store = FakePortfolioTransactionStore(
            listOf(
                tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0),
                tx(2, TxType.SELL, "2025-02-01", 6_000.0, 100.0, 60.0),
                tx(3, TxType.SELL, "2025-03-01", 4_000.0, 100.0, 40.0)
            )
        )
        val ledger = PortfolioLedger(store)

        val invalidated = ledger.deleteTransaction(1)

        assertEquals(listOf(2L, 3L), invalidated.map { it.id })
        assertEquals(listOf(2L, 3L), store.transactions.map { it.id })
    }

    @Test
    fun deleteTransactionDoesNotReportPreexistingLegacyOversell() {
        val store = FakePortfolioTransactionStore(
            listOf(
                tx(1, TxType.BUY, "2025-01-01", 1_000.0, 100.0, 10.0),
                tx(2, TxType.SELL, "2025-02-01", 6_000.0, 120.0, 50.0),
                tx(3, TxType.BUY, "2025-03-01", 10_000.0, 100.0, 100.0),
                tx(4, TxType.SELL, "2025-04-01", 5_000.0, 100.0, 50.0)
            )
        )
        val ledger = PortfolioLedger(store)

        val invalidated = ledger.deleteTransaction(3)

        assertEquals(listOf(4L), invalidated.map { it.id })
    }

    @Test
    fun concurrentSellsCannotBothOversell() {
        val store = FakePortfolioTransactionStore(
            listOf(tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0))
        )
        val ledger = PortfolioLedger(store)
        val start = CountDownLatch(1)
        val successes = AtomicInteger()
        val rejections = AtomicInteger()
        val pool = Executors.newFixedThreadPool(2)
        try {
            val futures = (1..2).map {
                pool.submit {
                    start.await()
                    try {
                        ledger.addTransaction(tx(0, TxType.SELL, "2025-02-01", 6_000.0, 100.0, 60.0))
                        successes.incrementAndGet()
                    } catch (_: IllegalArgumentException) {
                        rejections.incrementAndGet()
                    }
                }
            }
            start.countDown()
            futures.forEach { it.get(5, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }

        assertEquals(1, successes.get())
        assertEquals(1, rejections.get())
        assertEquals(2, store.transactions.size)
    }

    @Test
    fun addTransactionRejectsNonFiniteOrNonPositiveUnitsAndNav() {
        val store = FakePortfolioTransactionStore()
        val ledger = PortfolioLedger(store)

        fun assertRejected(expected: String, tx: PortfolioTransaction) {
            try {
                ledger.addTransaction(tx)
                fail("Expected IllegalArgumentException for $tx")
            } catch (e: IllegalArgumentException) {
                assertEquals(expected, e.message)
            }
        }

        assertRejected("Enter valid units.", tx(0, TxType.BUY, "2025-01-01", 1_000.0, 50.0, Double.NaN))
        assertRejected("Enter valid units.", tx(0, TxType.BUY, "2025-01-01", 1_000.0, 50.0, 0.0))
        assertRejected("Enter a valid NAV.", tx(0, TxType.BUY, "2025-01-01", 1_000.0, Double.POSITIVE_INFINITY, 20.0))
        assertRejected("Enter valid units or NAV.", tx(0, TxType.BUY, "2025-01-01", 1_000.0, 10.0, 1e308))
        assertTrue(store.transactions.isEmpty())
    }

    @Test
    fun addTransactionDerivesAmountWhenEnteredAmountIsMissingOrInvalid() {
        for (amount in listOf(0.0, Double.NaN, -5.0)) {
            val store = FakePortfolioTransactionStore()
            val ledger = PortfolioLedger(store)

            ledger.addTransaction(tx(0, TxType.BUY, "2025-01-01", amount, 50.0, 20.0))

            assertEquals(1_000.0, store.transactions.single().amount, 1e-9)
        }
    }

    @Test
    fun addTransactionRejectsFutureDatedTransactions() {
        val store = FakePortfolioTransactionStore(
            listOf(tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0))
        )
        val ledger = PortfolioLedger(store)
        val future = LocalDate.now().plusDays(1).toString()

        assertEquals(
            "Enter a date no later than today.",
            ledger.addTransactionOrError(tx(0, TxType.BUY, future, 1_000.0, 100.0, 10.0))
        )
        assertEquals(
            "Enter a date no later than today.",
            ledger.addTransactionOrError(tx(0, TxType.DIVIDEND, future, 100.0, 0.0, 0.0))
        )
        assertEquals(
            "Enter a date no later than today.",
            ledger.addTransactionOrError(tx(0, TxType.BONUS, future, 0.0, 0.0, 5.0))
        )
        assertEquals(1, store.transactions.size)
    }

    @Test
    fun addTransactionOrErrorReturnsMessageForNonFiniteSellUnits() {
        val store = FakePortfolioTransactionStore(
            listOf(tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0))
        )
        val ledger = PortfolioLedger(store)

        val error = ledger.addTransactionOrError(
            tx(0, TxType.SELL, "2025-02-01", 1_000.0, 100.0, Double.NaN)
        )

        assertEquals("Enter valid units.", error)
        assertEquals(1, store.transactions.size)
    }

    @Test
    fun addTransactionStoresTradeAmountDerivedFromUnitsAndNav() {
        val store = FakePortfolioTransactionStore()
        val ledger = PortfolioLedger(store)

        ledger.addTransaction(tx(0, TxType.BUY, "2025-01-01", 1_000.0, 30.0, 33.3333))

        val stored = store.transactions.single()
        assertEquals(33.3333, stored.units, 1e-9)
        assertEquals(30.0, stored.nav, 1e-9)
        assertEquals(33.3333 * 30.0, stored.amount, 1e-9)
    }

    @Test
    fun addTransactionNormalizesSellAmountFromUnitsAndNav() {
        val store = FakePortfolioTransactionStore(
            listOf(tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0))
        )
        val ledger = PortfolioLedger(store)

        ledger.addTransaction(tx(0, TxType.SELL, "2025-02-01", 6_100.0, 120.0, 50.0))

        val stored = store.transactions.last()
        assertEquals(TxType.SELL, stored.txType)
        assertEquals(6_000.0, stored.amount, 1e-9)
    }

    @Test
    fun addTransactionStoresDividendWithoutNavOrUnits() {
        val store = FakePortfolioTransactionStore(
            listOf(tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0))
        )
        val ledger = PortfolioLedger(store)

        val id = ledger.addTransaction(
            tx(0, TxType.DIVIDEND, "2025-06-01", 500.0, 0.0, 0.0)
        )

        assertEquals(2L, id)
        val stored = store.transactions.last()
        assertEquals(TxType.DIVIDEND, stored.txType)
        assertEquals(500.0, stored.amount, 1e-9)
        assertEquals(0.0, stored.nav, 1e-9)
        assertEquals(0.0, stored.units, 1e-9)
    }

    @Test
    fun addTransactionRejectsDividendWithoutPriorHolding() {
        val store = FakePortfolioTransactionStore(
            listOf(tx(1, TxType.BUY, "2025-07-01", 10_000.0, 100.0, 100.0))
        )
        val ledger = PortfolioLedger(store)

        try {
            ledger.addTransaction(tx(0, TxType.DIVIDEND, "2025-06-01", 500.0, 0.0, 0.0))
            fail("Expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertEquals(
                "Cannot record dividend: no units have been held in this fund on or before 2025-06-01.",
                e.message
            )
        }
        assertEquals(1, store.transactions.size)
    }

    @Test
    fun addTransactionAllowsDividendAfterFullRedemption() {
        val store = FakePortfolioTransactionStore(
            listOf(
                tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0),
                tx(2, TxType.SELL, "2025-02-01", 12_000.0, 120.0, 100.0)
            )
        )
        val ledger = PortfolioLedger(store)

        val error = ledger.addTransactionOrError(
            tx(0, TxType.DIVIDEND, "2025-03-01", 500.0, 0.0, 0.0)
        )

        assertNull(error)
        assertEquals(3, store.transactions.size)
    }

    @Test
    fun addTransactionRejectsInvalidDividendAmount() {
        val store = FakePortfolioTransactionStore()
        val ledger = PortfolioLedger(store)

        for (amount in listOf(Double.NaN, Double.POSITIVE_INFINITY, 0.0, -10.0)) {
            val error = ledger.addTransactionOrError(
                tx(0, TxType.DIVIDEND, "2025-06-01", amount, 0.0, 0.0)
            )
            assertEquals("Enter a valid amount.", error)
        }
        assertTrue(store.transactions.isEmpty())
    }

    @Test
    fun addTransactionStoresBonusWithoutAmountOrNav() {
        val store = FakePortfolioTransactionStore(
            listOf(tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0))
        )
        val ledger = PortfolioLedger(store)

        val id = ledger.addTransaction(
            tx(0, TxType.BONUS, "2025-06-01", 0.0, 0.0, 25.0)
        )

        assertEquals(2L, id)
        val stored = store.transactions.last()
        assertEquals(TxType.BONUS, stored.txType)
        assertEquals(0.0, stored.amount, 1e-9)
        assertEquals(0.0, stored.nav, 1e-9)
        assertEquals(25.0, stored.units, 1e-9)
    }

    @Test
    fun addTransactionRejectsBonusWithNoUnitsHeldOnDate() {
        val store = FakePortfolioTransactionStore(
            listOf(
                tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0),
                tx(2, TxType.SELL, "2025-02-01", 12_000.0, 120.0, 100.0)
            )
        )
        val ledger = PortfolioLedger(store)

        try {
            ledger.addTransaction(tx(0, TxType.BONUS, "2025-03-01", 0.0, 0.0, 25.0))
            fail("Expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertEquals(
                "Cannot record bonus units: no units are held in this fund on 2025-03-01.",
                e.message
            )
        }
        assertEquals(2, store.transactions.size)
    }

    @Test
    fun addTransactionAllowsBonusOnSameDateAsBuy() {
        val store = FakePortfolioTransactionStore(
            listOf(tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0))
        )
        val ledger = PortfolioLedger(store)

        val error = ledger.addTransactionOrError(
            tx(0, TxType.BONUS, "2025-01-01", 0.0, 0.0, 25.0)
        )

        assertNull(error)
        assertEquals(2, store.transactions.size)
    }

    @Test
    fun addTransactionRejectsInvalidBonusUnits() {
        val store = FakePortfolioTransactionStore()
        val ledger = PortfolioLedger(store)

        for (units in listOf(Double.NaN, Double.POSITIVE_INFINITY, 0.0, -5.0)) {
            val error = ledger.addTransactionOrError(
                tx(0, TxType.BONUS, "2025-06-01", 0.0, 0.0, units)
            )
            assertEquals("Enter valid units.", error)
        }
        assertTrue(store.transactions.isEmpty())
    }

    @Test
    fun deleteBonusTransactionReportsLaterSellItInvalidates() {
        val store = FakePortfolioTransactionStore(
            listOf(
                tx(1, TxType.BUY, "2025-01-01", 1_000.0, 100.0, 10.0),
                tx(2, TxType.BONUS, "2025-01-02", 0.0, 0.0, 10.0),
                tx(3, TxType.SELL, "2025-02-01", 1_500.0, 100.0, 15.0)
            )
        )
        val ledger = PortfolioLedger(store)

        val invalidated = ledger.deleteTransaction(2)

        assertEquals(listOf(3L), invalidated.map { it.id })
        assertEquals(listOf(1L, 3L), store.transactions.map { it.id })
    }

    @Test
    fun deleteDividendTransactionDoesNotInvalidateSells() {
        val store = FakePortfolioTransactionStore(
            listOf(
                tx(1, TxType.BUY, "2025-01-01", 1_000.0, 100.0, 10.0),
                tx(2, TxType.SELL, "2025-02-01", 1_500.0, 150.0, 10.0),
                tx(3, TxType.DIVIDEND, "2025-03-01", 100.0, 0.0, 0.0)
            )
        )
        val ledger = PortfolioLedger(store)

        val invalidated = ledger.deleteTransaction(3)

        assertTrue(invalidated.isEmpty())
        assertEquals(listOf(1L, 2L), store.transactions.map { it.id })
    }
}
