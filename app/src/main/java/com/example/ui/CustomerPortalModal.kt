package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.FitTrackPlanTier
import com.example.data.StripeFitTrackModus
import com.example.data.StripeInvoiceRecord
import com.example.data.StripeSandboxState
import com.example.ui.theme.CleanBorder
import com.example.ui.theme.CleanBorderLight
import com.example.ui.theme.CleanBorderSubtle
import com.example.ui.theme.CleanDanger
import com.example.ui.theme.CleanDangerContainer
import com.example.ui.theme.CleanOnPrimary
import com.example.ui.theme.CleanPrimary
import com.example.ui.theme.CleanPrimaryContainer
import com.example.ui.theme.CleanSuccess
import com.example.ui.theme.CleanSuccessContainer
import com.example.ui.theme.CleanSurface
import com.example.ui.theme.CleanSurfaceSecondary
import com.example.ui.theme.CleanSurfaceVariant
import com.example.ui.theme.CleanTextMuted
import com.example.ui.theme.CleanTextPrimary
import com.example.ui.theme.CleanTextSecondary
import com.example.ui.theme.StripeIndigo
import com.example.ui.theme.StripeIndigoContainer
import com.example.ui.theme.StripeOnIndigo
import com.example.util.CurrencyFormatter
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun CustomerPortalModal(
    viewModel: GlobalMarketViewModel,
    onDismiss: () -> Unit,
    onSignOutRequested: (() -> Unit)? = null
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .fillMaxHeight(0.92f)
                .testTag("customer_portal_modal"),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = CleanSurface),
            border = BorderStroke(1.5.dp, StripeIndigo.copy(alpha = 0.45f)),
            elevation = CardDefaults.cardElevation(defaultElevation = 12.dp)
        ) {
            CustomerPortalContent(
                viewModel = viewModel,
                onDismiss = onDismiss,
                onSignOutRequested = onSignOutRequested
            )
        }
    }
}

@Composable
fun CustomerPortalContent(
    viewModel: GlobalMarketViewModel,
    onDismiss: () -> Unit,
    onSignOutRequested: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val profile by viewModel.userProfile.collectAsStateWithLifecycle()
    val sandboxState by viewModel.stripeSandboxState.collectAsStateWithLifecycle()
    val isSubscribed by viewModel.isSubscribed.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) } // 0: Sandbox & Plans, 1: Client Info, 2: Invoices & Auth

    LaunchedEffect(Unit) {
        if (!sandboxState.isConnected && !sandboxState.isConnecting) {
            viewModel.connectFitTrackSandbox()
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Header
        Surface(
            color = CleanSurfaceSecondary,
            border = BorderStroke(1.dp, CleanBorderSubtle)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(StripeIndigoContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.CreditCard,
                                contentDescription = null,
                                tint = StripeIndigo,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "Customer Portal & FitTrack",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = CleanTextPrimary
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (sandboxState.isConnected) CleanSuccessContainer else StripeIndigoContainer
                                ) {
                                    Text(
                                        text = sandboxState.environmentLabel,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (sandboxState.isConnected) CleanSuccess else StripeIndigo,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                Text(
                                    text = sandboxState.customer?.id ?: "Syncing customer…",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = CleanTextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("customer_portal_close_btn")
                    ) {
                        Icon(imageVector = Icons.Default.Close, contentDescription = "Close Customer Portal")
                    }
                }

                TabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = CleanSurfaceVariant
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text("FitTrack Plans", fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                        modifier = Modifier.testTag("portal_tab_subscription")
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text("Client Info", fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                        modifier = Modifier.testTag("portal_tab_client")
                    )
                    Tab(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        text = { Text("Invoices & Auth", fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                        modifier = Modifier.testTag("portal_tab_invoices")
                    )
                }
            }
        }

        // Status / Error Feedback
        if (sandboxState.errorMessage != null) {
            Surface(
                color = CleanDangerContainer,
                border = BorderStroke(1.dp, CleanDanger.copy(alpha = 0.3f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("portal_error_banner")
            ) {
                Text(
                    text = sandboxState.errorMessage ?: "",
                    fontSize = 11.sp,
                    color = CleanDanger,
                    modifier = Modifier.padding(10.dp)
                )
            }
        } else if (sandboxState.statusMessage != null) {
            Surface(
                color = CleanSuccessContainer.copy(alpha = 0.7f),
                border = BorderStroke(1.dp, CleanSuccess.copy(alpha = 0.3f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("portal_status_banner")
            ) {
                Text(
                    text = sandboxState.statusMessage ?: "",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CleanSuccess,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        when (selectedTab) {
            0 -> PortalSubscriptionTab(
                viewModel = viewModel,
                sandboxState = sandboxState,
                isSubscribed = isSubscribed,
                profile = profile,
                context = context
            )
            1 -> PortalClientInfoTab(
                viewModel = viewModel,
                profile = profile,
                sandboxState = sandboxState
            )
            else -> PortalInvoicesAndAuthTab(
                sandboxState = sandboxState,
                profile = profile,
                onSignOutRequested = onSignOutRequested,
                context = context
            )
        }
    }
}

@Composable
private fun PortalSubscriptionTab(
    viewModel: GlobalMarketViewModel,
    sandboxState: StripeSandboxState,
    isSubscribed: Boolean,
    profile: UserProfile,
    context: Context
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. FitTrack Stripe Connection & Test -> Live Modus Card
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = StripeIndigoContainer.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, StripeIndigo.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("portal_fittrack_connection_card")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Stripe Connection: ${sandboxState.sandboxName}",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = CleanTextPrimary
                            )
                            Text(
                                text = listOfNotNull(
                                    sandboxState.businessName ?: "FitTrack Workspace",
                                    sandboxState.accountId ?: "Direct Host",
                                    "PK:${sandboxState.publishableKeyMode} / SK:${sandboxState.secretKeyMode}",
                                    sandboxState.latencyMs?.let { "${it}ms" }
                                ).joinToString(" • "),
                                fontSize = 11.sp,
                                color = CleanTextSecondary
                            )
                        }

                        OutlinedButton(
                            onClick = { viewModel.connectFitTrackSandbox() },
                            enabled = !sandboxState.isConnecting && !sandboxState.isMutating,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, StripeIndigo),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 44.dp)
                                .testTag("portal_connect_fittrack_btn")
                        ) {
                            if (sandboxState.isConnecting) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = StripeIndigo)
                            } else {
                                Icon(imageVector = Icons.Default.Refresh, contentDescription = null, tint = StripeIndigo, modifier = Modifier.size(15.dp))
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (sandboxState.isConnected) "Sync" else "Connect",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = StripeIndigo
                            )
                        }
                    }

                    // Legacy Test Connect Status Badge
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (sandboxState.legacyManusDisconnected) CleanSuccessContainer.copy(alpha = 0.7f) else CleanDangerContainer,
                        border = BorderStroke(
                            1.dp,
                            if (sandboxState.legacyManusDisconnected) CleanSuccess.copy(alpha = 0.35f) else CleanDanger.copy(alpha = 0.35f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("portal_legacy_disconnect_status")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (sandboxState.legacyManusDisconnected) {
                                    "Legacy Test Connect: Disconnected • Replaced by FitTrack"
                                } else {
                                    "Legacy Test Connect Active"
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (sandboxState.legacyManusDisconnected) CleanSuccess else CleanDanger,
                                modifier = Modifier.weight(1f)
                            )
                            if (!sandboxState.legacyManusDisconnected) {
                                TextButton(
                                    onClick = { viewModel.disconnectLegacyManusConnection(context) },
                                    modifier = Modifier.testTag("portal_disconnect_legacy_btn")
                                ) {
                                    Text("Disconnect", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CleanDanger)
                                }
                            }
                        }
                    }

                    // Test Sandbox -> Live Mode Switcher
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val isLiveSelected = sandboxState.fitTrackModus == StripeFitTrackModus.LIVE
                        OutlinedButton(
                            onClick = { viewModel.switchStripeFitTrackModus(liveMode = false, context = context) },
                            enabled = !sandboxState.isConnecting && !sandboxState.isMutating,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, if (!isLiveSelected) StripeIndigo else CleanBorder),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (!isLiveSelected) CleanSurface else CleanSurfaceVariant,
                                contentColor = if (!isLiveSelected) StripeIndigo else CleanTextSecondary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("fittrack_modus_sandbox_btn")
                        ) {
                            Text("Test Sandbox", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }

                        Button(
                            onClick = { viewModel.switchStripeFitTrackModus(liveMode = true, context = context) },
                            enabled = !sandboxState.isConnecting && !sandboxState.isMutating,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isLiveSelected) CleanSuccess else StripeIndigo,
                                contentColor = CleanOnPrimary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("fittrack_modus_live_btn")
                        ) {
                            Icon(imageVector = Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Live Mode", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // 2. Active Subscription Status & Hosted Portal Launch
        item {
            val activeSub = sandboxState.activeSubscription
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CleanSurfaceVariant,
                border = BorderStroke(1.dp, CleanBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("portal_active_subscription_card")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "ACTIVE SUBSCRIPTION",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = CleanTextMuted
                            )
                            Text(
                                text = activeSub?.planName ?: profile.activeSubscriptionPlan,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = CleanTextPrimary
                            )
                            Text(
                                text = activeSub?.let {
                                    "${it.id} • $${String.format(Locale.US, "%.2f", it.unitAmountUsd)}/${it.interval}"
                                } ?: if (isSubscribed) "Pro Active" else "Select a FitTrack plan below to activate",
                                fontSize = 11.sp,
                                color = CleanTextSecondary,
                                fontFamily = if (activeSub != null) FontFamily.Monospace else FontFamily.Default
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (activeSub?.isActiveOrTrialing == true || isSubscribed) CleanSuccessContainer else CleanSurfaceSecondary
                        ) {
                            Text(
                                text = activeSub?.status ?: if (isSubscribed) "ACTIVE" else "FREE",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (activeSub?.isActiveOrTrialing == true || isSubscribed) CleanSuccess else CleanTextMuted,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                viewModel.launchHostedStripeBillingPortal { portalUrl ->
                                    com.example.openUrlInBrowser(context, portalUrl) { glabaLink ->
                                        viewModel.handleDeepLinkUrl(glabaLink)
                                    }
                                }
                            },
                            enabled = !sandboxState.isMutating && !sandboxState.isConnecting,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = StripeIndigo,
                                contentColor = StripeOnIndigo
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("portal_launch_hosted_btn")
                        ) {
                            Icon(imageVector = Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Open Stripe Customer Portal", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }

                        if (activeSub != null) {
                            OutlinedButton(
                                onClick = {
                                    viewModel.toggleCancelFitTrackSubscription(!activeSub.cancelAtPeriodEnd)
                                },
                                enabled = !sandboxState.isMutating,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, if (activeSub.cancelAtPeriodEnd) CleanPrimary else CleanDanger),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("portal_cancel_sub_btn")
                            ) {
                                Text(
                                    text = if (activeSub.cancelAtPeriodEnd) "Resume" else "Cancel",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (activeSub.cancelAtPeriodEnd) CleanPrimary else CleanDanger
                                )
                            }
                        }
                    }

                    if (!sandboxState.portalUrl.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = CleanSurface,
                            border = BorderStroke(1.dp, CleanBorderLight),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("portal_session_url_card")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Stripe Billing Portal Session Ready",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = CleanSuccess
                                    )
                                    Text(
                                        text = sandboxState.portalUrl ?: "",
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = CleanPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("Stripe Portal URL", sandboxState.portalUrl))
                                        Toast.makeText(context, "Portal URL copied", Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(imageVector = Icons.Default.ContentCopy, contentDescription = "Copy Portal URL", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. FitTrack Subscription Plan Tiers
        item {
            Text(
                text = "FITTRACK SANDBOX SUBSCRIPTION TIERS",
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                color = CleanTextMuted,
                letterSpacing = 0.6.sp
            )
        }

        items(FitTrackPlanTier.entries, key = { it.id }) { tier ->
            val isCurrent = sandboxState.activeSubscription?.planName == tier.displayName &&
                sandboxState.activeSubscription?.isActiveOrTrialing == true
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (isCurrent) CleanPrimaryContainer.copy(alpha = 0.45f) else CleanSurface,
                border = BorderStroke(1.dp, if (isCurrent) CleanPrimary else CleanBorderLight),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = tier.displayName,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = CleanTextPrimary
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = CleanPrimaryContainer
                            ) {
                                Text(
                                    text = tier.badge,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = CleanPrimary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = "$${String.format(Locale.US, "%.2f", tier.monthlyPriceUsd)}/mo • 14-day FitTrack sandbox trial",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = CleanPrimary
                        )
                        Text(
                            text = tier.description,
                            fontSize = 11.sp,
                            color = CleanTextSecondary
                        )
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Button(
                        onClick = { viewModel.activateFitTrackSubscription(tier) },
                        enabled = !sandboxState.isMutating && !isCurrent,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isCurrent) CleanSuccess else CleanPrimary,
                            contentColor = CleanOnPrimary
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("portal_plan_${tier.name}")
                    ) {
                        if (sandboxState.isMutating) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = CleanOnPrimary)
                        } else {
                            Text(
                                text = if (isCurrent) "Active" else "Subscribe",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PortalClientInfoTab(
    viewModel: GlobalMarketViewModel,
    profile: UserProfile,
    sandboxState: StripeSandboxState
) {
    var name by remember(profile.name) { mutableStateOf(profile.name) }
    var email by remember(profile.email) { mutableStateOf(profile.email) }
    var phone by remember(profile.phone) { mutableStateOf(profile.phone) }
    var org by remember(profile.organization) { mutableStateOf(profile.organization) }
    var country by remember(profile.country) { mutableStateOf(profile.country) }
    var currency by remember(profile.currency) { mutableStateOf(profile.currency) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CleanSurfaceVariant,
                border = BorderStroke(1.dp, CleanBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(imageVector = Icons.Default.Person, contentDescription = null, tint = CleanPrimary)
                    Column {
                        Text(
                            text = "Client Info & Stripe Customer Sync",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = CleanTextPrimary
                        )
                        Text(
                            text = "Persisted to Cloud Firestore & Stripe Customer ${sandboxState.customer?.id ?: "(pending sync)"}",
                            fontSize = 11.sp,
                            color = CleanTextSecondary
                        )
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Client Full Name") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("portal_client_name"),
                shape = RoundedCornerShape(14.dp),
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = CleanPrimary, unfocusedBorderColor = CleanBorder)
            )
        }
        item {
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text("Billing & Receipt Email") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("portal_client_email"),
                shape = RoundedCornerShape(14.dp),
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = CleanPrimary, unfocusedBorderColor = CleanBorder)
            )
        }
        item {
            OutlinedTextField(
                value = phone,
                onValueChange = { phone = it },
                label = { Text("Client Phone") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("portal_client_phone"),
                shape = RoundedCornerShape(14.dp),
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = CleanPrimary, unfocusedBorderColor = CleanBorder)
            )
        }
        item {
            OutlinedTextField(
                value = org,
                onValueChange = { org = it },
                label = { Text("Organization / Workspace") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("portal_client_org"),
                shape = RoundedCornerShape(14.dp),
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = CleanPrimary, unfocusedBorderColor = CleanBorder)
            )
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = country,
                    onValueChange = { country = it },
                    label = { Text("Country") },
                    modifier = Modifier
                        .weight(1.3f)
                        .testTag("portal_client_country"),
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = CleanPrimary, unfocusedBorderColor = CleanBorder)
                )
                OutlinedTextField(
                    value = currency,
                    onValueChange = { currency = it.uppercase().take(3) },
                    label = { Text("Currency") },
                    modifier = Modifier
                        .weight(0.7f)
                        .testTag("portal_client_currency"),
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = CleanPrimary, unfocusedBorderColor = CleanBorder)
                )
            }
        }
        item {
            Button(
                onClick = {
                    viewModel.updateClientInfoAndSync(
                        name = name,
                        email = email,
                        phone = phone,
                        organization = org,
                        country = country,
                        currency = currency
                    )
                },
                enabled = !sandboxState.isMutating,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = CleanPrimary, contentColor = CleanOnPrimary),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("portal_save_client_btn")
            ) {
                Icon(imageVector = Icons.Default.CloudDone, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Save Client Info to Firestore & Stripe", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun PortalInvoicesAndAuthTab(
    sandboxState: StripeSandboxState,
    profile: UserProfile,
    onSignOutRequested: (() -> Unit)?,
    context: Context
) {
    val firebaseUser = remember(profile.email) {
        try {
            Firebase.auth.currentUser
        } catch (_: Exception) {
            null
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CleanPrimaryContainer.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, CleanPrimary.copy(alpha = 0.3f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(imageVector = Icons.Default.VerifiedUser, contentDescription = null, tint = CleanPrimary)
                        Column {
                            Text(
                                text = "Authenticated Session",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = CleanTextPrimary
                            )
                            Text(
                                text = firebaseUser?.email ?: profile.email,
                                fontSize = 12.sp,
                                color = CleanTextSecondary
                            )
                        }
                    }
                    Text(
                        text = "UID: ${firebaseUser?.uid ?: "session_verified"} • Org: ${profile.orgId}",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = CleanTextMuted
                    )
                    if (onSignOutRequested != null) {
                        OutlinedButton(
                            onClick = onSignOutRequested,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, CleanDanger),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("portal_sign_out_btn")
                        ) {
                            Icon(imageVector = Icons.AutoMirrored.Filled.Logout, contentDescription = null, tint = CleanDanger, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Sign Out", color = CleanDanger, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "STRIPE INVOICE HISTORY (${sandboxState.invoices.size})",
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                color = CleanTextMuted,
                letterSpacing = 0.6.sp
            )
        }

        if (sandboxState.invoices.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = CleanSurfaceVariant,
                    border = BorderStroke(1.dp, CleanBorderLight),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(imageVector = Icons.Default.Receipt, contentDescription = null, tint = CleanTextMuted)
                        Text(
                            text = "No Stripe invoices in fittrack sandbox yet",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = CleanTextSecondary
                        )
                    }
                }
            }
        } else {
            items(sandboxState.invoices, key = { it.id }) { invoice ->
                PortalInvoiceRow(invoice = invoice, context = context)
            }
        }
    }
}

@Composable
private fun PortalInvoiceRow(
    invoice: StripeInvoiceRecord,
    context: Context
) {
    val dateStr = remember(invoice.createdEpochMs) {
        SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(invoice.createdEpochMs))
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = CleanSurfaceVariant,
        border = BorderStroke(1.dp, CleanBorderLight),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${invoice.number} • ${CurrencyFormatter.DEFAULT.format(invoice.amountMajor, invoice.currencyCode)}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = CleanTextPrimary
                )
                Text(
                    text = "${invoice.status} • $dateStr",
                    fontSize = 11.sp,
                    color = CleanTextSecondary
                )
            }
            if (!invoice.hostedInvoiceUrl.isNullOrBlank()) {
                IconButton(
                    onClick = {
                        com.example.openUrlInBrowser(context, invoice.hostedInvoiceUrl)
                    },
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(imageVector = Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "View Invoice", tint = CleanPrimary)
                }
            }
        }
    }
}
