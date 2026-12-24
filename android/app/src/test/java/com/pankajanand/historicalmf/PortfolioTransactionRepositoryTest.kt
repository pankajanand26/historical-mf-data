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
}
