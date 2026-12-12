package com.example.data

import android.content.Context
import android.os.Bundle
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

data class TrackedTerminalAnalyticsEvent(
    val eventName: String,
    val parameters: Map<String, Any>,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Abstraction for logging Sales Terminal interactions to Firebase Analytics.
 * Strictly avoids logging PII (card numbers, CVC, IBANs, raw emails, or customer names).
 */
interface SalesTerminalAnalyticsLogger {
    fun logEvent(eventName: String, params: Map<String, Any> = emptyMap())

    fun logTerminalScreenViewed(screenName: String, currencyCode: String) {
        logEvent(
            FirebaseAnalytics.Event.SCREEN_VIEW,
            mapOf(
                FirebaseAnalytics.Param.SCREEN_NAME to screenName.take(100),
                FirebaseAnalytics.Param.SCREEN_CLASS to "GlobalMarketProTerminal",
                "currency_code" to currencyCode.uppercase(Locale.US)
            )
        )
    }

    fun logCurrencySelected(
        currencyCode: String,
        region: String,
        exchangeRate: Double
    ) {
        logEvent(
            "terminal_currency_selected",
            mapOf(
                "currency_code" to currencyCode.uppercase(Locale.US),
                "currency_region" to region.take(40),
                "exchange_rate" to exchangeRate
            )
        )
    }

    fun logPaymentRailSelected(
        currencyCode: String,
        railId: String,
        railName: String,
        isInstant: Boolean
    ) {
        logEvent(
            "terminal_rail_selected",
            mapOf(
                "currency_code" to currencyCode.uppercase(Locale.US),
                "rail_id" to railId.take(40),
                "rail_name" to railName.take(60),
                "is_instant" to if (isInstant) 1L else 0L
            )
        )
    }

    fun logAmountUpdated(amountUsd: Double, source: String) {
        logEvent(
            "terminal_amount_updated",
            mapOf(
                "amount_usd" to amountUsd,
                "input_source" to source.take(40)
            )
        )
    }

    fun logFxRatesRefreshed(baseCurrency: String, isOnline: Boolean) {
        logEvent(
            "terminal_fx_refreshed",
            mapOf(
                "base_currency" to baseCurrency.uppercase(Locale.US),
                "is_online" to if (isOnline) 1L else 0L
            )
        )
    }

    fun logQrScannerOpened(skuMode: Boolean) {
        logEvent(
            "terminal_qr_scanner_opened",
            mapOf("sku_mode" to if (skuMode) 1L else 0L)
        )
    }

    fun logSkuAddedToTerminal(
        sku: String,
        category: String,
        quantity: Int,
        unitPriceUsd: Double,
        isCatalogMatch: Boolean,
        source: String
    ) {
        logEvent(
            FirebaseAnalytics.Event.ADD_TO_CART,
            mapOf(
                FirebaseAnalytics.Param.CURRENCY to "USD",
                FirebaseAnalytics.Param.VALUE to (unitPriceUsd * quantity),
                FirebaseAnalytics.Param.ITEM_ID to sku.take(40),
                FirebaseAnalytics.Param.ITEM_CATEGORY to category.take(40),
                FirebaseAnalytics.Param.QUANTITY to quantity.toLong(),
                "is_catalog_match" to if (isCatalogMatch) 1L else 0L,
                "source" to source.take(40)
            )
        )
        logEvent(
            "terminal_qr_sku_added",
            mapOf(
                "sku" to sku.take(40),
                "category" to category.take(40),
                "quantity" to quantity.toLong(),
                "unit_price_usd" to unitPriceUsd,
                "catalog_match" to if (isCatalogMatch) 1L else 0L,
                "source" to source.take(40)
            )
        )
    }

    fun logCartQuantityUpdated(sku: String, newQuantity: Int) {
        logEvent(
            "terminal_cart_qty_updated",
            mapOf(
                "sku" to sku.take(40),
                "new_quantity" to newQuantity.toLong()
            )
        )
    }

    fun logCartItemRemoved(sku: String) {
        logEvent(
            FirebaseAnalytics.Event.REMOVE_FROM_CART,
            mapOf(FirebaseAnalytics.Param.ITEM_ID to sku.take(40))
        )
    }

    fun logCartCleared(itemCount: Int, subtotalUsd: Double) {
        logEvent(
            "terminal_cart_cleared",
            mapOf(
                "item_count" to itemCount.toLong(),
                "subtotal_usd" to subtotalUsd
            )
        )
    }

    fun logSimulatorModalOpened(
        currencyCode: String,
        railId: String,
        amountUsd: Double,
        cartItemCount: Int
    ) {
        logEvent(
            "terminal_simulator_opened",
            mapOf(
                "currency_code" to currencyCode.uppercase(Locale.US),
                "rail_id" to railId.take(40),
                "amount_usd" to amountUsd,
                "cart_items" to cartItemCount.toLong()
            )
        )
        logEvent(
            FirebaseAnalytics.Event.BEGIN_CHECKOUT,
            mapOf(
                FirebaseAnalytics.Param.CURRENCY to currencyCode.uppercase(Locale.US),
                FirebaseAnalytics.Param.VALUE to amountUsd,
                "cart_items" to cartItemCount.toLong()
            )
        )
    }

    fun logTerminalCheckoutOpened(
        entryTab: String,
        currencyCode: String,
        amountUsd: Double,
        cartItemCount: Int
    ) {
        logEvent(
            "terminal_checkout_opened",
            mapOf(
                "entry_tab" to entryTab.take(30),
                "currency_code" to currencyCode.uppercase(Locale.US),
                "amount_usd" to amountUsd,
                "cart_items" to cartItemCount.toLong()
            )
        )
        logEvent(
            FirebaseAnalytics.Event.BEGIN_CHECKOUT,
            mapOf(
                FirebaseAnalytics.Param.CURRENCY to currencyCode.uppercase(Locale.US),
                FirebaseAnalytics.Param.VALUE to amountUsd,
                "entry_tab" to entryTab.take(30)
            )
        )
    }

    fun logAddPaymentInfo(
        currencyCode: String,
        amountLocalized: Double,
        paymentMethodCode: String,
        railName: String
    ) {
        logEvent(
            FirebaseAnalytics.Event.ADD_PAYMENT_INFO,
            mapOf(
                FirebaseAnalytics.Param.CURRENCY to currencyCode.uppercase(Locale.US),
                FirebaseAnalytics.Param.VALUE to amountLocalized,
                FirebaseAnalytics.Param.PAYMENT_TYPE to paymentMethodCode.take(40),
                "rail_name" to railName.take(60)
            )
        )
    }

    fun logPaymentSimulated(
        currencyCode: String,
        railId: String,
        amountUsd: Double,
        localizedAmount: Double,
        cartItemCount: Int,
        referenceCode: String
    ) {
        logEvent(
            "terminal_payment_simulated",
            mapOf(
                "currency_code" to currencyCode.uppercase(Locale.US),
                "rail_id" to railId.take(40),
                "amount_usd" to amountUsd,
                "localized_amount" to localizedAmount,
                "cart_items" to cartItemCount.toLong()
            )
        )
        logEvent(
            FirebaseAnalytics.Event.PURCHASE,
            mapOf(
                FirebaseAnalytics.Param.TRANSACTION_ID to referenceCode.take(60),
                FirebaseAnalytics.Param.CURRENCY to currencyCode.uppercase(Locale.US),
                FirebaseAnalytics.Param.VALUE to localizedAmount,
                FirebaseAnalytics.Param.PAYMENT_TYPE to railId.take(40)
            )
        )
    }

    fun logTerminalPurchaseSettled(
        transactionId: String,
        currencyCode: String,
        localizedAmount: Double,
        amountUsd: Double,
        paymentMethodCode: String,
        railName: String,
        cartItemCount: Int
    ) {
        logEvent(
            FirebaseAnalytics.Event.PURCHASE,
            mapOf(
                FirebaseAnalytics.Param.TRANSACTION_ID to transactionId.take(60),
                FirebaseAnalytics.Param.CURRENCY to currencyCode.uppercase(Locale.US),
                FirebaseAnalytics.Param.VALUE to localizedAmount,
                FirebaseAnalytics.Param.PAYMENT_TYPE to paymentMethodCode.take(40),
                "amount_usd" to amountUsd,
                "rail_name" to railName.take(60),
                "cart_items" to cartItemCount.toLong()
            )
        )
    }

    fun log3dsChallengeOutcome(outcome: String, currencyCode: String, railName: String) {
        logEvent(
            "terminal_3ds_challenge",
            mapOf(
                "outcome" to outcome.take(30),
                "currency_code" to currencyCode.uppercase(Locale.US),
                "rail_name" to railName.take(60)
            )
        )
    }

    fun logTerminalPaymentFailed(errorCode: String, currencyCode: String, flow: String) {
        logEvent(
            "terminal_payment_failed",
            mapOf(
                "error_code" to errorCode.take(40),
                "currency_code" to currencyCode.uppercase(Locale.US),
                "flow" to flow.take(40)
            )
        )
    }

    fun logPaymentSheetConfigChanged(settingName: String, settingValue: String) {
        logEvent(
            "terminal_paymentsheet_config",
            mapOf(
                "setting_name" to settingName.take(40),
                "setting_value" to settingValue.take(60)
            )
        )
    }

    fun logFeeBreakdownToggled(expanded: Boolean, currencyCode: String, railId: String) {
        logEvent(
            "terminal_fee_breakdown_toggled",
            mapOf(
                "expanded" to if (expanded) 1L else 0L,
                "currency_code" to currencyCode.uppercase(Locale.US),
                "rail_id" to railId.take(40)
            )
        )
    }

    fun logCurrencyFilterChanged(regionFilter: String, hasSearchQuery: Boolean) {
        logEvent(
            "terminal_currency_filter_changed",
            mapOf(
                "region_filter" to regionFilter.take(40),
                "has_search_query" to if (hasSearchQuery) 1L else 0L
            )
        )
    }

    fun logPayoutModalOpened(currencyCode: String) {
        logEvent(
            "terminal_payout_banner_opened",
            mapOf("currency_code" to currencyCode.uppercase(Locale.US))
        )
    }
}

/**
 * Production Firebase Analytics implementation backed by [FirebaseAnalytics].
 */
class FirebaseSalesTerminalAnalyticsLogger(
    private val firebaseAnalyticsProvider: () -> FirebaseAnalytics?
) : SalesTerminalAnalyticsLogger {

    private val _recentEvents = MutableStateFlow<List<TrackedTerminalAnalyticsEvent>>(emptyList())
    val recentEvents: StateFlow<List<TrackedTerminalAnalyticsEvent>> = _recentEvents.asStateFlow()

    override fun logEvent(eventName: String, params: Map<String, Any>) {
        val sanitizedName = sanitizeEventName(eventName)
        val bundle = toFirebaseBundle(params)
        runCatching {
            firebaseAnalyticsProvider()?.logEvent(sanitizedName, bundle)
        }
        val entry = TrackedTerminalAnalyticsEvent(
            eventName = sanitizedName,
            parameters = params
        )
        _recentEvents.value = (listOf(entry) + _recentEvents.value).take(50)
    }

    companion object {
        fun sanitizeEventName(rawName: String): String {
            val cleaned = rawName.trim()
                .replace(Regex("[^A-Za-z0-9_]"), "_")
                .take(40)
            return if (cleaned.isEmpty() || !cleaned.first().isLetter()) {
                "terminal_event"
            } else {
                cleaned
            }
        }

        fun toFirebaseBundle(params: Map<String, Any>): Bundle {
            return Bundle().apply {
                params.forEach { (rawKey, value) ->
                    val key = rawKey.trim()
                        .replace(Regex("[^A-Za-z0-9_]"), "_")
                        .take(40)
                    if (key.isEmpty()) return@forEach
                    when (value) {
                        is String -> putString(key, value.take(100))
                        is Long -> putLong(key, value)
                        is Int -> putLong(key, value.toLong())
                        is Double -> putDouble(key, value)
                        is Float -> putDouble(key, value.toDouble())
                        is Boolean -> putLong(key, if (value) 1L else 0L)
                        else -> putString(key, value.toString().take(100))
                    }
                }
            }
        }
    }
}

/**
 * Shared application-wide Firebase Analytics tracker for GlobalMarket Pro Sales Terminal.
 */
object SalesTerminalAnalytics : SalesTerminalAnalyticsLogger {
    @Volatile
    private var firebaseAnalytics: FirebaseAnalytics? = null

    private val logger = FirebaseSalesTerminalAnalyticsLogger { firebaseAnalytics }

    val default: SalesTerminalAnalyticsLogger
        get() = this

    val recentEvents: StateFlow<List<TrackedTerminalAnalyticsEvent>>
        get() = logger.recentEvents

    @Synchronized
    fun init(context: Context): FirebaseAnalytics? {
        val appContext = context.applicationContext
        val instance = runCatching {
            if (FirebaseApp.getApps(appContext).isEmpty()) {
                FirebaseApp.initializeApp(appContext)
            }
            FirebaseAnalytics.getInstance(appContext).apply {
                setAnalyticsCollectionEnabled(true)
            }
        }.getOrNull()
        if (instance != null) {
            firebaseAnalytics = instance
        }
        return instance
    }

    override fun logEvent(eventName: String, params: Map<String, Any>) {
        logger.logEvent(eventName, params)
    }
}
