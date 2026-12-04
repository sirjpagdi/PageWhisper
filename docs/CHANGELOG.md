# Android changelog

## 1.0.0
First stable release.

- **Discover.** A new tab to find novels across the sites you choose, and read them in the same reader and Library as everything else.
- **PageWhisper comes with no sites.** Under **Discover > Sources** you add the sites you want to use (up to six), by typing their address.
  Before the first one you read and accept a short notice: you choose the sites, PageWhisper does not include or endorse any, and you follow each
  site's terms and the copyright rules where you live. Each site can be switched on or off, marked adults only (18+, which stays off until you
  confirm your age), or removed. Sites are kept on the phone and are not part of backups.
- **Adding a site is checked.** PageWhisper fetches the home page once, recognises the site's address layout from its links (two layouts are
  supported: `/name.html`, and `/word/name`), and refuses addresses that are not plain public https sites. A bot check or a redirect to another
  site stops the add with a plain message.
- **Search across your sites.** All sites are searched at once; results appear as each answers, best title match first. One site failing never
  stops the others. Searches and lists are cached for the session, a dropped connection is retried once, and covers load through a shared loader.
- **Home shelves:** *Popular now* and *Latest release* from your sites' own lists, shown like the Library (3 columns, or rows in list view).
- **Reading:** *Start reading / Continue reading* on every novel page, no link to paste. Reading from Discover adds the novel to the Library.
  Only the chapter you open is fetched, nothing is fetched ahead, and a bot check, CAPTCHA, sign-in or paywall is reported, never bypassed.
- **Library:** novels from Discover live in the same Library. New optional fields default to empty, so existing libraries and backups load
  unchanged. A novel added by link before is upgraded in place, never duplicated. A novel whose site is off or removed says so and can be
  read again once the site is switched on or added again.
- Requests use an honest user agent, are spaced out per site, never use the reader proxy and keep no cookies.
- Fixed: the Library's grid/list choice was reset whenever settings were saved.
- Release build: version 1.0.0 (code 10); optional release signing from `keystore.properties`; see `docs/RELEASE.md`.
- Tests: `DiscoverTest` covers layouts, site detection, address checks, the six-site limit, parsing, search fallback, bot checks, ranking, cache
  and backup compatibility, on made-up example sites.

## 0.8.0
- **New Library layout:** a continue-reading card with progress, a cover grid (3 columns, "CH 12/340" under each title) or a list, Favourites
  and Books filters, sorting, a heart on favourites, a tag on imported books, press and hold for the novel's actions, and a + button to add a
  novel by link or import a book.
- **Every screen follows the new look.** Panels with rounded corners and a border, headings with an accent dot, pill switches, a segmented control, action
  tiles, a bottom bar with a divider and the accent pill, and a player with rounded top corners.
- **Read:** a larger title with the novel's name and "CH n/N" under it, a pill toolbar, and a friendlier empty state with "Open a chapter" and
  "Go to your library".
- **Open:** grouped as "Read from the web" and "From your phone", with tiles for importing a book or a text file; "Paste text" and "Next chapter"
  fold away.
- **Settings:** grouped under Reading, Voice, Listening and Your data; every panel has an icon and folds open and shut.
- **Supertonic is removed** (Kokoro only again). Its downloaded files, and those of the earlier int8 test, are deleted the first time the app
  starts. Hiding voices stays, for the 28 Kokoro voices. The sherpa-onnx AAR no longer needs to be 1.13.2 or newer.
- Tests updated for the Kokoro-only catalog, hiding voices and repairing library settings.
- versionCode 8, versionName 0.8.0.

## 0.7.0
- **Supertonic 3 voice engine** beside Kokoro (Settings → Voice → Voice engine): 10 voices and 31 languages, the language chosen separately. It has
  its own model download (about 150 MB, the int8 package from sherpa-onnx), kept on the phone and usable offline, and an unused model can be
  removed from the same card. Needs a sherpa-onnx AAR of version 1.13.2 or newer. Heat control, chunk size, speed, prepared chapters and
  pronunciation rules work with both engines. Saved speech is keyed by engine and language, so it is never mixed up.
- **Hide voices and languages** you do not want: Settings → Voice → Choose which voices to show. Ticks for the 28 Kokoro voices, the 10 Supertonic
  voices and the 31 languages; nothing is deleted and they can be brought back; at least one stays in each list.
- **Speech is prepared whether or not the phone is charging.** It still waits while you are listening, pauses when the phone is hot, and stops
  under 30% battery when not charging (the system also skips it when the battery is low).
- **Header logo:** the PageWhisper logo sits beside the name, with no background, in the accent color of the chosen theme. The drawing fills its
  box (the empty margin is cropped) and is 26 dp tall.
- Tests for the voice lists, hiding, the engine choice and saved-speech keys (`VoiceCatalogTest`, `PreparedTest`).
- versionCode 7, versionName 0.7.0.

## 0.6.0
- **EPUB and PDF books.** Open → Import a book, or "Open with PageWhisper" from a file manager. The book is added to the Library with its
  cover and chapters and read aloud like any novel: Continue, the Chapters sheet, previous/next, auto-next, highlight, pronunciation rules
  and the sleep timer all work. Books work offline.
- EPUB: chapters and titles from the table of contents (EPUB 3 nav or NCX), files split at anchors, footnote marks and page breaks skipped,
  cover included. DRM-protected books are refused with a clear message.
- PDF: text rebuilt from the pages (paragraphs joined, hyphenated words rejoined, page numbers and running headers dropped); chapters from the
  PDF's bookmarks, else from "Chapter 3"-style headings, else from blocks of 10 pages; the first page becomes the cover. Scanned PDFs (no text)
  and password-protected PDFs are refused. New dependency: PDFBox for Android (Apache-2.0).
- Books stay on the phone and are not part of backups; "Replace everything" on restore removes them, "Merge" keeps them.
- Library: a book shows its kind and author, and hides the web-only buttons (Open in browser, Edit link, Update chapter list, Build by number).
- **Prepared chapters** (Settings → Prepare next chapters: Off, Text, Text + speech; default Text + speech). The next 3 chapters of a web novel are
  fetched in the background, so they open at once and read offline. The speech for them is made while the phone is charging and nobody is
  listening, and saved; playing saved speech needs almost no processor power, so the phone stays cool. The player also saves the speech it
  makes, so replays and the previous chapter are free. Chapters more than 3 away from the open one are deleted automatically, the saved
  speech is kept under 600 MB, and "Clear prepared chapters" empties it. New dependency: WorkManager.
- Unit tests for the EPUB reader and the PDF text rules (`BooksTest`) and for saved speech (`PreparedTest`).
- The Light (int8) voice model option is removed: it sounded off. Its files and half-finished downloads are deleted the first time the app
  starts, and Settings → Voice model is back to the single full-precision model. The safer download (unpacked in a staging folder first) stays.
- versionCode 6, versionName 0.6.0.

## 0.5.0
- Heat control setting (Settings → Voice): Fast, Balanced or Cool, Cool being the default. Cool keeps the voice engine's threads on
  the phone's efficient cores with a larger audio reserve. If the speaker runs dry, the app steps itself towards a faster setting
  and says so, so reading never stays broken. The setting is not part of backups.
- Voice model choice (Settings → Voice model): Standard (full precision, about 350 MB) or Light (the official int8 build of the same
  model, about 130 MB, lighter on memory and cooler). Each downloads on its own into a staging folder, so an installed model survives
  a failed download. A switch applies from the next section; if the chosen model is not installed, the other one is used. An unused
  model can be removed from the same card.
- The web version ("PageWhisper Lab") is retired; references to it are removed from the app text, code comments and docs.
- Card descriptions on the Open, Library, Settings and About screens are justified.
- Stale files removed from the package: the old Thin-weight variable Montserrat font and the APK.
- versionCode 5, versionName 0.5.0.

## 0.4.0
- Readability: Sepia and Light text and secondary text are now close to black (Sepia and Light text now near black), with
  firmer borders. Cause of the faint look: the bundled Montserrat file was a variable font whose default weight is Thin, so the whole
  UI drew hairline-thin on some phones. It is replaced by static Regular, Medium, SemiBold and Bold files, and UI body text uses Medium.
- Chapter narration: the page's headings are now searched for the real chapter heading ("Chapter 12 - Title") instead of trusting
  the first `h1`, which is usually the novel's name. If the body already opens with its own chapter heading, that is read and the
  novel title is skipped. The novel's own name is never spoken as the chapter title.
- Cooler speech: 2 to 3 CPU threads instead of up to 6; a thermal watch (Android 10+) that drops to 2 threads and adds short rests
  between sections when the phone reports a moderate or worse thermal state; the wake lock is released while paused; slower polling
  while paused or with the screen off; a 2 second audio buffer for fewer wake-ups; the notification and saved position are no longer
  rebuilt on every sleep-timer tick.
- About card: more about the app, privacy, voice, reading and credits.
- README: build and setup instructions removed.
- The APK is no longer included in the source package, and files sit at the root of the zip.
- Reading style: underline now uses the selected highlight color in both preview and reader, and the highlighted text is bolded.
- Fullscreen brightness now synchronizes the in-app slider with system brightness controls. Android's required system-settings access is explained, and the slider switches adaptive brightness to manual mode when adjusted.
- Chapter fetching removes injected arrow-key navigation and comment-rules text from HTML, reader-service, and in-app browser extraction.
- versionCode 4, versionName 0.4.0.

## 0.3.0
- Reading fonts: bundled the advertised font families for offline use and added EB Garamond, Crimson Pro, Source Serif 4, and Montserrat.
  Montserrat now styles the app UI at a heavier medium weight; reader font selection remains independent.
- Readability: stronger Light and Sepia text contrast; accent-filled buttons and selected controls choose black or white text to
  match the accent shade.
- Reader: reset to the first paragraph when opening a different chapter, and speak the chapter title before its body without
  repeating a title already at the start of the body.
- About screen: added the “Developed by Sir_JPagdi” credit.
- Setup documentation now points to the repository root as the Android Studio project.
- Fixes: reading-style preview now reflects regular/bold weight and the selected sentence highlight style; pronunciation previews
  start the audio track before streaming generated samples, preventing long writes from stalling silently.
- versionCode 3, versionName 0.3.0.

## 0.2.0
- Reading style: accent colour (Theme default, purple, blue, teal, green, rose, orange) and accent shade slider (-35..35).
  Stored in `ReadingStyle.accent` / `accentTone`; read from and written to the shared backup file.
- Speech buffering: generates the next section only when under 15 s of audio is queued (35 s with the screen off),
  instead of a fixed 4 sections ahead. Less heat and battery use.
- New launcher icon: adaptive icon with separate background and foreground layers, plus a themed (monochrome) layer
  for Android 13+. `play_store_icon_512.png` is the Play Store listing icon.
- versionCode 2, versionName 0.2.0.

## 0.1.0
- First full source drop (not built).
