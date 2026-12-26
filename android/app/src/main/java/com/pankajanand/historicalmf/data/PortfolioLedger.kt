package com.pankajanand.historicalmf.data

import com.pankajanand.historicalmf.domain.PortfolioMath
import com.pankajanand.historicalmf.domain.PortfolioTransaction
import com.pankajanand.historicalmf.domain.TransactionPolicy
import com.pankajanand.historicalmf.domain.TxType
import java.time.LocalDate
import java.util.Locale

/** Read/write access to persisted portfolio transactions. */
interface PortfolioTransactionStore {
    fun getAllTransactions(): List<PortfolioTransaction>
    fun insertTransaction(tx: PortfolioTransaction): Long
    fun deleteTransaction(id: Long)
}

/**
 * Persists portfolio transactions behind the same sell validation used by
 * [PortfolioMath.computeSchemePerformance], so new invalid SELL rows cannot be stored.
 * [optionTypeForScheme] resolves a scheme's canonical option type for the income/bonus
 * entry guard (DIVIDEND on Growth, BONUS on Growth/IDCW); it is consulted only for
 * DIVIDEND/BONUS writes and defaults to soft-allowing everything.
 */
class PortfolioLedger(
    private val store: PortfolioTransactionStore,
    private val optionTypeForScheme: (Int) -> String? = { null }
) {

    private val writeLock = Any()

    /**
     * Common canonicalized read resolver: every read and every validation path sees the
     * canonical row shape (BUY/SELL amounts from (units, nav), DIVIDEND cash-only,
     * BONUS units-only) without rewriting persisted legacy rows.
     */
    fun getAllTransactions(): List<PortfolioTransaction> =
        store.getAllTransactions().map { TransactionPolicy.canonicalizeTransaction(it) }

    fun addTransaction(tx: PortfolioTransaction): Long = synchronized(writeLock) {
        if (tx.date.isAfter(LocalDate.now())) {
            throw IllegalArgumentException("Enter a date no later than today.")
        }
        val normalized = when (tx.txType) {
            TxType.DIVIDEND -> {
                if (!tx.amount.isFinite() || tx.amount <= 0.0) {
                    throw IllegalArgumentException("Enter a valid amount.")
                }
                if (!PortfolioMath.hasHeldUnitsOnOrBefore(getAllTransactions(), tx.schemeCode, tx.date)) {
                    throw IllegalArgumentException(
                        "Cannot record dividend: no units have been held in this fund on or before ${tx.date}."
                    )
                }
                optionMismatchFor(tx)?.let { throw IllegalArgumentException(it) }
                tx.copy(nav = 0.0, units = 0.0)
            }
            TxType.BONUS -> {
                if (!tx.units.isFinite() || tx.units <= 0.0) {
                    throw IllegalArgumentException("Enter valid units.")
                }
                val unitsHeld = PortfolioMath.unitsHeldOnDate(getAllTransactions(), tx.schemeCode, tx.date)
                if (unitsHeld <= PortfolioMath.UNIT_EPSILON) {
                    throw IllegalArgumentException(
                        "Cannot record bonus units: no units are held in this fund on ${tx.date}."
                    )
                }
                optionMismatchFor(tx)?.let { throw IllegalArgumentException(it) }
                tx.copy(amount = 0.0, nav = 0.0)
            }
            TxType.BUY, TxType.SELL -> {
                if (!tx.units.isFinite() || tx.units <= 0.0) {
                    throw IllegalArgumentException("Enter valid units.")
                }
                if (!tx.nav.isFinite() || tx.nav <= 0.0) {
                    throw IllegalArgumentException("Enter a valid NAV.")
                }
                // Amount is derived from authoritative (units, nav); ignore any entered/stored amount.
                val canonicalAmount = tx.units * tx.nav
                if (!canonicalAmount.isFinite() || canonicalAmount <= 0.0) {
                    throw IllegalArgumentException("Enter valid units or NAV.")
                }
                if (tx.txType == TxType.SELL) {
                    sellValidationMessage(getAllTransactions(), tx.schemeCode, tx.date, tx.units)?.let {
                        throw IllegalArgumentException(it)
                    }
                }
                // (units, nav) is authoritative; derive amount so cost basis and valuation agree.
                tx.copy(amount = canonicalAmount)
            }
        }
        val inserted = store.insertTransaction(normalized)
        if (inserted < 0) throw IllegalStateException("Could not save transaction.")
        inserted
    }

    /** Like [addTransaction], but returns a user-facing message for invalid sells instead of throwing. */
    fun addTransactionOrError(tx: PortfolioTransaction): String? =
        try {
            addTransaction(tx)
            null
        } catch (e: IllegalArgumentException) {
            e.message ?: "Could not save transaction."
        }

    /**
     * Deletes a transaction and returns the later SELL transactions of the same scheme that
     * become invalid as a result (e.g. deleting a BUY that a later SELL relied on).
     */
    fun deleteTransaction(id: Long): List<PortfolioTransaction> = synchronized(writeLock) {
        val all = getAllTransactions()
        val target = all.firstOrNull { it.id == id }
        val invalidated = if (target != null) {
            val oversoldBefore = PortfolioMath.findOversoldSells(all, target.schemeCode)
                .map { it.id }
                .toSet()
            PortfolioMath.findOversoldSells(all.filter { it.id != id }, target.schemeCode)
                .filter { it.id !in oversoldBefore }
        } else {
            emptyList()
        }
        store.deleteTransaction(id)
        invalidated
    }

    /**
     * Option-type guard for income/bonus entries. Only ever called for DIVIDEND/BONUS;
     * BUY/SELL never consult the resolver.
     */
    private fun optionMismatchFor(tx: PortfolioTransaction): String? =
        TransactionPolicy.transactionTypeSchemeMismatch(tx.txType, optionTypeForScheme(tx.schemeCode))

    private fun sellValidationMessage(
        existingTransactions: List<PortfolioTransaction>,
        schemeCode: Int,
        date: LocalDate,
        units: Double
    ): String? = when (
        val result = PortfolioMath.validateSell(existingTransactions, schemeCode, date, units)
    ) {
        PortfolioMath.SellValidation.Valid -> null
        PortfolioMath.SellValidation.InvalidUnits -> "Enter valid units."
        PortfolioMath.SellValidation.NoUnitsHeld ->
            "Cannot sell: no units are held in this fund on $date."
        is PortfolioMath.SellValidation.InsufficientUnits ->
            "Cannot sell ${formatUnits(units)} units: only ${formatUnits(result.unitsHeld)} units held on $date."
        is PortfolioMath.SellValidation.InvalidatesLaterSell ->
            "Cannot sell on $date: it would leave only ${formatUnits(result.unitsHeld)} units for the SELL of " +
                "${formatUnits(result.sellUnits)} units on ${result.sellDate}."
    }

    private fun formatUnits(value: Double): String =
        String.format(Locale.ENGLISH, "%.4f", value)
}
