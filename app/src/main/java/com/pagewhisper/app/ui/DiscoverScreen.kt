package com.pagewhisper.app.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pagewhisper.app.data.Repo
import com.pagewhisper.app.discover.BookDetail
import com.pagewhisper.app.discover.FailureKind
import com.pagewhisper.app.discover.NovelMetadata
import com.pagewhisper.app.discover.NovelSearchResult
import com.pagewhisper.app.discover.OkHttpGateway
import com.pagewhisper.app.discover.ProviderState
import com.pagewhisper.app.discover.SourceCapability
import com.pagewhisper.app.discover.SourceLink
import com.pagewhisper.app.discover.SourceRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private object CoverMemory {
    val cache = LruCache<String, ImageBitmap>(80)
}

private fun decodeCover(raw: ByteArray): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 360 && bounds.outHeight / (sample * 2) >= 520) sample *= 2
    return BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}

/** A cover from a provider's address; shows a plain tile while it loads or when there is none. */
@Composable
private fun RemoteCover(url: String?, modifier: Modifier) {
    val c = LocalPw.current
    val bmp by produceState<ImageBitmap?>(initialValue = url?.let { CoverMemory.cache.get(it) }, url) {
        if (url == null || value != null) return@produceState
        val img = withContext(Dispatchers.IO) { runCatching { decodeCover(OkHttpGateway.bytes(url)) }.getOrNull() }
        if (img != null) { CoverMemory.cache.put(url, img); value = img }
    }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(c.panel2)) {
        bmp?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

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

// ====================================================== search ======================================================

@Composable
private fun SearchView(vm: AppViewModel) {
    val c = LocalPw.current
    val ctl = vm.discover
    val ui by ctl.ui.collectAsStateWithLifecycle()
    val settings by Repo.settings.collectAsStateWithLifecycle()
    val uri = LocalUriHandler.current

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
                Label("Sources")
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
                                st == null -> (if (ui.mode == DiscoverMode.SEARCH) "Not searched" else "Not available here") to false
                                st is ProviderState.Loading -> "Loading…" to false
                                st is ProviderState.Done -> (if (st.count == 0) "No results" else "${st.count} results on page ${st.page}") to false
                                st is ProviderState.Failed -> failureText(st) to true
                                else -> "" to false
                            }
                            Text(text, Modifier.weight(1f), fontSize = 12.sp, color = if (err) c.red else c.muted)
                            val more = (st as? ProviderState.Done)?.hasMore == true
                            if (more) SoftButton("More", { ctl.loadMore(s.id) })
                            if (st is ProviderState.Failed) SoftButton("Site", { uri.openUri(s.homeUrl) })
                        }
                    }
                }
            }
            if (ui.results.isEmpty() && ui.states.values.none { it is ProviderState.Loading }) item { Hint("Nothing to show. Try another spelling, or switch a source on.") }
            items(ui.results, key = { it.providerId + "|" + it.novelId }) { r -> ResultRow(r) { ctl.openDetail(r) } }
        } else {
            item { Hint("Search once and every source you switched on answers on its own: results appear as they arrive, and one source failing never stops the others. Tap a result for its details, chapters and Add to Library.") }
        }
        item { Hint("PageWhisper only finds and links novels, and reads a chapter on your phone when you open it. It does not copy catalogs or share text. Rights to the works stay with their owners; check each site's terms.") }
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
        RemoteCover(r.coverUrl, Modifier.width(56.dp).height(80.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(r.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            SourcePill(r.providerId)
            r.author?.let { Text(it, fontSize = 12.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            r.summary?.let { Text(it, fontSize = 12.sp, color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis) }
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
    val inLibrary = library.isNotEmpty() && ctl.libraryEntry(d.result) != null
    val originalUrl = meta?.url ?: d.result.url

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp), contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { SoftButton("Back to results", { ctl.closeDetail() }, icon = "prev") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                RemoteCover(meta?.coverUrl ?: d.result.coverUrl, Modifier.width(96.dp).height(138.dp))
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                PrimaryButton(if (inLibrary) "In your library" else "Add to Library", { ctl.addToLibrary() }, Modifier.weight(1f), enabled = meta != null && !inLibrary, icon = "plus")
                SoftButton("Open original source", { uri.openUri(originalUrl) }, Modifier.weight(1f), icon = "external")
            }
        }
        when (val m = d.meta) {
            is Load.Loading -> item { StatusText("Loading details…") }
            is Load.Failed -> item { StatusText(if (m.kind == FailureKind.BLOCKED) "The site shows a bot check, so details cannot be fetched here. Use “Open original source”." else m.message, error = true) }
            is Load.Ok -> {
                detailBody(this, m.value)
                items(m.value.volumes, key = { "v" + it.bookId }) { v -> VolumeRow(vm, d, v.bookId, v.title, v.date, v.coverUrl) }
            }
        }

        if (source?.supports(SourceCapability.CHAPTER_LIST) == true) {
            item { SectionHeader("Chapters", trailing = if (d.chapters.isEmpty()) null else "${d.chapters.size} loaded") }
            if (d.readProblem.isNotEmpty()) item {
                PwCard {
                    StatusText(d.readProblem, error = true)
                    SoftButton("Open original source", { uri.openUri(originalUrl) }, Modifier.fillMaxWidth(), icon = "external")
                }
            }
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
        } else {
            item { Hint("This source lists books and releases only; it has no chapters to read. Use the release links above.") }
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
    if (m.links.isNotEmpty()) scope.item { LinksCard("Links", m.links) }
    if (m.volumes.isNotEmpty()) scope.item { Text("Volumes · ${m.volumes.size}", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = LocalPw.current.text) }
}

@Composable
private fun LinksCard(title: String, links: List<SourceLink>) {
    val uri = LocalUriHandler.current
    PwCard(title, icon = "link") {
        for (l in links) SoftButton(l.label, { uri.openUri(l.url) }, Modifier.fillMaxWidth(), icon = "external")
    }
}

/** One RanobeDB volume: tap for its releases and where they are listed. */
@Composable
fun VolumeRow(vm: AppViewModel, d: DetailUi, bookId: String, title: String, date: String, cover: String?) {
    val c = LocalPw.current
    val load = d.volumes[bookId]
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.panel).border(1.dp, c.line, RoundedCornerShape(14.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().clickable { vm.discover.loadVolume(bookId) }, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            RemoteCover(cover, Modifier.width(40.dp).height(58.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (date.isNotEmpty()) Text(date, fontSize = 12.sp, color = c.muted)
            }
            PwIcon(if (load is Load.Ok) "chev-up" else "chev-down", tint = c.muted, size = 20.dp)
        }
        when (load) {
            is Load.Loading -> StatusText("Loading releases…")
            is Load.Failed -> StatusText(load.message, error = true)
            is Load.Ok -> ReleaseList(load.value)
            null -> {}
        }
    }
}

@Composable
private fun ReleaseList(b: BookDetail) {
    val c = LocalPw.current
    val uri = LocalUriHandler.current
    if (b.releases.isEmpty()) { StatusText("No releases are listed for this volume."); return }
    for (r in b.releases.take(12)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(listOf(r.format, r.language, r.date).filter { it.isNotEmpty() }.joinToString(" · "), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = c.text)
            if (r.title.isNotEmpty()) Text(r.title, fontSize = 12.sp, color = c.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            r.isbn13?.let { Text("ISBN $it", fontSize = 11.sp, color = c.muted) }
            for (l in r.links) SoftButton(l.label, { uri.openUri(l.url) }, Modifier.fillMaxWidth(), icon = "external")
        }
    }
    SoftButton("Open on RanobeDB", { uri.openUri(b.url) }, Modifier.fillMaxWidth(), icon = "external")
}
