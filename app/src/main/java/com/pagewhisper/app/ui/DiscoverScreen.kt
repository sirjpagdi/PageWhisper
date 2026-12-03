package com.pagewhisper.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pagewhisper.app.data.Repo
import com.pagewhisper.app.discover.FailureKind
import com.pagewhisper.app.discover.NovelMetadata
import com.pagewhisper.app.discover.NovelSearchResult
import com.pagewhisper.app.discover.ProviderState
import com.pagewhisper.app.discover.SourceCapability
import com.pagewhisper.app.discover.SourceRegistry
import java.util.Locale

/** A cover from a provider's address. The download is owned by [CoverLoader], so scrolling away never loses it; tap a missing cover to retry. */
@Composable
private fun RemoteCover(url: String?, referer: String?, modifier: Modifier) {
    val c = LocalPw.current
    var attempt by remember { mutableIntStateOf(0) }
    var failed by remember(url) { mutableStateOf(false) }
    val bmp by produceState<ImageBitmap?>(CoverLoader.cached(url), url, attempt) {
        if (url == null || value != null) return@produceState
        failed = false
        val img = CoverLoader.load(url, referer)
        value = img
        failed = img == null
    }
    Box(
        modifier.clip(RoundedCornerShape(10.dp)).background(c.panel2).then(if (failed) Modifier.clickable { attempt++ } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        bmp?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (failed) Text("↻", fontSize = 18.sp, color = c.muted)
    }
}

private fun refererFor(providerId: String) = SourceRegistry.byId(providerId)?.homeUrl

@Composable
private fun SourcePill(providerId: String) {
    val c = LocalPw.current
    val s = SourceRegistry.byId(providerId)
    val label = (s?.displayName ?: providerId) + if (s?.adultsOnly == true) " · 18+" else ""
    Text(
        label, Modifier.clip(RoundedCornerShape(50)).background(c.accent.copy(alpha = 0.16f)).padding(horizontal = 9.dp, vertical = 3.dp),
        fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = c.accent, maxLines = 1,
    )
}

private fun failureText(f: ProviderState.Failed): String = when (f.kind) {
    FailureKind.BLOCKED -> "The site shows a bot check. PageWhisper does not bypass it. Use the site in your browser."
    FailureKind.NETWORK -> "No connection, or no answer in time."
    FailureKind.RATE_LIMITED -> "Too many requests. Try again later."
    FailureKind.AUTH -> "The site wants a sign-in."
    FailureKind.PARSE -> "The site's page looked different than expected. " + f.message
    else -> f.message
}

@Composable
fun DiscoverScreen(vm: AppViewModel) {
    val detail by vm.discover.detail.collectAsStateWithLifecycle()
    val d = detail
    BackHandler(enabled = d != null) { vm.discover.closeDetail() }
    if (d != null) DetailView(vm, d) else SearchView(vm)
}

// ====================================================== search and home ======================================================

private const val SHELF_FIRST = 9   // three rows of three
private const val SHELF_MORE = 24

/** A full-width item inside the 3-column grid. */
private fun LazyGridScope.full(key: Any? = null, content: @Composable () -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

@Composable
private fun SearchView(vm: AppViewModel) {
    val c = LocalPw.current
    val ctl = vm.discover
    val ui by ctl.ui.collectAsStateWithLifecycle()
    val shelves by ctl.shelves.collectAsStateWithLifecycle()
    val settings by Repo.settings.collectAsStateWithLifecycle()
    val library by Repo.novels.collectAsStateWithLifecycle()
    val uri = LocalUriHandler.current
    var morePopular by remember { mutableStateOf(false) }
    var moreLatest by remember { mutableStateOf(false) }
    val grid = settings.libGrid

    LaunchedEffect(Unit) { ctl.loadShelves() }

    LazyVerticalGrid(
        GridCells.Fixed(3), Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        full {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader("Discover", "${SourceRegistry.all.size} sources", Modifier.weight(1f))
                    Row(Modifier.clip(RoundedCornerShape(12.dp)).background(c.panel)) {
                        for ((g, icon) in listOf(true to "grid", false to "list")) {
                            Box(Modifier.clip(RoundedCornerShape(12.dp)).background(if (grid == g) c.panel2 else Color.Transparent).clickable { vm.update { it.copy(libGrid = g) } }.padding(10.dp)) {
                                PwIcon(icon, tint = if (grid == g) c.accent else c.muted, size = 20.dp)
                            }
                        }
                    }
                }
                Segmented(listOf("SEARCH" to "Search", "LATEST" to "Latest", "COMPLETED" to "Completed"), ui.mode.name) { ctl.setMode(DiscoverMode.valueOf(it)) }
                if (ui.mode == DiscoverMode.SEARCH) {
                    OutlinedTextField(
                        ui.query, { ctl.setQuery(it.take(120)) }, Modifier.fillMaxWidth(), singleLine = true,
                        placeholder = { Text("Title or keyword") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { ctl.start() }),
                    )
                    PrimaryButton("Search all sources", { ctl.start() }, Modifier.fillMaxWidth(), enabled = ui.query.isNotBlank(), icon = "search")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    for (s in SourceRegistry.all) PwChip(s.displayName + if (s.adultsOnly) " 18+" else "", s.id in ui.enabled) { ctl.toggleSource(s.id) }
                }
            }
        }

        val adultOn = SourceRegistry.all.any { it.adultsOnly && it.id in ui.enabled }
        if (adultOn && !settings.adultSourcesOk) full {
            PwCard("18+ source", icon = "info") {
                Text("FreeWebNovel asks its visitors to be 18 or older, and some of its content is for adults. It stays off until you confirm.", fontSize = 13.sp, color = c.text)
                PrimaryButton("I am 18 or older", { ctl.confirmAdult() }, Modifier.fillMaxWidth())
            }
        }

        if (ui.started) {
            full {
                PwCard {
                    for (s in SourceRegistry.all.filter { it.id in ui.enabled }) {
                        val st = ui.states[s.id]
                        val needsAge = s.adultsOnly && !settings.adultSourcesOk
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SourcePill(s.id)
                            val (text, err) = when {
                                needsAge -> "Waiting for 18+ confirmation" to false
                                st == null -> "Not available here" to false
                                st is ProviderState.Loading -> "Loading…" to false
                                st is ProviderState.Done -> (if (st.count == 0) "No results" else "${st.count} results on page ${st.page}") to false
                                st is ProviderState.Failed -> failureText(st) to true
                                else -> "" to false
                            }
                            Text(text, Modifier.weight(1f), fontSize = 12.sp, color = if (err) c.red else c.muted)
                            if ((st as? ProviderState.Done)?.hasMore == true) SoftButton("More", { ctl.loadMore(s.id) })
                            if (st is ProviderState.Failed) SoftButton("Site", { uri.openUri(s.homeUrl) })
                        }
                    }
                    SoftButton("Back to popular", { ctl.clear() }, Modifier.fillMaxWidth())
                }
            }
            if (ui.results.isEmpty() && ui.states.values.none { it is ProviderState.Loading }) full { Hint("Nothing to show. Try another spelling, or switch a source on.") }
            novelItems(ui.results, grid, "r", subtext = { it.summary }) { ctl.openDetail(it) }
        } else {
            val last = library.filter { it.source.isNotEmpty() && it.url != it.sourceUrl }.maxByOrNull { it.updated }
            if (last != null) full {
                PwCard("Continue reading", icon = "play") {
                    Text(last.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (last.chapter.isNotEmpty()) Text(last.chapter, fontSize = 12.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    PrimaryButton("Continue", { vm.continueNovel(last) }, Modifier.fillMaxWidth(), icon = "play")
                }
            }

            // ----- Popular now -----
            full {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Popular now", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 16.sp, color = c.text)
                    SoftButton("Refresh", { ctl.loadShelves(force = true) })
                }
            }
            if (shelves.loading && !shelves.loadedAny) full { StatusText("Loading popular novels…") }
            if (shelves.failedAll) full { StatusText("The lists could not be loaded. Check your connection, or search above.", error = true) }
            shelfSection(shelves.popularList, grid, "p", morePopular, { morePopular = !morePopular }, ctl, subtext = { SourceRegistry.byId(it.providerId)?.displayName })

            // ----- Latest release -----
            if (shelves.latestList.isNotEmpty()) {
                full { Text("Latest release", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = c.text) }
                shelfSection(shelves.latestList, grid, "l", moreLatest, { moreLatest = !moreLatest }, ctl, subtext = { listOfNotNull(it.summary, SourceRegistry.byId(it.providerId)?.displayName).joinToString(" · ") })
            }
        }
        full { Hint("PageWhisper only finds and links novels, and reads a chapter on your phone when you open it. It does not copy catalogs or share text. Rights to the works stay with their owners; check each site's terms.") }
    }
}

/** The first nine titles of a shelf (three rows of three), with Show more / Show less. */
private fun LazyGridScope.shelfSection(
    all: List<NovelSearchResult>, grid: Boolean, prefix: String, expanded: Boolean, toggle: () -> Unit,
    ctl: DiscoverController, subtext: (NovelSearchResult) -> String?,
) {
    if (all.isEmpty()) return
    novelItems(all.take(if (expanded) SHELF_MORE else SHELF_FIRST), grid, prefix, subtext) { ctl.openDetail(it) }
    if (all.size > SHELF_FIRST) full { SoftButton(if (expanded) "Show less" else "Show more", toggle, Modifier.fillMaxWidth()) }
}

/** Novels as the Library shows them: three-column cells in grid mode, full-width rows in list mode. Keys carry a prefix so one novel can sit in two shelves. */
private fun LazyGridScope.novelItems(
    list: List<NovelSearchResult>, grid: Boolean, prefix: String, subtext: (NovelSearchResult) -> String?, onOpen: (NovelSearchResult) -> Unit,
) {
    if (grid) gridItems(list, key = { prefix + "|" + it.providerId + "|" + it.novelId }) { r -> NovelCell(r, subtext(r)) { onOpen(r) } }
    else gridItems(list, key = { prefix + "|" + it.providerId + "|" + it.novelId }, span = { GridItemSpan(maxLineSpan) }) { r -> ResultRow(r, subtext(r)) { onOpen(r) } }
}

/** A cover with the title below it, the same shape as a Library cell. */
@Composable
private fun NovelCell(r: NovelSearchResult, sub: String?, onClick: () -> Unit) {
    val c = LocalPw.current
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(shape).border(1.dp, c.line, shape)) {
            RemoteCover(r.coverUrl, refererFor(r.providerId), Modifier.fillMaxSize())
        }
        Text(r.title, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, color = c.text)
        if (!sub.isNullOrEmpty()) Text(sub, fontSize = 11.sp, lineHeight = 14.sp, color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** The list view of a novel, the same idea as the Library's list rows. */
@Composable
private fun ResultRow(r: NovelSearchResult, sub: String?, onClick: () -> Unit) {
    val c = LocalPw.current
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(c.panel).border(1.dp, c.line, shape).clickable(onClick = onClick).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RemoteCover(r.coverUrl, refererFor(r.providerId), Modifier.width(56.dp).height(80.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(r.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            SourcePill(r.providerId)
            r.author?.let { Text(it, fontSize = 12.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (!sub.isNullOrEmpty()) Text(sub, fontSize = 12.sp, color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ====================================================== detail ======================================================

@Composable
private fun DetailView(vm: AppViewModel, d: DetailUi) {
    val c = LocalPw.current
    val ctl = vm.discover
    val uri = LocalUriHandler.current
    val source = SourceRegistry.byId(d.result.providerId)
    val meta = (d.meta as? Load.Ok)?.value
    val library by Repo.novels.collectAsStateWithLifecycle()
    val entry = if (library.isEmpty()) null else ctl.libraryEntry(d.result)
    val inLibrary = entry != null
    val hasProgress = entry != null && entry.url != entry.sourceUrl
    val originalUrl = meta?.url ?: d.result.url
    val referer = refererFor(d.result.providerId)

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp), contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { SoftButton("Back to results", { ctl.closeDetail() }, icon = "prev") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                RemoteCover(meta?.coverUrl ?: d.result.coverUrl, referer, Modifier.width(96.dp).height(138.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(meta?.title ?: d.result.title, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = c.text)
                    SourcePill(d.result.providerId)
                    val authors = meta?.authors.orEmpty().ifEmpty { listOfNotNull(d.result.author) }
                    if (authors.isNotEmpty()) Text(authors.joinToString(", "), fontSize = 13.sp, color = c.muted)
                    if (!meta?.status.isNullOrEmpty()) Text(meta!!.status, fontSize = 12.sp, color = c.muted)
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(
                    if (hasProgress) "Continue reading" else "Start reading", { ctl.startReading() }, Modifier.fillMaxWidth(),
                    enabled = hasProgress || d.chapters.isNotEmpty(), icon = "play",
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    SoftButton(if (inLibrary) "In your library" else "Add to Library", { if (!inLibrary) ctl.addToLibrary() }, Modifier.weight(1f), icon = "plus")
                    SoftButton("Open original source", { uri.openUri(originalUrl) }, Modifier.weight(1f), icon = "external")
                }
            }
        }
        if (d.readProblem.isNotEmpty()) item {
            PwCard {
                StatusText(d.readProblem, error = true)
                SoftButton("Open original source", { uri.openUri(originalUrl) }, Modifier.fillMaxWidth(), icon = "external")
            }
        }
        when (val m = d.meta) {
            is Load.Loading -> item { StatusText("Loading details…") }
            is Load.Failed -> item { StatusText(if (m.kind == FailureKind.BLOCKED) "The site shows a bot check, so details cannot be fetched here. Use “Open original source”." else m.message, error = true) }
            is Load.Ok -> detailBody(this, m.value)
        }

        if (source?.supports(SourceCapability.CHAPTER_LIST) == true) {
            item { SectionHeader("Chapters", trailing = if (d.chapters.isEmpty()) null else "${d.chapters.size} loaded") }
            items(d.chapters, key = { it.url }) { ch ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.panel).clickable { ctl.readChapter(ch) }.padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(ch.title, Modifier.weight(1f), fontSize = 13.sp, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    PwIcon("play", tint = c.accent, size = 18.dp)
                }
            }
            item {
                when (val cs = d.chaptersState) {
                    is Load.Loading -> StatusText("Loading chapters…")
                    is Load.Failed -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusText(if (cs.kind == FailureKind.BLOCKED) "The site shows a bot check, so the chapter list cannot be fetched here." else cs.message, error = true)
                        SoftButton("Try again", { ctl.loadMoreChapters() })
                    }
                    else -> {
                        if (d.chaptersHasMore) SoftButton("Load more chapters", { ctl.loadMoreChapters() }, Modifier.fillMaxWidth())
                        else if (d.chapters.isEmpty() && d.chaptersState != null) StatusText("No chapters were listed.")
                    }
                }
            }
        }
        item { Hint(source?.accessNote.orEmpty()) }
    }
}

private fun detailBody(scope: androidx.compose.foundation.lazy.LazyListScope, m: NovelMetadata) {
    if (m.synopsis.isNotEmpty()) scope.item { PwCard("Synopsis", icon = "info", collapsible = true) { Text(m.synopsis, fontSize = 13.sp, lineHeight = 19.sp, color = LocalPw.current.text) } }
    val facts = ArrayList<Pair<String, String>>()
    if (m.altTitles.isNotEmpty()) facts.add("Other titles" to m.altTitles.take(8).joinToString(" · "))
    if (m.genres.isNotEmpty()) facts.add("Genres" to m.genres.joinToString(", "))
    if (m.tags.isNotEmpty()) facts.add("Tags" to m.tags.take(24).joinToString(", "))
    if (m.publishers.isNotEmpty()) facts.add("Publishers" to m.publishers.joinToString(", "))
    if (facts.isNotEmpty()) scope.item {
        PwCard("Details", icon = "list", collapsible = true) {
            for ((k, v) in facts) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { Label(k); Text(v, fontSize = 13.sp, color = LocalPw.current.text) }
        }
    }
}
