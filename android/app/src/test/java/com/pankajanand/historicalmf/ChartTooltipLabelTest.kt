package com.pankajanand.historicalmf

import com.pankajanand.historicalmf.ui.components.chartPeriodReturnLabel
import org.junit.Assert.assertEquals
import org.junit.Test

class ChartTooltipLabelTest {

    @Test
    fun growthChartKeepsPeriodLabel() {
        assertEquals("Period +10.00%", chartPeriodReturnLabel(10.0, priceReturnOnly = false))
        assertEquals("Period -5.50%", chartPeriodReturnLabel(-5.5, priceReturnOnly = false))
    }

    @Test
    fun nonGrowthChartLabelsPeriodReturnAsNavPriceReturn() {
        assertEquals(
            "Period NAV price return +10.00%",
            chartPeriodReturnLabel(10.0, priceReturnOnly = true)
        )
        assertEquals(
            "Period NAV price return -5.50%",
            chartPeriodReturnLabel(-5.5, priceReturnOnly = true)
        )
    }
}
