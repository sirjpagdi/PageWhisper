package com.pagewhisper.app.discover

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl

/** Details of one volume: its releases (print, digital, audio) and where they are listed. */
data class BookDetail(
    val bookId: String,
    val title: String,
    val description: String,
    val coverUrl: String?,
    val altTitles: List<String>,
    val authors: List<String>,
    val publishers: List<String>,
    val releases: List<ReleaseInfo>,
    val url: String,
)

/**
 * RanobeDB, through its official read-only API (https://ranobedb.org/api/docs/v0). Metadata only: RanobeDB hosts no
 * reading material, so there is no chapter list and no chapter text. Non-commercial use; at most 60 requests a minute
 * (the gateway keeps to 50). Data is licensed ODbL / DbCL, so the source link is always shown.
 */
class RanobeDbSource(private val http: HttpGateway = OkHttpGateway) : NovelSource {
    override val id = "ranobedb"
    override val displayName = "RanobeDB"
    override val homeUrl = "https://ranobedb.org/"
    override val capabilities = setOf(SourceCapability.SEARCH, SourceCapability.METADATA, SourceCapability.SOURCE_LINKS)
    override val accessNote = "Metadata from RanobeDB's official API (non-commercial, ODbL data). RanobeDB has no chapters to read; use the release links."

    companion object {
        const val API = "https://ranobedb.org/api/v0"
        /** UNVERIFIED: the API documents only the image file name. This host is the one RanobeDB's pages use as far as known. If wrong, covers are simply missing. */
        const val IMAGE_BASE = "https://images.ranobedb.org/"
        const val PAGE_SIZE = 24
        private val parser = Json { isLenient = true; ignoreUnknownKeys = true }

        // ----- JSON helpers: every field may be missing or null -----
        private fun JsonElement?.obj(): JsonObject? = this as? JsonObject
        private fun JsonElement?.arr(): JsonArray = (this as? JsonArray) ?: JsonArray(emptyList())
        private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString || it.contentOrNull != null }?.contentOrNull?.takeIf { it != "null" }
        private fun JsonElement?.long(): Long? = (this as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() }
        private fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull

        /** "20190210" -> "2019-02-10"; unknown parts (99) are dropped; "" when unknown. */
        fun formatDate(n: Long?): String {
            if (n == null || n <= 0L) return ""
            val s = n.toString().padStart(8, '0')
            if (s.length != 8) return s
            val y = s.substring(0, 4); val m = s.substring(4, 6); val d = s.substring(6, 8)
            if (y == "9999") return ""
            if (m == "99" || m == "00") return y
            if (d == "99" || d == "00") return "$y-$m"
            return "$y-$m-$d"
        }

        fun imageUrl(img: JsonElement?): String? {
            val o = img.obj() ?: return null
            if (o["nsfw"].bool() == true) return null // never show a flagged cover in the list
            val f = o["filename"].str()?.takeIf { it.isNotBlank() } ?: return null
            return IMAGE_BASE + f
        }

        private fun titleOf(o: JsonObject): String =
            o["title"].str()?.takeIf { it.isNotBlank() } ?: o["romaji"].str()?.takeIf { it.isNotBlank() } ?: o["title_orig"].str().orEmpty()

        fun parseSearch(json: String): SourcePage<NovelSearchResult> {
            val root = parse(json)
            val items = root["series"].arr().mapNotNull { e ->
                val o = e.obj() ?: return@mapNotNull null
                if (o["hidden"].bool() == true) return@mapNotNull null
                val sid = o["id"].long()?.toString() ?: return@mapNotNull null
                val title = titleOf(o).ifBlank { return@mapNotNull null }
                val books = o["c_num_books"].long()
                val orig = o["title_orig"].str()?.takeIf { it.isNotBlank() && it != title }
                NovelSearchResult(
                    providerId = "ranobedb", novelId = sid, title = title, url = "https://ranobedb.org/series/$sid",
                    coverUrl = imageUrl(o["book"].obj()?.get("image")),
                    summary = listOfNotNull("Light novel series", books?.let { "$it volume" + if (it == 1L) "" else "s" }, orig).joinToString(" · "),
                )
            }
            val page = root["currentPage"].long()?.toInt() ?: 1
            val total = root["totalPages"].long()?.toInt() ?: page
            return SourcePage(items, page, page < total)
        }

        fun parseSeries(json: String): NovelMetadata {
            val o = parse(json)
            val sid = o["id"].long()?.toString() ?: throw SourceException(FailureKind.PARSE, "RanobeDB: the series has no id.")
            val title = titleOf(o).ifBlank { "Untitled series" }
            val tags = o["tags"].arr().mapNotNull { it.obj() }
            val genres = tags.filter { it["ttype"].str() == "genre" }.mapNotNull { it["name"].str() }
            val otherTags = tags.filter { it["ttype"].str() != "genre" }.mapNotNull { it["name"].str() }
            val alt = LinkedHashSet<String>()
            o["titles"].arr().mapNotNull { it.obj()?.get("title").str() }.forEach { alt.add(it) }
            listOf(o["title_orig"].str(), o["romaji"].str(), o["romaji_orig"].str()).filterNotNull().forEach { alt.add(it) }
            o["aliases"].str()?.lines()?.forEach { if (it.isNotBlank()) alt.add(it.trim()) }
            alt.remove(title)
            val staff = o["staff"].arr().mapNotNull { it.obj() }
            val authors = staff.filter { it["role_type"].str() == "author" }.mapNotNull { it["name"].str() }.distinct()
            val publishers = o["publishers"].arr().mapNotNull { it.obj()?.get("name").str() }.distinct()
            val volumes = o["books"].arr().mapNotNull { e ->
                val b = e.obj() ?: return@mapNotNull null
                val bid = b["id"].long()?.toString() ?: return@mapNotNull null
                VolumeInfo(bid, titleOf(b), formatDate(b["c_release_date"].long()), imageUrl(b["image"]))
            }
            val links = ArrayList<SourceLink>()
            links.add(SourceLink("RanobeDB", "https://ranobedb.org/series/$sid"))
            o["web_novel"].str()?.takeIf { it.startsWith("http") }?.let { links.add(SourceLink("Web novel", it)) }
            val desc = o["description"].str()?.takeIf { it.isNotBlank() } ?: o["book_description"].obj()?.get("description").str().orEmpty()
            return NovelMetadata(
                providerId = "ranobedb", novelId = sid, title = title, url = "https://ranobedb.org/series/$sid",
                altTitles = alt.toList(), authors = authors, synopsis = desc.trim(),
                coverUrl = volumes.firstNotNullOfOrNull { it.coverUrl },
                status = o["publication_status"].str().orEmpty(), genres = genres, tags = otherTags,
                publishers = publishers, links = links, volumes = volumes, chapterCount = null,
            )
        }

        fun parseBook(json: String): BookDetail {
            val o = parse(json)
            val bid = o["id"].long()?.toString() ?: throw SourceException(FailureKind.PARSE, "RanobeDB: the book has no id.")
            val editionStaff = o["editions"].arr().mapNotNull { it.obj() }.flatMap { it["staff"].arr().mapNotNull { s -> s.obj() } }
            val releases = o["releases"].arr().mapNotNull { e ->
                val r = e.obj() ?: return@mapNotNull null
                if (r["hidden"].bool() == true) return@mapNotNull null
                val links = listOf("Website" to r["website"].str(), "BookWalker" to r["bookwalker"].str(), "Amazon" to r["amazon"].str(), "Rakuten" to r["rakuten"].str())
                    .mapNotNull { (l, u) -> u?.takeIf { it.startsWith("http") }?.let { SourceLink(l, it) } }
                ReleaseInfo(
                    title = titleOf(r), date = formatDate(r["release_date"].long()), format = r["format"].str().orEmpty(),
                    language = r["lang"].str().orEmpty(), isbn13 = r["isbn13"].str(), links = links,
                )
            }
            return BookDetail(
                bookId = bid, title = titleOf(o), description = o["description"].str().orEmpty().trim(), coverUrl = imageUrl(o["image"]),
                altTitles = o["titles"].arr().mapNotNull { it.obj()?.get("title").str() }.distinct(),
                authors = editionStaff.filter { it["role_type"].str() == "author" }.mapNotNull { it["name"].str() }.distinct(),
                publishers = o["publishers"].arr().mapNotNull { it.obj()?.get("name").str() }.distinct(),
                releases = releases, url = "https://ranobedb.org/book/$bid",
            )
        }

        private fun parse(json: String): JsonObject =
            try { parser.parseToJsonElement(json) as? JsonObject ?: throw SourceException(FailureKind.PARSE, "RanobeDB: unexpected answer.") }
            catch (e: SourceException) { throw e }
            catch (e: Exception) { throw SourceException(FailureKind.PARSE, "RanobeDB: the answer is not valid JSON.", e) }
    }

    private suspend fun getJson(path: String, params: Map<String, String> = emptyMap(), what: String): String {
        val url = "$API$path".toHttpUrl().newBuilder().apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }.build().toString()
        return Challenge.check(http.get(url, mapOf("Accept" to "application/json")), what)
    }

    override suspend fun search(query: String, page: Int): SourcePage<NovelSearchResult> =
        parseSearch(getJson("/series", mapOf("q" to query.trim(), "page" to page.toString(), "limit" to PAGE_SIZE.toString(), "sort" to "Relevance desc"), "RanobeDB search"))

    override suspend fun metadata(novelId: String): NovelMetadata {
        require(novelId.all { it.isDigit() }) { "bad RanobeDB id" }
        return parseSeries(getJson("/series/$novelId", what = "RanobeDB series"))
    }

    /** Volume details with releases and listed links (one request, on demand). */
    suspend fun book(bookId: String): BookDetail {
        require(bookId.all { it.isDigit() }) { "bad RanobeDB id" }
        return parseBook(getJson("/book/$bookId", what = "RanobeDB book"))
    }

    override fun novelIdForUrl(url: String): String? {
        if (Html.host(url) != "ranobedb.org") return null
        val seg = Html.segments(url)
        return if (seg.size >= 2 && seg[0] == "series" && seg[1].all { it.isDigit() }) seg[1] else null
    }

    override fun novelUrl(novelId: String) = "https://ranobedb.org/series/$novelId"
}
