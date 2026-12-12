package com.example.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Inventory2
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.SalesTransactionEntity
import com.example.data.TerminalTransactionLogEntity
import com.example.data.TransactionLogEntity
import com.example.ui.theme.CleanBorder
import com.example.ui.theme.CleanBorderSubtle
import com.example.ui.theme.CleanOrange
import com.example.ui.theme.CleanPrimary
import com.example.ui.theme.CleanPrimaryContainer
import com.example.ui.theme.CleanSecondary
import com.example.ui.theme.CleanSuccess
import com.example.ui.theme.CleanSurface
import com.example.ui.theme.CleanSurfaceSecondary
import com.example.ui.theme.CleanSurfaceVariant
import com.example.ui.theme.CleanTextMuted
import com.example.ui.theme.CleanTextPrimary
import com.example.ui.theme.CleanTextSecondary
import com.example.ui.theme.StripeIndigo
import com.example.util.CurrencyFormatter
import com.example.util.TopProductsAggregator
import java.util.Locale

enum class TopProductsMetric {
    REVENUE,
    UNITS
}

/**
 * Native Jetpack Compose Canvas visualization for top-performing products by revenue
 * or units sold, paired with ranked product rows and share percentages.
 */
@Composable
fun TopPerformingProductsCard(
    terminalLogs: List<TerminalTransactionLogEntity>,
    salesTransactions: List<SalesTransactionEntity>,
    transactionLogs: List<TransactionLogEntity>,
    currencyFormatter: CurrencyFormatter,
    modifier: Modifier = Modifier,
    onSeedSampleSales: (() -> Unit)? = null
) {
    var activeMetric by remember { mutableStateOf(TopProductsMetric.REVENUE) }

    val summary = remember(terminalLogs, salesTransactions, transactionLogs, activeMetric) {
        TopProductsAggregator.aggregate(
            terminalLogs = terminalLogs,
            salesTransactions = salesTransactions,
            transactionLogs = transactionLogs,
            maxItems = 5,
            sortByUnits = activeMetric == TopProductsMetric.UNITS
        )
    }

    val topProducts = summary.topProducts
    val maxMetricValue = remember(topProducts, activeMetric) {
        if (activeMetric == TopProductsMetric.REVENUE) {
            (topProducts.maxOfOrNull { it.totalRevenueUsd } ?: 1.0).coerceAtLeast(1.0)
        } else {
            (topProducts.maxOfOrNull { it.unitsSold.toDouble() } ?: 1.0).coerceAtLeast(1.0)
        }
    }

    val barPalette = remember {
        listOf(
            CleanPrimary,
            StripeIndigo,
            CleanSecondary,
            CleanSuccess,
            CleanOrange
        )
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("top_performing_products_card"),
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
            // Header + Metric Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "TOP-PERFORMING PRODUCTS",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = CleanTextMuted,
                        letterSpacing = 0.8.sp
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (topProducts.isNotEmpty()) {
                            "${currencyFormatter.formatUsd(summary.totalProductRevenueUsd)} • ${summary.totalUnitsSold} units"
                        } else {
                            "Product Sales Ranking"
                        },
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = CleanTextPrimary,
                        modifier = Modifier.testTag("top_products_header_summary")
                    )
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(CleanSurfaceVariant)
                        .border(BorderStroke(1.dp, CleanBorderSubtle), RoundedCornerShape(12.dp))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    val isRev = activeMetric == TopProductsMetric.REVENUE
                    Surface(
                        onClick = { activeMetric = TopProductsMetric.REVENUE },
                        shape = RoundedCornerShape(9.dp),
                        color = if (isRev) CleanPrimary else Color.Transparent,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .height(34.dp)
                            .testTag("top_products_metric_revenue")
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Revenue",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isRev) Color.White else CleanTextSecondary
                            )
                        }
                    }

                    val isUnits = activeMetric == TopProductsMetric.UNITS
                    Surface(
                        onClick = { activeMetric = TopProductsMetric.UNITS },
                        shape = RoundedCornerShape(9.dp),
                        color = if (isUnits) CleanPrimary else Color.Transparent,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .height(34.dp)
                            .testTag("top_products_metric_units")
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Units",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isUnits) Color.White else CleanTextSecondary
                            )
                        }
                    }
                }
            }

            if (topProducts.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CleanSurfaceVariant,
                    border = BorderStroke(1.dp, CleanBorderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("top_products_empty_state")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Inventory2,
                            contentDescription = "No product sales yet",
                            tint = CleanTextMuted,
                            modifier = Modifier.size(28.dp)
                        )
                        Text(
                            text = "No product sales recorded yet. Complete a terminal checkout or seed sample sales.",
                            fontSize = 12.sp,
                            color = CleanTextSecondary
                        )
                        if (onSeedSampleSales != null) {
                            Button(
                                onClick = onSeedSampleSales,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CleanPrimary,
                                    contentColor = Color.White
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("top_products_seed_button")
                            ) {
                                Text(
                                    text = "Seed Sample Sales",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    topProducts.forEachIndexed { index, product ->
                        val accentColor = barPalette[index % barPalette.size]
                        val targetFraction = if (activeMetric == TopProductsMetric.REVENUE) {
                            (product.totalRevenueUsd / maxMetricValue).toFloat().coerceIn(0.06f, 1f)
                        } else {
                            (product.unitsSold.toDouble() / maxMetricValue).toFloat().coerceIn(0.06f, 1f)
                        }
                        val animatedFraction by animateFloatAsState(
                            targetValue = targetFraction,
                            animationSpec = tween(durationMillis = 420),
                            label = "topProductBar_$index"
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("top_products_row_$index"),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = accentColor.copy(alpha = 0.14f),
                                        modifier = Modifier.size(24.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            if (index == 0) {
                                                Icon(
                                                    imageVector = Icons.Default.EmojiEvents,
                                                    contentDescription = "Top Product #1",
                                                    tint = accentColor,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                            } else {
                                                Text(
                                                    text = "${index + 1}",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = accentColor
                                                )
                                            }
                                        }
                                    }

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = product.productName,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = CleanTextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${product.productSku} • ${product.unitsSold} units • ${product.orderCount} orders",
                                            fontSize = 10.sp,
                                            color = CleanTextMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.width(8.dp))

                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = if (activeMetric == TopProductsMetric.REVENUE) {
                                            currencyFormatter.formatUsd(product.totalRevenueUsd)
                                        } else {
                                            "${product.unitsSold} sold"
                                        },
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = CleanTextPrimary
                                    )
                                    Text(
                                        text = String.format(Locale.US, "%.1f%% share", product.revenueSharePercent),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = accentColor
                                    )
                                }
                            }

                            // Native Compose Canvas Comparison Bar
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(10.dp)
                                    .testTag("top_products_bar_canvas_$index")
                            ) {
                                val corner = CornerRadius(size.height / 2f, size.height / 2f)
                                drawRoundRect(
                                    color = CleanSurfaceSecondary,
                                    topLeft = Offset.Zero,
                                    size = size,
                                    cornerRadius = corner
                                )
                                val fillWidth = (size.width * animatedFraction).coerceAtLeast(size.height)
                                drawRoundRect(
                                    brush = Brush.horizontalGradient(
                                        colors = listOf(accentColor, accentColor.copy(alpha = 0.72f))
                                    ),
                                    topLeft = Offset.Zero,
                                    size = Size(width = fillWidth, height = size.height),
                                    cornerRadius = corner
                                )
                            }
                        }

                        if (index < topProducts.lastIndex) {
                            HorizontalDivider(color = CleanBorderSubtle)
                        }
                    }
                }
            }
        }
    }
}
