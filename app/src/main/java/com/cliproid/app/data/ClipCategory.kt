package com.cliproid.app.data

import android.graphics.Color

enum class ClipCategory(
    val id: String,
    val label: String,
    val badgeBgHex: String,
    val badgeTextHex: String
) {
    ALL("ALL", "الكل", "#222733", "#F2F4F8"),
    YOUTUBE_SHORTS("YOUTUBE_SHORTS", "YouTube Shorts", "#3B1518", "#FF6B6B"),
    YOUTUBE_VIDEO("YOUTUBE_VIDEO", "YouTube", "#36181A", "#F87171"),
    INSTAGRAM_REEL("INSTAGRAM_REEL", "IG Reels", "#33172D", "#F472B6"),
    INSTAGRAM_PROFILE("INSTAGRAM_PROFILE", "IG Profiles", "#2B1836", "#C084FC"),
    INSTAGRAM_POST("INSTAGRAM_POST", "IG Posts", "#321A2B", "#E879F9"),
    TIKTOK("TIKTOK", "TikTok", "#122B30", "#2DD4BF"),
    FACEBOOK("FACEBOOK", "Facebook", "#152540", "#60A5FA"),
    TWITTER_X("TWITTER_X", "X / Twitter", "#24272F", "#E2E8F0"),
    TELEGRAM("TELEGRAM", "Telegram", "#122A3A", "#38BDF8"),
    WHATSAPP("WHATSAPP", "WhatsApp", "#132E20", "#4ADE80"),
    LINK("LINK", "روابط", "#1C2442", "#818CF8"),
    PHONE("PHONE", "أرقام", "#122B24", "#34D399"),
    EMAIL("EMAIL", "إيميلات", "#332613", "#FBBF24"),
    TEXT("TEXT", "نصوص", "#222733", "#9AA3B2");

    val badgeBgColor: Int get() = Color.parseColor(badgeBgHex)
    val badgeTextColor: Int get() = Color.parseColor(badgeTextHex)

    companion object {
        fun fromId(id: String?): ClipCategory =
            entries.firstOrNull { it.id == id } ?: TEXT
    }
}
