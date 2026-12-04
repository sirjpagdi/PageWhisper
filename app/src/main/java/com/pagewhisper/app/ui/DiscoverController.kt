package com.pagewhisper.app.ui

import com.pagewhisper.app.data.Repo
import com.pagewhisper.app.discover.Challenge
import com.pagewhisper.app.discover.Html
import com.pagewhisper.app.discover.SiteDetector
import com.pagewhisper.app.discover.SourceFactory
import com.pagewhisper.app.model.UserSource
import com.pagewhisper.app.discover.BrowseKind
import com.pagewhisper.app.discover.DiscoverEngine
import com.pagewhisper.app.discover.FailureKind
import com.pagewhisper.app.discover.NovelChapter
import com.pagewhisper.app.discover.NovelMetadata
import com.pagewhisper.app.discover.NovelSearchResult
import com.pagewhisper.app.discover.NovelSource
import com.pagewhisper.app.discover.OkHttpGateway
import com.pagewhisper.app.discover.PageCache
import com.pagewhisper.app.discover.ProviderState
import com.pagewhisper.app.discover.Relevance
import com.pagewhisper.app.discover.SourceCapability
import com.pagewhisper.app.discover.SourceException
import com.pagewhisper.app.discover.SourcePage
import com.pagewhisper.app.discover.SourceRegistry
import com.pagewhisper.app.model.Novel
import com.pagewhisper.app.net.Fetcher
import com.pagewhisper.app.text.ChapterItem
import com.pagewhisper.app.text.ChapterList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class DiscoverMode { SEARCH, LATEST, COMPLETED }

data class DiscoverUi(
    val mode: DiscoverMode = DiscoverMode.SEARCH,
    val query: String = "",
    val results: List<NovelSearchResult> = emptyList(),
    val states: Map<String, ProviderState> = emptyMap(),
    val started: Boolean = false,
)

/** The home shelves under the search box: what is popular now and the latest releases, from each source's own lists. */
data class ShelvesUi(
    val popular: Map<String, List<NovelSearchResult>> = emptyMap(),
    val latest: Map<String, List<NovelSearchResult>> = emptyMap(),
    val popularStates: Map<String, ProviderState> = emptyMap(),
    val latestStates: Map<String, ProviderState> = emptyMap(),
    val loadedAt: Long = 0L,
) {
    val loading: Boolean get() = (popularStates.values + latestStates.values).any { it is ProviderState.Loading }
    val loadedAny: Boolean get() = popular.isNotEmpty() || latest.isNotEmpty()
    val failedAll: Boolean get() = !loading && !loadedAny && (popularStates + latestStates).isNotEmpty()

    /** Each source's own order, one title from each source in turn, so no single site fills the shelf. */
    val popularList: List<NovelSearchResult> get() = interleave(popular)
    val latestList: List<NovelSearchResult> get() = interleave(latest)

    private fun interleave(by: Map<String, List<NovelSearchResult>>): List<NovelSearchResult> {
        val lists = by.values.map { it.take(12) }
        val out = ArrayList<NovelSearchResult>()
        var i = 0
        while (out.size < 24 && lists.any { i < it.size }) { lists.forEach { l -> if (i < l.size) out.add(l[i]) }; i++ }
        return out
    }
}

sealed interface SourceCheck {
    data object Idle : SourceCheck
    data object Checking : SourceCheck
    data class Added(val message: String) : SourceCheck
    data class Failed(val message: String) : SourceCheck
}

sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ok<T>(val value: T) : Load<T>
    data class Failed(val kind: FailureKind, val message: String) : Load<Nothing>
}

data class DetailUi(
    val result: NovelSearchResult,
    val meta: Load<NovelMetadata> = Load.Loading,
    val chapters: List<NovelChapter> = emptyList(),
    val chapterPage: Int = 0,
    val chaptersHasMore: Boolean = false,
    val chaptersState: Load<Unit>? = null,
    /** The last problem when opening a chapter, shown with an "Open original source" button. */
    val readProblem: String = "",
)

/** The state and actions behind the Discover tab. It uses the same Library and reader as every other tab. */
class DiscoverController(private val scope: CoroutineScope, private val vm: AppViewModel) {
    companion object {
        const val SEARCH_TTL = 10 * 60_000L
        const val LIST_TTL = 20 * 60_000L
    }

    val ui = MutableStateFlow(DiscoverUi())
    val shelves = MutableStateFlow(ShelvesUi())
    val detail = MutableStateFlow<DetailUi?>(null)

    private var job: Job? = null
    private var shelfJob: Job? = null
    private var detailJob: Job? = null

    private fun source(id: String) = SourceRegistry.byId(id)

    /** Sites that are on, can do [cap], and (for ones marked adults only) have been confirmed. */
    private fun activeFor(cap: SourceCapability): List<NovelSource> {
        val adultOk = Repo.settings.value.adultSourcesOk
        return SourceRegistry.all.filter { (!it.adultsOnly || adultOk) && it.supports(cap) }
    }

    private fun capFor(m: DiscoverMode) = when (m) {
        DiscoverMode.SEARCH -> SourceCapability.SEARCH
        DiscoverMode.LATEST -> SourceCapability.LATEST
        DiscoverMode.COMPLETED -> SourceCapability.COMPLETED
    }

    private fun normQuery(q: String) = q.trim().replace(Regex("\\s+"), " ")

    private fun opFor(mode: DiscoverMode, query: String): suspend (NovelSource, Int) -> SourcePage<NovelSearchResult> = when (mode) {
        DiscoverMode.SEARCH -> { s, p -> PageCache.cached("${s.id}|search|${query.lowercase()}|$p", SEARCH_TTL) { s.search(query, p) } }
        DiscoverMode.LATEST -> { s, p -> PageCache.cached("${s.id}|latest|$p", LIST_TTL) { s.browse(BrowseKind.LATEST, p) } }
        DiscoverMode.COMPLETED -> { s, p -> PageCache.cached("${s.id}|completed|$p", LIST_TTL) { s.browse(BrowseKind.COMPLETED, p) } }
    }

    fun setMode(m: DiscoverMode) {
        job?.cancel()
        ui.update { it.copy(mode = m, results = emptyList(), states = emptyMap(), started = false) }
        if (m != DiscoverMode.SEARCH || ui.value.query.isNotBlank()) start()
    }

    fun setQuery(q: String) = ui.update { it.copy(query = q) }

    /** Back to the home view (shelves) from a search or list. */
    fun clear() {
        job?.cancel()
        ui.update { it.copy(query = "", results = emptyList(), states = emptyMap(), started = false, mode = DiscoverMode.SEARCH) }
    }

    // ================= Sources: the sites the person adds =================

    val sourceCheck = MutableStateFlow<SourceCheck>(SourceCheck.Idle)

    fun acceptSourcesNotice() = Repo.updateSettings { it.copy(sourcesNoticeOk = true) }

    private fun sourcesChanged() {
        PageCache.clear()
        shelves.value = ShelvesUi()
        if (ui.value.started) start()
        loadShelves(force = true)
    }

    /**
     * Adds a site: checks the address, fetches its home page once, and recognises its layout from the links on it. Nothing is
     * saved unless the layout is recognised. A bot check or a redirect to another site stops it with a plain message.
     */
    fun addSource(address: String, name: String, adult: Boolean) {
        val st = Repo.settings.value
        if (sourceCheck.value is SourceCheck.Checking) return
        fun fail(m: String) { sourceCheck.value = SourceCheck.Failed(m) }
        if (!st.sourcesNoticeOk) return fail("Read and accept the notice first.")
        if (st.sources.size >= SourceFactory.MAX_SOURCES) return fail("You can add up to ${SourceFactory.MAX_SOURCES} sites. Remove one first.")
        val origin = SourceFactory.originOf(address) ?: return fail("Enter a plain https address, for example https://example.com")
        val host = Html.host(origin)
        if (st.sources.any { Html.host(it.origin) == host }) return fail("That site is already in your list.")
        sourceCheck.value = SourceCheck.Checking
        scope.launch {
            try {
                val reply = OkHttpGateway.get("$origin/")
                val html = Challenge.check(reply, host)
                val finalHost = Html.host(reply.finalUrl)
                if (finalHost.isNotEmpty() && finalHost.removePrefix("www.") != host.removePrefix("www.")) return@launch fail("That address leads to $finalHost. Enter that address instead.")
                val found = SiteDetector.detect(origin, html)
                    ?: return@launch fail("PageWhisper could not recognise this site's layout from its home page, so it cannot be added. Sites whose novel pages look like /name.html or /something/name are supported.")
                val id = SourceFactory.idFor(host, Repo.settings.value.sources.map { it.id }.toSet())
                val label = name.trim().take(24).ifEmpty { host.removePrefix("www.") }
                Repo.updateSettings { it.copy(sources = it.sources + UserSource(id, label, origin, found.layout.code, adult, true)) }
                sourceCheck.value = SourceCheck.Added("$label added (${found.layout.label.trim()}, ${found.novels} novels seen).")
                sourcesChanged()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceException) {
                fail(e.message ?: "Could not reach that site.")
            } catch (e: Throwable) {
                fail("Could not reach that site: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    fun clearSourceMessage() { if (sourceCheck.value !is SourceCheck.Checking) sourceCheck.value = SourceCheck.Idle }

    fun removeSource(id: String) {
        Repo.updateSettings { st -> st.copy(sources = st.sources.filter { it.id != id }) }
        sourcesChanged()
    }

    fun setSourceEnabled(id: String, on: Boolean) {
        Repo.updateSettings { st -> st.copy(sources = st.sources.map { if (it.id == id) it.copy(enabled = on) else it }) }
        sourcesChanged()
    }

    fun setSourceAdult(id: String, adult: Boolean) {
        Repo.updateSettings { st -> st.copy(sources = st.sources.map { if (it.id == id) it.copy(adult = adult) else it }) }
        sourcesChanged()
    }

    fun confirmAdult() {
        Repo.updateSettings { it.copy(adultSourcesOk = true) }
        if (ui.value.started) start()
        loadShelves(force = true)
    }

    /** Starts the current mode on every active provider at once. Results appear (best match first) as each one answers. */
    fun start() {
        val mode = ui.value.mode
        val q = normQuery(ui.value.query)
        if (mode == DiscoverMode.SEARCH && q.isEmpty()) return
        job?.cancel()
        val list = activeFor(capFor(mode))
        ui.update { it.copy(query = if (mode == DiscoverMode.SEARCH) q else it.query, results = emptyList(), states = list.associate { s -> s.id to ProviderState.Loading }, started = true) }
        job = scope.launch {
            DiscoverEngine.run(list, op = opFor(mode, q)).collect { u -> apply(u.providerId, u.state, u.results, mode, q) }
        }
    }

    private fun apply(id: String, st: ProviderState, items: List<NovelSearchResult>, mode: DiscoverMode, q: String) {
        warmCovers(id, items)
        ui.update {
            val merged = DiscoverEngine.merge(it.results, items)
            it.copy(states = it.states + (id to st), results = if (mode == DiscoverMode.SEARCH) Relevance.rank(q, merged) else merged)
        }
    }

    private fun warmCovers(providerId: String, items: List<NovelSearchResult>) {
        val home = source(providerId)?.homeUrl
        CoverLoader.prefetch(items.take(24).map { it.coverUrl }) { home }
    }

    /** The next page of one provider, appended below what is already shown. */
    fun loadMore(providerId: String) {
        val s = source(providerId) ?: return
        val st = ui.value.states[providerId] as? ProviderState.Done ?: return
        if (!st.hasMore) return
        val mode = ui.value.mode
        val q = normQuery(ui.value.query)
        ui.update { it.copy(states = it.states + (providerId to ProviderState.Loading)) }
        scope.launch {
            val u = DiscoverEngine.runOne(s, st.page + 1, DiscoverEngine.TIMEOUT_MS, opFor(mode, q))
            apply(u.providerId, if (u.state is ProviderState.Failed) st.copy(hasMore = false) else u.state, u.results, mode, q)
            (u.state as? ProviderState.Failed)?.let { vm.toast(it.message) }
        }
    }

    // ================= shelves: popular now, latest release =================

    /** Loads Popular now and Latest release once (cached 20 minutes). Two requests per source. */
    fun loadShelves(force: Boolean = false) {
        val cur = shelves.value
        if (!force && cur.loadedAny && System.currentTimeMillis() - cur.loadedAt < LIST_TTL) return
        if (cur.loading && !force) return
        shelfJob?.cancel()
        val pop = activeFor(SourceCapability.TRENDING)
        val lat = activeFor(SourceCapability.LATEST)
        if (force) PageCache.clear()
        shelves.value = ShelvesUi(
            popularStates = pop.associate { it.id to ProviderState.Loading },
            latestStates = lat.associate { it.id to ProviderState.Loading },
            loadedAt = System.currentTimeMillis(),
        )
        shelfJob = scope.launch {
            launch {
                DiscoverEngine.run(pop) { s, p -> PageCache.cached("${s.id}|trending|$p", LIST_TTL) { s.browse(BrowseKind.TRENDING, p) } }.collect { u ->
                    warmCovers(u.providerId, u.results)
                    shelves.update { sh -> sh.copy(popular = if (u.state is ProviderState.Done) sh.popular + (u.providerId to u.results) else sh.popular, popularStates = sh.popularStates + (u.providerId to u.state)) }
                }
            }
            launch {
                DiscoverEngine.run(lat) { s, p -> PageCache.cached("${s.id}|latest|$p", LIST_TTL) { s.browse(BrowseKind.LATEST, p) } }.collect { u ->
                    warmCovers(u.providerId, u.results)
                    shelves.update { sh -> sh.copy(latest = if (u.state is ProviderState.Done) sh.latest + (u.providerId to u.results) else sh.latest, latestStates = sh.latestStates + (u.providerId to u.state)) }
                }
            }
        }
    }

    // ================= detail =================

    fun openDetail(r: NovelSearchResult) {
        detailJob?.cancel()
        detail.value = DetailUi(r)
        val s = source(r.providerId)
        if (s == null) {
            detail.update { it?.copy(meta = Load.Failed(FailureKind.UNSUPPORTED, "This source is no longer part of PageWhisper. Use “Open original source”.")) }
            return
        }
        detailJob = scope.launch {
            try {
                val meta = s.metadata(r.novelId)
                detail.update { d -> if (d != null && d.result == r) d.copy(meta = Load.Ok(meta)) else d }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceException) {
                detail.update { d -> if (d != null && d.result == r) d.copy(meta = Load.Failed(e.kind, e.message ?: "Failed")) else d }
            } catch (e: Throwable) {
                detail.update { d -> if (d != null && d.result == r) d.copy(meta = Load.Failed(FailureKind.PARSE, e.message ?: "Failed")) else d }
            }
        }
        // The chapter list loads at the same time as the details, not after them.
        if (s.supports(SourceCapability.CHAPTER_LIST)) loadMoreChapters()
    }

    fun closeDetail() { detailJob?.cancel(); detail.value = null }

    /** The next page of the chapter list (on demand; the whole list is never fetched in one go). */
    fun loadMoreChapters() {
        val d = detail.value ?: return
        val s = source(d.result.providerId) ?: return
        if (d.chaptersState is Load.Loading) return
        val page = d.chapterPage + 1
        detail.update { it?.copy(chaptersState = Load.Loading) }
        scope.launch {
            try {
                val r = DiscoverEngine.withRetry { s.chapters(d.result.novelId, page) }
                detail.update { cur ->
                    if (cur == null || cur.result != d.result) cur
                    else {
                        val merged = (cur.chapters + r.items).distinctBy { it.url }
                        // A site that ignores the page number would repeat itself: stop when a page adds nothing new.
                        cur.copy(chapters = merged, chapterPage = page, chaptersHasMore = r.hasMore && merged.size > cur.chapters.size, chaptersState = Load.Ok(Unit))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceException) {
                detail.update { cur -> if (cur != null && cur.result == d.result) cur.copy(chaptersState = Load.Failed(e.kind, e.message ?: "Failed")) else cur }
            } catch (e: Throwable) {
                detail.update { cur -> if (cur != null && cur.result == d.result) cur.copy(chaptersState = Load.Failed(FailureKind.PARSE, e.message ?: "Failed")) else cur }
            }
        }
    }

    // ================= Library and reader =================

    /** The library entry of the open novel, if it is already there. */
    fun libraryEntry(r: NovelSearchResult): Novel? =
        Repo.novels.value.firstOrNull { it.key == SourceRegistry.keyOf(r.providerId, r.novelId) || it.source == r.providerId && it.sourceId == r.novelId }
            ?: source(r.providerId)?.let { s -> SourceRegistry.legacyKeys(s, r.novelId) }?.let { keys -> Repo.novels.value.firstOrNull { it.key in keys } }

    /** Adds the open novel to the one PageWhisper Library, with its cover and the chapter list loaded so far. */
    fun addToLibrary() {
        val d = detail.value ?: return
        val meta = (d.meta as? Load.Ok)?.value ?: run { vm.toast("Wait for the details to load first."); return }
        val (novel, created) = Repo.addDiscovered(meta, d.chapters.size)
        if (d.chapters.isNotEmpty()) {
            val items = ChapterList.sortChapters(d.chapters.map { ChapterItem(it.number, it.title, it.url) })
            Repo.saveToc(novel.id, meta.url, items, "source:" + meta.providerId, d.chapterPage)
        }
        vm.toast(if (created) "Added to your library." else "Updated this novel in your library.")
        val cover = meta.coverUrl
        if (cover != null && !Repo.hasCover(novel.id)) {
            scope.launch {
                try { Repo.saveCover(novel.id, Fetcher.toCover(OkHttpGateway.bytes(cover, source(meta.providerId)?.homeUrl)).jpeg) }
                catch (e: CancellationException) { throw e }
                catch (_: Throwable) { Repo.markCoverTry(novel.id) } // no cover is fine; the Library still shows the title
            }
        }
    }

    /** "Start reading" or "Continue reading": no link to paste. Opens the saved place, or the first chapter. */
    fun startReading() {
        val d = detail.value ?: return
        val entry = libraryEntry(d.result)
        if (entry != null && entry.url != entry.sourceUrl) { vm.continueNovel(entry); return }
        val first = d.chapters.minWithOrNull(compareBy<NovelChapter> { it.number ?: Double.MAX_VALUE }) ?: d.chapters.firstOrNull()
        if (first == null) { vm.toast(if (d.chaptersState is Load.Loading) "The chapter list is still loading." else "No chapters are listed yet."); return }
        readChapter(first)
    }

    /**
     * Opens one chapter in the existing reader. Reading a novel puts it in the Library (progress and bookmarks need it).
     * A failure stays here with an "Open original source" action.
     */
    fun readChapter(ch: NovelChapter) {
        val d = detail.value
        detail.update { it?.copy(readProblem = "") }
        if (d != null && libraryEntry(d.result) == null && d.meta is Load.Ok) addToLibrary()
        scope.launch {
            val ok = vm.fetchChapterAwait(ch.url)
            if (!ok) detail.update { it?.copy(readProblem = vm.fetchUi.value.text.ifEmpty { "This chapter could not be opened." }) }
        }
    }
}
