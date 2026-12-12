package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Input
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddShoppingCart
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CurrencyExchange
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.FlipCameraAndroid
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.NoPhotography
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.InventoryProductEntity
import com.example.data.ProductSkuQrResolver
import com.example.data.ResolvedSkuScan
import com.example.ui.theme.CleanBackground
import com.example.ui.theme.CleanBorder
import com.example.ui.theme.CleanBorderSubtle
import com.example.ui.theme.CleanDanger
import com.example.ui.theme.CleanOnPrimary
import com.example.ui.theme.CleanOrange
import com.example.ui.theme.CleanOrangeContainer
import com.example.ui.theme.CleanOrangeText
import com.example.ui.theme.CleanPrimary
import com.example.ui.theme.CleanPrimaryContainer
import com.example.ui.theme.CleanSecondary
import com.example.ui.theme.CleanSuccess
import com.example.ui.theme.CleanSuccessContainer
import com.example.ui.theme.CleanSurface
import com.example.ui.theme.CleanSurfaceVariant
import com.example.ui.theme.CleanTertiary
import com.example.ui.theme.CleanTertiaryContainer
import com.example.ui.theme.CleanTextMuted
import com.example.ui.theme.CleanTextPrimary
import com.example.ui.theme.CleanTextSecondary
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.round

// -------------------------------------------------------------
// DATA MODEL FOR SCANNED BARCODE / QR CODE
// -------------------------------------------------------------
data class ScannedBarcodeItem(
    val rawValue: String,
    val formatName: String,
    val title: String,
    val amountUsd: Double,
    val currencyCode: String,
    val customerOrRecipient: String,
    val country: String,
    val isPayout: Boolean = false
)

enum class ScannerEntryMode {
    SKU_TERMINAL,
    TRANSACTION,
    PAYOUT
}

// -------------------------------------------------------------
// PRESETS FOR INSTANT VERIFICATION & TESTING
// -------------------------------------------------------------
val SAMPLE_BARCODE_PRESETS = listOf(
    ScannedBarcodeItem(
        rawValue = "glaba://sku/POS-DOCK-101",
        formatName = "QR Code",
        title = "Glaba Terminal Stand & Charging Dock (POS-DOCK-101)",
        amountUsd = 49.00,
        currencyCode = "USD",
        customerOrRecipient = "POS Terminal Sale",
        country = "United States",
        isPayout = false
    ),
    ScannedBarcodeItem(
        rawValue = "SKU:POS-NFC-202?qty=2",
        formatName = "QR Code",
        title = "Multi-Currency Contactless NFC Reader (x2)",
        amountUsd = 89.50,
        currencyCode = "USD",
        customerOrRecipient = "POS Terminal Sale",
        country = "United States",
        isPayout = false
    ),
    ScannedBarcodeItem(
        rawValue = "https://glaba.pro/sku/POS-PRN-303",
        formatName = "QR Code",
        title = "High-Speed Thermal Receipt Printer (POS-PRN-303)",
        amountUsd = 129.00,
        currencyCode = "USD",
        customerOrRecipient = "POS Terminal Sale",
        country = "United States",
        isPayout = false
    ),
    ScannedBarcodeItem(
        rawValue = "https://glaba.pro/pay?m=org_6RsNhnGbSQ3s7rFPAoYfQjA&c=EUR&code=GLOBAL15",
        formatName = "QR Code",
        title = "Glaba Pro Storefront (EUR • GLOBAL15 -15%)",
        amountUsd = 42.49,
        currencyCode = "EUR",
        customerOrRecipient = "Elena Rostova",
        country = "Germany",
        isPayout = false
    ),
    ScannedBarcodeItem(
        rawValue = "012345678905",
        formatName = "UPC-A",
        title = "Glaba Pro POS Terminal Terminal-X",
        amountUsd = 249.00,
        currencyCode = "EUR",
        customerOrRecipient = "Retail Merchant Solutions",
        country = "France",
        isPayout = false
    ),
    ScannedBarcodeItem(
        rawValue = "SKU-GLB-PRO-99",
        formatName = "Code 128",
        title = "Enterprise Global SaaS Annual Plan",
        amountUsd = 199.99,
        currencyCode = "USD",
        customerOrRecipient = "Acme Corp International",
        country = "United States",
        isPayout = false
    ),
    ScannedBarcodeItem(
        rawValue = "PAYOUT-EUR-850",
        formatName = "QR Code",
        title = "European Merchant Settlement Batch #850",
        amountUsd = 925.00,
        currencyCode = "EUR",
        customerOrRecipient = "Elena Rostova",
        country = "Germany",
        isPayout = true
    ),
    ScannedBarcodeItem(
        rawValue = "PAYOUT-JPY-38800",
        formatName = "QR Code",
        title = "Asia-Pacific Regional Settlement #38800",
        amountUsd = 250.00,
        currencyCode = "JPY",
        customerOrRecipient = "Kenji Takahashi",
        country = "Japan",
        isPayout = true
    ),
    ScannedBarcodeItem(
        rawValue = "5901234123457",
        formatName = "EAN-13",
        title = "Global Multi-Currency NFC Reader",
        amountUsd = 89.50,
        currencyCode = "GBP",
        customerOrRecipient = "FinTech Devices Ltd",
        country = "United Kingdom",
        isPayout = false
    )
)

// -------------------------------------------------------------
// SMART BARCODE PARSER (COMPATIBLE WITH EXISTING TESTS)
// -------------------------------------------------------------
fun parseBarcodeToItem(
    barcodeText: String,
    format: Int,
    forcedMode: ScannerEntryMode? = null
): ScannedBarcodeItem {
    val clean = barcodeText.trim()
    val formatLabel = ProductSkuQrResolver.formatNameFor(format)

    val matched = SAMPLE_BARCODE_PRESETS.find { it.rawValue.equals(clean, ignoreCase = true) }
    if (matched != null) {
        return if (forcedMode != null) {
            matched.copy(isPayout = forcedMode == ScannerEntryMode.PAYOUT)
        } else {
            matched
        }
    }

    if (com.example.util.GlabaLinkRouter.isGlabaUrl(clean)) {
        val normalizedGlaba = com.example.util.GlabaLinkRouter.toSafeAppDeepLink(clean)
        val uri = try { Uri.parse(normalizedGlaba) } catch (_: Exception) { null }
        val currencyParam = uri?.getQueryParameter("c")?.uppercase() ?: if (clean.contains("EUR", ignoreCase = true)) "EUR" else "USD"
        val promoCode = uri?.getQueryParameter("code")?.uppercase() ?: if (clean.contains("GLOBAL15", ignoreCase = true)) "GLOBAL15" else "PROMO"
        val merchant = uri?.getQueryParameter("m") ?: "org_6RsNhnGbSQ3s7rFPAoYfQjA"
        val isPayout = clean.contains("payout", ignoreCase = true) || forcedMode == ScannerEntryMode.PAYOUT

        val discountPercent = when (promoCode) {
            "GLOBAL15" -> 15
            "PARTNER25" -> 25
            "SUMMER2026" -> 20
            else -> 10
        }
        val baseUsd = 49.99
        val discountedUsd = (baseUsd * (1.0 - discountPercent / 100.0)).coerceAtLeast(5.0)

        val countryName = when (currencyParam) {
            "EUR" -> "Germany"
            "GBP" -> "United Kingdom"
            "JPY" -> "Japan"
            "CNY" -> "China"
            else -> "United States"
        }

        return ScannedBarcodeItem(
            rawValue = clean,
            formatName = "Glaba QR Link",
            title = "Glaba Storefront ($currencyParam • $promoCode)",
            amountUsd = round(discountedUsd * 100.0) / 100.0,
            currencyCode = currencyParam,
            customerOrRecipient = if (isPayout) "Payout to Merchant $merchant" else "Elena Rostova ($merchant)",
            country = countryName,
            isPayout = isPayout
        )
    }

    val isPayoutDetected = clean.startsWith("PAYOUT", ignoreCase = true) ||
        clean.contains("payout", ignoreCase = true) ||
        clean.contains("disburse", ignoreCase = true) ||
        forcedMode == ScannerEntryMode.PAYOUT

    val detectedCurrency = when {
        clean.contains("EUR", ignoreCase = true) -> "EUR"
        clean.contains("GBP", ignoreCase = true) -> "GBP"
        clean.contains("JPY", ignoreCase = true) -> "JPY"
        clean.contains("CNY", ignoreCase = true) -> "CNY"
        else -> "USD"
    }

    val country = when (detectedCurrency) {
        "EUR" -> "Germany"
        "GBP" -> "United Kingdom"
        "JPY" -> "Japan"
        "CNY" -> "China"
        else -> "United States"
    }

    val amountRegex = Regex("(?:amount|price|payout|usd)?[:=]?\\s*\\$?([0-9]+(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
    val match = amountRegex.find(clean)
    val extractedAmount = match?.groupValues?.getOrNull(1)?.toDoubleOrNull()

    val finalAmount = if (extractedAmount != null && extractedAmount > 0.0) {
        extractedAmount
    } else {
        val hash = abs(clean.hashCode())
        val base = 15.0 + (hash % 185)
        val cents = (hash % 100) / 100.0
        round((base + cents) * 100) / 100.0
    }

    val title = if (isPayoutDetected) {
        "Merchant Payout (${clean.take(14)})"
    } else {
        "Scanned Product SKU (${clean.take(14)})"
    }

    val customerName = if (isPayoutDetected) {
        "Merchant Settlement #$clean"
    } else {
        "Customer ($country)"
    }

    return ScannedBarcodeItem(
        rawValue = clean,
        formatName = formatLabel,
        title = title,
        amountUsd = finalAmount,
        currencyCode = detectedCurrency,
        customerOrRecipient = customerName,
        country = country,
        isPayout = isPayoutDetected
    )
}

private tailrec fun Context.resolveScannerHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.resolveScannerHostActivity()
    else -> null
}

// -------------------------------------------------------------
// PLAY STORE READY CAMERAX + ML KIT QR/BARCODE VIEWFINDER
// -------------------------------------------------------------
@androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
@Composable
fun CameraBarcodeScannerView(
    onBarcodeDetected: (ScannedBarcodeItem) -> Unit,
    currentMode: ScannerEntryMode,
    modifier: Modifier = Modifier,
    onRawCodeDetected: ((rawValue: String, format: Int) -> Unit)? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = remember(context) { context.resolveScannerHostActivity() }

    val hasCameraHardware = remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    }

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    var permissionDeniedPermanently by remember { mutableStateOf(false) }
    var cameraInitError by remember { mutableStateOf<String?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        if (!granted && activity != null) {
            permissionDeniedPermanently = !ActivityCompat.shouldShowRequestPermissionRationale(
                activity,
                Manifest.permission.CAMERA
            )
        } else {
            permissionDeniedPermanently = false
        }
    }

    var isTorchEnabled by remember { mutableStateOf(false) }
    var hasTorchUnit by remember { mutableStateOf(false) }
    var lensFacing by remember { mutableIntStateOf(CameraSelector.LENS_FACING_BACK) }
    var cameraControlInstance by remember { mutableStateOf<Camera?>(null) }
    var lastScannedTimestamp by remember { mutableLongStateOf(0L) }
    var lastScannedValue by remember { mutableStateOf("") }

    val latestOnBarcodeDetected by rememberUpdatedState(onBarcodeDetected)
    val latestOnRawCodeDetected by rememberUpdatedState(onRawCodeDetected)
    val latestMode by rememberUpdatedState(currentMode)

    val previewView = remember(context) {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    // Properly bind, switch lenses, and release CameraX + ML Kit + Executor resources
    DisposableEffect(hasCameraPermission, hasCameraHardware, lensFacing, lifecycleOwner) {
        if (!hasCameraPermission || !hasCameraHardware) {
            onDispose { }
        } else {
            cameraInitError = null
            val cameraExecutor = Executors.newSingleThreadExecutor()
            val barcodeOptions = BarcodeScannerOptions.Builder()
                .setBarcodeFormats(
                    Barcode.FORMAT_QR_CODE,
                    Barcode.FORMAT_DATA_MATRIX,
                    Barcode.FORMAT_CODE_128,
                    Barcode.FORMAT_CODE_39,
                    Barcode.FORMAT_EAN_13,
                    Barcode.FORMAT_EAN_8,
                    Barcode.FORMAT_UPC_A,
                    Barcode.FORMAT_UPC_E
                )
                .build()
            val scanner: BarcodeScanner = BarcodeScanning.getClient(barcodeOptions)
            val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
            var boundProvider: ProcessCameraProvider? = null
            var isDisposed = false

            val listenerRunnable = Runnable {
                if (isDisposed) return@Runnable
                try {
                    val cameraProvider = cameraProviderFuture.get()
                    boundProvider = cameraProvider

                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }

                    val imageAnalysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()

                    imageAnalysis.setAnalyzer(cameraExecutor) { imageProxy ->
                        val mediaImage = imageProxy.image
                        if (mediaImage != null && !isDisposed) {
                            val inputImage = InputImage.fromMediaImage(
                                mediaImage,
                                imageProxy.imageInfo.rotationDegrees
                            )
                            scanner.process(inputImage)
                                .addOnSuccessListener { barcodes ->
                                    val firstBarcode = barcodes.firstOrNull { !it.rawValue.isNullOrBlank() }
                                    if (firstBarcode != null) {
                                        val raw = firstBarcode.rawValue ?: ""
                                        val now = System.currentTimeMillis()
                                        val cooldownElapsed = now - lastScannedTimestamp > 1400L || !raw.equals(lastScannedValue, ignoreCase = false)
                                        if (cooldownElapsed && now - lastScannedTimestamp > 700L) {
                                            lastScannedTimestamp = now
                                            lastScannedValue = raw
                                            latestOnRawCodeDetected?.invoke(raw, firstBarcode.format)
                                            val parsed = parseBarcodeToItem(
                                                barcodeText = raw,
                                                format = firstBarcode.format,
                                                forcedMode = latestMode
                                            )
                                            latestOnBarcodeDetected(parsed)
                                        }
                                    }
                                }
                                .addOnFailureListener {
                                    // Frame dropped gracefully
                                }
                                .addOnCompleteListener {
                                    imageProxy.close()
                                }
                        } else {
                            imageProxy.close()
                        }
                    }

                    val requestedSelector = CameraSelector.Builder()
                        .requireLensFacing(lensFacing)
                        .build()
                    val finalSelector = when {
                        cameraProvider.hasCamera(requestedSelector) -> requestedSelector
                        cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
                        cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
                        else -> null
                    }

                    if (finalSelector == null) {
                        cameraInitError = "No active camera sensor found on this device."
                        return@Runnable
                    }

                    cameraProvider.unbindAll()
                    val cam = cameraProvider.bindToLifecycle(
                        lifecycleOwner,
                        finalSelector,
                        preview,
                        imageAnalysis
                    )
                    cameraControlInstance = cam
                    hasTorchUnit = cam.cameraInfo.hasFlashUnit()
                    if (!hasTorchUnit) {
                        isTorchEnabled = false
                    }
                } catch (e: Exception) {
                    cameraInitError = e.localizedMessage ?: "Unable to start camera preview."
                }
            }

            cameraProviderFuture.addListener(listenerRunnable, ContextCompat.getMainExecutor(context))

            onDispose {
                isDisposed = true
                try {
                    boundProvider?.unbindAll()
                } catch (_: Exception) {
                }
                cameraControlInstance = null
                try {
                    scanner.close()
                } catch (_: Exception) {
                }
                cameraExecutor.shutdown()
            }
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "laser_sweep")
    val laserOffsetFraction by infiniteTransition.animateFloat(
        initialValue = 0.15f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "laser_offset"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(350.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(Color(0xFF0F172A))
            .testTag("camerax_scanner_container")
    ) {
        when {
            !hasCameraHardware || cameraInitError != null -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(CleanPrimary.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.NoPhotography,
                            contentDescription = null,
                            tint = CleanPrimary,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = if (!hasCameraHardware) "Camera Not Available on Device" else "Camera Preview Unavailable",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = cameraInitError
                            ?: "This device does not report a camera sensor. Enter a product SKU below or tap a sample QR code to add items to the sales terminal.",
                        fontSize = 12.sp,
                        color = Color.White.copy(alpha = 0.78f),
                        textAlign = TextAlign.Center
                    )
                }
            }

            hasCameraPermission -> {
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier.fillMaxSize()
                )

                // Scanning Reticle & Scrim
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.30f)),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.78f)
                            .height(210.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(Color.Transparent)
                            .border(
                                BorderStroke(2.dp, Brush.linearGradient(listOf(Color(0xFF38BDF8), Color(0xFF0284C7)))),
                                RoundedCornerShape(22.dp)
                            )
                    ) {
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .align(Alignment.TopStart)
                                .border(BorderStroke(3.dp, Color(0xFF38BDF8)), RoundedCornerShape(topStart = 20.dp))
                        )
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .align(Alignment.TopEnd)
                                .border(BorderStroke(3.dp, Color(0xFF38BDF8)), RoundedCornerShape(topEnd = 20.dp))
                        )
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .align(Alignment.BottomStart)
                                .border(BorderStroke(3.dp, Color(0xFF38BDF8)), RoundedCornerShape(bottomStart = 20.dp))
                        )
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .align(Alignment.BottomEnd)
                                .border(BorderStroke(3.dp, Color(0xFF38BDF8)), RoundedCornerShape(bottomEnd = 20.dp))
                        )

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(laserOffsetFraction)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                                    .align(Alignment.BottomCenter)
                                    .background(
                                        Brush.horizontalGradient(
                                            colors = listOf(
                                                Color.Transparent,
                                                Color(0xFF38BDF8),
                                                Color(0xFF0284C7),
                                                Color(0xFF38BDF8),
                                                Color.Transparent
                                            )
                                        )
                                    )
                            )
                        }
                    }
                }

                // Top Status Bar in Camera View
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color.Black.copy(alpha = 0.68f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF22C55E))
                            )
                            Text(
                                text = "On-Device ML Kit QR",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (hasTorchUnit) {
                            IconButton(
                                onClick = {
                                    isTorchEnabled = !isTorchEnabled
                                    cameraControlInstance?.cameraControl?.enableTorch(isTorchEnabled)
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(if (isTorchEnabled) Color(0xFFF59E0B) else Color.Black.copy(alpha = 0.65f))
                                    .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)), CircleShape)
                                    .testTag("scanner_torch_button")
                            ) {
                                Icon(
                                    imageVector = if (isTorchEnabled) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff,
                                    contentDescription = "Toggle Flashlight",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        IconButton(
                            onClick = {
                                lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                                    CameraSelector.LENS_FACING_FRONT
                                } else {
                                    CameraSelector.LENS_FACING_BACK
                                }
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.65f))
                                .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)), CircleShape)
                                .testTag("scanner_flip_camera_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.FlipCameraAndroid,
                                contentDescription = "Switch Camera Lens",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Bottom Subtitle Instruction Overlay
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color.Black.copy(alpha = 0.72f)
                    ) {
                        Text(
                            text = when (currentMode) {
                                ScannerEntryMode.SKU_TERMINAL -> "Point camera at a product SKU QR code or barcode"
                                ScannerEntryMode.TRANSACTION -> "Center product QR code or UPC/EAN in frame"
                                ScannerEntryMode.PAYOUT -> "Scan settlement QR code or payout slip"
                            },
                            fontSize = 11.sp,
                            color = Color.White.copy(alpha = 0.92f),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            else -> {
                // Play Store Compliant Camera Permission & Privacy Rationale View
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(CleanPrimary.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.PhotoCamera,
                            contentDescription = null,
                            tint = CleanPrimary,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Camera Permission Needed",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Camera access is used only to scan product SKU QR codes and payment barcodes on-device via Google ML Kit. No photos or video are stored or uploaded.",
                        fontSize = 12.sp,
                        color = Color.White.copy(alpha = 0.78f),
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    if (permissionDeniedPermanently) {
                        Button(
                            onClick = {
                                val settingsIntent = Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null)
                                )
                                context.startActivity(settingsIntent)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = CleanPrimary),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("open_camera_settings_button")
                        ) {
                            Icon(imageVector = Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Open App Settings", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Button(
                            onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                            colors = ButtonDefaults.buttonColors(containerColor = CleanPrimary),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("grant_camera_permission_button")
                        ) {
                            Icon(imageVector = Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Enable Camera Scanner", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

// -------------------------------------------------------------
// MAIN BARCODE & QR SKU SCANNER MODAL DIALOG
// -------------------------------------------------------------
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BarcodeScannerModal(
    viewModel: GlobalMarketViewModel,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val savedProducts by viewModel.scannedProducts.collectAsStateWithLifecycle()
    val inventoryProducts by viewModel.inventoryProducts.collectAsStateWithLifecycle()
    val terminalCartItems by viewModel.terminalCartItems.collectAsStateWithLifecycle()
    val targetConverterCurrency by viewModel.converterTargetCurrency.collectAsStateWithLifecycle()
    val launchToSkuMode by viewModel.scannerLaunchToSkuMode.collectAsStateWithLifecycle()

    var modalTab by remember { mutableIntStateOf(0) } // 0 = QR/Barcode Scanner, 1 = Inventory SKUs & Room Scans
    var searchQuery by remember { mutableStateOf("") }
    var manualSkuInput by remember { mutableStateOf("") }
    var entryMode by remember(launchToSkuMode) {
        mutableStateOf(if (launchToSkuMode) ScannerEntryMode.SKU_TERMINAL else ScannerEntryMode.TRANSACTION)
    }
    var autoAddSkuToTerminal by remember { mutableStateOf(false) }
    var scannedItem by remember { mutableStateOf<ScannedBarcodeItem?>(null) }
    var resolvedSku by remember { mutableStateOf<ResolvedSkuScan?>(null) }
    var pendingSkuQuantity by remember { mutableIntStateOf(1) }
    var customAmountText by remember { mutableStateOf("") }
    var customSkuName by remember { mutableStateOf("") }
    var showSuccessBanner by remember { mutableStateOf(false) }
    var successMessage by remember { mutableStateOf("") }
    var previewQrProduct by remember { mutableStateOf<InventoryProductEntity?>(null) }

    fun handleIncomingPayload(raw: String, format: Int) {
        val resolved = viewModel.resolveScannedQrOrBarcode(
            rawPayload = raw,
            format = format,
            forcedPayout = if (entryMode == ScannerEntryMode.PAYOUT) true else null
        )
        resolvedSku = resolved
        pendingSkuQuantity = resolved.quantity
        customSkuName = resolved.productName
        customAmountText = String.format(Locale.US, "%.2f", resolved.unitPriceUsd)

        val item = parseBarcodeToItem(
            barcodeText = raw,
            format = format,
            forcedMode = entryMode
        ).copy(
            title = resolved.productName,
            amountUsd = resolved.unitPriceUsd,
            currencyCode = resolved.currencyCode
        )
        scannedItem = item

        if (entryMode == ScannerEntryMode.SKU_TERMINAL && autoAddSkuToTerminal) {
            viewModel.addResolvedSkuToTerminal(resolved, resolved.quantity)
            successMessage = "Added ${resolved.sku} x${resolved.quantity} ($${String.format(Locale.US, "%.2f", resolved.unitPriceUsd)}) to Sales Terminal"
            showSuccessBanner = true
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            modifier = modifier
                .fillMaxSize()
                .testTag("barcode_scanner_modal"),
            containerColor = CleanBackground,
            topBar = {
                Surface(
                    color = CleanSurface,
                    border = BorderStroke(1.dp, CleanBorderSubtle)
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(CleanPrimaryContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.QrCodeScanner,
                                        contentDescription = null,
                                        tint = CleanPrimary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Column {
                                    Text(
                                        text = "QR SKU & Barcode Scanner",
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = CleanTextPrimary
                                    )
                                    Text(
                                        text = "CameraX • On-Device ML Kit • Sales Terminal",
                                        fontSize = 11.sp,
                                        color = CleanTextSecondary
                                    )
                                }
                            }

                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(CleanSurfaceVariant)
                                    .testTag("barcode_scanner_close_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close Scanner",
                                    tint = CleanTextPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        // Top Segmented Tab Switcher
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(CleanSurfaceVariant)
                                .border(BorderStroke(1.dp, CleanBorder), RoundedCornerShape(14.dp))
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Surface(
                                onClick = { modalTab = 0 },
                                shape = RoundedCornerShape(11.dp),
                                color = if (modalTab == 0) CleanSurface else Color.Transparent,
                                border = if (modalTab == 0) BorderStroke(1.dp, CleanBorder) else null,
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("scanner_tab_camera")
                            ) {
                                Row(
                                    modifier = Modifier.padding(vertical = 8.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.QrCodeScanner,
                                        contentDescription = null,
                                        tint = if (modalTab == 0) CleanPrimary else CleanTextSecondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "QR Scanner",
                                        fontSize = 12.sp,
                                        fontWeight = if (modalTab == 0) FontWeight.Bold else FontWeight.Medium,
                                        color = if (modalTab == 0) CleanTextPrimary else CleanTextSecondary
                                    )
                                }
                            }

                            Surface(
                                onClick = { modalTab = 1 },
                                shape = RoundedCornerShape(11.dp),
                                color = if (modalTab == 1) CleanSurface else Color.Transparent,
                                border = if (modalTab == 1) BorderStroke(1.dp, CleanBorder) else null,
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("scanner_tab_catalog")
                            ) {
                                Row(
                                    modifier = Modifier.padding(vertical = 8.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Inventory2,
                                        contentDescription = null,
                                        tint = if (modalTab == 1) CleanPrimary else CleanTextSecondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "SKUs (${inventoryProducts.size})",
                                        fontSize = 12.sp,
                                        fontWeight = if (modalTab == 1) FontWeight.Bold else FontWeight.Medium,
                                        color = if (modalTab == 1) CleanTextPrimary else CleanTextSecondary
                                    )
                                }
                            }
                        }

                        // Scanner Mode Switcher
                        if (modalTab == 0) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(CleanSurfaceVariant.copy(alpha = 0.6f))
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Surface(
                                    onClick = {
                                        entryMode = ScannerEntryMode.SKU_TERMINAL
                                        scannedItem = scannedItem?.copy(isPayout = false)
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (entryMode == ScannerEntryMode.SKU_TERMINAL) CleanPrimary else Color.Transparent,
                                    modifier = Modifier
                                        .weight(1.1f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("scanner_mode_sku")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.AddShoppingCart,
                                            contentDescription = null,
                                            tint = if (entryMode == ScannerEntryMode.SKU_TERMINAL) CleanOnPrimary else CleanTextSecondary,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "SKU Terminal",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            color = if (entryMode == ScannerEntryMode.SKU_TERMINAL) CleanOnPrimary else CleanTextSecondary
                                        )
                                    }
                                }

                                Surface(
                                    onClick = {
                                        entryMode = ScannerEntryMode.TRANSACTION
                                        scannedItem = scannedItem?.copy(isPayout = false)
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (entryMode == ScannerEntryMode.TRANSACTION) CleanSecondary else Color.Transparent,
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("scanner_mode_tx")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ShoppingCart,
                                            contentDescription = null,
                                            tint = if (entryMode == ScannerEntryMode.TRANSACTION) Color.White else CleanTextSecondary,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "Sale Ledger",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            color = if (entryMode == ScannerEntryMode.TRANSACTION) Color.White else CleanTextSecondary
                                        )
                                    }
                                }

                                Surface(
                                    onClick = {
                                        entryMode = ScannerEntryMode.PAYOUT
                                        scannedItem = scannedItem?.copy(isPayout = true)
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (entryMode == ScannerEntryMode.PAYOUT) CleanOrange else Color.Transparent,
                                    modifier = Modifier
                                        .weight(0.9f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("scanner_mode_payout")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.AccountBalance,
                                            contentDescription = null,
                                            tint = if (entryMode == ScannerEntryMode.PAYOUT) Color.White else CleanTextSecondary,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "Payout",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            color = if (entryMode == ScannerEntryMode.PAYOUT) Color.White else CleanTextSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            bottomBar = {
                if (terminalCartItems.isNotEmpty()) {
                    val cartCount = terminalCartItems.sumOf { it.quantity }
                    val cartTotal = terminalCartItems.sumOf { it.lineSubtotalUsd }
                    Surface(
                        color = CleanSurface,
                        border = BorderStroke(1.dp, CleanBorder),
                        shadowElevation = 6.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("scanner_terminal_cart_bar")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Sales Terminal Cart: $cartCount item(s)",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = CleanTextPrimary
                                )
                                Text(
                                    text = "$${String.format(Locale.US, "%.2f", cartTotal)} USD ready for checkout",
                                    fontSize = 11.sp,
                                    color = CleanPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Button(
                                onClick = {
                                    viewModel.selectTab(0)
                                    onDismiss()
                                },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = CleanPrimary),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("scanner_view_terminal_button")
                            ) {
                                Text("Go to Terminal", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                AnimatedVisibility(visible = showSuccessBanner) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("scanner_success_banner"),
                        colors = CardDefaults.cardColors(containerColor = CleanSuccessContainer),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, CleanSuccess.copy(alpha = 0.4f))
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = CleanSuccess,
                                modifier = Modifier.size(22.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Sales Terminal Updated",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = CleanTextPrimary
                                )
                                Text(
                                    text = successMessage,
                                    fontSize = 12.sp,
                                    color = CleanTextSecondary
                                )
                            }
                            IconButton(
                                onClick = { showSuccessBanner = false },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Dismiss",
                                    tint = CleanTextSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                if (modalTab == 0) {
                    // 1. LIVE CAMERAX + ML KIT VIEWFINDER
                    CameraBarcodeScannerView(
                        onBarcodeDetected = { scanned ->
                            if (resolvedSku == null) {
                                scannedItem = scanned
                                customAmountText = String.format(Locale.US, "%.2f", scanned.amountUsd)
                            }
                        },
                        onRawCodeDetected = { raw, format ->
                            handleIncomingPayload(raw, format)
                        },
                        currentMode = entryMode
                    )

                    // 1B. CONTINUOUS AUTO-ADD & MANUAL SKU/QR INPUT BAR
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = CleanSurface),
                        border = BorderStroke(1.dp, CleanBorder)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (entryMode == ScannerEntryMode.SKU_TERMINAL) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Rapid Auto-Add Scanned SKUs",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = CleanTextPrimary
                                        )
                                        Text(
                                            text = "Automatically queue detected QR SKUs into Sales Terminal",
                                            fontSize = 11.sp,
                                            color = CleanTextSecondary
                                        )
                                    }
                                    Switch(
                                        checked = autoAddSkuToTerminal,
                                        onCheckedChange = { autoAddSkuToTerminal = it },
                                        colors = SwitchDefaults.colors(checkedTrackColor = CleanPrimary),
                                        modifier = Modifier.testTag("scanner_auto_add_switch")
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = manualSkuInput,
                                    onValueChange = { manualSkuInput = it },
                                    placeholder = {
                                        Text("Enter SKU or QR payload (e.g. POS-DOCK-101)", fontSize = 11.sp)
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("manual_sku_input"),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedContainerColor = CleanSurfaceVariant,
                                        unfocusedContainerColor = CleanSurfaceVariant,
                                        focusedBorderColor = CleanPrimary,
                                        unfocusedBorderColor = CleanBorder
                                    )
                                )
                                Button(
                                    onClick = {
                                        if (manualSkuInput.isNotBlank()) {
                                            handleIncomingPayload(manualSkuInput.trim(), Barcode.FORMAT_QR_CODE)
                                            if (entryMode == ScannerEntryMode.SKU_TERMINAL && !autoAddSkuToTerminal) {
                                                resolvedSku?.let { resolved ->
                                                    viewModel.addResolvedSkuToTerminal(resolved, pendingSkuQuantity)
                                                    successMessage = "Added ${resolved.sku} x$pendingSkuQuantity to Sales Terminal"
                                                    showSuccessBanner = true
                                                }
                                            }
                                            manualSkuInput = ""
                                        }
                                    },
                                    enabled = manualSkuInput.isNotBlank(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = CleanPrimary),
                                    modifier = Modifier
                                        .height(52.dp)
                                        .testTag("manual_sku_lookup_button")
                                ) {
                                    Text("Add SKU", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    // 2. RESOLVED SKU / SCANNED ITEM CARD
                    val currentItem = scannedItem
                    val currentResolved = resolvedSku
                    if (currentItem != null) {
                        val amountVal = customAmountText.toDoubleOrNull() ?: currentItem.amountUsd
                        val effectiveExchangeRate = viewModel.getEffectiveExchangeRate(currentItem.currencyCode, targetConverterCurrency.code)
                        val convertedTargetPrice = viewModel.convertCurrency(amountVal, currentItem.currencyCode, targetConverterCurrency.code)

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("scanned_item_card"),
                            shape = RoundedCornerShape(22.dp),
                            colors = CardDefaults.cardColors(containerColor = CleanSurface),
                            border = BorderStroke(1.5.dp, if (entryMode == ScannerEntryMode.PAYOUT) CleanOrange else CleanPrimary)
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (entryMode == ScannerEntryMode.PAYOUT) CleanOrangeContainer else CleanPrimaryContainer
                                        ) {
                                            Text(
                                                text = currentResolved?.sku ?: currentItem.formatName,
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                color = if (entryMode == ScannerEntryMode.PAYOUT) CleanOrangeText else CleanPrimary,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }

                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (currentResolved?.isCatalogMatch == true) CleanSuccessContainer else CleanSurfaceVariant
                                        ) {
                                            Text(
                                                text = if (currentResolved?.isCatalogMatch == true) {
                                                    "IN STOCK: ${currentResolved.availableStock}"
                                                } else {
                                                    currentItem.formatName
                                                },
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (currentResolved?.isCatalogMatch == true) CleanSuccess else CleanTextSecondary,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                    }

                                    Surface(
                                        shape = CircleShape,
                                        color = when (entryMode) {
                                            ScannerEntryMode.SKU_TERMINAL -> CleanPrimaryContainer
                                            ScannerEntryMode.TRANSACTION -> CleanTertiaryContainer
                                            ScannerEntryMode.PAYOUT -> CleanOrangeContainer
                                        }
                                    ) {
                                        Text(
                                            text = when (entryMode) {
                                                ScannerEntryMode.SKU_TERMINAL -> "TERMINAL SKU"
                                                ScannerEntryMode.TRANSACTION -> "SALE INFLOW"
                                                ScannerEntryMode.PAYOUT -> "PAYOUT OUTFLOW"
                                            },
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = when (entryMode) {
                                                ScannerEntryMode.SKU_TERMINAL -> CleanPrimary
                                                ScannerEntryMode.TRANSACTION -> CleanTertiary
                                                ScannerEntryMode.PAYOUT -> CleanOrangeText
                                            },
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }

                                Column {
                                    Text(
                                        text = currentResolved?.productName ?: currentItem.title,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = CleanTextPrimary
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = "Payload: ${currentItem.rawValue}",
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = CleanTextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                // Quantity & Terminal Add Controls in SKU_TERMINAL mode
                                if (entryMode == ScannerEntryMode.SKU_TERMINAL && currentResolved != null) {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = CleanSurfaceVariant,
                                        border = BorderStroke(1.dp, CleanBorder)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column {
                                                Text(
                                                    text = "TERMINAL QUANTITY",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = CleanTextMuted
                                                )
                                                Text(
                                                    text = "Line Total: $${String.format(Locale.US, "%.2f", amountVal * pendingSkuQuantity)} USD",
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = CleanPrimary
                                                )
                                            }
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                IconButton(
                                                    onClick = {
                                                        if (pendingSkuQuantity > 1) pendingSkuQuantity--
                                                    },
                                                    modifier = Modifier
                                                        .size(48.dp)
                                                        .testTag("scanner_qty_dec")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Remove,
                                                        contentDescription = "Decrease Quantity",
                                                        tint = CleanTextPrimary
                                                    )
                                                }
                                                Text(
                                                    text = "$pendingSkuQuantity",
                                                    fontSize = 16.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = CleanTextPrimary,
                                                    modifier = Modifier.testTag("scanner_qty_value")
                                                )
                                                IconButton(
                                                    onClick = { pendingSkuQuantity++ },
                                                    modifier = Modifier
                                                        .size(48.dp)
                                                        .testTag("scanner_qty_inc")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Add,
                                                        contentDescription = "Increase Quantity",
                                                        tint = CleanPrimary
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    Button(
                                        onClick = {
                                            val updatedResolved = currentResolved.copy(
                                                unitPriceUsd = amountVal,
                                                quantity = pendingSkuQuantity
                                            )
                                            viewModel.addResolvedSkuToTerminal(updatedResolved, pendingSkuQuantity)
                                            successMessage = "Added ${updatedResolved.sku} x$pendingSkuQuantity ($${String.format(Locale.US, "%.2f", amountVal * pendingSkuQuantity)}) to Sales Terminal"
                                            showSuccessBanner = true
                                            Toast.makeText(context, "Added ${updatedResolved.sku} to Sales Terminal!", Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("add_sku_to_terminal_button"),
                                        shape = RoundedCornerShape(14.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = CleanPrimary)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.AddShoppingCart,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Add SKU to Sales Terminal",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    if (!currentResolved.isCatalogMatch) {
                                        OutlinedButton(
                                            onClick = {
                                                viewModel.saveCustomSkuToInventoryAndAdd(
                                                    sku = currentResolved.sku,
                                                    name = customSkuName.ifBlank { currentResolved.productName },
                                                    priceUsd = amountVal,
                                                    quantity = pendingSkuQuantity,
                                                    onSaved = { saved ->
                                                        successMessage = "Saved ${saved.sku} to Inventory Catalog & added to Sales Terminal!"
                                                        showSuccessBanner = true
                                                    }
                                                )
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(46.dp)
                                                .testTag("save_custom_sku_button"),
                                            shape = RoundedCornerShape(14.dp),
                                            border = BorderStroke(1.dp, CleanPrimary)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Inventory2,
                                                contentDescription = null,
                                                tint = CleanPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "Save New SKU to Inventory & Add",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = CleanPrimary
                                            )
                                        }
                                    }
                                }

                                // Currency Converter Preview Box
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = CleanSurfaceVariant,
                                    border = BorderStroke(1.dp, CleanBorder)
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
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.CurrencyExchange,
                                                    contentDescription = null,
                                                    tint = CleanPrimary,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Text(
                                                    text = "CURRENCY CONVERTER",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = CleanPrimary,
                                                    letterSpacing = 0.6.sp
                                                )
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = CleanPrimaryContainer
                                            ) {
                                                Text(
                                                    text = "1 ${currentItem.currencyCode} = ${String.format(Locale.US, "%.4f", effectiveExchangeRate)} ${targetConverterCurrency.code}",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = CleanPrimary,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                                )
                                            }
                                        }

                                        LazyRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            items(viewModel.currencies) { curr ->
                                                val isCurrSelected = curr.code.equals(targetConverterCurrency.code, ignoreCase = true)
                                                Surface(
                                                    onClick = { viewModel.setConverterTargetCurrency(curr) },
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = if (isCurrSelected) CleanPrimary else CleanSurface,
                                                    border = BorderStroke(1.dp, if (isCurrSelected) CleanPrimary else CleanBorder),
                                                    modifier = Modifier.minimumInteractiveComponentSize()
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                    ) {
                                                        Text(text = curr.flagEmoji, fontSize = 12.sp)
                                                        Text(
                                                            text = curr.code,
                                                            fontSize = 11.sp,
                                                            fontWeight = if (isCurrSelected) FontWeight.Bold else FontWeight.Medium,
                                                            color = if (isCurrSelected) CleanOnPrimary else CleanTextPrimary
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = CleanSurface,
                                            border = BorderStroke(1.dp, CleanBorderSubtle)
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(12.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column {
                                                    Text(
                                                        text = "UNIT PRICE",
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = CleanTextMuted
                                                    )
                                                    Spacer(modifier = Modifier.height(2.dp))
                                                    Text(
                                                        text = "$${String.format(Locale.US, "%,.2f", amountVal)} ${currentItem.currencyCode}",
                                                        fontSize = 15.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = CleanTextPrimary
                                                    )
                                                }
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                                    contentDescription = "Converted to",
                                                    tint = CleanPrimary,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Column(horizontalAlignment = Alignment.End) {
                                                    Text(
                                                        text = "CONVERTED (${targetConverterCurrency.code})",
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = CleanPrimary
                                                    )
                                                    Spacer(modifier = Modifier.height(2.dp))
                                                    Text(
                                                        text = "${targetConverterCurrency.symbol}${String.format(Locale.US, "%,.2f", convertedTargetPrice)}",
                                                        fontSize = 18.sp,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        color = CleanPrimary
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                // Secondary Room DB & Direct Terminal Load Actions
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            viewModel.saveScannedProductToDb(
                                                name = currentItem.title,
                                                price = amountVal,
                                                currency = currentItem.currencyCode,
                                                barcode = currentItem.rawValue,
                                                barcodeFormat = currentItem.formatName,
                                                targetCurrency = targetConverterCurrency.code,
                                                convertedPrice = convertedTargetPrice,
                                                notes = "Scanned item via ML Kit",
                                                onSuccess = {
                                                    successMessage = "Saved '${currentItem.title}' to Room Database!"
                                                    showSuccessBanner = true
                                                    Toast.makeText(context, "Saved to Room Database!", Toast.LENGTH_SHORT).show()
                                                }
                                            )
                                        },
                                        modifier = Modifier
                                            .weight(1.2f)
                                            .height(48.dp)
                                            .testTag("save_to_room_db_button"),
                                        shape = RoundedCornerShape(14.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = CleanSecondary)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Storage,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Save to Room DB",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            if (currentResolved != null) {
                                                viewModel.addResolvedSkuToTerminal(currentResolved.copy(unitPriceUsd = amountVal), pendingSkuQuantity)
                                            }
                                            viewModel.loadBarcodeIntoTerminal(
                                                amountInUsd = if (currentResolved != null) amountVal * pendingSkuQuantity else amountVal,
                                                currencyCode = currentItem.currencyCode
                                            )
                                            Toast.makeText(context, "Loaded into Terminal!", Toast.LENGTH_SHORT).show()
                                            onDismiss()
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("load_to_terminal_button"),
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(1.dp, CleanBorder)
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.Input,
                                            contentDescription = null,
                                            tint = CleanPrimary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "To Terminal",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = CleanPrimary
                                        )
                                    }
                                }

                                // Direct Ledger Entry Trigger (for Transaction / Payout modes)
                                Button(
                                    onClick = {
                                        if (entryMode == ScannerEntryMode.PAYOUT) {
                                            viewModel.triggerBarcodePayoutEntry(
                                                payoutAmountInUsd = amountVal,
                                                currencyCode = currentItem.currencyCode,
                                                recipientName = currentItem.customerOrRecipient,
                                                country = currentItem.country,
                                                barcodeValue = currentItem.rawValue,
                                                onSuccess = { created ->
                                                    successMessage = "Disbursed payout entry for ${created.customerName} (${created.convertedAmount} ${created.targetCurrency})"
                                                    showSuccessBanner = true
                                                    Toast.makeText(context, "Payout logged in ledger!", Toast.LENGTH_SHORT).show()
                                                }
                                            )
                                        } else {
                                            viewModel.triggerBarcodeTransactionEntry(
                                                amountInUsd = amountVal * pendingSkuQuantity,
                                                currencyCode = currentItem.currencyCode,
                                                customerName = currentItem.customerOrRecipient,
                                                country = currentItem.country,
                                                barcodeValue = currentItem.rawValue,
                                                onSuccess = { created ->
                                                    successMessage = "Recorded transaction for $${String.format(Locale.US, "%.2f", created.amountInUsd)} (${created.convertedAmount} ${created.targetCurrency})"
                                                    showSuccessBanner = true
                                                    Toast.makeText(context, "Transaction added to ledger!", Toast.LENGTH_SHORT).show()
                                                }
                                            )
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("trigger_barcode_entry_button"),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (entryMode == ScannerEntryMode.PAYOUT) CleanOrange else CleanTertiary
                                    )
                                ) {
                                    Icon(
                                        imageVector = if (entryMode == ScannerEntryMode.PAYOUT) Icons.Default.AccountBalance else Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(17.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (entryMode == ScannerEntryMode.PAYOUT) {
                                            "Trigger Payout Entry"
                                        } else {
                                            "Trigger Transaction Entry"
                                        },
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                if (entryMode == ScannerEntryMode.PAYOUT) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                viewModel.disbursePayout(
                                                    method = PayoutMethodType.BANK_WIRE,
                                                    amountInUsd = amountVal,
                                                    currencyCode = currentItem.currencyCode,
                                                    recipientName = currentItem.customerOrRecipient,
                                                    onSuccess = { created ->
                                                        successMessage = "Disbursed Bank Wire to ${created.customerName} ($${String.format(Locale.US, "%.2f", created.amountInUsd)})"
                                                        showSuccessBanner = true
                                                    }
                                                )
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                                .testTag("scanner_payout_bank_wire_button"),
                                            shape = RoundedCornerShape(12.dp)
                                        ) {
                                            Icon(imageVector = Icons.Default.AccountBalance, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Bank Wire", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }

                                        OutlinedButton(
                                            onClick = {
                                                viewModel.disbursePayout(
                                                    method = PayoutMethodType.PAYPAL,
                                                    amountInUsd = amountVal,
                                                    currencyCode = currentItem.currencyCode,
                                                    recipientName = currentItem.customerOrRecipient,
                                                    onSuccess = { created ->
                                                        successMessage = "Disbursed PayPal to ${created.customerName} ($${String.format(Locale.US, "%.2f", created.amountInUsd)})"
                                                        showSuccessBanner = true
                                                    }
                                                )
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                                .testTag("scanner_payout_paypal_button"),
                                            shape = RoundedCornerShape(12.dp)
                                        ) {
                                            Icon(imageVector = Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("PayPal", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 3. SAMPLE SKU QR & BARCODE PRESETS FOR INSTANT TESTING
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = CleanSurface),
                        border = BorderStroke(1.dp, CleanBorder)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.QrCode,
                                        contentDescription = null,
                                        tint = CleanSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Sample Product SKU QR & Barcodes",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = CleanTextPrimary
                                    )
                                }
                                Text(
                                    text = "Tap to simulate scan",
                                    fontSize = 11.sp,
                                    color = CleanTextMuted
                                )
                            }

                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                items(SAMPLE_BARCODE_PRESETS) { sample ->
                                    Surface(
                                        onClick = {
                                            val fmt = if (sample.formatName == "QR Code") Barcode.FORMAT_QR_CODE else Barcode.FORMAT_CODE_128
                                            handleIncomingPayload(sample.rawValue, fmt)
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        color = CleanSurfaceVariant,
                                        border = BorderStroke(1.dp, CleanBorder),
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("sample_qr_preset_${sample.rawValue.take(18)}")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Text(
                                                    text = sample.formatName,
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = CleanPrimary
                                                )
                                                Text("•", fontSize = 9.sp, color = CleanTextMuted)
                                                Text(
                                                    text = "$${sample.amountUsd}",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = CleanTextPrimary
                                                )
                                            }
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = sample.title,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = CleanTextPrimary,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // -------------------------------------------------------------
                    // TAB 1: INVENTORY SKU CATALOG & STORED ROOM SCANS
                    // -------------------------------------------------------------
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search inventory SKU, product name, or barcode...", fontSize = 12.sp) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = "Search",
                                tint = CleanTextMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = CleanSurface,
                            unfocusedContainerColor = CleanSurface,
                            focusedBorderColor = CleanPrimary,
                            unfocusedBorderColor = CleanBorder
                        ),
                        singleLine = true
                    )

                    val filteredInventory = remember(inventoryProducts, searchQuery) {
                        if (searchQuery.isBlank()) inventoryProducts
                        else inventoryProducts.filter {
                            it.name.contains(searchQuery, ignoreCase = true) ||
                                it.sku.contains(searchQuery, ignoreCase = true) ||
                                it.barcode.contains(searchQuery, ignoreCase = true) ||
                                it.category.contains(searchQuery, ignoreCase = true)
                        }
                    }

                    Text(
                        text = "INVENTORY SKU CATALOG (${filteredInventory.size})",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = CleanPrimary,
                        letterSpacing = 0.6.sp
                    )

                    filteredInventory.forEach { product ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = CleanSurface),
                            border = BorderStroke(1.dp, CleanBorder)
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = CleanPrimaryContainer
                                            ) {
                                                Text(
                                                    text = product.sku,
                                                    fontSize = 10.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.Bold,
                                                    color = CleanPrimary,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = CleanSuccessContainer
                                            ) {
                                                Text(
                                                    text = "${product.stockQuantity} in stock",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = CleanSuccess,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = product.name,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = CleanTextPrimary
                                        )
                                    }

                                    Text(
                                        text = "$${String.format(Locale.US, "%.2f", product.price)}",
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = CleanPrimary
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { previewQrProduct = product },
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, CleanBorder),
                                        modifier = Modifier
                                            .weight(0.9f)
                                            .height(44.dp)
                                            .testTag("inventory_show_qr_${product.sku}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.QrCode2,
                                            contentDescription = null,
                                            tint = CleanPrimary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("QR Tag", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CleanPrimary)
                                    }

                                    Button(
                                        onClick = {
                                            viewModel.addInventoryProductToTerminal(product, 1)
                                            successMessage = "Added ${product.sku} ($${String.format(Locale.US, "%.2f", product.price)}) to Sales Terminal"
                                            showSuccessBanner = true
                                            Toast.makeText(context, "Added ${product.sku} to Terminal!", Toast.LENGTH_SHORT).show()
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = CleanPrimary),
                                        modifier = Modifier
                                            .weight(1.3f)
                                            .height(44.dp)
                                            .testTag("inventory_add_terminal_${product.sku}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.AddShoppingCart,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Add to Terminal", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    // Stored Room Scanned Products
                    val filteredProducts = remember(savedProducts, searchQuery) {
                        if (searchQuery.isBlank()) savedProducts
                        else savedProducts.filter {
                            it.name.contains(searchQuery, ignoreCase = true) ||
                                it.barcode.contains(searchQuery, ignoreCase = true) ||
                                it.category.contains(searchQuery, ignoreCase = true)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "SAVED ROOM SCANS (${filteredProducts.size})",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = CleanTextSecondary,
                            letterSpacing = 0.6.sp
                        )
                        if (savedProducts.isNotEmpty()) {
                            TextButton(
                                onClick = {
                                    viewModel.clearAllScannedProducts()
                                    Toast.makeText(context, "Cleared all stored scans", Toast.LENGTH_SHORT).show()
                                },
                                colors = ButtonDefaults.textButtonColors(contentColor = CleanDanger)
                            ) {
                                Icon(imageVector = Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Clear", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    if (filteredProducts.isEmpty()) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = CleanSurface),
                            border = BorderStroke(1.dp, CleanBorder)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "No Saved Scans Yet",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = CleanTextPrimary
                                )
                                Text(
                                    text = "Scan any QR code or barcode and tap 'Save to Room DB' to store custom scans here.",
                                    fontSize = 12.sp,
                                    color = CleanTextSecondary,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    } else {
                        filteredProducts.forEach { product ->
                            val converted = viewModel.convertCurrency(product.price, product.currency, targetConverterCurrency.code)
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(18.dp),
                                colors = CardDefaults.cardColors(containerColor = CleanSurface),
                                border = BorderStroke(1.dp, CleanBorder)
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = product.name,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = CleanTextPrimary
                                            )
                                            Text(
                                                text = "${product.barcodeFormat}: ${product.barcode}",
                                                fontSize = 11.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = CleanTextSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        IconButton(
                                            onClick = { viewModel.deleteScannedProduct(product) },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.DeleteOutline,
                                                contentDescription = "Delete product",
                                                tint = CleanDanger,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "$${String.format(Locale.US, "%,.2f", product.price)} ${product.currency} → ${targetConverterCurrency.symbol}${String.format(Locale.US, "%,.2f", converted)}",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = CleanPrimary
                                        )
                                        OutlinedButton(
                                            onClick = {
                                                val resolved = viewModel.resolveScannedQrOrBarcode(product.barcode)
                                                viewModel.addResolvedSkuToTerminal(resolved.copy(unitPriceUsd = product.price), 1)
                                                successMessage = "Added ${resolved.sku} to Sales Terminal"
                                                showSuccessBanner = true
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Text("Add to Terminal", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    previewQrProduct?.let { product ->
        SkuQrPreviewDialog(
            product = product,
            onAddToTerminal = { selected ->
                viewModel.addInventoryProductToTerminal(selected, 1)
                successMessage = "Added ${selected.sku} ($${String.format(Locale.US, "%.2f", selected.price)}) to Sales Terminal"
                showSuccessBanner = true
            },
            onDismiss = { previewQrProduct = null }
        )
    }
}
