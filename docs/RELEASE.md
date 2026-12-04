# Release checklist, 1.0.0

Nothing below has been run by the person who prepared this archive: there was no Android SDK, Gradle or network in that environment.
Do these steps before publishing, and fix what they show.

## 1. Build and test
- `./gradlew testDebugUnitTest` (all tests must pass, including `DiscoverTest`)
- `./gradlew assembleRelease` (minify and resource shrinking are on; look for ProGuard warnings and test the release APK, not only debug)

## 2. Sign with the SAME key as the version already installed
Android only updates an app when the new APK is signed with the same key. A debug-signed test build cannot be updated by a release-signed one
(the install fails with a conflict). Either sign 1.0.0 with the key that signed the installed build, or export a backup (Settings), uninstall,
install 1.0.0 and restore.
To sign: create `keystore.properties` next to the root `build.gradle.kts`:

    storeFile=release.jks
    storePassword=...
    keyAlias=...
    keyPassword=...

Keep that file and the key out of version control (they are in `.gitignore`) and back them up: losing the key means no more updates.

## 3. Check on a phone
- Fresh install: Discover shows the Sources card and no sites; nothing is searched.
- Accept the notice, add a site you use, search, open a novel, Start reading, next chapter, Add to Library, Continue reading.
- Mark a site 18+: it stays off until the age confirmation. Switch it off and on. Remove it: the Library keeps its novels and says the site is off.
- Add sites up to six; the seventh is refused. Try `http://`, an IP number and a made-up address: all refused with a message.
- Backup, then restore on the same phone: novels come back; the sites stay as they were.
- Update from the previous test build over the top: library, bookmarks and progress are intact.
- Existing features: speech, background playback, bookmarks, offline preparation.

## 4. Stores and policy
- The app ships with no site. Do not add site names to the listing, screenshots or description; the notice in the app covers the rest.
- Describe it as a reader that lets people connect to sites of their choice; do not promise that any site will work.
- Review the target store's policy on user-supplied content sources and on adult content before submitting.
