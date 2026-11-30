# Discover providers (v0.9.0)

PageWhisper stays client-only: no backend, account, analytics or cloud. Discover talks to each site directly from the phone.
RanobeDB was in the first test build and has been removed: it lists books and releases but has no chapters to read.

## Capability matrix

| | NovelPing | NovelFull | FreeWebNovel |
|---|---|---|---|
| Type | HTML site | HTML site | HTML site, 18+ |
| Search | yes | yes | yes (POST, then GET) |
| Latest / Completed | yes | yes | yes |
| Popular list (Trending shelf) | /sort/hot | /hot-novel | /sort/most-popular |
| Metadata, cover, synopsis | yes | yes | yes |
| Chapter list | yes, paged | yes, paged | yes, as the site lists it |
| Chapter text | one chapter, on request | one chapter, on request | one chapter, if no bot check |
| Rating / review count | only if the page shows them | only if the page shows them | only if the page shows them |
| Original-source link | yes | yes | yes |

## What is verified
Nothing here was checked against a live site by code in the build sandbox; the app was tested on a phone by its owner (v0.9.0 test builds).
Known to work on a phone: NovelPing search; NovelFull and FreeWebNovel were fixed after a first test showed no results (list pages are now found by link shape).
Unverified: the Popular-list addresses above, and whether any site's lists show ratings or review counts. If they do not, the "Highly rated" and
"Most reviewed" shelves stay empty and say so; they never invent numbers.

## Rules the code follows
- Search, metadata and links work separately from chapter text. Only the chapter the person opens is fetched.
- No bulk download. Chapter lists load a page at a time; refreshing a Library novel's list stops after 30 pages and is started by the person.
- No reader proxy (`r.jina.ai`), no spoofed browser user agent, no cookies, no proxy rotation. User agent: `PageWhisper/0.9.0 (Android; ...)`.
  Cover requests send the site's own address as Referer, as a browser would.
- Requests to one site are at least 1.2 s apart (covers: 0.25 s, four at a time). Searches and lists are cached in memory for 10 to 20 minutes.
- A bot check, CAPTCHA, sign-in or paywall is detected and shown as such. Nothing tries to pass it. A dropped connection is retried once.
- Nothing is fetched ahead for provider sites (the pre-fetch skips them). A chapter you open is kept in the local chapter cache.
- Text is never sent to any PageWhisper server (there is none).
- FreeWebNovel is marked 18+ and stays off until the person confirms.
- Different editions or sources are never merged by title; identity is provider id + provider novel id.

## Unresolved rights questions (not decided by this code)
- NovelPing: its terms allow reading and browsing and require copying and redistribution to follow copyright law. Whether fetching a chapter into
  a private reader fits those terms is not established.
- NovelFull: says its content is collected from public sources and puts copyright responsibility on users. The site's right to offer these works
  is not established, and this app does not assume it.
- FreeWebNovel: terms and rights not reviewed; also behind bot protection.
- To switch off chapter reading for one source, remove `SourceCapability.CHAPTER_TEXT` from its `capabilities`; search and links keep working.

## Behaviour change to know about
With `SourceRegistry.ROUTE_ALL_ADDRESSES_ON_PROVIDER_HOSTS = true`, chapter links on these hosts that were added by link before 0.9.0 are
also read through the provider adapter (honest user agent, no reader proxy, no pre-fetch). If a site refuses that, set the flag to `false` to get
the 0.8.0 behaviour back for pasted links.
