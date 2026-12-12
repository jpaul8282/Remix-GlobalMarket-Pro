package com.example

import android.content.Context
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.SalesTerminalAnalyticsLogger
import com.example.data.SimulatedPaymentEntity
import com.example.data.TransactionRepository
import com.example.ui.CurrencyInfo
import com.example.ui.GlobalMarketViewModel
import com.example.ui.LocalPaymentRail
import com.example.ui.LocalizedPaymentSimulator
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel8, sdk = [36])
class SimulatedPaymentDaoAndListTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: TransactionRepository

    private class NoOpAnalyticsLogger : SalesTerminalAnalyticsLogger {
        override fun logEvent(eventName: String, params: Map<String, Any>) = Unit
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
            payoutWireDao = db.payoutWireDao(),
            enterpriseChatDao = db.enterpriseChatDao(),
            simulatedPaymentDao = db.simulatedPaymentDao()
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `simulatedPaymentDao stores retrieves filters sums and deletes transactions newest-first`(): Unit = runBlocking<Unit> {
        val dao = db.simulatedPaymentDao()

        val id1 = dao.insertSimulatedPayment(
            SimulatedPaymentEntity(
                referenceCode = "SIM-SEPA-10001",
                amountUsd = 100.0,
                convertedAmount = 92.0,
                targetCurrency = "EUR",
                exchangeRate = 0.92,
                paymentRailId = "sepa_instant",
                paymentRailName = "SEPA Instant",
                feeText = "0.20%",
                customerName = "Alice Muller",
                country = "Germany",
                timestampMs = 1_000_000L
            )
        )
        val id2 = dao.insertSimulatedPayment(
            SimulatedPaymentEntity(
                referenceCode = "SIM-PIX-10002",
                amountUsd = 250.0,
                convertedAmount = 1362.5,
                targetCurrency = "BRL",
                exchangeRate = 5.45,
                paymentRailId = "pix",
                paymentRailName = "Pix Instant",
                feeText = "0.35%",
                customerName = "Lucas Silva",
                country = "Brazil",
                timestampMs = 2_000_000L
            )
        )

        val all = dao.getAllSimulatedPayments().first()
        assertEquals(2, all.size)
        // Newest timestamp first
        assertEquals("SIM-PIX-10002", all[0].referenceCode)
        assertEquals("SIM-SEPA-10001", all[1].referenceCode)

        val eurOnly = dao.getSimulatedPaymentsByCurrency("EUR").first()
        assertEquals(1, eurOnly.size)
        assertEquals("Alice Muller", eurOnly[0].customerName)

        assertEquals(2, dao.getSimulatedPaymentCount().first())
        assertEquals(350.0, dao.getTotalSimulatedVolumeUsd().first() ?: 0.0, 0.01)

        dao.deleteSimulatedPaymentById(id1)
        assertEquals(1, dao.getSimulatedPaymentCount().first())
        assertEquals(id2, dao.getAllSimulatedPayments().first().single().id)

        dao.clearAllSimulatedPayments()
        assertTrue(dao.getAllSimulatedPayments().first().isEmpty())
    }

    @Test
    fun `viewModel saveSimulatedPayment persists record into simulatedPayments Flow`(): Unit = runBlocking<Unit> {
        val viewModel = GlobalMarketViewModel(
            repository = repository,
            analyticsLogger = NoOpAnalyticsLogger()
        )
        val eur = CurrencyInfo("EUR", "€", 0.92, "", "Germany", "🇪🇺", "Europe")
        val rail = LocalPaymentRail("sepa_instant", "SEPA Instant", "0.20%", "Instant", "Euro SEPA rail", true)

        viewModel.saveSimulatedPayment(
            amountUsd = 75.0,
            targetCurrency = eur,
            paymentRail = rail,
            customerName = "Hans Weber",
            country = "Germany"
        )

        val persisted = db.simulatedPaymentDao().getAllSimulatedPayments().first()
        assertEquals(1, persisted.size)
        assertEquals(75.0, persisted[0].amountUsd, 0.01)
        assertEquals("EUR", persisted[0].targetCurrency)
        assertEquals("Hans Weber", persisted[0].customerName)
        assertEquals("SEPA Instant", persisted[0].paymentRailName)
    }

    @Test
    fun `LocalizedPaymentSimulator renders scrollable LazyColumn list of past Room payments and supports filter and delete`(): Unit = runBlocking<Unit> {
        val viewModel = GlobalMarketViewModel(
            repository = repository,
            analyticsLogger = NoOpAnalyticsLogger()
        )
        val eurId = db.simulatedPaymentDao().insertSimulatedPayment(
            SimulatedPaymentEntity(
                referenceCode = "SIM-SEPA-90001",
                amountUsd = 120.0,
                convertedAmount = 110.4,
                targetCurrency = "EUR",
                exchangeRate = 0.92,
                paymentRailId = "sepa_instant",
                paymentRailName = "SEPA Instant",
                feeText = "0.20%",
                customerName = "Clara Becker",
                country = "Germany",
                timestampMs = 3_000_000L
            )
        )
        val jpyId = db.simulatedPaymentDao().insertSimulatedPayment(
            SimulatedPaymentEntity(
                referenceCode = "SIM-KONB-90002",
                amountUsd = 50.0,
                convertedAmount = 7760.0,
                targetCurrency = "JPY",
                exchangeRate = 155.2,
                paymentRailId = "konbini",
                paymentRailName = "Konbini Pay",
                feeText = "1.20%",
                customerName = "Kenji Sato",
                country = "Japan",
                timestampMs = 4_000_000L
            )
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    LocalizedPaymentSimulator(viewModel = viewModel)
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("simulator_history_section").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("simulator_transactions_list").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("simulator_tx_item_$jpyId").assertIsDisplayed()
        composeTestRule.onNodeWithTag("simulator_tx_item_$eurId").assertIsDisplayed()
        composeTestRule.onNodeWithText("Konbini Pay • Kenji Sato (Japan)").assertIsDisplayed()

        // Filter to selected currency (EUR by default)
        composeTestRule.onNodeWithTag("simulator_history_filter_currency").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("simulator_tx_item_$eurId").assertIsDisplayed()

        // Reset to All and delete one row
        composeTestRule.onNodeWithTag("simulator_history_filter_all").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("simulator_tx_delete_$jpyId").performClick()
        composeTestRule.waitForIdle()

        val remaining = db.simulatedPaymentDao().getAllSimulatedPayments().first()
        assertEquals(1, remaining.size)
        assertEquals(eurId, remaining.single().id)

        // Clear all
        composeTestRule.onNodeWithTag("simulator_clear_history_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("simulator_transactions_empty").performScrollTo().assertIsDisplayed()
    }
}
