package com.example.util

import android.net.Uri
import java.util.Locale

/**
 * Normalizes and routes Glaba Pro URLs so internal/custom domain links (glaba.pro)
 * never trigger Chrome's DNS_PROBE_FINISHED_NXDOMAIN error when shared or opened.
 */
object GlabaLinkRouter {
    const val CANONICAL_DOMAIN = "glaba.pro"
    const val APP_SCHEME = "glaba"

    private val knownGlabaHosts = setOf(
        "glaba.pro",
        "www.glaba.pro",
        // Common typo variants so mistyped links recover gracefully
        "globa.pro",
        "www.globa.pro",
        "galba.pro",
        "www.galba.pro",
        "glabel.pro",
        "glaba.com",
        "www.glaba.com"
    )

    fun isGlabaHost(host: String?): Boolean {
        val normalized = host?.trim()?.lowercase(Locale.US) ?: return false
        return normalized in knownGlabaHosts || normalized.endsWith(".glaba.pro")
    }

    fun isGlabaUrl(rawUrl: String?): Boolean {
        val clean = rawUrl?.trim().orEmpty()
        if (clean.isEmpty()) return false
        if (clean.startsWith("$APP_SCHEME://", ignoreCase = true)) return true
        val parsed = try {
            Uri.parse(if (clean.contains("://")) clean else "https://$clean")
        } catch (_: Exception) {
            null
        }
        if (isGlabaHost(parsed?.host)) return true
        val lower = clean.lowercase(Locale.US)
        return knownGlabaHosts.any { lower.contains(it) }
    }

    /**
     * Converts any https://glaba.pro/... (or typo variant / bare domain) into a custom
     * `glaba://glaba.pro/...` deep link handled directly by the Android app without DNS.
     */
    fun toSafeAppDeepLink(rawUrl: String): String {
        val clean = rawUrl.trim()
        if (clean.isEmpty()) return "$APP_SCHEME://$CANONICAL_DOMAIN/pay"

        if (clean.startsWith("$APP_SCHEME://", ignoreCase = true)) {
            val uri = try { Uri.parse(clean) } catch (_: Exception) { null }
            val host = uri?.host?.lowercase(Locale.US)
            if (host != null && host != CANONICAL_DOMAIN && isGlabaHost(host)) {
                return clean.replaceFirst(host, CANONICAL_DOMAIN, ignoreCase = true)
            }
            return clean
        }

        val withScheme = if (clean.contains("://")) clean else "https://$clean"
        val uri = try { Uri.parse(withScheme) } catch (_: Exception) { null }
        val host = uri?.host
        if (isGlabaHost(host)) {
            val encodedPath = uri?.encodedPath?.takeIf { it.isNotBlank() } ?: ""
            val encodedQuery = uri?.encodedQuery?.takeIf { it.isNotBlank() }?.let { "?$it" } ?: ""
            return "$APP_SCHEME://$CANONICAL_DOMAIN$encodedPath$encodedQuery"
        }

        return clean
    }

    fun isPartnerInviteUrl(rawUrl: String): Boolean {
        val lower = rawUrl.lowercase(Locale.US)
        val uri = try {
            Uri.parse(if (rawUrl.contains("://")) rawUrl else "https://$rawUrl")
        } catch (_: Exception) {
            null
        }
        return lower.contains("/join") ||
            uri?.host.equals("join", ignoreCase = true) ||
            uri?.path?.contains("join", ignoreCase = true) == true ||
            lower.contains("jpwesterveld")
    }

    fun extractPartnerSlug(rawUrl: String): String? {
        val uri = try {
            Uri.parse(if (rawUrl.contains("://")) rawUrl else "https://$rawUrl")
        } catch (_: Exception) {
            return null
        }
        val path = uri.path ?: ""
        if (uri.host.equals("join", ignoreCase = true)) {
            val slug = path.trimStart('/').substringBefore('/').substringBefore('?')
            return slug.takeIf { it.isNotBlank() }
        }
        if (path.contains("/join/", ignoreCase = true)) {
            val slug = path.substringAfter("/join/").substringBefore('/').substringBefore('?')
            return slug.takeIf { it.isNotBlank() }
        }
        return null
    }
}
