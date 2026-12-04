package com.pagewhisper.app.discover

/**
 * One website or API. Every provider is a separate class with its own selectors and URL rules, so a change on one site
 * cannot break another. Operations a provider does not offer throw [FailureKind.UNSUPPORTED].
 */
interface NovelSource {
    /** Stable. Stored in the library, so it never changes once released. */
    val id: String
    val displayName: String
    val homeUrl: String
    val capabilities: Set<SourceCapability>
    /** True when the site asks visitors to be 18 or older. */
    val adultsOnly: Boolean get() = false
    /** Shown in Discover: what PageWhisper does and does not do with chapter text for this provider. */
    val accessNote: String

    suspend fun search(query: String, page: Int = 1): SourcePage<NovelSearchResult>
    suspend fun browse(kind: BrowseKind, page: Int = 1): SourcePage<NovelSearchResult> = unsupported("Browsing")
    suspend fun metadata(novelId: String): NovelMetadata
    suspend fun chapters(novelId: String, page: Int = 1): SourcePage<NovelChapter> = unsupported("Chapter list")
    suspend fun chapterText(url: String): ChapterText = unsupported("Reading chapters")

    /** The provider's id of the novel a novel page or chapter address belongs to, or null if the address is not this provider's. */
    fun novelIdForUrl(url: String): String?
    fun novelUrl(novelId: String): String

    fun supports(c: SourceCapability) = c in capabilities

    fun <T> unsupported(what: String): T = throw SourceException(FailureKind.UNSUPPORTED, "$displayName does not offer: $what")
}

/** The sites the person added, and the lookup from an address to its site. */
object SourceRegistry {
    /**
     * When true, any address on one of the person's sites (also ones pasted before Discover existed) is read through the provider
     * adapter: honest user agent, no reader proxy, no background pre-fetching. See docs/SOURCES.md.
     */
    const val ROUTE_ALL_ADDRESSES_ON_PROVIDER_HOSTS = true

    /** The sites that are on right now. Empty until the person adds one: PageWhisper ships with none. */
    @Volatile
    var all: List<NovelSource> = emptyList()

    /** Rebuilds the live sources from the saved ones. Called whenever settings load or change. */
    fun configure(saved: List<com.pagewhisper.app.model.UserSource>) {
        all = saved.filter { it.enabled }.mapNotNull { SourceFactory.create(it) }
    }

    fun byId(id: String): NovelSource? = all.firstOrNull { it.id == id }

    /** The provider that owns an address, if any. Matching is by host, so look-alike hosts do not match. */
    fun forUrl(url: String): NovelSource? {
        val host = Html.host(url)
        if (host.isEmpty()) return null
        return all.firstOrNull { Html.host(it.homeUrl) == host }
    }

    /** The library key of a provider novel: "providerId:novelId". */
    fun keyOf(providerId: String, novelId: String) = "$providerId:$novelId"

    /** Library key for any provider address (a novel page or one of its chapters), or null. */
    fun keyForUrl(url: String): String? {
        val s = forUrl(url) ?: return null
        val id = s.novelIdForUrl(url) ?: return null
        return keyOf(s.id, id)
    }

    /**
     * Keys under which the same novel may already be stored from before v0.9.0, when a novel was added by link and its key
     * was "host/path" (with the chapter number cut off). Used to upgrade such an entry in place instead of duplicating it.
     */
    fun legacyKeys(s: NovelSource, novelId: String): Set<String> {
        val u = s.novelUrl(novelId)
        val path = Html.segments(u).joinToString("/")
        return setOf(Html.host(u) + "/" + path, Html.host(u) + "/" + path.removeSuffix(".html"))
    }

    /** Readable chapters exist only where the provider supports them. */
    fun readsChapters(url: String): Boolean = forUrl(url)?.supports(SourceCapability.CHAPTER_TEXT) == true
}
