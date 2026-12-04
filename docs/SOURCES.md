# Sources (v1.0.0)

PageWhisper includes no site. Under **Discover > Sources** the person adds the sites they want (at most six). Everything stays on the phone:
no backend, account, analytics or cloud.

## Adding a site
1. Read and accept the notice (once).
2. Type the address (`example.com` or `https://example.com`). Only plain public https addresses are accepted: no http, no IP numbers, no
   `localhost` or local names, no ports, no spaces.
3. Optionally give it a name and mark it **Adults only (18+)**. An adults-only site stays off until the person confirms they are 18 or older.
4. PageWhisper fetches the home page once and looks for the shape of the links:
   - **Layout A:** novel pages `/name.html`, chapters `/name/chapter.html`
   - **Layout B:** novel pages `/word/name`, chapters `/word/name/chapter` (the word is detected, for example `book` or `novel`)
   It needs at least five novel links and one chapter link of the same shape. Menus of `/genre/...` links do not count. A site that matches
   neither layout (for example one that builds its pages with JavaScript) cannot be added.
5. A bot check, or an address that leads to another site, stops the add with a message. Nothing is saved unless the layout is recognised.

Each site can then be switched **On/Off**, marked **18+** or not, or **Removed**. Removing a site never deletes novels already in the Library.
A site's id is taken from its address (`example.com` gives `example`), so the same site always gets the same id.

## What a site is used for
Search, Latest, Completed, *Popular now* and *Latest release* use the usual address patterns of the two layouts and try a few styles in turn
(remembering the one that works). A site that uses other patterns may search but show empty shelves; the status line says what happened.
Novel details, chapter lists and chapter text are read by link shape and common page parts. Pages that look different can fail with a message
that names what the page contained, and **Open original source** always works.

## Rules the code follows
- Search, details and links work separately from chapter text. Only the chapter the person opens is fetched.
- No bulk download. Chapter lists load a page at a time; refreshing a Library novel's list stops after 30 pages and is started by the person.
- No reader proxy, no spoofed browser user agent, no cookies, no proxy rotation. User agent: `PageWhisper/1.0.0 (Android; ...)`. Cover requests
  send the site's own address as Referer, as a browser would.
- Requests to one site are at least 1.2 s apart (covers: 0.25 s, four at a time). Searches and lists are cached in memory for 10 to 20 minutes.
- A bot check, CAPTCHA, sign-in or paywall is detected and shown as such. Nothing tries to pass it. A dropped connection is retried once.
- Nothing is fetched ahead. A chapter the person opens is kept in the local chapter cache.
- Text is never sent to any PageWhisper server (there is none).
- Different sites are never merged by title; identity is site id + the site's name for the novel.

## Rights
PageWhisper cannot tell who owns the works on a site the person adds, and does not assume the site may offer them. The notice says so. The person
is responsible for using sites they are allowed to use and for respecting copyright where they live. To stop reading from a site, switch it off or
remove it.

## Where it is stored
Sites are saved in the app's settings file on the phone. They are deliberately not part of backups; add them again on a new phone. Library entries
from a site keep working after a restore as soon as the same address is added again.
