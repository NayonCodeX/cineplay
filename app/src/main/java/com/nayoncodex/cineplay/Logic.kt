package com.nayoncodex.cineplay

import java.util.Locale

/** Pure logic (unit-tested): formatting, language labels, sorting, versions, volume boost. */
object Logic {

    fun formatDuration(ms: Long): String {
        if (ms <= 0) return "0:00"
        val totalSec = ms / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%d:%02d", m, s)
    }

    fun formatSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var v = bytes.toDouble()
        var i = 0
        while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
        return if (i == 0) "$bytes B" else String.format(Locale.US, "%.1f %s", v, units[i])
    }

    fun resolutionLabel(w: Int, h: Int): String = when {
        h >= 2160 || w >= 3840 -> "4K"
        h >= 1440 || w >= 2560 -> "1440p"
        h >= 1080 || w >= 1920 -> "1080p"
        h >= 720 || w >= 1280 -> "720p"
        h >= 480 || w >= 854 -> "480p"
        h > 0 -> "${h}p"
        else -> ""
    }

    /** Human label for a track language code (ISO 639), e.g. hin -> Hindi. */
    fun languageLabel(code: String?): String {
        if (code.isNullOrBlank() || code == "und") return "Unknown"
        val c = code.lowercase(Locale.US).substringBefore('-').substringBefore('_')
        val known = mapOf(
            "hin" to "Hindi", "hi" to "Hindi",
            "eng" to "English", "en" to "English",
            "ben" to "Bangla", "bn" to "Bangla",
            "tam" to "Tamil", "ta" to "Tamil",
            "tel" to "Telugu", "te" to "Telugu",
            "mal" to "Malayalam", "ml" to "Malayalam",
            "kan" to "Kannada", "kn" to "Kannada",
            "mar" to "Marathi", "mr" to "Marathi",
            "pan" to "Punjabi", "pa" to "Punjabi",
            "guj" to "Gujarati", "gu" to "Gujarati",
            "urd" to "Urdu", "ur" to "Urdu",
            "ara" to "Arabic", "ar" to "Arabic",
            "spa" to "Spanish", "es" to "Spanish",
            "fra" to "French", "fr" to "French", "fre" to "French",
            "deu" to "German", "de" to "German", "ger" to "German",
            "ita" to "Italian", "it" to "Italian",
            "por" to "Portuguese", "pt" to "Portuguese",
            "rus" to "Russian", "ru" to "Russian",
            "jpn" to "Japanese", "ja" to "Japanese",
            "kor" to "Korean", "ko" to "Korean",
            "zho" to "Chinese", "zh" to "Chinese", "chi" to "Chinese",
            "ind" to "Indonesian", "id" to "Indonesian",
            "msa" to "Malay", "ms" to "Malay", "may" to "Malay",
            "tha" to "Thai", "th" to "Thai",
            "vie" to "Vietnamese", "vi" to "Vietnamese",
            "tur" to "Turkish", "tr" to "Turkish",
            "fas" to "Persian", "fa" to "Persian", "per" to "Persian",
            "asm" to "Assamese", "as" to "Assamese",
            "ory" to "Odia", "or" to "Odia",
            "sin" to "Sinhala", "si" to "Sinhala",
            "nep" to "Nepali", "ne" to "Nepali"
        )
        known[c]?.let { return it }
        val name = Locale(c).getDisplayLanguage(Locale.ENGLISH)
        return if (name.isNotBlank() && !name.equals(c, true)) name else code.uppercase(Locale.US)
    }

    /** Track display name: "Hindi • AAC 5.1" style, from format fields. */
    fun trackLabel(language: String?, label: String?, codec: String?, channels: Int, index: Int): String {
        val lang = languageLabel(language)
        val parts = mutableListOf<String>()
        parts.add(if (lang != "Unknown") lang else (label?.takeIf { it.isNotBlank() } ?: "Track ${index + 1}"))
        codec?.takeIf { it.isNotBlank() }?.let { parts.add(it.uppercase(Locale.US)) }
        when (channels) {
            1 -> parts.add("Mono"); 2 -> parts.add("Stereo")
            6 -> parts.add("5.1"); 8 -> parts.add("7.1")
            else -> if (channels > 0) parts.add("${channels}ch")
        }
        return parts.joinToString(" • ")
    }

    enum class Sort { NAME, DATE_NEW, DATE_OLD, SIZE_BIG, DURATION }

    fun sortVideos(videos: List<VideoItem>, sort: Sort): List<VideoItem> = when (sort) {
        Sort.NAME -> videos.sortedBy { it.title.lowercase(Locale.US) }
        Sort.DATE_NEW -> videos.sortedByDescending { it.dateAdded }
        Sort.DATE_OLD -> videos.sortedBy { it.dateAdded }
        Sort.SIZE_BIG -> videos.sortedByDescending { it.size }
        Sort.DURATION -> videos.sortedByDescending { it.durationMs }
    }

    fun searchVideos(videos: List<VideoItem>, query: String): List<VideoItem> {
        val q = query.trim().lowercase(Locale.US)
        if (q.isEmpty()) return videos
        return videos.filter {
            it.title.lowercase(Locale.US).contains(q) ||
                it.folder.lowercase(Locale.US).contains(q)
        }
    }

    /** Volume percent 0..200 -> LoudnessEnhancer gain in millibels (100%=0, 200%≈+602mB). */
    fun boostGainMb(percent: Int): Int {
        val p = percent.coerceIn(100, 200)
        // 20*log10(p/100) dB, in millibels
        return (2000 * kotlin.math.log10(p / 100.0)).toInt()
    }

    fun isNewer(remoteCode: Int, localCode: Int): Boolean = remoteCode > localCode

    /**
     * PiP aspect ratio (width to height) from the real video size, clamped to
     * Android's allowed PiP range (about 1:2.39 .. 2.39:1). Rotation 90/270
     * swaps width/height. Unknown size falls back to 16:9.
     */
    fun pipAspect(width: Int, height: Int, rotationDegrees: Int = 0): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 16 to 9
        val swap = rotationDegrees == 90 || rotationDegrees == 270
        val w = if (swap) height else width
        val h = if (swap) width else height
        val ratio = w.toDouble() / h.toDouble()
        return when {
            ratio > 2.39 -> 239 to 100
            ratio < 1.0 / 2.39 -> 100 to 239
            else -> w to h
        }
    }

    /** Display title for an externally opened video URI path segment. */
    fun titleFromPathSegment(segment: String?): String {
        val s = segment?.substringAfterLast('/')?.trim().orEmpty()
        return s.ifBlank { "Video" }
    }

    fun folderName(relativePath: String?, fallback: String): String {
        val p = relativePath?.trim()?.trim('/') ?: return fallback
        if (p.isEmpty()) return fallback
        return p.substringAfterLast('/').ifBlank { fallback }
    }
}

data class VideoItem(
    val id: Long,
    val uriString: String,
    val title: String,
    val folder: String,
    val durationMs: Long,
    val size: Long,
    val width: Int,
    val height: Int,
    val dateAdded: Long
)
