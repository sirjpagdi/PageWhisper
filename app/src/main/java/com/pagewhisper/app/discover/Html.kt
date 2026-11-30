package com.pagewhisper.app.discover

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Document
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

    private val PLACEHOLDER = Regex("(placeholder|blank|loading|lazy|spacer|1x1|no[-_]?image)", RegexOption.IGNORE_CASE)

    /** The image address of an <img> that may be lazy loaded (data-* attributes, srcset). A placeholder in plain src is skipped. */
    fun img(base: String, e: Element?): String? {
        if (e == null) return null
        for (a in listOf("data-src", "data-original", "data-lazy-src", "data-cfsrc", "data-lazy", "data-srcset", "srcset", "src")) {
            var v = e.attr(a).trim()
            if (v.isEmpty()) continue
            if (a.endsWith("srcset")) v = v.split(",").first().trim().substringBefore(" ")
            val u = abs(base, v) ?: continue
            if (a == "src" && PLACEHOLDER.containsMatchIn(u)) continue
            return u
        }
        return null
    }

    private val BG = Regex("url\\(['\"]?([^'\")]+)['\"]?\\)")

    /** A cover set as a CSS background (style or data-bg) inside [root], for sites that do not use <img>. */
    fun background(base: String, root: Element?): String? {
        if (root == null) return null
        for (e in listOf(root) + root.select("[style*=url(], [data-bg], [data-background]")) {
            val raw = e.attr("data-bg").ifEmpty { e.attr("data-background") }
            if (raw.isNotEmpty()) abs(base, raw)?.let { return it }
            BG.find(e.attr("style"))?.groupValues?.get(1)?.let { u -> abs(base, u)?.let { return it } }
        }
        return null
    }

    /** One novel found on a list page. */
    data class NovelLink(val slug: String, val url: String, val title: String, val cover: String?, val block: Element?)

    /**
     * Finds the novels on a list page by the shape of their links ([slugOf] gives a novel's id for a novel-page address, or
     * null), not by CSS class names, which differ between sites and change. The cover is looked for inside the novel's own
     * links first, then in the smallest surrounding block that holds links to that novel only. [scopes] are tried in order
     * so a page's sidebar lists are skipped when the main list can be told apart.
     */
    fun novelLinks(doc: Document, base: String, scopes: List<String>, slugOf: (String) -> String?): List<NovelLink> {
        fun collect(root: Element): List<NovelLink> {
            val groups = LinkedHashMap<String, MutableList<Element>>()
            val urls = HashMap<String, String>()
            for (a in root.select("a[href]")) {
                val u = abs(base, a.attr("href")) ?: continue
                val slug = slugOf(u) ?: continue
                groups.getOrPut(slug) { mutableListOf() }.add(a)
                urls.putIfAbsent(slug, u)
            }
            return groups.mapNotNull { (slug, anchors) ->
                val title = anchors.map { clean(it.attr("title")) }.firstOrNull { it.isNotEmpty() }
                    ?: anchors.map { clean(it.text()) }.firstOrNull { it.isNotEmpty() && !it.startsWith("chapter", ignoreCase = true) }
                    ?: anchors.map { clean(it.selectFirst("img")?.attr("alt")) }.firstOrNull { it.isNotEmpty() }
                    ?: return@mapNotNull null
                var cover = anchors.firstNotNullOfOrNull { img(base, it.selectFirst("img")) ?: background(base, it) }
                var block: Element? = anchors[0].parent()
                var p: Element? = anchors[0].parent()
                var up = 0
                while (p != null && up < 6) {
                    val distinct = p.select("a[href]").mapNotNull { abs(base, it.attr("href")) }.mapNotNull(slugOf).toSet()
                    if (distinct.size > 1) break
                    block = p
                    if (cover == null) cover = img(base, p.selectFirst("img")) ?: background(base, p)
                    p = p.parent(); up++
                }
                NovelLink(slug, urls.getValue(slug), title.take(200), cover, block)
            }
        }
        for (sel in scopes) {
            val el = doc.selectFirst(sel) ?: continue
            val r = collect(el)
            if (r.isNotEmpty()) return r
        }
        return collect(doc)
    }

    private val SUMMARY = Regex("((?:full|ongoing|completed)\\s*-\\s*)?\\d[\\d,]*\\s+chapters?", RegexOption.IGNORE_CASE)

    private val RATING_FRACTION = Regex("(\\d(?:\\.\\d+)?)\\s*/\\s*(5|10)\\b")
    private val RATING_WORD = Regex("(?:rating|rated|score)\\D{0,12}(\\d(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
    private val REVIEW_COUNT = Regex("(\\d[\\d,.]*[kKmM]?)\\s*(?:reviews?|ratings?|votes?)\\b", RegexOption.IGNORE_CASE)

    private fun to5(v: Double, scale: Int): Double? {
        val r = if (scale == 10 || (scale == 0 && v > 5.0)) v / 2.0 else v
        return r.takeIf { it in 0.1..5.0 }?.let { Math.round(it * 10.0) / 10.0 }
    }

    /** "1.2k" -> 1200; plain numbers with commas; null if unreadable. */
    fun count(raw: String): Int? {
        val t = raw.trim().lowercase().replace(",", "")
        val mult = when { t.endsWith("k") -> 1_000.0; t.endsWith("m") -> 1_000_000.0; else -> 1.0 }
        return t.trimEnd('k', 'm').toDoubleOrNull()?.let { (it * mult).toInt() }?.takeIf { it > 0 }
    }

    /** A rating on a 0-5 scale from a result block or novel page: microdata, data attributes, "4.5/5", "Rating: 4.5". Null when none shows. */
    fun ratingOf(root: Element?): Double? {
        if (root == null) return null
        root.selectFirst("[itemprop=ratingValue]")?.let { e -> (e.attr("content").ifEmpty { e.text() }).toDoubleOrNull()?.let { v -> to5(v, 0)?.let { return it } } }
        root.selectFirst("[data-rating], [data-score]")?.let { e -> (e.attr("data-rating").ifEmpty { e.attr("data-score") }).toDoubleOrNull()?.let { v -> to5(v, 0)?.let { return it } } }
        val t = clean(root.text())
        RATING_FRACTION.find(t)?.let { m -> to5(m.groupValues[1].toDouble(), m.groupValues[2].toInt())?.let { return it } }
        RATING_WORD.find(t)?.let { m -> to5(m.groupValues[1].toDouble(), 0)?.let { return it } }
        return null
    }

    /** Number of reviews or ratings from a result block or novel page, or null. Views are not reviews and are ignored. */
    fun reviewsOf(root: Element?): Int? {
        if (root == null) return null
        root.selectFirst("[itemprop=reviewCount], [itemprop=ratingCount]")?.let { e -> count(e.attr("content").ifEmpty { e.text() })?.let { return it } }
        return REVIEW_COUNT.find(clean(root.text()))?.let { count(it.groupValues[1]) }
    }

    /** A short line such as "Full - 3954 chapters" taken from a result's block, or null. */
    fun summaryOf(block: Element?): String? = block?.let { SUMMARY.find(clean(it.text()))?.value?.trim() }

    /**
     * Called when a list page produced no novels. If the page itself says nothing matched, that is a normal empty result (null).
     * Otherwise the page was not understood: the error says what was seen so the parser can be corrected.
     */
    fun unrecognisedList(name: String, doc: Document, html: String): SourceException? {
        val t = doc.text().lowercase().take(30_000)
        if (listOf("no result", "not found", "no novel", "nothing found", "0 result", "did not match", "no matches", "no match").any { it in t }) return null
        val sample = doc.select("a[href]").mapNotNull { abs(doc.location().ifEmpty { "https://x.invalid/" }, it.attr("href")) }
            .map { it.removePrefix("https://").removePrefix("http://") }.filter { "#" !in it && "/genre" !in it }.distinct().drop(6).take(6)
        val links = doc.select("a[href]").size
        return SourceException(
            FailureKind.PARSE,
            "$name: the page loaded (title “${clean(doc.title()).take(60)}”, ${html.length / 1000} KB, $links links) but no novels were recognised." +
                if (sample.isEmpty()) "" else " Sample links: " + sample.joinToString(", "),
        )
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
