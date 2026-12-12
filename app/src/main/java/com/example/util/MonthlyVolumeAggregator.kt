package com.example.util

import com.example.data.SalesTransactionEntity
import com.example.data.SimulatedPaymentEntity
import com.example.data.TransactionEntity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class MonthlyTransactionVolumePoint(
    val monthKey: String,
    val shortMonthLabel: String,
    val fullMonthLabel: String,
    val checkoutVolumeUsd: Double,
    val posVolumeUsd: Double,
    val simulatorVolumeUsd: Double,
    val totalVolumeUsd: Double,
    val transactionCount: Int
)

data class MonthlyTransactionVolumeSummary(
    val points: List<MonthlyTransactionVolumePoint>,
    val totalVolumeUsd: Double,
    val maxMonthlyVolumeUsd: Double,
    val averageMonthlyVolumeUsd: Double,
    val peakMonth: MonthlyTransactionVolumePoint?,
    val totalTransactionCount: Int,
    val activeMonthsCount: Int,
    val momDeltaPercent: Double?
)

/**
 * Aggregates Room database transaction tables ([TransactionEntity], [SalesTransactionEntity],
 * and [SimulatedPaymentEntity]) into continuous monthly buckets (in USD), excluding payout mirrors
 * and non-realized records while deduplicating simulator entries across tables.
 */
object MonthlyVolumeAggregator {

    private val NON_REALIZED_STATUSES = setOf("REFUNDED", "VOIDED", "FAILED", "CANCELED")

    fun buildMonthlyVolume(
        transactions: List<TransactionEntity>,
        salesTransactions: List<SalesTransactionEntity> = emptyList(),
        simulatedPayments: List<SimulatedPaymentEntity> = emptyList(),
        windowMonths: Int = 6,
        nowMs: Long = System.currentTimeMillis()
    ): MonthlyTransactionVolumeSummary {
        val safeMonths = windowMonths.coerceIn(3, 24)
        val keyFormat = SimpleDateFormat("yyyy-MM", Locale.US)
        val shortFormat = SimpleDateFormat("MMM", Locale.US)
        val fullFormat = SimpleDateFormat("MMMM yyyy", Locale.US)

        val simulatedSubscriptionIds = simulatedPayments
            .map { "sim_${it.targetCurrency.lowercase(Locale.US)}_${it.referenceCode}" }
            .toSet()

        val validCheckoutTx = transactions.filterNot { tx ->
            tx.customerName.startsWith("Payout (") ||
                tx.customerName.startsWith("Stripe Payout:") ||
                tx.stripeSubscriptionId.startsWith("po_") ||
                tx.stripeSubscriptionId in simulatedSubscriptionIds ||
                tx.stripeSubscriptionId.startsWith("sim_") ||
                tx.amountInUsd <= 0.0
        }

        val validPosSales = salesTransactions.filter { sale ->
            sale.terminalId != "PAYOUT-TERMINAL" &&
                sale.terminalId != "STRIPE-PAYOUT-API" &&
                sale.paymentStatus.uppercase(Locale.US) !in NON_REALIZED_STATUSES &&
                sale.amountInUsd > 0.0
        }

        val validSimulatedPayments = simulatedPayments.filter { it.amountUsd > 0.0 }

        // Fallback for legacy simulator TransactionEntity rows when SimulatedPaymentEntity is empty
        val legacySimTx = if (simulatedPayments.isEmpty()) {
            transactions.filter { tx ->
                tx.stripeSubscriptionId.startsWith("sim_") && tx.amountInUsd > 0.0
            }
        } else {
            emptyList()
        }

        val newestTimestamp = maxOf(
            nowMs,
            validCheckoutTx.maxOfOrNull { it.timestamp } ?: 0L,
            validPosSales.maxOfOrNull { it.timestamp } ?: 0L,
            validSimulatedPayments.maxOfOrNull { it.timestampMs } ?: 0L,
            legacySimTx.maxOfOrNull { it.timestamp } ?: 0L
        )

        val endCal = Calendar.getInstance().apply {
            timeInMillis = newestTimestamp
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        val checkoutByMonth = validCheckoutTx.groupBy { keyFormat.format(Date(it.timestamp)) }
        val posByMonth = validPosSales.groupBy { keyFormat.format(Date(it.timestamp)) }
        val simByMonth = validSimulatedPayments.groupBy { keyFormat.format(Date(it.timestampMs)) }
        val legacySimByMonth = legacySimTx.groupBy { keyFormat.format(Date(it.timestamp)) }

        val points = mutableListOf<MonthlyTransactionVolumePoint>()
        for (offset in (safeMonths - 1) downTo 0) {
            val monthCal = (endCal.clone() as Calendar).apply {
                add(Calendar.MONTH, -offset)
            }
            val date = monthCal.time
            val monthKey = keyFormat.format(date)

            val monthCheckouts = checkoutByMonth[monthKey].orEmpty()
            val monthPos = posByMonth[monthKey].orEmpty()
            val monthSim = simByMonth[monthKey].orEmpty()
            val monthLegacySim = legacySimByMonth[monthKey].orEmpty()

            val checkoutUsd = monthCheckouts.sumOf { it.amountInUsd }
            val posUsd = monthPos.sumOf { it.amountInUsd }
            val simUsd = monthSim.sumOf { it.amountUsd } + monthLegacySim.sumOf { it.amountInUsd }
            val totalUsd = checkoutUsd + posUsd + simUsd

            points.add(
                MonthlyTransactionVolumePoint(
                    monthKey = monthKey,
                    shortMonthLabel = shortFormat.format(date),
                    fullMonthLabel = fullFormat.format(date),
                    checkoutVolumeUsd = checkoutUsd,
                    posVolumeUsd = posUsd,
                    simulatorVolumeUsd = simUsd,
                    totalVolumeUsd = totalUsd,
                    transactionCount = monthCheckouts.size + monthPos.size + monthSim.size + monthLegacySim.size
                )
            )
        }

        val totalVolume = points.sumOf { it.totalVolumeUsd }
        val maxMonthly = points.maxOfOrNull { it.totalVolumeUsd } ?: 0.0
        val totalOrders = points.sumOf { it.transactionCount }
        val activeMonths = points.count { it.transactionCount > 0 }
        val avgMonthly = if (points.isNotEmpty()) totalVolume / points.size else 0.0
        val peakMonth = points.filter { it.transactionCount > 0 }.maxByOrNull { it.totalVolumeUsd }

        val latest = points.lastOrNull()
        val previous = if (points.size >= 2) points[points.lastIndex - 1] else null
        val momDelta = if (latest != null && previous != null && previous.totalVolumeUsd > 0.0) {
            ((latest.totalVolumeUsd - previous.totalVolumeUsd) / previous.totalVolumeUsd) * 100.0
        } else {
            null
        }

        return MonthlyTransactionVolumeSummary(
            points = points,
            totalVolumeUsd = totalVolume,
            maxMonthlyVolumeUsd = maxMonthly,
            averageMonthlyVolumeUsd = avgMonthly,
            peakMonth = peakMonth,
            totalTransactionCount = totalOrders,
            activeMonthsCount = activeMonths,
            momDeltaPercent = momDelta
        )
    }
}
