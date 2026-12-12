package com.example.data

import android.content.Context
import com.example.BuildConfig
import com.stripe.android.PaymentConfiguration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class StripeSdkEnvironment(val label: String) {
    LIVE("LIVE"),
    TEST("TEST"),
    SANDBOX_FALLBACK("SANDBOX SIMULATOR")
}

data class StripeInitializationResult(
    val isInitialized: Boolean,
    val environment: StripeSdkEnvironment,
    val activePublishableKey: String,
    val maskedKey: String,
    val usedEnvironmentKey: Boolean,
    val initializedAtMs: Long = System.currentTimeMillis()
)

/**
 * Service responsible for initializing the Stripe Android SDK ([PaymentConfiguration])
 * from the `STRIPE_PUBLISHABLE_KEY` environment configuration (`BuildConfig.STRIPE_PUBLISHABLE_KEY`).
 *
 * Serves as the shared initialization foundation for payment processing across the application,
 * PaymentSheet, and Terminal checkout flows.
 */
class StripeInitializationService(
    private val publishableKeyProvider: () -> String = { BuildConfig.STRIPE_PUBLISHABLE_KEY }
) {

    companion object {
        const val PLACEHOLDER_PUBLISHABLE = "MY_STRIPE_PUBLISHABLE_KEY"
        const val SANDBOX_FALLBACK_PUBLISHABLE_KEY = "pk_test_sandbox_terminal_simulator"

        val default: StripeInitializationService by lazy { StripeInitializationService() }
    }

    private val _status = MutableStateFlow<StripeInitializationResult?>(null)
    val status: StateFlow<StripeInitializationResult?> = _status.asStateFlow()

    @Volatile
    var isInitialized: Boolean = false
        private set

    @Volatile
    var activePublishableKey: String? = null
        private set

    /**
     * Resolves and validates `STRIPE_PUBLISHABLE_KEY` from the build environment.
     * Returns `null` if unset, still a placeholder, or not a valid Stripe publishable key (`pk_...`).
     */
    fun resolveEnvironmentPublishableKey(): String? {
        val raw = publishableKeyProvider().trim()
        if (raw.isBlank() || raw == PLACEHOLDER_PUBLISHABLE || raw.startsWith("MY_")) {
            return null
        }
        return if (raw.startsWith("pk_")) raw else null
    }

    /**
     * Resolves the effective publishable key passed to [PaymentConfiguration].
     * When [StripeHostConfig.alignPublishableSdkToTestSandbox] is enabled in Test Sandbox mode
     * alongside a `pk_live_` key, aligns the Android SDK to the Test Sandbox fallback key;
     * when switched to Live Mode, activates `pk_live_...`.
     */
    fun resolveEffectiveSdkPublishableKey(): String? {
        val raw = resolveEnvironmentPublishableKey() ?: return null
        if (StripeHostConfig.alignPublishableSdkToTestSandbox && raw.startsWith("pk_live_")) {
            return null
        }
        return raw
    }

    fun isEnvironmentKeyConfigured(): Boolean = resolveEnvironmentPublishableKey() != null

    fun isLiveEnvironmentKey(): Boolean =
        resolveEnvironmentPublishableKey()?.startsWith("pk_live_") == true

    fun resolveEnvironment(): StripeSdkEnvironment {
        val key = resolveEffectiveSdkPublishableKey() ?: return StripeSdkEnvironment.SANDBOX_FALLBACK
        return if (key.startsWith("pk_live_")) StripeSdkEnvironment.LIVE else StripeSdkEnvironment.TEST
    }

    fun maskedPublishableKey(): String {
        val key = resolveEnvironmentPublishableKey() ?: return "Sandbox Simulator Key"
        if (key.length <= 12) return "••••••••"
        return "${key.take(8)}••••${key.takeLast(4)}"
    }

    /**
     * Initializes [PaymentConfiguration] with the effective `STRIPE_PUBLISHABLE_KEY`
     * (or the local sandbox simulator key if unset or aligned to Test Sandbox mode).
     */
    @Synchronized
    fun initialize(context: Context): StripeInitializationResult {
        val resolvedEnvKey = resolveEffectiveSdkPublishableKey()
        val effectiveKey = resolvedEnvKey ?: SANDBOX_FALLBACK_PUBLISHABLE_KEY
        val environment = resolveEnvironment()

        PaymentConfiguration.init(context.applicationContext, effectiveKey)

        activePublishableKey = effectiveKey
        isInitialized = true

        val result = StripeInitializationResult(
            isInitialized = true,
            environment = environment,
            activePublishableKey = effectiveKey,
            maskedKey = maskedPublishableKey(),
            usedEnvironmentKey = resolvedEnvKey != null
        )
        _status.value = result
        return result
    }
}
