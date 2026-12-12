package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.StripeInitializationService
import com.example.data.StripeSdkEnvironment
import com.stripe.android.PaymentConfiguration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StripeInitializationServiceTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `application startup initializes Stripe SDK via GlobalMarketApplication`() {
        val config = PaymentConfiguration.getInstance(context)
        assertNotNull(config.publishableKey)
        assertTrue(config.publishableKey.startsWith("pk_"))
        assertTrue(StripeInitializationService.default.isInitialized)
    }

    @Test
    fun `initializes PaymentConfiguration with live publishable key from environment`() {
        val service = StripeInitializationService(
            publishableKeyProvider = { "  pk_live_51ServiceLiveKey1234  " }
        )

        assertTrue(service.isEnvironmentKeyConfigured())
        assertTrue(service.isLiveEnvironmentKey())
        assertEquals(StripeSdkEnvironment.LIVE, service.resolveEnvironment())
        assertEquals("pk_live_••••1234", service.maskedPublishableKey())

        val result = service.initialize(context)

        assertTrue(result.isInitialized)
        assertTrue(result.usedEnvironmentKey)
        assertEquals(StripeSdkEnvironment.LIVE, result.environment)
        assertEquals("pk_live_51ServiceLiveKey1234", result.activePublishableKey)
        assertEquals("pk_live_51ServiceLiveKey1234", service.activePublishableKey)
        assertEquals(
            "pk_live_51ServiceLiveKey1234",
            PaymentConfiguration.getInstance(context).publishableKey
        )
    }

    @Test
    fun `initializes PaymentConfiguration with test publishable key from environment`() {
        val service = StripeInitializationService(
            publishableKeyProvider = { "pk_test_51ServiceTestKey5678" }
        )

        assertTrue(service.isEnvironmentKeyConfigured())
        assertFalse(service.isLiveEnvironmentKey())
        assertEquals(StripeSdkEnvironment.TEST, service.resolveEnvironment())

        val result = service.initialize(context)

        assertTrue(result.isInitialized)
        assertTrue(result.usedEnvironmentKey)
        assertEquals(StripeSdkEnvironment.TEST, result.environment)
        assertEquals(
            "pk_test_51ServiceTestKey5678",
            PaymentConfiguration.getInstance(context).publishableKey
        )
    }

    @Test
    fun `rejects placeholder and secret keys and falls back to sandbox simulator key`() {
        val placeholderService = StripeInitializationService(
            publishableKeyProvider = { StripeInitializationService.PLACEHOLDER_PUBLISHABLE }
        )
        assertNull(placeholderService.resolveEnvironmentPublishableKey())
        assertFalse(placeholderService.isEnvironmentKeyConfigured())
        assertEquals(StripeSdkEnvironment.SANDBOX_FALLBACK, placeholderService.resolveEnvironment())

        val placeholderResult = placeholderService.initialize(context)
        assertTrue(placeholderResult.isInitialized)
        assertFalse(placeholderResult.usedEnvironmentKey)
        assertEquals(
            StripeInitializationService.SANDBOX_FALLBACK_PUBLISHABLE_KEY,
            placeholderResult.activePublishableKey
        )

        val secretKeyService = StripeInitializationService(
            publishableKeyProvider = { "sk_live_test_invalid_slot" }
        )
        assertNull(secretKeyService.resolveEnvironmentPublishableKey())
        assertFalse(secretKeyService.isEnvironmentKeyConfigured())
        val secretResult = secretKeyService.initialize(context)
        assertFalse(secretResult.usedEnvironmentKey)
        assertEquals(
            StripeInitializationService.SANDBOX_FALLBACK_PUBLISHABLE_KEY,
            PaymentConfiguration.getInstance(context).publishableKey
        )
    }
}
