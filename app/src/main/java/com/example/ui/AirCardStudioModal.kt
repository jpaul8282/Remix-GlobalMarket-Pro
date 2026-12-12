package com.example.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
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
import com.example.data.AirCardSkinEngine
import com.example.data.StripeFitTrackModus
import com.example.data.StripeHostCheckStatus
import com.example.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AirCardStudioModal(
    viewModel: GlobalMarketViewModel,
    initialTab: Int = 0,
    onDismiss: () -> Unit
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
                .fillMaxHeight(0.93f)
                .testTag("aircard_studio_modal"),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = CleanSurface),
            border = BorderStroke(1.5.dp, CleanBorder),
            elevation = CardDefaults.cardElevation(defaultElevation = 12.dp)
        ) {
            AirCardStudioContent(
                viewModel = viewModel,
                initialTab = initialTab,
                onDismiss = onDismiss
            )
        }
    }
}

@Composable
fun AirCardStudioContent(
    viewModel: GlobalMarketViewModel,
    initialTab: Int = 0,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val savedProfiles by viewModel.airCardProfiles.collectAsStateWithLifecycle()
    val selectedProfileId by viewModel.selectedAirCardProfileId.collectAsStateWithLifecycle()
    val hostReport by viewModel.stripeHostReport.collectAsStateWithLifecycle()

    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab) } // 0: AirCard Studio, 1: Repair StripeHost
    val activeProfile = remember(savedProfiles, selectedProfileId) {
        savedProfiles.firstOrNull { it.id == selectedProfileId } ?: savedProfiles.first()
    }

    var cardholderName by remember(activeProfile.id) { mutableStateOf(activeProfile.cardholderName) }
    var issuerName by remember(activeProfile.id) { mutableStateOf(activeProfile.issuerName) }
    var last4 by remember(activeProfile.id) { mutableStateOf(activeProfile.last4) }
    var selectedPresetId by remember(activeProfile.id) { mutableStateOf(activeProfile.presetId) }
    var holoIntensity by remember(activeProfile.id) { mutableFloatStateOf(activeProfile.holoIntensity) }
    var customArtworkBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var isExporting by remember { mutableStateOf(false) }

    val selectedPreset = remember(selectedPresetId) {
        AirCardSkinEngine.presets.firstOrNull { it.id == selectedPresetId }
            ?: AirCardSkinEngine.presets.first()
    }

    // Zero-permission Google Play compliant Photo Picker
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
                withContext(Dispatchers.Main) {
                    if (decoded != null) {
                        customArtworkBitmap = decoded
                        statusBanner = "Custom artwork cropped to 1536×969 ISO card frame."
                    } else {
                        statusBanner = "Could not decode selected image."
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.runStripeHostDiagnostics()
    }

    val previewBitmap = remember(
        selectedPreset,
        customArtworkBitmap,
        cardholderName,
        issuerName,
        last4,
        holoIntensity
    ) {
        AirCardSkinEngine.renderCardComposite(
            preset = selectedPreset,
            customArtwork = customArtworkBitmap,
            cardholderName = cardholderName,
            issuerName = issuerName,
            last4 = last4,
            holoIntensity = holoIntensity,
            targetWidth = AirCardSkinEngine.PREVIEW_WIDTH,
            targetHeight = AirCardSkinEngine.PREVIEW_HEIGHT
        )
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
                                contentDescription = "AirCard Studio",
                                tint = StripeIndigo,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "AirCard Studio & StripeHost",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = CleanTextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "1536×969 Holo Card Customizer • StripeHost Repair",
                                fontSize = 11.sp,
                                color = CleanTextSecondary
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("aircard_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close AirCard Studio",
                            tint = CleanTextPrimary
                        )
                    }
                }

                // Tabs
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        leadingIcon = {
                            Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("Card Skin Studio", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 42.dp)
                            .testTag("aircard_tab_studio")
                    )
                    FilterChip(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        leadingIcon = {
                            Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = {
                            val suffix = if (hostReport?.overallHealthy == true) " • OK" else " • Fix"
                            Text("Repair StripeHost$suffix", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 42.dp)
                            .testTag("aircard_tab_stripehost")
                    )
                }
            }
        }

        statusBanner?.let { banner ->
            Surface(
                color = CleanPrimaryContainer,
                border = BorderStroke(1.dp, CleanPrimary.copy(alpha = 0.3f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = banner,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = CleanOnPrimaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { statusBanner = null }) {
                        Text("OK", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        if (selectedTab == 0) {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Saved Card Switcher
                item {
                    Text(
                        text = "Saved Card Profiles",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = CleanTextSecondary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(savedProfiles, key = { it.id }) { prof ->
                            FilterChip(
                                selected = prof.id == selectedProfileId,
                                onClick = { viewModel.selectAirCardProfile(prof.id) },
                                label = {
                                    Text(
                                        text = "${prof.nickname} (••${prof.last4})",
                                        fontSize = 11.sp
                                    )
                                },
                                modifier = Modifier.testTag("aircard_profile_chip_${prof.id}")
                            )
                        }
                    }
                }

                // Live 1536x969 Proportions Card Preview
                item {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1536f / 969f)
                            .testTag("aircard_live_preview")
                    ) {
                        Image(
                            bitmap = previewBitmap.asImageBitmap(),
                            contentDescription = "AirCard Preview for $cardholderName",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                // Theme Presets + Photo Picker Row
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Skin Presets & Artwork",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = CleanTextSecondary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (customArtworkBitmap != null) {
                                TextButton(onClick = { customArtworkBitmap = null }) {
                                    Text("Clear Photo", fontSize = 12.sp)
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 40.dp)
                                    .testTag("aircard_pick_photo_button")
                            ) {
                                Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Choose Photo", fontSize = 12.sp)
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(AirCardSkinEngine.presets, key = { it.id }) { preset ->
                            FilterChip(
                                selected = selectedPresetId == preset.id,
                                onClick = {
                                    selectedPresetId = preset.id
                                    holoIntensity = preset.defaultHoloIntensity
                                },
                                label = { Text(preset.title, fontSize = 11.sp) },
                                modifier = Modifier.testTag("aircard_preset_${preset.id}")
                            )
                        }
                    }
                }

                // Holographic Foil Slider
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Holographic Foil Sheen",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CleanTextPrimary
                            )
                            Text(
                                text = "${(holoIntensity * 100).toInt()}%",
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = CleanPrimary
                            )
                        }
                        Slider(
                            value = holoIntensity,
                            onValueChange = { holoIntensity = it },
                            valueRange = 0f..0.65f,
                            modifier = Modifier.testTag("aircard_holo_slider")
                        )
                    }
                }

                // Embossed Cardholder Name, Issuer & Last-4
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = cardholderName,
                            onValueChange = { cardholderName = it.take(28) },
                            label = { Text("Embossed Cardholder Name") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("aircard_cardholder_input")
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedTextField(
                                value = issuerName,
                                onValueChange = { issuerName = it.take(22) },
                                label = { Text("Issuer Label") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1.4f)
                            )
                            OutlinedTextField(
                                value = last4,
                                onValueChange = { last4 = it.filter { ch -> ch.isDigit() }.take(4) },
                                label = { Text("Last 4") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(0.7f)
                            )
                        }
                    }
                }

                // Save & Export 1536x969 PNG
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                viewModel.saveAirCardProfileChanges(
                                    profileId = activeProfile.id,
                                    cardholderName = cardholderName,
                                    issuerName = issuerName,
                                    last4 = last4,
                                    presetId = selectedPresetId,
                                    holoIntensity = holoIntensity,
                                    hasCustomArtwork = customArtworkBitmap != null
                                )
                                statusBanner = "Saved AirCard profile (${activeProfile.nickname})."
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("aircard_save_profile_button")
                        ) {
                            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Save Profile", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }

                        Button(
                            enabled = !isExporting,
                            onClick = {
                                isExporting = true
                                scope.launch(Dispatchers.IO) {
                                    val fullRes = AirCardSkinEngine.renderCardComposite(
                                        preset = selectedPreset,
                                        customArtwork = customArtworkBitmap,
                                        cardholderName = cardholderName,
                                        issuerName = issuerName,
                                        last4 = last4,
                                        holoIntensity = holoIntensity,
                                        targetWidth = AirCardSkinEngine.EXPORT_WIDTH,
                                        targetHeight = AirCardSkinEngine.EXPORT_HEIGHT
                                    )
                                    val resultText = AirCardSkinEngine.exportPngToDeviceOrCache(context, fullRes)
                                    fullRes.recycle()
                                    withContext(Dispatchers.Main) {
                                        isExporting = false
                                        statusBanner = resultText
                                    }
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = StripeIndigo,
                                contentColor = StripeOnIndigo
                            ),
                            modifier = Modifier
                                .weight(1.2f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("aircard_export_png_button")
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isExporting) "Rendering..." else "Export 1536×969 PNG",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = CleanSurfaceVariant,
                        border = BorderStroke(1.dp, CleanBorderSubtle)
                    ) {
                        Text(
                            text = "Ported from AirCard-Windows card rendering & holographic emboss engine. Windows desktop iTunes DLLs (AirTrafficHost.dll) and iPhone USB flashing are excluded on Android.",
                            fontSize = 11.sp,
                            color = CleanTextSecondary,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        } else {
            // Tab 1: StripeHost Diagnostics & Repair
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    val isHealthy = hostReport?.overallHealthy == true
                    val isChecking = hostReport?.isChecking == true
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (isHealthy) CleanTertiaryContainer else CleanOrangeContainer,
                        border = BorderStroke(1.dp, if (isHealthy) CleanTertiary.copy(alpha = 0.4f) else CleanOrange.copy(alpha = 0.4f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = if (isHealthy) Icons.Default.CheckCircle else Icons.Default.WarningAmber,
                                    contentDescription = null,
                                    tint = if (isHealthy) CleanTertiary else CleanOrange
                                )
                                Text(
                                    text = when {
                                        isChecking -> "Probing StripeHost..."
                                        isHealthy -> "StripeHost Verified & Healthy"
                                        else -> "StripeHost Repair Recommended"
                                    },
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = CleanTextPrimary
                                )
                            }
                            Text(
                                text = hostReport?.summaryMessage ?: "Tap Run Diagnostics or Repair StripeHost to test api.stripe.com routing.",
                                fontSize = 12.sp,
                                color = CleanTextSecondary
                            )
                            hostReport?.let { rep ->
                                Text(
                                    text = "Publishable: ${rep.publishableMode} • Secret: ${rep.secretMode}" +
                                        (rep.latencyMs?.let { " • Latency: ${it}ms" } ?: ""),
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = CleanTextPrimary
                                )
                            }
                        }
                    }
                }

                hostReport?.let { rep ->
                    items(rep.checks, key = { it.id }) { item ->
                        val badgeColor = when (item.status) {
                            StripeHostCheckStatus.PASS -> CleanTertiary
                            StripeHostCheckStatus.REPAIRED -> CleanPrimary
                            StripeHostCheckStatus.WARN -> CleanOrange
                            StripeHostCheckStatus.FAIL -> CleanDanger
                        }
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = CleanSurfaceVariant,
                            border = BorderStroke(1.dp, CleanBorderSubtle),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = item.title,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = CleanTextPrimary
                                    )
                                    Text(
                                        text = item.detail,
                                        fontSize = 11.sp,
                                        color = CleanTextSecondary
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = badgeColor.copy(alpha = 0.14f)
                                ) {
                                    Text(
                                        text = item.status.label,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = badgeColor,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (rep.repairActionsApplied.isNotEmpty()) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = CleanPrimaryContainer.copy(alpha = 0.65f),
                                border = BorderStroke(1.dp, CleanPrimary.copy(alpha = 0.3f))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "Repairs Applied",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = CleanPrimary
                                    )
                                    rep.repairActionsApplied.forEach { act ->
                                        Text(
                                            text = "• $act",
                                            fontSize = 11.sp,
                                            color = CleanOnPrimaryContainer
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val isLiveModus = hostReport?.fitTrackModus == StripeFitTrackModus.LIVE
                            OutlinedButton(
                                onClick = { viewModel.switchStripeFitTrackModus(liveMode = false, context = context) },
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, if (!isLiveModus) StripeIndigo else CleanBorder),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("aircard_switch_fittrack_sandbox_btn")
                            ) {
                                Text("FitTrack Sandbox", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            Button(
                                onClick = { viewModel.switchStripeFitTrackModus(liveMode = true, context = context) },
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isLiveModus) CleanSuccess else StripeIndigo,
                                    contentColor = StripeOnIndigo
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("aircard_switch_fittrack_live_btn")
                            ) {
                                Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Switch to Live", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { viewModel.runStripeHostDiagnostics() },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("diagnose_stripehost_button")
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Diagnose", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }

                            Button(
                                onClick = { viewModel.repairStripeHost(context) },
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = StripeIndigo,
                                    contentColor = StripeOnIndigo
                                ),
                                modifier = Modifier
                                    .weight(1.3f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("repair_stripehost_button")
                            ) {
                                Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Repair StripeHost", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}
