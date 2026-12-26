package com.pankajanand.historicalmf.data

import com.pankajanand.historicalmf.domain.PortfolioTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Suspend-facing transaction repository used by the UI. Delegates persistence and validation to
 * [PortfolioLedger] and notifies [onChanged] after successful writes. [optionTypeForScheme]
 * reaches the ledger's income/bonus option guard and defaults to soft-allowing everything.
 * [onChanged] stays the last parameter so existing trailing-lambda call sites keep binding
 * to it unchanged.
 */
class PortfolioTransactionRepository(
    store: PortfolioTransactionStore,
    private val optionTypeForScheme: (Int) -> String? = { null },
    private val onChanged: () -> Unit
) {
    private val ledger = PortfolioLedger(store, optionTypeForScheme)

    suspend fun getAllTransactions(): List<PortfolioTransaction> =
        withContext(Dispatchers.IO) { ledger.getAllTransactions() }

    /**
     * Saves [tx], returning a user-facing error message for invalid input or null on success.
     * Unexpected persistence failures are thrown.
     */
    suspend fun tryAddTransaction(tx: PortfolioTransaction): String? =
        withContext(Dispatchers.IO) {
            val error = ledger.addTransactionOrError(tx)
            if (error == null) onChanged()
            error
        }

    /** Deletes a transaction; returns later SELLs of the scheme it leaves without enough units. */
    suspend fun deleteTransaction(id: Long): List<PortfolioTransaction> =
        withContext(Dispatchers.IO) {
            val invalidated = ledger.deleteTransaction(id)
            onChanged()
            invalidated
        }
}
