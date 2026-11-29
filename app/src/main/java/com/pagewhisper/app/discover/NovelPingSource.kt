package com.pagewhisper.app.discover

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * novelping.com. Addresses (confirmed on the live home page): novel /book/{slug}, chapter /book/{slug}/{chapter-slug},
 * lists /sort/{updates|hot|complete|popular}. The search address and every CSS selector are best-effort and UNVERIFIED
 * (see docs/PROVIDERS.md). The site's terms allow reading and browsing but require copying and redistribution to follow
 * copyright law, so PageWhisper only fetches the chapter the user opens, for that user's own device.
 */
class NovelPingSource(private val http: HttpGateway = OkHttpGateway) : NovelSource {
    override val id = "novelping"
    override val displayName = "NovelPing"
    override val homeUrl = "https://novelping.com/"
    override val capabilities = setOf(
        SourceCapability.SEARCH, SourceCapability.LATEST, SourceCapability.COMPLETED, SourceCapability.METADATA,
        SourceCapability.CHAPTER_LIST, SourceCapability.CHAPTER_TEXT, SourceCapability.SOURCE_LINKS,
    )
    override val accessNote = "Chapter text is fetched one chapter at a time, only when you open it, for reading on your phone. The site's terms require that copying and sharing respect copyright; PageWhisper never shares text."

    companion object {
        private val CONTENT = "#chr-content, #chapter-content, .chapter-content, .reading-content, article .content"

        fun parseList(html: String, base: String, page: Int): SourcePage<NovelSearchResult> {
            val doc = Jsoup.parse(html, base)
            val out = LinkedHashMap<String, NovelSearchResult>()
            // Every link to /book/{slug} that carries a title. Covers and extra lines are read from the surrounding block.
            for (a in doc.select("a[href*=/book/]")) {
                val url = Html.abs(base, a.attr("href")) ?: continue
                val slug = bookSlug(url) ?: continue
                if (Html.segments(url).size != 2) continue // novel pages only, not chapters
                val title = Html.clean(a.attr("title").ifEmpty { a.text() })
                if (title.isEmpty()) continue
                if (slug in out) continue
                val block = a.parents().firstOrNull { it.select("a[href*=/book/]").size <= 3 && it.tagName() in listOf("li", "div", "article", "tr") } ?: a.parent()
                val summary = Html.clean(block?.selectFirst(".chapter-text, .label-title, .chapter, .text-info")?.text()).ifEmpty { null }
                out[slug] = NovelSearchResult("novelping", slug, title.take(200), url, Html.img(base, block?.selectFirst("img")), null, summary)
            }
            return SourcePage(out.values.toList(), page, nextExists(doc, page))
        }

        fun lastPage(doc: Document): Int =
            doc.select(".pagination a[href], ul.pagination a[href]").mapNotNull { Regex("[?&]page=(\\d+)").find(it.attr("href"))?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 1

        private fun nextExists(doc: Document, page: Int) = lastPage(doc) > page

        fun parseNovel(html: String, base: String, slug: String): NovelMetadata {
            val doc = Jsoup.parse(html, base)
            val title = Html.clean(doc.selectFirst("h1, h3.title, .title")?.text()).ifEmpty { throw SourceException(FailureKind.PARSE, "NovelPing: no title on the novel page.") }
            val info = LinkedHashMap<String, String>()
            for (d in doc.select(".info > div, .info div, .book-info li")) {
                val label = Html.clean(d.selectFirst("h3, strong, b, .label")?.text()).trimEnd(':').lowercase()
                if (label.isEmpty()) continue
                val value = Html.clean(d.ownText().ifEmpty { d.select("a, span").joinToString(", ") { it.text() } })
                info.putIfAbsent(label, value)
            }
            val genres = doc.select("a[href*=/novelping-genres/]").map { Html.clean(it.text()) }.filter { it.isNotEmpty() }.distinct()
            val synopsis = doc.selectFirst(".desc-text, [itemprop=description], .summary, .description")?.let { Html.paragraphs(it) }.orEmpty()
            return NovelMetadata(
                providerId = "novelping", novelId = slug, title = title, url = "https://novelping.com/book/$slug",
                authors = info["author"]?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
                synopsis = synopsis, coverUrl = Html.img(base, doc.selectFirst(".book img, img[itemprop=image], .cover img, img.cover")),
                status = info["status"].orEmpty(), genres = genres,
                links = listOf(SourceLink("Original page", "https://novelping.com/book/$slug")),
            )
        }

        fun parseChapters(html: String, base: String, slug: String, page: Int): SourcePage<NovelChapter> {
            val doc = Jsoup.parse(html, base)
            val items = ArrayList<NovelChapter>()
            for (a in doc.select("ul.list-chapter a[href], #list-chapter a[href], .chapter-list a[href], a[href*='/book/$slug/']")) {
                val url = Html.abs(base, a.attr("href")) ?: continue
                val seg = Html.segments(url)
                if (seg.size != 3 || seg[0] != "book" || seg[1] != slug) continue
                val t = Html.clean(a.attr("title").ifEmpty { a.text() })
                if (t.isEmpty()) continue
                items.add(NovelChapter(Html.chapterNumber(t, url), t, url))
            }
            return SourcePage(items.distinctBy { it.url }, page, lastPage(doc) > page)
        }

        fun parseChapterText(html: String, base: String): ChapterText {
            val doc = Jsoup.parse(html, base)
            val box = doc.selectFirst(CONTENT) ?: throw SourceException(FailureKind.PARSE, "NovelPing: no chapter text found on the page.")
            val body = Html.paragraphs(box)
            if (body.length < 40) throw SourceException(FailureKind.PARSE, "NovelPing: the chapter text is empty.")
            val title = Html.clean(doc.selectFirst(".chr-title, .chapter-title, h2, h1")?.text()).ifEmpty { Html.clean(doc.title()) }
            return ChapterText(
                title = title, body = body,
                nextUrl = Html.abs(base, doc.selectFirst("a#next_chap:not(.disabled), a[rel=next]")?.attr("href")).orEmpty(),
                prevUrl = Html.abs(base, doc.selectFirst("a#prev_chap:not(.disabled), a[rel=prev]")?.attr("href")).orEmpty(),
            )
        }

        fun bookSlug(url: String): String? {
            if (Html.host(url) != "novelping.com") return null
            val seg = Html.segments(url)
            return if (seg.size >= 2 && seg[0] == "book") seg[1] else null
        }
    }

    private suspend fun fetchPage(url: String, what: String): String = Challenge.check(http.get(url), what)

    override suspend fun search(query: String, page: Int): SourcePage<NovelSearchResult> {
        val url = "https://novelping.com/search".toHttpUrl().newBuilder().addQueryParameter("keyword", query.trim()).addQueryParameter("page", page.toString()).build().toString()
        return parseList(fetchPage(url, "NovelPing search"), url, page)
    }

    override suspend fun browse(kind: BrowseKind, page: Int): SourcePage<NovelSearchResult> {
        val url = "https://novelping.com/sort/${if (kind == BrowseKind.LATEST) "updates" else "complete"}?page=$page"
        return parseList(fetchPage(url, "NovelPing list"), url, page)
    }

    override suspend fun metadata(novelId: String): NovelMetadata {
        val url = novelUrl(novelId)
        return parseNovel(fetchPage(url, "NovelPing novel"), url, novelId)
    }

    override suspend fun chapters(novelId: String, page: Int): SourcePage<NovelChapter> {
        val url = "${novelUrl(novelId)}?page=$page"
        return parseChapters(fetchPage(url, "NovelPing chapters"), url, novelId, page)
    }

    override suspend fun chapterText(url: String): ChapterText {
        if (novelIdForUrl(url) == null) throw SourceException(FailureKind.UNSUPPORTED, "That is not a NovelPing chapter address.")
        return parseChapterText(fetchPage(url, "NovelPing chapter"), url)
    }

    override fun novelIdForUrl(url: String) = bookSlug(url)
    override fun novelUrl(novelId: String) = "https://novelping.com/book/$novelId"
}
