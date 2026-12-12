package com.example

import android.app.Application
import com.example.data.StripeInitializationService

/**
 * Application entry point that initializes Stripe SDK configuration ([StripeInitializationService])
 * while deferring heavy analytics/database work off the cold-start main thread.
 */
class GlobalMarketApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        StripeInitializationService.default.initialize(this)
    }
}

