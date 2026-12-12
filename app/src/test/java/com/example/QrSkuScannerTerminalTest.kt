package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.InventoryProductEntity
import com.example.data.ProductSkuQrResolver
import com.example.data.TransactionRepository
import com.example.ui.BarcodeScannerModal
import com.example.ui.GlobalMarketViewModel
import com.example.ui.LocalizedPaymentSimulator
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.google.mlkit.vision.barcode.common.Barcode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class QrSkuScannerTerminalTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var db: AppDatabase
    private lateinit var txRepository: TransactionRepository

    private val sampleCatalog = listOf(
        InventoryProductEntity(
            id = 1L,
            sku = "POS-DOCK-101",
            barcode = "012345678905",
            name = "Glaba Terminal Stand & Charging Dock",
            category = "Hardware POS",
            price = 49.00,
            currency = "USD",
            stockQuantity = 28
        ),
        InventoryProductEntity(
            id = 2L,
            sku = "POS-NFC-202",
            barcode = "5901234123457",
            name = "Multi-Currency Contactless NFC Reader",
            category = "Hardware POS",
            price = 89.50,
            currency = "USD",
            stockQuantity = 14
        ),
        InventoryProductEntity(
            id = 3L,
            sku = "POS-PRN-303",
            barcode = "8901234567891",
            name = "High-Speed Thermal Receipt Printer",
            category = "Accessories",
            price = 129.00,
            currency = "USD",
            stockQuantity = 9
        )
    )

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        txRepository = TransactionRepository(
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
    fun `resolver matches deep link, prefixed, JSON, and retail barcode SKUs accurately`() {
        val deepLink = ProductSkuQrResolver.resolve(
            rawPayload = "glaba://sku/POS-DOCK-101?qty=2",
            format = Barcode.FORMAT_QR_CODE,
            catalog = sampleCatalog
        )
        assertTrue(deepLink.isCatalogMatch)
        assertEquals("POS-DOCK-101", deepLink.sku)
        assertEquals(49.00, deepLink.unitPriceUsd, 0.001)
        assertEquals(2, deepLink.quantity)
        assertEquals(28, deepLink.availableStock)

        val prefixed = ProductSkuQrResolver.resolve(
            rawPayload = "SKU:POS-NFC-202?qty=3",
            format = Barcode.FORMAT_QR_CODE,
            catalog = sampleCatalog
        )
        assertTrue(prefixed.isCatalogMatch)
        assertEquals("POS-NFC-202", prefixed.sku)
        assertEquals(89.50, prefixed.unitPriceUsd, 0.001)
        assertEquals(3, prefixed.quantity)

        val jsonPayload = ProductSkuQrResolver.resolve(
            rawPayload = """{"sku":"POS-PRN-303","qty":1}""",
            format = Barcode.FORMAT_QR_CODE,
            catalog = sampleCatalog
        )
        assertTrue(jsonPayload.isCatalogMatch)
        assertEquals("POS-PRN-303", jsonPayload.sku)
        assertEquals(129.00, jsonPayload.unitPriceUsd, 0.001)

        val barcode = ProductSkuQrResolver.resolve(
            rawPayload = "012345678905",
            format = Barcode.FORMAT_UPC_A,
            catalog = sampleCatalog
        )
        assertTrue(barcode.isCatalogMatch)
        assertEquals("POS-DOCK-101", barcode.sku)

        val customSku = ProductSkuQrResolver.resolve(
            rawPayload = "SKU:CUSTOM-TAG-88?price=19.50&qty=2&name=Gift+Card",
            format = Barcode.FORMAT_QR_CODE,
            catalog = sampleCatalog
        )
        assertFalse(customSku.isCatalogMatch)
        assertEquals("CUSTOM-TAG-88", customSku.sku)
        assertEquals("Gift Card", customSku.productName)
        assertEquals(19.50, customSku.unitPriceUsd, 0.001)
        assertEquals(2, customSku.quantity)
    }

    @Test
    fun `viewModel adds scanned SKUs to sales terminal cart, syncs amount, and settles stock`(): Unit = runBlocking<Unit> {
        txRepository.insertInventoryProducts(sampleCatalog)
        val viewModel = GlobalMarketViewModel(txRepository)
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

        viewModel.addSkuCodeToTerminal("glaba://sku/POS-DOCK-101?qty=2")
        viewModel.addSkuCodeToTerminal("SKU:POS-NFC-202")

        val cart = viewModel.terminalCartItems.value
        assertEquals(2, cart.size)
        // 2 * 49.00 + 1 * 89.50 = 187.50
        assertEquals("187.50", viewModel.amountUsd.value)

        viewModel.updateTerminalCartQuantity("POS-DOCK-101", 3)
        // 3 * 49.00 + 89.50 = 236.50
        assertEquals("236.50", viewModel.amountUsd.value)

        val settled = viewModel.saveSimulatedPayment(
            amountUsd = 236.50,
            targetCurrency = viewModel.currencies.first { it.code == "USD" },
            paymentRail = viewModel.getPaymentRailsForCurrency("USD").first(),
            customerName = "Walk-in Buyer",
            country = "United States"
        )
        assertEquals(236.50, settled.amountInUsd, 0.01)
        assertTrue(viewModel.terminalCartItems.value.isEmpty())

        val logs = txRepository.allLogs.first()
        assertTrue(logs.any { it.barcodeFormat == "QR_SKU_CART" && it.notes?.contains("POS-DOCK-101") == true })

        val updatedDock = txRepository.getInventoryProductBySku("POS-DOCK-101").first()
        assertEquals(25, updatedDock?.stockQuantity)
        collectJob.cancel()
    }

    @Test
    fun `scanner modal resolves manual SKU QR entry and updates sales terminal cart UI`() {
        val viewModel = GlobalMarketViewModel(txRepository)
        runBlocking<Unit> {
            txRepository.insertInventoryProducts(sampleCatalog)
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
            collectJob.cancel()
        }

        var dismissed = false
        var showScanner by mutableStateOf(true)
        composeTestRule.setContent {
            MyApplicationTheme {
                if (showScanner) {
                    BarcodeScannerModal(
                        viewModel = viewModel,
                        onDismiss = {
                            dismissed = true
                            showScanner = false
                        }
                    )
                } else {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        LocalizedPaymentSimulator(viewModel = viewModel)
                    }
                }
            }
        }

        composeTestRule.onNodeWithTag("barcode_scanner_modal").assertIsDisplayed()
        composeTestRule.onNodeWithTag("manual_sku_input").performScrollTo().performTextInput("glaba://sku/POS-DOCK-101?qty=2")
        composeTestRule.onNodeWithTag("manual_sku_lookup_button").performScrollTo().performClick()

        composeTestRule.waitUntil(timeoutMillis = 3000L) {
            viewModel.terminalCartItems.value.isNotEmpty()
        }

        composeTestRule.onNodeWithTag("scanner_terminal_cart_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("scanner_view_terminal_button").performClick()
        assertTrue(dismissed)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("terminal_sku_cart_section").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("terminal_cart_item_POS-DOCK-101").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("terminal_cart_qty_POS-DOCK-101").assertTextContains("2")
        composeTestRule.onNodeWithText("POS-DOCK-101").assertIsDisplayed()
    }
}
