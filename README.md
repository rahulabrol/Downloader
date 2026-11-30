# Downloader

An Android app for downloading any file — photos, videos, documents, archives — one at a time or in
batches. Downloads run in the background, survive the app being closed or killed, and resume from
where they stopped.

Built with Kotlin, Coroutines and Flow, WorkManager, Room, OkHttp, Hilt and Jetpack Compose (Material 3).

## What it does

- **Add downloads** by pasting links (any text with links in it works), by sharing a link to
  Downloader from another app, or by picking photos in **Browse**.
- **Batches**: several links become one batch with its own progress, Pause all and Cancel.
- **Resumable**: interrupted downloads continue with an HTTP `Range` request instead of starting over.
- **Up to N at once** (1–5, default 3), optional **Wi-Fi only** and **wait while the battery is low**.
- **Saved where you expect**: Pictures, Movies, Music or Download (by file type), the Download
  folder, any folder you pick, or app-only storage.
- **Notifications** with progress, speed, time left, Pause / Resume / Cancel / Retry, and one notice
  per finished batch.

## How it works

```
UI (Compose) ──► DownloadManager ──► Room (single source of truth) ◄── DownloadWorker
                       │                                                    │
                       └──► DownloadScheduler ──► WorkManager ──────────────┘
                                                                  HttpDownloader (OkHttp, Range)
                                                                  FileStore (MediaStore / SAF / app)
```

- Screens and notifications only **read Room**; workers write progress and status there.
- `DownloadScheduler` decides which queued downloads get a slot and enqueues WorkManager work for them.
- Status writes are conditional on the current status, so a worker that is being stopped can never
  undo a pause or cancel.

A fuller walkthrough with diagrams is in [`docs/downloader-blueprint.html`](docs/downloader-blueprint.html),
and the phase-by-phase history in [`docs/MODERN_DOWNLOADER_PLAN.md`](docs/MODERN_DOWNLOADER_PLAN.md).

| Package | What lives there |
|---|---|
| `core/database` | Room entities, DAO, migrations (schemas exported to `app/schemas`) |
| `core/download` | `DownloadManager`, `DownloadScheduler`, `DownloadWorker`, `HttpDownloader`, `FileStore`, name and MIME rules |
| `core/notification` | Notification building, the Room-driven coordinator, button receiver |
| `core/settings` | DataStore-backed settings |
| `data` | Picsum API and paging source for Browse |
| `ui` | Compose screens: Downloads, Add sheet, Browse, Settings |

## Building

Requirements: Android Studio 2026.2+, JDK 17+ (Gradle runs on the JDK Android Studio provides).

```bash
./gradlew assembleDebug          # debug APK
./gradlew assembleRelease        # R8-shrunk release APK (unsigned unless signing is configured)
```

## Checks

```bash
./gradlew spotlessCheck          # ktlint formatting (spotlessApply fixes it)
./gradlew lintDebug              # Android lint; any warning fails the build
./gradlew testDebugUnitTest      # JVM tests (engine with MockWebServer, rules, UI logic)
./gradlew connectedDebugAndroidTest   # device tests (Room, MediaStore, worker end to end, Compose UI)
```

Note: `connectedDebugAndroidTest` uninstalls the app when it finishes, which clears its data and
notification permission on that device.

## Debug tools

Debug builds include a receiver for driving downloads from the command line (not present in release
builds, and protected by the `DUMP` permission so only the adb shell can use it):

```bash
adb shell am broadcast -n com.downloader/.debug.DebugDownloadReceiver \
    -a com.downloader.debug.ENQUEUE --es url https://example.org/big.zip
adb shell am broadcast -n com.downloader/.debug.DebugDownloadReceiver \
    -a com.downloader.debug.ENQUEUE_BATCH --es urls "https://a,https://b" --es name "'My batch'"
# also PAUSE / RESUME / CANCEL with --el id N, and PAUSE_GROUP / RESUME_GROUP / CANCEL_GROUP with --el group N
```

The app must have been opened once after install before broadcasts reach it.
