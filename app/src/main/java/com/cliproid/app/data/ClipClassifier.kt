package com.cliproid.app.data

import android.net.Uri
import java.util.Locale

object ClipClassifier {

    private val URL_REGEX = Regex(
        """https?://[^\s<>"{}|\\^`\[\]]+""",
        RegexOption.IGNORE_CASE
    )

    private val EMAIL_REGEX = Regex(
        """^[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}$"""
    )

    private val PHONE_REGEX = Regex(
        """^\+?[\d\s\-().]{7,20}$"""
    )

    private val IG_RESERVED_PATHS = setOf(
        "p", "reel", "reels", "tv", "stories", "explore", "direct",
        "accounts", "share", "about", "legal", "developer", "channels",
        "create", "tags", "locations", "audio", "ar"
    )

    fun extractFirstUrl(text: String): String? {
        val match = URL_REGEX.find(text)?.value ?: return null
        return match.trimEnd('.', ',', ')', ']', '!', '?', ';')
    }

    fun classify(rawText: String): ClipCategory {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return ClipCategory.TEXT

        val urlStr = extractFirstUrl(trimmed)
        if (urlStr != null) {
            return classifyUrl(urlStr)
        }

        if (trimmed.length <= 120 && !trimmed.contains('\n')) {
            if (EMAIL_REGEX.matches(trimmed)) {
                return ClipCategory.EMAIL
            }
            if (PHONE_REGEX.matches(trimmed)) {
                val digitCount = trimmed.count { it.isDigit() }
                if (digitCount in 7..15) {
                    return ClipCategory.PHONE
                }
            }
        }

        return ClipCategory.TEXT
    }

    private fun classifyUrl(urlStr: String): ClipCategory {
        val uri = runCatching { Uri.parse(urlStr) }.getOrNull() ?: return ClipCategory.LINK
        val host = uri.host?.lowercase(Locale.ROOT)?.removePrefix("www.") ?: return ClipCategory.LINK
        val segments = uri.pathSegments.map { it.lowercase(Locale.ROOT) }
        val firstSeg = segments.firstOrNull().orEmpty()
        val secondSeg = segments.getOrNull(1).orEmpty()

        // YouTube
        if (host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be") {
            return if (firstSeg == "shorts") {
                ClipCategory.YOUTUBE_SHORTS
            } else {
                ClipCategory.YOUTUBE_VIDEO
            }
        }

        // Instagram
        if (host == "instagram.com" || host.endsWith(".instagram.com") || host == "instagr.am") {
            return when {
                firstSeg == "reel" || firstSeg == "reels" -> ClipCategory.INSTAGRAM_REEL
                firstSeg == "share" && (secondSeg == "reel" || secondSeg == "reels") -> ClipCategory.INSTAGRAM_REEL
                firstSeg == "p" || firstSeg == "tv" || firstSeg == "stories" -> ClipCategory.INSTAGRAM_POST
                firstSeg == "share" && secondSeg == "p" -> ClipCategory.INSTAGRAM_POST
                firstSeg.isNotEmpty() && firstSeg !in IG_RESERVED_PATHS -> {
                    // e.g. instagram.com/username or instagram.com/username/reel/...
                    when (secondSeg) {
                        "reel", "reels" -> ClipCategory.INSTAGRAM_REEL
                        "p", "tv" -> ClipCategory.INSTAGRAM_POST
                        else -> ClipCategory.INSTAGRAM_PROFILE
                    }
                }
                else -> ClipCategory.INSTAGRAM_POST
            }
        }

        // TikTok
        if (host == "tiktok.com" || host.endsWith(".tiktok.com")) {
            return ClipCategory.TIKTOK
        }

        // Facebook
        if (host == "facebook.com" || host.endsWith(".facebook.com") ||
            host == "fb.watch" || host == "fb.com" || host == "fb.me"
        ) {
            return ClipCategory.FACEBOOK
        }

        // X / Twitter
        if (host == "x.com" || host.endsWith(".x.com") ||
            host == "twitter.com" || host.endsWith(".twitter.com") ||
            host == "t.co"
        ) {
            return ClipCategory.TWITTER_X
        }

        // Telegram
        if (host == "t.me" || host == "telegram.me" || host == "telegram.dog") {
            return ClipCategory.TELEGRAM
        }

        // WhatsApp
        if (host == "wa.me" || host == "whatsapp.com" || host.endsWith(".whatsapp.com")) {
            return ClipCategory.WHATSAPP
        }

        return ClipCategory.LINK
    }
}
