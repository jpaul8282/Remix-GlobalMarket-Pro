package com.example.data

import com.google.mlkit.vision.barcode.common.Barcode
import org.json.JSONObject
import java.net.URLDecoder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

/**
 * Result of parsing an ML Kit QR code or retail barcode payload against the terminal SKU catalog.
 */
data class ResolvedSkuScan(
    val sku: String,
    val barcode: String,
    val rawPayload: String,
    val formatName: String,
    val productName: String,
    val category: String,
    val unitPriceUsd: Double,
    val currencyCode: String,
    val quantity: Int,
    val availableStock: Int,
    val inventoryProductId: Long?,
    val isCatalogMatch: Boolean,
    val isPayout: Boolean = false,
    val customerOrRecipient: String = "Walk-in Customer",
    val country: String = "United States"
)

/**
 * Line item currently queued in the Sales Terminal checkout cart.
 */
data class TerminalCartItem(
    val sku: String,
    val barcode: String,
    val name: String,
    val category: String,
    val unitPriceUsd: Double,
    val quantity: Int = 1,
    val availableStock: Int = 99,
    val inventoryProductId: Long? = null,
    val isCatalogMatch: Boolean = true,
    val lastAddedTimestamp: Long = System.currentTimeMillis()
) {
    val lineSubtotalUsd: Double
        get() = round(unitPriceUsd * quantity * 100.0) / 100.0
}

/**
 * Pure Kotlin parser & catalog resolver for ML Kit QR codes and retail barcodes.
 *
 * Supports:
 * - Direct inventory SKU codes: "POS-DOCK-101", "POS-NFC-202", "POS-PRN-303", "POS-TERM-404", "POS-PPR-505"
 * - Direct UPC/EAN/Code128 barcodes matching catalog items: "012345678905", "5901234123457", "SKU-GLB-PRO-99"
 * - Prefixed SKU QR payloads: "SKU:POS-DOCK-101", "SKU:POS-NFC-202?qty=2"
 * - Deep link / HTTPS QR payloads: "glaba://sku/POS-TERM-404?qty=2", "https://glaba.pro/sku/POS-PRN-303?qty=1&c=EUR"
 * - JSON SKU payloads: {"sku":"POS-DOCK-101","qty":2,"name":"Terminal Dock","price":49.00}
 * - Key-value SKU payloads: "sku=POS-DOCK-101;qty=2;price=49.00"
 */
object ProductSkuQrResolver {

    fun formatNameFor(format: Int): String = when (format) {
        Barcode.FORMAT_QR_CODE -> "QR Code"
        Barcode.FORMAT_UPC_A -> "UPC-A"
        Barcode.FORMAT_UPC_E -> "UPC-E"
        Barcode.FORMAT_EAN_13 -> "EAN-13"
        Barcode.FORMAT_EAN_8 -> "EAN-8"
        Barcode.FORMAT_CODE_128 -> "Code 128"
        Barcode.FORMAT_CODE_39 -> "Code 39"
        Barcode.FORMAT_DATA_MATRIX -> "Data Matrix"
        else -> "Barcode"
    }

    fun buildSkuQrPayload(sku: String, quantity: Int = 1): String {
        val cleanSku = sku.trim().uppercase(Locale.US)
        return if (quantity > 1) {
            "glaba://sku/$cleanSku?qty=$quantity"
        } else {
            "glaba://sku/$cleanSku"
        }
    }

    fun resolve(
        rawPayload: String,
        format: Int = Barcode.FORMAT_QR_CODE,
        catalog: List<InventoryProductEntity> = emptyList(),
        forcedPayout: Boolean? = null
    ): ResolvedSkuScan {
        val clean = rawPayload.trim()
        val formatLabel = formatNameFor(format)

        var extractedSku: String? = null
        var extractedName: String? = null
        var extractedPrice: Double? = null
        var extractedCurrency: String? = null
        var extractedQty = 1
        var isPayout = forcedPayout ?: (
            clean.startsWith("PAYOUT", ignoreCase = true) ||
                clean.contains("payout", ignoreCase = true) ||
                clean.contains("disburse", ignoreCase = true)
            )

        // 1. JSON payload parsing: {"sku":"POS-DOCK-101","qty":2,"name":"...","price":49.0}
        if (clean.startsWith("{") && clean.endsWith("}")) {
            try {
                val json = JSONObject(clean)
                extractedSku = json.optString("sku").trim().ifEmpty {
                    json.optString("code").trim().ifEmpty { null }
                }
                extractedName = json.optString("name").trim().ifEmpty { null }
                if (json.has("price") && !json.isNull("price")) {
                    extractedPrice = json.optDouble("price").takeIf { !it.isNaN() && it > 0.0 }
                }
                extractedQty = json.optInt("qty", json.optInt("quantity", 1)).coerceIn(1, 999)
                extractedCurrency = json.optString("currency").trim().uppercase(Locale.US).ifEmpty { null }
            } catch (_: Exception) {
                // Fall through to structured string parsing
            }
        }

        // 2. URI / Deep-link QR parsing: glaba://sku/POS-DOCK-101?qty=2 or https://glaba.pro/sku/...
        if (extractedSku == null && (clean.contains("://") || clean.startsWith("glaba.pro", ignoreCase = true))) {
            val normalizedUrl = if (clean.contains("://")) clean else "https://$clean"
            val queryParams = parseQueryParams(normalizedUrl)
            val pathBeforeQuery = normalizedUrl.substringBefore("?").trimEnd('/')
            val lastSegment = pathBeforeQuery.substringAfterLast('/')

            extractedSku = queryParams["sku"]?.ifBlank { null }
                ?: if (pathBeforeQuery.contains("/sku/", ignoreCase = true) && lastSegment.isNotBlank()) {
                    lastSegment
                } else {
                    null
                }
            extractedQty = (queryParams["qty"] ?: queryParams["quantity"])?.toIntOrNull()?.coerceIn(1, 999) ?: 1
            extractedPrice = (queryParams["price"] ?: queryParams["amount"])?.toDoubleOrNull()?.takeIf { it > 0.0 }
            extractedName = queryParams["name"]?.ifBlank { null }
            extractedCurrency = (queryParams["c"] ?: queryParams["currency"])?.uppercase(Locale.US)?.ifBlank { null }
            if (clean.contains("payout", ignoreCase = true) && forcedPayout == null) {
                isPayout = true
            }
        }

        // 3. Prefixed SKU format: "SKU:POS-DOCK-101" or "SKU:POS-DOCK-101?qty=2"
        if (extractedSku == null && clean.startsWith("SKU:", ignoreCase = true)) {
            val body = clean.substring(4).trim()
            val skuPart = body.substringBefore("?").substringBefore(";").trim()
            if (skuPart.isNotBlank()) {
                extractedSku = skuPart
            }
            val params = parseQueryParams("https://local/?${body.substringAfter('?', "").replace(';', '&')}")
            extractedQty = (params["qty"] ?: params["quantity"])?.toIntOrNull()?.coerceIn(1, 999) ?: 1
            extractedPrice = (params["price"] ?: params["amount"])?.toDoubleOrNull()?.takeIf { it > 0.0 }
            extractedName = params["name"]?.ifBlank { null }
            extractedCurrency = (params["c"] ?: params["currency"])?.uppercase(Locale.US)?.ifBlank { null }
        }

        // 4. Key-value format: "sku=POS-DOCK-101;qty=2;price=49.0"
        if (extractedSku == null && clean.contains("sku=", ignoreCase = true)) {
            val normalizedParams = clean.replace(';', '&').replace(',', '&')
            val params = parseQueryParams("https://local/?$normalizedParams")
            extractedSku = params["sku"]?.ifBlank { null }
            extractedQty = (params["qty"] ?: params["quantity"])?.toIntOrNull()?.coerceIn(1, 999) ?: 1
            extractedPrice = (params["price"] ?: params["amount"])?.toDoubleOrNull()?.takeIf { it > 0.0 }
            extractedName = params["name"]?.ifBlank { null }
            extractedCurrency = (params["c"] ?: params["currency"])?.uppercase(Locale.US)?.ifBlank { null }
        }

        // 5. Lookup against Room InventoryProductEntity catalog by SKU or barcode
        val candidateSku = extractedSku ?: clean
        val catalogMatch = catalog.firstOrNull { product ->
            product.sku.equals(candidateSku, ignoreCase = true) ||
                product.barcode.equals(candidateSku, ignoreCase = true) ||
                product.sku.equals(clean, ignoreCase = true) ||
                product.barcode.equals(clean, ignoreCase = true)
        }

        if (catalogMatch != null) {
            return ResolvedSkuScan(
                sku = catalogMatch.sku,
                barcode = catalogMatch.barcode.ifBlank { catalogMatch.sku },
                rawPayload = clean,
                formatName = formatLabel,
                productName = catalogMatch.name,
                category = catalogMatch.category,
                unitPriceUsd = extractedPrice ?: catalogMatch.price,
                currencyCode = extractedCurrency ?: catalogMatch.currency,
                quantity = extractedQty,
                availableStock = catalogMatch.stockQuantity,
                inventoryProductId = catalogMatch.id,
                isCatalogMatch = true,
                isPayout = isPayout,
                customerOrRecipient = if (isPayout) "Merchant Settlement" else "POS Terminal Sale",
                country = countryForCurrency(extractedCurrency ?: catalogMatch.currency)
            )
        }

        // 6. Storefront checkout QR fallback (e.g., glaba://glaba.pro/pay?m=... or https://glaba.pro/pay?...)
        if (com.example.util.GlabaLinkRouter.isGlabaUrl(clean)) {
            val params = parseQueryParams(clean)
            val currencyCode = extractedCurrency ?: params["c"]?.uppercase(Locale.US) ?: "USD"
            val promoCode = params["code"]?.uppercase(Locale.US) ?: "STANDARD"
            val merchant = params["m"] ?: "org_6RsNhnGbSQ3s7rFPAoYfQjA"
            val discountPercent = when (promoCode) {
                "GLOBAL15" -> 15
                "PARTNER25" -> 25
                "SUMMER2026" -> 20
                else -> 10
            }
            val unitPrice = extractedPrice ?: round(49.99 * (1.0 - discountPercent / 100.0) * 100.0) / 100.0
            val derivedSku = (extractedSku ?: "GLB-$promoCode").uppercase(Locale.US)
            return ResolvedSkuScan(
                sku = derivedSku,
                barcode = clean,
                rawPayload = clean,
                formatName = if (format == Barcode.FORMAT_QR_CODE) "Glaba QR Link" else formatLabel,
                productName = extractedName ?: "Glaba Storefront ($currencyCode • $promoCode)",
                category = "Storefront QR",
                unitPriceUsd = unitPrice,
                currencyCode = currencyCode,
                quantity = extractedQty,
                availableStock = 99,
                inventoryProductId = null,
                isCatalogMatch = false,
                isPayout = isPayout,
                customerOrRecipient = if (isPayout) "Payout to Merchant $merchant" else "Elena Rostova ($merchant)",
                country = countryForCurrency(currencyCode)
            )
        }

        // 7. Generic unlisted SKU / barcode fallback
        val sanitizedSku = sanitizeSkuCode(extractedSku ?: clean)
        val detectedCurrency = extractedCurrency ?: when {
            clean.contains("EUR", ignoreCase = true) -> "EUR"
            clean.contains("GBP", ignoreCase = true) -> "GBP"
            clean.contains("JPY", ignoreCase = true) -> "JPY"
            clean.contains("CNY", ignoreCase = true) -> "CNY"
            else -> "USD"
        }
        val regexAmount = Regex("(?:amount|price|payout|usd)[:=]\\s*\\$?([0-9]+(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
            .find(clean)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
        val unitPrice = extractedPrice ?: regexAmount?.takeIf { it > 0.0 } ?: deterministicPrice(clean)

        return ResolvedSkuScan(
            sku = sanitizedSku,
            barcode = clean,
            rawPayload = clean,
            formatName = formatLabel,
            productName = extractedName ?: if (isPayout) {
                "Merchant Payout (${sanitizedSku.take(16)})"
            } else {
                "Scanned SKU ($sanitizedSku)"
            },
            category = if (isPayout) "Payout" else "Custom SKU",
            unitPriceUsd = unitPrice,
            currencyCode = detectedCurrency,
            quantity = extractedQty,
            availableStock = 99,
            inventoryProductId = null,
            isCatalogMatch = false,
            isPayout = isPayout,
            customerOrRecipient = if (isPayout) "Merchant Settlement #$sanitizedSku" else "POS Terminal Sale",
            country = countryForCurrency(detectedCurrency)
        )
    }

    private fun parseQueryParams(url: String): Map<String, String> {
        val query = url.substringAfter('?', "")
        if (query.isBlank()) return emptyMap()
        val map = mutableMapOf<String, String>()
        query.split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val key = decodeParam(pair.substringBefore('=')).lowercase(Locale.US)
            val value = decodeParam(pair.substringAfter('=', ""))
            if (key.isNotBlank()) {
                map[key] = value
            }
        }
        return map
    }

    private fun decodeParam(raw: String): String = try {
        URLDecoder.decode(raw, "UTF-8").trim()
    } catch (_: Exception) {
        raw.trim()
    }

    private fun sanitizeSkuCode(raw: String): String {
        val normalized = raw.trim()
            .uppercase(Locale.US)
            .replace(Regex("[^A-Z0-9\\-_]"), "-")
            .replace(Regex("-+"), "-")
            .trim('-')
        return if (normalized.isBlank()) "SKU-SCAN" else normalized.take(24)
    }

    private fun deterministicPrice(seed: String): Double {
        val hash = abs(seed.hashCode())
        val dollars = 15.0 + (hash % 135)
        val cents = (hash % 100) / 100.0
        return round((dollars + cents) * 100.0) / 100.0
    }

    private fun countryForCurrency(currencyCode: String): String = when (currencyCode.uppercase(Locale.US)) {
        "EUR" -> "Germany"
        "GBP" -> "United Kingdom"
        "JPY" -> "Japan"
        "CNY" -> "China"
        "CAD" -> "Canada"
        "AUD" -> "Australia"
        else -> "United States"
    }
}
