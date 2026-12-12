package com.example.data

import com.example.BuildConfig
import com.squareup.moshi.Json
import org.json.JSONObject
import retrofit2.HttpException
import retrofit2.http.DELETE
import retrofit2.http.Field
import retrofit2.http.FormUrlEncoded
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import java.util.Locale

// ==========================================
// Stripe Customers, Subscriptions & Billing Portal DTOs
// ==========================================

data class StripeCustomerDto(
    @param:Json(name = "id") val id: String = "",
    @param:Json(name = "name") val name: String? = null,
    @param:Json(name = "email") val email: String? = null,
    @param:Json(name = "phone") val phone: String? = null,
    @param:Json(name = "description") val description: String? = null,
    @param:Json(name = "created") val createdEpochSec: Long = 0L,
    @param:Json(name = "livemode") val livemode: Boolean = false
)

data class StripeCustomerListDto(
    @param:Json(name = "data") val data: List<StripeCustomerDto> = emptyList()
)

data class StripeProductDto(
    @param:Json(name = "id") val id: String = "",
    @param:Json(name = "name") val name: String = "",
    @param:Json(name = "description") val description: String? = null
)

data class StripeRecurringDto(
    @param:Json(name = "interval") val interval: String = "month",
    @param:Json(name = "interval_count") val intervalCount: Int = 1
)

data class StripePriceDto(
    @param:Json(name = "id") val id: String = "",
    @param:Json(name = "unit_amount") val unitAmountMinor: Long? = null,
    @param:Json(name = "currency") val currency: String = "usd",
    @param:Json(name = "recurring") val recurring: StripeRecurringDto? = null,
    @param:Json(name = "product") val product: Any? = null
)

data class StripePriceListDto(
    @param:Json(name = "data") val data: List<StripePriceDto> = emptyList()
)

data class StripeSubscriptionItemDto(
    @param:Json(name = "id") val id: String = "",
    @param:Json(name = "price") val price: StripePriceDto? = null
)

data class StripeSubscriptionItemsDto(
    @param:Json(name = "data") val data: List<StripeSubscriptionItemDto> = emptyList()
)

data class StripeSubscriptionDto(
    @param:Json(name = "id") val id: String = "",
    @param:Json(name = "customer") val customer: String? = null,
    @param:Json(name = "status") val status: String = "incomplete",
    @param:Json(name = "cancel_at_period_end") val cancelAtPeriodEnd: Boolean = false,
    @param:Json(name = "current_period_end") val currentPeriodEndSec: Long = 0L,
    @param:Json(name = "trial_end") val trialEndSec: Long? = null,
    @param:Json(name = "created") val createdEpochSec: Long = 0L,
    @param:Json(name = "livemode") val livemode: Boolean = false,
    @param:Json(name = "items") val items: StripeSubscriptionItemsDto? = null
)

data class StripeSubscriptionListDto(
    @param:Json(name = "data") val data: List<StripeSubscriptionDto> = emptyList()
)

data class StripeInvoiceDto(
    @param:Json(name = "id") val id: String = "",
    @param:Json(name = "number") val number: String? = null,
    @param:Json(name = "amount_paid") val amountPaidMinor: Long = 0L,
    @param:Json(name = "amount_due") val amountDueMinor: Long = 0L,
    @param:Json(name = "currency") val currency: String = "usd",
    @param:Json(name = "status") val status: String? = null,
    @param:Json(name = "hosted_invoice_url") val hostedInvoiceUrl: String? = null,
    @param:Json(name = "created") val createdEpochSec: Long = 0L
)

data class StripeInvoiceListDto(
    @param:Json(name = "data") val data: List<StripeInvoiceDto> = emptyList()
)

data class StripeBillingPortalSessionDto(
    @param:Json(name = "id") val id: String = "",
    @param:Json(name = "url") val url: String = "",
    @param:Json(name = "customer") val customer: String = "",
    @param:Json(name = "return_url") val returnUrl: String? = null,
    @param:Json(name = "created") val createdEpochSec: Long = 0L,
    @param:Json(name = "livemode") val livemode: Boolean = false
)

data class StripeBillingPortalConfigurationDto(
    @param:Json(name = "id") val id: String = "",
    @param:Json(name = "is_default") val isDefault: Boolean = false
)

// ==========================================
// Retrofit Interface
// ==========================================

interface StripeCustomerBillingApiService {

    @GET("v1/customers")
    suspend fun listCustomers(
        @Header("Authorization") authorization: String,
        @Query("email") email: String? = null,
        @Query("limit") limit: Int = 10,
        @Header("Stripe-Account") stripeAccount: String? = null
    ): StripeCustomerListDto

    @FormUrlEncoded
    @POST("v1/customers")
    suspend fun createCustomer(
        @Header("Authorization") authorization: String,
        @Field("name") name: String,
        @Field("email") email: String,
        @Field("phone") phone: String? = null,
        @Field("description") description: String? = null,
        @Field("address[country]") countryCode: String? = null,
        @Field("metadata[sandbox]") sandbox: String = StripeCustomerPortalService.FITTRACK_SANDBOX_SLUG,
        @Field("metadata[firebase_uid]") firebaseUid: String? = null,
        @Field("metadata[organization]") organization: String? = null,
        @Header("Stripe-Account") stripeAccount: String? = null
    ): StripeCustomerDto

    @FormUrlEncoded
    @POST("v1/customers/{customerId}")
    suspend fun updateCustomer(
        @Header("Authorization") authorization: String,
        @Path("customerId") customerId: String,
        @Field("name") name: String,
        @Field("email") email: String,
        @Field("phone") phone: String? = null,
        @Field("description") description: String? = null,
        @Field("address[country]") countryCode: String? = null,
        @Field("metadata[sandbox]") sandbox: String = StripeCustomerPortalService.FITTRACK_SANDBOX_SLUG,
        @Field("metadata[organization]") organization: String? = null,
        @Header("Stripe-Account") stripeAccount: String? = null
    ): StripeCustomerDto

    @GET("v1/prices")
    suspend fun listRecurringPrices(
        @Header("Authorization") authorization: String,
        @Query("active") active: Boolean = true,
        @Query("type") type: String = "recurring",
        @Query("limit") limit: Int = 20,
        @Header("Stripe-Account") stripeAccount: String? = null
    ): StripePriceListDto

    @FormUrlEncoded
    @POST("v1/products")
    suspend fun createProduct(
        @Header("Authorization") authorization: String,
        @Field("name") name: String,
        @Field("description") description: String,
        @Field("metadata[sandbox]") sandbox: String = StripeCustomerPortalService.FITTRACK_SANDBOX_SLUG,
        @Header("Stripe-Account") stripeAccount: String? = null
    ): StripeProductDto

    @FormUrlEncoded
    @POST("v1/prices")
    suspend fun createRecurringPrice(
        @Header("Authorization") authorization: String,
        @Field("unit_amount") unitAmountMinor: Long,
        @Field("currency") currencyLowercase: String,
        @Field("recurring[interval]") interval: String = "month",
        @Field("product") productId: String,
        @Field("metadata[sandbox]") sandbox: String = StripeCustomerPortalService.FITTRACK_SANDBOX_SLUG,
        @Header("Stripe-Account") stripeAccount: String? = null
    ): StripePriceDto

    @GET("v1/subscriptions")
    suspend fun listSubscriptions(
        @Header("Authorization") authorization: String,
        @Query("customer") customerId: String,
        @Query("limit") limit: Int = 10,
        @Header("Stripe-Account") stripeAccount: String? = null
    ): StripeSubscriptionListDto

    @FormUrlEncoded
    @POST("v1/subscriptions")
    suspend fun createSubscription(
        @Header("Authorization") authorization: String,
        @Field("customer") customerId: String,
        @Field("items[0][price]") priceId: String,
        @Field("trial_period_days") trialPeriodDays: Int = 14,
        @Field("payment_behavior") paymentBehavior: String = "default_incomplete",
        @Field("metadata[sandbox]") sandbox: String = StripeCustomerPortalService.FITTRACK_SANDBOX_SLUG,
        @Field("metadata[plan_tier]") planTier: String,
        @Field("metadata[firebase_uid]") firebaseUid: String? = null,
        @Header("Stripe-Account") stripeAccount: String? = null
    ): StripeSubscriptionDto

    @FormUrlEncoded
    @POST("v1/subscriptions/{subscriptionId}")
    suspend fun updateSubscriptionCancelAtPeriodEnd(
        @Header("Authorization") authorization: String,
        @Path("subscriptionId") subscriptionId: String,
        @Field("cancel_at_period_end") cancelAtPeriodEnd: Boolean,
        @Header("Stripe-Account") stripeAccount: String? = null
    ): StripeSubscriptionDto

    @DELETE("v1/subscriptions/{subscriptionId}")
    suspend fun cancelSubscriptionNow(
        @Header("Authorization") authorization: String,
        @Path("subscriptionId") subscriptionId: String,
        @Header("Stripe-Account") stripeAccount: String? = null
    ): StripeSubscriptionDto

    @GET("v1/invoices")
    suspend fun listInvoices(
        @Header("Authorization") authorization: String,
        @Query("customer") customerId: String,
        @Query("limit") limit: Int = 10,
        @Header("Stripe-Account") stripeAccount: String? = null
    ): StripeInvoiceListDto

    @FormUrlEncoded
    @POST("v1/billing_portal/sessions")
    suspend fun createBillingPortalSession(
        @Header("Authorization") authorization: String,
        @Field("customer") customerId: String,
        @Field("return_url") returnUrl: String,
        @Field("configuration") configurationId: String? = null,
        @Header("Stripe-Account") stripeAccount: String? = null
    ): StripeBillingPortalSessionDto

    @FormUrlEncoded
    @POST("v1/billing_portal/configurations")
    suspend fun createBillingPortalConfiguration(
        @Header("Authorization") authorization: String,
        @Field("business_profile[headline]") headline: String = "FitTrack GlobalMarket Pro Billing Portal",
        @Field("features[customer_update][enabled]") customerUpdateEnabled: Boolean = true,
        @Field("features[customer_update][allowed_updates][0]") updateEmail: String = "email",
        @Field("features[customer_update][allowed_updates][1]") updatePhone: String = "phone",
        @Field("features[customer_update][allowed_updates][2]") updateAddress: String = "address",
        @Field("features[invoice_history][enabled]") invoiceHistoryEnabled: Boolean = true,
        @Field("features[payment_method_update][enabled]") paymentMethodUpdateEnabled: Boolean = true,
        @Field("features[subscription_cancel][enabled]") subscriptionCancelEnabled: Boolean = true,
        @Field("metadata[sandbox]") sandbox: String = StripeCustomerPortalService.FITTRACK_SANDBOX_SLUG,
        @Header("Stripe-Account") stripeAccount: String? = null
    ): StripeBillingPortalConfigurationDto
}

// ==========================================
// Domain Models
// ==========================================

enum class FitTrackPlanTier(
    val id: String,
    val displayName: String,
    val monthlyPriceUsd: Double,
    val unitAmountCents: Long,
    val badge: String,
    val description: String
) {
    FITTRACK_STARTER(
        id = "fittrack_starter",
        displayName = "FitTrack Starter",
        monthlyPriceUsd = 19.00,
        unitAmountCents = 1900L,
        badge = "STARTER",
        description = "Live multi-currency FX quotes, QR SKU terminal & Room ledger"
    ),
    FITTRACK_PRO(
        id = "fittrack_pro",
        displayName = "FitTrack Pro",
        monthlyPriceUsd = 49.99,
        unitAmountCents = 4999L,
        badge = "POPULAR",
        description = "Regional payment rails, FitTrack Stripe Sandbox sync & Customer Portal"
    ),
    FITTRACK_ENTERPRISE(
        id = "fittrack_enterprise",
        displayName = "FitTrack Enterprise",
        monthlyPriceUsd = 149.00,
        unitAmountCents = 14900L,
        badge = "ENTERPRISE",
        description = "Unlimited Gemini AI Copilot, Treasury payouts & Connect routing"
    )
}

data class StripeCustomerRecord(
    val id: String,
    val name: String,
    val email: String,
    val phone: String?,
    val livemode: Boolean
)

data class StripeSubscriptionRecord(
    val id: String,
    val customerId: String,
    val status: String,
    val planName: String,
    val unitAmountUsd: Double,
    val currencyCode: String,
    val interval: String,
    val cancelAtPeriodEnd: Boolean,
    val currentPeriodEndEpochMs: Long,
    val trialEndEpochMs: Long?
) {
    val isActiveOrTrialing: Boolean
        get() = status.equals("active", ignoreCase = true) ||
            status.equals("trialing", ignoreCase = true)
}

data class StripeInvoiceRecord(
    val id: String,
    val number: String,
    val amountMajor: Double,
    val currencyCode: String,
    val status: String,
    val hostedInvoiceUrl: String?,
    val createdEpochMs: Long
)

data class StripeSandboxState(
    val sandboxName: String = StripeCustomerPortalService.FITTRACK_SANDBOX_SLUG,
    val isConnected: Boolean = false,
    val isConnecting: Boolean = false,
    val isMutating: Boolean = false,
    val accountId: String? = null,
    val businessName: String? = null,
    val environmentLabel: String = "SANDBOX: FITTRACK",
    val isTestMode: Boolean = true,
    val customer: StripeCustomerRecord? = null,
    val activeSubscription: StripeSubscriptionRecord? = null,
    val invoices: List<StripeInvoiceRecord> = emptyList(),
    val portalUrl: String? = null,
    val portalSessionId: String? = null,
    val latencyMs: Long? = null,
    val requestId: String? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val legacyManusDisconnected: Boolean = true,
    val fitTrackModus: StripeFitTrackModus = StripeFitTrackModus.SANDBOX,
    val hasLiveKeyParity: Boolean = false,
    val publishableKeyMode: String = "SANDBOX",
    val secretKeyMode: String = "TEST"
)

// ==========================================
// Service
// ==========================================

class StripeCustomerPortalService(
    private val apiProvider: () -> StripeCustomerBillingApiService = {
        StripePayoutClient.createService(StripeCustomerBillingApiService::class.java)
    },
    private val payoutGateway: StripePayoutGateway = StripePayoutGateway(),
    private val secretKeyProvider: () -> String = { BuildConfig.STRIPE_SECRET_KEY },
    private val lastRequestIdProvider: () -> String? = { StripePayoutClient.lastRequestId }
) {

    companion object {
        const val FITTRACK_SANDBOX_SLUG = "fittrack"
        const val DEFAULT_PORTAL_RETURN_URL =
            "https://ais-pre-n5tpggs2goycuuru7okxhe-594875222519.europe-west1.run.app"
        private const val PLACEHOLDER_SECRET = "MY_STRIPE_SECRET_KEY"

        fun countryNameToIsoCode(countryName: String): String {
            val clean = countryName.trim()
            if (clean.length == 2 && clean.all { it.isLetter() }) {
                return clean.uppercase(Locale.US)
            }
            return when (clean.lowercase(Locale.US)) {
                "netherlands", "the netherlands", "holland" -> "NL"
                "united states", "usa", "us" -> "US"
                "united kingdom", "uk", "great britain" -> "GB"
                "germany", "deutschland" -> "DE"
                "france" -> "FR"
                "spain" -> "ES"
                "italy" -> "IT"
                "canada" -> "CA"
                "australia" -> "AU"
                "japan" -> "JP"
                "singapore" -> "SG"
                "brazil" -> "BR"
                "mexico" -> "MX"
                "india" -> "IN"
                "switzerland" -> "CH"
                else -> "US"
            }
        }
    }

    private fun resolvedSecretKey(): String? {
        val raw = secretKeyProvider().trim()
        if (raw.isBlank() || raw == PLACEHOLDER_SECRET || raw.startsWith("MY_") || raw.startsWith("pk_")) {
            return null
        }
        return raw
    }

    private fun authHeaderOrError(): Result<String> {
        val key = resolvedSecretKey()
            ?: return Result.failure(
                IllegalStateException("Configure STRIPE_SECRET_KEY in AI Studio Secrets to connect the fittrack Stripe sandbox.")
            )
        return Result.success("Bearer $key")
    }

    /**
     * Connects to the `fittrack` Stripe sandbox, verifies account health (repairing self-account
     * Connect header conflicts automatically), finds or creates the Stripe Customer for the signed-in
     * client, and loads subscriptions + invoices.
     */
    suspend fun connectFitTrackSandbox(
        clientName: String,
        clientEmail: String,
        clientPhone: String?,
        countryName: String,
        organization: String,
        firebaseUid: String?
    ): Result<StripeSandboxState> {
        val authHeader = authHeaderOrError().getOrElse { return Result.failure(it) }
        val startedMs = System.currentTimeMillis()

        // 1. Verify Stripe account connection; auto-repair redundant self Stripe-Account header on 400/401/403
        var verification = payoutGateway.verifyConnection(limit = 5)
        if (verification is StripePayoutApiResult.ApiError &&
            (verification.httpCode == 400 || verification.httpCode == 401 || verification.httpCode == 403) &&
            !StripeHostConfig.bypassConnectedAccountHeader
        ) {
            StripeHostConfig.bypassConnectedAccountHeader = true
            verification = payoutGateway.verifyConnection(limit = 5)
        }

        val verifiedData = when (verification) {
            is StripePayoutApiResult.Success -> verification.data
            is StripePayoutApiResult.MissingApiKey ->
                return Result.failure(IllegalStateException(verification.message))
            is StripePayoutApiResult.ApiError ->
                return Result.failure(IllegalStateException(verification.message))
        }

        val stripeAcct = payoutGateway.resolvedConnectedAccountId()
        val api = apiProvider()

        return try {
            // 2. Find or create Stripe Customer in fittrack sandbox
            val safeEmail = clientEmail.trim().ifBlank { "client@fittrack.app" }
            val safeName = clientName.trim().ifBlank { "FitTrack Merchant" }
            val countryIso = countryNameToIsoCode(countryName)

            val existingCustomer = api.listCustomers(
                authorization = authHeader,
                email = safeEmail,
                limit = 3,
                stripeAccount = stripeAcct
            ).data.firstOrNull()

            val customerDto = existingCustomer ?: api.createCustomer(
                authorization = authHeader,
                name = safeName,
                email = safeEmail,
                phone = clientPhone?.takeIf { it.isNotBlank() },
                description = "FitTrack Sandbox Client • $organization",
                countryCode = countryIso,
                sandbox = FITTRACK_SANDBOX_SLUG,
                firebaseUid = firebaseUid,
                organization = organization,
                stripeAccount = stripeAcct
            )

            // 3. Load subscriptions & invoices for this customer
            val subs = api.listSubscriptions(
                authorization = authHeader,
                customerId = customerDto.id,
                limit = 10,
                stripeAccount = stripeAcct
            ).data

            val activeSub = subs.firstOrNull {
                it.status.equals("active", ignoreCase = true) ||
                    it.status.equals("trialing", ignoreCase = true)
            } ?: subs.firstOrNull()

            val invoices = try {
                api.listInvoices(
                    authorization = authHeader,
                    customerId = customerDto.id,
                    limit = 10,
                    stripeAccount = stripeAcct
                ).data.map { mapInvoice(it) }
            } catch (_: Exception) {
                emptyList()
            }

            val elapsedMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
            val isLiveApi = payoutGateway.isLiveKey()
            val activeModus = if (isLiveApi) StripeFitTrackModus.LIVE else StripeHostConfig.fitTrackModus
            val envLabel = if (isLiveApi) {
                "LIVE • FITTRACK"
            } else if (activeModus == StripeFitTrackModus.LIVE) {
                "LIVE SDK • TEST API"
            } else {
                "SANDBOX: FITTRACK"
            }
            val mappedCustomer = mapCustomer(customerDto)
            val mappedSub = activeSub?.let { mapSubscription(it) }
            val pkMode = when {
                payoutGateway.isPublishableLiveKey() -> "LIVE"
                payoutGateway.isPublishableKeyConfigured() -> "TEST"
                else -> "SANDBOX"
            }
            val skMode = when {
                isLiveApi -> "LIVE"
                payoutGateway.isSecretKeyConfigured() -> "TEST"
                else -> "MISSING"
            }

            Result.success(
                StripeSandboxState(
                    sandboxName = FITTRACK_SANDBOX_SLUG,
                    isConnected = true,
                    accountId = verifiedData.accountInfo?.accountId ?: payoutGateway.resolvedConnectedAccountId(),
                    businessName = verifiedData.accountInfo?.businessName ?: "FitTrack Workspace",
                    environmentLabel = envLabel,
                    isTestMode = !isLiveApi,
                    customer = mappedCustomer,
                    activeSubscription = mappedSub,
                    invoices = invoices,
                    latencyMs = elapsedMs,
                    requestId = lastRequestIdProvider(),
                    statusMessage = "Connected to Stripe \"$FITTRACK_SANDBOX_SLUG\" (${mappedCustomer.id})",
                    legacyManusDisconnected = payoutGateway.resolvedConnectedAccountId() == null,
                    fitTrackModus = activeModus,
                    hasLiveKeyParity = payoutGateway.hasLiveKeyParity(),
                    publishableKeyMode = pkMode,
                    secretKeyMode = skMode
                )
            )
        } catch (e: HttpException) {
            Result.failure(IllegalStateException(extractStripeErrorMessage(e)))
        } catch (e: Exception) {
            Result.failure(IllegalStateException(e.localizedMessage ?: "Failed to sync fittrack Stripe sandbox"))
        }
    }

    /**
     * Disconnects any legacy Stripe test/Manus Connect routing and switches FitTrack between
     * Test Sandbox (`SANDBOX: FITTRACK`) and Live Mode (`LIVE • FITTRACK`).
     */
    suspend fun switchModusAndSyncFitTrack(
        targetLiveMode: Boolean,
        clientName: String,
        clientEmail: String,
        clientPhone: String?,
        countryName: String,
        organization: String,
        firebaseUid: String?
    ): Result<StripeSandboxState> {
        StripeHostConfig.switchFitTrackModus(targetLiveMode)
        val connectedResult = connectFitTrackSandbox(
            clientName = clientName,
            clientEmail = clientEmail,
            clientPhone = clientPhone,
            countryName = countryName,
            organization = organization,
            firebaseUid = firebaseUid
        )

        return connectedResult.map { state ->
            if (targetLiveMode && !payoutGateway.isLiveKey()) {
                state.copy(
                    legacyManusDisconnected = true,
                    fitTrackModus = StripeFitTrackModus.LIVE,
                    environmentLabel = if (payoutGateway.isPublishableLiveKey()) {
                        "LIVE SDK • NEED sk_live_"
                    } else {
                        "LIVE MODE • NEED sk_live_"
                    },
                    hasLiveKeyParity = false,
                    statusMessage = "Legacy Stripe test Connect disconnected. FitTrack Live SDK active (${state.publishableKeyMode}).",
                    errorMessage = "Live Mode requires a Live Secret Key (sk_live_...) in STRIPE_SECRET_KEY via the AI Studio Secrets panel (currently ${state.secretKeyMode})."
                )
            } else if (targetLiveMode) {
                state.copy(
                    legacyManusDisconnected = true,
                    fitTrackModus = StripeFitTrackModus.LIVE,
                    environmentLabel = "LIVE • FITTRACK",
                    isTestMode = false,
                    hasLiveKeyParity = true,
                    statusMessage = "Legacy Stripe Connect disconnected & switched to LIVE • FITTRACK (${state.customer?.id ?: "verified"}).",
                    errorMessage = null
                )
            } else {
                state.copy(
                    legacyManusDisconnected = true,
                    fitTrackModus = StripeFitTrackModus.SANDBOX,
                    environmentLabel = "SANDBOX: FITTRACK",
                    isTestMode = true,
                    statusMessage = "Legacy Stripe Connect disconnected & replaced with fittrack Test Sandbox (${state.customer?.id ?: "verified"}).",
                    errorMessage = null
                )
            }
        }
    }

    /**
     * Creates or updates the Stripe Customer with edited Client Info.
     */
    suspend fun syncClientInfoToCustomer(
        existingCustomerId: String?,
        clientName: String,
        clientEmail: String,
        clientPhone: String?,
        countryName: String,
        organization: String,
        firebaseUid: String?
    ): Result<StripeCustomerRecord> {
        val authHeader = authHeaderOrError().getOrElse { return Result.failure(it) }
        val stripeAcct = payoutGateway.resolvedConnectedAccountId()
        val api = apiProvider()
        val countryIso = countryNameToIsoCode(countryName)
        val safeName = clientName.trim().ifBlank { "FitTrack Client" }
        val safeEmail = clientEmail.trim().ifBlank { "client@fittrack.app" }

        return try {
            val dto = if (!existingCustomerId.isNullOrBlank()) {
                api.updateCustomer(
                    authorization = authHeader,
                    customerId = existingCustomerId,
                    name = safeName,
                    email = safeEmail,
                    phone = clientPhone?.takeIf { it.isNotBlank() },
                    description = "FitTrack Sandbox Client • $organization",
                    countryCode = countryIso,
                    sandbox = FITTRACK_SANDBOX_SLUG,
                    organization = organization,
                    stripeAccount = stripeAcct
                )
            } else {
                val found = api.listCustomers(
                    authorization = authHeader,
                    email = safeEmail,
                    limit = 1,
                    stripeAccount = stripeAcct
                ).data.firstOrNull()
                found ?: api.createCustomer(
                    authorization = authHeader,
                    name = safeName,
                    email = safeEmail,
                    phone = clientPhone?.takeIf { it.isNotBlank() },
                    description = "FitTrack Sandbox Client • $organization",
                    countryCode = countryIso,
                    sandbox = FITTRACK_SANDBOX_SLUG,
                    firebaseUid = firebaseUid,
                    organization = organization,
                    stripeAccount = stripeAcct
                )
            }
            Result.success(mapCustomer(dto))
        } catch (e: HttpException) {
            Result.failure(IllegalStateException(extractStripeErrorMessage(e)))
        } catch (e: Exception) {
            Result.failure(IllegalStateException(e.localizedMessage ?: "Failed to update Stripe customer"))
        }
    }

    /**
     * Activates a FitTrack subscription tier on Stripe (`v1/products`, `v1/prices`, `v1/subscriptions`)
     * for the given customer using a 14-day trial so sandbox activation succeeds immediately.
     */
    suspend fun subscribeToFitTrackPlan(
        customerId: String,
        planTier: FitTrackPlanTier,
        currencyCode: String = "USD",
        firebaseUid: String? = null
    ): Result<StripeSubscriptionRecord> {
        val authHeader = authHeaderOrError().getOrElse { return Result.failure(it) }
        val stripeAcct = payoutGateway.resolvedConnectedAccountId()
        val api = apiProvider()
        val lowerCurrency = currencyCode.trim().lowercase(Locale.US).ifBlank { "usd" }

        return try {
            val existingPrices = api.listRecurringPrices(
                authorization = authHeader,
                stripeAccount = stripeAcct
            ).data

            val matchedPrice = existingPrices.firstOrNull { price ->
                price.unitAmountMinor == planTier.unitAmountCents &&
                    price.currency.equals(lowerCurrency, ignoreCase = true) &&
                    price.recurring?.interval == "month"
            }

            val priceId = if (matchedPrice != null) {
                matchedPrice.id
            } else {
                val product = api.createProduct(
                    authorization = authHeader,
                    name = planTier.displayName,
                    description = planTier.description,
                    sandbox = FITTRACK_SANDBOX_SLUG,
                    stripeAccount = stripeAcct
                )
                val price = api.createRecurringPrice(
                    authorization = authHeader,
                    unitAmountMinor = planTier.unitAmountCents,
                    currencyLowercase = lowerCurrency,
                    interval = "month",
                    productId = product.id,
                    sandbox = FITTRACK_SANDBOX_SLUG,
                    stripeAccount = stripeAcct
                )
                price.id
            }

            val subDto = api.createSubscription(
                authorization = authHeader,
                customerId = customerId,
                priceId = priceId,
                trialPeriodDays = 14,
                paymentBehavior = "default_incomplete",
                sandbox = FITTRACK_SANDBOX_SLUG,
                planTier = planTier.displayName,
                firebaseUid = firebaseUid,
                stripeAccount = stripeAcct
            )

            Result.success(
                mapSubscription(
                    dto = subDto,
                    fallbackPlanName = planTier.displayName,
                    fallbackAmountUsd = planTier.monthlyPriceUsd,
                    fallbackCurrency = lowerCurrency.uppercase(Locale.US)
                )
            )
        } catch (e: HttpException) {
            Result.failure(IllegalStateException(extractStripeErrorMessage(e)))
        } catch (e: Exception) {
            Result.failure(IllegalStateException(e.localizedMessage ?: "Failed to create FitTrack subscription"))
        }
    }

    suspend fun setSubscriptionCancelAtPeriodEnd(
        subscriptionId: String,
        cancelAtPeriodEnd: Boolean
    ): Result<StripeSubscriptionRecord> {
        val authHeader = authHeaderOrError().getOrElse { return Result.failure(it) }
        val stripeAcct = payoutGateway.resolvedConnectedAccountId()
        return try {
            val updated = apiProvider().updateSubscriptionCancelAtPeriodEnd(
                authorization = authHeader,
                subscriptionId = subscriptionId,
                cancelAtPeriodEnd = cancelAtPeriodEnd,
                stripeAccount = stripeAcct
            )
            Result.success(mapSubscription(updated))
        } catch (e: HttpException) {
            Result.failure(IllegalStateException(extractStripeErrorMessage(e)))
        } catch (e: Exception) {
            Result.failure(IllegalStateException(e.localizedMessage ?: "Failed to update subscription renewal"))
        }
    }

    /**
     * Generates a Stripe-hosted Customer Portal session (`POST v1/billing_portal/sessions`).
     * Automatically provisions a default Billing Portal configuration if none is active in the sandbox yet.
     */
    suspend fun createCustomerPortalSession(
        customerId: String,
        returnUrl: String = DEFAULT_PORTAL_RETURN_URL
    ): Result<StripeBillingPortalSessionDto> {
        val authHeader = authHeaderOrError().getOrElse { return Result.failure(it) }
        val stripeAcct = payoutGateway.resolvedConnectedAccountId()
        val api = apiProvider()

        return try {
            val session = api.createBillingPortalSession(
                authorization = authHeader,
                customerId = customerId,
                returnUrl = returnUrl,
                configurationId = null,
                stripeAccount = stripeAcct
            )
            Result.success(session)
        } catch (e: HttpException) {
            val msg = extractStripeErrorMessage(e)
            if (e.code() == 400 &&
                (msg.contains("configuration", ignoreCase = true) || msg.contains("portal", ignoreCase = true))
            ) {
                return try {
                    val config = api.createBillingPortalConfiguration(
                        authorization = authHeader,
                        stripeAccount = stripeAcct
                    )
                    val retried = api.createBillingPortalSession(
                        authorization = authHeader,
                        customerId = customerId,
                        returnUrl = returnUrl,
                        configurationId = config.id,
                        stripeAccount = stripeAcct
                    )
                    Result.success(retried)
                } catch (innerE: HttpException) {
                    Result.failure(IllegalStateException(extractStripeErrorMessage(innerE)))
                } catch (innerEx: Exception) {
                    Result.failure(IllegalStateException(innerEx.localizedMessage ?: "Failed to provision portal configuration"))
                }
            }
            Result.failure(IllegalStateException(msg))
        } catch (e: Exception) {
            Result.failure(IllegalStateException(e.localizedMessage ?: "Failed to open Stripe Customer Portal"))
        }
    }

    private fun mapCustomer(dto: StripeCustomerDto): StripeCustomerRecord {
        return StripeCustomerRecord(
            id = dto.id,
            name = dto.name.orEmpty(),
            email = dto.email.orEmpty(),
            phone = dto.phone,
            livemode = dto.livemode
        )
    }

    private fun mapSubscription(
        dto: StripeSubscriptionDto,
        fallbackPlanName: String? = null,
        fallbackAmountUsd: Double? = null,
        fallbackCurrency: String? = null
    ): StripeSubscriptionRecord {
        val firstPrice = dto.items?.data?.firstOrNull()?.price
        val currency = firstPrice?.currency?.uppercase(Locale.US) ?: fallbackCurrency ?: "USD"
        val unitUsd = firstPrice?.unitAmountMinor?.let {
            StripePayoutGateway.toMajorAmount(it, currency)
        } ?: fallbackAmountUsd ?: 49.99
        val resolvedName = fallbackPlanName ?: when {
            unitUsd >= 140.0 -> FitTrackPlanTier.FITTRACK_ENTERPRISE.displayName
            unitUsd >= 40.0 -> FitTrackPlanTier.FITTRACK_PRO.displayName
            else -> FitTrackPlanTier.FITTRACK_STARTER.displayName
        }
        return StripeSubscriptionRecord(
            id = dto.id,
            customerId = dto.customer.orEmpty(),
            status = dto.status.uppercase(Locale.US),
            planName = resolvedName,
            unitAmountUsd = unitUsd,
            currencyCode = currency,
            interval = firstPrice?.recurring?.interval ?: "month",
            cancelAtPeriodEnd = dto.cancelAtPeriodEnd,
            currentPeriodEndEpochMs = dto.currentPeriodEndSec * 1000L,
            trialEndEpochMs = dto.trialEndSec?.times(1000L)
        )
    }

    private fun mapInvoice(dto: StripeInvoiceDto): StripeInvoiceRecord {
        val currency = dto.currency.uppercase(Locale.US)
        val minor = if (dto.amountPaidMinor > 0L) dto.amountPaidMinor else dto.amountDueMinor
        return StripeInvoiceRecord(
            id = dto.id,
            number = dto.number ?: dto.id.takeLast(8),
            amountMajor = StripePayoutGateway.toMajorAmount(minor, currency),
            currencyCode = currency,
            status = (dto.status ?: "open").uppercase(Locale.US),
            hostedInvoiceUrl = dto.hostedInvoiceUrl,
            createdEpochMs = dto.createdEpochSec * 1000L
        )
    }

    private fun extractStripeErrorMessage(e: HttpException): String {
        val body = try {
            e.response()?.errorBody()?.string()
        } catch (_: Exception) {
            null
        }
        if (!body.isNullOrBlank()) {
            try {
                val err = JSONObject(body).optJSONObject("error")
                val message = err?.optString("message")?.takeIf { it.isNotBlank() }
                if (message != null) return message
            } catch (_: Exception) {
                // Ignore malformed error body
            }
        }
        return "Stripe API HTTP ${e.code()}: ${e.message()}"
    }
}
