package com.pagewhisper.app.discover

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup

/**
 * freewebnovel.com. The site asks visitors to be 18 or older, so this provider is marked [adultsOnly] and is off until the
 * user confirms in Discover. It sits behind bot protection (our own check from a plain client was refused): every call goes
 * through [Challenge.check], which reports BLOCKED, and PageWhisper then offers "Open original source". There is no
 * workaround here by design. Address shapes and CSS selectors are best-effort and UNVERIFIED (see docs/PROVIDERS.md).
 */
class FreeWebNovelSource(private val http: HttpGateway = OkHttpGateway) : NovelSource {
    override val id = "freewebnovel"
    override val displayName = "FreeWebNovel"
    override val homeUrl = "https://freewebnovel.com/"
    override val adultsOnly = true
    override val capabilities = setOf(
        SourceCapability.SEARCH, SourceCapability.LATEST, SourceCapability.COMPLETED, SourceCapability.TRENDING, SourceCapability.METADATA,
        SourceCapability.CHAPTER_LIST, SourceCapability.CHAPTER_TEXT, SourceCapability.SOURCE_LINKS,
    )
    override val accessNote = "18+ site. If it shows a bot check, PageWhisper stops and offers the original site instead; it never tries to get around it. Chapters are fetched one at a time, only when you open them."

    companion object {
        private val CONTENT = "#article, .txt #article, #chapter-content, .chapter-content"

        fun parseList(html: String, base: String, page: Int): SourcePage<NovelSearchResult> {
            val doc = Jsoup.parse(html, base)
            val items = Html.novelLinks(doc, base, listOf(".ul-list1", ".list-novel", ".col-content", "main"), { novelPageSlug(it) }).map {
                NovelSearchResult("freewebnovel", it.slug, it.title, it.url, it.cover, null, Html.summaryOf(it.block), Html.ratingOf(it.block), Html.reviewsOf(it.block))
            }
            if (items.isEmpty()) Html.unrecognisedList("FreeWebNovel", doc, html)?.let { throw it }
            val more = doc.select(".page a[href], .pagination a[href]").any { a ->
                val m = Regex("/(\\d+)/?$").find(a.attr("href"))?.groupValues?.get(1)?.toIntOrNull() ?: Regex("[?&]page=(\\d+)").find(a.attr("href"))?.groupValues?.get(1)?.toIntOrNull()
                m != null && m > page
            }
            return SourcePage(items, page, more)
        }

        /** A novel's own page: /novel/{slug}. Chapters (three segments) do not match. */
        fun novelPageSlug(url: String): String? = if (Html.segments(url).size == 2) slugOf(url) else null

        fun parseNovel(html: String, base: String, slug: String): NovelMetadata {
            val doc = Jsoup.parse(html, base)
            val title = Html.clean(doc.selectFirst("h1.tit, .m-desc h1, h1")?.text())
            if (title.isEmpty()) throw SourceException(FailureKind.PARSE, "FreeWebNovel: no title on the novel page.")
            val rows = doc.select(".item, .txt li, .m-imgtxt li").map { Html.clean(it.text()) }
            fun field(name: String): String =
                rows.firstNotNullOfOrNull { Regex("^$name[s]?\\s*:?\\s*(.+)$", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }.orEmpty()
            val genres = doc.select("a[href*=/genre/], a[href*=/genres/]").map { Html.clean(it.text()) }.filter { it.isNotEmpty() }.distinct()
            val synopsis = doc.selectFirst(".m-desc .inner, .txt .inner, [itemprop=description], .desc")?.let { Html.paragraphs(it) }.orEmpty()
            return NovelMetadata(
                providerId = "freewebnovel", novelId = slug, title = title, url = "https://freewebnovel.com/novel/$slug",
                altTitles = field("Alternative").split(",", ";").map { it.trim() }.filter { it.isNotEmpty() },
                authors = field("Author").split(",").map { it.trim() }.filter { it.isNotEmpty() },
                synopsis = synopsis, coverUrl = Html.img(base, doc.selectFirst(".pic img, .m-imgtxt img, img[itemprop=image]")),
                status = field("Status"), genres = genres, rating = Html.ratingOf(doc), reviews = Html.reviewsOf(doc),
                links = listOf(SourceLink("Original page", "https://freewebnovel.com/novel/$slug")),
            )
        }

        fun parseChapters(html: String, base: String, slug: String, page: Int): SourcePage<NovelChapter> {
            val doc = Jsoup.parse(html, base)
            val items = ArrayList<NovelChapter>()
            for (a in doc.select("a[href*='/novel/$slug/']")) {
                val url = Html.abs(base, a.attr("href")) ?: continue
                val seg = Html.segments(url)
                if (seg.size != 3 || seg[0] != "novel" || seg[1] != slug) continue
                val t = Html.clean(a.attr("title").ifEmpty { a.text() })
                if (t.isEmpty()) continue
                items.add(NovelChapter(Html.chapterNumber(t, url), t, url))
            }
            return SourcePage(items.distinctBy { it.url }, page, false)
        }

        fun parseChapterText(html: String, base: String): ChapterText {
            val doc = Jsoup.parse(html, base)
            val box = doc.selectFirst(CONTENT) ?: throw SourceException(FailureKind.PARSE, "FreeWebNovel: no chapter text found on the page.")
            val body = Html.paragraphs(box)
            if (body.length < 40) throw SourceException(FailureKind.PARSE, "FreeWebNovel: the chapter text is empty.")
            val title = Html.clean(doc.selectFirst("h1.tit, .tit, h1")?.text()).ifEmpty { Html.clean(doc.title()) }
            return ChapterText(
                title = title, body = body,
                nextUrl = Html.abs(base, doc.selectFirst("a#next_url, a[rel=next]")?.attr("href")).orEmpty(),
                prevUrl = Html.abs(base, doc.selectFirst("a#prev_url, a[rel=prev]")?.attr("href")).orEmpty(),
            )
        }

        fun slugOf(url: String): String? {
            if (Html.host(url) != "freewebnovel.com") return null
            val seg = Html.segments(url)
            return if (seg.size >= 2 && seg[0] == "novel") seg[1] else null
        }
    }

    private suspend fun get(url: String, what: String): String = Challenge.check(http.get(url), what)

    /** Search is tried as the form post the site's search box sends, then as a plain GET; a page that is not understood moves on to the next try. */
    override suspend fun search(query: String, page: Int): SourcePage<NovelSearchResult> {
        val q = query.trim()
        var last: SourceException? = null
        for (attempt in 0..1) {
            try {
                val reply = if (attempt == 0) http.postForm("https://freewebnovel.com/search", mapOf("searchkey" to q))
                else http.get("https://freewebnovel.com/search".toHttpUrl().newBuilder().addQueryParameter("searchkey", q).build().toString())
                return parseList(Challenge.check(reply, "FreeWebNovel search"), "https://freewebnovel.com/search", 1)
            } catch (e: SourceException) {
                if (e.kind != FailureKind.PARSE) throw e
                last = e
            }
        }
        throw last ?: SourceException(FailureKind.PARSE, "FreeWebNovel: search page not understood.")
    }

    override suspend fun browse(kind: BrowseKind, page: Int): SourcePage<NovelSearchResult> {
        val path = when (kind) { BrowseKind.LATEST -> "sort/latest-release"; BrowseKind.COMPLETED -> "sort/completed-novel"; BrowseKind.TRENDING -> "sort/most-popular" }
        val url = "https://freewebnovel.com/$path" + if (page > 1) "/$page" else ""
        return parseList(get(url, "FreeWebNovel list"), url, page)
    }

    override suspend fun metadata(novelId: String): NovelMetadata {
        val url = novelUrl(novelId)
        return parseNovel(get(url, "FreeWebNovel novel"), url, novelId)
    }

    override suspend fun chapters(novelId: String, page: Int): SourcePage<NovelChapter> {
        val url = novelUrl(novelId)
        return parseChapters(get(url, "FreeWebNovel chapters"), url, novelId, page)
    }

    override suspend fun chapterText(url: String): ChapterText {
        if (novelIdForUrl(url) == null) throw SourceException(FailureKind.UNSUPPORTED, "That is not a FreeWebNovel chapter address.")
        return parseChapterText(get(url, "FreeWebNovel chapter"), url)
    }

    override fun novelIdForUrl(url: String) = slugOf(url)
    override fun novelUrl(novelId: String) = "https://freewebnovel.com/novel/$novelId"
}
