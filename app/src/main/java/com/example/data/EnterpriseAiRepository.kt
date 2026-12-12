package com.example.data

import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.content
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

enum class EnterpriseAiRole(
    val roleKey: String,
    val displayTitle: String,
    val badgeLabel: String,
    val modelId: String,
    val modelTierLabel: String,
    val systemInstruction: String,
    val starterPrompts: List<String>
) {
    TREASURY_STRATEGIST(
        roleKey = "TREASURY_STRATEGIST",
        displayTitle = "Treasury & FX Strategist",
        badgeLabel = "FX & Payouts",
        modelId = "gemini-3.8-flash",
        modelTierLabel = "Gemini 3.8 Flash",
        systemInstruction = """
            You are the GlobalMarket Pro Enterprise Treasury & FX Strategist.
            Advise merchants on cross-border currency settlement, Stripe payout timing, FX spread exposure,
            and localized payment rails (SEPA, PIX, Konbini, iDEAL, FPX, Faster Payments).
            Keep responses concise, structured with actionable numbers, and grounded in the live terminal snapshot provided.
        """.trimIndent(),
        starterPrompts = listOf(
            "Optimize settlement rail and currency mix for our active cart",
            "Compare instant vs standard Stripe payout cost on current volume",
            "Summarize regional FX risk across EUR, GBP, and JPY"
        )
    ),
    RISK_COMPLIANCE_AUDITOR(
        roleKey = "RISK_COMPLIANCE_AUDITOR",
        displayTitle = "Risk & Compliance Auditor",
        badgeLabel = "Deep Reasoning",
        modelId = "gemini-4-argon",
        modelTierLabel = "Gemini 4 Argon",
        systemInstruction = """
            You are the GlobalMarket Pro Enterprise Risk, 3DS2 SCA & Compliance Auditor.
            Analyze multi-currency transaction anomalies, cross-border AML velocity, PCI/SCA readiness,
            and Room SQLite vs Cloud Firestore audit trail integrity with rigorous step-by-step reasoning.
        """.trimIndent(),
        starterPrompts = listOf(
            "Audit 3DS2 SCA compliance for high-ticket EU & UK card payments",
            "Assess ledger reconciliation posture between Room SQLite and Firestore",
            "Design velocity thresholds for multi-currency terminal refunds"
        )
    ),
    POS_FLOOR_ASSISTANT(
        roleKey = "POS_FLOOR_ASSISTANT",
        displayTitle = "POS Floor Copilot",
        badgeLabel = "Ultra-Fast",
        modelId = "gemini-3.5-flash-lite",
        modelTierLabel = "Gemini 3.5 Flash-Lite",
        systemInstruction = """
            You are the GlobalMarket Pro POS Floor Assistant.
            Deliver rapid, concise checkout guidance, QR SKU cart upsell suggestions,
            and instant localized customer scripts for in-store associates.
        """.trimIndent(),
        starterPrompts = listOf(
            "Draft a polite 2-sentence script explaining dynamic currency choice at checkout",
            "Suggest a hardware + SaaS bundle upsell from active SKU inventory",
            "Give a quick checklist before running a Stripe Terminal payment"
        )
    ),
    GROWTH_ARCHITECT(
        roleKey = "GROWTH_ARCHITECT",
        displayTitle = "Global Growth Architect",
        badgeLabel = "Marketing",
        modelId = "gemini-3.8-flash",
        modelTierLabel = "Gemini 3.8 Flash",
        systemInstruction = """
            You are the GlobalMarket Pro Growth & Partner Expansion Architect.
            Help merchants structure referral tiers, localized promo campaigns, and international market entry plans.
            Provide concise, ready-to-launch copy and conversion metrics.
        """.trimIndent(),
        starterPrompts = listOf(
            "Create a Q4 localized promo brief for APAC & EU retail buyers",
            "Design a 25% VIP partner onboarding cadence for Glaba Pro",
            "Recommend A/B checkout rail experiments to lift conversion"
        )
    ),
    IT_SUPPORT_AGENT(
        roleKey = "IT_SUPPORT_AGENT",
        displayTitle = "IT-ondersteuning",
        badgeLabel = "Tickets & SLA",
        modelId = DepartmentWorkflowType.IT_SUPPORT.modelId,
        modelTierLabel = DepartmentWorkflowType.IT_SUPPORT.modelTierLabel,
        systemInstruction = DepartmentWorkflowType.IT_SUPPORT.systemInstruction,
        starterPrompts = DepartmentWorkflowType.IT_SUPPORT.sampleCases.map { it.content }
    ),
    HR_ONBOARDING_SPECIALIST(
        roleKey = "HR_ONBOARDING_SPECIALIST",
        displayTitle = "HR Onboarding",
        badgeLabel = "Handboek",
        modelId = DepartmentWorkflowType.HR_ONBOARDING.modelId,
        modelTierLabel = DepartmentWorkflowType.HR_ONBOARDING.modelTierLabel,
        systemInstruction = DepartmentWorkflowType.HR_ONBOARDING.systemInstruction,
        starterPrompts = DepartmentWorkflowType.HR_ONBOARDING.sampleCases.map { it.content }
    ),
    FINANCE_APPROVAL_REVIEWER(
        roleKey = "FINANCE_APPROVAL_REVIEWER",
        displayTitle = "Financiën Inkoop",
        badgeLabel = "Mandaat",
        modelId = DepartmentWorkflowType.FINANCE_PURCHASING.modelId,
        modelTierLabel = DepartmentWorkflowType.FINANCE_PURCHASING.modelTierLabel,
        systemInstruction = DepartmentWorkflowType.FINANCE_PURCHASING.systemInstruction,
        starterPrompts = DepartmentWorkflowType.FINANCE_PURCHASING.sampleCases.map { it.content }
    ),
    SALES_ENABLEMENT_ADVISOR(
        roleKey = "SALES_ENABLEMENT_ADVISOR",
        displayTitle = "Verkoop & Offertes",
        badgeLabel = "Richtlijnen",
        modelId = DepartmentWorkflowType.SALES_QUOTES.modelId,
        modelTierLabel = DepartmentWorkflowType.SALES_QUOTES.modelTierLabel,
        systemInstruction = DepartmentWorkflowType.SALES_QUOTES.systemInstruction,
        starterPrompts = DepartmentWorkflowType.SALES_QUOTES.sampleCases.map { it.content }
    ),
    CUSTOMER_SERVICE_TRIAGE(
        roleKey = "CUSTOMER_SERVICE_TRIAGE",
        displayTitle = "Klantenservice",
        badgeLabel = "Urgentie",
        modelId = DepartmentWorkflowType.CUSTOMER_SERVICE.modelId,
        modelTierLabel = DepartmentWorkflowType.CUSTOMER_SERVICE.modelTierLabel,
        systemInstruction = DepartmentWorkflowType.CUSTOMER_SERVICE.systemInstruction,
        starterPrompts = DepartmentWorkflowType.CUSTOMER_SERVICE.sampleCases.map { it.content }
    ),
    OPERATIONAL_CONTROL_AUDITOR(
        roleKey = "OPERATIONAL_CONTROL_AUDITOR",
        displayTitle = "Operationele Controle",
        badgeLabel = "Compleetheid",
        modelId = DepartmentWorkflowType.OPERATIONAL_CONTROL.modelId,
        modelTierLabel = DepartmentWorkflowType.OPERATIONAL_CONTROL.modelTierLabel,
        systemInstruction = DepartmentWorkflowType.OPERATIONAL_CONTROL.systemInstruction,
        starterPrompts = DepartmentWorkflowType.OPERATIONAL_CONTROL.sampleCases.map { it.content }
    ),
    LEGAL_COMPLIANCE_GUIDE(
        roleKey = "LEGAL_COMPLIANCE_GUIDE",
        displayTitle = "Juridisch & Naleving",
        badgeLabel = "Beleid",
        modelId = DepartmentWorkflowType.LEGAL_COMPLIANCE.modelId,
        modelTierLabel = DepartmentWorkflowType.LEGAL_COMPLIANCE.modelTierLabel,
        systemInstruction = DepartmentWorkflowType.LEGAL_COMPLIANCE.systemInstruction,
        starterPrompts = DepartmentWorkflowType.LEGAL_COMPLIANCE.sampleCases.map { it.content }
    ),
    EDUCATION_LEARNING_ADVISOR(
        roleKey = "EDUCATION_LEARNING_ADVISOR",
        displayTitle = "Onderwijs & Training",
        badgeLabel = "Leermiddelen",
        modelId = DepartmentWorkflowType.EDUCATION_TRAINING.modelId,
        modelTierLabel = DepartmentWorkflowType.EDUCATION_TRAINING.modelTierLabel,
        systemInstruction = DepartmentWorkflowType.EDUCATION_TRAINING.systemInstruction,
        starterPrompts = DepartmentWorkflowType.EDUCATION_TRAINING.sampleCases.map { it.content }
    ),
    MARKETING_CAMPAIGN_REVIEWER(
        roleKey = "MARKETING_CAMPAIGN_REVIEWER",
        displayTitle = "Marketing Campagnes",
        badgeLabel = "Materialen",
        modelId = DepartmentWorkflowType.MARKETING_CAMPAIGNS.modelId,
        modelTierLabel = DepartmentWorkflowType.MARKETING_CAMPAIGNS.modelTierLabel,
        systemInstruction = DepartmentWorkflowType.MARKETING_CAMPAIGNS.systemInstruction,
        starterPrompts = DepartmentWorkflowType.MARKETING_CAMPAIGNS.sampleCases.map { it.content }
    ),
    FACILITIES_TRIAGE_PLANNER(
        roleKey = "FACILITIES_TRIAGE_PLANNER",
        displayTitle = "Faciliteiten",
        badgeLabel = "Onderhoud",
        modelId = DepartmentWorkflowType.FACILITIES_MAINTENANCE.modelId,
        modelTierLabel = DepartmentWorkflowType.FACILITIES_MAINTENANCE.modelTierLabel,
        systemInstruction = DepartmentWorkflowType.FACILITIES_MAINTENANCE.systemInstruction,
        starterPrompts = DepartmentWorkflowType.FACILITIES_MAINTENANCE.sampleCases.map { it.content }
    ),
    INSURANCE_CLAIMS_ASSESSOR(
        roleKey = "INSURANCE_CLAIMS_ASSESSOR",
        displayTitle = "Verzekeringen & Claims",
        badgeLabel = "Dossier",
        modelId = DepartmentWorkflowType.INSURANCE_CLAIMS.modelId,
        modelTierLabel = DepartmentWorkflowType.INSURANCE_CLAIMS.modelTierLabel,
        systemInstruction = DepartmentWorkflowType.INSURANCE_CLAIMS.systemInstruction,
        starterPrompts = DepartmentWorkflowType.INSURANCE_CLAIMS.sampleCases.map { it.content }
    ),
    PROJECT_INTAKE_MANAGER(
        roleKey = "PROJECT_INTAKE_MANAGER",
        displayTitle = "Projectmanagement",
        badgeLabel = "Project Charter",
        modelId = DepartmentWorkflowType.PROJECT_MANAGEMENT.modelId,
        modelTierLabel = DepartmentWorkflowType.PROJECT_MANAGEMENT.modelTierLabel,
        systemInstruction = DepartmentWorkflowType.PROJECT_MANAGEMENT.systemInstruction,
        starterPrompts = DepartmentWorkflowType.PROJECT_MANAGEMENT.sampleCases.map { it.content }
    )
}

sealed interface EnterpriseChatUiState {
    data object Idle : EnterpriseChatUiState
    data object Loading : EnterpriseChatUiState
    data class Streaming(val partialText: String) : EnterpriseChatUiState
    data class Error(val message: String) : EnterpriseChatUiState
}

interface EnterpriseAiRepository {
    fun streamReply(
        role: EnterpriseAiRole,
        history: List<EnterpriseChatMessageEntity>,
        userPrompt: String,
        liveContextSummary: String
    ): Flow<String>
}

class FirebaseEnterpriseAiRepository : EnterpriseAiRepository {

    private val modelCache = java.util.concurrent.ConcurrentHashMap<EnterpriseAiRole, GenerativeModel>()

    private fun buildModel(role: EnterpriseAiRole): GenerativeModel {
        return Firebase.ai.generativeModel(
            modelName = role.modelId,
            systemInstruction = content {
                text(role.systemInstruction)
            }
        )
    }

    private fun modelFor(role: EnterpriseAiRole): GenerativeModel {
        return modelCache.getOrPut(role) { buildModel(role) }
    }

    override fun streamReply(
        role: EnterpriseAiRole,
        history: List<EnterpriseChatMessageEntity>,
        userPrompt: String,
        liveContextSummary: String
    ): Flow<String> = flow {
        val model = modelFor(role)
        val sdkHistory = history
            .filter { !it.isError && it.messageText.isNotBlank() }
            .takeLast(16)
            .map { entry ->
                val normalizedRole = if (entry.senderRole == "model") "model" else "user"
                content(normalizedRole) {
                    text(entry.messageText)
                }
            }

        val chat = model.startChat(history = sdkHistory)
        val enrichedPrompt = buildString {
            if (liveContextSummary.isNotBlank()) {
                append("[Live Terminal Telemetry]\n")
                append(liveContextSummary)
                append("\n\n")
            }
            append(userPrompt.trim())
        }

        chat.sendMessageStream(enrichedPrompt).collect { chunk ->
            val piece = chunk.text
            if (!piece.isNullOrEmpty()) {
                emit(piece)
            }
        }
    }
}
