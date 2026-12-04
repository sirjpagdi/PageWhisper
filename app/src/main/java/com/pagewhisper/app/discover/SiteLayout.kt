package com.pagewhisper.app.discover

import org.jsoup.Jsoup

/**
 * How a site lays out its addresses. PageWhisper ships with no site; the person adds sites, and the app recognises which of
 * these layouts a site uses by looking at the links on its home page. A site that matches neither cannot be added.
 */
sealed class Layout(val code: String, val label: String) {
    /** The novel id for a novel's own page, or null. */
    abstract fun pageSlug(url: String, host: String): String?
    /** The novel id for one of a novel's chapters, or null. */
    abstract fun chapterSlug(url: String, host: String): String?
    abstract fun novelUrl(origin: String, slug: String): String

    /** Novel page /{name}.html, chapters /{name}/{chapter}.html */
    data object SlugHtml : Layout("html", "Layout A  (/name.html)") {
        private val RESERVED = setOf(
            "genre", "genres", "search", "list", "user", "login", "register", "contact", "dmca", "privacy", "terms", "about", "faq",
            "sitemap", "tos", "disclaimer", "copyright", "most-popular", "hot-novel", "completed-novel", "latest-release-novel", "index", "home",
        )
        private val SLUG = Regex("^[A-Za-z0-9][A-Za-z0-9._~%-]{0,150}$")

        override fun pageSlug(url: String, host: String): String? {
            if (Html.host(url) != host) return null
            val seg = Html.segments(url)
            if (seg.size != 1 || !seg[0].endsWith(".html")) return null
            val s = seg[0].removeSuffix(".html")
            return s.takeIf { it.lowercase() !in RESERVED && SLUG.matches(it) }
        }

        override fun chapterSlug(url: String, host: String): String? {
            if (Html.host(url) != host) return null
            val seg = Html.segments(url)
            if (seg.size < 2 || !seg.last().endsWith(".html")) return null
            return seg[0].takeIf { it.lowercase() !in RESERVED && SLUG.matches(it) }
        }

        override fun novelUrl(origin: String, slug: String) = "$origin/$slug.html"
    }

    /** Novel page /{prefix}/{name}, chapters /{prefix}/{name}/{chapter} */
    data class Prefixed(val prefix: String) : Layout("path:$prefix", "Layout B  (/$prefix/name)") {
        private val SLUG = Regex("^[A-Za-z0-9][A-Za-z0-9._~%-]{0,150}$")

        override fun pageSlug(url: String, host: String): String? {
            if (Html.host(url) != host) return null
            val seg = Html.segments(url)
            return if (seg.size == 2 && seg[0] == prefix && SLUG.matches(seg[1])) seg[1] else null
        }

        override fun chapterSlug(url: String, host: String): String? {
            if (Html.host(url) != host) return null
            val seg = Html.segments(url)
            return if (seg.size == 3 && seg[0] == prefix && SLUG.matches(seg[1])) seg[1] else null
        }

        override fun novelUrl(origin: String, slug: String) = "$origin/$prefix/$slug"
    }

    companion object {
        private val PREFIX_OK = Regex("^[a-z0-9-]{2,24}$")

        fun parse(code: String): Layout? = when {
            code == "html" -> SlugHtml
            code.startsWith("path:") -> code.removePrefix("path:").takeIf { PREFIX_OK.matches(it) }?.let { Prefixed(it) }
            else -> null
        }
    }
}

/** Works out a site's [Layout] from its home page. Needs a few novel links and at least one chapter link of the same shape. */
object SiteDetector {
    data class Found(val layout: Layout, val novels: Int)

    const val MIN_NOVELS = 5

    private val NOT_A_NOVEL_PREFIX = Regex("genre|tag|author|categor|search|sort|list|user|page|news|blog|rank|login|regist|contact|about|privacy|term|dmca|static|asset|wp-|feed|chapter|api|ajax", RegexOption.IGNORE_CASE)

    fun detect(origin: String, html: String): Found? {
        val host = Html.host(origin)
        val base = "$origin/"
        val urls = Jsoup.parse(html, base).select("a[href]").mapNotNull { Html.abs(base, it.attr("href")) }.filter { Html.host(it) == host }.distinct()
        val found = ArrayList<Found>()

        fun consider(l: Layout) {
            val pages = urls.mapNotNull { l.pageSlug(it, host) }.toSet()
            val chapters = urls.count { l.chapterSlug(it, host) != null }
            if (pages.size >= MIN_NOVELS && chapters >= 1) found.add(Found(l, pages.size))
        }
        consider(Layout.SlugHtml)
        val prefixes = urls.mapNotNull { Html.segments(it).firstOrNull() }.distinct().filter { it.length in 2..24 && !NOT_A_NOVEL_PREFIX.containsMatchIn(it) }
        for (p in prefixes) Layout.parse("path:$p")?.let { consider(it) }
        return found.maxByOrNull { it.novels }
    }
}
