package com.pagewhisper.app.discover

import com.pagewhisper.app.data.BackupCore
import com.pagewhisper.app.model.AppSettings
import com.pagewhisper.app.model.Novel
import com.pagewhisper.app.model.PronSet
import com.pagewhisper.app.model.ReadingStyle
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
 * NOTE: the HTML below is a They check PageWhisper's own logic. They do not prove the live websites still match the selectors.
 */
class DiscoverTest {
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

    private fun hit(p: String, id: String, title: String) = NovelSearchResult(p, id, title, "https://$p.example/$id")

    // ---------- engine ----------
    @Test fun oneProviderFailingDoesNotStopTheOthers() = runBlocking {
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

    @Test fun slowProviderTimesOutAloneAndFastOnesStillAnswer() = runBlocking {
        val sources = listOf(Fake("fast", listOf(hit("fast", "1", "T"))), Fake("slow", waitMs = 5_000))
        val updates = DiscoverEngine.run(sources, timeoutMs = 100) { s, p -> s.search("x", p) }.toList()
        val final = updates.filter { it.state !is ProviderState.Loading }.associateBy { it.providerId }
        assertTrue(final["fast"]!!.state is ProviderState.Done)
        assertTrue(final["slow"]!!.state is ProviderState.Failed)
    }

    @Test fun equalTitlesFromDifferentSourcesAreNotMerged() {
        val merged = DiscoverEngine.merge(listOf(hit("a", "1", "Same Title")), listOf(hit("c", "9", "Same Title"), hit("a", "1", "Same Title")))
        assertEquals(2, merged.size)
        assertEquals(listOf("a", "c"), merged.map { it.providerId })
    }

    // ---------- limiter and challenge ----------
    @Test fun limiterKeepsToFiftyPerMinute() {
        val l = RequestLimiter(minIntervalMs = 0, maxPerWindow = 50)
        for (i in 0 until 50) { assertEquals(0L, l.waitFor(i * 10L)); l.record(i * 10L) }
        assertTrue(l.waitFor(600) > 0)             // the 51st request inside the minute must wait
        assertEquals(0L, l.waitFor(60_000 + 1))     // and may go once the first one is a minute old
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
        assertEquals("ok", Challenge.check(HttpReply(200, "ok", "https://x/", emptyMap()), "t"))
        try { Challenge.check(HttpReply(429, "", "https://x/", emptyMap()), "t"); throw AssertionError() } catch (e: SourceException) { assertEquals(FailureKind.RATE_LIMITED, e.kind) }
    }

    // ---------- addresses and keys ----------
    @Test fun registryMapsAddressesToProviderKeys() {
        assertEquals("novelping:my-novel-2", SourceRegistry.keyForUrl("https://novelping.com/book/my-novel-2/chapter-5-x"))
        assertEquals("novelfull:some-novel", SourceRegistry.keyForUrl("https://novelfull.net/some-novel.html"))
        assertEquals("novelfull:some-novel", SourceRegistry.keyForUrl("https://novelfull.net/some-novel/chapter-5-title.html"))
        assertNull(SourceRegistry.keyForUrl("https://novelfull.net/genre/Action"))
        assertNull(SourceRegistry.keyForUrl("https://novelfull.net/search?keyword=x"))
        assertEquals("freewebnovel:lotm", SourceRegistry.keyForUrl("https://freewebnovel.com/novel/lotm/chapter-3"))
        assertNull(SourceRegistry.keyForUrl("https://ranobedb.org/series/12")) // retired source
        assertNull(SourceRegistry.byId("ranobedb"))
        assertEquals(3, SourceRegistry.all.size)
        assertNull(SourceRegistry.keyForUrl("https://novelping.com.evil.example/book/x"))
        assertNull(SourceRegistry.keyForUrl("https://example.com/book/x"))
    }

    // ---------- HTML providers (synthetic fixtures) ----------
    @Test fun novelFullListNovelChaptersAndText() {
        val list = """<div class="list list-truyen"><div class="row"><div class="col-xs-3"><img class="cover" data-src="/img/a.jpg"></div>
          <div class="col-xs-7"><h3 class="truyen-title"><a href="/some-novel.html">Some Novel</a></h3><span class="author">Someone</span></div>
          <div class="col-xs-2 text-info"><a href="/some-novel/chapter-9-x.html">Chapter 9</a></div></div></div>
          <ul class="pagination"><li><a href="/search?keyword=a&page=2">2</a></li></ul>"""
        val p = NovelFullSource.parseList(list, "https://novelfull.net/search", 1)
        assertEquals("some-novel", p.items[0].novelId)
        assertEquals("https://novelfull.net/img/a.jpg", p.items[0].coverUrl)
        assertTrue(p.hasMore)
        val chapters = """<ul class="list-chapter"><li><a href="/some-novel/chapter-1-a.html" title="Chapter 1: A">Chapter 1: A</a></li>
          <li><a href="/other/chapter-1-a.html">Chapter 1: other novel</a></li></ul>"""
        val c = NovelFullSource.parseChapters(chapters, "https://novelfull.net/some-novel.html", "some-novel", 1)
        assertEquals(1, c.items.size)
        assertEquals(1.0, c.items[0].number!!, 0.0)
        val page = """<h2><a class="chapter-title">Chapter 1: A</a></h2><div id="chapter-content"><p>First paragraph of the chapter text.</p><script>x()</script><p>Second paragraph of the chapter text.</p></div>
          <a id="next_chap" href="/some-novel/chapter-2-b.html">Next</a>"""
        val t = NovelFullSource.parseChapterText(page, "https://novelfull.net/some-novel/chapter-1-a.html")
        assertTrue(t.body.contains("First paragraph") && t.body.contains("Second paragraph") && !t.body.contains("x()"))
        assertEquals("https://novelfull.net/some-novel/chapter-2-b.html", t.nextUrl)
    }

    @Test fun novelPingListAndChapters() {
        val list = """<ul><li><a href="/book/high-martial-arts"><img src="/c.jpg">High Martial Arts</a></li>
          <li><a href="/book/high-martial-arts/chapter-3-x">Chapter 3</a></li></ul>"""
        val p = NovelPingSource.parseList(list, "https://novelping.com/sort/hot", 1)
        assertEquals(listOf("high-martial-arts"), p.items.map { it.novelId })
        val ch = """<ul class="list-chapter"><li><a href="/book/high-martial-arts/chapter-1-start">Chapter 1: Start</a></li><li><a href="/book/another/chapter-1">x</a></li></ul>"""
        val c = NovelPingSource.parseChapters(ch, "https://novelping.com/book/high-martial-arts", "high-martial-arts", 1)
        assertEquals(1, c.items.size)
    }

    @Test fun emptyChapterTextIsAParseFailureNotFabricated() {
        try { NovelPingSource.parseChapterText("<div id=\"chapter-content\"><p>short</p></div>", "https://novelping.com/book/a/chapter-1"); throw AssertionError() }
        catch (e: SourceException) { assertEquals(FailureKind.PARSE, e.kind) }
    }

    @Test fun freeWebNovelNeedsAdultConfirmationFlagAndParsesBasics() {
        assertTrue(FreeWebNovelSource().adultsOnly)
        val html = """<div class="li-row"><div class="pic"><img src="/c.jpg"></div><h3 class="tit"><a href="/novel/lotm">Lord of the Mysteries</a></h3></div>"""
        val p = FreeWebNovelSource.parseList(html, "https://freewebnovel.com/search", 1)
        assertEquals("lotm", p.items[0].novelId)
    }

    @Test fun botCheckPageFromAProviderSurfacesAsBlocked() = runBlocking {
        val gw = object : HttpGateway {
            override suspend fun get(url: String, headers: Map<String, String>) = HttpReply(403, "<title>Just a moment...</title>", url, emptyMap())
            override suspend fun postForm(url: String, form: Map<String, String>) = HttpReply(403, "<title>Just a moment...</title>", url, emptyMap())
        }
        val s = FreeWebNovelSource(gw)
        try { s.search("x"); throw AssertionError() } catch (e: SourceException) { assertEquals(FailureKind.BLOCKED, e.kind) }
        try { s.chapterText("https://freewebnovel.com/novel/a/chapter-1"); throw AssertionError() } catch (e: SourceException) { assertEquals(FailureKind.BLOCKED, e.kind) }
    }

    // ---------- model and backup compatibility ----------
    @Test fun oldLibraryJsonStillLoads() {
        val old = """[{"id":"abc","title":"Old","url":"https://x.example/n/1","key":"x.example/n","chapter":"Ch 1","updated":5}]"""
        val list = com.pagewhisper.app.data.AppJson.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Novel.serializer()), old)
        assertEquals("", list[0].source)
        assertEquals(0, list[0].chapterCount)
    }

    @Test fun backupKeepsProviderFieldsAndOldBackupsStillRestore() {
        val novel = Novel("n1", "Disc", "https://novelping.com/book/s", "novelping:s", "Chapter 2", 9L, source = "novelping", sourceId = "s",
            sourceUrl = "https://novelping.com/book/s", author = "A", synopsis = "S", chapterCount = 12)
        val plain = Novel("n2", "Plain", "https://x.example/n/3", "x.example/n", "", 1L)
        val text = BackupCore.build("0.9.0", ReadingStyle(), AppSettings(), listOf(novel, plain), emptyList(), PronSet(), { null })
        val b = BackupCore.validate(text)
        val back = b.novels.first { it.id == "n1" }
        assertEquals("novelping", back.source); assertEquals("s", back.sourceId); assertEquals("novelping:s", back.key); assertEquals(12, back.chapterCount)
        val p = b.novels.first { it.id == "n2" }
        assertEquals("", p.source); assertEquals("x.example/n", p.key)
        assertFalse(text.substringAfter("\"n2\"").substringBefore("}").contains("source"))
    }

    @Test fun backupIgnoresUnknownProviderInUntrustedFile() {
        val text = """{"app":"PageWhisper","schema":1,"novels":[{"id":"a1","title":"T","url":"https://e.example/x/1","source":"evil","sourceId":"x","synopsis":"s"}]}"""
        val n = BackupCore.validate(text).novels[0]
        assertEquals("", n.source); assertEquals("", n.synopsis)
        assertNotNull(n.key)
    }

    // ---------- list parsing: covers and unrecognised pages ----------
    @Test fun coverInASiblingLinkOrBackgroundIsFound() {
        val html = """<div class="list"><div class="item"><a href="/book/one"><img data-src="/covers/one.jpg"></a><h3><a href="/book/one">One</a></h3></div>
          <div class="item"><div class="pic" style="background-image: url('/covers/two.jpg')"></div><h3><a href="/book/two">Two</a></h3></div>
          <div class="item"><a href="/book/three"><img src="/img/placeholder.gif" srcset="/covers/three.jpg 1x, /covers/three2.jpg 2x"></a><h3><a href="/book/three">Three</a></h3></div></div>"""
        val r = NovelPingSource.parseList(html, "https://novelping.com/search", 1).items.associateBy { it.novelId }
        assertEquals("https://novelping.com/covers/one.jpg", r["one"]!!.coverUrl)
        assertEquals("https://novelping.com/covers/two.jpg", r["two"]!!.coverUrl)
        assertEquals("https://novelping.com/covers/three.jpg", r["three"]!!.coverUrl)
    }

    @Test fun anotherNovelsCoverIsNeverBorrowed() {
        val html = """<ul><li><a href="/book/a">A</a></li><li><img src="/covers/b.jpg"><a href="/book/b">B</a></li></ul>"""
        val r = NovelPingSource.parseList(html, "https://novelping.com/x", 1).items.associateBy { it.novelId }
        assertNull(r["a"]!!.coverUrl)
        assertEquals("https://novelping.com/covers/b.jpg", r["b"]!!.coverUrl)
    }

    @Test fun listWorksWithoutKnownClassNames() {
        val html = """<section><article><a href="/some-novel.html"><img src="/c/s.jpg"><span>Some Novel</span></a><p>Full - 3954 chapters</p></article></section>"""
        val p = NovelFullSource.parseList(html, "https://novelfull.net/search?keyword=s", 1)
        assertEquals("Some Novel", p.items[0].title)
        assertEquals("Full - 3954 chapters", p.items[0].summary)
        assertEquals("https://novelfull.net/c/s.jpg", p.items[0].coverUrl)
    }

    @Test fun unrecognisedPageReportsWhatItSawAndNoResultsIsNormal() {
        val odd = "<html><head><title>Welcome</title></head><body><a href=\"/x/y\">y</a></body></html>"
        try { NovelFullSource.parseList(odd, "https://novelfull.net/search", 1); throw AssertionError() }
        catch (e: SourceException) { assertEquals(FailureKind.PARSE, e.kind); assertTrue(e.message!!.contains("Welcome")) }
        val none = "<html><body><p>No result found for your search.</p></body></html>"
        assertEquals(0, NovelFullSource.parseList(none, "https://novelfull.net/search", 1).items.size)
    }

    @Test fun freeWebNovelSearchFallsBackToGetWhenPostPageIsNotUnderstood() = runBlocking {
        val good = "<div class=\"li-row\"><h3 class=\"tit\"><a href=\"/novel/lotm\">Lord</a></h3></div>"
        val gw = object : HttpGateway {
            override suspend fun get(url: String, headers: Map<String, String>) = HttpReply(200, good, url, emptyMap())
            override suspend fun postForm(url: String, form: Map<String, String>) = HttpReply(200, "<html><title>x</title></html>", url, emptyMap())
        }
        assertEquals("lotm", FreeWebNovelSource(gw).search("lord").items[0].novelId)
    }

    // ---------- search engine: ranking, cache, retry, ratings ----------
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

    @Test fun pageCacheServesRepeatsAndExpires() = runBlocking {
        var t = 0L
        PageCache.clear(); PageCache.now = { t }
        var calls = 0
        val load: suspend () -> SourcePage<NovelSearchResult> = { calls++; SourcePage(listOf(hit("a", "1", "T")), 1, false) }
        PageCache.cached("k", 1000, load); PageCache.cached("k", 1000, load)
        assertEquals(1, calls)
        t = 2000
        PageCache.cached("k", 1000, load)
        assertEquals(2, calls)
        PageCache.now = System::currentTimeMillis
    }

    @Test fun failuresAreNotCached() = runBlocking {
        PageCache.clear()
        try { PageCache.cached("f", 1000) { throw SourceException(FailureKind.NETWORK, "x") }; throw AssertionError() } catch (_: SourceException) {}
        assertNull(PageCache.get("f", 1000))
    }

    @Test fun networkDropIsRetriedOnceButBotChecksAreNot() = runBlocking {
        var n = 0
        val ok = DiscoverEngine.withRetry { n++; if (n == 1) throw SourceException(FailureKind.NETWORK, "drop") else "ok" }
        assertEquals("ok", ok); assertEquals(2, n)
        var m = 0
        try { DiscoverEngine.withRetry<String> { m++; throw SourceException(FailureKind.BLOCKED, "bot") }; throw AssertionError() } catch (e: SourceException) { assertEquals(FailureKind.BLOCKED, e.kind) }
        assertEquals(1, m)
    }

    @Test fun ratingsAndReviewCountsAreReadWhenShownAndNullWhenNot() {
        val html = """<ul><li><a href="/book/rated">Rated</a><span>4.5/5</span><span>1,234 reviews</span></li>
          <li><a href="/book/ten">Ten</a><span>Rating: 8.6/10</span><span>2.5k votes</span></li>
          <li><a href="/book/plain">Plain</a><span>12000 views</span></li></ul>"""
        val r = NovelPingSource.parseList(html, "https://novelping.com/sort/hot", 1).items.associateBy { it.novelId }
        assertEquals(4.5, r["rated"]!!.rating!!, 0.001); assertEquals(1234, r["rated"]!!.reviews)
        assertEquals(4.3, r["ten"]!!.rating!!, 0.001); assertEquals(2500, r["ten"]!!.reviews)
        assertNull(r["plain"]!!.rating); assertNull(r["plain"]!!.reviews)
    }
}
