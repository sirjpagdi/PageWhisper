package com.pagewhisper.app.discover

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.util.concurrent.ConcurrentHashMap

/**
 * A site the person added under Discover > Sources. One class serves every site: the [layout] says how its addresses look, and
 * the page parsing finds novels by the shape of their links, not by site-specific CSS names. Each added site is its own instance,
 * with its own request spacing and its own failures, so one site never affects another.
 *
 * Only the chapter the person opens is fetched. A bot check, CAPTCHA, sign-in or paywall is reported, never bypassed.
 */
class SiteSource(
    override val id: String,
    override val displayName: String,
    private val origin: String,
    private val layout: Layout,
    override val adultsOnly: Boolean = false,
    private val http: HttpGateway = OkHttpGateway,
) : NovelSource {
    override val homeUrl = "$origin/"
    private val host = Html.host(origin)
    override val capabilities = setOf(
        SourceCapability.SEARCH, SourceCapability.LATEST, SourceCapability.COMPLETED, SourceCapability.TRENDING, SourceCapability.METADATA,
        SourceCapability.CHAPTER_LIST, SourceCapability.CHAPTER_TEXT, SourceCapability.SOURCE_LINKS,
    )
    override val accessNote = "You added this site. A chapter is fetched only when you open it, and kept on your phone. Check the site's terms before reading. " +
        "If it shows a bot check, PageWhisper stops and offers the original site; it never tries to get around one."

    @Volatile private var searchMode = 0
    private val listChoice = ConcurrentHashMap<BrowseKind, Int>()

    // ---------------------------------------------------------------- requests

    private suspend fun fetch(url: String, what: String): String = Challenge.check(http.get(url), "$displayName $what")

    private fun searchUrl(key: String, q: String, page: Int? = null): String =
        "$origin/search".toHttpUrl().newBuilder().addQueryParameter(key, q).apply { if (page != null) addQueryParameter("page", page.toString()) }.build().toString()

    /** Sites differ in how their search box sends the words. The styles are tried in turn and the one that works is remembered. */
    override suspend fun search(query: String, page: Int): SourcePage<NovelSearchResult> {
        val q = query.trim()
        val tries: List<suspend () -> HttpReply> = listOf(
            { http.get(searchUrl("keyword", q, page)) },
            { http.get(searchUrl("searchkey", q)) },
            { http.postForm("$origin/search", mapOf("searchkey" to q)) },
        )
        var last: SourceException? = null
        for (i in (listOf(searchMode) + tries.indices).distinct()) {
            try {
                val res = parseListHtml(Challenge.check(tries[i](), "$displayName search"), "$origin/search", if (i == 0) page else 1)
                searchMode = i
                return res
            } catch (e: SourceException) {
                if (e.kind != FailureKind.PARSE && e.kind != FailureKind.HTTP) throw e
                last = e // this style does not suit the site: try the next
            }
        }
        throw last ?: SourceException(FailureKind.PARSE, "$displayName: search page not understood.")
    }

    private fun listPaths(kind: BrowseKind): List<String> = when (layout) {
        is Layout.SlugHtml -> when (kind) {
            BrowseKind.TRENDING -> listOf("hot-novel", "most-popular")
            BrowseKind.LATEST -> listOf("latest-release-novel")
            BrowseKind.COMPLETED -> listOf("completed-novel")
        }
        is Layout.Prefixed -> when (kind) {
            BrowseKind.TRENDING -> listOf("sort/hot", "sort/most-popular")
            BrowseKind.LATEST -> listOf("sort/updates", "sort/latest-release")
            BrowseKind.COMPLETED -> listOf("sort/complete", "sort/completed-novel")
        }
    }

    override suspend fun browse(kind: BrowseKind, page: Int): SourcePage<NovelSearchResult> {
        val paths = listPaths(kind)
        var last: SourceException? = null
        for (i in (listOf(listChoice[kind] ?: 0) + paths.indices).distinct()) {
            val path = paths.getOrNull(i) ?: continue
            val urls = if (page <= 1) listOf("$origin/$path") else listOf("$origin/$path?page=$page", "$origin/$path/$page")
            for (u in urls) {
                try {
                    val res = parseListHtml(fetch(u, "list"), u, page)
                    listChoice[kind] = i
                    return res
                } catch (e: SourceException) {
                    if (e.kind != FailureKind.PARSE && e.kind != FailureKind.HTTP) throw e
                    last = e
                }
            }
        }
        throw last ?: SourceException(FailureKind.PARSE, "$displayName: list page not understood.")
    }

    override suspend fun metadata(novelId: String): NovelMetadata {
        val url = novelUrl(novelId)
        return parseNovelHtml(fetch(url, "novel page"), url, novelId)
    }

    override suspend fun chapters(novelId: String, page: Int): SourcePage<NovelChapter> {
        val url = novelUrl(novelId) + (if (page > 1) "?page=$page&per-page=50" else "")
        return parseChaptersHtml(fetch(url, "chapter list"), url, novelId, page)
    }

    override suspend fun chapterText(url: String): ChapterText {
        if (layout.chapterSlug(url, host) == null) throw SourceException(FailureKind.UNSUPPORTED, "That is not a chapter address of $displayName.")
        return parseChapterHtml(fetch(url, "chapter"), url)
    }

    override fun novelIdForUrl(url: String): String? = layout.pageSlug(url, host) ?: layout.chapterSlug(url, host)
    override fun novelUrl(novelId: String) = layout.novelUrl(origin, novelId)

    // ---------------------------------------------------------------- parsing (public so tests can feed pages directly)

    private fun lastPage(doc: Document): Int = doc.select("ul.pagination a[href], .pagination a[href], .page a[href], .paging a[href]").mapNotNull { a ->
        Regex("[?&]page=(\\d+)").find(a.attr("href"))?.groupValues?.get(1)?.toIntOrNull() ?: Regex("/(\\d+)/?$").find(a.attr("href"))?.groupValues?.get(1)?.toIntOrNull()
    }.maxOrNull() ?: 1

    fun parseListHtml(html: String, base: String, page: Int): SourcePage<NovelSearchResult> {
        val doc = Jsoup.parse(html, base)
        val scopes = listOf(".list-truyen", "#list-page", ".col-truyen-main", ".ul-list1", ".list-novel", ".col-content", "main")
        val items = Html.novelLinks(doc, base, scopes) { layout.pageSlug(it, host) }.map {
            NovelSearchResult(id, it.slug, it.title, it.url, it.cover, Html.clean(it.block?.selectFirst(".author")?.text()).ifEmpty { null }, Html.latestChapterOf(it.block) ?: Html.summaryOf(it.block))
        }
        if (items.isEmpty()) Html.unrecognisedList(displayName, doc, html)?.let { throw it }
        return SourcePage(items, page, lastPage(doc) > page)
    }

    fun parseNovelHtml(html: String, base: String, slug: String): NovelMetadata {
        val doc = Jsoup.parse(html, base)
        val title = listOf("h1", "h3.title", ".title", "h2").firstNotNullOfOrNull { sel -> Html.clean(doc.selectFirst(sel)?.text()).takeIf { it.isNotEmpty() } }
            ?: throw SourceException(FailureKind.PARSE, "$displayName: no title on the novel page.")
        val rows = doc.select(".info div, .item, .txt li, .m-imgtxt li, .book-info li").map { Html.clean(it.text()) }
        fun field(name: String): String =
            rows.firstNotNullOfOrNull { Regex("^$name[s]?\\s*:?\\s*(.+)$", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }.orEmpty()
        val genres = doc.select("a[href*=genre]").map { Html.clean(it.text()) }.filter { it.isNotEmpty() }.distinct()
            .ifEmpty { field("Genre").split(",").map { it.trim() }.filter { it.isNotEmpty() } }
        val synopsis = doc.selectFirst(".desc-text, .m-desc .inner, .txt .inner, [itemprop=description], .summary, .description, .desc")?.let { Html.paragraphs(it) }.orEmpty()
        val cover = Html.img(base, doc.selectFirst(".book img, .books img, .pic img, .m-imgtxt img, img[itemprop=image], .cover img, img.cover"))
        return NovelMetadata(
            providerId = id, novelId = slug, title = title, url = novelUrl(slug),
            altTitles = field("Alternative").split(",", ";").map { it.trim() }.filter { it.isNotEmpty() },
            authors = field("Author").split(",").map { it.trim() }.filter { it.isNotEmpty() },
            synopsis = synopsis, coverUrl = cover, status = field("Status"), genres = genres,
            links = listOf(SourceLink("Original page", novelUrl(slug))),
        )
    }

    fun parseChaptersHtml(html: String, base: String, slug: String, page: Int): SourcePage<NovelChapter> {
        val doc = Jsoup.parse(html, base)
        val items = ArrayList<NovelChapter>()
        for (a in doc.select("a[href]")) {
            val url = Html.abs(base, a.attr("href")) ?: continue
            if (layout.chapterSlug(url, host) != slug) continue
            val t = Html.clean(a.attr("title").ifEmpty { a.text() })
            if (t.isEmpty()) continue
            items.add(NovelChapter(Html.chapterNumber(t, url), t, url))
        }
        return SourcePage(items.distinctBy { it.url }, page, lastPage(doc) > page)
    }

    fun parseChapterHtml(html: String, base: String): ChapterText {
        val doc = Jsoup.parse(html, base)
        val box = doc.selectFirst("#chr-content, #chapter-content, .chapter-c, #chapter-c, .chapter-content, .reading-content, #article, .txt #article, article .content")
            ?: throw SourceException(FailureKind.PARSE, "$displayName: no chapter text found on the page.")
        val body = Html.paragraphs(box)
        if (body.length < 40) throw SourceException(FailureKind.PARSE, "$displayName: the chapter text is empty.")
        val title = listOf(".chr-title", "a.chapter-title", ".chapter-title", "h1.tit", ".tit", "h2", "h1").firstNotNullOfOrNull { sel -> Html.clean(doc.selectFirst(sel)?.text()).takeIf { it.isNotEmpty() } }
            ?: Html.clean(doc.title())
        return ChapterText(
            title = title, body = body,
            nextUrl = Html.abs(base, doc.selectFirst("a#next_chap:not(.disabled), a#next_url, a.next_chap, a[rel=next]")?.attr("href")).orEmpty(),
            prevUrl = Html.abs(base, doc.selectFirst("a#prev_chap:not(.disabled), a#prev_url, a.prev_chap, a[rel=prev]")?.attr("href")).orEmpty(),
        )
    }
}
