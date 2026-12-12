package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.FirebaseSalesTerminalAnalyticsLogger
import com.example.data.InventoryProductEntity
import com.example.data.SalesTerminalAnalytics
import com.example.data.SalesTerminalAnalyticsLogger
import com.example.data.StripeCurrencyRepository
import com.example.data.TransactionRepository
import com.example.ui.GlobalMarketViewModel
import com.example.ui.LocalizedPaymentSimulator
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.google.firebase.analytics.FirebaseAnalytics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel8, sdk = [36])
class SalesTerminalAnalyticsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: TransactionRepository

    private class RecordingAnalyticsLogger : SalesTerminalAnalyticsLogger {
        data class RecordedEvent(val name: String, val params: Map<String, Any>)

        val events = mutableListOf<RecordedEvent>()

        override fun logEvent(eventName: String, params: Map<String, Any>) {
            events.add(RecordedEvent(eventName, params))
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = TransactionRepository(
            transactionDao = db.transactionDao(),
            transactionLogDao = db.transactionLogDao(),
            scannedProductDao = db.scannedProductDao(),
            transactionHistoryDao = db.transactionHistoryDao(),
            salesTerminalDao = db.salesTerminalDao(),
            inventoryProductDao = db.inventoryProductDao(),
            salesTransactionDao = db.salesTransactionDao(),
            payoutWireDao = db.payoutWireDao()
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `SalesTerminalAnalytics initializes FirebaseAnalytics instance and sanitizes event bundles`() {
        val instance = SalesTerminalAnalytics.init(context)
        assertNotNull(instance)

        val logger = FirebaseSalesTerminalAnalyticsLogger { instance }
        logger.logEvent(
            eventName = "terminal-custom event!",
            params = mapOf(
                "currency_code" to "EUR",
                "amount_usd" to 129.5,
                "cart_items" to 3,
                "is_instant" to true
            )
        )

        val recorded = logger.recentEvents.value.first()
        assertEquals("terminal_custom_event_", recorded.eventName)
        assertEquals("EUR", recorded.parameters["currency_code"])

        val bundle = FirebaseSalesTerminalAnalyticsLogger.toFirebaseBundle(recorded.parameters)
        assertEquals("EUR", bundle.getString("currency_code"))
        assertEquals(129.5, bundle.getDouble("amount_usd"), 0.001)
        assertEquals(3L, bundle.getLong("cart_items"))
        assertEquals(1L, bundle.getLong("is_instant"))
    }

    @Test
    fun `sales terminal ViewModel interactions emit structured Firebase Analytics events without PII`(): Unit = runBlocking<Unit> {
        repository.insertInventoryProducts(
            listOf(
                InventoryProductEntity(
                    id = 1L,
                    sku = "POS-DOCK-101",
                    barcode = "012345678905",
                    name = "Glaba Terminal Stand",
                    category = "Hardware POS",
                    price = 49.00,
                    currency = "USD",
                    stockQuantity = 10
                )
            )
        )

        val recorder = RecordingAnalyticsLogger()
        val viewModel = GlobalMarketViewModel(
            repository = repository,
            analyticsLogger = recorder
        )
        var loadedCatalog = emptyList<InventoryProductEntity>()
        val collectJob = launch(Dispatchers.Unconfined) {
            viewModel.inventoryProducts.collect { loadedCatalog = it }
        }
        val deadline = System.currentTimeMillis() + 5000L
        while (loadedCatalog.isEmpty() && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (loadedCatalog.isEmpty()) Thread.sleep(20)
        }
        assertTrue("Expected inventoryProducts to load", loadedCatalog.isNotEmpty())

        val jpy = StripeCurrencyRepository.DEFAULT.getSupportedStripeCurrencies().first { it.code == "JPY" }
        viewModel.selectSimulatorCurrency(jpy)
        val konbini = viewModel.getPaymentRailsForCurrency("JPY").first()
        viewModel.selectPaymentRail(konbini)

        viewModel.openBarcodeScanner(skuMode = true)
        viewModel.addSkuCodeToTerminal("glaba://sku/POS-DOCK-101?qty=2")
        viewModel.updateTerminalCartQuantity("POS-DOCK-101", 3)

        viewModel.openSimulatorModal()
        viewModel.saveSimulatedPayment(
            amountUsd = 147.00,
            targetCurrency = viewModel.selectedCurrency.value,
            paymentRail = konbini,
            customerName = "Sensitive Customer Name",
            country = "Japan"
        )
        viewModel.openCheckout(openPaymentSheetTab = true)
        viewModel.setPaymentSheetGooglePayEnabled(false)

        val eventNames = recorder.events.map { it.name }
        assertTrue(eventNames.contains("terminal_currency_selected"))
        assertTrue(eventNames.contains("terminal_rail_selected"))
        assertTrue(eventNames.contains("terminal_qr_scanner_opened"))
        assertTrue(eventNames.contains(FirebaseAnalytics.Event.ADD_TO_CART))
        assertTrue(eventNames.contains("terminal_qr_sku_added"))
        assertTrue(eventNames.contains("terminal_cart_qty_updated"))
        assertTrue(eventNames.contains("terminal_simulator_opened"))
        assertTrue(eventNames.contains(FirebaseAnalytics.Event.BEGIN_CHECKOUT))
        assertTrue(eventNames.contains("terminal_payment_simulated"))
        assertTrue(eventNames.contains(FirebaseAnalytics.Event.PURCHASE))
        assertTrue(eventNames.contains("terminal_checkout_opened"))
        assertTrue(eventNames.contains("terminal_paymentsheet_config"))

        // Verify strict non-PII rule: customer name / raw card credentials must never appear in logged params
        val serializedParams = recorder.events.flatMap { it.params.values.map { v -> v.toString() } }
        assertFalse(serializedParams.any { it.contains("Sensitive Customer Name") })
        collectJob.cancel()
    }

    @Test
    fun `LocalizedPaymentSimulator UI triggers screen view, preset amount, filter, and fee breakdown analytics`() {
        val recorder = RecordingAnalyticsLogger()
        val viewModel = GlobalMarketViewModel(
            repository = repository,
            analyticsLogger = recorder
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    LocalizedPaymentSimulator(viewModel = viewModel)
                }
            }
        }
        composeTestRule.waitForIdle()

        assertTrue(recorder.events.any { it.name == FirebaseAnalytics.Event.SCREEN_VIEW })

        composeTestRule.onNodeWithTag("simulator_preset_100").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Target Settlement Currency", substring = true).performScrollTo()
        composeTestRule.onNodeWithTag("simulator_region_chip_Europe").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Fee Breakdown").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        val amountEvent = recorder.events.firstOrNull { it.name == "terminal_amount_updated" }
        assertNotNull(amountEvent)
        assertEquals(100.0, amountEvent!!.params["amount_usd"] as Double, 0.001)
        assertEquals("preset_chip", amountEvent.params["input_source"])

        val filterEvent = recorder.events.firstOrNull { it.name == "terminal_currency_filter_changed" }
        assertNotNull(filterEvent)
        assertEquals("Europe", filterEvent!!.params["region_filter"])

        val feeEvent = recorder.events.firstOrNull { it.name == "terminal_fee_breakdown_toggled" }
        assertNotNull(feeEvent)
        assertEquals(1L, feeEvent!!.params["expanded"])
    }
}
