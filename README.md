# Downloader

An Android app for downloading any file — photos, videos, documents, archives — one at a time or in
batches. Downloads run in the background, survive the app being closed or killed, and resume from
where they stopped.

Built with Kotlin, Coroutines and Flow, WorkManager, Room, OkHttp, Hilt and Jetpack Compose (Material 3).

The download engine is a separate library module, `:downloader`, that any Android app can use (see
[Using the library](#using-the-library)). The `:app` module is a full app built on it.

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

| Module / package | What lives there |
|---|---|
| `downloader` · `core` | `Downloader` (entry point), `DownloaderConfig`, the startup initializer and the object graph |
| `downloader` · `core/database` | Room entities, DAO, migrations (schemas exported to `downloader/schemas`) |
| `downloader` · `core/download` | `DownloadManager`, `DownloadScheduler`, `DownloadWorker`, `HttpDownloader`, `FileStore`, name and MIME rules |
| `downloader` · `core/notification` | Notification building, the Room-driven coordinator, button receiver |
| `downloader` · `core/settings` | `DownloaderSettings` (DataStore) |
| `app` · `data` | Picsum API and paging source for Browse |
| `app` · `ui` | Compose screens: Downloads, Add sheet, Browse, Settings |

## Using the library

Add the dependency. In this repository, `implementation(project(":downloader"))`. From another
project, publish it with `./gradlew :downloader:publishToMavenLocal` and use
`com.github.abrolrahul:downloader:1.0.0` with `mavenLocal()`, or get it from JitPack once a version
is tagged on GitHub.

```kotlin
val downloads = Downloader.manager(context)

// One file, or a batch
val id = downloads.enqueue(DownloadRequest("https://example.org/report.pdf"))
val batchId = downloads.enqueueAll(urls.map { DownloadRequest(it) }, groupName = "Holiday photos")

// Everything is a Flow backed by the database, so it survives rotation and process death
downloads.observe(id).collect { d -> println("${d?.status} ${d?.progress}") }

downloads.pause(id); downloads.resume(id); downloads.cancel(id); downloads.retry(id)

// Open a finished file
context.startActivity(FileIntents.view(context, download.destinationUri!!, download.mimeType))

// Defaults for all downloads: Save to, downloads at once, Wi-Fi only, battery
Downloader.settings(context).setWifiOnly(true)
```

It needs no setup. It starts with the app process (androidx.startup), carries on downloads from
earlier runs, and adds its own permissions, receiver, FileProvider and foreground-service type
through manifest merging. It works with or without Hilt and with any WorkManager setup. Your app
still has to ask for `POST_NOTIFICATIONS` on Android 13+ (without it downloads run silently) and
`WRITE_EXTERNAL_STORAGE` on Android 9 and below.

Optional configuration: implement `DownloaderConfig.Provider` on your `Application`. The library
reads it before `onCreate`, so it must not use anything injected there.

```kotlin
class MyApp : Application(), DownloaderConfig.Provider {
    override val downloaderConfig = DownloaderConfig(
        okHttpClient = myClient,              // shared pool, auth interceptors…
        publicFolderName = "MyApp",           // Pictures/MyApp, Download/MyApp…
        notifications = NotificationConfig(
            smallIcon = R.drawable.ic_my_download,
            contentIntent = Intent(this, DownloadsActivity::class.java),
            showStatusNotifications = true,   // paused / done / failed / batch notices
        ),
    )
}
```

## Building

Requirements: Android Studio 2026.2+, JDK 17+ (Gradle runs on the JDK Android Studio provides).

```bash
./gradlew assembleDebug          # debug APK
./gradlew assembleRelease        # R8-shrunk release APK (unsigned unless signing is configured)
./gradlew :downloader:publishToMavenLocal   # library AAR + sources into ~/.m2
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
