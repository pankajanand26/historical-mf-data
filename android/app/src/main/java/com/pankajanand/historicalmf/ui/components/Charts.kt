package com.pankajanand.historicalmf.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pankajanand.historicalmf.domain.AllocationSlice
import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.NavPoint
import com.pankajanand.historicalmf.domain.SimulationPoint
import com.pankajanand.historicalmf.ui.theme.ChartSeriesColors
import com.pankajanand.historicalmf.ui.theme.gainColor
import com.pankajanand.historicalmf.ui.theme.lossColor
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val chartDateFmt = DateTimeFormatter.ofPattern("dd MMM yy")

/**
 * Interactive touch-scrubbable NAV history line + gradient area chart.
 */
@Composable
fun NavHistoryChart(
    points: List<NavPoint>,
    modifier: Modifier = Modifier,
    onScrub: ((NavPoint?) -> Unit)? = null
) {
    if (points.size < 2) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(210.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "Not enough NAV points for chart",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    val isPositive = points.last().nav >= points.first().nav
    val lineColor = if (isPositive) gainColor() else lossColor()
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    var selectedIndex by remember(points) { mutableStateOf<Int?>(null) }

    val minNav = remember(points) { points.minOf { it.nav } }
    val maxNav = remember(points) { points.maxOf { it.nav } }
    val navRange = (maxNav - minNav).let { if (it < 1e-6) 1.0 else it }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "High ${FinanceMath.formatNav(maxNav)}",
                style = MaterialTheme.typography.labelSmall,
                color = labelColor
            )
            Text(
                "Low ${FinanceMath.formatNav(minNav)}",
                style = MaterialTheme.typography.labelSmall,
                color = labelColor
            )
        }
        Spacer(Modifier.height(4.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(200.dp)
                .pointerInput(points) {
                    detectTapGestures(
                        onPress = { offset ->
                            val idx = ((offset.x / size.width) * (points.size - 1))
                                .roundToInt()
                                .coerceIn(0, points.lastIndex)
                            selectedIndex = idx
                            onScrub?.invoke(points[idx])
                            tryAwaitRelease()
                            selectedIndex = null
                            onScrub?.invoke(null)
                        }
                    )
                }
                .pointerInput(points) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            selectedIndex = null
                            onScrub?.invoke(null)
                        },
                        onDragCancel = {
                            selectedIndex = null
                            onScrub?.invoke(null)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val idx = ((change.position.x / size.width) * (points.size - 1))
                                .roundToInt()
                                .coerceIn(0, points.lastIndex)
                            selectedIndex = idx
                            onScrub?.invoke(points[idx])
                        }
                    )
                }
        ) {
            val w = size.width
            val h = size.height
            val padTop = 10.dp.toPx()
            val padBottom = 10.dp.toPx()
            val chartH = h - padTop - padBottom

            // Horizontal dashed reference lines
            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
            for (frac in listOf(0f, 0.5f, 1f)) {
                val y = padTop + chartH * frac
                drawLine(
                    color = gridColor,
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = dashEffect
                )
            }

            fun xFor(i: Int): Float = if (points.size == 1) 0f else (i.toFloat() / points.lastIndex) * w
            fun yFor(nav: Double): Float =
                padTop + chartH - (((nav - minNav) / navRange).toFloat() * chartH)

            val linePath = Path()
            val fillPath = Path()
            points.forEachIndexed { idx, p ->
                val x = xFor(idx)
                val y = yFor(p.nav)
                if (idx == 0) {
                    linePath.moveTo(x, y)
                    fillPath.moveTo(x, h)
                    fillPath.lineTo(x, y)
                } else {
                    linePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }
            fillPath.lineTo(w, h)
            fillPath.close()

            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(lineColor.copy(alpha = 0.28f), lineColor.copy(alpha = 0.01f)),
                    startY = padTop,
                    endY = h
                )
            )
            drawPath(
                path = linePath,
                color = lineColor,
                style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )

            // Crosshair and active point marker
            val activeIdx = selectedIndex
            if (activeIdx != null && activeIdx in points.indices) {
                val x = xFor(activeIdx)
                val y = yFor(points[activeIdx].nav)
                drawLine(
                    color = labelColor.copy(alpha = 0.6f),
                    start = Offset(x, 0f),
                    end = Offset(x, h),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = dashEffect
                )
                drawCircle(color = Color.White, radius = 6.dp.toPx(), center = Offset(x, y))
                drawCircle(color = lineColor, radius = 4.5.dp.toPx(), center = Offset(x, y))
            } else {
                // End dot
                val lastX = xFor(points.lastIndex)
                val lastY = yFor(points.last().nav)
                drawCircle(color = lineColor.copy(alpha = 0.22f), radius = 7.dp.toPx(), center = Offset(lastX, lastY))
                drawCircle(color = lineColor, radius = 3.5.dp.toPx(), center = Offset(lastX, lastY))
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                points.first().date.format(chartDateFmt),
                style = MaterialTheme.typography.labelSmall,
                color = labelColor
            )
            Text(
                points[points.size / 2].date.format(chartDateFmt),
                style = MaterialTheme.typography.labelSmall,
                color = labelColor
            )
            Text(
                points.last().date.format(chartDateFmt),
                style = MaterialTheme.typography.labelSmall,
                color = labelColor
            )
        }
    }
}

/**
 * Multi-line normalized (Base = 100) comparison chart for 2..4 mutual funds.
 */
@Composable
fun NormalizedCompareChart(
    seriesList: List<Pair<String, List<Pair<LocalDate, Double>>>>,
    modifier: Modifier = Modifier
) {
    val nonEmpty = seriesList.filter { it.second.size >= 2 }
    if (nonEmpty.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(210.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "Add funds with historical NAVs to compare",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    val minDate = nonEmpty.minOf { it.second.first().first }.toEpochDay().toDouble()
    val maxDate = nonEmpty.maxOf { it.second.last().first }.toEpochDay().toDouble()
    val dateSpan = (maxDate - minDate).let { if (it < 1.0) 1.0 else it }

    val minVal = nonEmpty.minOf { s -> s.second.minOf { it.second } }
    val maxVal = nonEmpty.maxOf { s -> s.second.maxOf { it.second } }
    val valSpan = (maxVal - minVal).let { if (it < 1e-6) 1.0 else it }

    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                String.format("Max %.0f", maxVal),
                style = MaterialTheme.typography.labelSmall,
                color = labelColor
            )
            Text(
                "Indexed to Base 100",
                style = MaterialTheme.typography.labelSmall,
                color = labelColor
            )
            Text(
                String.format("Min %.0f", minVal),
                style = MaterialTheme.typography.labelSmall,
                color = labelColor
            )
        }
        Spacer(Modifier.height(6.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
        ) {
            val w = size.width
            val h = size.height
            val padTop = 8.dp.toPx()
            val padBottom = 8.dp.toPx()
            val chartH = h - padTop - padBottom
            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)

            for (frac in listOf(0f, 0.5f, 1f)) {
                val y = padTop + chartH * frac
                drawLine(
                    color = gridColor,
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = dashEffect
                )
            }

            // Base 100 line
            if (100.0 in minVal..maxVal) {
                val baseY = padTop + chartH - (((100.0 - minVal) / valSpan).toFloat() * chartH)
                drawLine(
                    color = labelColor.copy(alpha = 0.5f),
                    start = Offset(0f, baseY),
                    end = Offset(w, baseY),
                    strokeWidth = 1.2.dp.toPx()
                )
            }

            nonEmpty.forEachIndexed { idx, (_, pts) ->
                val color = ChartSeriesColors[idx % ChartSeriesColors.size]
                val path = Path()
                pts.forEachIndexed { i, (d, v) ->
                    val x = (((d.toEpochDay().toDouble() - minDate) / dateSpan).toFloat()) * w
                    val y = padTop + chartH - (((v - minVal) / valSpan).toFloat() * chartH)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(
                    path = path,
                    color = color,
                    style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            nonEmpty.forEachIndexed { idx, (name, pts) ->
                val color = ChartSeriesColors[idx % ChartSeriesColors.size]
                val endVal = pts.last().second
                val pct = endVal - 100.0
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(color)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        name,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        String.format("%.1f (%s)", endVal, FinanceMath.formatPercent(pct)),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (pct >= 0) gainColor() else lossColor()
                    )
                }
            }
        }
    }
}

/**
 * Dual-line Invested vs Portfolio Value chart for SIP & Lumpsum calculators.
 */
@Composable
fun InvestedVsValueChart(
    series: List<SimulationPoint>,
    modifier: Modifier = Modifier
) {
    if (series.size < 2) return

    val valueColor = gainColor()
    val investedColor = MaterialTheme.colorScheme.tertiary
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    val maxVal = remember(series) { series.maxOf { maxOf(it.invested, it.value) }.coerceAtLeast(1.0) }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(valueColor))
                Spacer(Modifier.width(4.dp))
                Text("Value", style = MaterialTheme.typography.labelSmall, color = labelColor)
                Spacer(Modifier.width(12.dp))
                Box(Modifier.size(8.dp).clip(CircleShape).background(investedColor))
                Spacer(Modifier.width(4.dp))
                Text("Invested", style = MaterialTheme.typography.labelSmall, color = labelColor)
            }
            Text(
                "Peak ${FinanceMath.formatInr(maxVal)}",
                style = MaterialTheme.typography.labelSmall,
                color = labelColor
            )
        }
        Spacer(Modifier.height(6.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(180.dp)
        ) {
            val w = size.width
            val h = size.height
            val padTop = 8.dp.toPx()
            val padBottom = 8.dp.toPx()
            val chartH = h - padTop - padBottom
            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)

            for (frac in listOf(0f, 0.5f, 1f)) {
                val y = padTop + chartH * frac
                drawLine(
                    color = gridColor,
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = dashEffect
                )
            }

            fun xFor(i: Int) = (i.toFloat() / series.lastIndex) * w
            fun yFor(v: Double) = padTop + chartH - ((v / maxVal).toFloat() * chartH)

            val valuePath = Path()
            val valueFill = Path()
            val invPath = Path()

            series.forEachIndexed { i, p ->
                val x = xFor(i)
                val yV = yFor(p.value)
                val yI = yFor(p.invested)
                if (i == 0) {
                    valuePath.moveTo(x, yV)
                    valueFill.moveTo(x, h)
                    valueFill.lineTo(x, yV)
                    invPath.moveTo(x, yI)
                } else {
                    valuePath.lineTo(x, yV)
                    valueFill.lineTo(x, yV)
                    invPath.lineTo(x, yI)
                }
            }
            valueFill.lineTo(w, h)
            valueFill.close()

            drawPath(
                path = valueFill,
                brush = Brush.verticalGradient(
                    colors = listOf(valueColor.copy(alpha = 0.25f), valueColor.copy(alpha = 0.01f)),
                    startY = padTop,
                    endY = h
                )
            )
            drawPath(
                path = valuePath,
                color = valueColor,
                style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            drawPath(
                path = invPath,
                color = investedColor,
                style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f))
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(series.first().date.format(chartDateFmt), style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text(series.last().date.format(chartDateFmt), style = MaterialTheme.typography.labelSmall, color = labelColor)
        }
    }
}

@Composable
fun AllocationBreakdownCard(
    slices: List<AllocationSlice>,
    modifier: Modifier = Modifier
) {
    if (slices.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Stacked horizontal bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp))
        ) {
            slices.take(6).forEachIndexed { idx, s ->
                val color = ChartSeriesColors[idx % ChartSeriesColors.size]
                if (s.percent > 0.5) {
                    Box(
                        modifier = Modifier
                            .weight(s.percent.toFloat())
                            .height(10.dp)
                            .background(color)
                    )
                }
            }
        }
        slices.take(6).forEachIndexed { idx, s ->
            val color = ChartSeriesColors[idx % ChartSeriesColors.size]
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(color))
                Spacer(Modifier.width(8.dp))
                Text(
                    s.label,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "${String.format("%.1f%%", s.percent)} · ${FinanceMath.formatInr(s.value)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
