package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.data.PortfolioTransactionStore
import com.pankajanand.historicalmf.domain.PortfolioTransaction

internal class FakePortfolioTransactionStore(
    initial: List<PortfolioTransaction> = emptyList()
) : PortfolioTransactionStore {
    val transactions = initial.toMutableList()
    private var nextId = (initial.maxOfOrNull { it.id } ?: 0L) + 1L
    var failInserts = false

    override fun getAllTransactions(): List<PortfolioTransaction> =
        transactions.sortedWith(compareByDescending<PortfolioTransaction> { it.date }.thenByDescending { it.id })

    override fun insertTransaction(tx: PortfolioTransaction): Long {
        if (failInserts) return -1L
        val id = nextId++
        transactions.add(tx.copy(id = id))
        return id
    }

    override fun deleteTransaction(id: Long) {
        transactions.removeAll { it.id == id }
    }
}
