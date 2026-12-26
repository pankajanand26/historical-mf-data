package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.domain.FreefincalCaptureResult
import com.pankajanand.historicalmf.domain.PeriodReturn
import com.pankajanand.historicalmf.ui.screens.CAGR_BASIS_NOTE
import com.pankajanand.historicalmf.ui.screens.CaptureMeta
import com.pankajanand.historicalmf.ui.screens.PARTIAL_PERIOD_BADGE
import com.pankajanand.historicalmf.ui.screens.PERIOD_BASIS_NOTE
import com.pankajanand.historicalmf.ui.screens.PERIOD_DRIFT_DISCLOSURE_DAYS
import com.pankajanand.historicalmf.ui.screens.PERIOD_PARTIAL_BADGE
import com.pankajanand.historicalmf.ui.screens.PeriodDisplayState
import com.pankajanand.historicalmf.ui.screens.PeriodUiText
import com.pankajanand.historicalmf.ui.screens.XIRR_BASIS_NOTE
import com.pankajanand.historicalmf.ui.screens.XIRR_CAGR_BASIS_NOTE
import com.pankajanand.historicalmf.ui.screens.annualizationBasisNote
import com.pankajanand.historicalmf.ui.screens.captureMetaOf
import com.pankajanand.historicalmf.ui.screens.capturePeriodUiText
import com.pankajanand.historicalmf.ui.screens.captureSharedWindowUiText
import com.pankajanand.historicalmf.ui.screens.captureWindowCellUiText
import com.pankajanand.historicalmf.ui.screens.formatCompactMonthYearRange
import com.pankajanand.historicalmf.ui.screens.formatCoverage
import com.pankajanand.historicalmf.ui.screens.formatCoverageSpoken
import com.pankajanand.historicalmf.ui.screens.formatPeriodDate
import com.pankajanand.historicalmf.ui.screens.formatSpokenDate
import com.pankajanand.historicalmf.ui.screens.insufficientCommonHistoryAccessibilityText
import com.pankajanand.historicalmf.ui.screens.insufficientCommonHistoryCaption
import com.pankajanand.historicalmf.ui.screens.mergeCaptureMeta
import com.pankajanand.historicalmf.ui.screens.mergePeriodMeta
import com.pankajanand.historicalmf.ui.screens.overlapWindowSuffix
import com.pankajanand.historicalmf.ui.screens.periodAccessibilityText
import com.pankajanand.historicalmf.ui.screens.periodDetailCaption
import com.pankajanand.historicalmf.ui.screens.periodDisplayState
import com.pankajanand.historicalmf.ui.screens.periodMetaOf
import com.pankajanand.historicalmf.ui.screens.periodRequestedCaption
import com.pankajanand.historicalmf.ui.screens.periodTileCaption
import com.pankajanand.historicalmf.ui.screens.rangeWindowCaption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PeriodUiPolicyTest {

    @Test
    fun constantsArePinned() {
        assertEquals("Partial period", PARTIAL_PERIOD_BADGE)
        assertEquals(PARTIAL_PERIOD_BADGE, PERIOD_PARTIAL_BADGE)
        assertEquals(
            "Baseline = starting NAV's offset from the calendar target; ±7 days or less is normal market/holiday drift.",
            PERIOD_BASIS_NOTE
        )
        assertEquals("XIRR and CAGR use actual days ÷ 365 (Excel convention).", XIRR_CAGR_BASIS_NOTE)
        assertEquals("CAGR uses actual days ÷ 365 (Excel convention).", CAGR_BASIS_NOTE)
        assertEquals("XIRR uses actual days ÷ 365 (Excel convention).", XIRR_BASIS_NOTE)
        assertEquals(7L, PERIOD_DRIFT_DISCLOSURE_DAYS)
        assertEquals(XIRR_BASIS_NOTE, annualizationBasisNote(isSip = true))
        assertEquals(CAGR_BASIS_NOTE, annualizationBasisNote(isSip = false))
    }

    @Test
    fun dateAndCoverageFormattingVectors() {
        assertEquals("12 Mar 2021", formatPeriodDate(LocalDate.of(2021, 3, 12)))
        assertEquals("12 March 2021", formatSpokenDate(LocalDate.of(2021, 3, 12)))
        assertEquals("Mar 2021 → Mar 2026", formatCompactMonthYearRange(LocalDate.of(2021, 3, 12), LocalDate.of(2026, 3, 12)))
        assertEquals("—", formatCompactMonthYearRange(null, LocalDate.of(2026, 3, 12)))
        assertEquals("—", formatCompactMonthYearRange(LocalDate.of(2021, 3, 12), null))

        assertEquals("3.2Y", formatCoverage(1168L))
        assertEquals("2.9Y", formatCoverage(1065L))
        assertEquals("1.0Y", formatCoverage(365L))
        assertEquals("1 mo", formatCoverage(30L))
        assertEquals("2 mo", formatCoverage(46L))
        assertEquals("29d", formatCoverage(29L))

        assertEquals("3.2 years", formatCoverageSpoken(1168L))
        assertEquals("1.0 year", formatCoverageSpoken(365L))
        assertEquals("4 months", formatCoverageSpoken(122L))
        assertEquals("1 month", formatCoverageSpoken(30L))
        assertEquals("12 days", formatCoverageSpoken(12L))
        assertEquals("1 day", formatCoverageSpoken(1L))
    }

    @Test
    fun maxTrailingWindowsAreAlwaysCompleteAndCaptionFree() {
        val maxWithFalseFlag = periodMetaOf(
            LocalDate.of(2021, 1, 1), LocalDate.of(2026, 1, 1), 1826L,
            isCompletePeriod = false, requestedLabel = "MAX", requestedMonths = null
        )!!
        assertTrue(maxWithFalseFlag.isCompletePeriod!!)
        assertEquals(PeriodDisplayState.COMPLETE, periodDisplayState(maxWithFalseFlag))
        assertNull(periodTileCaption(maxWithFalseFlag, "MAX", null))
        assertNull(periodDetailCaption(maxWithFalseFlag, "MAX", null))

        // MAX via the label alone (case-insensitive); days fall back to the date span.
        val maxByLabel = periodMetaOf(
            LocalDate.of(2021, 1, 1), LocalDate.of(2026, 1, 1), null,
            isCompletePeriod = false, requestedLabel = "max", requestedMonths = null
        )!!
        assertEquals(1826L, maxByLabel.days!!)
        assertTrue(maxByLabel.isCompletePeriod!!)

        // An unknown/absent window is treated as MAX-like and never partial or drifting.
        val maxUnknownWindow = periodMetaOf(LocalDate.of(2021, 1, 1), LocalDate.of(2026, 1, 1), 1826L, false, null, null)!!
        assertEquals(PeriodDisplayState.COMPLETE, periodDisplayState(maxUnknownWindow))
    }

    @Test
    fun lateActualStartIsPartialWithSinceCaptions() {
        val meta = periodMetaOf(LocalDate.of(2022, 2, 1), LocalDate.of(2025, 1, 1), 1065L, null, "3Y", 36L)!!
        assertEquals(false, meta.isCompletePeriod)
        assertEquals(PeriodDisplayState.PARTIAL, periodDisplayState(meta))
        assertEquals("2.9Y of 3Y", periodTileCaption(meta, "3Y", 36L))
        assertEquals("Since 01 Feb 2022 · 2.9Y of 3Y requested", periodDetailCaption(meta, "3Y", 36L))
        val a11y = periodAccessibilityText("3Y", "+10.00%", meta, "3Y", 36L)
        assertEquals("3Y: +10.00%. Since 01 Feb 2022 · 2.9Y of 3Y requested.", a11y)
        assertTrue(a11y.contains("Since"))
        assertFalse(a11y.contains("Baseline"))
        assertFalse(a11y.contains("late"))
    }

    @Test
    fun partialTakesPrecedenceOverBaselineDrift() {
        // Explicitly incomplete window with an early baseline: PARTIAL wins.
        val contradictory = periodMetaOf(LocalDate.of(2021, 12, 20), LocalDate.of(2023, 1, 1), null, false, "1Y", 12L)!!
        assertEquals(PeriodDisplayState.PARTIAL, periodDisplayState(contradictory))
        assertEquals("1.0Y of 1Y", periodTileCaption(contradictory, "1Y", 12L))
    }

    @Test
    fun earlyBaselineDriftCaptions() {
        val meta = periodMetaOf(LocalDate.of(2021, 12, 20), LocalDate.of(2023, 1, 1), null, null, "1Y", 12L)!!
        assertEquals(PeriodDisplayState.BASELINE_DRIFT, periodDisplayState(meta))
        assertEquals("Baseline 12d early", periodTileCaption(meta, "1Y", 12L))
        assertEquals("(baseline 12d early)", periodDetailCaption(meta, "1Y", 12L))
        assertEquals("Baseline 12d early", periodRequestedCaption(meta, "1Y", 12L))
        assertEquals("1Y: +5.00% (baseline 12d early)", periodAccessibilityText("1Y", "+5.00%", meta, "1Y", 12L))
    }

    @Test
    fun contradictoryLateButExplicitlyCompleteHasNoCaptions() {
        // No late branch anywhere: an explicitly complete window stays COMPLETE.
        val meta = periodMetaOf(LocalDate.of(2022, 2, 1), LocalDate.of(2025, 1, 1), 1065L, true, "3Y", 36L)!!
        assertEquals(PeriodDisplayState.COMPLETE, periodDisplayState(meta))
        assertNull(periodTileCaption(meta, "3Y", 36L))
        assertNull(periodDetailCaption(meta, "3Y", 36L))
        assertNull(periodRequestedCaption(meta, "3Y", 36L))
    }

    @Test
    fun partialWithoutDatesStillShowsCoverageCaptions() {
        val meta = periodMetaOf(null, null, 1020L, false, "3Y", 36L)!!
        assertEquals(PeriodDisplayState.PARTIAL, periodDisplayState(meta))
        assertEquals("2.8Y of 3Y", periodTileCaption(meta, "3Y", 36L))
        assertEquals("2.8Y of 3Y requested", periodDetailCaption(meta, "3Y", 36L))
        assertEquals("2.8Y of 3Y requested", periodRequestedCaption(meta, "3Y", 36L))
        assertEquals(
            "3Y CAGR: +8.00%. 2.8Y of 3Y requested.",
            periodAccessibilityText("3Y CAGR", "+8.00%", meta, "3Y", 36L)
        )
    }

    @Test
    fun nullOrDegenerateMetaIsMissingAndCaptionFree() {
        assertNull(periodMetaOf())
        assertEquals(PeriodDisplayState.MISSING, periodDisplayState(null))
        assertNull(periodTileCaption(null, "1Y", 12L))
        assertNull(periodDetailCaption(null, "1Y", 12L))
        assertNull(periodRequestedCaption(null, "1Y", 12L))
        assertEquals("1Y: +5.00%", periodAccessibilityText("1Y", "+5.00%", null, "1Y", 12L))
        // Zero/negative days never describe a real window.
        assertEquals(PeriodDisplayState.MISSING, periodDisplayState(periodMetaOf(null, null, 0L, false, "1Y", 12L)))
    }

    @Test
    fun driftThresholdIsSevenDays() {
        val sevenDaysEarly = periodMetaOf(LocalDate.of(2022, 12, 25), LocalDate.of(2024, 1, 1), null, null, "1Y", 12L)!!
        assertEquals(PeriodDisplayState.COMPLETE, periodDisplayState(sevenDaysEarly))
        assertNull(periodTileCaption(sevenDaysEarly, "1Y", 12L))

        val eightDaysEarly = periodMetaOf(LocalDate.of(2022, 12, 24), LocalDate.of(2024, 1, 1), null, null, "1Y", 12L)!!
        assertEquals(PeriodDisplayState.BASELINE_DRIFT, periodDisplayState(eightDaysEarly))
        assertEquals("Baseline 8d early", periodTileCaption(eightDaysEarly, "1Y", 12L))
    }

    @Test
    fun labelDerivesRequestedMonthsAndDaysFallback() {
        val meta = periodMetaOf(
            startDate = LocalDate.of(2022, 1, 1),
            endDate = LocalDate.of(2025, 1, 1),
            requestedLabel = "3Y"
        )!!
        assertEquals(36L, meta.requestedMonths!!)
        assertEquals(1096L, meta.days!!)
        assertTrue(meta.isCompletePeriod!!)
        assertEquals(PeriodDisplayState.COMPLETE, periodDisplayState(meta))
    }

    @Test
    fun periodMetaOfAdaptsPeriodReturn() {
        val period = PeriodReturn(
            startDate = LocalDate.of(2022, 2, 1),
            endDate = LocalDate.of(2025, 1, 1),
            days = 1065L,
            startNav = 100.0,
            endNav = 110.0,
            absoluteReturnPercent = 10.0,
            cagrPercent = 3.2,
            returnPercent = 3.2,
            isAnnualized = true,
            requestedStartDate = LocalDate.of(2022, 1, 1),
            requestedEndDate = LocalDate.of(2025, 1, 1),
            isCompletePeriod = false
        )
        val meta = periodMetaOf(period, "3Y", 36L)!!
        assertEquals(LocalDate.of(2022, 2, 1), meta.startDate)
        assertEquals(LocalDate.of(2025, 1, 1), meta.endDate)
        assertEquals(1065L, meta.days)
        assertEquals(PeriodDisplayState.PARTIAL, periodDisplayState(meta))
        assertEquals("2.9Y of 3Y", periodTileCaption(meta, "3Y", 36L))
    }

    @Test
    fun mergePeriodMetaChoosesWorstWindowDefensively() {
        assertNull(mergePeriodMeta(listOf(null, null)))

        val complete = periodMetaOf(LocalDate.of(2022, 1, 1), LocalDate.of(2025, 1, 1), 1096L, true, "3Y", 36L)!!
        val drift = periodMetaOf(LocalDate.of(2021, 12, 20), LocalDate.of(2023, 1, 1), null, null, "1Y", 12L)!!
        val partial = periodMetaOf(LocalDate.of(2022, 2, 1), LocalDate.of(2025, 1, 1), 1065L, false, "3Y", 36L)!!

        // PARTIAL beats BASELINE_DRIFT beats COMPLETE.
        assertEquals(partial, mergePeriodMeta(listOf(complete, drift, partial)))
        assertEquals(drift, mergePeriodMeta(listOf(complete, drift, null)))

        // Among partials the smallest actual window wins; the latest start breaks ties.
        val otherPartial = periodMetaOf(LocalDate.of(2022, 6, 1), LocalDate.of(2025, 4, 1), 1065L, false, "3Y", 36L)!!
        assertEquals(otherPartial.startDate, mergePeriodMeta(listOf(partial, otherPartial))!!.startDate)
        val shorterPartial = periodMetaOf(LocalDate.of(2023, 6, 1), LocalDate.of(2025, 1, 1), 945L, false, "3Y", 36L)!!
        assertEquals(945L, mergePeriodMeta(listOf(partial, shorterPartial))!!.days)

        // Among drifts the largest early drift wins.
        val biggerDrift = periodMetaOf(LocalDate.of(2021, 12, 12), LocalDate.of(2023, 1, 1), null, null, "1Y", 12L)!!
        assertEquals(biggerDrift, mergePeriodMeta(listOf(drift, biggerDrift)))
    }

    @Test
    fun insufficientCommonHistoryTexts() {
        assertEquals("Insufficient common history", insufficientCommonHistoryCaption())
        assertEquals("1Y Gap: insufficient common history", insufficientCommonHistoryAccessibilityText("1Y Gap"))
    }

    @Test
    fun rangeWindowAndOverlapSuffixDiscloseClampedWindows() {
        val first = LocalDate.of(2022, 3, 1)
        val last = LocalDate.of(2025, 1, 1)
        assertEquals(
            "Actual window 01 Mar 2022 → 01 Jan 2025 · 2.8Y of 3Y selected",
            rangeWindowCaption(first, last, "3Y", 36L)
        )
        assertNull(rangeWindowCaption(LocalDate.of(2022, 1, 3), last, "3Y", 36L))
        assertNull(rangeWindowCaption(first, last, "MAX", null))
        assertNull(rangeWindowCaption(null, last, "3Y", 36L))
        assertNull(rangeWindowCaption(first, null, "3Y", 36L))

        assertEquals(" · 2.8Y of 3Y selected", overlapWindowSuffix(first, last, "3Y", 36L))
        assertEquals("", overlapWindowSuffix(LocalDate.of(2022, 1, 3), last, "3Y", 36L))
        assertEquals("", overlapWindowSuffix(first, last, "MAX", null))
    }

    @Test
    fun capturePeriodUiTextVectors() {
        assertEquals(PeriodUiText(), capturePeriodUiText(null))
        assertEquals(PeriodUiText(), capturePeriodUiText(CaptureMeta(12, 12, true)))
        assertEquals(PeriodUiText(), capturePeriodUiText(CaptureMeta(null, 4, true)))

        val finitePartial = capturePeriodUiText(CaptureMeta(12, 11, false))
        assertEquals(PARTIAL_PERIOD_BADGE, finitePartial.badge)
        assertEquals("11 of 12 monthly returns · 1 missing monthly period", finitePartial.caption)
        assertEquals("Partial period: 11 of 12 monthly returns, 1 missing monthly period", finitePartial.accessibilityText)

        assertEquals(
            "10 of 12 monthly returns · 2 missing monthly periods",
            capturePeriodUiText(CaptureMeta(12, 10, false)).caption
        )

        val maxPartial = capturePeriodUiText(CaptureMeta(null, 2, false))
        assertEquals(PARTIAL_PERIOD_BADGE, maxPartial.badge)
        assertEquals("2 monthly returns · missing monthly periods", maxPartial.caption)
        assertEquals("Partial period: MAX with 2 monthly returns, missing monthly periods", maxPartial.accessibilityText)
        assertFalse(maxPartial.caption!!.contains("of MAX"))
        assertFalse(maxPartial.caption!!.contains("null"))
        assertFalse(maxPartial.caption!!.contains("requested"))

        val maxPartialNoActual = capturePeriodUiText(CaptureMeta(null, null, false))
        assertEquals("missing monthly periods", maxPartialNoActual.caption)
        assertEquals("Partial period: MAX with missing monthly periods", maxPartialNoActual.accessibilityText)

        // A finite partial with unknown actual months degrades gracefully.
        assertEquals("missing monthly periods", capturePeriodUiText(CaptureMeta(12, null, false)).caption)
    }

    @Test
    fun mergeCaptureMetaCombinesDefensively() {
        assertNull(mergeCaptureMeta(emptyList()))
        assertNull(mergeCaptureMeta(listOf(null, null)))

        // Shared requested months are retained; any disagreement drops to null.
        assertEquals(
            CaptureMeta(12, 11, false),
            mergeCaptureMeta(listOf(CaptureMeta(12, 11, false), CaptureMeta(12, 12, true)))
        )
        assertNull(mergeCaptureMeta(listOf(CaptureMeta(12, 11, false), CaptureMeta(36, 30, true)))!!.requestedMonths)
        assertNull(mergeCaptureMeta(listOf(CaptureMeta(12, 11, false), CaptureMeta(null, 2, false)))!!.requestedMonths)

        // Actual months take the minimum; completeness is the AND of all entries.
        val minActual = mergeCaptureMeta(listOf(CaptureMeta(12, 12, true), CaptureMeta(12, 11, true)))!!
        assertEquals(11, minActual.actualMonths!!)
        assertTrue(minActual.isCompletePeriod)
        assertFalse(mergeCaptureMeta(listOf(CaptureMeta(12, 12, true), CaptureMeta(12, 11, false)))!!.isCompletePeriod)
        assertEquals(null, mergeCaptureMeta(listOf(CaptureMeta(null, null, false), CaptureMeta(null, null, false)))!!.actualMonths)
    }

    @Test
    fun captureSharedWindowUiTextVectors() {
        // No captures at all -> nothing to share.
        assertEquals(PeriodUiText(), captureSharedWindowUiText(null, 0, 0, actualMonthsVary = false))

        // Complete finite window: plain shared caption, no badge, no a11y.
        val complete = captureSharedWindowUiText(CaptureMeta(60, 60, true), 0, 2, actualMonthsVary = false)
        assertEquals("Shared window: 60 of 60 monthly returns", complete.caption)
        assertNull(complete.badge)
        assertNull(complete.accessibilityText)

        // A shared date range swaps the prefix to "Capture window:".
        val dated = captureSharedWindowUiText(CaptureMeta(60, 60, true), 0, 2, false, "Mar 2021 → Mar 2026")
        assertEquals("Capture window: Mar 2021 → Mar 2026 · 60 of 60 monthly returns", dated.caption)

        // Partial MAX with one of two funds partial.
        val partialMax = captureSharedWindowUiText(CaptureMeta(null, 2, false), 1, 2, actualMonthsVary = false)
        assertEquals(PARTIAL_PERIOD_BADGE, partialMax.badge)
        assertEquals(
            "Shared window: MAX · 2 monthly returns · missing monthly periods · 1 of 2 funds partial",
            partialMax.caption
        )
        assertEquals(
            "Partial period: MAX · 2 monthly returns · missing monthly periods · 1 of 2 funds partial",
            partialMax.accessibilityText
        )

        // Finite partial minority keeps the per-fund counts visible.
        val finitePartial = captureSharedWindowUiText(CaptureMeta(12, 11, false), 1, 2, actualMonthsVary = false)
        assertEquals(
            "Shared window: 11 of 12 monthly returns · 1 missing monthly period · 1 of 2 funds partial",
            finitePartial.caption
        )
        assertEquals(PARTIAL_PERIOD_BADGE, finitePartial.badge)

        // Varying coverage when no fund is a minority partial.
        val varying = captureSharedWindowUiText(CaptureMeta(12, 12, true), 0, 2, actualMonthsVary = true)
        assertEquals("Shared window: 12 of 12 monthly returns · coverage varies by fund", varying.caption)

        // All funds partial: no "N of M funds partial" suffix; falls through to variance.
        val allPartial = captureSharedWindowUiText(CaptureMeta(null, 2, false), 2, 2, actualMonthsVary = false)
        assertEquals("Shared window: MAX · 2 monthly returns · missing monthly periods", allPartial.caption)
    }

    @Test
    fun captureWindowCellUiTextVectors() {
        assertEquals("—", captureWindowCellUiText(null).caption)
        assertEquals("12 of 12 mo", captureWindowCellUiText(CaptureMeta(12, 12, true)).caption)
        assertEquals("4 mo", captureWindowCellUiText(CaptureMeta(null, 4, true)).caption)

        val partialFinite = captureWindowCellUiText(CaptureMeta(12, 11, false))
        assertEquals("Partial · 11 of 12 mo · 1 missing", partialFinite.caption)
        assertEquals("Partial period: 11 of 12 monthly returns, 1 missing monthly period", partialFinite.accessibilityText)
        assertEquals("Partial · 10 of 12 mo · 2 missing", captureWindowCellUiText(CaptureMeta(12, 10, false)).caption)
        assertEquals("Partial · 12 of 12 mo · missing periods", captureWindowCellUiText(CaptureMeta(12, 12, false)).caption)
        assertEquals("Partial · missing periods", captureWindowCellUiText(CaptureMeta(12, null, false)).caption)
        assertEquals("Partial · 2 mo · missing periods", captureWindowCellUiText(CaptureMeta(null, 2, false)).caption)
        assertEquals("Partial · missing periods", captureWindowCellUiText(CaptureMeta(null, null, false)).caption)
    }

    @Test
    fun captureWindowCellUiTextIncludesActualDateRangeWhenPresent() {
        val start = LocalDate.of(2021, 3, 12)
        val end = LocalDate.of(2026, 3, 12)

        // Distinct date windows with equal counts must produce distinct cells — counts
        // alone cannot distinguish them.
        val cellA = captureWindowCellUiText(CaptureMeta(12, 12, true), start, end)
        val cellB = captureWindowCellUiText(
            CaptureMeta(12, 12, true),
            LocalDate.of(2022, 3, 12),
            LocalDate.of(2025, 3, 12)
        )
        assertEquals("Mar 2021 → Mar 2026 · 12 of 12 mo", cellA.caption)
        assertEquals("Mar 2022 → Mar 2025 · 12 of 12 mo", cellB.caption)
        assertNotEquals(cellA.caption, cellB.caption)

        // Complete MAX with dates.
        assertEquals(
            "Mar 2021 → Mar 2026 · 60 mo",
            captureWindowCellUiText(CaptureMeta(null, 60, true), start, end).caption
        )

        // Partial finite with dates; the spoken form stays the capture-period text.
        val partialFinite = captureWindowCellUiText(CaptureMeta(12, 11, false), start, end)
        assertEquals("Mar 2021 → Mar 2026 · Partial · 11 of 12 mo · 1 missing", partialFinite.caption)
        assertEquals(
            "Partial period: 11 of 12 monthly returns, 1 missing monthly period",
            partialFinite.accessibilityText
        )

        // Partial MAX and unknown-actual partials with dates.
        assertEquals(
            "Mar 2021 → Mar 2026 · Partial · 2 mo · missing periods",
            captureWindowCellUiText(CaptureMeta(null, 2, false), start, end).caption
        )
        assertEquals(
            "Mar 2021 → Mar 2026 · Partial · missing periods",
            captureWindowCellUiText(CaptureMeta(null, null, false), start, end).caption
        )

        // Missing capture stays "—" even when a date pair is supplied, and no-dates
        // calls keep the existing count-only strings.
        assertEquals("—", captureWindowCellUiText(null, start, end).caption)
        assertEquals("12 of 12 mo", captureWindowCellUiText(CaptureMeta(12, 12, true)).caption)
        assertEquals("Partial · 2 mo · missing periods", captureWindowCellUiText(CaptureMeta(null, 2, false)).caption)
    }

    @Test
    fun captureMetaOfAdaptsDomainResult() {
        val result = FreefincalCaptureResult(
            fundCode = 1,
            fundName = "F",
            benchmarkCode = 2,
            benchmarkName = "B",
            periodLabel = "1Y",
            startDate = LocalDate.of(2024, 2, 29),
            endDate = LocalDate.of(2025, 2, 28),
            totalMonths = 12,
            upMonths = 6,
            downMonths = 6,
            fundUpsideCagrPct = null,
            benchUpsideCagrPct = null,
            upsideCaptureRatioPct = null,
            fundDownsideCagrPct = null,
            benchDownsideCagrPct = null,
            downsideCaptureRatioPct = null,
            captureRatio = null,
            fundUlcerIndex = null,
            benchUlcerIndex = null,
            requestedMonths = 12L,
            days = 365L,
            isCompletePeriod = false
        )
        assertEquals(CaptureMeta(12, 12, false), captureMetaOf(result))
    }
}
