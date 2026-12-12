package com.example.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Android Kotlin/Bitmap port of AirCard-Windows (`aircard/config.py` & `aircard/image_util.py`).
 * Renders ISO/IEC 7810 ID-1 (1536x969) custom card skins with center-cropped artwork,
 * iridescent 3D holographic sine-wave foil sheen, and 3-pass embossed cardholder typography.
 */
object AirCardSkinEngine {

    const val EXPORT_WIDTH = 1536
    const val EXPORT_HEIGHT = 969
    const val PREVIEW_WIDTH = 768
    const val PREVIEW_HEIGHT = 485

    data class AirCardPreset(
        val id: String,
        val title: String,
        val subtitle: String,
        val startColor: Int,
        val endColor: Int,
        val accentColor: Int,
        val defaultHoloIntensity: Float
    )

    data class SavedAirCardProfile(
        val id: String,
        val nickname: String,
        val issuerName: String,
        val last4: String,
        val cardholderName: String,
        val presetId: String,
        val holoIntensity: Float,
        val hasCustomArtwork: Boolean = false,
        val updatedAtMs: Long = System.currentTimeMillis()
    )

    val presets: List<AirCardPreset> = listOf(
        AirCardPreset(
            id = "stripe_indigo_holo",
            title = "Stripe Indigo Holo",
            subtitle = "Executive Issuing Foil",
            startColor = Color.rgb(30, 27, 75),
            endColor = Color.rgb(99, 91, 255),
            accentColor = Color.rgb(165, 180, 252),
            defaultHoloIntensity = 0.34f
        ),
        AirCardPreset(
            id = "obsidian_carbon",
            title = "Obsidian Carbon",
            subtitle = "Matte Black Titanium",
            startColor = Color.rgb(15, 23, 42),
            endColor = Color.rgb(51, 65, 85),
            accentColor = Color.rgb(148, 163, 184),
            defaultHoloIntensity = 0.22f
        ),
        AirCardPreset(
            id = "emerald_treasury",
            title = "Emerald Treasury",
            subtitle = "Global Settlement Metal",
            startColor = Color.rgb(6, 78, 59),
            endColor = Color.rgb(16, 185, 129),
            accentColor = Color.rgb(167, 243, 208),
            defaultHoloIntensity = 0.30f
        ),
        AirCardPreset(
            id = "cash_iridescent",
            title = "Cash Pearl Holo",
            subtitle = "Iridescent Hologram",
            startColor = Color.rgb(226, 232, 240),
            endColor = Color.rgb(186, 230, 253),
            accentColor = Color.rgb(56, 189, 248),
            defaultHoloIntensity = 0.45f
        ),
        AirCardPreset(
            id = "cobalt_ocean",
            title = "GlobalMarket Cobalt",
            subtitle = "Enterprise FX Metallic",
            startColor = Color.rgb(0, 56, 118),
            endColor = Color.rgb(2, 132, 199),
            accentColor = Color.rgb(125, 211, 252),
            defaultHoloIntensity = 0.28f
        )
    )

    val defaultProfiles: List<SavedAirCardProfile> = listOf(
        SavedAirCardProfile(
            id = "card_glaba_corp",
            nickname = "GlobalMarket Corporate",
            issuerName = "GLABA TREASURY",
            last4 = "4242",
            cardholderName = "J.P. WESTERVELD",
            presetId = "stripe_indigo_holo",
            holoIntensity = 0.34f
        ),
        SavedAirCardProfile(
            id = "card_eu_settlement",
            nickname = "SEPA Treasury Metal",
            issuerName = "STRIPE ISSUING EU",
            last4 = "8841",
            cardholderName = "ELENA ROSTOVA",
            presetId = "emerald_treasury",
            holoIntensity = 0.30f
        ),
        SavedAirCardProfile(
            id = "card_apac_fx",
            nickname = "APAC Executive Holo",
            issuerName = "GLOBALMARKET PRO",
            last4 = "0005",
            cardholderName = "KENJI TAKAHASHI",
            presetId = "cash_iridescent",
            holoIntensity = 0.42f
        )
    )

    /**
     * Center-crops and scales any source Bitmap cleanly to target ISO card proportions
     * (analogous to Pillow ImageOps.fit(LANCZOS) in AirCard-Windows).
     */
    fun prepareCardSkinBitmap(
        source: Bitmap,
        targetWidth: Int = EXPORT_WIDTH,
        targetHeight: Int = EXPORT_HEIGHT
    ): Bitmap {
        val srcW = max(1, source.width)
        val srcH = max(1, source.height)
        val srcAspect = srcW.toFloat() / srcH.toFloat()
        val dstAspect = targetWidth.toFloat() / targetHeight.toFloat()

        val cropRect: Rect = if (srcAspect > dstAspect) {
            val newW = (srcH * dstAspect).roundToInt().coerceIn(1, srcW)
            val left = ((srcW - newW) / 2).coerceAtLeast(0)
            Rect(left, 0, left + newW, srcH)
        } else {
            val newH = (srcW / dstAspect).roundToInt().coerceIn(1, srcH)
            val top = ((srcH - newH) / 2).coerceAtLeast(0)
            Rect(0, top, srcW, top + newH)
        }

        val out = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, cropRect, Rect(0, 0, targetWidth, targetHeight), paint)
        return out
    }

    /**
     * Applies an iridescent 3D rainbow holographic foil sheen matching
     * `apply_holographic_foil` in AirCard-Windows (`aircard/image_util.py`).
     */
    fun applyHolographicFoil(base: Bitmap, intensity: Float = 0.30f): Bitmap {
        val clamped = intensity.coerceIn(0f, 0.75f)
        if (clamped <= 0.01f) {
            return base.copy(Bitmap.Config.ARGB_8888, true)
        }
        val w = base.width
        val h = base.height
        val out = base.copy(Bitmap.Config.ARGB_8888, true)

        // Generate 160x100 low-res iridescent sine gradient and soft-blend over card surface
        val gw = 160
        val gh = 100
        val grad = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(gw * gh)
        for (y in 0 until gh) {
            for (x in 0 until gw) {
                val pos = (x.toFloat() / gw + y.toFloat() / gh) * Math.PI * 3.0
                val r = (128 + 127 * sin(pos)).roundToInt().coerceIn(0, 255)
                val g = (128 + 127 * sin(pos + 2.094)).roundToInt().coerceIn(0, 255)
                val b = (128 + 127 * sin(pos + 4.188)).roundToInt().coerceIn(0, 255)
                pixels[y * gw + x] = Color.argb((clamped * 165).roundToInt(), r, g, b)
            }
        }
        grad.setPixels(pixels, 0, gw, 0, 0, gw, gh)

        val canvas = Canvas(out)
        val foilPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(grad, Rect(0, 0, gw, gh), Rect(0, 0, w, h), foilPaint)
        grad.recycle()
        return out
    }

    /**
     * Draws 3-pass metallic embossed cardholder name + issuer badge + EMV chip graphic
     * matching ISO/IEC 7813 card proportions from AirCard-Windows (`draw_cardholder_name`).
     */
    fun drawCardholderAndMetadata(
        source: Bitmap,
        cardholderName: String,
        issuerName: String,
        last4: String,
        accentColor: Int = Color.rgb(203, 213, 225)
    ): Bitmap {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val w = out.width.toFloat()
        val h = out.height.toFloat()

        // 1. Subtle brushed metallic EMV chip & contactless icon motif
        val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                w * 0.08f, h * 0.36f, w * 0.20f, h * 0.54f,
                Color.rgb(253, 230, 138), Color.rgb(217, 119, 6), Shader.TileMode.CLAMP
            )
        }
        val chipRect = RectF(w * 0.075f, h * 0.37f, w * 0.205f, h * 0.545f)
        canvas.drawRoundRect(chipRect, w * 0.015f, w * 0.015f, chipPaint)

        val chipLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 68, 40, 8)
            style = Paint.Style.STROKE
            strokeWidth = max(1.5f, h * 0.004f)
        }
        canvas.drawRoundRect(chipRect, w * 0.015f, w * 0.015f, chipLinePaint)
        canvas.drawLine(chipRect.left, chipRect.centerY(), chipRect.right, chipRect.centerY(), chipLinePaint)
        canvas.drawLine(chipRect.centerX(), chipRect.top, chipRect.centerX(), chipRect.bottom, chipLinePaint)

        // 2. Issuer badge (top-left) & AirCard Pro / Stripe Issuing pill (top-right)
        val issuerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(235, 248, 250, 252)
            textSize = max(14f, h * 0.052f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.08f
            setShadowLayer(4f, 1f, 2f, Color.argb(170, 0, 0, 0))
        }
        val cleanIssuer = issuerName.trim().ifBlank { "GLOBALMARKET PRO" }.uppercase()
        canvas.drawText(cleanIssuer, w * 0.075f, h * 0.16f, issuerPaint)

        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            textSize = max(12f, h * 0.042f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
        }
        canvas.drawText("AIRCARD • PRO", w * 0.925f, h * 0.155f, badgePaint)

        // 3. Last-4 card digits (bottom-right)
        val cleanLast4 = last4.filter { it.isDigit() }.takeLast(4).padStart(4, '4')
        val panPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(240, 241, 245, 249)
            textSize = max(16f, h * 0.062f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
            setShadowLayer(4f, 1.5f, 1.5f, Color.argb(190, 0, 0, 0))
        }
        canvas.drawText("•••• $cleanLast4", w * 0.925f, h * 0.885f, panPaint)

        // 4. 3-Pass Authentic Embossed Cardholder Name (bottom-left, matching AirCard-Windows)
        val cleanName = cardholderName.trim().uppercase()
        if (cleanName.isNotEmpty()) {
            val x = w * 0.072f
            val y = h * 0.885f
            val textSizePx = max(14f, h * 0.052f)
            val shadowOffset = max(1.2f, h * 0.003f)
            val typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(215, 0, 0, 0)
                textSize = textSizePx
                this.typeface = typeface
                letterSpacing = 0.06f
            }
            val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(145, 255, 255, 255)
                textSize = textSizePx
                this.typeface = typeface
                letterSpacing = 0.06f
            }
            val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(245, 244, 244, 248)
                textSize = textSizePx
                this.typeface = typeface
                letterSpacing = 0.06f
            }

            canvas.drawText(cleanName, x + shadowOffset, y + shadowOffset, shadowPaint)
            canvas.drawText(cleanName, x - 1f, y - 1f, highlightPaint)
            canvas.drawText(cleanName, x, y, bodyPaint)
        }

        return out
    }

    /**
     * Full composite pipeline producing an ISO-proportion card skin Bitmap.
     */
    fun renderCardComposite(
        preset: AirCardPreset,
        customArtwork: Bitmap?,
        cardholderName: String,
        issuerName: String,
        last4: String,
        holoIntensity: Float,
        targetWidth: Int = PREVIEW_WIDTH,
        targetHeight: Int = PREVIEW_HEIGHT
    ): Bitmap {
        val base = if (customArtwork != null) {
            prepareCardSkinBitmap(customArtwork, targetWidth, targetHeight)
        } else {
            val gradBmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(gradBmp)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, targetWidth.toFloat(), targetHeight.toFloat(),
                    preset.startColor, preset.endColor, Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, targetWidth.toFloat(), targetHeight.toFloat(), paint)
            gradBmp
        }

        val withFoil = applyHolographicFoil(base, holoIntensity)
        if (withFoil !== base) base.recycle()

        val finalBmp = drawCardholderAndMetadata(
            source = withFoil,
            cardholderName = cardholderName,
            issuerName = issuerName,
            last4 = last4,
            accentColor = preset.accentColor
        )
        if (finalBmp !== withFoil) withFoil.recycle()
        return finalBmp
    }

    fun toPngBytes(bitmap: Bitmap): ByteArray {
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
        return stream.toByteArray()
    }

    fun exportPngToDeviceOrCache(
        context: Context,
        bitmap: Bitmap,
        fileNamePrefix: String = "AirCard_Skin"
    ): String {
        val safeName = "${fileNamePrefix}_${System.currentTimeMillis()}.png"
        val pngBytes = toPngBytes(bitmap)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, safeName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/GlobalMarketAirCard")
            }
            val uri: Uri? = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(pngBytes)
                }
                return "Saved to Pictures/GlobalMarketAirCard/$safeName"
            }
        }

        val outDir = File(context.cacheDir, "aircard_skins").apply { mkdirs() }
        val outFile = File(outDir, safeName)
        outFile.writeBytes(pngBytes)
        return "Exported ${bitmap.width}×${bitmap.height} PNG (${pngBytes.size / 1024} KB)"
    }
}
