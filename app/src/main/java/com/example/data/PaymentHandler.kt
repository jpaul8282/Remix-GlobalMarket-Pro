package com.example.data

import android.content.Context
import com.example.BuildConfig
import com.example.ui.GlobalMarketViewModel
import com.stripe.android.PaymentConfiguration
import com.stripe.android.paymentsheet.PaymentSheet

/**
 * Coordinates Stripe Android SDK initialization from environment secrets
 * (`BuildConfig.STRIPE_PUBLISHABLE_KEY`) and presents [PaymentSheet] checkout flows.
 */
class PaymentHandler(
    private val publishableKeyProvider: () -> String = { BuildConfig.STRIPE_PUBLISHABLE_KEY },
    private val initializationService: StripeInitializationService = StripeInitializationService(publishableKeyProvider)
) {

    val isInitialized: Boolean
        get() = initializationService.isInitialized

    val activePublishableKey: String?
        get() = initializationService.activePublishableKey

    fun resolveEnvironmentPublishableKey(): String? =
        initializationService.resolveEnvironmentPublishableKey()

    fun isEnvironmentKeyConfigured(): Boolean =
        initializationService.isEnvironmentKeyConfigured()

    fun isLiveEnvironmentKey(): Boolean =
        initializationService.isLiveEnvironmentKey()

    fun maskedPublishableKey(): String =
        initializationService.maskedPublishableKey()

    /**
     * Initializes the Stripe Android SDK ([PaymentConfiguration]) via [StripeInitializationService]
     * using `STRIPE_PUBLISHABLE_KEY` from the build environment.
     */
    fun initializeStripeSdk(context: Context): String =
        initializationService.initialize(context).activePublishableKey

    fun buildPaymentSheetConfiguration(
        merchantDisplayName: String = "GlobalMarket Pro",
        customerConfiguration: PaymentSheet.CustomerConfiguration? = null,
        allowsDelayedPaymentMethods: Boolean = true
    ): PaymentSheet.Configuration {
        return PaymentSheet.Configuration.Builder(merchantDisplayName)
            .apply {
                if (customerConfiguration != null) {
                    customer(customerConfiguration)
                }
            }
            .allowsDelayedPaymentMethods(allowsDelayedPaymentMethods)
            .build()
    }

    /**
     * Ensures the Stripe SDK is initialized and presents the native Stripe [PaymentSheet]
     * for a valid `PaymentIntent` client secret (`pi_..._secret_...`).
     */
    fun presentPaymentSheet(
        context: Context,
        paymentSheet: PaymentSheet,
        paymentIntentClientSecret: String,
        configuration: PaymentSheet.Configuration = buildPaymentSheetConfiguration()
    ): Boolean {
        initializeStripeSdk(context)
        val trimmedSecret = paymentIntentClientSecret.trim()
        if (!StripePaymentSheetConfigFactory.isLikelyLivePaymentIntentClientSecret(trimmedSecret)) {
            return false
        }
        paymentSheet.presentWithPaymentIntent(
            paymentIntentClientSecret = trimmedSecret,
            configuration = configuration
        )
        return true
    }

    /**
     * Triggers the main UI checkout action: initializes the Stripe SDK with `STRIPE_PUBLISHABLE_KEY`,
     * prepares the localized [PaymentSheet.Configuration], and either launches the live native
     * [PaymentSheet] (if a valid backend `client_secret` is already attached) or opens the
     * Stripe PaymentSheet simulator sheet ready for one-tap transaction simulation.
     */
    fun launchCheckout(
        context: Context,
        viewModel: GlobalMarketViewModel,
        paymentSheet: PaymentSheet? = null
    ) {
        initializeStripeSdk(context)
        val prepared = viewModel.preparePaymentSheetConfiguration(context)
        val attachedSecret = viewModel.paymentSheetLiveClientSecret.value.trim()
        if (
            paymentSheet != null &&
            StripePaymentSheetConfigFactory.isLikelyLivePaymentIntentClientSecret(attachedSecret)
        ) {
            presentPaymentSheet(
                context = context,
                paymentSheet = paymentSheet,
                paymentIntentClientSecret = attachedSecret,
                configuration = prepared.configuration
            )
        } else {
            viewModel.openPaymentSheetCheckout()
        }
    }
}
