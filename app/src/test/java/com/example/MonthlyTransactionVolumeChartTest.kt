package com.example

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.data.SalesTransactionEntity
import com.example.data.SimulatedPaymentEntity
import com.example.data.TransactionEntity
import com.example.ui.MonthlyTransactionVolumeChart
import com.example.ui.theme.MyApplicationTheme
import com.example.util.CurrencyFormatter
import com.example.util.MonthlyVolumeAggregator
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = RobolectricDeviceQualifiers.Pixel8, sdk = [36])
class MonthlyTransactionVolumeChartTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun monthMillis(year: Int, monthZeroBased: Int, day: Int = 12): Long {
        return Calendar.getInstance().apply {
            set(year, monthZeroBased, day, 14, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun `aggregator groups Room checkout pos and simulator records by month without double counting`() {
        val anchorNow = monthMillis(2026, Calendar.NOVEMBER, 20)
        val octTime = monthMillis(2026, Calendar.OCTOBER, 15)
        val novTime = monthMillis(2026, Calendar.NOVEMBER, 10)

        val transactions = listOf(
            // Real checkout in October
            TransactionEntity(
                id = 1,
                amountInUsd = 200.0,
                targetCurrency = "EUR",
                convertedAmount = 184.0,
                customerName = "Alice",
                country = "France",
                timestamp = octTime,
                stripeSubscriptionId = "sub_oct_1"
            ),
            // Duplicate mirror of simulated payment (should NOT double count)
            TransactionEntity(
                id = 2,
                amountInUsd = 150.0,
                targetCurrency = "EUR",
                convertedAmount = 138.0,
                customerName = "Bob",
                country = "Germany",
                timestamp = novTime,
                stripeSubscriptionId = "sim_eur_SIM-SEPA-12345"
            ),
            // Payout mirror (must be excluded)
            TransactionEntity(
                id = 3,
                amountInUsd = 999.0,
                targetCurrency = "USD",
                convertedAmount = 999.0,
                customerName = "Payout (Bank Wire)",
                country = "US",
                timestamp = novTime,
                stripeSubscriptionId = "po_123"
            )
        )

        val posSales = listOf(
            SalesTransactionEntity(
                id = 10,
                transactionReference = "POS-100",
                customerName = "Walk-in",
                subtotalAmount = 300.0,
                totalAmount = 300.0,
                currency = "USD",
                amountInUsd = 300.0,
                exchangeRate = 1.0,
                paymentMethod = "Card",
                paymentStatus = "COMPLETED",
                terminalId = "POS-TERM-01",
                timestamp = novTime
            ),
            SalesTransactionEntity(
                id = 11,
                transactionReference = "POS-VOID",
                customerName = "Void",
                subtotalAmount = 500.0,
                totalAmount = 500.0,
                currency = "USD",
                amountInUsd = 500.0,
                exchangeRate = 1.0,
                paymentMethod = "Card",
                paymentStatus = "VOIDED",
                terminalId = "POS-TERM-01",
                timestamp = novTime
            )
        )

        val simulated = listOf(
            SimulatedPaymentEntity(
                id = 1,
                referenceCode = "SIM-SEPA-12345",
                amountUsd = 150.0,
                convertedAmount = 138.0,
                targetCurrency = "EUR",
                exchangeRate = 0.92,
                paymentRailId = "sepa_instant",
                paymentRailName = "SEPA Instant",
                feeText = "0.20%",
                customerName = "Bob",
                country = "Germany",
                timestampMs = novTime
            )
        )

        val summary = MonthlyVolumeAggregator.buildMonthlyVolume(
            transactions = transactions,
            salesTransactions = posSales,
            simulatedPayments = simulated,
            windowMonths = 6,
            nowMs = anchorNow
        )

        assertEquals(6, summary.points.size)
        assertEquals(650.0, summary.totalVolumeUsd, 0.01)
        assertEquals(3, summary.totalTransactionCount)
        assertEquals(2, summary.activeMonthsCount)
        assertNotNull(summary.peakMonth)
        assertEquals("2026-11", summary.peakMonth?.monthKey)
        assertEquals(450.0, summary.peakMonth?.totalVolumeUsd ?: 0.0, 0.01)

        val octPoint = summary.points.first { it.monthKey == "2026-10" }
        assertEquals(200.0, octPoint.checkoutVolumeUsd, 0.01)

        val novPoint = summary.points.first { it.monthKey == "2026-11" }
        assertEquals(300.0, novPoint.posVolumeUsd, 0.01)
        assertEquals(150.0, novPoint.simulatorVolumeUsd, 0.01)
        assertEquals(0.0, novPoint.checkoutVolumeUsd, 0.01)

        // +125% MoM growth from Oct ($200) to Nov ($450)
        assertEquals(125.0, summary.momDeltaPercent ?: 0.0, 0.01)
    }

    @Test
    fun `MonthlyTransactionVolumeChart renders Room totals and toggles 6M 12M and Bar Line modes`() {
        val now = System.currentTimeMillis()
        val transactions = listOf(
            TransactionEntity(
                id = 1,
                amountInUsd = 420.0,
                targetCurrency = "EUR",
                convertedAmount = 386.4,
                customerName = "Claire",
                country = "France",
                timestamp = now,
                stripeSubscriptionId = "sub_live_1"
            )
        )
        val simulated = listOf(
            SimulatedPaymentEntity(
                id = 1,
                referenceCode = "SIM-PIX-101",
                amountUsd = 180.0,
                convertedAmount = 981.0,
                targetCurrency = "BRL",
                exchangeRate = 5.45,
                paymentRailId = "pix",
                paymentRailName = "Pix",
                feeText = "0.35%",
                customerName = "Pedro",
                country = "Brazil",
                timestampMs = now
            )
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    MonthlyTransactionVolumeChart(
                        transactions = transactions,
                        salesTransactions = emptyList(),
                        simulatedPayments = simulated,
                        currencyFormatter = CurrencyFormatter.DEFAULT
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("monthly_transaction_volume_chart_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("monthly_volume_total_text")
            .assertIsDisplayed()
            .assertTextEquals("$600.00")
        composeTestRule.onNodeWithTag("monthly_volume_selected_tooltip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("monthly_volume_canvas").assertIsDisplayed()

        // Switch 6M -> 12M window
        composeTestRule.onNodeWithTag("monthly_volume_window_12m").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("MONTHLY VOLUME • ROOM DB (12M)").assertIsDisplayed()

        // Switch Bar -> Line mode
        composeTestRule.onNodeWithTag("monthly_volume_mode_line").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("monthly_volume_canvas").assertIsDisplayed()
    }
}
