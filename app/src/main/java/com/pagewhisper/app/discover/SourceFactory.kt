package com.pagewhisper.app.discover

import com.pagewhisper.app.model.UserSource
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Turns what the person typed into a safe site address, and saved site entries into live sources. */
object SourceFactory {
    const val MAX_SOURCES = 6
    private val ID_OK = Regex("^[A-Za-z0-9._-]{1,60}$")
    private val IPV4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

    /**
     * A stable id from the host's first label ("example.com" -> "example"). The same site always gets the same id, so novels saved
     * from it keep working if the site is removed and added again. If that label is taken, the whole host is used.
     */
    fun idFor(host: String, taken: Set<String>): String {
        val h = host.removePrefix("www.").lowercase()
        val first = h.substringBefore('.').filter { it.isLetterOrDigit() || it == '-' }.ifEmpty { "site" }.take(40)
        return if (first !in taken) first else h.replace('.', '-').take(60)
    }

    /** "example.com", "https://www.example.com/x?y" -> "https://www.example.com". Null for anything that is not a plain public https site. */
    fun originOf(input: String): String? {
        var t = input.trim()
        if (t.isEmpty() || t.length > 200 || t.any { it.isWhitespace() }) return null
        if (!t.contains("://")) t = "https://$t"
        val u = t.toHttpUrlOrNull() ?: return null
        if (u.scheme != "https" || u.port != 443) return null
        val h = u.host.lowercase()
        if (!h.contains('.') || IPV4.matches(h) || ':' in h) return null
        if (h == "localhost" || h.endsWith(".local") || h.endsWith(".internal") || h.endsWith(".lan") || h.endsWith(".home")) return null
        return "https://$h"
    }

    fun create(u: UserSource): NovelSource? {
        val layout = Layout.parse(u.layout) ?: return null
        return SiteSource(u.id, u.name, u.origin, layout, u.adult)
    }

    /** Drops invalid or duplicate entries and keeps at most [MAX_SOURCES]. Used whenever settings are loaded or saved. */
    fun clean(list: List<UserSource>): List<UserSource> {
        val out = ArrayList<UserSource>()
        for (s in list) {
            if (out.size >= MAX_SOURCES) break
            val origin = originOf(s.origin) ?: continue
            if (!ID_OK.matches(s.id) || Layout.parse(s.layout) == null) continue
            if (out.any { it.id == s.id || it.origin == origin }) continue
            out.add(s.copy(origin = origin, name = s.name.trim().take(24).ifEmpty { Html.host(origin) }))
        }
        return out
    }
}
