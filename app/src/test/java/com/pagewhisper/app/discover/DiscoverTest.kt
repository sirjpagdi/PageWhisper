package com.pagewhisper.app.discover

import com.pagewhisper.app.data.BackupCore
import com.pagewhisper.app.model.AppSettings
import com.pagewhisper.app.model.Novel
import com.pagewhisper.app.model.PronSet
import com.pagewhisper.app.model.ReadingStyle
import com.pagewhisper.app.model.UserSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * NOTE: every page below is a SYNTHETIC fixture written for these tests, on made-up ".example" sites. They check PageWhisper's own
 * logic. They do not prove that any real site matches.
 */
class DiscoverTest {
    private val A = "https://site-a.example"
    private val B = "https://site-b.example"

    private class Fake(
        override val id: String, private val results: List<NovelSearchResult> = emptyList(),
        private val fail: SourceException? = null, private val waitMs: Long = 0,
    ) : NovelSource {
        override val displayName = id
        override val homeUrl = "https://$id.example/"
        override val capabilities = setOf(SourceCapability.SEARCH)
        override val accessNote = ""
        override suspend fun search(query: String, page: Int): SourcePage<NovelSearchResult> {
            if (waitMs > 0) delay(waitMs)
            fail?.let { throw it }
            return SourcePage(results, page, false)
        }
        override suspend fun metadata(novelId: String): NovelMetadata = unsupported("x")
        override fun novelIdForUrl(url: String): String? = null
        override fun novelUrl(novelId: String) = ""
    }

    /** A gateway that answers from a function and counts requests. */
    private class Gw(val answer: (String, String?) -> HttpReply) : HttpGateway {
        val requests = ArrayList<String>()
        override suspend fun get(url: String, headers: Map<String, String>): HttpReply { requests.add("GET $url"); return answer(url, null) }
        override suspend fun postForm(url: String, form: Map<String, String>): HttpReply { requests.add("POST $url"); return answer(url, form.toString()) }
    }

    private fun ok(body: String, url: String = "https://x/") = HttpReply(200, body, url, emptyMap())
    private fun hit(p: String, id: String, title: String) = NovelSearchResult(p, id, title, "https://$p.example/$id")
    private fun siteA(gw: HttpGateway = Gw { u, _ -> ok("") }) = SiteSource("sa", "Site A", A, Layout.SlugHtml, false, gw)
    private fun siteB(gw: HttpGateway = Gw { u, _ -> ok("") }, adult: Boolean = false) = SiteSource("sb", "Site B", B, Layout.Prefixed("book"), adult, gw)

    // ---------- engine ----------
    @Test fun oneSiteFailingDoesNotStopTheOthers() = runBlocking {
        val sources = listOf(
            Fake("a", listOf(hit("a", "1", "Same Title"))),
            Fake("b", fail = SourceException(FailureKind.BLOCKED, "bot check")),
            Fake("c", listOf(hit("c", "9", "Same Title"))),
        )
        val updates = DiscoverEngine.run(sources) { s, p -> s.search("x", p) }.toList()
        val final = updates.filter { it.state !is ProviderState.Loading }.associateBy { it.providerId }
        assertTrue(final["a"]!!.state is ProviderState.Done)
        assertTrue(final["c"]!!.state is ProviderState.Done)
        assertEquals(FailureKind.BLOCKED, (final["b"]!!.state as ProviderState.Failed).kind)
    }

    @Test fun slowSiteTimesOutAloneAndFastOnesStillAnswer() = runBlocking {
        val sources = listOf(Fake("fast", listOf(hit("fast", "1", "T"))), Fake("slow", waitMs = 5_000))
        val updates = DiscoverEngine.run(sources, timeoutMs = 100) { s, p -> s.search("x", p) }.toList()
        val final = updates.filter { it.state !is ProviderState.Loading }.associateBy { it.providerId }
        assertTrue(final["fast"]!!.state is ProviderState.Done)
        assertTrue(final["slow"]!!.state is ProviderState.Failed)
    }

    @Test fun equalTitlesFromDifferentSitesAreNotMerged() {
        val merged = DiscoverEngine.merge(listOf(hit("a", "1", "Same Title")), listOf(hit("c", "9", "Same Title"), hit("a", "1", "Same Title")))
        assertEquals(listOf("a", "c"), merged.map { it.providerId })
    }

    @Test fun networkDropIsRetriedOnceButBotChecksAreNot() = runBlocking {
        var n = 0
        val ok = DiscoverEngine.withRetry { n++; if (n == 1) throw SourceException(FailureKind.NETWORK, "drop") else "ok" }
        assertEquals("ok", ok); assertEquals(2, n)
        var m = 0
        try { DiscoverEngine.withRetry<String> { m++; throw SourceException(FailureKind.BLOCKED, "bot") }; throw AssertionError() } catch (e: SourceException) { assertEquals(FailureKind.BLOCKED, e.kind) }
        assertEquals(1, m)
    }

    // ---------- limiter and challenge ----------
    @Test fun limiterKeepsToItsCeilingPerMinute() {
        val l = RequestLimiter(minIntervalMs = 0, maxPerWindow = 50)
        for (i in 0 until 50) { assertEquals(0L, l.waitFor(i * 10L)); l.record(i * 10L) }
        assertTrue(l.waitFor(600) > 0)
        assertEquals(0L, l.waitFor(60_000 + 1))
    }

    @Test fun limiterSpacesRequests() {
        val l = RequestLimiter(minIntervalMs = 1200)
        l.record(1000)
        assertEquals(700L, l.waitFor(1500))
    }

    @Test fun botChecksAreReportedNotBypassed() {
        val body = "<html><title>Just a moment...</title><div id=\"challenge-platform\"></div></html>"
        val r = HttpReply(403, body, "https://x/", mapOf("cf-mitigated" to "challenge"))
        try { Challenge.check(r, "t"); throw AssertionError("expected BLOCKED") } catch (e: SourceException) { assertEquals(FailureKind.BLOCKED, e.kind) }
        assertEquals("ok", Challenge.check(ok("ok"), "t"))
        try { Challenge.check(HttpReply(429, "", "https://x/", emptyMap()), "t"); throw AssertionError() } catch (e: SourceException) { assertEquals(FailureKind.RATE_LIMITED, e.kind) }
    }

    // ---------- layouts and detection ----------
    @Test fun layoutAddressRules() {
        val h = "site-a.example"
        assertEquals("my-novel", Layout.SlugHtml.pageSlug("$A/my-novel.html", h))
        assertEquals("my-novel", Layout.SlugHtml.chapterSlug("$A/my-novel/chapter-3-x.html", h))
        assertNull(Layout.SlugHtml.pageSlug("$A/genre/Action", h))
        assertNull(Layout.SlugHtml.pageSlug("$A/about.html", h))
        assertNull(Layout.SlugHtml.pageSlug("https://site-a.example.evil.example/x.html", h))
        val p = Layout.Prefixed("book")
        assertEquals("x-1", p.pageSlug("$B/book/x-1", "site-b.example"))
        assertEquals("x-1", p.chapterSlug("$B/book/x-1/chapter-5", "site-b.example"))
        assertNull(p.pageSlug("$B/book/x-1/chapter-5", "site-b.example"))
        assertNull(p.pageSlug("$B/other/x-1", "site-b.example"))
        assertEquals(Layout.Prefixed("novel"), Layout.parse("path:novel"))
        assertNull(Layout.parse("path:Bad Prefix!"))
        assertEquals(Layout.SlugHtml, Layout.parse("html"))
    }

    private fun home(vararg hrefs: String) = "<html><body>" + hrefs.joinToString("") { "<a href=\"$it\">x</a>" } + "</body></html>"

    @Test fun detectorRecognisesBothLayoutsFromAHomePage() {
        val a = home("/n1.html", "/n2.html", "/n3.html", "/n4.html", "/n5.html", "/n1/chapter-9.html", "/genre/Action", "/about.html")
        val fa = SiteDetector.detect(A, a)!!
        assertEquals(Layout.SlugHtml, fa.layout); assertEquals(5, fa.novels)
        val b = home("/book/n1", "/book/n2", "/book/n3", "/book/n4", "/book/n5", "/book/n1/chapter-2", "/genres/a", "/genres/b")
        assertEquals(Layout.Prefixed("book"), SiteDetector.detect(B, b)!!.layout)
    }

    @Test fun detectorRejectsMenusAndThinPages() {
        // lots of /genre/x links are a menu, not novels
        assertNull(SiteDetector.detect(B, home("/genre/a", "/genre/b", "/genre/c", "/genre/d", "/genre/e", "/genre/f", "/genre/f/page-2")))
        // too few novels, or no chapter link of the same shape
        assertNull(SiteDetector.detect(B, home("/book/n1", "/book/n2", "/book/n1/chapter-1")))
        assertNull(SiteDetector.detect(B, home("/book/n1", "/book/n2", "/book/n3", "/book/n4", "/book/n5")))
        // other hosts' links do not count
        assertNull(SiteDetector.detect(B, home("https://other.example/book/n1", "https://other.example/book/n2", "https://other.example/book/n3", "https://other.example/book/n4", "https://other.example/book/n5", "https://other.example/book/n1/c")))
    }

    // ---------- adding a site: addresses, ids, the six-site limit ----------
    @Test fun addressesMustBePlainPublicHttps() {
        assertEquals("https://example.com", SourceFactory.originOf("example.com"))
        assertEquals("https://www.example.com", SourceFactory.originOf("https://www.Example.com/some/page?x=1"))
        assertNull(SourceFactory.originOf("http://example.com"))
        assertNull(SourceFactory.originOf("https://127.0.0.1"))
        assertNull(SourceFactory.originOf("https://localhost"))
        assertNull(SourceFactory.originOf("https://router.local"))
        assertNull(SourceFactory.originOf("https://example.com:8443"))
        assertNull(SourceFactory.originOf("https://exa mple.com"))
        assertNull(SourceFactory.originOf("nodots"))
        assertNull(SourceFactory.originOf(""))
    }

    @Test fun idsAreStableAndDoNotCollide() {
        assertEquals("example", SourceFactory.idFor("www.example.com", emptySet()))
        assertEquals("example", SourceFactory.idFor("example.com", emptySet()))
        assertEquals("example-net", SourceFactory.idFor("example.net", setOf("example")))
    }

    @Test fun savedSitesAreCleanedAndLimitedToSix() {
        fun us(i: Int) = UserSource("s$i", "S$i", "https://s$i.example", "html")
        val cleaned = SourceFactory.clean((1..9).map { us(it) } + UserSource("s1", "dup", "https://other.example", "html"))
        assertEquals(6, cleaned.size)
        assertEquals(6, AppSettings(sources = (1..9).map { us(it) }).sanitized().sources.size)
        assertTrue(SourceFactory.clean(listOf(UserSource("a", "A", "http://a.example", "html"))).isEmpty())          // not https
        assertTrue(SourceFactory.clean(listOf(UserSource("a b", "A", "https://a.example", "html"))).isEmpty())       // bad id
        assertTrue(SourceFactory.clean(listOf(UserSource("a", "A", "https://a.example", "weird"))).isEmpty())        // bad layout
        assertEquals(1, SourceFactory.clean(listOf(us(1), UserSource("zz", "same host", "https://s1.example", "html"))).size)
    }

    @Test fun registryStartsEmptyAndFollowsSettings() {
        SourceRegistry.configure(emptyList())
        assertTrue(SourceRegistry.all.isEmpty())
        SourceRegistry.configure(listOf(
            UserSource("sa", "A", A, "html"), UserSource("sb", "B", B, "path:book"), UserSource("off", "Off", "https://off.example", "html", enabled = false),
        ))
        assertEquals(listOf("sa", "sb"), SourceRegistry.all.map { it.id })
        assertEquals("sa:my-novel", SourceRegistry.keyForUrl("$A/my-novel/chapter-3.html"))
        assertEquals("sb:n-2", SourceRegistry.keyForUrl("$B/book/n-2/chapter-5"))
        assertNull(SourceRegistry.keyForUrl("https://off.example/x.html"))
        assertNull(SourceRegistry.keyForUrl("https://site-a.example.evil.example/x.html"))
        SourceRegistry.configure(emptyList())
    }

    // ---------- parsing a site's pages ----------
    @Test fun listFindsNovelsByLinkShapeAndCovers() = runBlocking {
        val html = """<div class="list"><div class="item"><a href="/one.html"><img data-src="/covers/one.jpg"></a><h3><a href="/one.html">One</a></h3>
          <a href="/one/chapter-250-the-end.html">Chapter 250: The End</a></div>
          <div class="item"><div class="pic" style="background-image: url('/covers/two.jpg')"></div><h3><a href="/two.html">Two</a></h3><span>Full - 80 chapters</span></div>
          <div class="item"><a href="/three.html"><img src="/img/placeholder.gif" srcset="/covers/three.jpg 1x, /covers/three2.jpg 2x"></a><h3><a href="/three.html">Three</a></h3></div>
          <div class="item"><h3><a href="/four.html">Four</a></h3></div></div><ul class="pagination"><li><a href="/search?page=2">2</a></li></ul>"""
        val p = siteA(Gw { _, _ -> ok(html) }).search("x")
        val r = p.items.associateBy { it.novelId }
        assertEquals("sa", r["one"]!!.providerId)
        assertEquals("$A/covers/one.jpg", r["one"]!!.coverUrl)
        assertEquals("Chapter 250: The End", r["one"]!!.summary)
        assertEquals("$A/covers/two.jpg", r["two"]!!.coverUrl)
        assertEquals("Full - 80 chapters", r["two"]!!.summary)
        assertEquals("$A/covers/three.jpg", r["three"]!!.coverUrl)
        assertNull(r["four"]!!.coverUrl) // never borrows a neighbour's cover
        assertTrue(p.hasMore)
    }

    @Test fun unrecognisedPageReportsWhatItSawAndNoResultsIsNormal() = runBlocking {
        val odd = "<html><head><title>Welcome</title></head><body><a href=\"/x/y\">y</a></body></html>"
        try { siteA(Gw { _, _ -> ok(odd) }).browse(BrowseKind.LATEST, 1); throw AssertionError() }
        catch (e: SourceException) { assertEquals(FailureKind.PARSE, e.kind); assertTrue(e.message!!.contains("Welcome")) }
        val none = "<html><body><p>No result found for your search.</p></body></html>"
        assertEquals(0, siteA(Gw { _, _ -> ok(none) }).search("zzz").items.size)
    }

    @Test fun searchTriesOtherRequestStylesAndRemembersTheOneThatWorks() = runBlocking {
        val good = "<div><a href=\"/book/lotm\">Lord</a></div>"
        val gw = Gw { u, form -> if (form != null) ok(good) else HttpReply(404, "nope", u, emptyMap()) } // only the form post works
        val s = siteB(gw)
        assertEquals("lotm", s.search("lord").items[0].novelId)
        assertEquals(3, gw.requests.size)        // GET keyword (404), GET searchkey (404), POST (ok)
        s.search("lord again")
        assertEquals(4, gw.requests.size)        // remembered: one request now
        assertTrue(gw.requests.last().startsWith("POST"))
    }

    @Test fun botCheckSurfacesAsBlockedAndStopsTrying() = runBlocking {
        val gw = Gw { u, _ -> HttpReply(403, "<title>Just a moment...</title>", u, emptyMap()) }
        val s = siteB(gw)
        try { s.search("x"); throw AssertionError() } catch (e: SourceException) { assertEquals(FailureKind.BLOCKED, e.kind) }
        assertEquals(1, gw.requests.size)        // no other request style is tried after a bot check
        try { s.chapterText("$B/book/a/chapter-1"); throw AssertionError() } catch (e: SourceException) { assertEquals(FailureKind.BLOCKED, e.kind) }
    }

    @Test fun chapterListKeepsOnlyThisNovelsChapters() = runBlocking {
        val html = """<ul class="list-chapter"><li><a href="/some-novel/chapter-1-a.html" title="Chapter 1: A">Chapter 1: A</a></li>
          <li><a href="/other/chapter-1-a.html">Chapter 1: other novel</a></li></ul>"""
        val c = siteA(Gw { _, _ -> ok(html) }).chapters("some-novel", 1)
        assertEquals(1, c.items.size)
        assertEquals(1.0, c.items[0].number!!, 0.0)
    }

    @Test fun chapterTextIsCleanedAndNextLinkIsKept() = runBlocking {
        val page = """<h2><a class="chapter-title">Chapter 1: A</a></h2><div id="chapter-content"><p>First paragraph of the chapter text.</p><script>x()</script><p>Second paragraph of the chapter text.</p></div>
          <a id="next_chap" href="/some-novel/chapter-2-b.html">Next</a>"""
        val t = siteA(Gw { _, _ -> ok(page) }).chapterText("$A/some-novel/chapter-1-a.html")
        assertTrue(t.body.contains("First paragraph") && t.body.contains("Second paragraph") && !t.body.contains("x()"))
        assertEquals("$A/some-novel/chapter-2-b.html", t.nextUrl)
    }

    @Test fun emptyChapterTextIsAParseFailureNeverInvented() = runBlocking {
        val gw = Gw { _, _ -> ok("<div id=\"chapter-content\"><p>short</p></div>") }
        try { siteB(gw).chapterText("$B/book/a/chapter-1"); throw AssertionError() } catch (e: SourceException) { assertEquals(FailureKind.PARSE, e.kind) }
    }

    @Test fun anAddressOfAnotherSiteIsNotReadAsAChapter() = runBlocking {
        try { siteA().chapterText("https://other.example/x/chapter-1.html"); throw AssertionError() } catch (e: SourceException) { assertEquals(FailureKind.UNSUPPORTED, e.kind) }
    }

    @Test fun novelPageGivesTitleAuthorSynopsisGenres() = runBlocking {
        val html = """<h1>Some Novel</h1><div class="info"><div>Author: Someone</div><div>Status: Ongoing</div><div>Genre: <a href="/genre/Action">Action</a></div></div>
          <div class="desc-text"><p>A story about things.</p></div><div class="book"><img src="/c/s.jpg"></div>"""
        val m = siteA(Gw { _, _ -> ok(html) }).metadata("some-novel")
        assertEquals("Some Novel", m.title); assertEquals(listOf("Someone"), m.authors); assertEquals("Ongoing", m.status)
        assertEquals(listOf("Action"), m.genres); assertEquals("$A/c/s.jpg", m.coverUrl); assertEquals("$A/some-novel.html", m.url)
    }

    @Test fun adultFlagComesFromThePerson() {
        assertFalse(siteB().adultsOnly)
        assertTrue(siteB(adult = true).adultsOnly)
    }

    // ---------- search engine: ranking, cache ----------
    @Test fun exactAndPrefixTitlesRankFirst() {
        val items = listOf(hit("a", "1", "Return of the Mad Demon"), hit("b", "2", "Demon"), hit("c", "3", "Demon Hunter"), hit("a", "4", "Unrelated"))
        val ranked = Relevance.rank("demon", items).map { it.novelId }
        assertEquals(listOf("2", "3", "1"), ranked.take(3))
        assertEquals(100, Relevance.score("Demon!", "demon"))
        assertEquals("4", ranked.last())
    }

    @Test fun rankingKeepsArrivalOrderForTies() {
        val items = listOf(hit("b", "9", "Moon Tale"), hit("a", "1", "Moon Tale"))
        assertEquals(listOf("9", "1"), Relevance.rank("moon tale", items).map { it.novelId })
    }

    @Test fun pageCacheServesRepeatsAndExpiresAndSkipsFailures() = runBlocking {
        var t = 0L
        PageCache.clear(); PageCache.now = { t }
        var calls = 0
        val load: suspend () -> SourcePage<NovelSearchResult> = { calls++; SourcePage(listOf(hit("a", "1", "T")), 1, false) }
        PageCache.cached("k", 1000, load); PageCache.cached("k", 1000, load)
        assertEquals(1, calls)
        t = 2000
        PageCache.cached("k", 1000, load)
        assertEquals(2, calls)
        try { PageCache.cached("f", 1000) { throw SourceException(FailureKind.NETWORK, "x") }; throw AssertionError() } catch (_: SourceException) {}
        assertNull(PageCache.get("f", 1000))
        PageCache.now = System::currentTimeMillis
    }

    // ---------- model and backup compatibility ----------
    @Test fun oldLibraryJsonStillLoads() {
        val old = """[{"id":"abc","title":"Old","url":"https://x.example/n/1","key":"x.example/n","chapter":"Ch 1","updated":5}]"""
        val list = com.pagewhisper.app.data.AppJson.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Novel.serializer()), old)
        assertEquals("", list[0].source)
        assertEquals(0, list[0].chapterCount)
    }

    @Test fun oldSettingsJsonStillLoadsWithNoSites() {
        val s = com.pagewhisper.app.data.AppJson.decodeFromString(AppSettings.serializer(), "{}")
        assertTrue(s.sources.isEmpty()); assertFalse(s.sourcesNoticeOk); assertFalse(s.adultSourcesOk)
    }

    @Test fun backupKeepsSiteFieldsAndOldBackupsStillRestore() {
        val novel = Novel("n1", "Disc", "https://site-a.example/s.html", "sa:s", "Chapter 2", 9L, source = "sa", sourceId = "s",
            sourceUrl = "https://site-a.example/s.html", author = "A", synopsis = "S", chapterCount = 12)
        val plain = Novel("n2", "Plain", "https://x.example/n/3", "x.example/n", "", 1L)
        val text = BackupCore.build("1.0.0", ReadingStyle(), AppSettings(), listOf(novel, plain), emptyList(), PronSet(), { null })
        val b = BackupCore.validate(text)
        val back = b.novels.first { it.id == "n1" }
        assertEquals("sa", back.source); assertEquals("s", back.sourceId); assertEquals("sa:s", back.key); assertEquals(12, back.chapterCount)
        val p = b.novels.first { it.id == "n2" }
        assertEquals("", p.source); assertEquals("x.example/n", p.key)
        assertFalse(text.substringAfter("\"n2\"").substringBefore("}").contains("source"))
        assertFalse(text.contains("sources")) // the person's sites are not part of a backup
    }

    @Test fun backupDropsBadSiteFieldsFromAnUntrustedFile() {
        val text = """{"app":"PageWhisper","schema":1,"novels":[{"id":"a1","title":"T","url":"https://e.example/x/1","source":"bad id!","sourceId":"x","synopsis":"s"}]}"""
        val n = BackupCore.validate(text).novels[0]
        assertEquals("", n.source); assertEquals("", n.synopsis)
        assertNotNull(n.key)
    }
}
