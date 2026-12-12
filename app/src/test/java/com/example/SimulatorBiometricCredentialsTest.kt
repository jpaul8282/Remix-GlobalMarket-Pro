package com.example

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.credentials.GetPasswordOption
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AndroidSimulatorSecurityGateway
import com.example.data.AppDatabase
import com.example.data.BiometricCapabilityReport
import com.example.data.BiometricHardwareStatus
import com.example.data.EnterpriseAiRepository
import com.example.data.EnterpriseAiRole
import com.example.data.EnterpriseChatMessageEntity
import com.example.data.SalesTerminalAnalyticsLogger
import com.example.data.SimulatorAuthResult
import com.example.data.SimulatorSecurityGateway
import com.example.data.TransactionRepository
import com.example.ui.GlobalMarketViewModel
import com.example.ui.LocalizedPaymentSimulator
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel8, sdk = [36])
class SimulatorBiometricCredentialsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: TransactionRepository

    private class RecordingAnalyticsLogger : SalesTerminalAnalyticsLogger {
        val events = mutableListOf<String>()
        override fun logEvent(eventName: String, params: Map<String, Any>) {
            events.add(eventName)
        }
    }

    private class StubEnterpriseAiRepository : EnterpriseAiRepository {
        override fun streamReply(
            role: EnterpriseAiRole,
            history: List<EnterpriseChatMessageEntity>,
            userPrompt: String,
            liveContextSummary: String
        ): Flow<String> = flow { emit("ok") }
    }

    private class FakeSimulatorSecurityGateway : SimulatorSecurityGateway {
        var nextBiometricResult: SimulatorAuthResult =
            SimulatorAuthResult.Verified("Biometric Sensor", "Hardware Keystore Biometric")
        var nextCredentialsResult: SimulatorAuthResult =
            SimulatorAuthResult.Verified("Jetpack Credentials (Biometric Passkey)", "androidx.credentials.TYPE_PUBLIC_KEY_CREDENTIAL")
        var biometricCalls = 0
        var credentialCalls = 0

        override fun inspectCapability(context: Context): BiometricCapabilityReport {
            return BiometricCapabilityReport(
                status = BiometricHardwareStatus.AVAILABLE_BIOMETRIC_OR_CREDENTIAL,
                summaryLabel = "Class 3 Biometric + Jetpack Credentials Ready",
                supportsStrongBiometric = true,
                supportsDeviceCredential = true,
                supportsJetpackCredentials = true
            )
        }

        override fun authenticateBiometric(context: Context, onResult: (SimulatorAuthResult) -> Unit) {
            biometricCalls++
            onResult(nextBiometricResult)
        }

        override suspend fun authenticateWithJetpackCredentials(context: Context): SimulatorAuthResult {
            credentialCalls++
            return nextCredentialsResult
        }

        override fun createBiometricEnrollIntent(): Intent = Intent("android.settings.BIOMETRIC_ENROLL")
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
    fun `AndroidSimulatorSecurityGateway builds Jetpack CredentialRequest with Passkey GoogleId and Password options`() {
        val gateway = AndroidSimulatorSecurityGateway()
        val request = gateway.buildJetpackCredentialRequest(
            serverClientId = "test-client-id.example.com",
            filterByAuthorizedAccounts = true,
            passkeyRequestJson = """{"challenge":"abc123","rpId":"glaba.pro"}"""
        )

        assertEquals(3, request.credentialOptions.size)
        assertTrue(request.credentialOptions.any { it is GetPublicKeyCredentialOption })
        assertTrue(request.credentialOptions.any { it is com.google.android.libraries.identity.googleid.GetGoogleIdOption })
        assertTrue(request.credentialOptions.any { it is GetPasswordOption })
    }

    @Test
    fun `simulator biometric gate blocks modal access until unlocked via Biometrics or Jetpack Credentials and supports re-lock`() {
        val fakeSecurity = FakeSimulatorSecurityGateway()
        val analytics = RecordingAnalyticsLogger()
        val viewModel = GlobalMarketViewModel(
            repository = repository,
            analyticsLogger = analytics,
            enterpriseAiRepository = StubEnterpriseAiRepository(),
            simulatorSecurityGateway = fakeSecurity
        )

        viewModel.armSimulatorBiometricLock(context)
        assertTrue(viewModel.simulatorSecurityState.value.isLocked)

        // Attempt to open simulator modal while locked should be blocked
        viewModel.openSimulatorModal()
        assertFalse(viewModel.isSimulatorModalOpen.value)

        composeTestRule.setContent {
            MyApplicationTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    LocalizedPaymentSimulator(viewModel = viewModel)
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("simulator_biometric_lock_gate").assertIsDisplayed()
        composeTestRule.onNodeWithTag("simulator_unlock_biometric_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("simulator_unlock_credentials_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("simulator_simulate_button").assertDoesNotExist()

        // First test biometric cancellation displays error and stays locked
        fakeSecurity.nextBiometricResult = SimulatorAuthResult.Cancelled
        composeTestRule.onNodeWithTag("simulator_unlock_biometric_btn").performClick()
        composeTestRule.waitForIdle()
        assertTrue(viewModel.simulatorSecurityState.value.isLocked)
        composeTestRule.onNodeWithTag("simulator_biometric_error").assertIsDisplayed()

        // Unlock via Jetpack Credentials
        composeTestRule.onNodeWithTag("simulator_unlock_credentials_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, fakeSecurity.credentialCalls)
        assertFalse(viewModel.simulatorSecurityState.value.isLocked)
        assertTrue(analytics.events.contains("simulator_credentials_unlocked"))

        composeTestRule.onNodeWithTag("simulator_unlocked_badge").assertIsDisplayed()
        composeTestRule.onNodeWithTag("simulator_simulate_button").performScrollTo().assertIsDisplayed()

        // Now simulator modal opens cleanly
        viewModel.openSimulatorModal()
        assertTrue(viewModel.isSimulatorModalOpen.value)

        // Manual re-lock closes modal and restores biometric gate
        composeTestRule.onNodeWithTag("simulator_lock_now_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertTrue(viewModel.simulatorSecurityState.value.isLocked)
        assertFalse(viewModel.isSimulatorModalOpen.value)
        composeTestRule.onNodeWithTag("simulator_biometric_lock_gate").assertIsDisplayed()

        // Guard toggle off unlocks immediately
        viewModel.setSimulatorBiometricGuardEnabled(false, context)
        composeTestRule.waitForIdle()
        assertFalse(viewModel.simulatorSecurityState.value.isLocked)
        composeTestRule.onNodeWithTag("simulator_simulate_button").performScrollTo().assertIsDisplayed()
    }
}
