# Zoho Notebook 7.0.2: Morphe performance patches

Target: `com.zoho.notebook` 7.0.2 (versionCode 92538), APKM from APKMirror.

## Setup
1. Fork / clone `MorpheApp/morphe-patches` (or the Morphe patches template).
2. Copy **both** `patches/src/main/kotlin/app/morphe/patches/zoho/` and `extensions/zoho/` into the same paths in your fork
   (the export patch ships a Java extension module; the other patches need no extension).
3. Add `gpr.user` / `gpr.key` (a GitHub token with `read:packages`) to `~/.gradle/gradle.properties`.
   Morphe's patcher comes from GitHub Packages and the build fails without it.
4. `./gradlew :patches:build`, then load the `.mpp` in Morphe Manager or the CLI.

## Patches
| Patch | Default | What it does |
|---|---|---|
| Disable Notebook AI | on | Forces the app's own "AI disabled" flags off (the state an org admin would set): AI editor actions, AI tag suggestions, mind maps, smart transcript, Zia suggestions, on-device Gemini Nano, the Notebook AI settings page, Ask Zia. Disables the Ask Zia widget. |
| Disable live chat | on | Disables SalesIQ's `MobilistenInitProvider` (ran on every process start), no-ops every LiveSupportHelper entry point and SalesIQ push, hides "Live chat" in Help & Feedback |
| Multi-word search | on | On-device search matches words that aren't next to each other (in typed order): "grocery milk" finds "grocery list: milk". Online search is server-side and unchanged. |
| Disable Apptics analytics | on | Apptics SDK init (analytics + crash reporting with PII), plus the in-app "update available" check |
| Disable attachment size scan | on | Full DB + file-stat walk over every note's attachments on every open/close, used only for a debug log |
| Export everything (in-app) | on | Adds **Settings → Export everything (offline)**. Exports every notebook → collection → note, with attachments, tags, reminders, dates, color, favorite, to a ZIP in Downloads. Formats (tick any): Markdown (recommended), HTML (with `index.html`), plain text, JSON. Works signed out and offline. Locked notes are skipped unless you tick the option. See below. |
| Disable large heap | off | `android:largeHeap="true"` |

All Zoho classes are unobfuscated, so the fingerprints match on class + method name, with string
anchors where the method has one. They should survive minor app updates.

## Test checklist
- Editor long-press / formatting toolbar: no AI / Zia actions
- Note menu, notebook info, tags: no "Ask Zia", AI tags, mind map
- Audio notes: transcript/summary options gone (or report what's left)
- Settings: no Notebook AI section; Help & Feedback: no Live chat row
- Search in airplane mode: "word1 word2" finds notes with both words apart; a single word works as before
- Settings: "Export everything (offline)" row; export a small notebook, check the ZIP in Downloads
- Widget picker: no "Ask Zia" widget (an already-placed one may need removing manually)

## Known blocker: PairIP
This build is wrapped in Google's PairIP protection:
- `com.pairip.application.Application` (the manifest app class) runs `SignatureCheck.verifyIntegrity`
  and `LicenseClient.checkLicense` before Zoho's own code.
- 22 classes have method bodies encrypted and run by `libpairipcore.so`'s VM, with the encrypted
  bytecode in the random-named files under `assets/` (audio recording, `NewAudioHeadService`, feedback,
  offers, ExoPlayer's `DownloadService`, and others).

A normal (re-signed) install throws `SignatureTamperedException` at launch. Use Morphe's
root mount install over the Play-installed app, or a build without PairIP.

## Other heavy spots worth a look (not patched yet)
- `NoteBookApplication.lambda$onCreate$3`: Firebase token fetch + ML Kit warm-up on every start.
- `startOfflineStorageCleanupWorker()`: enqueues a WorkManager job (REPLACE) on every foreground.
- 58 services / 40 receivers: many one-off migration services (`Z*MigrationService`, `PatchUpService`, ...).
- Bundled SDKs: Zoho RTCP meetings (`com.zoho.rtcp_ui`), SalesIQ, ML Kit, CameraX, OpenCV, Media3.


## Export everything (in-app)
Settings → the new row sits right above Zoho's own "Export notes". Pick formats, tap Export; progress is shown,
the result lands in `Downloads/Notebook export <date>.zip`:

```
Markdown/<Notebook>/<Collection>/<Note>.md     front matter: title, notebook, collection, created, modified,
                                                favorite, color, type, tags, reminders
HTML/index.html + HTML/<Notebook>/...          viewable offline in any browser
Text/<Notebook>/<Collection>/<Note>.txt
JSON/notes.json                                every note: raw HTML, plain text, tasks, tags, reminders, attachments
_attachments/<noteId>/<file>                   one copy, shared by every format (relative links)
_export-report.txt                             skipped / failed items
```
How it works: it reads through the app's own data helper (the DB is encrypted, so no raw SQLite), so it sees
exactly what the app shows. A collection with a single note is treated as a plain note (that's how Notebook stores it).
Checklists are exported as `- [ ]` / `- [x]` tasks (sub-tasks indented), scanned documents add the OCR text,
bookmarks add their link, audio notes include their transcript if there is one.

Limits: only what's downloaded **on the phone** is exportable (open the app online and let it sync first); attachments
that never downloaded are listed in the report. Trash is not exported. Zip64 isn't guaranteed by Android's
`ZipOutputStream`, so a total over ~4 GB may fail; export in two goes (e.g. Markdown only) if that happens.
**Untested on a device**: written against the decompiled 7.0.2 sources with reflection and checked with throwaway
stubs; the HTML→Markdown converter and the ZIP layout were run on sample data. Test on a throwaway account first.

Test checklist: Settings shows the row both signed in and signed out; run Markdown only on a small notebook and open
a note with an image, a checklist, an audio note, and one inside a collection; compare counts with the app.
