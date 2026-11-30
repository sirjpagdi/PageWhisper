package com.pagewhisper.app.discover

/** A small in-memory cache of list and search pages, so repeating a search or reopening a shelf costs the sites nothing. Never caches failures. */
object PageCache {
    private class Entry(val at: Long, val page: SourcePage<NovelSearchResult>)

    private val map = object : LinkedHashMap<String, Entry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > 40
    }
    @Volatile var now: () -> Long = System::currentTimeMillis

    @Synchronized fun get(key: String, ttlMs: Long): SourcePage<NovelSearchResult>? =
        map[key]?.takeIf { now() - it.at < ttlMs }?.page

    @Synchronized fun put(key: String, page: SourcePage<NovelSearchResult>) { map[key] = Entry(now(), page) }

    @Synchronized fun clear() = map.clear()

    /** Runs [load] unless a fresh copy is cached. */
    suspend fun cached(key: String, ttlMs: Long, load: suspend () -> SourcePage<NovelSearchResult>): SourcePage<NovelSearchResult> =
        get(key, ttlMs) ?: load().also { put(key, it) }
}

/** How well a title matches what was typed. Used to order results from all sources together. */
object Relevance {
    private val NON_ALNUM = Regex("[^\\p{L}\\p{N}]+")

    fun norm(s: String): String = s.lowercase().replace(NON_ALNUM, " ").trim()

    fun score(query: String, title: String): Int {
        val q = norm(query)
        val t = norm(title)
        if (q.isEmpty() || t.isEmpty()) return 0
        if (t == q) return 100
        if (t.startsWith("$q ")) return 85
        if (" $q " in " $t ") return 70
        val qt = q.split(' ').filter { it.isNotEmpty() }
        val tt = t.split(' ').toSet()
        val hit = qt.count { it in tt }
        if (hit == qt.size) return 55
        if (q in t) return 45
        val partial = qt.count { w -> tt.any { it.startsWith(w) } }
        return if (qt.isNotEmpty()) 10 + 30 * maxOf(hit, partial) / qt.size else 0
    }

    /** Best matches first; ties keep the order they arrived in. */
    fun rank(query: String, items: List<NovelSearchResult>): List<NovelSearchResult> =
        items.sortedByDescending { score(query, it.title) }
}
