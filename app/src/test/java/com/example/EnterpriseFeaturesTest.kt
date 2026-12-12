package com.example

import android.content.Context
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AirCardSkinEngine
import com.example.data.AppDatabase
import com.example.data.EnterpriseAiRepository
import com.example.data.EnterpriseAiRole
import com.example.data.EnterpriseChatMessageEntity
import com.example.data.EnterpriseChatUiState
import com.example.data.SalesTerminalAnalyticsLogger
import com.example.data.StripeCurrencyBalanceDto
import com.example.data.StripeBalanceResponseDto
import com.example.data.StripeHostConfig
import com.example.data.StripeHostRepairService
import com.example.data.StripePayoutApiService
import com.example.data.StripePayoutGateway
import com.example.data.StripePayoutListResponseDto
import com.example.data.TransactionRepository
import com.example.ui.AirCardStudioContent
import com.example.ui.Enterprise3dShowcaseContent
import com.example.ui.EnterpriseAiChatContent
import com.example.ui.EnterpriseSqlInspectorContent
import com.example.ui.GlobalMarketViewModel
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
class EnterpriseFeaturesTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: TransactionRepository

    private class FakeEnterpriseAiRepository(
        private val chunks: List<String> = listOf("FX spread is ", "optimal on SEPA Instant."),
        private val shouldFailWith: Exception? = null
    ) : EnterpriseAiRepository {
        var lastRole: EnterpriseAiRole? = null
        var lastHistorySize: Int = -1
        var lastTelemetry: String = ""
        var lastPrompt: String = ""

        override fun streamReply(
            role: EnterpriseAiRole,
            history: List<EnterpriseChatMessageEntity>,
            userPrompt: String,
            liveContextSummary: String
        ): Flow<String> = flow {
            lastRole = role
            lastHistorySize = history.size
            lastTelemetry = liveContextSummary
            lastPrompt = userPrompt
            shouldFailWith?.let { throw it }
            chunks.forEach { emit(it) }
        }
    }

    private class NoOpAnalyticsLogger : SalesTerminalAnalyticsLogger {
        val loggedEvents = mutableListOf<String>()
        override fun logEvent(eventName: String, params: Map<String, Any>) {
            loggedEvents.add(eventName)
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
    fun `enterprise chat messages persist per role in Room SQLite and support multi-turn history`(): Unit = runBlocking<Unit> {
        val fakeAi = FakeEnterpriseAiRepository()
        val analytics = NoOpAnalyticsLogger()
        val viewModel = GlobalMarketViewModel(
            repository = repository,
            analyticsLogger = analytics,
            enterpriseAiRepository = fakeAi
        )

        val collectJob = launch(kotlinx.coroutines.Dispatchers.Unconfined) {
            viewModel.enterpriseChatMessages.collect {}
        }
        try {
            suspend fun awaitTurnSize(expectedSize: Int): List<EnterpriseChatMessageEntity> {
                var attempts = 0
                while (viewModel.enterpriseChatMessages.value.size < expectedSize && attempts < 100) {
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                    kotlinx.coroutines.delay(25)
                    attempts++
                }
                return viewModel.enterpriseChatMessages.value
            }

            viewModel.sendEnterpriseAiPrompt("Analyze our EUR settlement rail")
            val turn1 = awaitTurnSize(2)
            assertEquals(2, turn1.size)
            assertEquals("user", turn1[0].senderRole)
            assertEquals("model", turn1[1].senderRole)
            assertEquals("FX spread is optimal on SEPA Instant.", turn1[1].messageText)
            assertTrue(fakeAi.lastTelemetry.contains("Active Currency=EUR"))

            // Second turn carries prior 2 messages into history and switches models properly
            viewModel.sendEnterpriseAiPrompt("What about payout threshold?")
            val turn2 = awaitTurnSize(4)
            assertEquals(2, fakeAi.lastHistorySize)
            assertEquals(4, turn2.size)

            // Switching to Risk & Compliance Auditor uses gemini-4-argon and separate thread
            viewModel.selectEnterpriseAiRole(EnterpriseAiRole.RISK_COMPLIANCE_AUDITOR)
            val riskMessages = kotlinx.coroutines.withTimeout(5000L) {
                repository.observeEnterpriseChatMessagesForRole(
                    EnterpriseAiRole.RISK_COMPLIANCE_AUDITOR.roleKey
                ).first()
            }
            assertEquals(0, riskMessages.size)
            assertEquals("gemini-4-argon", EnterpriseAiRole.RISK_COMPLIANCE_AUDITOR.modelId)

            // Verify supported Gemini 3.x / 4 models across all roles
            EnterpriseAiRole.values().forEach { role ->
                assertTrue(
                    role.modelId in setOf("gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-4-argon")
                )
            }
        } finally {
            collectJob.cancel()
        }
    }

    @Test
    fun `Firebase AI Logic errors surface authentically to EnterpriseChatUiState Error`(): Unit = runBlocking<Unit> {
        val failingAi = FakeEnterpriseAiRepository(
            shouldFailWith = IllegalStateException("App Check token rejected (403)")
        )
        val viewModel = GlobalMarketViewModel(
            repository = repository,
            analyticsLogger = NoOpAnalyticsLogger(),
            enterpriseAiRepository = failingAi
        )

        viewModel.sendEnterpriseAiPrompt("Run risk audit")
        // Wait briefly for coroutine state transition while draining MainLooper in Robolectric
        var state = viewModel.enterpriseChatUiState.value
        var attempts = 0
        while (state !is EnterpriseChatUiState.Error && attempts < 40) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            kotlinx.coroutines.delay(25)
            state = viewModel.enterpriseChatUiState.value
            attempts++
        }
        assertTrue(state is EnterpriseChatUiState.Error)
        assertEquals("App Check token rejected (403)", (state as EnterpriseChatUiState.Error).message)

        val messages = kotlinx.coroutines.withTimeout(5000L) {
            repository.observeEnterpriseChatMessagesForRole(
                EnterpriseAiRole.TREASURY_STRATEGIST.roleKey
            ).first { it.isNotEmpty() }
        }
        assertEquals(1, messages.size) // Only user prompt saved, no fake/mock AI reply inserted
    }

    @Test
    fun `EnterpriseAiChatContent renders role switcher, input composer, and submits prompts`() {
        val fakeAi = FakeEnterpriseAiRepository(chunks = listOf("Ready for APAC settlement."))
        val viewModel = GlobalMarketViewModel(
            repository = repository,
            analyticsLogger = NoOpAnalyticsLogger(),
            enterpriseAiRepository = fakeAi
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                EnterpriseAiChatContent(viewModel = viewModel, onDismiss = {})
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Gemini Enterprise Copilot").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ai_role_chip_${EnterpriseAiRole.POS_FLOOR_ASSISTANT.roleKey}").performClick()
        composeTestRule.onNodeWithTag("ai_chat_input").performTextInput("Quick bundle tip?")
        composeTestRule.onNodeWithTag("ai_chat_send_button").performClick()
        composeTestRule.waitForIdle()

        assertEquals(EnterpriseAiRole.POS_FLOOR_ASSISTANT, fakeAi.lastRole)
        assertEquals("Quick bundle tip?", fakeAi.lastPrompt)
    }

    @Test
    fun `EnterpriseSqlInspectorContent displays Room tables and switches tabs`() {
        val viewModel = GlobalMarketViewModel(
            repository = repository,
            analyticsLogger = NoOpAnalyticsLogger(),
            enterpriseAiRepository = FakeEnterpriseAiRepository()
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                EnterpriseSqlInspectorContent(viewModel = viewModel, onDismiss = {})
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("SQLite & Cloud Ledger").assertIsDisplayed()
        composeTestRule.onNodeWithTag("sql_inspector_list")
            .performScrollToNode(hasText("enterprise_chat_messages"))
        composeTestRule.onNodeWithText("enterprise_chat_messages").assertIsDisplayed()
        composeTestRule.onNodeWithTag("sql_inspector_tab_1").performClick()
        composeTestRule.onNodeWithTag("sql_inspector_tab_2").performClick()
        composeTestRule.waitForIdle()
    }

    @Test
    fun `Enterprise3dShowcaseContent renders compact dock, camera presets, and spin toggle`() {
        val viewModel = GlobalMarketViewModel(
            repository = repository,
            analyticsLogger = NoOpAnalyticsLogger(),
            enterpriseAiRepository = FakeEnterpriseAiRepository()
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                Enterprise3dShowcaseContent(viewModel = viewModel, onDismiss = {})
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("3D Settlement Twin").assertIsDisplayed()
        composeTestRule.onNodeWithTag("scene_3d_control_dock").assertIsDisplayed()
        composeTestRule.onNodeWithTag("scene_3d_preset_terminal").performClick()
        composeTestRule.onNodeWithTag("scene_3d_spin_toggle").performClick()
        composeTestRule.waitForIdle()
    }

    @Test
    fun `AirCardSkinEngine renders 1536x969 ISO bitmap with holo foil and embossed name`() {
        val rawPhoto = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888)
        val composite = AirCardSkinEngine.renderCardComposite(
            preset = AirCardSkinEngine.presets.first(),
            customArtwork = rawPhoto,
            cardholderName = "J.P. Westerveld",
            issuerName = "Glaba Pro",
            last4 = "4242",
            holoIntensity = 0.35f,
            targetWidth = AirCardSkinEngine.EXPORT_WIDTH,
            targetHeight = AirCardSkinEngine.EXPORT_HEIGHT
        )
        assertEquals(AirCardSkinEngine.EXPORT_WIDTH, composite.width)
        assertEquals(AirCardSkinEngine.EXPORT_HEIGHT, composite.height)
        val pngBytes = AirCardSkinEngine.toPngBytes(composite)
        assertTrue(pngBytes.size > 1000)
        composite.recycle()
        rawPhoto.recycle()
    }

    @Test
    fun `StripeHostRepairService diagnoses key mode mismatch and repairs self-account Connect routing`(): Unit = runBlocking<Unit> {
        StripeHostConfig.bypassConnectedAccountHeader = false
        StripeHostConfig.alignPublishableSdkToTestSandbox = false

        try {
            val stubGateway = StripePayoutGateway(
                apiProvider = {
                    object : StripePayoutApiService {
                        override suspend fun getBalance(authorization: String, stripeAccount: String?) =
                            StripeBalanceResponseDto(
                                livemode = false,
                                available = listOf(StripeCurrencyBalanceDto(amountMinor = 25000, currency = "usd")),
                                pending = emptyList()
                            )

                        override suspend fun listPayouts(authorization: String, limit: Int, stripeAccount: String?) =
                            StripePayoutListResponseDto(data = emptyList())

                        override suspend fun getAccount(authorization: String, stripeAccount: String?) =
                            throw UnsupportedOperationException("skip")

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
                        ) = throw UnsupportedOperationException("skip")

                        override suspend fun cancelPayout(
                            authorization: String,
                            payoutId: String,
                            stripeAccount: String?
                        ) = throw UnsupportedOperationException("skip")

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
                        ) = throw UnsupportedOperationException("skip")
                    }
                },
                publishableKeyProvider = { "pk_live_51NUY0ZLUEYS2OcJWTest" },
                secretKeyProvider = { "sk_test_51UDl3lBnYJIyPSrlTest" },
                connectedAccountProvider = { "acct_1UDl3lBnYJIyPSrl" },
                lastRequestIdProvider = { "req_test_host_123" }
            )

            val repairService = StripeHostRepairService(
                payoutGateway = stubGateway,
                publishableKeyProvider = { "pk_live_51NUY0ZLUEYS2OcJWTest" },
                secretKeyProvider = { "sk_test_51UDl3lBnYJIyPSrlTest" },
                connectedAccountProvider = { "acct_1UDl3lBnYJIyPSrl" }
            )

            val initial = repairService.diagnose()
            assertTrue(initial.hasKeyModeMismatch)
            assertEquals(false, initial.overallHealthy)

            val repaired = repairService.repairStripeHost(context = null)
            assertTrue(StripeHostConfig.bypassConnectedAccountHeader)
            assertTrue(StripeHostConfig.alignPublishableSdkToTestSandbox)
            assertTrue(repaired.overallHealthy)
            assertTrue(repaired.repairActionsApplied.size >= 2)
        } finally {
            StripeHostConfig.bypassConnectedAccountHeader = false
            StripeHostConfig.alignPublishableSdkToTestSandbox = false
        }
    }

    @Test
    fun `AirCardStudioContent switches between Card Skin Studio and Repair StripeHost tabs`() {
        val viewModel = GlobalMarketViewModel(
            repository = repository,
            analyticsLogger = NoOpAnalyticsLogger(),
            enterpriseAiRepository = FakeEnterpriseAiRepository()
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                AirCardStudioContent(viewModel = viewModel, onDismiss = {})
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("AirCard Studio & StripeHost").assertIsDisplayed()
        composeTestRule.onNodeWithTag("aircard_live_preview").assertIsDisplayed()
        composeTestRule.onNodeWithTag("aircard_save_profile_button").performClick()
        composeTestRule.onNodeWithTag("aircard_tab_stripehost").performClick()
        composeTestRule.onNodeWithTag("repair_stripehost_button").assertIsDisplayed()
        composeTestRule.waitForIdle()
    }
}
