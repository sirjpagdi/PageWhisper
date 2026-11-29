package com.pagewhisper.app.ui

import com.pagewhisper.app.data.Repo
import com.pagewhisper.app.discover.BookDetail
import com.pagewhisper.app.discover.BrowseKind
import com.pagewhisper.app.discover.DiscoverEngine
import com.pagewhisper.app.discover.FailureKind
import com.pagewhisper.app.discover.NovelChapter
import com.pagewhisper.app.discover.NovelMetadata
import com.pagewhisper.app.discover.NovelSearchResult
import com.pagewhisper.app.discover.NovelSource
import com.pagewhisper.app.discover.OkHttpGateway
import com.pagewhisper.app.discover.ProviderState
import com.pagewhisper.app.discover.RanobeDbSource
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
    /** Providers switched on in the filter. Everything is on at first; the 18+ one also needs confirmation. */
    val enabled: Set<String> = SourceRegistry.all.map { it.id }.toSet(),
    val started: Boolean = false,
)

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
    val volumes: Map<String, Load<BookDetail>> = emptyMap(),
    /** The last problem when opening a chapter, shown with an "Open original source" button. */
    val readProblem: String = "",
)

/** The state and actions behind the Discover tab. It uses the same Library and reader as every other tab. */
class DiscoverController(private val scope: CoroutineScope, private val vm: AppViewModel) {
    val ui = MutableStateFlow(DiscoverUi())
    val detail = MutableStateFlow<DetailUi?>(null)

    private var job: Job? = null
    private var detailJob: Job? = null

    private fun source(id: String) = SourceRegistry.byId(id)

    /** Providers that will run: switched on, and 18+ ones only after confirmation. */
    private fun active(forMode: DiscoverMode): List<NovelSource> {
        val adultOk = Repo.settings.value.adultSourcesOk
        return SourceRegistry.all.filter { s ->
            s.id in ui.value.enabled && (!s.adultsOnly || adultOk) &&
                when (forMode) {
                    DiscoverMode.SEARCH -> s.supports(SourceCapability.SEARCH)
                    DiscoverMode.LATEST -> s.supports(SourceCapability.LATEST)
                    DiscoverMode.COMPLETED -> s.supports(SourceCapability.COMPLETED)
                }
        }
    }

    private fun opFor(mode: DiscoverMode, query: String): suspend (NovelSource, Int) -> SourcePage<NovelSearchResult> = when (mode) {
        DiscoverMode.SEARCH -> { s, p -> s.search(query, p) }
        DiscoverMode.LATEST -> { s, p -> s.browse(BrowseKind.LATEST, p) }
        DiscoverMode.COMPLETED -> { s, p -> s.browse(BrowseKind.COMPLETED, p) }
    }

    fun setMode(m: DiscoverMode) {
        ui.update { it.copy(mode = m) }
        if (m != DiscoverMode.SEARCH) start() // browsing needs no text
    }

    fun setQuery(q: String) = ui.update { it.copy(query = q) }

    fun toggleSource(id: String) = ui.update { it.copy(enabled = if (id in it.enabled) it.enabled - id else it.enabled + id) }

    fun confirmAdult() {
        Repo.updateSettings { it.copy(adultSourcesOk = true) }
        if (ui.value.started) start()
    }

    /** Starts the current mode on every active provider at once. Results appear as each one answers. */
    fun start() {
        val mode = ui.value.mode
        val q = ui.value.query.trim()
        if (mode == DiscoverMode.SEARCH && q.isEmpty()) return
        job?.cancel()
        val list = active(mode)
        ui.update { it.copy(results = emptyList(), states = list.associate { s -> s.id to ProviderState.Loading }, started = true) }
        job = scope.launch {
            DiscoverEngine.run(list, op = opFor(mode, q)).collect { u -> apply(u.providerId, u.state, u.results) }
        }
    }

    private fun apply(id: String, st: ProviderState, items: List<NovelSearchResult>) {
        ui.update { it.copy(states = it.states + (id to st), results = DiscoverEngine.merge(it.results, items)) }
    }

    /** The next page of one provider, appended below what is already shown. */
    fun loadMore(providerId: String) {
        val s = source(providerId) ?: return
        val st = ui.value.states[providerId] as? ProviderState.Done ?: return
        if (!st.hasMore) return
        val mode = ui.value.mode
        val q = ui.value.query.trim()
        ui.update { it.copy(states = it.states + (providerId to ProviderState.Loading)) }
        scope.launch {
            val u = DiscoverEngine.runOne(s, st.page + 1, DiscoverEngine.TIMEOUT_MS, opFor(mode, q))
            apply(u.providerId, if (u.state is ProviderState.Failed) st.copy(hasMore = false) else u.state, u.results)
            (u.state as? ProviderState.Failed)?.let { vm.toast(it.message) }
        }
    }

    // ================= detail =================

    fun openDetail(r: NovelSearchResult) {
        detailJob?.cancel()
        detail.value = DetailUi(r)
        val s = source(r.providerId) ?: return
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
            if (s.supports(SourceCapability.CHAPTER_LIST)) loadMoreChapters()
        }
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
                val r = s.chapters(d.result.novelId, page)
                detail.update { cur ->
                    if (cur == null || cur.result != d.result) cur
                    else cur.copy(
                        chapters = (cur.chapters + r.items).distinctBy { it.url }, chapterPage = page,
                        chaptersHasMore = r.hasMore && r.items.isNotEmpty(), chaptersState = Load.Ok(Unit),
                    )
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

    /** RanobeDB: one volume's releases and listed links. */
    fun loadVolume(bookId: String) {
        val d = detail.value ?: return
        val s = source(d.result.providerId) as? RanobeDbSource ?: return
        if (d.volumes[bookId] != null) return
        detail.update { it?.copy(volumes = it.volumes + (bookId to Load.Loading)) }
        scope.launch {
            val res: Load<BookDetail> = try {
                Load.Ok(s.book(bookId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceException) {
                Load.Failed(e.kind, e.message ?: "Failed")
            } catch (e: Throwable) {
                Load.Failed(FailureKind.PARSE, e.message ?: "Failed")
            }
            detail.update { it?.copy(volumes = it.volumes + (bookId to res)) }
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
                try { Repo.saveCover(novel.id, Fetcher.toCover(OkHttpGateway.bytes(cover)).jpeg) }
                catch (e: CancellationException) { throw e }
                catch (_: Throwable) { Repo.markCoverTry(novel.id) } // no cover is fine; the Library can still show the title
            }
        }
    }

    /** Opens one chapter in the existing reader. A failure stays here with an "Open original source" action. */
    fun readChapter(ch: NovelChapter) {
        detail.update { it?.copy(readProblem = "") }
        scope.launch {
            val ok = vm.fetchChapterAwait(ch.url)
            if (!ok) detail.update { it?.copy(readProblem = vm.fetchUi.value.text.ifEmpty { "This chapter could not be opened." }) }
        }
    }
}
