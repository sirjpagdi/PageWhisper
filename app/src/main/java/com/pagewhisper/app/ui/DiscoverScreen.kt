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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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

private fun compact(n: Int): String = when {
    n >= 1_000_000 -> String.format(Locale.US, "%.1fM", n / 1_000_000.0)
    n >= 1_000 -> String.format(Locale.US, "%.1fk", n / 1_000.0)
    else -> n.toString()
}

private fun ratingLine(rating: Double?, reviews: Int?): String? {
    val parts = listOfNotNull(rating?.let { String.format(Locale.US, "★ %.1f", it) }, reviews?.let { compact(it) + " reviews" })
    return parts.joinToString(" · ").ifEmpty { null }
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

@Composable
private fun SearchView(vm: AppViewModel) {
    val c = LocalPw.current
    val ctl = vm.discover
    val ui by ctl.ui.collectAsStateWithLifecycle()
    val shelves by ctl.shelves.collectAsStateWithLifecycle()
    val settings by Repo.settings.collectAsStateWithLifecycle()
    val library by Repo.novels.collectAsStateWithLifecycle()
    val uri = LocalUriHandler.current

    LaunchedEffect(Unit) { ctl.loadShelves() }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp), contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeader("Discover", trailing = "${SourceRegistry.all.size} sources")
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
        if (adultOn && !settings.adultSourcesOk) item {
            PwCard("18+ source", icon = "info") {
                Text("FreeWebNovel asks its visitors to be 18 or older, and some of its content is for adults. It stays off until you confirm.", fontSize = 13.sp, color = c.text)
                PrimaryButton("I am 18 or older", { ctl.confirmAdult() }, Modifier.fillMaxWidth())
            }
        }

        if (ui.started) {
            item {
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
                    SoftButton("Back to trending", { ctl.clear() }, Modifier.fillMaxWidth())
                }
            }
            if (ui.results.isEmpty() && ui.states.values.none { it is ProviderState.Loading }) item { Hint("Nothing to show. Try another spelling, or switch a source on.") }
            items(ui.results, key = { it.providerId + "|" + it.novelId }) { r -> ResultRow(r) { ctl.openDetail(r) } }
        } else {
            val last = library.filter { it.source.isNotEmpty() && it.url != it.sourceUrl }.maxByOrNull { it.updated }
            if (last != null) item {
                PwCard("Continue reading", icon = "play") {
                    Text(last.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (last.chapter.isNotEmpty()) Text(last.chapter, fontSize = 12.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    PrimaryButton("Continue", { vm.continueNovel(last) }, Modifier.fillMaxWidth(), icon = "play")
                }
            }
            shelvesSection(this, shelves, ctl, c)
        }
        item { Hint("PageWhisper only finds and links novels, and reads a chapter on your phone when you open it. It does not copy catalogs or share text. Rights to the works stay with their owners; check each site's terms.") }
    }
}

private fun shelvesSection(scope: androidx.compose.foundation.lazy.LazyListScope, sh: ShelvesUi, ctl: DiscoverController, c: PwColors) {
    val loadedAny = sh.byProvider.isNotEmpty()
    val allFailed = !sh.loading && !loadedAny && sh.states.isNotEmpty()
    scope.item {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Popular now", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 16.sp, color = c.text)
            SoftButton("Refresh", { ctl.loadShelves(force = true) })
        }
    }
    if (sh.loading && !loadedAny) scope.item { StatusText("Loading popular novels…") }
    if (allFailed) scope.item { StatusText("The popular lists could not be loaded. Check your connection, or search above.", error = true) }
    if (loadedAny) {
        scope.item { Shelf("Trending", sh.trending, null) { ctl.openDetail(it) } }
        scope.item { Shelf("Highly rated", sh.highlyRated, "None of the sources show ratings on their popular lists right now.") { ctl.openDetail(it) } }
        scope.item { Shelf("Most reviewed", sh.mostReviewed, "None of the sources show review counts on their popular lists right now.") { ctl.openDetail(it) } }
    }
}

@Composable
private fun Shelf(title: String, items: List<NovelSearchResult>, emptyHint: String?, onOpen: (NovelSearchResult) -> Unit) {
    val c = LocalPw.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.text)
        if (items.isEmpty()) {
            if (emptyHint != null) Hint(emptyHint)
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(items, key = { it.providerId + "|" + it.novelId }) { r -> ShelfCard(r) { onOpen(r) } }
            }
        }
    }
}

@Composable
private fun ShelfCard(r: NovelSearchResult, onClick: () -> Unit) {
    val c = LocalPw.current
    Column(Modifier.width(104.dp).clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        RemoteCover(r.coverUrl, refererFor(r.providerId), Modifier.width(104.dp).height(148.dp))
        Text(r.title, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(ratingLine(r.rating, r.reviews) ?: (SourceRegistry.byId(r.providerId)?.displayName ?: ""), fontSize = 11.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ResultRow(r: NovelSearchResult, onClick: () -> Unit) {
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
            (listOfNotNull(r.summary, ratingLine(r.rating, r.reviews))).joinToString(" · ").takeIf { it.isNotEmpty() }
                ?.let { Text(it, fontSize = 12.sp, color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis) }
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
                    ratingLine(meta?.rating ?: d.result.rating, meta?.reviews ?: d.result.reviews)?.let { Text(it, fontSize = 12.sp, color = c.muted) }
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
