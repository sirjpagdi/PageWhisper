package com.pagewhisper.app.discover

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * novelfull.net. HTML parsing; the CSS selectors below are best-effort and UNVERIFIED against the live site (see
 * docs/PROVIDERS.md). When a page does not parse, the call fails with PARSE and the Discover screen offers "Open original source".
 * The site says its content is collected from public sources and puts copyright responsibility on users, so the original
 * address is always kept and shown, and only the chapter the user opens is fetched.
 */
class NovelFullSource(private val http: HttpGateway = OkHttpGateway) : NovelSource {
    override val id = "novelfull"
    override val displayName = "NovelFull"
    override val homeUrl = "https://novelfull.net/"
    override val capabilities = setOf(
        SourceCapability.SEARCH, SourceCapability.LATEST, SourceCapability.COMPLETED, SourceCapability.TRENDING, SourceCapability.METADATA,
        SourceCapability.CHAPTER_LIST, SourceCapability.CHAPTER_TEXT, SourceCapability.SOURCE_LINKS,
    )
    override val accessNote = "Chapter text is fetched one chapter at a time, only when you open it, and kept on your phone. The site collects content from public sources and does not claim rights for you to republish it."

    companion object {
        private val RESERVED = setOf("genre", "search", "most-popular", "hot-novel", "completed-novel", "latest-release-novel", "list", "user", "login", "register", "contact", "dmca", "privacy", "terms")
        private val LIST_ROW = ".list-truyen .row, .list.list-truyen .row"
        private val CONTENT = "#chr-content, #chapter-content, .chapter-c, #chapter-c"

        fun parseList(html: String, base: String, page: Int): SourcePage<NovelSearchResult> {
            val doc = Jsoup.parse(html, base)
            val items = Html.novelLinks(doc, base, listOf(".list-truyen", "#list-page", ".col-truyen-main", "main"), { novelPageSlug(it) }).map {
                NovelSearchResult("novelfull", it.slug, it.title, it.url, it.cover, Html.clean(it.block?.selectFirst(".author")?.text()).ifEmpty { null }, Html.summaryOf(it.block), Html.ratingOf(it.block), Html.reviewsOf(it.block))
            }
            if (items.isEmpty()) Html.unrecognisedList("NovelFull", doc, html)?.let { throw it }
            return SourcePage(items, page, hasNext(doc, page))
        }

        /** A novel's own page: one path segment ending in .html. Chapters (two segments) and menu pages do not match. */
        fun novelPageSlug(url: String): String? = if (Html.segments(url).size == 1) novelIdForUrlStatic(url) else null

        /** Highest page number the pagination links to, or 1. */
        fun lastPage(doc: Document): Int =
            doc.select("ul.pagination a[href], .pagination a[href]").mapNotNull { Regex("[?&]page=(\\d+)").find(it.attr("href"))?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 1

        private fun hasNext(doc: Document, page: Int) = lastPage(doc) > page

        fun parseNovel(html: String, base: String, slug: String): NovelMetadata {
            val doc = Jsoup.parse(html, base)
            val title = Html.clean(doc.selectFirst("h3.title, .books .desc h3, h1")?.text()).ifEmpty { throw SourceException(FailureKind.PARSE, "NovelFull: no title on the novel page.") }
            val info = LinkedHashMap<String, String>()
            for (d in doc.select(".info > div, .info div")) {
                val label = Html.clean(d.selectFirst("h3")?.text()).trimEnd(':').lowercase()
                if (label.isEmpty()) continue
                val value = Html.clean(d.ownText().ifEmpty { d.select("a, span").joinToString(", ") { it.text() } })
                info.putIfAbsent(label, value)
            }
            val genres = doc.select(".info a[href*=/genre/]").map { Html.clean(it.text()) }.filter { it.isNotEmpty() }.distinct()
            val synopsis = doc.selectFirst(".desc-text, [itemprop=description]")?.let { Html.paragraphs(it) }.orEmpty()
            val cover = Html.img(base, doc.selectFirst(".book img, .books img, img[itemprop=image]"))
            return NovelMetadata(
                providerId = "novelfull", novelId = slug, title = title, url = "https://novelfull.net/$slug.html",
                authors = info["author"]?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
                synopsis = synopsis, coverUrl = cover, status = info["status"].orEmpty(), genres = genres, rating = Html.ratingOf(doc), reviews = Html.reviewsOf(doc),
                links = listOf(SourceLink("Original page", "https://novelfull.net/$slug.html")),
            )
        }

        fun parseChapters(html: String, base: String, slug: String, page: Int): SourcePage<NovelChapter> {
            val doc = Jsoup.parse(html, base)
            val items = ArrayList<NovelChapter>()
            for (a in doc.select("ul.list-chapter li a[href], #list-chapter a[href]")) {
                val url = Html.abs(base, a.attr("href")) ?: continue
                if (novelIdForUrlStatic(url) != slug) continue
                val t = Html.clean(a.attr("title").ifEmpty { a.text() })
                if (t.isEmpty()) continue
                items.add(NovelChapter(Html.chapterNumber(t, url), t, url))
            }
            return SourcePage(items.distinctBy { it.url }, page, lastPage(doc) > page)
        }

        fun parseChapterText(html: String, base: String): ChapterText {
            val doc = Jsoup.parse(html, base)
            val box = doc.selectFirst(CONTENT) ?: throw SourceException(FailureKind.PARSE, "NovelFull: no chapter text found on the page.")
            val body = Html.paragraphs(box)
            if (body.length < 40) throw SourceException(FailureKind.PARSE, "NovelFull: the chapter text is empty.")
            val title = Html.clean(doc.selectFirst(".chr-title, a.chapter-title, .chapter-title")?.text()).ifEmpty { Html.clean(doc.title()) }
            return ChapterText(
                title = title, body = body,
                nextUrl = Html.abs(base, doc.selectFirst("a#next_chap:not(.disabled), a.next_chap")?.attr("href")).orEmpty(),
                prevUrl = Html.abs(base, doc.selectFirst("a#prev_chap:not(.disabled), a.prev_chap")?.attr("href")).orEmpty(),
            )
        }

        fun slugOf(url: String): String? = novelIdForUrlStatic(url)

        fun novelIdForUrlStatic(url: String): String? {
            if (Html.host(url) != "novelfull.net") return null
            val seg = Html.segments(url)
            if (seg.isEmpty()) return null
            val first = seg[0].removeSuffix(".html")
            if (first in RESERVED || first.isEmpty()) return null
            return when {
                seg.size == 1 && seg[0].endsWith(".html") -> first
                seg.size >= 2 && seg.last().endsWith(".html") -> first
                else -> null
            }
        }
    }

    private suspend fun fetchPage(url: String, what: String): String = Challenge.check(http.get(url), what)

    override suspend fun search(query: String, page: Int): SourcePage<NovelSearchResult> {
        val url = "https://novelfull.net/search".toHttpUrl().newBuilder().addQueryParameter("keyword", query.trim()).addQueryParameter("page", page.toString()).build()
        return parseList(fetchPage(url.toString(), "NovelFull search"), url.toString(), page)
    }

    override suspend fun browse(kind: BrowseKind, page: Int): SourcePage<NovelSearchResult> {
        val path = when (kind) { BrowseKind.LATEST -> "latest-release-novel"; BrowseKind.COMPLETED -> "completed-novel"; BrowseKind.TRENDING -> "hot-novel" }
        val url = "https://novelfull.net/$path?page=$page"
        return parseList(fetchPage(url, "NovelFull list"), url, page)
    }

    override suspend fun metadata(novelId: String): NovelMetadata {
        val url = novelUrl(novelId)
        return parseNovel(fetchPage(url, "NovelFull novel"), url, novelId)
    }

    override suspend fun chapters(novelId: String, page: Int): SourcePage<NovelChapter> {
        val url = "${novelUrl(novelId)}?page=$page&per-page=50"
        return parseChapters(fetchPage(url, "NovelFull chapters"), url, novelId, page)
    }

    override suspend fun chapterText(url: String): ChapterText {
        if (novelIdForUrl(url) == null) throw SourceException(FailureKind.UNSUPPORTED, "That is not a NovelFull chapter address.")
        return parseChapterText(fetchPage(url, "NovelFull chapter"), url)
    }

    override fun novelIdForUrl(url: String) = novelIdForUrlStatic(url)
    override fun novelUrl(novelId: String) = "https://novelfull.net/$novelId.html"
}
