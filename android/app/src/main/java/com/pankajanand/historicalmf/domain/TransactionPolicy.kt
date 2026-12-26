package com.pankajanand.historicalmf.domain

import java.util.Locale

/**
 * Single owner of transaction-shape invariants shared by the ledger, the summary builder
 * and the entry form:
 *
 * - [canonicalTradeAmount]: (units, nav) is authoritative for BUY/SELL, so cost basis,
 *   display, export and valuation stay on one basis even for legacy rows whose stored
 *   amount drifted; other transaction types keep their stored amount.
 * - [canonicalizeTransaction]: the canonical row shape every read path resolves to —
 *   BUY/SELL carry the canonical amount, DIVIDEND carries only cash, BONUS carries only
 *   units. Degenerate-unit BUY/SELL rows keep their legacy fallback amount and all other
 *   fields verbatim (nothing is fabricated, zeroed or dropped).
 * - [transactionTypeSchemeMismatch]: the option-type guard for income/bonus entries.
 */
object TransactionPolicy {

    /**
     * BUY/SELL: `units * nav` when finite and positive, else the stored amount (legacy
     * rows with degenerate units/NAV keep their recorded amount instead of being
     * rewritten). DIVIDEND/BONUS return their stored amount unchanged.
     */
    fun canonicalTradeAmount(tx: PortfolioTransaction): Double =
        if (tx.txType == TxType.BUY || tx.txType == TxType.SELL) {
            val canonical = tx.units * tx.nav
            if (canonical.isFinite() && canonical > 0.0) canonical else tx.amount
        } else {
            tx.amount
        }

    /**
     * Canonical row shape for reads: BUY/SELL carry the canonical amount, DIVIDEND
     * zeroes nav/units (cash only), BONUS zeroes amount/nav (units only). IDs, dates,
     * notes and every other field are preserved verbatim.
     */
    fun canonicalizeTransaction(tx: PortfolioTransaction): PortfolioTransaction = when (tx.txType) {
        TxType.BUY, TxType.SELL -> tx.copy(amount = canonicalTradeAmount(tx))
        TxType.DIVIDEND -> tx.copy(nav = 0.0, units = 0.0)
        TxType.BONUS -> tx.copy(amount = 0.0, nav = 0.0)
    }

    /**
     * Rejects type/scheme combinations that would double-count income already in NAV
     * (cash DIVIDEND on a reinvesting Growth plan) or credit bonus units to a plan that
     * cannot receive them. Null/blank/unknown/Other option metadata soft-allows.
     */
    fun transactionTypeSchemeMismatch(txType: TxType, optionType: String?): String? {
        val option = optionType.orEmpty().trim().lowercase(Locale.ENGLISH)
        return when {
            txType == TxType.DIVIDEND && option == "growth" ->
                "Growth plans reinvest income in NAV, so a cash dividend cannot be recorded for this plan. Choose an IDCW plan."
            txType == TxType.BONUS && (option == "growth" || option == "idcw") ->
                "Bonus units are allotted only under the Bonus option. Check that the selected fund is a Bonus plan."
            else -> null
        }
    }
}
