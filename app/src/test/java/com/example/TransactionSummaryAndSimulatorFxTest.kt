package com.example

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.BiometricCapabilityReport
import com.example.data.BiometricHardwareStatus
import com.example.data.EnterpriseAiRepository
import com.example.data.EnterpriseAiRole
import com.example.data.EnterpriseChatMessageEntity
import com.example.data.SalesTerminalAnalyticsLogger
import com.example.data.SalesTransactionEntity
import com.example.data.SimulatorAuthResult
import com.example.data.SimulatorSecurityGateway
import com.example.data.StripeExternalAccount
import com.example.data.TerminalTransactionLogEntity
import com.example.data.TransactionRepository
import com.example.ui.ExternalAccountsCurrencyCoinsSection
import com.example.ui.GlobalMarketViewModel
import com.example.ui.LocalizedPaymentSimulator
import com.example.ui.TransactionSummaryScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.util.TopProductsAggregator
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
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
class TransactionSummaryAndSimulatorFxTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: TransactionRepository

    private class NoOpAnalyticsLogger : SalesTerminalAnalyticsLogger {
        override fun logEvent(eventName: String, params: Map<String, Any>) {}
    }

    private class StubAiRepo : EnterpriseAiRepository {
        override fun streamReply(
            role: EnterpriseAiRole,
            history: List<EnterpriseChatMessageEntity>,
            userPrompt: String,
            liveContextSummary: String
        ): Flow<String> = flow { emit("ok") }
    }

    private class UnlockedSecurityGateway : SimulatorSecurityGateway {
        override fun inspectCapability(context: Context) = BiometricCapabilityReport(
            status = BiometricHardwareStatus.AVAILABLE_BIOMETRIC_OR_CREDENTIAL,
            summaryLabel = "Biometric Ready",
            supportsStrongBiometric = true,
            supportsDeviceCredential = true,
            supportsJetpackCredentials = true
        )

        override fun authenticateBiometric(context: Context, onResult: (SimulatorAuthResult) -> Unit) {
            onResult(SimulatorAuthResult.Verified("Biometric", "Hardware Keystore Biometric"))
        }

        override suspend fun authenticateWithJetpackCredentials(context: Context) =
            SimulatorAuthResult.Verified("Jetpack Credentials", "androidx.credentials.TYPE_PUBLIC_KEY_CREDENTIAL")

        override fun createBiometricEnrollIntent() = Intent()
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
    fun `TopProductsAggregator ranks products accurately and excludes payouts and refunded rows`() {
        val now = System.currentTimeMillis()
        val terminalLogs = listOf(
            TerminalTransactionLogEntity(
                terminalId = "POS-TERM-01",
                transactionType = "SALE",
                productName = "Glaba NFC Terminal Pro",
                productSku = "GLB-NFC-PRO",
                quantity = 2,
                amountInUsd = 300.0,
                status = "COMPLETED",
                referenceCode = "REF-1",
                timestamp = now
            ),
            TerminalTransactionLogEntity(
                terminalId = "POS-TERM-01",
                transactionType = "SALE",
                productName = "SEPA Euro QR Stand",
                productSku = "GLB-QR-EUR",
                quantity = 5,
                amountInUsd = 200.0,
                status = "COMPLETED",
                referenceCode = "REF-2",
                timestamp = now
            ),
            TerminalTransactionLogEntity(
                terminalId = "POS-TERM-01",
                transactionType = "SALE",
                productName = "Refunded Item",
                productSku = "GLB-REFUND",
                quantity = 10,
                amountInUsd = 999.0,
                status = "REFUNDED",
                referenceCode = "REF-3",
                timestamp = now
            )
        )

        val sales = listOf(
            SalesTransactionEntity(
                transactionReference = "STRIPE-PAY-OUT-1",
                terminalId = "STRIPE-PAYOUT-API",
                paymentStatus = "COMPLETED",
                amountInUsd = 800.0,
                itemsSummary = "Stripe Payout"
            )
        )

        val byRevenue = TopProductsAggregator.aggregate(
            terminalLogs = terminalLogs,
            salesTransactions = sales,
            sortByUnits = false
        )
        assertEquals(2, byRevenue.topProducts.size)
        assertEquals("GLB-NFC-PRO", byRevenue.topProducts[0].productSku)
        assertEquals(300.0, byRevenue.topProducts[0].totalRevenueUsd, 0.01)
        assertEquals(500.0, byRevenue.totalProductRevenueUsd, 0.01)

        val byUnits = TopProductsAggregator.aggregate(
            terminalLogs = terminalLogs,
            salesTransactions = sales,
            sortByUnits = true
        )
        assertEquals("GLB-QR-EUR", byUnits.topProducts[0].productSku)
        assertEquals(5, byUnits.topProducts[0].unitsSold)
    }

    @Test
    fun `TransactionSummaryScreen displays daily sales volume chart, top products chart, and checkout payout actions`() {
        val viewModel = GlobalMarketViewModel(
            repository = repository,
            analyticsLogger = NoOpAnalyticsLogger(),
            enterpriseAiRepository = StubAiRepo(),
            simulatorSecurityGateway = UnlockedSecurityGateway(),
            exchangeRateFetcher = { mapOf("USD" to 1.0, "EUR" to 0.92) to true }
        )

        viewModel.seedSampleTransactions()

        composeTestRule.setContent {
            MyApplicationTheme {
                TransactionSummaryScreen(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("summary_checkout_payout_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("summary_open_checkout_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("summary_open_payout_button").assertIsDisplayed()

        composeTestRule.onNodeWithTag("transaction_summary_screen")
            .performScrollToNode(hasTestTag("sales_volume_30d_chart_card"))
        composeTestRule.onNodeWithTag("sales_volume_30d_chart_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("transaction_summary_screen")
            .performScrollToNode(hasTestTag("top_performing_products_card"))
        composeTestRule.onNodeWithTag("top_performing_products_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("top_products_metric_units").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("top_products_metric_revenue").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("transaction_summary_screen")
            .performScrollToNode(hasTestTag("summary_checkout_payout_card"))
        composeTestRule.onNodeWithTag("summary_open_checkout_button").performClick()
        assertTrue(viewModel.isCheckoutVisible.value)

        composeTestRule.onNodeWithTag("summary_open_payout_button").performClick()
        assertTrue(viewModel.isOwnerPayoutScreenOpen.value)
    }

    @Test
    fun `LocalizedPaymentSimulator embeds real-time conversion tool and toggles display values using live FX API`() {
        val viewModel = GlobalMarketViewModel(
            repository = repository,
            analyticsLogger = NoOpAnalyticsLogger(),
            enterpriseAiRepository = StubAiRepo(),
            simulatorSecurityGateway = UnlockedSecurityGateway(),
            exchangeRateFetcher = {
                mapOf("USD" to 1.0, "EUR" to 0.90, "GBP" to 0.80, "JPY" to 150.0) to true
            }
        )
        viewModel.setSimulatorBiometricGuardEnabled(false, context)
        viewModel.updateAmountUsd("100")

        composeTestRule.setContent {
            MyApplicationTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    LocalizedPaymentSimulator(viewModel = viewModel)
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("simulator_display_currency_toggle_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("real_time_currency_conversion_tool").assertIsDisplayed()
        composeTestRule.onNodeWithTag("simulator_display_rate_badge").assertTextContains("Public FX API Online", substring = true)

        // EUR display at 0.90 -> 90.00
        composeTestRule.onNodeWithTag("simulator_converted_total_text").performScrollTo().assertTextContains("90", substring = true)

        // Toggle display currency to USD -> 100.00
        composeTestRule.onNodeWithTag("simulator_display_rate_badge").performScrollTo()
        composeTestRule.onNodeWithTag("sim_display_curr_USD").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals("USD", viewModel.simulatorDisplayCurrencyCode.value)
        composeTestRule.onNodeWithTag("simulator_converted_total_text").performScrollTo().assertTextContains("100", substring = true)

        // Toggle back to local (GBP at 0.80 -> 80.00)
        composeTestRule.onNodeWithTag("simulator_display_rate_badge").performScrollTo()
        composeTestRule.onNodeWithTag("sim_display_curr_GBP").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals("GBP", viewModel.simulatorDisplayCurrencyCode.value)
        composeTestRule.onNodeWithTag("simulator_converted_total_text").performScrollTo().assertTextContains("80", substring = true)
    }

    @Test
    fun `Euro EUR external accounts exist by default and users can link new EUR IBAN external accounts`() {
        val viewModel = GlobalMarketViewModel(
            repository = repository,
            analyticsLogger = NoOpAnalyticsLogger(),
            enterpriseAiRepository = StubAiRepo(),
            simulatorSecurityGateway = UnlockedSecurityGateway(),
            exchangeRateFetcher = { mapOf("USD" to 1.0, "EUR" to 0.92) to true }
        )

        val initialAccounts = viewModel.stripePayoutState.value.externalAccounts
        assertTrue(initialAccounts.any { it.currencyCode == "EUR" })
        assertEquals("EUR", viewModel.stripePayoutState.value.selectedExternalAccountCurrencyCode)

        viewModel.addEuroExternalAccount(
            bankName = "Bunq SEPA Treasury",
            ibanOrAccountNumber = "NL91ABNA0417164300",
            country = "NL",
            setAsDefault = true
        )

        val updatedAccounts = viewModel.stripePayoutState.value.externalAccounts
        val added = updatedAccounts.firstOrNull { it.last4 == "4300" }
        assertTrue(added != null)
        assertEquals("EUR", added?.currencyCode)
        assertEquals("NL", added?.country)
        assertEquals(added?.id, viewModel.stripePayoutState.value.selectedDestinationId)

        var addedViaUi = false
        composeTestRule.setContent {
            MyApplicationTheme {
                ExternalAccountsCurrencyCoinsSection(
                    externalAccounts = updatedAccounts,
                    selectedDestinationId = viewModel.stripePayoutState.value.selectedDestinationId,
                    selectedCurrencyCode = "EUR",
                    onSelectDestination = {},
                    onSelectCurrencyCoin = {},
                    scopeTag = "eur_test",
                    onAddEuroExternalAccount = { bank, iban, country, isDef ->
                        addedViaUi = bank.isNotBlank() && iban.isNotBlank() && country == "DE" && isDef
                    }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("eur_test_eur_accounts_badge").assertIsDisplayed()
        composeTestRule.onNodeWithTag("eur_test_add_eur_account_btn").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("eur_test_add_eur_account_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("eur_test_confirm_add_eur_btn").performClick()
        composeTestRule.waitForIdle()
        assertTrue(addedViaUi)
    }
}
