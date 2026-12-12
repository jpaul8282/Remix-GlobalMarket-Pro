package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.SalesTransactionEntity
import com.example.data.SimulatedPaymentEntity
import com.example.data.TransactionEntity
import com.example.ui.theme.CleanBorder
import com.example.ui.theme.CleanBorderSubtle
import com.example.ui.theme.CleanDanger
import com.example.ui.theme.CleanDangerContainer
import com.example.ui.theme.CleanPrimary
import com.example.ui.theme.CleanPrimaryContainer
import com.example.ui.theme.CleanSecondary
import com.example.ui.theme.CleanSecondaryContainer
import com.example.ui.theme.CleanSuccess
import com.example.ui.theme.CleanSuccessContainer
import com.example.ui.theme.CleanSurface
import com.example.ui.theme.CleanSurfaceSecondary
import com.example.ui.theme.CleanSurfaceVariant
import com.example.ui.theme.CleanTextMuted
import com.example.ui.theme.CleanTextPrimary
import com.example.ui.theme.CleanTextSecondary
import com.example.util.CurrencyFormatter
import com.example.util.MonthlyTransactionVolumePoint
import com.example.util.MonthlyVolumeAggregator
import java.util.Locale
import kotlin.math.roundToInt

enum class MonthlyChartMode {
    BAR,
    LINE
}

/**
 * Native Jetpack Compose Material 3 Monthly Transaction Volume Chart backed by Room SQLite
 * ([TransactionEntity], [SalesTransactionEntity], and [SimulatedPaymentEntity]).
 */
@Composable
fun MonthlyTransactionVolumeChart(
    transactions: List<TransactionEntity>,
    salesTransactions: List<SalesTransactionEntity>,
    simulatedPayments: List<SimulatedPaymentEntity>,
    currencyFormatter: CurrencyFormatter,
    modifier: Modifier = Modifier,
    onSeedSampleSales: (() -> Unit)? = null
) {
    var chartMode by remember { mutableStateOf(MonthlyChartMode.BAR) }
    var windowMonths by remember { mutableIntStateOf(6) }

    val summary = remember(transactions, salesTransactions, simulatedPayments, windowMonths) {
        MonthlyVolumeAggregator.buildMonthlyVolume(
            transactions = transactions,
            salesTransactions = salesTransactions,
            simulatedPayments = simulatedPayments,
            windowMonths = windowMonths
        )
    }

    val points = summary.points
    val defaultSelectedIndex = remember(points) {
        val lastActive = points.indexOfLast { it.transactionCount > 0 }
        if (lastActive >= 0) lastActive else (points.lastIndex.coerceAtLeast(0))
    }
    var selectedMonthIndex by remember(windowMonths, points.size) { mutableIntStateOf(defaultSelectedIndex) }

    LaunchedEffect(points) {
        if (selectedMonthIndex !in points.indices) {
            selectedMonthIndex = defaultSelectedIndex
        } else if (points.getOrNull(selectedMonthIndex)?.transactionCount == 0) {
            val active = points.indexOfLast { it.transactionCount > 0 }
            if (active >= 0) selectedMonthIndex = active
        }
    }

    val selectedPoint: MonthlyTransactionVolumePoint? = points.getOrNull(selectedMonthIndex)
    val chartMaxUsd = remember(summary.maxMonthlyVolumeUsd) {
        if (summary.maxMonthlyVolumeUsd <= 0.0) 100.0 else summary.maxMonthlyVolumeUsd * 1.18
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("monthly_transaction_volume_chart_card"),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = CleanSurface),
        border = BorderStroke(1.dp, CleanBorder),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Header & Mode Switcher
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CalendarMonth,
                            contentDescription = null,
                            tint = CleanPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "MONTHLY VOLUME • ROOM DB (${windowMonths}M)",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = CleanTextMuted,
                            letterSpacing = 0.7.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = currencyFormatter.formatUsd(summary.totalVolumeUsd),
                            fontSize = 22.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = CleanTextPrimary,
                            modifier = Modifier.testTag("monthly_volume_total_text")
                        )

                        val delta = summary.momDeltaPercent
                        if (delta != null) {
                            val positive = delta >= 0.0
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (positive) CleanSuccessContainer else CleanDangerContainer
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(
                                        imageVector = if (positive) Icons.AutoMirrored.Filled.TrendingUp else Icons.AutoMirrored.Filled.TrendingDown,
                                        contentDescription = "Month over month change",
                                        tint = if (positive) CleanSuccess else CleanDanger,
                                        modifier = Modifier.size(11.dp)
                                    )
                                    Text(
                                        text = String.format(
                                            Locale.US,
                                            "%s%.1f%%",
                                            if (positive) "+" else "",
                                            delta
                                        ),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (positive) CleanSuccess else CleanDanger
                                    )
                                }
                            }
                        }
                    }
                }

                // Segmented Bar vs Line Toggle
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(CleanSurfaceVariant)
                        .border(BorderStroke(1.dp, CleanBorderSubtle), RoundedCornerShape(12.dp))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    val isBar = chartMode == MonthlyChartMode.BAR
                    Surface(
                        onClick = { chartMode = MonthlyChartMode.BAR },
                        shape = RoundedCornerShape(9.dp),
                        color = if (isBar) CleanPrimary else Color.Transparent,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .height(36.dp)
                            .testTag("monthly_volume_mode_bar")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.BarChart,
                                contentDescription = "Monthly Bar Mode",
                                tint = if (isBar) Color.White else CleanTextSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "Bar",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isBar) Color.White else CleanTextSecondary
                            )
                        }
                    }

                    val isLine = chartMode == MonthlyChartMode.LINE
                    Surface(
                        onClick = { chartMode = MonthlyChartMode.LINE },
                        shape = RoundedCornerShape(9.dp),
                        color = if (isLine) CleanSecondary else Color.Transparent,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .height(36.dp)
                            .testTag("monthly_volume_mode_line")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ShowChart,
                                contentDescription = "Monthly Line Mode",
                                tint = if (isLine) Color.White else CleanTextSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "Line",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isLine) Color.White else CleanTextSecondary
                            )
                        }
                    }
                }
            }

            // 2. Window Selector (6M vs 12M) + Legend
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MonthlyLegendDot(color = CleanPrimary, label = "Checkout")
                    MonthlyLegendDot(color = CleanSecondary, label = "POS")
                    MonthlyLegendDot(color = CleanSuccess, label = "Simulator")
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(6, 12).forEach { months ->
                        val selected = windowMonths == months
                        Surface(
                            onClick = { windowMonths = months },
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) CleanPrimaryContainer else CleanSurfaceVariant,
                            border = BorderStroke(1.dp, if (selected) CleanPrimary else CleanBorderSubtle),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("monthly_volume_window_${months}m")
                        ) {
                            Text(
                                text = "${months}M",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (selected) CleanPrimary else CleanTextSecondary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            // 3. Selected Month Crosshair Tooltip
            if (selectedPoint != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = CleanSurfaceSecondary,
                    border = BorderStroke(1.dp, CleanBorderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("monthly_volume_selected_tooltip")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = selectedPoint.fullMonthLabel,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = CleanTextPrimary
                            )
                            Text(
                                text = "${selectedPoint.transactionCount} tx • Checkout ${currencyFormatter.formatUsd(selectedPoint.checkoutVolumeUsd)} • POS ${currencyFormatter.formatUsd(selectedPoint.posVolumeUsd)} • Sim ${currencyFormatter.formatUsd(selectedPoint.simulatorVolumeUsd)}",
                                fontSize = 10.sp,
                                color = CleanTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = currencyFormatter.formatUsd(selectedPoint.totalVolumeUsd),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = CleanPrimary
                        )
                    }
                }
            }

            // 4. Interactive Chart Canvas
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .width(48.dp)
                        .fillMaxHeight()
                        .padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End
                ) {
                    Text(
                        text = formatCompactMonthlyUsd(chartMaxUsd),
                        fontSize = 9.sp,
                        color = CleanTextMuted,
                        modifier = Modifier.padding(end = 6.dp)
                    )
                    Text(
                        text = formatCompactMonthlyUsd(chartMaxUsd * 0.5),
                        fontSize = 9.sp,
                        color = CleanTextMuted,
                        modifier = Modifier.padding(end = 6.dp)
                    )
                    Text(
                        text = "$0",
                        fontSize = 9.sp,
                        color = CleanTextMuted,
                        modifier = Modifier.padding(end = 6.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    val primaryColor = CleanPrimary
                    val secondaryColor = CleanSecondary
                    val simColor = CleanSuccess
                    val gridColor = CleanBorderSubtle
                    val crosshairColor = CleanPrimary.copy(alpha = 0.45f)

                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight()
                            .testTag("monthly_volume_canvas")
                            .pointerInput(points) {
                                detectTapGestures { offset ->
                                    if (points.isNotEmpty() && size.width > 0) {
                                        val idx = ((offset.x / size.width.toFloat()) * points.size)
                                            .toInt()
                                            .coerceIn(0, points.lastIndex)
                                        selectedMonthIndex = idx
                                    }
                                }
                            }
                            .pointerInput(points) {
                                detectHorizontalDragGestures { change, _ ->
                                    if (points.isNotEmpty() && size.width > 0) {
                                        val idx = ((change.position.x / size.width.toFloat()) * points.size)
                                            .toInt()
                                            .coerceIn(0, points.lastIndex)
                                        selectedMonthIndex = idx
                                    }
                                }
                            }
                    ) {
                        val chartWidth = size.width
                        val chartHeight = size.height
                        if (chartWidth <= 0f || chartHeight <= 0f || points.isEmpty()) return@Canvas

                        val topPad = 10.dp.toPx()
                        val bottomPad = 6.dp.toPx()
                        val usableHeight = (chartHeight - topPad - bottomPad).coerceAtLeast(1f)
                        val baselineY = topPad + usableHeight

                        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                        listOf(0f, 0.5f, 1f).forEach { fraction ->
                            val y = topPad + usableHeight * (1f - fraction)
                            drawLine(
                                color = gridColor,
                                start = Offset(0f, y),
                                end = Offset(chartWidth, y),
                                strokeWidth = 1.dp.toPx(),
                                pathEffect = if (fraction == 0f) null else dashEffect
                            )
                        }

                        val slotWidth = chartWidth / points.size.toFloat()

                        if (chartMode == MonthlyChartMode.BAR) {
                            val barWidth = (slotWidth * 0.56f).coerceIn(8.dp.toPx(), 28.dp.toPx())
                            points.forEachIndexed { idx, pt ->
                                val isSelected = idx == selectedMonthIndex
                                val centerX = slotWidth * idx + slotWidth / 2f
                                val leftX = centerX - barWidth / 2f

                                if (isSelected) {
                                    drawRoundRect(
                                        color = primaryColor.copy(alpha = 0.08f),
                                        topLeft = Offset(centerX - slotWidth * 0.44f, topPad - 4.dp.toPx()),
                                        size = Size(slotWidth * 0.88f, usableHeight + 8.dp.toPx()),
                                        cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                                    )
                                }

                                val totalRatio = (pt.totalVolumeUsd / chartMaxUsd).toFloat().coerceIn(0f, 1f)
                                val totalBarHeight = if (pt.totalVolumeUsd > 0.0) {
                                    (usableHeight * totalRatio).coerceAtLeast(4.dp.toPx())
                                } else {
                                    2.dp.toPx()
                                }

                                if (pt.totalVolumeUsd <= 0.0) {
                                    drawRoundRect(
                                        color = gridColor.copy(alpha = 0.55f),
                                        topLeft = Offset(leftX, baselineY - totalBarHeight),
                                        size = Size(barWidth, totalBarHeight),
                                        cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                                    )
                                } else {
                                    val simH = totalBarHeight * (pt.simulatorVolumeUsd / pt.totalVolumeUsd).toFloat()
                                    val posH = totalBarHeight * (pt.posVolumeUsd / pt.totalVolumeUsd).toFloat()
                                    val checkoutH = (totalBarHeight - simH - posH).coerceAtLeast(0f)

                                    var currentBottomY = baselineY

                                    if (simH > 0.5f) {
                                        drawRoundRect(
                                            color = if (isSelected) simColor else simColor.copy(alpha = 0.78f),
                                            topLeft = Offset(leftX, currentBottomY - simH),
                                            size = Size(barWidth, simH),
                                            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                                        )
                                        currentBottomY -= simH
                                    }

                                    if (posH > 0.5f) {
                                        drawRoundRect(
                                            color = if (isSelected) secondaryColor else secondaryColor.copy(alpha = 0.78f),
                                            topLeft = Offset(leftX, currentBottomY - posH),
                                            size = Size(barWidth, posH),
                                            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                                        )
                                        currentBottomY -= posH
                                    }

                                    if (checkoutH > 0.5f) {
                                        drawRoundRect(
                                            color = if (isSelected) primaryColor else primaryColor.copy(alpha = 0.85f),
                                            topLeft = Offset(leftX, currentBottomY - checkoutH),
                                            size = Size(barWidth, checkoutH),
                                            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                                        )
                                    }
                                }
                            }
                        } else {
                            // Smooth Line + Gradient Area Mode
                            val coords = points.mapIndexed { idx, pt ->
                                val x = slotWidth * idx + slotWidth / 2f
                                val ratio = (pt.totalVolumeUsd / chartMaxUsd).toFloat().coerceIn(0f, 1f)
                                val y = baselineY - (usableHeight * ratio)
                                Offset(x, y)
                            }

                            val selectedCoord = coords.getOrNull(selectedMonthIndex)
                            if (selectedCoord != null) {
                                drawLine(
                                    color = crosshairColor,
                                    start = Offset(selectedCoord.x, topPad),
                                    end = Offset(selectedCoord.x, baselineY),
                                    strokeWidth = 1.5.dp.toPx(),
                                    pathEffect = dashEffect
                                )
                            }

                            if (coords.size >= 2) {
                                val linePath = Path().apply {
                                    moveTo(coords.first().x, coords.first().y)
                                    for (i in 0 until coords.lastIndex) {
                                        val p0 = coords[i]
                                        val p1 = coords[i + 1]
                                        val midX = (p0.x + p1.x) / 2f
                                        cubicTo(midX, p0.y, midX, p1.y, p1.x, p1.y)
                                    }
                                }

                                val areaPath = Path().apply {
                                    addPath(linePath)
                                    lineTo(coords.last().x, baselineY)
                                    lineTo(coords.first().x, baselineY)
                                    close()
                                }

                                drawPath(
                                    path = areaPath,
                                    brush = Brush.verticalGradient(
                                        colors = listOf(
                                            secondaryColor.copy(alpha = 0.28f),
                                            secondaryColor.copy(alpha = 0.02f)
                                        ),
                                        startY = topPad,
                                        endY = baselineY
                                    )
                                )

                                drawPath(
                                    path = linePath,
                                    color = secondaryColor,
                                    style = Stroke(
                                        width = 2.5.dp.toPx(),
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round
                                    )
                                )
                            }

                            coords.forEachIndexed { idx, ptOffset ->
                                val pt = points[idx]
                                val isSelected = idx == selectedMonthIndex
                                if (pt.totalVolumeUsd > 0.0 || isSelected) {
                                    if (isSelected) {
                                        drawCircle(
                                            color = secondaryColor.copy(alpha = 0.22f),
                                            radius = 9.dp.toPx(),
                                            center = ptOffset
                                        )
                                    }
                                    drawCircle(
                                        color = Color.White,
                                        radius = if (isSelected) 5.5.dp.toPx() else 3.5.dp.toPx(),
                                        center = ptOffset
                                    )
                                    drawCircle(
                                        color = if (isSelected) primaryColor else secondaryColor,
                                        radius = if (isSelected) 4.dp.toPx() else 2.5.dp.toPx(),
                                        center = ptOffset
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 5. X-Axis Month Labels
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 48.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val labelIndices = remember(points.size) {
                    when {
                        points.size <= 6 -> points.indices.toList()
                        else -> points.indices.filter { it % 2 == 0 || it == points.lastIndex }
                    }
                }
                labelIndices.forEach { idx ->
                    val pt = points[idx]
                    val isSel = idx == selectedMonthIndex
                    Text(
                        text = pt.shortMonthLabel,
                        fontSize = 10.sp,
                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                        color = if (isSel) CleanPrimary else CleanTextMuted
                    )
                }
            }

            HorizontalDivider(color = CleanBorderSubtle)

            // 6. KPI Summary Strip or Empty State
            if (summary.totalTransactionCount == 0) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = CleanSurfaceVariant,
                    border = BorderStroke(1.dp, CleanBorderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("monthly_volume_empty_banner")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "No monthly Room transactions yet",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = CleanTextPrimary
                            )
                            Text(
                                text = "Run a checkout, POS scan, or simulator payment to populate.",
                                fontSize = 10.sp,
                                color = CleanTextMuted
                            )
                        }
                        if (onSeedSampleSales != null) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = onSeedSampleSales,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CleanPrimaryContainer,
                                    contentColor = CleanPrimary
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("monthly_volume_seed_btn")
                            ) {
                                Text(
                                    text = "Seed Sample",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MonthlyVolumeKpiTile(
                        title = "Peak Month",
                        value = summary.peakMonth?.let {
                            "${it.shortMonthLabel} (${formatCompactMonthlyUsd(it.totalVolumeUsd)})"
                        } ?: "—",
                        modifier = Modifier.weight(1f)
                    )
                    MonthlyVolumeKpiTile(
                        title = "Monthly Avg",
                        value = currencyFormatter.formatUsd(summary.averageMonthlyVolumeUsd),
                        modifier = Modifier.weight(1f)
                    )
                    MonthlyVolumeKpiTile(
                        title = "Room Records",
                        value = "${summary.totalTransactionCount} (${summary.activeMonthsCount}M)",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun MonthlyLegendDot(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = CleanTextSecondary
        )
    }
}

@Composable
private fun MonthlyVolumeKpiTile(
    title: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = CleanSurfaceVariant,
        border = BorderStroke(1.dp, CleanBorderSubtle)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title.uppercase(),
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                color = CleanTextMuted,
                letterSpacing = 0.5.sp
            )
            Text(
                text = value,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = CleanTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun formatCompactMonthlyUsd(value: Double): String {
    return when {
        value >= 1_000_000 -> String.format(Locale.US, "$%.1fM", value / 1_000_000.0)
        value >= 1_000 -> String.format(Locale.US, "$%.1fk", value / 1_000.0)
        else -> "$${value.roundToInt()}"
    }
}
