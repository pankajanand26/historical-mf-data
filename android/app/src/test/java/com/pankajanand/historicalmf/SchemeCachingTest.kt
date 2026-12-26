package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.domain.ReturnBasis
import com.pankajanand.historicalmf.domain.Scheme
import com.pankajanand.historicalmf.domain.SebiCategories
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Derived Scheme metadata (SEBI classification, short AMC, return basis) is cached eagerly
 * in body properties so repeated UI access does not recompute, while staying outside
 * data-class equality/copy: only primary constructor fields participate.
 */
class SchemeCachingTest {

    private fun scheme(
        amc: String = "HDFC Mutual Fund",
        category: String = "Open Ended Schemes ( Equity Scheme - Flexi Cap Fund )",
        optionType: String = "Growth"
    ) = Scheme(
        schemeCode = 1,
        schemeName = "Test Fund",
        amc = amc,
        category = category,
        optionType = optionType
    )

    @Test
    fun derivedMetadataIsCachedStablyPerInstance() {
        val s = scheme()

        // Body properties compute once per instance instead of on every access.
        assertSame(s.sebiInfo, s.sebiInfo)
        assertSame(s.returnBasis, s.returnBasis)
        assertEquals(s.shortAmc, s.shortAmc)

        // Cheap getters reflect the cached classification/normalization.
        assertEquals(SebiCategories.classify(s.category).group, s.sebiGroup)
        assertEquals(SebiCategories.classify(s.category).name, s.shortCategory)
        assertEquals("Flexi Cap Fund", s.shortCategory)
        assertEquals("HDFC", s.shortAmc)
        assertEquals(ReturnBasis.TOTAL_RETURN, s.returnBasis)
        assertTrue(s.supportsTotalReturnAnalytics)
    }

    @Test
    fun shortAmcFallsBackToOtherAmcForBlankRemainder() {
        // Only the exact "Mutual Fund" substring is stripped; the rest is kept as-is.
        assertEquals("HDFC  Ltd", scheme(amc = "HDFC Mutual Fund Ltd").shortAmc)
        assertEquals("Other AMC", scheme(amc = "   ").shortAmc)
        assertEquals("Other AMC", scheme(amc = "").shortAmc)
    }

    @Test
    fun copyRecomputesMetadataWhileOriginalStaysUnchanged() {
        val equity = scheme()
        val debt = equity.copy(category = "Open Ended Schemes ( Debt Scheme - Liquid Fund )")

        assertNotEquals(equity.sebiInfo, debt.sebiInfo)
        assertNotEquals(equity.sebiGroup, debt.sebiGroup)
        assertNotEquals(equity.shortCategory, debt.shortCategory)
        assertEquals("Liquid Fund", debt.shortCategory)
        // The original instance keeps its own cached classification.
        assertSame(equity.sebiInfo, equity.sebiInfo)
        assertEquals("Flexi Cap Fund", equity.shortCategory)

        val rebranded = equity.copy(amc = "ICICI Mutual Fund")
        assertEquals("ICICI", rebranded.shortAmc)
        assertEquals("HDFC", equity.shortAmc)
    }

    @Test
    fun copyOfOptionTypeUpdatesReturnBasisAndAnalyticsGate() {
        val growth = scheme(optionType = "Growth")
        assertEquals(ReturnBasis.TOTAL_RETURN, growth.returnBasis)
        assertTrue(growth.supportsTotalReturnAnalytics)

        val idcw = growth.copy(optionType = "IDCW")
        assertEquals(ReturnBasis.NAV_PRICE_RETURN, idcw.returnBasis)
        assertFalse(idcw.supportsTotalReturnAnalytics)

        val bonus = growth.copy(optionType = "Bonus")
        assertEquals(ReturnBasis.NAV_PRICE_RETURN, bonus.returnBasis)
        assertFalse(bonus.supportsTotalReturnAnalytics)

        // Original unchanged.
        assertEquals(ReturnBasis.TOTAL_RETURN, growth.returnBasis)
        assertTrue(growth.supportsTotalReturnAnalytics)
    }

    @Test
    fun copyOfUiFlagsPreservesCachedMetadataAndConstructorOnlyEquality() {
        val base = scheme().copy(latestNav = 100.0, prevNav = 99.0)
        val watched = base.copy(isWatchlisted = true)
        val compared = base.copy(isCompared = true)
        val renaved = base.copy(latestNav = 110.0)

        // Cached metadata follows the constructor args into every copy.
        assertEquals(base.sebiInfo, watched.sebiInfo)
        assertEquals(base.sebiInfo, compared.sebiInfo)
        assertEquals(base.sebiInfo, renaved.sebiInfo)
        assertEquals(listOf("HDFC"), listOf(watched, compared, renaved).map { it.shortAmc }.distinct())

        // Body properties stay out of equals/hashCode: only constructor fields matter.
        assertNotEquals(base, watched)
        assertNotEquals(base, compared)
        assertNotEquals(base, renaved)
        assertEquals(base, base.copy())
        assertEquals(base.hashCode(), base.copy().hashCode())
        val twin = scheme().copy(latestNav = 100.0, prevNav = 99.0)
        assertEquals(base, twin)
        assertEquals(base.hashCode(), twin.hashCode())
    }

    @Test
    fun dayChangeRemainsLiveOverConstructorValues() {
        val base = scheme().copy(latestNav = 110.0, prevNav = 100.0)

        assertEquals(10.0, base.dayChangePercent!!, 1e-9)
        assertEquals(10.0, base.dayChangeAbsolute!!, 1e-9)

        val updated = base.copy(latestNav = 121.0, prevNav = 110.0)
        assertEquals(10.0, updated.dayChangePercent!!, 1e-9)
        assertEquals(11.0, updated.dayChangeAbsolute!!, 1e-9)
    }
}
