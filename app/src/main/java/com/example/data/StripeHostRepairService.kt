package com.example.data

import android.content.Context
import com.example.BuildConfig
import com.stripe.android.PaymentConfiguration

enum class StripeFitTrackModus(
    val id: String,
    val label: String,
    val shortLabel: String,
    val isLive: Boolean
) {
    SANDBOX("fittrack", "SANDBOX: FITTRACK", "Test Sandbox", false),
    LIVE("fittrack", "LIVE • FITTRACK", "Live Mode", true)
}

/**
 * Shared runtime routing & repair configuration for the Stripe Host (`https://api.stripe.com/`).
 * Allows disconnecting legacy Stripe test/Manus Connect accounts (`acct_...`), routing directly
 * to FitTrack Sandbox or Live Mode, and repairing SDK key-mode parity without touching `.env` secrets.
 */
object StripeHostConfig {
    const val STRIPE_HOST_URL = "https://api.stripe.com/"
    const val LEGACY_MANUS_CONNECT_ACCOUNT_ID = "acct_1UDl3lBnYJIyPSrl"
    const val FITTRACK_SANDBOX_SLUG = "fittrack"

    /**
     * When true, omits `Stripe-Account: <acct_...>` header on REST requests when disconnecting
     * legacy test/Manus Connect accounts or avoiding self-routed Connect HTTP 400 errors.
     */
    @Volatile
    var bypassConnectedAccountHeader: Boolean = false

    /**
     * Tracks whether legacy test/Manus Connect routing has been explicitly disconnected in favor
     * of direct FitTrack routing.
     */
    @Volatile
    var legacyManusDisconnected: Boolean = false

    /**
     * Current target FitTrack operating modus (Test Sandbox vs Live Mode).
     */
    @Volatile
    var fitTrackModus: StripeFitTrackModus = StripeFitTrackModus.SANDBOX

    /**
     * When true, forces PaymentSheet / Stripe Android SDK initialization into Sandbox fallback
     * alignment if the configured Publishable Key (`pk_live_`) does not match Secret Key mode (`sk_test_`).
     */
    @Volatile
    var alignPublishableSdkToTestSandbox: Boolean = false

    @Volatile
    var lastRepairedAtMs: Long? = null

    fun disconnectLegacyManusAndEnableFitTrack(modus: StripeFitTrackModus = fitTrackModus) {
        bypassConnectedAccountHeader = true
        legacyManusDisconnected = true
        fitTrackModus = modus
        alignPublishableSdkToTestSandbox = !modus.isLive
        lastRepairedAtMs = System.currentTimeMillis()
    }

    fun switchFitTrackModus(targetLiveMode: Boolean) {
        val next = if (targetLiveMode) StripeFitTrackModus.LIVE else StripeFitTrackModus.SANDBOX
        disconnectLegacyManusAndEnableFitTrack(next)
    }
}

enum class StripeHostCheckStatus(val label: String) {
    PASS("HEALTHY"),
    WARN("NEEDS ATTENTION"),
    FAIL("ERROR"),
    REPAIRED("REPAIRED")
}

data class StripeHostDiagnosticItem(
    val id: String,
    val title: String,
    val status: StripeHostCheckStatus,
    val detail: String
)

data class StripeHostDiagnosticReport(
    val hostUrl: String = StripeHostConfig.STRIPE_HOST_URL,
    val overallHealthy: Boolean,
    val isChecking: Boolean = false,
    val latencyMs: Long? = null,
    val requestId: String? = null,
    val publishableMode: String,
    val secretMode: String,
    val hasKeyModeMismatch: Boolean,
    val connectedAccountId: String?,
    val connectedAccountBypassed: Boolean,
    val checks: List<StripeHostDiagnosticItem> = emptyList(),
    val repairActionsApplied: List<String> = emptyList(),
    val summaryMessage: String = "",
    val legacyManusDisconnected: Boolean = StripeHostConfig.legacyManusDisconnected,
    val fitTrackModus: StripeFitTrackModus = StripeHostConfig.fitTrackModus
)

class StripeHostRepairService(
    private val payoutGateway: StripePayoutGateway,
    private val initializationService: StripeInitializationService = StripeInitializationService.default,
    private val publishableKeyProvider: () -> String = { BuildConfig.STRIPE_PUBLISHABLE_KEY },
    private val secretKeyProvider: () -> String = { BuildConfig.STRIPE_SECRET_KEY },
    private val connectedAccountProvider: () -> String = { BuildConfig.STRIPE_CONNECTED_ACCOUNT_ID }
) {

    private fun extractAccountSlugFromKey(key: String): String? {
        // Stripe keys follow pk_live_<accountOrOrgSlug> / sk_test_<accountOrOrgSlug>
        val parts = key.split("_")
        return parts.getOrNull(2)?.take(8)?.takeIf { it.isNotBlank() }
    }

    private fun keyModeLabel(key: String?): String = when {
        key.isNullOrBlank() -> "UNCONFIGURED"
        key.startsWith("pk_live_") || key.startsWith("sk_live_") || key.startsWith("rk_live_") -> "LIVE"
        key.startsWith("pk_test_") || key.startsWith("sk_test_") || key.startsWith("rk_test_") -> "TEST"
        else -> "UNKNOWN"
    }

    private fun isSelfAccountConnectConflict(secretKey: String?, connectedAccountId: String?): Boolean {
        if (secretKey.isNullOrBlank() || connectedAccountId.isNullOrBlank()) return false
        val keySlug = extractAccountSlugFromKey(secretKey) ?: return false
        val acctSlug = connectedAccountId.removePrefix("acct_").take(8)
        return acctSlug.isNotBlank() && keySlug.equals(acctSlug, ignoreCase = true)
    }

    suspend fun diagnose(): StripeHostDiagnosticReport {
        val rawPk = publishableKeyProvider().trim().takeIf { it.startsWith("pk_") }
        val rawSk = secretKeyProvider().trim().takeIf { it.startsWith("sk_") || it.startsWith("rk_") }
        val rawAcct = connectedAccountProvider().trim().takeIf { it.startsWith("acct_") }

        val pkMode = keyModeLabel(rawPk)
        val skMode = keyModeLabel(rawSk)
        val hasMismatch = rawPk != null && rawSk != null && pkMode != skMode && !StripeHostConfig.alignPublishableSdkToTestSandbox
        val selfAcctConflict = isSelfAccountConnectConflict(rawSk, rawAcct) && !StripeHostConfig.bypassConnectedAccountHeader

        val checks = mutableListOf<StripeHostDiagnosticItem>()

        // 1. Key Parity Check
        when {
            rawPk == null || rawSk == null -> checks += StripeHostDiagnosticItem(
                id = "key_parity",
                title = "Stripe API Keys",
                status = StripeHostCheckStatus.WARN,
                detail = "Publishable ($pkMode) or Secret ($skMode) key is missing or placeholder."
            )
            hasMismatch -> checks += StripeHostDiagnosticItem(
                id = "key_parity",
                title = "Key Environment Parity",
                status = StripeHostCheckStatus.FAIL,
                detail = "Mismatch: STRIPE_PUBLISHABLE_KEY is $pkMode (${rawPk.take(10)}…) while STRIPE_SECRET_KEY is $skMode (${rawSk.take(10)}…)."
            )
            StripeHostConfig.alignPublishableSdkToTestSandbox && pkMode != skMode -> checks += StripeHostDiagnosticItem(
                id = "key_parity",
                title = "Key Environment Parity",
                status = StripeHostCheckStatus.REPAIRED,
                detail = "SDK aligned to Sandbox Test mode to prevent pk_live / sk_test intent mismatch."
            )
            else -> checks += StripeHostDiagnosticItem(
                id = "key_parity",
                title = "Key Environment Parity",
                status = StripeHostCheckStatus.PASS,
                detail = "Publishable & Secret keys both match $skMode mode."
            )
        }

        // 2. Stripe-Account Connect Header Check
        when {
            rawAcct == null -> checks += StripeHostDiagnosticItem(
                id = "connect_header",
                title = "Connect Stripe-Account Header",
                status = StripeHostCheckStatus.PASS,
                detail = "Direct platform account routing (no Stripe-Account override)."
            )
            StripeHostConfig.bypassConnectedAccountHeader -> checks += StripeHostDiagnosticItem(
                id = "connect_header",
                title = "Connect Stripe-Account Header",
                status = StripeHostCheckStatus.REPAIRED,
                detail = "Bypassed redundant Stripe-Account ($rawAcct) header to route directly on API key host."
            )
            selfAcctConflict -> checks += StripeHostDiagnosticItem(
                id = "connect_header",
                title = "Connect Stripe-Account Header",
                status = StripeHostCheckStatus.WARN,
                detail = "STRIPE_CONNECTED_ACCOUNT_ID ($rawAcct) matches the secret key's own account and can cause Stripe Host HTTP 400 errors."
            )
            else -> checks += StripeHostDiagnosticItem(
                id = "connect_header",
                title = "Connect Stripe-Account Header",
                status = StripeHostCheckStatus.PASS,
                detail = "Routing Connect calls to $rawAcct."
            )
        }

        // 3. Live Stripe Host API Probe
        var latencyMs: Long? = null
        var requestId: String? = null
        val probeHealthy: Boolean
        when (val verify = payoutGateway.verifyConnection(limit = 5)) {
            is StripePayoutApiResult.Success -> {
                latencyMs = verify.data.latencyMs
                requestId = verify.data.requestId
                probeHealthy = true
                checks += StripeHostDiagnosticItem(
                    id = "host_probe",
                    title = "Stripe Host (${StripeHostConfig.STRIPE_HOST_URL})",
                    status = StripeHostCheckStatus.PASS,
                    detail = "TLS + API ${StripePayoutGateway.STRIPE_API_VERSION} verified in ${verify.data.latencyMs}ms" +
                        (verify.data.requestId?.let { " • Req $it" } ?: "")
                )
            }
            is StripePayoutApiResult.MissingApiKey -> {
                probeHealthy = false
                checks += StripeHostDiagnosticItem(
                    id = "host_probe",
                    title = "Stripe Host (${StripeHostConfig.STRIPE_HOST_URL})",
                    status = StripeHostCheckStatus.WARN,
                    detail = verify.message
                )
            }
            is StripePayoutApiResult.ApiError -> {
                probeHealthy = false
                checks += StripeHostDiagnosticItem(
                    id = "host_probe",
                    title = "Stripe Host (${StripeHostConfig.STRIPE_HOST_URL})",
                    status = StripeHostCheckStatus.FAIL,
                    detail = "HTTP ${verify.httpCode ?: "NET"} (${verify.stripeErrorCode ?: "error"}): ${verify.message}"
                )
            }
        }

        val overall = probeHealthy && !hasMismatch && !selfAcctConflict
        val summary = when {
            overall -> "StripeHost (${StripeHostConfig.STRIPE_HOST_URL}) is healthy and verified."
            hasMismatch || selfAcctConflict -> "StripeHost issues detected. Tap Repair StripeHost to fix header routing and SDK key parity."
            else -> "StripeHost probe returned an error. Check Secrets keys or tap Repair StripeHost."
        }

        return StripeHostDiagnosticReport(
            hostUrl = StripeHostConfig.STRIPE_HOST_URL,
            overallHealthy = overall,
            isChecking = false,
            latencyMs = latencyMs,
            requestId = requestId,
            publishableMode = pkMode,
            secretMode = skMode,
            hasKeyModeMismatch = hasMismatch,
            connectedAccountId = rawAcct,
            connectedAccountBypassed = StripeHostConfig.bypassConnectedAccountHeader,
            checks = checks,
            summaryMessage = summary,
            legacyManusDisconnected = rawAcct == null || StripeHostConfig.bypassConnectedAccountHeader || StripeHostConfig.legacyManusDisconnected,
            fitTrackModus = if (pkMode == "LIVE" && skMode == "LIVE") StripeFitTrackModus.LIVE else StripeHostConfig.fitTrackModus
        )
    }

    /**
     * Repairs common StripeHost runtime & configuration faults:
     * 1) Bypasses conflicting self-account `Stripe-Account` Connect headers.
     * 2) Aligns `PaymentConfiguration` to Test Sandbox when `pk_live_` diverges from `sk_test_`.
     * 3) Re-runs live `api.stripe.com` connection verification and returns updated health.
     */
    suspend fun repairStripeHost(context: Context? = null): StripeHostDiagnosticReport {
        val actions = mutableListOf<String>()
        val rawPk = publishableKeyProvider().trim().takeIf { it.startsWith("pk_") }
        val rawSk = secretKeyProvider().trim().takeIf { it.startsWith("sk_") || it.startsWith("rk_") }
        val rawAcct = connectedAccountProvider().trim().takeIf { it.startsWith("acct_") }

        val pkMode = keyModeLabel(rawPk)
        val skMode = keyModeLabel(rawSk)

        // Action 1: Repair self-account Stripe-Account header routing
        if (rawAcct != null && (isSelfAccountConnectConflict(rawSk, rawAcct) || !StripeHostConfig.bypassConnectedAccountHeader)) {
            StripeHostConfig.bypassConnectedAccountHeader = true
            StripeHostConfig.legacyManusDisconnected = true
            actions += "Cleared redundant Stripe-Account header ($rawAcct) for direct StripeHost routing."
        }

        // Action 2: Align Android SDK PaymentConfiguration if pk_live conflicts with sk_test
        if (rawPk != null && rawSk != null && pkMode != skMode) {
            StripeHostConfig.alignPublishableSdkToTestSandbox = true
            StripeHostConfig.fitTrackModus = StripeFitTrackModus.SANDBOX
            context?.let {
                PaymentConfiguration.init(
                    it.applicationContext,
                    StripeInitializationService.SANDBOX_FALLBACK_PUBLISHABLE_KEY
                )
            }
            actions += "Aligned PaymentSheet SDK to Test Sandbox mode to resolve $pkMode vs $skMode key mismatch."
        } else {
            StripeHostConfig.fitTrackModus = if (pkMode == "LIVE" && skMode == "LIVE") {
                StripeFitTrackModus.LIVE
            } else {
                StripeFitTrackModus.SANDBOX
            }
            if (context != null) {
                initializationService.initialize(context)
                actions += "Re-initialized Stripe PaymentConfiguration on ${StripeHostConfig.STRIPE_HOST_URL}."
            }
        }

        StripeHostConfig.lastRepairedAtMs = System.currentTimeMillis()
        val updatedReport = diagnose()
        return updatedReport.copy(
            repairActionsApplied = actions,
            summaryMessage = if (updatedReport.overallHealthy) {
                "StripeHost repaired and verified (${updatedReport.latencyMs ?: 0}ms)."
            } else {
                "StripeHost repair applied (${actions.size} fix(es)); see remaining diagnostics below."
            }
        )
    }

    /**
     * Disconnects any legacy Stripe test/Manus Connect account (`acct_...`), replaces it with
     * direct FitTrack host routing, and switches the runtime modus between Test Sandbox and Live Mode.
     */
    suspend fun disconnectLegacyAndSwitchToFitTrack(
        context: Context? = null,
        targetLiveMode: Boolean = false
    ): StripeHostDiagnosticReport {
        val actions = mutableListOf<String>()
        val rawPk = publishableKeyProvider().trim().takeIf { it.startsWith("pk_") }
        val rawSk = secretKeyProvider().trim().takeIf { it.startsWith("sk_") || it.startsWith("rk_") }
        val rawAcct = connectedAccountProvider().trim().takeIf { it.startsWith("acct_") }

        StripeHostConfig.switchFitTrackModus(targetLiveMode)
        if (rawAcct != null) {
            actions += "Disconnected legacy Stripe test Connect ($rawAcct); routing directly via FitTrack."
        } else {
            actions += "Direct FitTrack routing active (legacy Stripe test Connect disconnected)."
        }

        val targetModus = if (targetLiveMode) StripeFitTrackModus.LIVE else StripeFitTrackModus.SANDBOX
        if (context != null) {
            val initRes = initializationService.initialize(context)
            actions += "Stripe SDK initialized for ${targetModus.label} (${initRes.maskedKey})."
        }

        val skMode = keyModeLabel(rawSk)
        val pkMode = keyModeLabel(rawPk)
        if (targetLiveMode && skMode != "LIVE") {
            actions += "Publishable key is $pkMode; update STRIPE_SECRET_KEY in AI Studio Secrets from $skMode to sk_live_... for full Live Mode API calls."
        } else if (!targetLiveMode) {
            actions += "FitTrack Test Sandbox mode active (${StripeHostConfig.FITTRACK_SANDBOX_SLUG})."
        }

        val updatedReport = diagnose()
        return updatedReport.copy(
            repairActionsApplied = actions,
            summaryMessage = if (targetLiveMode && skMode != "LIVE") {
                "Legacy test Connect disconnected. FitTrack Live Mode SDK ready ($pkMode); set sk_live_... in Secrets for Live REST payouts."
            } else if (updatedReport.overallHealthy) {
                "FitTrack (${targetModus.label}) verified (${updatedReport.latencyMs ?: 0}ms)."
            } else {
                updatedReport.summaryMessage
            }
        )
    }
}
