package com.pagewhisper.app.discover

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Element

/** Small helpers shared by providers. Nothing here knows about any one website. */
object Html {
    private val WS = Regex("\\s+")

    fun host(u: String): String = u.toHttpUrlOrNull()?.host?.removePrefix("www.") ?: ""

    /** Path segments of an address, empty ones dropped. */
    fun segments(u: String): List<String> = u.toHttpUrlOrNull()?.pathSegments?.filter { it.isNotEmpty() } ?: emptyList()

    fun clean(s: String?): String = (s ?: "").replace('\u00a0', ' ').replace(WS, " ").trim()

    /** An absolute https address from a possibly relative one; null for blank, data: and javascript: values. */
    fun abs(base: String, href: String?): String? {
        val h = href?.trim().orEmpty()
        if (h.isEmpty() || h.startsWith("data:") || h.startsWith("javascript:") || h.startsWith("#")) return null
        val resolved = base.toHttpUrlOrNull()?.resolve(h)?.toString() ?: return null
        return resolved.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }

    /** The image address of an <img> that may be lazy loaded. */
    fun img(base: String, e: Element?): String? {
        if (e == null) return null
        for (a in listOf("data-src", "data-original", "data-lazy-src", "src")) {
            abs(base, e.attr(a))?.let { return it }
        }
        return null
    }

    /** The first number in a text such as "Chapter 12.5: Title" or "Full - 3954 chapters"; null if none. */
    fun firstNumber(s: String): Double? = Regex("(\\d+(?:\\.\\d+)?)").find(s)?.groupValues?.get(1)?.toDoubleOrNull()

    /** The chapter number of a title like "Chapter 12: ..." or "Ch. 12". Falls back to the last number of the address. */
    fun chapterNumber(title: String, url: String): Double? {
        Regex("(?:chapter|ch\\.?|episode|ep\\.?)\\s*#?\\s*(\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE).find(title)?.let { return it.groupValues[1].toDoubleOrNull() }
        val last = segments(url).lastOrNull() ?: return null
        return Regex("(\\d+)(?!.*\\d)").find(last)?.groupValues?.get(1)?.toDoubleOrNull()
    }

    /** Paragraph text of a chapter container: one line per <p>/<br> block, with site chrome (scripts, ads, nav) removed. */
    fun paragraphs(root: Element): String {
        val c = root.clone()
        c.select("script, style, iframe, ins, noscript, form, nav, .ads, .ad, [class*=advert], [id*=advert], [class*=ads-], .chapter-nav, .nav-links, button").remove()
        c.select("br").forEach { it.after("\n") }
        c.select("p, div, h1, h2, h3, h4, li").forEach { it.append("\n") }
        return c.wholeText().lines().map { clean(it) }.filter { it.isNotEmpty() }.joinToString("\n\n")
    }
}
