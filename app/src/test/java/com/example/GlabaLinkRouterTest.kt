package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.TransactionRepository
import com.example.ui.GlobalMarketViewModel
import com.example.util.GlabaLinkRouter
import com.example.util.QrCodeGenerator
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GlabaLinkRouterTest {

    private lateinit var db: AppDatabase
    private lateinit var repository: TransactionRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = TransactionRepository(
            db.transactionDao(),
            db.transactionLogDao(),
            db.scannedProductDao(),
            db.transactionHistoryDao(),
            db.salesTerminalDao(),
            db.inventoryProductDao(),
            db.salesTransactionDao()
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `glaba link router detects canonical and typoed glaba domains and converts to dns-free deep link`() {
        assertTrue(GlabaLinkRouter.isGlabaUrl("https://glaba.pro/pay?m=org_1&c=EUR"))
        assertTrue(GlabaLinkRouter.isGlabaUrl("https://www.glaba.pro/join/JPWESTERVELD"))
        assertTrue(GlabaLinkRouter.isGlabaUrl("https://globa.pro/pay?m=org_1"))
        assertTrue(GlabaLinkRouter.isGlabaUrl("https://galba.pro/pay?m=org_1"))
        assertTrue(GlabaLinkRouter.isGlabaUrl("glaba://sku/POS-DOCK-101?qty=2"))
        assertFalse(GlabaLinkRouter.isGlabaUrl("https://billing.stripe.com/session/123"))

        assertEquals(
            "glaba://glaba.pro/pay?m=org_1&c=EUR&code=GLOBAL15",
            GlabaLinkRouter.toSafeAppDeepLink("https://glaba.pro/pay?m=org_1&c=EUR&code=GLOBAL15")
        )
        assertEquals(
            "glaba://glaba.pro/join/JPWESTERVELD?deal=PARTNER25",
            GlabaLinkRouter.toSafeAppDeepLink("https://globa.pro/join/JPWESTERVELD?deal=PARTNER25")
        )
    }

    @Test
    fun `partner slug extraction supports both https and custom glaba scheme`() {
        assertEquals(
            "JPWESTERVELD",
            GlabaLinkRouter.extractPartnerSlug("https://glaba.pro/join/JPWESTERVELD?deal=PARTNER25")
        )
        assertEquals(
            "JPWESTERVELD",
            GlabaLinkRouter.extractPartnerSlug("glaba://glaba.pro/join/JPWESTERVELD?deal=PARTNER25")
        )
        assertEquals(
            "JPWESTERVELD",
            GlabaLinkRouter.extractPartnerSlug("glaba://join/JPWESTERVELD?deal=PARTNER25")
        )
    }

    @Test
    fun `qr payment uri uses glaba custom scheme to prevent nxdomain errors`() {
        val eurUri = QrCodeGenerator.buildPaymentUri(
            merchantId = "org_test",
            currencyCode = "EUR",
            amount = 42.50,
            reference = "QR-123"
        )
        assertTrue(eurUri.startsWith("glaba://glaba.pro/pay?"))
        assertFalse(eurUri.startsWith("https://"))
    }

    @Test
    fun `marketing campaigns and deep link handler route glaba urls without external browser nxdomain`() {
        val vm = GlobalMarketViewModel(repository)

        vm.marketingCampaigns.forEach { campaign ->
            assertTrue(
                "Campaign ${campaign.id} should use glaba:// custom scheme",
                campaign.shortUrl.startsWith("glaba://glaba.pro/")
            )
            assertFalse(
                "Campaign ${campaign.id} shareMessage should not contain unhosted https://glaba.pro",
                campaign.shareMessage.contains("https://glaba.pro")
            )
        }

        vm.handleDeepLinkUrl("https://globa.pro/pay?m=org_6RsNhnGbSQ3s7rFPAoYfQjA&c=GBP&code=SUMMER2026")
        assertTrue(vm.isWebCheckoutOpen.value)
        assertEquals("GBP", vm.selectedCurrency.value.code)
        assertEquals("SUMMER2026", vm.appliedPromoCode.value)

        vm.handleDeepLinkUrl("glaba://join/PARTNER99?deal=PARTNER25")
        assertTrue(vm.isPartnerJoinOpen.value)
        assertEquals("PARTNER99", vm.partnerReferralCode.value)
        assertEquals("PARTNER25", vm.partnerDealCode.value)
    }
}
