package com.nayoncodex.cineplay

import android.content.Context
import android.content.SharedPreferences

class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.getSharedPreferences("cineplay", Context.MODE_PRIVATE)

    var preferredAudioLang: String?
        get() = sp.getString("audio_lang", null)
        set(v) = sp.edit().putString("audio_lang", v).apply()

    var preferredSubLang: String?
        get() = sp.getString("sub_lang", null)
        set(v) = sp.edit().putString("sub_lang", v).apply()

    var subtitlesOn: Boolean
        get() = sp.getBoolean("subs_on", true)
        set(v) = sp.edit().putBoolean("subs_on", v).apply()

    var backgroundPlay: Boolean
        get() = sp.getBoolean("bg_play", false)
        set(v) = sp.edit().putBoolean("bg_play", v).apply()

    var boostPercent: Int
        get() = sp.getInt("boost_pct", 100)
        set(v) = sp.edit().putInt("boost_pct", v.coerceIn(100, 200)).apply()

    var sortName: String
        get() = sp.getString("sort", Logic.Sort.DATE_NEW.name) ?: Logic.Sort.DATE_NEW.name
        set(v) = sp.edit().putString("sort", v).apply()

    var lastUpdateCheck: Long
        get() = sp.getLong("last_update_check", 0)
        set(v) = sp.edit().putLong("last_update_check", v).apply()

    fun savePosition(uri: String, posMs: Long, durationMs: Long) {
        val e = sp.edit()
        if (durationMs > 0 && posMs > durationMs - 10_000) e.remove("pos_$uri")
        else if (posMs > 5_000) e.putLong("pos_$uri", posMs)
        else e.remove("pos_$uri") // restarted from beginning: drop stale resume
        e.apply()
    }

    fun position(uri: String): Long = sp.getLong("pos_$uri", 0)

    fun addRecent(uri: String, title: String) {
        val list = recent().filter { it.first != uri }.toMutableList()
        list.add(0, uri to title)
        val trimmed = list.take(30)
        sp.edit().putString("recent", trimmed.joinToString("\n") { "${it.first}\t${it.second}" }).apply()
    }

    fun recent(): List<Pair<String, String>> {
        val raw = sp.getString("recent", "") ?: ""
        if (raw.isEmpty()) return emptyList()
        return raw.split("\n").mapNotNull {
            val p = it.split("\t", limit = 2)
            if (p.size == 2) p[0] to p[1] else null
        }
    }

    /** Last playlist, so the background-play notification can reopen the player
     *  even if Android killed the process meanwhile. */
    fun savePlaylist(uris: List<String>, titles: List<String>, index: Int) {
        sp.edit()
            .putString("pl_uris", uris.joinToString("\n"))
            .putString("pl_titles", titles.joinToString("\n") { it.replace("\n", " ") })
            .putInt("pl_index", index)
            .apply()
    }

    fun playlist(): Triple<List<String>, List<String>, Int>? {
        val u = sp.getString("pl_uris", "") ?: ""
        if (u.isEmpty()) return null
        val uris = u.split("\n")
        val titles = (sp.getString("pl_titles", "") ?: "").split("\n")
        return Triple(uris, titles, sp.getInt("pl_index", 0))
    }

    fun toggleFavorite(uri: String): Boolean {
        val set = favorites().toMutableSet()
        val now = if (set.contains(uri)) { set.remove(uri); false } else { set.add(uri); true }
        sp.edit().putStringSet("favorites", set).apply()
        return now
    }

    fun isFavorite(uri: String): Boolean = favorites().contains(uri)
    fun favorites(): Set<String> = sp.getStringSet("favorites", emptySet()) ?: emptySet()
}
