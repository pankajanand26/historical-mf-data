package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.data.PortfolioTransactionRepository
import com.pankajanand.historicalmf.domain.PortfolioTransaction
import com.pankajanand.historicalmf.domain.TxType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class PortfolioTransactionRepositoryTest {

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
    fun tryAddTransactionNotifiesOnlyOnSuccess() = runTest {
        val store = FakePortfolioTransactionStore(
            listOf(tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0))
        )
        var changes = 0
        val repository = PortfolioTransactionRepository(store) { changes++ }

        val error = repository.tryAddTransaction(
            tx(0, TxType.SELL, "2025-02-01", 12_000.0, 120.0, 150.0)
        )
        assertNotNull(error)
        assertEquals(0, changes)
        assertEquals(1, store.transactions.size)

        val success = repository.tryAddTransaction(
            tx(0, TxType.SELL, "2025-02-01", 6_000.0, 120.0, 50.0)
        )
        assertNull(success)
        assertEquals(1, changes)
        assertEquals(2, store.transactions.size)
    }

    @Test
    fun deleteTransactionNotifiesAndReturnsInvalidatedSells() = runTest {
        val store = FakePortfolioTransactionStore(
            listOf(
                tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0),
                tx(2, TxType.SELL, "2025-02-01", 12_000.0, 120.0, 100.0)
            )
        )
        var changes = 0
        val repository = PortfolioTransactionRepository(store) { changes++ }

        val invalidated = repository.deleteTransaction(1)

        assertEquals(listOf(2L), invalidated.map { it.id })
        assertEquals(1, changes)
        assertEquals(listOf(2L), store.transactions.map { it.id })
    }

    @Test
    fun getAllTransactionsDelegatesToStore() = runTest {
        val store = FakePortfolioTransactionStore(
            listOf(tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0))
        )
        val repository = PortfolioTransactionRepository(store) {}

        assertEquals(listOf(1L), repository.getAllTransactions().map { it.id })
    }

    @Test
    fun resolverSuppliedToRepositoryReachesLedgerForDividendAndBonus() = runTest {
        val store = FakePortfolioTransactionStore(
            listOf(tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0))
        )
        var changes = 0
        var resolverCalls = 0
        val repository = PortfolioTransactionRepository(
            store,
            optionTypeForScheme = { code ->
                resolverCalls++
                if (code == 100) "Growth" else null
            }
        ) { changes++ }

        val dividendError = repository.tryAddTransaction(
            tx(0, TxType.DIVIDEND, "2025-06-01", 500.0, 0.0, 0.0)
        )
        assertEquals(
            "Growth plans reinvest income in NAV, so a cash dividend cannot be recorded for this plan. Choose an IDCW plan.",
            dividendError
        )
        assertEquals(0, changes)
        assertEquals(1, resolverCalls)

        val bonusError = repository.tryAddTransaction(
            tx(0, TxType.BONUS, "2025-07-01", 0.0, 0.0, 25.0)
        )
        assertEquals(
            "Bonus units are allotted only under the Bonus option. Check that the selected fund is a Bonus plan.",
            bonusError
        )
        assertEquals(0, changes)
        assertEquals(2, resolverCalls)
        assertEquals(1, store.transactions.size)
    }

    @Test
    fun repositoryNeverInvokesResolverForBuyAndSell() = runTest {
        val store = FakePortfolioTransactionStore(
            listOf(tx(1, TxType.BUY, "2025-01-01", 10_000.0, 100.0, 100.0))
        )
        var changes = 0
        var resolverCalls = 0
        val repository = PortfolioTransactionRepository(
            store,
            optionTypeForScheme = { code ->
                resolverCalls++
                throw IllegalStateException("resolver must not be invoked for BUY/SELL (scheme $code)")
            }
        ) { changes++ }

        assertNull(repository.tryAddTransaction(tx(0, TxType.BUY, "2025-08-01", 1_000.0, 100.0, 10.0)))
        // An oversell must also validate without ever consulting the resolver.
        assertEquals(
            "Cannot sell 150.0000 units: only 110.0000 units held on 2025-09-01.",
            repository.tryAddTransaction(tx(0, TxType.SELL, "2025-09-01", 15_000.0, 100.0, 150.0))
        )
        assertNull(repository.tryAddTransaction(tx(0, TxType.SELL, "2025-09-02", 500.0, 100.0, 50.0)))

        assertEquals(2, changes)
        assertEquals(0, resolverCalls)
        assertEquals(3, store.transactions.size)
    }

    @Test
    fun repositoryGetAllTransactionsReturnsCanonicalizedRows() = runTest {
        val store = FakePortfolioTransactionStore(
            listOf(
                tx(1, TxType.BUY, "2025-01-01", 900.0, 30.0, 33.0),
                tx(2, TxType.DIVIDEND, "2025-02-01", 100.0, 12.5, 4.0)
            )
        )
        val repository = PortfolioTransactionRepository(store) {}

        val all = repository.getAllTransactions()

        assertEquals(33.0 * 30.0, all.first { it.id == 1L }.amount, 1e-9)
        val dividend = all.first { it.id == 2L }
        assertEquals(100.0, dividend.amount, 1e-9)
        assertEquals(0.0, dividend.nav, 0.0)
        assertEquals(0.0, dividend.units, 0.0)
    }
}
