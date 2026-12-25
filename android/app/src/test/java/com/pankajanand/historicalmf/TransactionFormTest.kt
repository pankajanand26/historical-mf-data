package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.TxType
import com.pankajanand.historicalmf.ui.screens.TransactionFormResult
import com.pankajanand.historicalmf.ui.screens.amountTextFor
import com.pankajanand.historicalmf.ui.screens.deleteTransactionMessage
import com.pankajanand.historicalmf.ui.screens.parseTransactionForm
import com.pankajanand.historicalmf.ui.screens.resetTransactionFieldsForType
import com.pankajanand.historicalmf.ui.screens.unitsTextFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TransactionFormTest {

    private val scheme = Scheme(schemeCode = 100, schemeName = "Test Fund")

    private fun parse(
        scheme: Scheme? = this.scheme,
        txType: TxType = TxType.BUY,
        dateText: String = "2025-01-15",
        navText: String = "50",
        amountText: String = "1000",
        unitsText: String = "",
        notesText: String = ""
    ) = parseTransactionForm(scheme, txType, dateText, navText, amountText, unitsText, notesText)

    private fun assertInvalid(expectedMessage: String, result: TransactionFormResult) {
        assertTrue("Expected Invalid but was $result", result is TransactionFormResult.Invalid)
        assertEquals(expectedMessage, (result as TransactionFormResult.Invalid).message)
    }

    @Test
    fun missingSchemeIsRejected() {
        assertInvalid("Please choose a mutual fund.", parse(scheme = null))
    }

    @Test
    fun invalidDateIsRejected() {
        assertInvalid("Enter date as YYYY-MM-DD.", parse(dateText = "not-a-date"))
        assertInvalid("Enter date as YYYY-MM-DD.", parse(dateText = "2025-13-40"))
    }

    @Test
    fun invalidNavIsRejected() {
        assertInvalid("Enter a valid NAV.", parse(navText = ""))
        assertInvalid("Enter a valid NAV.", parse(navText = "0"))
        assertInvalid("Enter a valid NAV.", parse(navText = "-5"))
    }

    @Test
    fun invalidAmountIsRejected() {
        assertInvalid("Enter a valid amount.", parse(amountText = ""))
        assertInvalid("Enter a valid amount.", parse(amountText = "0"))
        assertInvalid("Enter a valid amount.", parse(amountText = "-1"))
    }

    @Test
    fun invalidUnitsIsRejected() {
        assertInvalid("Enter valid units.", parse(unitsText = "0"))
        assertInvalid("Enter valid units.", parse(unitsText = "-1"))
    }

    @Test
    fun blankUnitsAreDerivedFromAmountAndNav() {
        val result = parse(amountText = "1000", navText = "50", unitsText = "")

        assertTrue(result is TransactionFormResult.Valid)
        assertEquals(20.0, (result as TransactionFormResult.Valid).transaction.units, 1e-9)
    }

    @Test
    fun tradeAmountIsDerivedFromUnitsAndNav() {
        val result = parse(amountText = "1000", navText = "30", unitsText = "33.3333")

        assertTrue(result is TransactionFormResult.Valid)
        val tx = (result as TransactionFormResult.Valid).transaction
        assertEquals(33.3333, tx.units, 1e-9)
        assertEquals(30.0, tx.nav, 1e-9)
        assertEquals(33.3333 * 30.0, tx.amount, 1e-9)
    }

    @Test
    fun blankOrZeroAmountIsDerivedWhenUnitsAndNavAreValid() {
        for (amountText in listOf("", "0")) {
            val result = parse(amountText = amountText, navText = "30", unitsText = "20")

            assertTrue("amountText=$amountText was $result", result is TransactionFormResult.Valid)
            val tx = (result as TransactionFormResult.Valid).transaction
            assertEquals(20.0, tx.units, 1e-9)
            assertEquals(30.0, tx.nav, 1e-9)
            assertEquals(600.0, tx.amount, 1e-9)
        }
    }

    @Test
    fun garbageAmountTextIsIgnoredWhenUnitsAndNavAreValid() {
        val result = parse(amountText = "not-an-amount", navText = "30", unitsText = "20")

        assertTrue(result is TransactionFormResult.Valid)
        assertEquals(600.0, (result as TransactionFormResult.Valid).transaction.amount, 1e-9)
    }

    @Test
    fun overflowingUnitsTimesNavReportsUnitsOrNavMessage() {
        assertInvalid(
            "Enter valid units or NAV.",
            parse(amountText = "1000", navText = "1e308", unitsText = "1e308")
        )
    }

    @Test
    fun validFormBuildsTransactionWithTrimmedFields() {
        val result = parse(
            txType = TxType.SELL,
            dateText = " 2025-02-01 ",
            navText = "120",
            amountText = "6000",
            unitsText = "50",
            notesText = "  partial exit  "
        )

        assertTrue(result is TransactionFormResult.Valid)
        val tx = (result as TransactionFormResult.Valid).transaction
        assertEquals(100, tx.schemeCode)
        assertEquals("Test Fund", tx.schemeName)
        assertEquals(TxType.SELL, tx.txType)
        assertEquals(LocalDate.parse("2025-02-01"), tx.date)
        assertEquals(120.0, tx.nav, 1e-9)
        assertEquals(6000.0, tx.amount, 1e-9)
        assertEquals(50.0, tx.units, 1e-9)
        assertEquals("partial exit", tx.notes)
    }

    @Test
    fun unitsTextForFormatsFourDecimalsAndRejectsInvalidInput() {
        assertEquals("20.0000", unitsTextFor("1000", "50"))
        assertEquals("33.3333", unitsTextFor("1000", "30"))
        assertNull(unitsTextFor("", "50"))
        assertNull(unitsTextFor("1000", ""))
        assertNull(unitsTextFor("1000", "0"))
        assertNull(unitsTextFor("1000", "-5"))
    }

    @Test
    fun amountTextForFormatsTwoDecimalsAndRejectsInvalidInput() {
        assertEquals("1000.00", amountTextFor("20", "50"))
        assertEquals("333.33", amountTextFor("10", "33.333"))
        assertNull(amountTextFor("", "50"))
        assertNull(amountTextFor("20", ""))
        assertNull(amountTextFor("20", "0"))
    }

    @Test
    fun deleteTransactionMessageReflectsInvalidatedSellCount() {
        assertEquals("Transaction deleted", deleteTransactionMessage(0))
        val message = deleteTransactionMessage(2)
        assertTrue(message.contains("2 later SELL(s)"))
        assertTrue(message.contains("ignored"))
    }

    @Test
    fun nonFiniteNumbersAreRejected() {
        assertInvalid("Enter a valid NAV.", parse(navText = "NaN"))
        assertInvalid("Enter a valid NAV.", parse(navText = "Infinity"))
        assertInvalid("Enter a valid amount.", parse(amountText = "NaN"))
        assertInvalid("Enter a valid amount.", parse(amountText = "Infinity"))
        // Non-numeric units text falls back to deriving units from amount and NAV.
        val derived = parse(unitsText = "NaN")
        assertTrue(derived is TransactionFormResult.Valid)
        assertEquals(20.0, (derived as TransactionFormResult.Valid).transaction.units, 1e-9)
        // Derived units overflow to Infinity.
        assertInvalid("Enter valid units.", parse(amountText = "1e308", navText = "1e-308", unitsText = ""))
    }

    @Test
    fun textSyncHelpersRejectNonFiniteNumbers() {
        assertNull(unitsTextFor("NaN", "50"))
        assertNull(unitsTextFor("1000", "NaN"))
        assertNull(unitsTextFor("1000", "Infinity"))
        assertNull(unitsTextFor("1e308", "1e-308"))
        assertNull(unitsTextFor("1000", Double.NaN))
        assertNull(unitsTextFor("1000", Double.POSITIVE_INFINITY))
        assertNull(amountTextFor("NaN", "50"))
        assertNull(amountTextFor("20", "NaN"))
        assertNull(amountTextFor("20", "Infinity"))
        assertNull(amountTextFor("1e308", "1e308"))
    }

    @Test
    fun dividendFormOnlyRequiresPositiveAmount() {
        val result = parse(
            txType = TxType.DIVIDEND,
            navText = "not-a-nav",
            amountText = "500",
            unitsText = "not-units"
        )

        assertTrue(result is TransactionFormResult.Valid)
        val tx = (result as TransactionFormResult.Valid).transaction
        assertEquals(TxType.DIVIDEND, tx.txType)
        assertEquals(500.0, tx.amount, 1e-9)
        assertEquals(0.0, tx.nav, 1e-9)
        assertEquals(0.0, tx.units, 1e-9)
    }

    @Test
    fun dividendFormRejectsInvalidAmount() {
        assertInvalid("Enter a valid amount.", parse(txType = TxType.DIVIDEND, amountText = ""))
        assertInvalid("Enter a valid amount.", parse(txType = TxType.DIVIDEND, amountText = "0"))
        assertInvalid("Enter a valid amount.", parse(txType = TxType.DIVIDEND, amountText = "-10"))
        assertInvalid("Enter a valid amount.", parse(txType = TxType.DIVIDEND, amountText = "NaN"))
        assertInvalid("Enter a valid amount.", parse(txType = TxType.DIVIDEND, amountText = "Infinity"))
    }

    @Test
    fun bonusFormOnlyRequiresPositiveUnits() {
        val result = parse(
            txType = TxType.BONUS,
            navText = "not-a-nav",
            amountText = "not-an-amount",
            unitsText = "25"
        )

        assertTrue(result is TransactionFormResult.Valid)
        val tx = (result as TransactionFormResult.Valid).transaction
        assertEquals(TxType.BONUS, tx.txType)
        assertEquals(0.0, tx.amount, 1e-9)
        assertEquals(0.0, tx.nav, 1e-9)
        assertEquals(25.0, tx.units, 1e-9)
    }

    @Test
    fun bonusFormRejectsInvalidUnits() {
        assertInvalid("Enter valid units.", parse(txType = TxType.BONUS, unitsText = ""))
        assertInvalid("Enter valid units.", parse(txType = TxType.BONUS, unitsText = "0"))
        assertInvalid("Enter valid units.", parse(txType = TxType.BONUS, unitsText = "-1"))
        assertInvalid("Enter valid units.", parse(txType = TxType.BONUS, unitsText = "NaN"))
        assertInvalid("Enter valid units.", parse(txType = TxType.BONUS, unitsText = "Infinity"))
    }

    @Test
    fun txTypeFromStoredMapsAllTypesAndReturnsNullForUnknown() {
        assertEquals(TxType.BUY, TxType.fromStored("BUY"))
        assertEquals(TxType.SELL, TxType.fromStored("sell"))
        assertEquals(TxType.DIVIDEND, TxType.fromStored("DIVIDEND"))
        assertEquals(TxType.BONUS, TxType.fromStored(" bonus "))
        assertEquals(null, TxType.fromStored(null))
        assertEquals(null, TxType.fromStored("UNKNOWN"))
        assertEquals(null, TxType.fromStored(""))
    }

    @Test
    fun switchingTypeResetsStaleFieldsPerType() {
        for (type in listOf(TxType.BUY, TxType.SELL)) {
            val reset = resetTransactionFieldsForType(type)
            assertEquals("10000", reset.amountText)
            assertEquals("", reset.navText)
            assertEquals("", reset.unitsText)
        }
        for (type in listOf(TxType.DIVIDEND, TxType.BONUS)) {
            val reset = resetTransactionFieldsForType(type)
            assertEquals("", reset.amountText)
            assertEquals("", reset.navText)
            assertEquals("", reset.unitsText)
        }
    }

    @Test
    fun futureDatesAreRejected() {
        val future = LocalDate.now().plusDays(1).toString()
        assertInvalid("Enter a date no later than today.", parse(dateText = future))
        assertInvalid("Enter a date no later than today.", parse(txType = TxType.DIVIDEND, dateText = future))
        assertInvalid("Enter a date no later than today.", parse(txType = TxType.BONUS, dateText = future))
    }

    @Test
    fun dividendOnGrowthPlanIsRejected() {
        val growth = scheme.copy(optionType = "Growth")
        val result = parse(scheme = growth, txType = TxType.DIVIDEND)

        assertTrue(result is TransactionFormResult.Invalid)
        assertTrue((result as TransactionFormResult.Invalid).message.contains("Growth"))
    }

    @Test
    fun bonusOnKnownNonBonusPlanIsRejectedButUnknownOptionIsAllowed() {
        for (optionType in listOf("Growth", "IDCW")) {
            val result = parse(scheme = scheme.copy(optionType = optionType), txType = TxType.BONUS, unitsText = "10")
            assertTrue("$optionType was $result", result is TransactionFormResult.Invalid)
        }
        // Unknown/Other option metadata: soft-allow (classifier may be wrong).
        assertTrue(parse(txType = TxType.BONUS, unitsText = "10") is TransactionFormResult.Valid)
        assertTrue(
            parse(scheme = scheme.copy(optionType = "Bonus"), txType = TxType.BONUS, unitsText = "10")
                is TransactionFormResult.Valid
        )
        assertTrue(
            parse(scheme = scheme.copy(optionType = "IDCW"), txType = TxType.DIVIDEND)
                is TransactionFormResult.Valid
        )
    }
}
