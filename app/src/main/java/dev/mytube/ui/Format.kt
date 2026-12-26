package dev.mytube.ui

import java.util.Locale

/** 1234567 -> "1.2M", the way YouTube abbreviates counts. */
fun compactCount(n: Long): String {
    if (n < 0) return ""
    fun fmt(v: Double, suffix: String): String {
        val s = if (v < 10) String.format(Locale.US, "%.1f", v).removeSuffix(".0")
        else v.toLong().toString()
        return s + suffix
    }
    return when {
        n < 1_000 -> n.toString()
        n < 1_000_000 -> fmt(n / 1_000.0, "K")
        n < 1_000_000_000 -> fmt(n / 1_000_000.0, "M")
        else -> fmt(n / 1_000_000_000.0, "B")
    }
}

fun viewsText(n: Long, live: Boolean = false): String = when {
    n < 0 -> ""
    live -> "${compactCount(n)} watching"
    n == 1L -> "1 view"
    else -> "${compactCount(n)} views"
}

/** 3725 -> "1:02:05", 65 -> "1:05". */
fun durationText(seconds: Long): String {
    if (seconds <= 0) return ""
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}

fun timeText(ms: Long): String = durationText((ms / 1000).coerceAtLeast(0)).ifEmpty { "0:00" }

/** Joins non-empty parts with YouTube's " · " separator. */
fun dotJoin(vararg parts: String?): String =
    parts.filterNot { it.isNullOrBlank() }.joinToString(" · ")

/** Epoch ms -> "3 days ago", like YouTube. */
fun relativeTime(epochMs: Long, now: Long = System.currentTimeMillis()): String {
    val sec = ((now - epochMs) / 1000).coerceAtLeast(0)
    fun ago(n: Long, unit: String) = "$n $unit${if (n == 1L) "" else "s"} ago"
    return when {
        sec < 60 -> "just now"
        sec < 3600 -> ago(sec / 60, "minute")
        sec < 86_400 -> ago(sec / 3600, "hour")
        sec < 7 * 86_400 -> ago(sec / 86_400, "day")
        sec < 30 * 86_400 -> ago(sec / (7 * 86_400), "week")
        sec < 365 * 86_400 -> ago(sec / (30 * 86_400), "month")
        else -> ago(sec / (365 * 86_400), "year")
    }
}
