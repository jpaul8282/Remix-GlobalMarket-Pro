package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.EnterpriseAiRepository
import com.example.data.EnterpriseAiRole
import com.example.data.EnterpriseChatMessageEntity
import com.example.data.FitTrackPlanTier
import com.example.data.SalesTerminalAnalyticsLogger
import com.example.data.StripeAccountDto
import com.example.data.StripeBalanceResponseDto
import com.example.data.StripeBillingPortalConfigurationDto
import com.example.data.StripeBillingPortalSessionDto
import com.example.data.StripeBusinessProfileDto
import com.example.data.StripeCurrencyBalanceDto
import com.example.data.StripeCustomerBillingApiService
import com.example.data.StripeCustomerDto
import com.example.data.StripeCustomerListDto
import com.example.data.StripeCustomerPortalService
import com.example.data.StripeFitTrackModus
import com.example.data.StripeHostConfig
import com.example.data.StripeHostRepairService
import com.example.data.StripeInitializationService
import com.example.data.StripeInvoiceDto
import com.example.data.StripeInvoiceListDto
import com.example.data.StripePayoutApiService
import com.example.data.StripePayoutGateway
import com.example.data.StripePayoutListResponseDto
import com.example.data.StripePriceDto
import com.example.data.StripePriceListDto
import com.example.data.StripeProductDto
import com.example.data.StripeRecurringDto
import com.example.data.StripeSdkEnvironment
import com.example.data.StripeSubscriptionDto
import com.example.data.StripeSubscriptionItemDto
import com.example.data.StripeSubscriptionItemsDto
import com.example.data.StripeSubscriptionListDto
import com.example.data.TransactionRepository
import com.example.ui.CustomerPortalContent
import com.example.ui.GlobalMarketViewModel
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.HttpException
import retrofit2.Response

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel8, sdk = [36])
class CustomerPortalAndFitTrackTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: TransactionRepository

    private class NoOpAnalyticsLogger : SalesTerminalAnalyticsLogger {
        override fun logEvent(eventName: String, params: Map<String, Any>) = Unit
    }

    private class StubEnterpriseAiRepository : EnterpriseAiRepository {
        override fun streamReply(
            role: EnterpriseAiRole,
            history: List<EnterpriseChatMessageEntity>,
            userPrompt: String,
            liveContextSummary: String
        ): Flow<String> = flow { emit("ok") }
    }

    private class FakeStripeCustomerBillingApi : StripeCustomerBillingApiService {
        var lastSandboxTag: String? = null
        var createdCustomerCount = 0
        var updatedCustomerName: String? = null
        var updatedCustomerCountry: String? = null
        var createdPortalConfigCount = 0
        var portalSessionAttempts = 0
        var requireConfigProvisioningFirst = false
        var activeSubStatus = "trialing"
        var lastCancelAtPeriodEnd = false

        private val storedCustomers = mutableListOf<StripeCustomerDto>()
        private val storedSubscriptions = mutableListOf<StripeSubscriptionDto>()

        override suspend fun listCustomers(
            authorization: String,
            email: String?,
            limit: Int,
            stripeAccount: String?
        ) = StripeCustomerListDto(data = storedCustomers.filter { email == null || it.email == email })

        override suspend fun createCustomer(
            authorization: String,
            name: String,
            email: String,
            phone: String?,
            description: String?,
            countryCode: String?,
            sandbox: String,
            firebaseUid: String?,
            organization: String?,
            stripeAccount: String?
        ): StripeCustomerDto {
            createdCustomerCount++
            lastSandboxTag = sandbox
            val dto = StripeCustomerDto(
                id = "cus_fittrack_00$createdCustomerCount",
                name = name,
                email = email,
                phone = phone,
                description = description,
                createdEpochSec = 1_764_300_000L,
                livemode = false
            )
            storedCustomers.add(dto)
            return dto
        }

        override suspend fun updateCustomer(
            authorization: String,
            customerId: String,
            name: String,
            email: String,
            phone: String?,
            description: String?,
            countryCode: String?,
            sandbox: String,
            organization: String?,
            stripeAccount: String?
        ): StripeCustomerDto {
            updatedCustomerName = name
            updatedCustomerCountry = countryCode
            val updated = StripeCustomerDto(
                id = customerId,
                name = name,
                email = email,
                phone = phone,
                description = description,
                createdEpochSec = 1_764_300_000L,
                livemode = false
            )
            storedCustomers.removeAll { it.id == customerId }
            storedCustomers.add(updated)
            return updated
        }

        override suspend fun listRecurringPrices(
            authorization: String,
            active: Boolean,
            type: String,
            limit: Int,
            stripeAccount: String?
        ) = StripePriceListDto(data = emptyList())

        override suspend fun createProduct(
            authorization: String,
            name: String,
            description: String,
            sandbox: String,
            stripeAccount: String?
        ): StripeProductDto {
            lastSandboxTag = sandbox
            return StripeProductDto(id = "prod_fittrack_pro", name = name, description = description)
        }

        override suspend fun createRecurringPrice(
            authorization: String,
            unitAmountMinor: Long,
            currencyLowercase: String,
            interval: String,
            productId: String,
            sandbox: String,
            stripeAccount: String?
        ) = StripePriceDto(
            id = "price_fittrack_${unitAmountMinor}",
            unitAmountMinor = unitAmountMinor,
            currency = currencyLowercase,
            recurring = StripeRecurringDto(interval = interval, intervalCount = 1),
            product = productId
        )

        override suspend fun listSubscriptions(
            authorization: String,
            customerId: String,
            limit: Int,
            stripeAccount: String?
        ) = StripeSubscriptionListDto(data = storedSubscriptions.filter { it.customer == customerId })

        override suspend fun createSubscription(
            authorization: String,
            customerId: String,
            priceId: String,
            trialPeriodDays: Int,
            paymentBehavior: String,
            sandbox: String,
            planTier: String,
            firebaseUid: String?,
            stripeAccount: String?
        ): StripeSubscriptionDto {
            lastSandboxTag = sandbox
            val amountMinor = priceId.substringAfterLast("_").toLongOrNull() ?: 4999L
            val sub = StripeSubscriptionDto(
                id = "sub_fittrack_9001",
                customer = customerId,
                status = activeSubStatus,
                cancelAtPeriodEnd = false,
                currentPeriodEndSec = 1_766_900_000L,
                trialEndSec = 1_765_500_000L,
                createdEpochSec = 1_764_300_100L,
                livemode = false,
                items = StripeSubscriptionItemsDto(
                    data = listOf(
                        StripeSubscriptionItemDto(
                            id = "si_1",
                            price = StripePriceDto(
                                id = priceId,
                                unitAmountMinor = amountMinor,
                                currency = "usd",
                                recurring = StripeRecurringDto(interval = "month", intervalCount = 1)
                            )
                        )
                    )
                )
            )
            storedSubscriptions.clear()
            storedSubscriptions.add(sub)
            return sub
        }

        override suspend fun updateSubscriptionCancelAtPeriodEnd(
            authorization: String,
            subscriptionId: String,
            cancelAtPeriodEnd: Boolean,
            stripeAccount: String?
        ): StripeSubscriptionDto {
            lastCancelAtPeriodEnd = cancelAtPeriodEnd
            val existing = storedSubscriptions.firstOrNull { it.id == subscriptionId }
                ?: StripeSubscriptionDto(id = subscriptionId, status = activeSubStatus)
            val updated = existing.copy(cancelAtPeriodEnd = cancelAtPeriodEnd)
            storedSubscriptions.clear()
            storedSubscriptions.add(updated)
            return updated
        }

        override suspend fun cancelSubscriptionNow(
            authorization: String,
            subscriptionId: String,
            stripeAccount: String?
        ) = StripeSubscriptionDto(id = subscriptionId, status = "canceled")

        override suspend fun listInvoices(
            authorization: String,
            customerId: String,
            limit: Int,
            stripeAccount: String?
        ) = StripeInvoiceListDto(
            data = listOf(
                StripeInvoiceDto(
                    id = "in_fittrack_01",
                    number = "FIT-0001",
                    amountPaidMinor = 4999L,
                    amountDueMinor = 0L,
                    currency = "usd",
                    status = "paid",
                    hostedInvoiceUrl = "https://invoice.stripe.com/i/acct_fittrack/test_in_01",
                    createdEpochSec = 1_764_300_200L
                )
            )
        )

        override suspend fun createBillingPortalSession(
            authorization: String,
            customerId: String,
            returnUrl: String,
            configurationId: String?,
            stripeAccount: String?
        ): StripeBillingPortalSessionDto {
            portalSessionAttempts++
            if (requireConfigProvisioningFirst && configurationId == null) {
                val errBody = """{"error":{"message":"No default configuration has been saved for the customer portal."}}"""
                    .toResponseBody("application/json".toMediaType())
                throw HttpException(Response.error<StripeBillingPortalSessionDto>(400, errBody))
            }
            return StripeBillingPortalSessionDto(
                id = "bps_fittrack_1234",
                url = "https://billing.stripe.com/p/session/test_fittrack_1234",
                customer = customerId,
                returnUrl = returnUrl,
                createdEpochSec = 1_764_300_300L,
                livemode = false
            )
        }

        override suspend fun createBillingPortalConfiguration(
            authorization: String,
            headline: String,
            customerUpdateEnabled: Boolean,
            updateEmail: String,
            updatePhone: String,
            updateAddress: String,
            invoiceHistoryEnabled: Boolean,
            paymentMethodUpdateEnabled: Boolean,
            subscriptionCancelEnabled: Boolean,
            sandbox: String,
            stripeAccount: String?
        ): StripeBillingPortalConfigurationDto {
            createdPortalConfigCount++
            return StripeBillingPortalConfigurationDto(
                id = "bpc_fittrack_auto_01",
                isDefault = true
            )
        }
    }

    private fun buildStubGateway(): StripePayoutGateway {
        return StripePayoutGateway(
            apiProvider = {
                object : StripePayoutApiService {
                    override suspend fun getBalance(authorization: String, stripeAccount: String?) =
                        StripeBalanceResponseDto(
                            livemode = false,
                            available = listOf(StripeCurrencyBalanceDto(amountMinor = 50000L, currency = "usd")),
                            pending = emptyList()
                        )

                    override suspend fun listPayouts(authorization: String, limit: Int, stripeAccount: String?) =
                        StripePayoutListResponseDto(data = emptyList())

                    override suspend fun getAccount(authorization: String, stripeAccount: String?) =
                        StripeAccountDto(
                            id = "acct_fittrack_sandbox",
                            country = "NL",
                            defaultCurrency = "eur",
                            payoutsEnabled = true,
                            chargesEnabled = true,
                            businessProfile = StripeBusinessProfileDto(name = "FitTrack Sandbox Merchant")
                        )

                    override suspend fun createPayout(
                        authorization: String,
                        amountMinor: Long,
                        currencyLowercase: String,
                        method: String,
                        destination: String?,
                        description: String?,
                        statementDescriptor: String?,
                        metadataSource: String,
                        idempotencyKey: String?,
                        stripeAccount: String?
                    ) = throw UnsupportedOperationException("not used")

                    override suspend fun cancelPayout(
                        authorization: String,
                        payoutId: String,
                        stripeAccount: String?
                    ) = throw UnsupportedOperationException("not used")

                    override suspend fun createPaymentIntent(
                        authorization: String,
                        amountMinor: Long,
                        currencyLowercase: String,
                        automaticPaymentMethodsEnabled: Boolean,
                        description: String?,
                        receiptEmail: String?,
                        metadataSource: String,
                        idempotencyKey: String?,
                        stripeAccount: String?
                    ) = throw UnsupportedOperationException("not used")
                }
            },
            publishableKeyProvider = { "pk_test_fittrack_123" },
            secretKeyProvider = { "sk_test_fittrack_123" },
            connectedAccountProvider = { "" },
            lastRequestIdProvider = { "req_fittrack_001" }
        )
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
    fun `StripeCustomerPortalService connects fittrack sandbox creates subscription and auto-provisions billing portal`(): Unit = runBlocking<Unit> {
        val fakeApi = FakeStripeCustomerBillingApi().apply {
            requireConfigProvisioningFirst = true
        }
        val service = StripeCustomerPortalService(
            apiProvider = { fakeApi },
            payoutGateway = buildStubGateway(),
            secretKeyProvider = { "sk_test_fittrack_123" },
            lastRequestIdProvider = { "req_fittrack_001" }
        )

        val sandboxState = service.connectFitTrackSandbox(
            clientName = "Jurgen-Paul Westerveld",
            clientEmail = "westerveldjp@gmail.com",
            clientPhone = "+31 20 794 0820",
            countryName = "Netherlands",
            organization = "GLABA Marketing Pro Corp",
            firebaseUid = "uid_test_123"
        ).getOrThrow()

        assertTrue(sandboxState.isConnected)
        assertEquals("fittrack", sandboxState.sandboxName)
        assertEquals("fittrack", fakeApi.lastSandboxTag)
        assertEquals("cus_fittrack_001", sandboxState.customer?.id)
        assertEquals(1, sandboxState.invoices.size)

        val updatedCustomer = service.syncClientInfoToCustomer(
            existingCustomerId = sandboxState.customer!!.id,
            clientName = "J.P. Westerveld",
            clientEmail = "westerveldjp@gmail.com",
            clientPhone = "+31 6 1234 5678",
            countryName = "Netherlands",
            organization = "FitTrack Global",
            firebaseUid = "uid_test_123"
        ).getOrThrow()
        assertEquals("J.P. Westerveld", updatedCustomer.name)
        assertEquals("NL", fakeApi.updatedCustomerCountry)

        val sub = service.subscribeToFitTrackPlan(
            customerId = updatedCustomer.id,
            planTier = FitTrackPlanTier.FITTRACK_PRO,
            currencyCode = "USD",
            firebaseUid = "uid_test_123"
        ).getOrThrow()
        assertEquals("FitTrack Pro", sub.planName)
        assertEquals("TRIALING", sub.status)
        assertTrue(sub.isActiveOrTrialing)

        val session = service.createCustomerPortalSession(updatedCustomer.id).getOrThrow()
        assertEquals(1, fakeApi.createdPortalConfigCount)
        assertEquals(2, fakeApi.portalSessionAttempts)
        assertEquals("https://billing.stripe.com/p/session/test_fittrack_1234", session.url)
    }

    @Test
    fun `CustomerPortalContent handles FitTrack subscription client info update and invoice tab end-to-end`(): Unit = runBlocking<Unit> {
        val fakeApi = FakeStripeCustomerBillingApi()
        val gateway = buildStubGateway()
        val portalService = StripeCustomerPortalService(
            apiProvider = { fakeApi },
            payoutGateway = gateway,
            secretKeyProvider = { "sk_test_fittrack_123" },
            lastRequestIdProvider = { "req_fittrack_001" }
        )

        val viewModel = GlobalMarketViewModel(
            repository = repository,
            stripePayoutGateway = gateway,
            analyticsLogger = NoOpAnalyticsLogger(),
            enterpriseAiRepository = StubEnterpriseAiRepository(),
            customerPortalService = portalService
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                CustomerPortalContent(
                    viewModel = viewModel,
                    onDismiss = {},
                    onSignOutRequested = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Customer Portal & FitTrack").assertIsDisplayed()

        // Subscribe to FitTrack Pro tier
        composeTestRule.onNodeWithTag("portal_plan_FITTRACK_PRO").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertTrue(viewModel.isSubscribed.value)
        assertEquals("FitTrack Pro", viewModel.userProfile.value.activeSubscriptionPlan)

        val savedTx = db.transactionDao().getAllTransactions().first()
        assertTrue(savedTx.any { it.stripeSubscriptionId == "sub_fittrack_9001" })

        // Launch hosted Stripe Customer Portal session
        composeTestRule.onNodeWithTag("portal_launch_hosted_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("portal_session_url_card").assertIsDisplayed()

        // Switch to Client Info tab and save updated client info
        composeTestRule.onNodeWithTag("portal_tab_client").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("portal_client_name").performTextReplacement("FitTrack Enterprise Owner")
        composeTestRule.onNodeWithTag("portal_save_client_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals("FitTrack Enterprise Owner", viewModel.userProfile.value.name)

        // Switch to Invoices & Auth tab
        composeTestRule.onNodeWithTag("portal_tab_invoices").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("portal_sign_out_btn").assertIsDisplayed()
        composeTestRule.onNodeWithText("STRIPE INVOICE HISTORY (1)").assertIsDisplayed()
    }

    @Test
    fun `disconnecting legacy test Connect replaces with FitTrack and switches Test Sandbox to Live Mode`(): Unit = runBlocking<Unit> {
        StripeHostConfig.bypassConnectedAccountHeader = false
        StripeHostConfig.legacyManusDisconnected = false
        StripeHostConfig.alignPublishableSdkToTestSandbox = false
        StripeHostConfig.fitTrackModus = StripeFitTrackModus.SANDBOX

        try {
            val initService = StripeInitializationService(publishableKeyProvider = { "pk_live_fittrack_123" })
            val gatewayLive = StripePayoutGateway(
                apiProvider = buildStubGatewayLiveApiProvider(),
                publishableKeyProvider = { "pk_live_fittrack_123" },
                secretKeyProvider = { "sk_live_fittrack_123" },
                connectedAccountProvider = { StripeHostConfig.LEGACY_MANUS_CONNECT_ACCOUNT_ID },
                lastRequestIdProvider = { "req_live_fittrack" }
            )
            val repairService = StripeHostRepairService(
                payoutGateway = gatewayLive,
                initializationService = initService,
                publishableKeyProvider = { "pk_live_fittrack_123" },
                secretKeyProvider = { "sk_live_fittrack_123" },
                connectedAccountProvider = { StripeHostConfig.LEGACY_MANUS_CONNECT_ACCOUNT_ID }
            )
            val portalService = StripeCustomerPortalService(
                apiProvider = { FakeStripeCustomerBillingApi() },
                payoutGateway = gatewayLive,
                secretKeyProvider = { "sk_live_fittrack_123" },
                lastRequestIdProvider = { "req_live_fittrack" }
            )

            // 1. In Test Sandbox mode, SDK aligns away from pk_live_ and bypasses legacy Connect
            val sandboxReport = repairService.disconnectLegacyAndSwitchToFitTrack(
                context = context,
                targetLiveMode = false
            )
            assertTrue(StripeHostConfig.bypassConnectedAccountHeader)
            assertTrue(StripeHostConfig.legacyManusDisconnected)
            assertEquals(null, gatewayLive.resolvedConnectedAccountId())
            assertTrue(sandboxReport.legacyManusDisconnected)
            assertEquals(StripeSdkEnvironment.SANDBOX_FALLBACK, initService.resolveEnvironment())

            // 2. Switching from Test Sandbox to Live Mode activates pk_live_ & LIVE • FITTRACK
            val liveState = portalService.switchModusAndSyncFitTrack(
                targetLiveMode = true,
                clientName = "J.P. Westerveld",
                clientEmail = "westerveldjp@gmail.com",
                clientPhone = "+31 20 794 0820",
                countryName = "Netherlands",
                organization = "FitTrack Global",
                firebaseUid = "uid_live_1"
            ).getOrThrow()

            val liveInit = initService.initialize(context)
            assertEquals(StripeSdkEnvironment.LIVE, liveInit.environment)
            assertEquals("pk_live_fittrack_123", liveInit.activePublishableKey)
            assertEquals("LIVE • FITTRACK", liveState.environmentLabel)
            assertEquals(StripeFitTrackModus.LIVE, liveState.fitTrackModus)
            assertTrue(liveState.legacyManusDisconnected)
            assertTrue(liveState.hasLiveKeyParity)
        } finally {
            StripeHostConfig.bypassConnectedAccountHeader = false
            StripeHostConfig.legacyManusDisconnected = false
            StripeHostConfig.alignPublishableSdkToTestSandbox = false
            StripeHostConfig.fitTrackModus = StripeFitTrackModus.SANDBOX
        }
    }

    @Test
    fun `CustomerPortal Live Mode button updates FitTrack modus and flags sk_live requirement when secret is test`(): Unit = runBlocking<Unit> {
        StripeHostConfig.bypassConnectedAccountHeader = false
        StripeHostConfig.fitTrackModus = StripeFitTrackModus.SANDBOX

        try {
            val gateway = buildStubGateway()
            val portalService = StripeCustomerPortalService(
                apiProvider = { FakeStripeCustomerBillingApi() },
                payoutGateway = gateway,
                secretKeyProvider = { "sk_test_fittrack_123" },
                lastRequestIdProvider = { "req_fittrack_ui" }
            )
            val viewModel = GlobalMarketViewModel(
                repository = repository,
                stripePayoutGateway = gateway,
                analyticsLogger = NoOpAnalyticsLogger(),
                enterpriseAiRepository = StubEnterpriseAiRepository(),
                customerPortalService = portalService
            )

            composeTestRule.setContent {
                MyApplicationTheme {
                    CustomerPortalContent(
                        viewModel = viewModel,
                        onDismiss = {},
                        onSignOutRequested = {}
                    )
                }
            }
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithTag("fittrack_modus_live_btn").performScrollTo().performClick()
            composeTestRule.waitForIdle()

            assertEquals(StripeFitTrackModus.LIVE, viewModel.stripeSandboxState.value.fitTrackModus)
            assertTrue(viewModel.stripeSandboxState.value.legacyManusDisconnected)
            assertTrue(
                viewModel.stripeSandboxState.value.errorMessage?.contains("sk_live_") == true
            )
        } finally {
            StripeHostConfig.bypassConnectedAccountHeader = false
            StripeHostConfig.legacyManusDisconnected = false
            StripeHostConfig.alignPublishableSdkToTestSandbox = false
            StripeHostConfig.fitTrackModus = StripeFitTrackModus.SANDBOX
        }
    }

    private fun buildStubGatewayLiveApiProvider(): () -> StripePayoutApiService = {
        object : StripePayoutApiService {
            override suspend fun getBalance(authorization: String, stripeAccount: String?) =
                StripeBalanceResponseDto(
                    livemode = true,
                    available = listOf(StripeCurrencyBalanceDto(amountMinor = 50000, currency = "usd")),
                    pending = emptyList()
                )

            override suspend fun listPayouts(authorization: String, limit: Int, stripeAccount: String?) =
                StripePayoutListResponseDto(data = emptyList())

            override suspend fun getAccount(authorization: String, stripeAccount: String?) =
                StripeAccountDto(
                    id = "acct_fittrack_live",
                    country = "NL",
                    defaultCurrency = "eur",
                    payoutsEnabled = true,
                    chargesEnabled = true,
                    businessProfile = StripeBusinessProfileDto(name = "FitTrack Live Workspace")
                )

            override suspend fun createPayout(
                authorization: String,
                amountMinor: Long,
                currencyLowercase: String,
                method: String,
                destination: String?,
                description: String?,
                statementDescriptor: String?,
                metadataSource: String,
                idempotencyKey: String?,
                stripeAccount: String?
            ) = throw UnsupportedOperationException("not used")

            override suspend fun cancelPayout(
                authorization: String,
                payoutId: String,
                stripeAccount: String?
            ) = throw UnsupportedOperationException("not used")

            override suspend fun createPaymentIntent(
                authorization: String,
                amountMinor: Long,
                currencyLowercase: String,
                automaticPaymentMethodsEnabled: Boolean,
                description: String?,
                receiptEmail: String?,
                metadataSource: String,
                idempotencyKey: String?,
                stripeAccount: String?
            ) = throw UnsupportedOperationException("not used")
        }
    }
}
