package com.pagewhisper.app.discover

/** What a provider can do. The Discover screen only offers actions a provider declares. */
enum class SourceCapability { SEARCH, LATEST, COMPLETED, METADATA, CHAPTER_LIST, CHAPTER_TEXT, SOURCE_LINKS }

/** Which catalog page of a provider to browse. */
enum class BrowseKind { LATEST, COMPLETED }

/** Why a provider call failed. One provider failing never stops another (see [DiscoverEngine]). */
enum class FailureKind {
    NETWORK,       // offline, timeout, DNS
    HTTP,          // an error status that is not one of the cases below
    BLOCKED,       // the site answered with a bot-protection or CAPTCHA page. PageWhisper does not try to get past it.
    RATE_LIMITED,  // HTTP 429, or our own request budget is used up
    AUTH,          // login or payment is required
    PARSE,         // the page or JSON did not look as expected (the site probably changed)
    UNSUPPORTED,   // this provider does not offer that operation
}

class SourceException(val kind: FailureKind, message: String, cause: Throwable? = null) : Exception(message, cause)

/** One hit in a search or catalog list. [providerId] + [novelId] identify it; titles are never used to merge hits. */
data class NovelSearchResult(
    val providerId: String,
    val novelId: String,
    val title: String,
    val url: String,
    val coverUrl: String? = null,
    val author: String? = null,
    /** A short line such as "Full - 3954 chapters" or "Series · 12 volumes". */
    val summary: String? = null,
)

data class SourceLink(val label: String, val url: String)

/** A print, digital or audio release (RanobeDB). */
data class ReleaseInfo(
    val title: String,
    val date: String,
    val format: String,
    val language: String = "",
    val isbn13: String? = null,
    val links: List<SourceLink> = emptyList(),
)

/** A volume of a series (RanobeDB). */
data class VolumeInfo(val bookId: String, val title: String, val date: String, val coverUrl: String?)

data class NovelMetadata(
    val providerId: String,
    val novelId: String,
    val title: String,
    val url: String,
    val altTitles: List<String> = emptyList(),
    val authors: List<String> = emptyList(),
    val synopsis: String = "",
    val coverUrl: String? = null,
    val status: String = "",
    val genres: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val publishers: List<String> = emptyList(),
    val links: List<SourceLink> = emptyList(),
    val volumes: List<VolumeInfo> = emptyList(),
    val chapterCount: Int? = null,
)

data class NovelChapter(val number: Double?, val title: String, val url: String)

/** Text of one chapter as the site shows it, plus the site's own next/previous links when present. */
data class ChapterText(val title: String, val body: String, val nextUrl: String = "", val prevUrl: String = "")

data class SourcePage<T>(val items: List<T>, val page: Int, val hasMore: Boolean)
