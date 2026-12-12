package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.DepartmentAiAnalyzer
import com.example.data.DepartmentAnalysisUiState
import com.example.data.DepartmentAssessmentResult
import com.example.data.DepartmentWorkflowType
import com.example.data.EnterpriseAiRepository
import com.example.data.EnterpriseAiRole
import com.example.data.EnterpriseChatMessageEntity
import com.example.data.FirebaseDepartmentAiAnalyzer
import com.example.data.SalesTerminalAnalyticsLogger
import com.example.data.TransactionRepository
import androidx.lifecycle.ViewModelStore
import com.example.ui.DepartmentWorkflowsContent
import com.example.ui.GlobalMarketViewModel
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel8, sdk = [36])
class DepartmentWorkflowsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: TransactionRepository
    private val viewModelStore = ViewModelStore()

    private class FakeEnterpriseAiRepository : EnterpriseAiRepository {
        var lastRole: EnterpriseAiRole? = null
        override fun streamReply(
            role: EnterpriseAiRole,
            history: List<EnterpriseChatMessageEntity>,
            userPrompt: String,
            liveContextSummary: String
        ): Flow<String> = flow {
            lastRole = role
            emit("Vervolgadvies gereed voor ${role.displayTitle}.")
        }
    }

    private class FakeDepartmentAiAnalyzer(
        private val shouldFailWith: Exception? = null
    ) : DepartmentAiAnalyzer {
        var lastDepartment: DepartmentWorkflowType? = null
        var lastInput: String = ""

        override suspend fun analyze(
            department: DepartmentWorkflowType,
            userInput: String
        ): DepartmentAssessmentResult {
            lastDepartment = department
            lastInput = userInput
            shouldFailWith?.let { throw it }
            return DepartmentAssessmentResult(
                departmentId = department.departmentId,
                departmentTitle = department.title,
                categorie = department.badgeLabel,
                prioriteitOfUrgentie = "Hoog (P2)",
                statusBeoordeling = "Onvolledig — Actie vereist",
                samenvatting = "Beoordeling uitgevoerd voor ${department.title} op basis van ${department.knowledgeBaseTitle}.",
                ontbrekendeGegevens = listOf("Kostenplaatsverificatie ontbreekt", "Managerakkoord vereist"),
                aanbevolenActies = listOf(
                    "Controleer ontbrekende gegevens bij aanvrager",
                    "Volg stap 2 uit ${department.knowledgeBaseTitle}"
                ),
                beleidsReferentie = department.knowledgeBaseTitle,
                rawInput = userInput,
                modelUsed = department.modelId
            )
        }
    }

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
        viewModelStore.clear()
        Thread.sleep(150)
        db.close()
    }

    @Test
    fun `all 12 Dutch departments are configured with supported Gemini models and linked Copilot roles`() {
        val allDepts = DepartmentWorkflowType.values()
        assertEquals(12, allDepts.size)

        val allowedModels = setOf("gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-4-argon")
        val roleKeys = EnterpriseAiRole.values().map { it.roleKey }.toSet()

        allDepts.forEach { dept ->
            assertTrue("${dept.title} model unsupported", dept.modelId in allowedModels)
            assertTrue("${dept.title} linked role missing", dept.linkedAiRoleName in roleKeys)
            assertTrue("${dept.title} knowledge base empty", dept.knowledgeBaseRules.isNotBlank())
            assertTrue("${dept.title} should have 3 sample cases", dept.sampleCases.size == 3)
        }

        assertNotNull(allDepts.find { it.title == "IT-ondersteuning" })
        assertNotNull(allDepts.find { it.title == "HR" })
        assertNotNull(allDepts.find { it.title == "Financiën" })
        assertNotNull(allDepts.find { it.title == "Verkoop" })
        assertNotNull(allDepts.find { it.title == "Klantenservice" })
        assertNotNull(allDepts.find { it.title == "Operationele controle" })
        assertNotNull(allDepts.find { it.title == "Juridische aspecten of naleving" })
        assertNotNull(allDepts.find { it.title == "Onderwijs of training" })
        assertNotNull(allDepts.find { it.title == "Marketing" })
        assertNotNull(allDepts.find { it.title == "Faciliteiten" })
        assertNotNull(allDepts.find { it.title == "Verzekeringen of schadeclaims" })
        assertNotNull(allDepts.find { it.title == "Projectmanagement" })
    }

    @Test
    fun `parseAssessmentJson parses raw Gemini structured JSON cleanly`() {
        val rawJson = """
            {
              "categorie": "Projectaanvraag ERP",
              "prioriteitOfUrgentie": "Normaal",
              "statusBeoordeling": "Onvolledig",
              "samenvatting": "Projectvoorstel voor cloud-facturatie heeft nog geen capaciteitsraming.",
              "ontbrekendeGegevens": ["Budgetraming in EUR", "Risicoanalyse"],
              "aanbevolenActies": ["Vul FTE-inzet in", "Voeg go-live mijlpalen toe"],
              "beleidsReferentie": "Projectaanvraagformulier (Verplichte Project Charter Velden)"
            }
        """.trimIndent()

        val parsed = FirebaseDepartmentAiAnalyzer.parseAssessmentJson(
            jsonText = rawJson,
            department = DepartmentWorkflowType.PROJECT_MANAGEMENT,
            rawInput = "ERP migratie voorstel"
        )

        assertEquals("Projectmanagement", parsed.departmentTitle)
        assertEquals("Projectaanvraag ERP", parsed.categorie)
        assertEquals("Onvolledig", parsed.statusBeoordeling)
        assertEquals(2, parsed.ontbrekendeGegevens.size)
        assertEquals("Budgetraming in EUR", parsed.ontbrekendeGegevens[0])
        assertEquals(2, parsed.aanbevolenActies.size)
        assertEquals("gemini-3.8-flash", parsed.modelUsed)
    }

    @Test
    fun `ViewModel analyzes departmental case and surfaces authentic AI errors`() = runBlocking {
        val fakeAnalyzer = FakeDepartmentAiAnalyzer()
        val vm = GlobalMarketViewModel(
            repository = repository,
            analyticsLogger = NoOpAnalyticsLogger(),
            enterpriseAiRepository = FakeEnterpriseAiRepository(),
            departmentAiAnalyzer = fakeAnalyzer
        ).also { viewModelStore.put("vm1", it) }

        vm.selectDepartment(DepartmentWorkflowType.FINANCE_PURCHASING)
        vm.analyzeDepartmentCase("Aankoop nieuwe SaaS licentie €4.200 zonder security check")

        var attempts = 0
        while (vm.departmentAnalysisUiState.value !is DepartmentAnalysisUiState.Success && attempts < 25) {
            delay(20)
            attempts++
        }

        val state = vm.departmentAnalysisUiState.value
        assertTrue(state is DepartmentAnalysisUiState.Success)
        assertEquals(DepartmentWorkflowType.FINANCE_PURCHASING, fakeAnalyzer.lastDepartment)
        assertEquals(1, vm.departmentHistory.value.size)

        // Error transparency check
        val failingVm = GlobalMarketViewModel(
            repository = repository,
            analyticsLogger = NoOpAnalyticsLogger(),
            enterpriseAiRepository = FakeEnterpriseAiRepository(),
            departmentAiAnalyzer = FakeDepartmentAiAnalyzer(
                shouldFailWith = IllegalStateException("App Check attestation rejected (403)")
            )
        ).also { viewModelStore.put("vm2", it) }
        failingVm.analyzeDepartmentCase("Test ticket")
        var errAttempts = 0
        while (failingVm.departmentAnalysisUiState.value !is DepartmentAnalysisUiState.Error && errAttempts < 25) {
            delay(20)
            errAttempts++
        }
        val errState = failingVm.departmentAnalysisUiState.value
        assertTrue(errState is DepartmentAnalysisUiState.Error)
        assertEquals("App Check attestation rejected (403)", (errState as DepartmentAnalysisUiState.Error).message)
    }

    @Test
    fun `DepartmentWorkflowsContent switches departments, toggles knowledge base, runs analysis, and hands off to Copilot`() {
        val fakeAnalyzer = FakeDepartmentAiAnalyzer()
        val fakeCopilot = FakeEnterpriseAiRepository()
        val viewModel = GlobalMarketViewModel(
            repository = repository,
            analyticsLogger = NoOpAnalyticsLogger(),
            enterpriseAiRepository = fakeCopilot,
            departmentAiAnalyzer = fakeAnalyzer
        ).also { viewModelStore.put("vm3", it) }

        composeTestRule.setContent {
            MyApplicationTheme {
                DepartmentWorkflowsContent(viewModel = viewModel, onDismiss = {})
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Afdelingswerkstromen (12 AI-modules)").assertIsDisplayed()

        // Filter and switch to Projectmanagement
        composeTestRule.onNodeWithTag("dept_search_input").performTextInput("Project")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("dept_chip_${DepartmentWorkflowType.PROJECT_MANAGEMENT.departmentId}").performClick()
        composeTestRule.waitForIdle()

        // Expand Knowledge Base rules
        composeTestRule.onNodeWithTag("dept_kb_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("dept_kb_panel").assertIsDisplayed()

        // Click a sample case & analyze
        composeTestRule.onNodeWithTag("dept_sample_${DepartmentWorkflowType.PROJECT_MANAGEMENT.departmentId}_0").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("dept_analyze_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("dept_result_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("dept_missing_fields_box").performScrollTo().assertIsDisplayed()

        // Continue in Gemini Copilot
        composeTestRule.onNodeWithTag("dept_continue_in_copilot_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        assertTrue(viewModel.isEnterpriseAiChatOpen.value)
        assertEquals(EnterpriseAiRole.PROJECT_INTAKE_MANAGER, viewModel.selectedAiRole.value)
    }
}
