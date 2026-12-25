package com.pankajanand.historicalmf.ui.screens

import com.pankajanand.historicalmf.domain.PortfolioTransaction
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.TxType
import java.time.LocalDate
import java.util.Locale

internal sealed interface TransactionFormResult {
    data class Valid(val transaction: PortfolioTransaction) : TransactionFormResult
    data class Invalid(val message: String) : TransactionFormResult
}

internal data class TransactionFormReset(
    val amountText: String,
    val navText: String,
    val unitsText: String
)

/**
 * Type-specific fields reset whenever the user switches transaction type so stale
 * amounts/units from a previous type cannot be saved as another transaction type.
 */
internal fun resetTransactionFieldsForType(txType: TxType): TransactionFormReset =
    TransactionFormReset(
        amountText = when (txType) {
            TxType.BUY, TxType.SELL -> "10000"
            TxType.DIVIDEND, TxType.BONUS -> ""
        },
        navText = "",
        unitsText = ""
    )

private fun String.toFiniteDoubleOrNull(): Double? =
    toDoubleOrNull()?.takeIf { it.isFinite() }

/**
 * Rejects type/scheme combinations that would double-count income already in NAV
 * (cash DIVIDEND on a reinvesting Growth plan) or credit bonus units to a plan
 * that cannot receive them. Unknown/Other option metadata soft-allows the entry.
 */
internal fun transactionTypeSchemeMismatch(txType: TxType, optionType: String): String? {
    val option = optionType.trim().lowercase(Locale.ENGLISH)
    return when {
        txType == TxType.DIVIDEND && option == "growth" ->
            "Growth plans reinvest income in NAV, so a cash dividend cannot be recorded for this plan. Choose an IDCW plan."
        txType == TxType.BONUS && (option == "growth" || option == "idcw") ->
            "Bonus units are allotted only under the Bonus option. Check that the selected fund is a Bonus plan."
        else -> null
    }
}

internal fun parseTransactionForm(
    scheme: Scheme?,
    txType: TxType,
    dateText: String,
    navText: String,
    amountText: String,
    unitsText: String,
    notesText: String
): TransactionFormResult {
    val date = try { LocalDate.parse(dateText.trim()) } catch (_: Exception) { null }
    val nav = navText.toFiniteDoubleOrNull()
    val amount = amountText.toFiniteDoubleOrNull()
    val enteredUnits = unitsText.toFiniteDoubleOrNull()
    return when {
        scheme == null -> TransactionFormResult.Invalid("Please choose a mutual fund.")
        date == null -> TransactionFormResult.Invalid("Enter date as YYYY-MM-DD.")
        date.isAfter(LocalDate.now()) -> TransactionFormResult.Invalid("Enter a date no later than today.")
        transactionTypeSchemeMismatch(txType, scheme.optionType) != null ->
            TransactionFormResult.Invalid(transactionTypeSchemeMismatch(txType, scheme.optionType)!!)
        txType == TxType.DIVIDEND -> {
            if (amount == null || amount <= 0) {
                TransactionFormResult.Invalid("Enter a valid amount.")
            } else {
                TransactionFormResult.Valid(
                    PortfolioTransaction(
                        schemeCode = scheme.schemeCode,
                        schemeName = scheme.schemeName,
                        txType = txType,
                        date = date,
                        amount = amount,
                        nav = 0.0,
                        units = 0.0,
                        notes = notesText.trim()
                    )
                )
            }
        }
        txType == TxType.BONUS -> {
            val units = enteredUnits
            if (units == null || units <= 0) {
                TransactionFormResult.Invalid("Enter valid units.")
            } else {
                TransactionFormResult.Valid(
                    PortfolioTransaction(
                        schemeCode = scheme.schemeCode,
                        schemeName = scheme.schemeName,
                        txType = txType,
                        date = date,
                        amount = 0.0,
                        nav = 0.0,
                        units = units,
                        notes = notesText.trim()
                    )
                )
            }
        }
        else -> {
            // (units, nav) is authoritative; amount is optional and always derived as units * nav.
            val units = when {
                enteredUnits != null -> enteredUnits
                amount != null && amount > 0 && nav != null && nav > 0 -> amount / nav
                else -> null
            }
            when {
                nav == null || nav <= 0 -> TransactionFormResult.Invalid("Enter a valid NAV.")
                // enteredUnits comes from toFiniteDoubleOrNull(), so finiteness is guaranteed.
                enteredUnits != null && enteredUnits <= 0 ->
                    TransactionFormResult.Invalid("Enter valid units.")
                // NAV is valid here, so missing units means amount could not supply them.
                units == null ->
                    TransactionFormResult.Invalid("Enter a valid amount.")
                !units.isFinite() || units <= 0 ->
                    TransactionFormResult.Invalid("Enter valid units.")
                else -> {
                    val canonicalAmount = units * nav
                    if (!canonicalAmount.isFinite() || canonicalAmount <= 0.0) {
                        TransactionFormResult.Invalid("Enter valid units or NAV.")
                    } else {
                        TransactionFormResult.Valid(
                            PortfolioTransaction(
                                schemeCode = scheme.schemeCode,
                                schemeName = scheme.schemeName,
                                txType = txType,
                                date = date,
                                amount = canonicalAmount,
                                nav = nav,
                                units = units,
                                notes = notesText.trim()
                            )
                        )
                    }
                }
            }
        }
    }
}

internal fun unitsTextFor(amountText: String, navText: String): String? {
    val nav = navText.toFiniteDoubleOrNull() ?: return null
    return unitsTextFor(amountText, nav)
}

internal fun unitsTextFor(amountText: String, nav: Double): String? {
    val amount = amountText.toFiniteDoubleOrNull() ?: return null
    if (!nav.isFinite() || nav <= 0) return null
    val units = amount / nav
    if (!units.isFinite()) return null
    return String.format(Locale.ENGLISH, "%.4f", units)
}

internal fun amountTextFor(unitsText: String, navText: String): String? {
    val units = unitsText.toFiniteDoubleOrNull() ?: return null
    val nav = navText.toFiniteDoubleOrNull() ?: return null
    if (nav <= 0) return null
    val amount = units * nav
    if (!amount.isFinite()) return null
    return String.format(Locale.ENGLISH, "%.2f", amount)
}

internal fun deleteTransactionMessage(invalidatedSellCount: Int): String =
    if (invalidatedSellCount == 0) {
        "Transaction deleted"
    } else {
        "Transaction deleted. $invalidatedSellCount later SELL(s) now exceed units held and will be ignored in calculations."
    }
