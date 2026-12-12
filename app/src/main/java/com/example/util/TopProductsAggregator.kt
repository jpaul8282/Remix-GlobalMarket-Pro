package com.example.util

import com.example.data.SalesTransactionEntity
import com.example.data.TerminalTransactionLogEntity
import com.example.data.TransactionLogEntity
import java.util.Locale

data class TopProductPerformance(
    val productKey: String,
    val productName: String,
    val productSku: String,
    val unitsSold: Int,
    val totalRevenueUsd: Double,
    val orderCount: Int,
    val revenueSharePercent: Double
)

data class TopProductsSummary(
    val topProducts: List<TopProductPerformance>,
    val totalProductRevenueUsd: Double,
    val totalUnitsSold: Int
)

/**
 * Pure-Kotlin aggregator ranking top-performing products by revenue USD and units sold
 * across POS terminal logs, sales transaction summaries, and scanned item logs,
 * while excluding payout mirrors and refunded/voided/canceled records.
 */
object TopProductsAggregator {

    private val NON_REALIZED_STATUSES = setOf("REFUNDED", "VOIDED", "FAILED", "CANCELED")
    private val PAYOUT_TERMINALS = setOf("PAYOUT-TERMINAL", "STRIPE-PAYOUT-API")
    private val QUANTITY_PREFIX_REGEX = Regex("^(\\d+)\\s*[x×]\\s+(.+)$", RegexOption.IGNORE_CASE)

    private data class MutableProductAcc(
        val key: String,
        val name: String,
        val sku: String,
        var unitsSold: Int = 0,
        var totalRevenueUsd: Double = 0.0,
        var orderCount: Int = 0
    )

    fun aggregate(
        terminalLogs: List<TerminalTransactionLogEntity>,
        salesTransactions: List<SalesTransactionEntity> = emptyList(),
        transactionLogs: List<TransactionLogEntity> = emptyList(),
        maxItems: Int = 5,
        sortByUnits: Boolean = false
    ): TopProductsSummary {
        val accMap = linkedMapOf<String, MutableProductAcc>()
        val coveredRefs = mutableSetOf<String>()

        // 1. Direct SKU-level terminal sale logs (highest fidelity)
        terminalLogs.filter { log ->
            val typeUpper = log.transactionType.uppercase(Locale.US)
            val statusUpper = log.status.uppercase(Locale.US)
            (typeUpper == "SALE" || typeUpper == "PAYMENT") &&
                log.terminalId !in PAYOUT_TERMINALS &&
                statusUpper !in NON_REALIZED_STATUSES &&
                log.amountInUsd > 0.0 &&
                !log.productName.isNullOrBlank()
        }.forEach { log ->
            if (log.referenceCode.isNotBlank()) {
                coveredRefs += log.referenceCode
            }
            val rawName = log.productName.orEmpty().trim()
            val rawSku = log.productSku?.trim().orEmpty().ifBlank { buildFallbackSku(rawName) }
            val key = rawSku.uppercase(Locale.US)
            val qty = log.quantity.coerceAtLeast(1)

            val entry = accMap.getOrPut(key) {
                MutableProductAcc(
                    key = key,
                    name = rawName,
                    sku = rawSku
                )
            }
            entry.unitsSold += qty
            entry.totalRevenueUsd += log.amountInUsd
            entry.orderCount += 1
        }

        // 2. Sales transactions not already itemized in terminalLogs
        salesTransactions.filter { sale ->
            val statusUpper = sale.paymentStatus.uppercase(Locale.US)
            sale.terminalId !in PAYOUT_TERMINALS &&
                sale.transactionReference !in coveredRefs &&
                !sale.customerName.startsWith("Payout (") &&
                !sale.customerName.startsWith("Stripe Payout:") &&
                statusUpper !in NON_REALIZED_STATUSES &&
                sale.amountInUsd > 0.0 &&
                sale.itemsSummary.isNotBlank()
        }.forEach { sale ->
            val parsedItems = parseItemsSummary(sale.itemsSummary)
            if (parsedItems.isNotEmpty()) {
                val totalUnits = parsedItems.sumOf { it.second }.coerceAtLeast(1)
                parsedItems.forEach { (itemName, qty) ->
                    val sku = buildFallbackSku(itemName)
                    val key = sku.uppercase(Locale.US)
                    val allocatedUsd = sale.amountInUsd * (qty.toDouble() / totalUnits.toDouble())
                    val entry = accMap.getOrPut(key) {
                        MutableProductAcc(
                            key = key,
                            name = itemName,
                            sku = sku
                        )
                    }
                    entry.unitsSold += qty
                    entry.totalRevenueUsd += allocatedUsd
                    entry.orderCount += 1
                }
            }
        }

        // 3. Fallback to TransactionLogEntity (scanned/checkout titles) if no SKU rows exist yet
        if (accMap.isEmpty()) {
            transactionLogs.filter { log ->
                val typeUpper = log.logType.uppercase(Locale.US)
                val statusUpper = log.status.uppercase(Locale.US)
                (typeUpper == "SCANNED_ITEM" || typeUpper == "PAYMENT" || typeUpper == "WEB_CHECKOUT") &&
                    statusUpper !in NON_REALIZED_STATUSES &&
                    log.amountInUsd > 0.0 &&
                    log.title.isNotBlank()
            }.forEach { log ->
                val cleanName = log.title.trim()
                val sku = log.referenceCode.ifBlank { buildFallbackSku(cleanName) }
                val key = cleanName.uppercase(Locale.US)
                val entry = accMap.getOrPut(key) {
                    MutableProductAcc(
                        key = key,
                        name = cleanName,
                        sku = sku
                    )
                }
                entry.unitsSold += 1
                entry.totalRevenueUsd += log.amountInUsd
                entry.orderCount += 1
            }
        }

        val totalRevenueUsd = accMap.values.sumOf { it.totalRevenueUsd }
        val totalUnits = accMap.values.sumOf { it.unitsSold }

        val ranked = accMap.values
            .sortedWith(
                if (sortByUnits) {
                    compareByDescending<MutableProductAcc> { it.unitsSold }
                        .thenByDescending { it.totalRevenueUsd }
                } else {
                    compareByDescending<MutableProductAcc> { it.totalRevenueUsd }
                        .thenByDescending { it.unitsSold }
                }
            )
            .take(maxItems.coerceAtLeast(1))
            .map { acc ->
                val share = if (totalRevenueUsd > 0.0) {
                    (acc.totalRevenueUsd / totalRevenueUsd) * 100.0
                } else {
                    0.0
                }
                TopProductPerformance(
                    productKey = acc.key,
                    productName = acc.name,
                    productSku = acc.sku,
                    unitsSold = acc.unitsSold,
                    totalRevenueUsd = acc.totalRevenueUsd,
                    orderCount = acc.orderCount,
                    revenueSharePercent = share
                )
            }

        return TopProductsSummary(
            topProducts = ranked,
            totalProductRevenueUsd = totalRevenueUsd,
            totalUnitsSold = totalUnits
        )
    }

    private fun parseItemsSummary(summary: String): List<Pair<String, Int>> {
        return summary.split(",", "+")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .map { token ->
                val match = QUANTITY_PREFIX_REGEX.matchEntire(token)
                if (match != null) {
                    val qty = match.groupValues[1].toIntOrNull()?.coerceAtLeast(1) ?: 1
                    val name = match.groupValues[2].trim()
                    name to qty
                } else {
                    token to 1
                }
            }
    }

    private fun buildFallbackSku(name: String): String {
        val clean = name.uppercase(Locale.US).replace(Regex("[^A-Z0-9]+"), "-")
            .trim('-')
            .take(12)
        return if (clean.isBlank()) "SKU-ITEM" else "SKU-$clean"
    }
}
