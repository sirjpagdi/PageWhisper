# Discover providers (v0.9.0)

PageWhisper stays client-only: no backend, account, analytics or cloud. Discover talks to each site directly from the phone.

## Capability matrix

| | NovelPing | NovelFull | FreeWebNovel | RanobeDB |
|---|---|---|---|---|
| Type | HTML site | HTML site | HTML site, 18+ | Official JSON API |
| Search | yes | yes | yes | yes |
| Latest / Completed | yes | yes | yes | no |
| Metadata, cover, synopsis | yes | yes | yes | yes (+ alt titles, staff, publishers, genres, tags) |
| Chapter list | yes, paged | yes, paged | yes, as the site lists it | no (hosts no reading material) |
| Chapter text | one chapter, on request | one chapter, on request | one chapter, if no bot check | never |
| Release info and links | no | no | no | yes |
| Original-source link | yes | yes | yes | yes |
| Verified against the live site | **home page URLs only** | **no (home page text only)** | **no** (a plain client was refused with bot detection) | **API shapes: yes (official docs). Image host: no** |

## What "verified" means here
No network and no Android SDK were available while building 0.9.0, so **nothing was run against a live site and the app was not compiled**.
- RanobeDB: endpoints, parameters and response types come from https://ranobedb.org/api/docs/v0. The cover host `images.ranobedb.org` is an
  **assumption** (`RanobeDbSource.IMAGE_BASE`); if wrong, covers are missing and nothing else breaks.
- NovelPing: `/book/{slug}`, `/book/{slug}/{chapter-slug}`, `/sort/{updates|hot|complete|popular}` were read from its home page. The search address
  (`/search?keyword=`) and all CSS selectors are guesses based on its look-alike theme.
- NovelFull, FreeWebNovel: addresses and selectors come from general knowledge of these sites, not from inspecting their HTML.
- When a page does not match, the call fails with a PARSE message, the other sources are unaffected, and **Open original source** still works.
  Expect to adjust selectors (each provider keeps its own, in its own file) after the first run on a real phone.

## Rules the code follows
- Search, metadata and links work separately from chapter text. Only the chapter the person opens is fetched.
- No bulk download. Chapter lists are loaded a page at a time; refreshing a Library novel's list stops after 30 pages and is started by the person.
- No reader proxy (`r.jina.ai`), no spoofed browser user agent, no cookies, no proxy rotation. User agent: `PageWhisper/0.9.0 (Android; ...)`.
- Requests to one scraped site are at least 1.2 s apart; RanobeDB is capped at 50 a minute (its guidance: not above 60).
- A bot check (Cloudflare and similar), CAPTCHA, sign-in or paywall is detected and shown as such. Nothing tries to pass it.
- Nothing is fetched ahead for provider sites (the 0.6.0 pre-fetch skips them). A chapter you open is kept in the local chapter cache.
- Text is never sent to any PageWhisper server (there is none).
- FreeWebNovel is marked 18+ and stays off until the person confirms.
- Different editions or sources are never merged by title; identity is provider id + provider novel id.

## Unresolved rights questions (not decided by this code)
- NovelPing: its terms allow reading and browsing and require copying and redistribution to follow copyright law. Whether fetching a chapter into
  a private reader fits those terms is not established.
- NovelFull: says its content is collected from public sources and puts copyright responsibility on users. The site's right to offer these works
  is not established, and this app does not assume it.
- FreeWebNovel: terms and rights not reviewed; also behind bot protection.
- RanobeDB data is ODbL / DbCL and non-commercial; keep the source link and do not use it commercially.
- To switch off chapter reading for one source, remove `SourceCapability.CHAPTER_TEXT` from its `capabilities`; search and links keep working.

## Behaviour change to know about
With `SourceRegistry.ROUTE_ALL_ADDRESSES_ON_PROVIDER_HOSTS = true`, chapter links on these four hosts that were added by link before 0.9.0 are
also read through the provider adapter (honest user agent, no reader proxy, no pre-fetch). If a site refuses that, set the flag to `false` to get
the 0.8.0 behaviour back for pasted links.
