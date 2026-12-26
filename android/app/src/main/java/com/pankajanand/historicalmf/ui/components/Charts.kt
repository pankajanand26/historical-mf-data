package com.pankajanand.historicalmf.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pankajanand.historicalmf.domain.AllocationSlice
import com.pankajanand.historicalmf.domain.FinanceMath
import com.pankajanand.historicalmf.domain.NavPoint
import com.pankajanand.historicalmf.domain.SimulationPoint
import com.pankajanand.historicalmf.domain.cleanDrawdownPoints
import com.pankajanand.historicalmf.domain.cleanSimulationPoints
import com.pankajanand.historicalmf.domain.dedupeLastWinsSortedBy
import com.pankajanand.historicalmf.ui.theme.chartSeriesColors
import com.pankajanand.historicalmf.ui.theme.gainColor
import com.pankajanand.historicalmf.ui.theme.lossColor
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private val chartDateFmt = DateTimeFormatter.ofPattern("dd MMM yy")

/**
 * Tooltip label for the change from the visible range start to the scrubbed NAV point.
 * Non-Growth plans label it as a NAV price return because AMFI history omits distributions/bonus units.
 */
internal fun chartPeriodReturnLabel(percent: Double, priceReturnOnly: Boolean): String =
    if (priceReturnOnly) {
        "Period NAV price return ${FinanceMath.formatPercent(percent)}"
    } else {
        "Period ${FinanceMath.formatPercent(percent)}"
    }

private fun findNearestEpochIndex(epochs: DoubleArray, targetEpoch: Double): Int {
    if (epochs.isEmpty()) return 0
    var bestIdx = 0
    var bestDist = abs(epochs[0] - targetEpoch)
    for (i in 1 until epochs.size) {
        val d = abs(epochs[i] - targetEpoch)
        if (d < bestDist) {
            bestDist = d
            bestIdx = i
        }
    }
    return bestIdx
}

private fun DrawScope.drawDottedCrosshair(
    x: Float,
    y: Float,
    color: Color
) {
    val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
    drawLine(
        color = color.copy(alpha = 0.65f),
        start = Offset(x, 0f),
        end = Offset(x, size.height),
        strokeWidth = 1.dp.toPx(),
        pathEffect = dash
    )
    drawLine(
        color = color.copy(alpha = 0.65f),
        start = Offset(0f, y),
        end = Offset(size.width, y),
        strokeWidth = 1.dp.toPx(),
        pathEffect = dash
    )
}

private fun DrawScope.drawChartTooltip(
    textMeasurer: TextMeasurer,
    lines: List<Pair<String, Color>>,
    anchorX: Float,
    bgColor: Color,
    borderColor: Color
) {
    if (lines.isEmpty()) return
    val padH = 8.dp.toPx()
    val padV = 5.dp.toPx()
    val lineGap = 2.dp.toPx()

    val measured = lines.map { (txt, clr) ->
        textMeasurer.measure(
            text = txt,
            style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = clr)
        )
    }
    val boxW = measured.maxOf { it.size.width } + padH * 2f
    val boxH = measured.sumOf { it.size.height } + lineGap * (measured.size - 1) + padV * 2f

    val offsetGap = 10.dp.toPx()
    val rawLeft = if (anchorX > size.width * 0.5f) anchorX - boxW - offsetGap else anchorX + offsetGap
    val left = rawLeft.coerceIn(4.dp.toPx(), (size.width - boxW - 4.dp.toPx()).coerceAtLeast(4.dp.toPx()))
    val top = 6.dp.toPx()

    drawRoundRect(
        color = bgColor.copy(alpha = 0.96f),
        topLeft = Offset(left, top),
        size = Size(boxW, boxH),
        cornerRadius = CornerRadius(7.dp.toPx(), 7.dp.toPx())
    )
    drawRoundRect(
        color = borderColor,
        topLeft = Offset(left, top),
        size = Size(boxW, boxH),
        cornerRadius = CornerRadius(7.dp.toPx(), 7.dp.toPx()),
        style = Stroke(width = 1.dp.toPx())
    )

    var curY = top + padV
    for (m in measured) {
        drawText(textLayoutResult = m, topLeft = Offset(left + padH, curY))
        curY += m.size.height + lineGap
    }
}

/**
 * Interactive touch-scrubbable NAV history line + gradient area chart with dotted crosshair & tooltip.
 * Set [priceReturnOnly] for non-Growth plans so the tooltip labels its period change as a
 * NAV price return (payouts/bonus units are excluded from NAV history).
 */
@Composable
fun NavHistoryChart(
    points: List<NavPoint>,
    modifier: Modifier = Modifier,
    overlaySeries: List<NavPoint>? = null,
    overlayLabel: String = FinanceMath.formatCategoryOverlayLabel(null),
    priceReturnOnly: Boolean = false,
    onScrub: ((NavPoint?) -> Unit)? = null
) {
    val chartPoints = remember(points) { FinanceMath.cleanPositiveNavByDate(points) }
    val chartOverlay = remember(overlaySeries) {
        overlaySeries?.let { FinanceMath.cleanPositiveNavByDate(it) }
    }
    if (chartPoints.size < 2) {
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

    val isPositive = chartPoints.last().nav >= chartPoints.first().nav
    val lineColor = if (isPositive) gainColor() else lossColor()
    val overlayColor = MaterialTheme.colorScheme.onSurfaceVariant
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val tooltipBg = MaterialTheme.colorScheme.surface
    val tooltipBorder = MaterialTheme.colorScheme.outlineVariant
    val onSurface = MaterialTheme.colorScheme.onSurface
    val textMeasurer = rememberTextMeasurer()

    var selectedIndex by remember(chartPoints) { mutableStateOf<Int?>(null) }

    val validOverlay = remember(chartOverlay) { chartOverlay?.takeIf { it.size >= 2 } }
    val epochs = remember(chartPoints) { DoubleArray(chartPoints.size) { chartPoints[it].date.toEpochDay().toDouble() } }
    val minEpoch = epochs.first()
    val epochSpan = (epochs.last() - minEpoch).coerceAtLeast(1.0)

    val minNav = remember(chartPoints, validOverlay) {
        val baseMin = chartPoints.minOf { it.nav }
        val ovMin = validOverlay?.minOf { it.nav } ?: baseMin
        minOf(baseMin, ovMin)
    }
    val maxNav = remember(chartPoints, validOverlay) {
        val baseMax = chartPoints.maxOf { it.nav }
        val ovMax = validOverlay?.maxOf { it.nav } ?: baseMax
        maxOf(baseMax, ovMax)
    }
    val navRange = (maxNav - minNav).let { if (it < 1e-6) 1.0 else it }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "High ${FinanceMath.formatNav(maxNav)}",
                style = MaterialTheme.typography.labelSmall,
                color = labelColor
            )
            if (validOverlay != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(lineColor))
                    Spacer(Modifier.width(4.dp))
                    Text("Fund", style = MaterialTheme.typography.labelSmall, color = labelColor)
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.width(10.dp).height(2.dp).background(overlayColor.copy(alpha = 0.7f)))
                    Spacer(Modifier.width(4.dp))
                    Text(overlayLabel, style = MaterialTheme.typography.labelSmall, color = labelColor)
                }
            }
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
                .pointerInput(chartPoints) {
                    detectTapGestures(
                        onPress = { offset ->
                            val frac = (offset.x / size.width).coerceIn(0f, 1f)
                            val idx = findNearestEpochIndex(epochs, minEpoch + frac * epochSpan)
                            selectedIndex = idx
                            onScrub?.invoke(chartPoints[idx])
                            tryAwaitRelease()
                            selectedIndex = null
                            onScrub?.invoke(null)
                        }
                    )
                }
                .pointerInput(chartPoints) {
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
                            val frac = (change.position.x / size.width).coerceIn(0f, 1f)
                            val idx = findNearestEpochIndex(epochs, minEpoch + frac * epochSpan)
                            selectedIndex = idx
                            onScrub?.invoke(chartPoints[idx])
                        }
                    )
                }
        ) {
            val w = size.width
            val h = size.height
            val padTop = 10.dp.toPx()
            val padBottom = 10.dp.toPx()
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

            fun xForEpoch(epoch: Double): Float = (((epoch - minEpoch) / epochSpan).toFloat().coerceIn(0f, 1f)) * w
            fun yFor(nav: Double): Float =
                padTop + chartH - (((nav - minNav) / navRange).toFloat() * chartH)

            // Draw Category Average dashed overlay first (behind primary fund curve)
            if (validOverlay != null) {
                val ovPath = Path()
                validOverlay.forEachIndexed { idx, op ->
                    val x = xForEpoch(op.date.toEpochDay().toDouble())
                    val y = yFor(op.nav)
                    if (idx == 0) ovPath.moveTo(x, y) else ovPath.lineTo(x, y)
                }
                drawPath(
                    path = ovPath,
                    color = overlayColor.copy(alpha = 0.72f),
                    style = Stroke(width = 1.8.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f))
                )
            }

            val linePath = Path()
            val fillPath = Path()
            chartPoints.forEachIndexed { idx, p ->
                val x = xForEpoch(epochs[idx])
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
                    colors = listOf(lineColor.copy(alpha = 0.25f), lineColor.copy(alpha = 0.01f)),
                    startY = padTop,
                    endY = h
                )
            )
            drawPath(
                path = linePath,
                color = lineColor,
                style = Stroke(width = 2.3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )

            // Crosshair (vertical + horizontal dotted lines), active dot(s), and floating tooltip
            val activeIdx = selectedIndex
            if (activeIdx != null && activeIdx in chartPoints.indices) {
                val pt = chartPoints[activeIdx]
                val x = xForEpoch(epochs[activeIdx])
                val y = yFor(pt.nav)
                drawDottedCrosshair(x, y, labelColor)

                val tipLines = mutableListOf(
                    pt.date.format(chartDateFmt) to labelColor,
                    "NAV ${FinanceMath.formatNav(pt.nav)}" to lineColor
                )
                val absPct = FinanceMath.calculateAbsoluteReturn(chartPoints.first().nav, pt.nav)
                if (absPct != null) {
                    tipLines.add(chartPeriodReturnLabel(absPct, priceReturnOnly) to onSurface)
                }
                if (validOverlay != null) {
                    FinanceMath.interpolateNavAtDate(validOverlay, pt.date)?.let { ovNav ->
                        val ovY = yFor(ovNav)
                        drawCircle(color = Color.White, radius = 4.5.dp.toPx(), center = Offset(x, ovY))
                        drawCircle(color = overlayColor, radius = 3.2.dp.toPx(), center = Offset(x, ovY))
                        tipLines.add("$overlayLabel ${FinanceMath.formatNav(ovNav)}" to overlayColor)
                    }
                }

                drawCircle(color = Color.White, radius = 6.dp.toPx(), center = Offset(x, y))
                drawCircle(color = lineColor, radius = 4.5.dp.toPx(), center = Offset(x, y))
                drawChartTooltip(textMeasurer, tipLines, x, tooltipBg, tooltipBorder)
            } else {
                // End dot
                val lastX = xForEpoch(epochs.last())
                val lastY = yFor(chartPoints.last().nav)
                drawCircle(color = lineColor.copy(alpha = 0.22f), radius = 7.dp.toPx(), center = Offset(lastX, lastY))
                drawCircle(color = lineColor, radius = 3.5.dp.toPx(), center = Offset(lastX, lastY))
            }
        }
        Spacer(Modifier.height(4.dp))
        val midDate = LocalDate.ofEpochDay(((minEpoch + epochSpan * 0.5).toLong()))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(chartPoints.first().date.format(chartDateFmt), style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text(midDate.format(chartDateFmt), style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text(chartPoints.last().date.format(chartDateFmt), style = MaterialTheme.typography.labelSmall, color = labelColor)
        }
    }
}

/**
 * Multi-line normalized (Base = 100) comparison chart for 2..4 mutual funds.
 */
@Composable
fun NormalizedCompareChart(
    seriesList: List<Pair<String, List<Pair<LocalDate, Double>>>>,
    modifier: Modifier = Modifier,
    colorIndices: List<Int>? = null
) {
    val nonEmpty = remember(seriesList, colorIndices) {
        seriesList.mapIndexedNotNull { i, (name, rawPts) ->
            val cleaned = dedupeLastWinsSortedBy(
                rawPts.filter { it.second.isFinite() }
            ) { it.first }
            if (cleaned.size >= 2) {
                Triple(name, cleaned, colorIndices?.getOrNull(i) ?: i)
            } else {
                null
            }
        }
    }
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

    val seriesColors = chartSeriesColors()
    val minDate = remember(nonEmpty) { nonEmpty.minOf { it.second.first().first }.toEpochDay().toDouble() }
    val maxDate = remember(nonEmpty) { nonEmpty.maxOf { it.second.last().first }.toEpochDay().toDouble() }
    val dateSpan = remember(minDate, maxDate) { (maxDate - minDate).let { if (it < 1.0) 1.0 else it } }

    val minVal = remember(nonEmpty) { nonEmpty.minOf { s -> s.second.minOf { it.second } } }
    val maxVal = remember(nonEmpty) { nonEmpty.maxOf { s -> s.second.maxOf { it.second } } }
    val valSpan = remember(minVal, maxVal) { (maxVal - minVal).let { if (it < 1e-6) 1.0 else it } }

    val epochsList = remember(nonEmpty) {
        nonEmpty.map { (_, pts, _) -> DoubleArray(pts.size) { pts[it].first.toEpochDay().toDouble() } }
    }
    var scrubEpoch by remember(nonEmpty) { mutableStateOf<Double?>(null) }

    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val tooltipBg = MaterialTheme.colorScheme.surface
    val tooltipBorder = MaterialTheme.colorScheme.outlineVariant
    val textMeasurer = rememberTextMeasurer()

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
                "Indexed to Base 100 · Touch to inspect",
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
                .pointerInput(nonEmpty) {
                    detectTapGestures(
                        onPress = { offset ->
                            val frac = (offset.x / size.width).coerceIn(0f, 1f)
                            scrubEpoch = minDate + frac * dateSpan
                            tryAwaitRelease()
                            scrubEpoch = null
                        }
                    )
                }
                .pointerInput(nonEmpty) {
                    detectHorizontalDragGestures(
                        onDragEnd = { scrubEpoch = null },
                        onDragCancel = { scrubEpoch = null },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val frac = (change.position.x / size.width).coerceIn(0f, 1f)
                            scrubEpoch = minDate + frac * dateSpan
                        }
                    )
                }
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

            fun xForEpoch(ep: Double) = (((ep - minDate) / dateSpan).toFloat().coerceIn(0f, 1f)) * w
            fun yFor(v: Double) = padTop + chartH - (((v - minVal) / valSpan).toFloat() * chartH)

            nonEmpty.forEachIndexed { slot, (_, pts, colorIdx) ->
                val color = seriesColors[colorIdx % seriesColors.size]
                val strokeWidthDp = when (slot) {
                    0 -> 2.8.dp
                    1 -> 2.3.dp
                    2 -> 1.9.dp
                    else -> 1.6.dp
                }
                val path = Path()
                pts.forEachIndexed { i, (d, v) ->
                    val x = xForEpoch(d.toEpochDay().toDouble())
                    val y = yFor(v)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(
                    path = path,
                    color = color,
                    style = Stroke(width = strokeWidthDp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                // Draw subtle start & end dots so even short or closely overlapping curves stay visibly marked
                val startOffset = Offset(xForEpoch(pts.first().first.toEpochDay().toDouble()), yFor(pts.first().second))
                val endOffset = Offset(xForEpoch(pts.last().first.toEpochDay().toDouble()), yFor(pts.last().second))
                drawCircle(color = color, radius = 2.6.dp.toPx(), center = startOffset)
                drawCircle(color = tooltipBg, radius = 4.6.dp.toPx(), center = endOffset)
                drawCircle(color = color, radius = 3.2.dp.toPx(), center = endOffset)
            }

            val activeEp = scrubEpoch
            if (activeEp != null) {
                var bestSeriesIdx = 0
                var bestPointIdx = findNearestEpochIndex(epochsList[0], activeEp)
                var bestDist = abs(epochsList[0][bestPointIdx] - activeEp)
                for (sIdx in 1 until epochsList.size) {
                    val pIdx = findNearestEpochIndex(epochsList[sIdx], activeEp)
                    val d = abs(epochsList[sIdx][pIdx] - activeEp)
                    if (d < bestDist) {
                        bestDist = d
                        bestSeriesIdx = sIdx
                        bestPointIdx = pIdx
                    }
                }
                val primaryEp = epochsList[bestSeriesIdx][bestPointIdx]
                val primaryVal = nonEmpty[bestSeriesIdx].second[bestPointIdx].second
                val crossX = xForEpoch(primaryEp)
                val crossY = yFor(primaryVal)
                drawDottedCrosshair(crossX, crossY, labelColor)

                val tipLines = mutableListOf<Pair<String, Color>>(
                    LocalDate.ofEpochDay(primaryEp.toLong()).format(chartDateFmt) to labelColor
                )
                nonEmpty.forEachIndexed { idx, (name, pts, colorIdx) ->
                    val color = seriesColors[colorIdx % seriesColors.size]
                    val pIdx = findNearestEpochIndex(epochsList[idx], primaryEp)
                    val (d, v) = pts[pIdx]
                    val px = xForEpoch(d.toEpochDay().toDouble())
                    val py = yFor(v)
                    drawCircle(color = tooltipBg, radius = 5.dp.toPx(), center = Offset(px, py))
                    drawCircle(color = color, radius = 3.5.dp.toPx(), center = Offset(px, py))
                    val shortName = name.take(14) + if (name.length > 14) "…" else ""
                    tipLines.add("$shortName: ${String.format("%.1f (%+.1f%%)", v, v - 100.0)}" to color)
                }
                drawChartTooltip(textMeasurer, tipLines, crossX, tooltipBg, tooltipBorder)
            }
        }
        Spacer(Modifier.height(4.dp))
        val startDate = LocalDate.ofEpochDay(minDate.toLong())
        val midDate = LocalDate.ofEpochDay((minDate + dateSpan * 0.5).toLong())
        val endDate = LocalDate.ofEpochDay(maxDate.toLong())
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(startDate.format(chartDateFmt), style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text(midDate.format(chartDateFmt), style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text(endDate.format(chartDateFmt), style = MaterialTheme.typography.labelSmall, color = labelColor)
        }
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            nonEmpty.forEach { (name, pts, colorIdx) ->
                val color = seriesColors[colorIdx % seriesColors.size]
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
 * Dual-line Invested vs Portfolio Value chart for SIP & Lumpsum calculators with dotted crosshair & tooltip.
 */
@Composable
fun InvestedVsValueChart(
    series: List<SimulationPoint>,
    modifier: Modifier = Modifier
) {
    val chartSeries = remember(series) { cleanSimulationPoints(series) }
    if (chartSeries.size < 2) return

    val valueColor = gainColor()
    val investedColor = MaterialTheme.colorScheme.tertiary
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val tooltipBg = MaterialTheme.colorScheme.surface
    val tooltipBorder = MaterialTheme.colorScheme.outlineVariant
    val onSurface = MaterialTheme.colorScheme.onSurface
    val textMeasurer = rememberTextMeasurer()

    val maxVal = remember(chartSeries) { chartSeries.maxOf { maxOf(it.invested, it.value) }.coerceAtLeast(1.0) }
    val epochs = remember(chartSeries) { DoubleArray(chartSeries.size) { chartSeries[it].date.toEpochDay().toDouble() } }
    val minEpoch = epochs.first()
    val epochSpan = (epochs.last() - minEpoch).coerceAtLeast(1.0)
    var selectedIndex by remember(chartSeries) { mutableStateOf<Int?>(null) }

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
                .height(185.dp)
                .pointerInput(chartSeries) {
                    detectTapGestures(
                        onPress = { offset ->
                            val frac = (offset.x / size.width).coerceIn(0f, 1f)
                            selectedIndex = findNearestEpochIndex(epochs, minEpoch + frac * epochSpan)
                            tryAwaitRelease()
                            selectedIndex = null
                        }
                    )
                }
                .pointerInput(chartSeries) {
                    detectHorizontalDragGestures(
                        onDragEnd = { selectedIndex = null },
                        onDragCancel = { selectedIndex = null },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val frac = (change.position.x / size.width).coerceIn(0f, 1f)
                            selectedIndex = findNearestEpochIndex(epochs, minEpoch + frac * epochSpan)
                        }
                    )
                }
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

            fun xForEpoch(ep: Double) = (((ep - minEpoch) / epochSpan).toFloat().coerceIn(0f, 1f)) * w
            fun yFor(v: Double) = padTop + chartH - ((v / maxVal).toFloat() * chartH)

            val valuePath = Path()
            val valueFill = Path()
            val invPath = Path()

            chartSeries.forEachIndexed { i, p ->
                val x = xForEpoch(epochs[i])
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

            val activeIdx = selectedIndex
            if (activeIdx != null && activeIdx in chartSeries.indices) {
                val p = chartSeries[activeIdx]
                val x = xForEpoch(epochs[activeIdx])
                val yV = yFor(p.value)
                val yI = yFor(p.invested)
                drawDottedCrosshair(x, yV, labelColor)
                drawCircle(color = Color.White, radius = 5.dp.toPx(), center = Offset(x, yI))
                drawCircle(color = investedColor, radius = 3.5.dp.toPx(), center = Offset(x, yI))
                drawCircle(color = Color.White, radius = 5.5.dp.toPx(), center = Offset(x, yV))
                drawCircle(color = valueColor, radius = 4.dp.toPx(), center = Offset(x, yV))
                val gain = p.value - p.invested
                drawChartTooltip(
                    textMeasurer = textMeasurer,
                    lines = listOf(
                        p.date.format(chartDateFmt) to labelColor,
                        "Value ${FinanceMath.formatInr(p.value)}" to valueColor,
                        "Invested ${FinanceMath.formatInr(p.invested)}" to investedColor,
                        "Gain ${if (gain >= 0) "+" else ""}${FinanceMath.formatInr(gain)}" to onSurface
                    ),
                    anchorX = x,
                    bgColor = tooltipBg,
                    borderColor = tooltipBorder
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(chartSeries.first().date.format(chartDateFmt), style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text(chartSeries.last().date.format(chartDateFmt), style = MaterialTheme.typography.labelSmall, color = labelColor)
        }
    }
}

@Composable
fun AllocationBreakdownCard(
    slices: List<AllocationSlice>,
    modifier: Modifier = Modifier
) {
    if (slices.isEmpty()) return
    val seriesColors = chartSeriesColors()
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Stacked horizontal bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp))
        ) {
            slices.take(6).forEachIndexed { idx, s ->
                val color = seriesColors[idx % seriesColors.size]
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
            val color = seriesColors[idx % seriesColors.size]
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

/**
 * Interactive touch-scrubbable Rolling Returns chart with 0% baseline and average line.
 */
@Composable
fun RollingReturnsChart(
    summary: com.pankajanand.historicalmf.domain.RollingReturnSummary,
    modifier: Modifier = Modifier,
    onScrub: ((com.pankajanand.historicalmf.domain.RollingReturnPoint?) -> Unit)? = null
) {
    val cleanedSummary = remember(summary) {
        FinanceMath.normalizeRollingReturnSummary(summary)
    } ?: return
    val points = cleanedSummary.points

    val lineColor = MaterialTheme.colorScheme.primary
    val positiveColor = gainColor()
    val negativeColor = lossColor()
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val tooltipBg = MaterialTheme.colorScheme.surface
    val tooltipBorder = MaterialTheme.colorScheme.outlineVariant
    val textMeasurer = rememberTextMeasurer()

    var selectedIndex by remember(points) { mutableStateOf<Int?>(null) }

    val epochs = remember(points) { DoubleArray(points.size) { points[it].endDate.toEpochDay().toDouble() } }
    val minEpoch = epochs.first()
    val epochSpan = (epochs.last() - minEpoch).coerceAtLeast(1.0)

    val minVal = remember(points) { minOf(points.minOf { it.returnPercent }, 0.0) }
    val maxVal = remember(points) { maxOf(points.maxOf { it.returnPercent }, 0.0) }
    val span = (maxVal - minVal).let { if (it < 1e-6) 1.0 else it }
    val maxReturn = cleanedSummary.max
    val minReturn = cleanedSummary.min
    val avgReturn = cleanedSummary.average

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "Max ${FinanceMath.formatPercent(maxReturn)}",
                style = MaterialTheme.typography.labelSmall,
                color = positiveColor
            )
            Text(
                "Avg ${FinanceMath.formatPercent(avgReturn)}",
                style = MaterialTheme.typography.labelSmall,
                color = lineColor,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                "Min ${FinanceMath.formatPercent(minReturn)}",
                style = MaterialTheme.typography.labelSmall,
                color = negativeColor
            )
        }
        Spacer(Modifier.height(4.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(180.dp)
                .pointerInput(points) {
                    detectTapGestures(
                        onPress = { offset ->
                            val frac = (offset.x / size.width).coerceIn(0f, 1f)
                            val idx = findNearestEpochIndex(epochs, minEpoch + frac * epochSpan)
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
                            val frac = (change.position.x / size.width).coerceIn(0f, 1f)
                            val idx = findNearestEpochIndex(epochs, minEpoch + frac * epochSpan)
                            selectedIndex = idx
                            onScrub?.invoke(points[idx])
                        }
                    )
                }
        ) {
            val w = size.width
            val h = size.height
            val padTop = 8.dp.toPx()
            val padBottom = 8.dp.toPx()
            val chartH = h - padTop - padBottom
            val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)

            fun xForEpoch(ep: Double): Float = (((ep - minEpoch) / epochSpan).toFloat().coerceIn(0f, 1f)) * w
            fun yFor(v: Double): Float = padTop + chartH - (((v - minVal) / span).toFloat() * chartH)

            // 0% baseline
            val zeroY = yFor(0.0)
            drawLine(
                color = labelColor.copy(alpha = 0.55f),
                start = Offset(0f, zeroY),
                end = Offset(w, zeroY),
                strokeWidth = 1.2.dp.toPx()
            )

            // Average dashed line
            val avgY = yFor(avgReturn)
            drawLine(
                color = lineColor.copy(alpha = 0.7f),
                start = Offset(0f, avgY),
                end = Offset(w, avgY),
                strokeWidth = 1.2.dp.toPx(),
                pathEffect = dash
            )

            // Soft area relative to baseline
            val linePath = Path()
            val fillPath = Path()
            points.forEachIndexed { idx, p ->
                val x = xForEpoch(epochs[idx])
                val y = yFor(p.returnPercent)
                if (idx == 0) {
                    linePath.moveTo(x, y)
                    fillPath.moveTo(x, zeroY)
                    fillPath.lineTo(x, y)
                } else {
                    linePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }
            fillPath.lineTo(w, zeroY)
            fillPath.close()

            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(lineColor.copy(alpha = 0.22f), lineColor.copy(alpha = 0.02f)),
                    startY = padTop,
                    endY = h
                )
            )
            drawPath(
                path = linePath,
                color = lineColor,
                style = Stroke(width = 2.1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )

            val activeIdx = selectedIndex
            if (activeIdx != null && activeIdx in points.indices) {
                val p = points[activeIdx]
                val x = xForEpoch(epochs[activeIdx])
                val y = yFor(p.returnPercent)
                val dotColor = if (p.returnPercent >= 0.0) positiveColor else negativeColor
                drawDottedCrosshair(x, y, labelColor)
                drawCircle(color = Color.White, radius = 5.5.dp.toPx(), center = Offset(x, y))
                drawCircle(color = dotColor, radius = 4.dp.toPx(), center = Offset(x, y))
                drawChartTooltip(
                    textMeasurer = textMeasurer,
                    lines = listOf(
                        "${p.startDate.format(chartDateFmt)} → ${p.endDate.format(chartDateFmt)}" to labelColor,
                        "${cleanedSummary.window.label} Roll: ${FinanceMath.formatPercent(p.returnPercent)}" to dotColor
                    ),
                    anchorX = x,
                    bgColor = tooltipBg,
                    borderColor = tooltipBorder
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        val midDate = LocalDate.ofEpochDay((minEpoch + epochSpan * 0.5).toLong())
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(points.first().endDate.format(chartDateFmt), style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text(midDate.format(chartDateFmt), style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text(points.last().endDate.format(chartDateFmt), style = MaterialTheme.typography.labelSmall, color = labelColor)
        }
    }
}

@Composable
fun ReturnDistributionBars(
    buckets: List<com.pankajanand.historicalmf.domain.ReturnBucket>,
    modifier: Modifier = Modifier
) {
    val maxPct = remember(buckets) { buckets.maxOfOrNull { it.percent }?.coerceAtLeast(1.0) ?: 1.0 }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        buckets.forEach { b ->
            val barColor = if (b.label.startsWith("<")) lossColor() else MaterialTheme.colorScheme.primary
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    b.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(46.dp)
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(10.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    val frac = (b.percent / maxPct).toFloat().coerceIn(0f, 1f)
                    if (frac > 0.01f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(frac)
                                .height(10.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(barColor)
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    String.format("%.1f%% (%d)", b.percent, b.count),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.width(72.dp)
                )
            }
        }
    }
}

/**
 * Interactive touch-scrubbable Underwater Drawdown chart (% below running peak NAV).
 */
@Composable
fun DrawdownChart(
    points: List<com.pankajanand.historicalmf.domain.DrawdownPoint>,
    modifier: Modifier = Modifier,
    onScrub: ((com.pankajanand.historicalmf.domain.DrawdownPoint?) -> Unit)? = null
) {
    val chartPoints = remember(points) { cleanDrawdownPoints(points) }
    if (chartPoints.size < 2) return
    val ddColor = lossColor()
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val tooltipBg = MaterialTheme.colorScheme.surface
    val tooltipBorder = MaterialTheme.colorScheme.outlineVariant
    val onSurface = MaterialTheme.colorScheme.onSurface
    val textMeasurer = rememberTextMeasurer()

    var selectedIndex by remember(chartPoints) { mutableStateOf<Int?>(null) }
    val epochs = remember(chartPoints) { DoubleArray(chartPoints.size) { chartPoints[it].date.toEpochDay().toDouble() } }
    val minEpoch = epochs.first()
    val epochSpan = (epochs.last() - minEpoch).coerceAtLeast(1.0)
    val minDd = remember(chartPoints) { chartPoints.minOf { it.drawdownPercent }.coerceAtMost(-0.5) }
    val span = (-minDd).coerceAtLeast(0.5)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0.00% (Peak)", style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text(
                "Max ${String.format("%.2f%%", minDd)}",
                style = MaterialTheme.typography.labelSmall,
                color = ddColor,
                fontWeight = FontWeight.SemiBold
            )
        }
        Spacer(Modifier.height(4.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
                .pointerInput(chartPoints) {
                    detectTapGestures(
                        onPress = { offset ->
                            val frac = (offset.x / size.width).coerceIn(0f, 1f)
                            val idx = findNearestEpochIndex(epochs, minEpoch + frac * epochSpan)
                            selectedIndex = idx
                            onScrub?.invoke(chartPoints[idx])
                            tryAwaitRelease()
                            selectedIndex = null
                            onScrub?.invoke(null)
                        }
                    )
                }
                .pointerInput(chartPoints) {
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
                            val frac = (change.position.x / size.width).coerceIn(0f, 1f)
                            val idx = findNearestEpochIndex(epochs, minEpoch + frac * epochSpan)
                            selectedIndex = idx
                            onScrub?.invoke(chartPoints[idx])
                        }
                    )
                }
        ) {
            val w = size.width
            val h = size.height
            val padTop = 6.dp.toPx()
            val padBottom = 6.dp.toPx()
            val chartH = h - padTop - padBottom
            val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)

            fun xForEpoch(ep: Double): Float = (((ep - minEpoch) / epochSpan).toFloat().coerceIn(0f, 1f)) * w
            fun yFor(dd: Double): Float = padTop + (((0.0 - dd) / span).toFloat().coerceIn(0f, 1f)) * chartH

            // 0% top peak line
            drawLine(color = labelColor.copy(alpha = 0.55f), start = Offset(0f, padTop), end = Offset(w, padTop), strokeWidth = 1.dp.toPx())
            drawLine(color = gridColor, start = Offset(0f, padTop + chartH * 0.5f), end = Offset(w, padTop + chartH * 0.5f), strokeWidth = 1.dp.toPx(), pathEffect = dash)
            drawLine(color = gridColor, start = Offset(0f, padTop + chartH), end = Offset(w, padTop + chartH), strokeWidth = 1.dp.toPx(), pathEffect = dash)

            val linePath = Path()
            val fillPath = Path()
            chartPoints.forEachIndexed { idx, p ->
                val x = xForEpoch(epochs[idx])
                val y = yFor(p.drawdownPercent)
                if (idx == 0) {
                    linePath.moveTo(x, y)
                    fillPath.moveTo(x, padTop)
                    fillPath.lineTo(x, y)
                } else {
                    linePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }
            fillPath.lineTo(w, padTop)
            fillPath.close()

            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(ddColor.copy(alpha = 0.08f), ddColor.copy(alpha = 0.34f)),
                    startY = padTop,
                    endY = padTop + chartH
                )
            )
            drawPath(
                path = linePath,
                color = ddColor,
                style = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )

            val activeIdx = selectedIndex
            if (activeIdx != null && activeIdx in chartPoints.indices) {
                val p = chartPoints[activeIdx]
                val x = xForEpoch(epochs[activeIdx])
                val y = yFor(p.drawdownPercent)
                drawDottedCrosshair(x, y, labelColor)
                drawCircle(color = Color.White, radius = 5.5.dp.toPx(), center = Offset(x, y))
                drawCircle(color = ddColor, radius = 4.dp.toPx(), center = Offset(x, y))
                drawChartTooltip(
                    textMeasurer = textMeasurer,
                    lines = listOf(
                        p.date.format(chartDateFmt) to labelColor,
                        "DD ${String.format("%.2f%%", p.drawdownPercent)}" to ddColor,
                        "NAV ${FinanceMath.formatNav(p.nav)}" to onSurface,
                        "Peak ${FinanceMath.formatNav(p.peakNav)}" to labelColor
                    ),
                    anchorX = x,
                    bgColor = tooltipBg,
                    borderColor = tooltipBorder
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        val midDate = LocalDate.ofEpochDay((minEpoch + epochSpan * 0.5).toLong())
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(chartPoints.first().date.format(chartDateFmt), style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text(midDate.format(chartDateFmt), style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text(chartPoints.last().date.format(chartDateFmt), style = MaterialTheme.typography.labelSmall, color = labelColor)
        }
    }
}

/**
 * Multi-line Rolling Returns overlay chart comparing 2..4 mutual funds with dotted crosshair & tooltip.
 */
@Composable
fun MultiRollingCompareChart(
    seriesList: List<Pair<String, com.pankajanand.historicalmf.domain.RollingReturnSummary>>,
    modifier: Modifier = Modifier,
    colorIndices: List<Int>? = null
) {
    val nonEmpty = remember(seriesList, colorIndices) {
        seriesList.mapIndexedNotNull { i, (name, summary) ->
            val cleanedSummary = FinanceMath.normalizeRollingReturnSummary(summary)
                ?: return@mapIndexedNotNull null
            Triple(name, cleanedSummary, colorIndices?.getOrNull(i) ?: i)
        }
    }
    if (nonEmpty.isEmpty()) {
        Box(modifier = modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
            Text(
                "Not enough history across selected funds for this rolling window",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    val seriesColors = chartSeriesColors()
    val minDate = remember(nonEmpty) { nonEmpty.minOf { it.second.points.first().endDate }.toEpochDay().toDouble() }
    val maxDate = remember(nonEmpty) { nonEmpty.maxOf { it.second.points.last().endDate }.toEpochDay().toDouble() }
    val dateSpan = remember(minDate, maxDate) { (maxDate - minDate).coerceAtLeast(1.0) }
    val minVal = remember(nonEmpty) { minOf(nonEmpty.minOf { s -> s.second.points.minOf { it.returnPercent } }, 0.0) }
    val maxVal = remember(nonEmpty) { maxOf(nonEmpty.maxOf { s -> s.second.points.maxOf { it.returnPercent } }, 0.0) }
    val valSpan = remember(minVal, maxVal) { (maxVal - minVal).coerceAtLeast(1.0) }

    val epochsList = remember(nonEmpty) {
        nonEmpty.map { (_, summary, _) ->
            val pts = summary.points
            DoubleArray(pts.size) { pts[it].endDate.toEpochDay().toDouble() }
        }
    }
    var scrubEpoch by remember(nonEmpty) { mutableStateOf<Double?>(null) }

    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val tooltipBg = MaterialTheme.colorScheme.surface
    val tooltipBorder = MaterialTheme.colorScheme.outlineVariant
    val textMeasurer = rememberTextMeasurer()

    Column(modifier = modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Max ${FinanceMath.formatPercent(maxVal)}", style = MaterialTheme.typography.labelSmall, color = gainColor())
            Text("Touch to inspect", style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text("Min ${FinanceMath.formatPercent(minVal)}", style = MaterialTheme.typography.labelSmall, color = lossColor())
        }
        Spacer(Modifier.height(4.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(200.dp)
                .pointerInput(nonEmpty) {
                    detectTapGestures(
                        onPress = { offset ->
                            val frac = (offset.x / size.width).coerceIn(0f, 1f)
                            scrubEpoch = minDate + frac * dateSpan
                            tryAwaitRelease()
                            scrubEpoch = null
                        }
                    )
                }
                .pointerInput(nonEmpty) {
                    detectHorizontalDragGestures(
                        onDragEnd = { scrubEpoch = null },
                        onDragCancel = { scrubEpoch = null },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val frac = (change.position.x / size.width).coerceIn(0f, 1f)
                            scrubEpoch = minDate + frac * dateSpan
                        }
                    )
                }
        ) {
            val w = size.width
            val h = size.height
            val padTop = 8.dp.toPx()
            val padBottom = 8.dp.toPx()
            val chartH = h - padTop - padBottom
            val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)

            fun xForEpoch(ep: Double): Float = (((ep - minDate) / dateSpan).toFloat().coerceIn(0f, 1f)) * w
            fun yFor(v: Double): Float = padTop + chartH - (((v - minVal) / valSpan).toFloat() * chartH)
            for (frac in listOf(0f, 0.5f, 1f)) {
                val y = padTop + chartH * frac
                drawLine(color = gridColor, start = Offset(0f, y), end = Offset(w, y), strokeWidth = 1.dp.toPx(), pathEffect = dash)
            }
            val zeroY = yFor(0.0)
            drawLine(color = labelColor.copy(alpha = 0.55f), start = Offset(0f, zeroY), end = Offset(w, zeroY), strokeWidth = 1.2.dp.toPx())

            nonEmpty.forEachIndexed { slot, (_, summary, colorIdx) ->
                val pts = summary.points
                val color = seriesColors[colorIdx % seriesColors.size]
                val strokeWidthDp = when (slot) {
                    0 -> 2.6.dp
                    1 -> 2.2.dp
                    2 -> 1.8.dp
                    else -> 1.5.dp
                }
                val path = Path()
                pts.forEachIndexed { i, p ->
                    val x = xForEpoch(p.endDate.toEpochDay().toDouble())
                    val y = yFor(p.returnPercent)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path = path, color = color, style = Stroke(width = strokeWidthDp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                val startOffset = Offset(xForEpoch(pts.first().endDate.toEpochDay().toDouble()), yFor(pts.first().returnPercent))
                val endOffset = Offset(xForEpoch(pts.last().endDate.toEpochDay().toDouble()), yFor(pts.last().returnPercent))
                drawCircle(color = color, radius = 2.4.dp.toPx(), center = startOffset)
                drawCircle(color = tooltipBg, radius = 4.4.dp.toPx(), center = endOffset)
                drawCircle(color = color, radius = 3.0.dp.toPx(), center = endOffset)
            }

            val activeEp = scrubEpoch
            if (activeEp != null) {
                var bestSeriesIdx = 0
                var bestPointIdx = findNearestEpochIndex(epochsList[0], activeEp)
                var bestDist = abs(epochsList[0][bestPointIdx] - activeEp)
                for (sIdx in 1 until epochsList.size) {
                    val pIdx = findNearestEpochIndex(epochsList[sIdx], activeEp)
                    val d = abs(epochsList[sIdx][pIdx] - activeEp)
                    if (d < bestDist) {
                        bestDist = d
                        bestSeriesIdx = sIdx
                        bestPointIdx = pIdx
                    }
                }
                val primaryEp = epochsList[bestSeriesIdx][bestPointIdx]
                val primaryVal = nonEmpty[bestSeriesIdx].second.points[bestPointIdx].returnPercent
                val crossX = xForEpoch(primaryEp)
                val crossY = yFor(primaryVal)
                drawDottedCrosshair(crossX, crossY, labelColor)

                val tipLines = mutableListOf<Pair<String, Color>>(
                    LocalDate.ofEpochDay(primaryEp.toLong()).format(chartDateFmt) to labelColor
                )
                nonEmpty.forEachIndexed { idx, (name, summary, colorIdx) ->
                    val color = seriesColors[colorIdx % seriesColors.size]
                    val pIdx = findNearestEpochIndex(epochsList[idx], primaryEp)
                    val pt = summary.points[pIdx]
                    val px = xForEpoch(pt.endDate.toEpochDay().toDouble())
                    val py = yFor(pt.returnPercent)
                    drawCircle(color = tooltipBg, radius = 5.dp.toPx(), center = Offset(px, py))
                    drawCircle(color = color, radius = 3.5.dp.toPx(), center = Offset(px, py))
                    val shortName = name.take(14) + if (name.length > 14) "…" else ""
                    tipLines.add("$shortName: ${FinanceMath.formatPercent(pt.returnPercent)}" to color)
                }
                drawChartTooltip(textMeasurer, tipLines, crossX, tooltipBg, tooltipBorder)
            }
        }
        Spacer(Modifier.height(4.dp))
        val startDate = LocalDate.ofEpochDay(minDate.toLong())
        val midDate = LocalDate.ofEpochDay((minDate + dateSpan * 0.5).toLong())
        val endDate = LocalDate.ofEpochDay(maxDate.toLong())
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(startDate.format(chartDateFmt), style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text(midDate.format(chartDateFmt), style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text(endDate.format(chartDateFmt), style = MaterialTheme.typography.labelSmall, color = labelColor)
        }
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            nonEmpty.forEach { (name, summary, colorIdx) ->
                val avgReturn = summary.average
                val nonNegativePct = summary.nonNegativePercent
                val color = seriesColors[colorIdx % seriesColors.size]
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(color))
                    Spacer(Modifier.width(7.dp))
                    Text(name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Avg ${FinanceMath.formatPercent(avgReturn)} · ${String.format("%.0f%% ≥0", nonNegativePct)}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (avgReturn >= 0) gainColor() else lossColor()
                    )
                }
            }
        }
    }
}

/**
 * Scrollable Calendar Year + Monthly (Jan..Dec) return heatmap matrix.
 */
@Composable
fun MonthlyReturnHeatmap(
    years: List<com.pankajanand.historicalmf.domain.CalendarYearReturn>,
    modifier: Modifier = Modifier
) {
    if (years.isEmpty()) return
    val monthLabels = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    val scrollState = rememberScrollState()
    val gain = gainColor()
    val loss = lossColor()

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scrollState)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // Header row
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Year",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.width(44.dp)
                    )
                    Text(
                        "Total",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.width(54.dp)
                    )
                    monthLabels.forEach { m ->
                        Box(modifier = Modifier.width(48.dp), contentAlignment = Alignment.Center) {
                            Text(m, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                years.forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (row.isPartialYear) "${row.year}*" else "${row.year}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.width(44.dp)
                        )
                        val yrRet = row.yearReturnPercent
                        Box(
                            modifier = Modifier
                                .width(54.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(
                                    when {
                                        yrRet == null -> MaterialTheme.colorScheme.surfaceVariant
                                        yrRet >= 0 -> gain.copy(alpha = 0.16f)
                                        else -> loss.copy(alpha = 0.16f)
                                    }
                                )
                                .padding(vertical = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                yrRet?.let { String.format("%+.1f%%", it) } ?: "—",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = when {
                                    yrRet == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                    yrRet >= 0 -> gain
                                    else -> loss
                                }
                            )
                        }
                        row.months.forEach { cell ->
                            val v = cell.returnPercent
                            val alpha = if (v == null) 0f else (kotlin.math.abs(v) / 12.0).toFloat().coerceIn(0.10f, 0.50f)
                            val bg = when {
                                v == null -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                v >= 0 -> gain.copy(alpha = alpha)
                                else -> loss.copy(alpha = alpha)
                            }
                            Box(
                                modifier = Modifier
                                    .width(48.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(bg)
                                    .padding(vertical = 5.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                val label = when {
                                    cell.isGapSpanning -> "—"
                                    v != null -> String.format("%+.1f", v) +
                                        if (cell.isPartialMonth) "*" else ""
                                    cell.isPartialMonth -> "·*"
                                    else -> "·"
                                }
                                Text(
                                    label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (v != null && kotlin.math.abs(v) >= 5.0) FontWeight.Bold else FontWeight.Medium,
                                    color = when {
                                        v == null -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                        v >= 0 -> MaterialTheme.colorScheme.onSurface
                                        else -> MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
