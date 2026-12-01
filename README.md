# Downloader

A background download library for Android, plus a full app built on it.

- **`:downloader`**: the library. Downloads any file over HTTP(S), one at a time or in batches, in
  the background. Downloads survive the app being closed, killed or the phone rebooting, and resume
  from where they stopped. Files are saved to Pictures/Movies/Music/Download, a folder the user
  picks, or app storage.
- **`:app`**: the Downloader app (Jetpack Compose). It uses the library exactly the way your app
  would, so it doubles as a working example.

Built with Kotlin, Coroutines/Flow, WorkManager, Room, OkHttp and DataStore. The app adds Hilt and
Jetpack Compose (Material 3).

<p align="center">
  <img src="docs/screenshots/downloads.png" width="250" alt="Downloads list: a batch, running, paused, finished and failed downloads">
  &nbsp;
  <img src="docs/screenshots/notifications.png" width="250" alt="Notifications with progress, speed, time left and Pause / Cancel buttons">
  &nbsp;
  <img src="docs/screenshots/add.png" width="250" alt="Add downloads sheet with three links found in shared text">
</p>

**[Download the latest APK](https://github.com/rahulabrol/Downloader/releases/latest)** ·
[See it in action](#a-tour-of-the-app) · [Use the library](#quick-start)

**Contents**

1. [Features](#features)
   · [A tour of the app](#a-tour-of-the-app)
2. [Quick start](#quick-start)
3. [Installing the library](#installing-the-library)
4. [Using the library](#using-the-library): queueing, batches, observing, controls, files, settings, notifications
5. [Configuration](#configuration)
6. [Permissions and what gets merged into your app](#permissions-and-what-gets-merged-into-your-app)
7. [API reference](#api-reference)
8. [How it works](#how-it-works): architecture, life of a download, scheduling, resume, storage, errors
9. [Limits and known behaviour](#limits-and-known-behaviour)
10. [The demo app](#the-demo-app)
11. [Building, testing and publishing](#building-testing-and-publishing), including [releasing](#releasing)

---

## Features

| | |
|---|---|
| **Any file type** | Name and type come from the server (`Content-Disposition`, `Content-Type`), the URL, or the name you pass in. Files are sorted into Images, Videos, Audio, Documents, Archives, Apps and Other. |
| **Single or batch** | `enqueue` one URL, or `enqueueAll` several as a batch with combined progress and pause/resume/cancel/retry for the whole batch. |
| **Survives anything** | All state lives in Room and runs on WorkManager: closing the app, the process being killed, or a reboot do not lose a download. |
| **Resumable** | Interrupted downloads continue with an HTTP `Range` request (checked with `If-Range` so a changed file is never stitched together). |
| **Queue with limits** | At most N downloads at once (1–5, default 3), by priority then age. Optional **Wi-Fi only** (global or per download) and **wait while battery is low**. |
| **Saved where users expect** | Shared storage through MediaStore on Android 10+ (no permission needed), public folders on Android 9 and below, a user-picked folder (Storage Access Framework), or app-private storage. |
| **Notifications included** | Progress with speed and time left, Pause / Resume / Cancel / Retry buttons, "tap to open" when done, one notice per finished batch. All of this can be configured. |
| **Retries** | Network errors, timeouts, 408/429 and 5xx are retried with exponential backoff (up to 5 attempts). 404/403-style errors fail at once with a readable reason. |
| **Free-space check** | A download that cannot fit fails before any bytes arrive ("needs 20.0 GB, 8.1 GB free"). |
| **No DI framework required** | Works in apps with Hilt, Koin or nothing, and with any WorkManager setup. |

### A tour of the app

What follows is one download from start to finish. Every screen is the demo app (`:app`) running
on the library, so your app gets the same behaviour.

<table>
<tr>
<td width="34%"><img src="docs/screenshots/add.png" alt="Add downloads sheet"></td>
<td>

**1. Add links: typed, pasted or shared**

Paste any text, or share it from another app ("Share → Downloader"). Links are picked out
automatically (`LinkExtractor`). Here a message with three links became a batch of three.

- One link: you can give it a file name.
- Several links: they become one **batch** with a name.
- **Save to**: by file type, the Download folder, a folder you pick, or app storage.
- **Only on Wi-Fi** for this download.

Library: `enqueue(DownloadRequest(...))` / `enqueueAll(requests, groupName)`.

</td>
</tr>
<tr>
<td><img src="docs/screenshots/downloads.png" alt="Downloads list with every state"></td>
<td>

**2. Watch it run, with every state in one list**

- **Batch card** (top): "0 of 4 · 4.7 MB/s · 3%", with Pause all and Cancel.
- **Queued**: waiting for a free slot. Here at most 3 run at once, so the 4th waits.
- **Running**: percentage, size, speed and **time left**, with a Pause button.
- **Paused** at 55%. Resume continues from 55.2 MB with an HTTP `Range` request.
- **Done**: the type badge and size; tap to open the file.
- **Failed**: the reason ("Server returned 404"), with a Retry button.

Filter chips (All / Active / Done / Failed / file types) sit on top. Swipe a row to cancel or
remove it (with Undo), or long-press to select several.

Library: everything here comes from `observeAll()` and `observeGroups()`, Flows backed by Room.

</td>
</tr>
<tr>
<td><img src="docs/screenshots/notifications.png" alt="Download notifications"></td>
<td>

**3. Keep going in the background**

Downloads run as foreground work, so they keep going with the app closed and pick up again
after the process is killed or the phone restarts.

- Each running download shows a notification with speed, time left, **Pause** and **Cancel**.
- A batch gets one notification with **Pause all** and **Cancel**.
- Finished files show "Downloaded · 2.7 MB · tap to open". Failures show the reason and a
  **Retry** button.

Library: all of this comes built in; icon, tap target and the optional notices are set in
`NotificationConfig`.

</td>
</tr>
<tr>
<td><img src="docs/screenshots/browse.jpg" alt="Browse photos with multi-select"></td>
<td>

**4. Pick many at once**

The **Browse** tab is a paged photo grid. Tap photos to select them, then **Download** queues
them as one batch. Photos that are already saved show a "Saved" badge and live progress.

Library: one `enqueueAll` call; the badges come from `observeAll()`.

</td>
</tr>
<tr>
<td><img src="docs/screenshots/settings.png" alt="Settings screen"></td>
<td>

**5. Control where and when**

- **Save new downloads to**: by file type (`Pictures/Downloader`, `Movies/Downloader`, …), the
  Download folder, any folder you pick (even an SD card), or app-only storage.
- **Downloads at once**: 1–5.
- **Only on Wi-Fi**: downloads on mobile data stop, and start again by themselves when Wi-Fi
  returns.
- **Wait while battery is low.**
- **Notification permission** status with a shortcut to system settings.

Library: `Downloader.settings(context)`; changes apply to the running queue at once.

</td>
</tr>
<tr>
<td><img src="docs/screenshots/dark.png" alt="Downloads list in dark mode"></td>
<td>

**6. Light and dark**

Material 3, with Material You colours on Android 12+ and a matching palette below that. Dark mode
follows the system.

</td>
</tr>
</table>

---

## Quick start

```kotlin
// 1. build.gradle.kts
dependencies {
    implementation("com.github.rahulabrol:downloader:1.0.0")
}

// 2. Anywhere you have a Context (Activity, ViewModel via Application, Service…)
val downloads = Downloader.manager(context)

lifecycleScope.launch {
    val id = downloads.enqueue(DownloadRequest("https://example.org/report.pdf"))

    downloads.observe(id).collect { download ->
        when (download?.status) {
            DownloadStatus.RUNNING -> progressBar.progress = ((download.progress ?: 0f) * 100).toInt()
            DownloadStatus.COMPLETED -> startActivity(FileIntents.view(this@MyActivity, download.destinationUri!!, download.mimeType))
            DownloadStatus.FAILED -> showError(download.errorMessage)
            else -> Unit
        }
    }
}
```

That's all the setup needed. There's no `init()` call and no manifest entries to add. On Android
13+, ask for the `POST_NOTIFICATIONS` permission if you want users to see the notifications (see
[Permissions](#permissions-and-what-gets-merged-into-your-app)).

---

## Installing the library

**Requirements:** minSdk 24 (Android 7.0), compileSdk 37, Java 17, Kotlin 2.x (the library is
written in Kotlin; its API uses coroutines and `Flow`).

**Option A: inside this repository** (as the demo app does):

```kotlin
// settings.gradle.kts
include(":downloader")

// app/build.gradle.kts
dependencies { implementation(project(":downloader")) }
```

**Option B: from another project, through Maven Local**

```bash
./gradlew :downloader:publishToMavenLocal   # puts com.github.rahulabrol:downloader:1.0.0 in ~/.m2
```

```kotlin
// settings.gradle.kts of the other project
dependencyResolutionManagement { repositories { mavenLocal(); google(); mavenCentral() } }

// its app/build.gradle.kts
dependencies { implementation("com.github.rahulabrol:downloader:1.0.0") }
```

**Option C: GitHub Packages** (every [release](https://github.com/rahulabrol/Downloader/releases)
is published there). GitHub's Maven registry asks for a login even for public packages: use your
GitHub username and a [personal access token](https://github.com/settings/tokens) with the
`read:packages` scope.

```properties
# ~/.gradle/gradle.properties (not in the project, so the token is never committed)
gpr.user=your-github-username
gpr.key=ghp_your_token_with_read_packages
```

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven {
            url = uri("https://maven.pkg.github.com/rahulabrol/Downloader")
            credentials {
                username = providers.gradleProperty("gpr.user").get()
                password = providers.gradleProperty("gpr.key").get()
            }
        }
    }
}

// app/build.gradle.kts
dependencies { implementation("com.github.rahulabrol:downloader:1.0.0") }
```

**Option D: the AAR file.** Each GitHub Release also has `downloader-<version>.aar` attached. A
bare AAR doesn't bring its dependencies along, so add them yourself (see
`downloader/build.gradle.kts`). Options A–C are easier.

The library brings OkHttp and kotlinx-coroutines in as API dependencies (they appear in its public
API). Room, WorkManager, DataStore, androidx.startup, kotlinx-serialization and Timber come in as
runtime dependencies. No ProGuard/R8 rules are needed: every library involved ships its own.

---

## Using the library

Everything starts from two objects:

```kotlin
val downloads: DownloadManager = Downloader.manager(context)       // queue, control, observe
val settings: DownloaderSettings = Downloader.settings(context)    // defaults for every download
```

Both are process-wide singletons; calling these functions again is cheap and returns the same
instance. Every `suspend` function is safe to call from the main thread.

### Queue one download

```kotlin
val id: Long = downloads.enqueue(
    DownloadRequest(
        url = "https://example.org/files/video.mp4",
        fileName = "Holiday.mp4",                     // optional; otherwise derived from the server/URL
        headers = mapOf("Authorization" to "Bearer $token"),  // optional; sent on every attempt
        networkPolicy = NetworkPolicy.UNMETERED_ONLY, // optional; this one waits for Wi-Fi
        priority = 10,                                // optional; higher starts first
        destination = Destination.Downloads,          // optional; null = the user's "Save to" setting
    ),
)
```

`enqueue` throws `IllegalArgumentException` if the URL is not a valid http(s) link. The returned id
is permanent: use it to observe and control this download, including after the app restarts.

### Queue a batch

```kotlin
val groupId: Long = downloads.enqueueAll(
    requests = urls.map { DownloadRequest(it) },
    groupName = "Holiday photos",
)
```

All rows are inserted in one transaction. If **any** URL is invalid, nothing is queued and the
`IllegalArgumentException` names the bad links. Batch files queue alongside single downloads under
the same concurrency limit.

### Find links in text

Handy for share targets and paste boxes:

```kotlin
val urls = LinkExtractor.extract("Look: https://a.org/x.pdf, and (https://b.org/y.zip)!")
// ["https://a.org/x.pdf", "https://b.org/y.zip"] — order kept, duplicates and trailing punctuation dropped
```

### Observe

Every observer is a cold `Flow` backed by Room. It emits right away and again on every change, so
it works naturally with `collectAsStateWithLifecycle()`, `stateIn`, LiveData conversion, and so on.

```kotlin
downloads.observe(id)          // Flow<Download?>          — null once removed
downloads.observeAll()         // Flow<List<Download>>     — everything, newest first
downloads.observeGroup(groupId)// Flow<DownloadGroup?>     — one batch with combined progress
downloads.observeGroups()      // Flow<List<DownloadGroup>>
```

What a `Download` gives you:

| Property | Meaning |
|---|---|
| `id`, `groupId` | Its id, and its batch id (null for single downloads) |
| `url`, `fileName`, `mimeType`, `category` | Name/type are filled in once the server answers |
| `status` | `QUEUED`, `RUNNING`, `PAUSED`, `COMPLETED`, `FAILED`, `CANCELLED` (`status.isActive` = queued or running) |
| `downloadedBytes`, `totalBytes` | `totalBytes` is `-1` when the server does not send a size |
| `progress` | `0f..1f`, or `null` while the size is unknown |
| `bytesPerSecond`, `secondsLeft` | Smoothed speed and time left while running (null when unknown) |
| `errorMessage` | Why it failed, in words a user can read (also set while waiting to retry) |
| `destinationUri` | Where the finished file is: `content://` (shared storage / picked folder) or `file://` (app storage) |
| `createdAt`, `completedAt` | Epoch millis |

A `DownloadGroup` has `name`, `totalFiles` (cancelled files not counted), `completedFiles`,
`failedFiles`, `activeFiles`, `pausedFiles`, `downloadedBytes`, `totalBytes` (null while any size
is unknown) and `progress` (0..1). Progress is measured in bytes when every size is known, and
otherwise by each file's own progress, so the bar keeps moving.

To show sizes and times the same way the notifications do:

```kotlin
DownloadText.progress(d.downloadedBytes, d.totalBytes, d.bytesPerSecond, d.secondsLeft)
// "62% · 312 MB of 504 MB · 8.1 MB/s · 24 s left"
DownloadText.formatBytes(1_500_000)   // "1.4 MB"
DownloadText.formatDuration(7260)     // "2 h 1 min"
```

### Control

```kotlin
downloads.pause(id)        // keeps the partial bytes; resume continues from them
downloads.resume(id)
downloads.retry(id)        // a FAILED download (or a CANCELLED one) starts again
downloads.cancel(id)       // stops it and deletes the partial bytes; the row stays as CANCELLED

downloads.pauseGroup(groupId)
downloads.resumeGroup(groupId)
downloads.retryGroup(groupId)   // retries only the batch's failed files
downloads.cancelGroup(groupId)

downloads.remove(listOf(id1, id2), deleteFiles = true)  // drop from the list; optionally delete saved files
```

Every control is idempotent and safe to race. Pausing an already-finished download does nothing,
and a worker that is just stopping can never overwrite a pause or cancel (see
[Status rules](#status-rules)).

### Open or share a finished file

```kotlin
val intent = FileIntents.view(context, download.destinationUri!!, download.mimeType)
context.startActivity(intent)   // ACTION_VIEW with read permission granted
```

App-storage files are handed out through the library's own `FileProvider`, so you don't need to
declare one. Shared-storage files are already `content://` URIs.

### Settings (defaults for every download)

```kotlin
val settings = Downloader.settings(context)

settings.destination        // Flow<Destination>       — default "Save to"
settings.schedulingConfig   // Flow<SchedulingConfig>  — maxConcurrent, wifiOnly, waitWhileBatteryLow

settings.setDestination(Destination.ByFileType)
settings.setMaxConcurrent(2)            // clamped to 1..5
settings.setWifiOnly(true)
settings.setWaitWhileBatteryLow(true)
```

Settings are stored on the device (DataStore file `downloader_settings`) and take effect at once:
lowering the limit starts fewer new downloads, and turning on Wi-Fi only stops downloads on mobile
data and starts them again when Wi-Fi returns. A download's destination is fixed when it is queued,
so changing the setting later never moves files that are already queued.

**Letting the user pick a folder:**

```kotlin
val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
    if (uri != null) lifecycleScope.launch {
        settings.setDestination(Destination.Folder(uri.toString()))   // keeps the permission across reboots
    }
}
pickFolder.launch(null)
```

To use a picked folder for **one** download only, call
`settings.keepFolderAccess(uri.toString())` and pass `Destination.Folder(uri.toString())` in the
`DownloadRequest`.

### Destinations

| `Destination` | Android 10+ | Android 7–9 |
|---|---|---|
| `ByFileType` (default) | MediaStore: images → `Pictures/<folder>`, video → `Movies/<folder>`, audio → `Music/<folder>`, anything else → `Download/<folder>` | Same public folders (needs `WRITE_EXTERNAL_STORAGE`; without it, the app's own external folder) + media scan |
| `Downloads` | Everything in `Download/<folder>` | Same |
| `Folder(treeUri)` | The folder the user picked (SAF) | Same |
| `AppStorage` | `files/downloads/<Category>/`, private to the app and removed when it is uninstalled | Same |

`<folder>` is `Downloader` unless you set `DownloaderConfig.publicFolderName`. Names that are
already taken get a number (`report (1).pdf`); this stays correct when two downloads with the same
name finish at the same moment.

### Notifications

By default the library shows:

- a **progress notification** for each running download (speed, time left, Pause / Cancel). Android
  requires this for long-running background work, so it can't be turned off;
- **paused** (Resume / Cancel), **done** (tap opens the file) and **failed** (reason + Retry)
  notices for single downloads;
- for batches, one ongoing **batch notification** (Pause all / Resume all / Cancel), then one
  **"4 of 5 downloaded · 1 failed"** notice with Retry failed, instead of a notice per file.

Channels: "Downloads in progress" (`downloads_progress`, silent) and "Finished downloads"
(`downloads_finished`). Icon, tap target and the optional notices are set in
[`NotificationConfig`](#configuration).

---

## Configuration

Optional. Let your `Application` implement `DownloaderConfig.Provider`:

```kotlin
class MyApp : Application(), DownloaderConfig.Provider {

    override val downloaderConfig: DownloaderConfig
        get() = DownloaderConfig(
            // Your own client: shared connection pool, auth/user-agent interceptors, timeouts…
            // Avoid HttpLoggingInterceptor at BODY level — it would buffer whole files in memory.
            okHttpClient = OkHttpClient.Builder().addInterceptor(UserAgentInterceptor()).build(),

            // Folder inside Pictures/Movies/Music/Download on shared storage.
            publicFolderName = "MyApp",

            notifications = NotificationConfig(
                smallIcon = R.drawable.ic_stat_download,                       // monochrome
                contentIntent = Intent(this, DownloadsActivity::class.java),   // default: launcher activity
                showStatusNotifications = true,                                // paused/done/failed/batch notices
            ),
        )
}
```

> **Important:** the library reads this **once, when the process starts, before
> `Application.onCreate`**, because downloads may need to continue as soon as the process comes up.
> Don't use anything that is set up in `onCreate`, such as Hilt-injected fields or a DI container
> started there. Build what you need directly in the getter, as above.

| Field | Default | Notes |
|---|---|---|
| `okHttpClient` | `OkHttpClient()` | Used for all downloads. Redirects are followed by OkHttp. |
| `publicFolderName` | `"Downloader"` | Shared-storage subfolder name. |
| `notifications.smallIcon` | the library's download arrow | |
| `notifications.contentIntent` | your launcher activity | Opened by every notification except "done" (which opens the file). |
| `notifications.showStatusNotifications` | `true` | `false` keeps only the required progress notification. Use it if you show your own. |

**Turning off automatic startup.** The library starts through androidx.startup. If your app removes
`InitializationProvider` or this initializer, call `Downloader.manager(context)` early (for example
in `Application.onCreate`). Otherwise downloads queued in an earlier run wait until something
touches the library. To start it from your own initializer, depend on
`com.downloader.core.DownloaderInitializer`.

**WorkManager.** The library uses `WorkManager.getInstance(context)` and works with the default
initializer, or with an on-demand `Configuration.Provider` (including Hilt's `HiltWorkerFactory`).
`DownloadWorker` has the standard `(Context, WorkerParameters)` constructor, so any factory that
falls back to the default can create it. If your custom `WorkerFactory` returns `null` for workers it
doesn't know (the usual pattern), nothing else is needed.

---

## Permissions and what gets merged into your app

The library's manifest is merged into yours automatically:

| Entry | Why |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | Downloading; Wi-Fi-only rules |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` | Running downloads are foreground work, so the system doesn't kill them mid-file |
| `POST_NOTIFICATIONS` | Declared only; **your app asks for it** at runtime on Android 13+ |
| `WRITE_EXTERNAL_STORAGE` (`maxSdkVersion=28`) | Public folders on Android 9 and below; **your app asks for it** there |
| `SystemForegroundService` with `foregroundServiceType="dataSync"` | WorkManager's foreground service, with the type the worker uses |
| `DownloadActionReceiver` (not exported) | Notification buttons |
| `FileProvider` with authority `${applicationId}.downloader.files` | "Open" for app-storage files; its own authority, so it never clashes with yours |
| `DownloaderInitializer` in androidx.startup | Starts the library with the process |

Asking for the runtime permissions:

```kotlin
// Android 13+: notifications (without it downloads still work, silently)
if (Build.VERSION.SDK_INT >= 33) requestPermission.launch(Manifest.permission.POST_NOTIFICATIONS)

// Android 9 and below: only if you save to shared storage (ByFileType / Downloads)
if (Build.VERSION.SDK_INT <= 28) requestPermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
```

The demo app asks for both together the first time the user starts a download
(`rememberDownloadPermissionsRequest` in `MainActivity.kt`). Granting storage while a download is
running is fine: Android 9 updates the running process's storage access, and the file goes to the
public folder.

The library also uses its own database (`downloader.db`), DataStore file (`downloader_settings`)
and folders (`files/downloads/`, `no_backup/downloads/parts/`). All its resources are prefixed
`downloader_`.

---

## API reference

Everything public lives in `com.downloader.core` and its subpackages. The library is compiled in
Kotlin explicit-API mode, so anything not listed here is internal.

| Type | Package | Purpose |
|---|---|---|
| `Downloader` | `core` | Entry point: `manager(context)`, `settings(context)` |
| `DownloaderConfig`, `DownloaderConfig.Provider`, `NotificationConfig` | `core` | Configuration |
| `DownloaderInitializer` | `core` | androidx.startup initializer |
| `DownloadManager` | `core.download` | Queue, control, observe |
| `DownloaderSettings` | `core.settings` | Default destination and scheduling rules |
| `DownloadRequest`, `Download`, `DownloadGroup` | `core.download.model` | Requests and observed state |
| `DownloadStatus`, `DownloadCategory`, `NetworkPolicy`, `Destination`, `SchedulingConfig` | `core.download.model` | Enums and value types |
| `FileIntents` | `core.download` | `view(context, uri, mimeType)`: open a finished file |
| `LinkExtractor` | `core.download` | `extract(text)`: find http(s) links in free text |
| `DownloadText` | `core.download` | `progress`, `percent`, `formatBytes`, `formatDuration` |

```kotlin
interface DownloadManager {
    suspend fun enqueue(request: DownloadRequest): Long
    suspend fun enqueueAll(requests: List<DownloadRequest>, groupName: String): Long
    suspend fun pause(id: Long)
    suspend fun resume(id: Long)
    suspend fun retry(id: Long)
    suspend fun cancel(id: Long)
    suspend fun pauseGroup(groupId: Long)
    suspend fun resumeGroup(groupId: Long)
    suspend fun retryGroup(groupId: Long)
    suspend fun cancelGroup(groupId: Long)
    suspend fun remove(ids: List<Long>, deleteFiles: Boolean = false)
    fun observe(id: Long): Flow<Download?>
    fun observeAll(): Flow<List<Download>>
    fun observeGroup(groupId: Long): Flow<DownloadGroup?>
    fun observeGroups(): Flow<List<DownloadGroup>>
}
```

`DownloadManager` is an interface, so in your own unit tests you can replace it with a fake.

---

## How it works

### Architecture

```mermaid
flowchart TB
    subgraph App["Your app"]
        UI["Screens / ViewModels"]
    end

    subgraph Lib[":downloader library"]
        DL["Downloader<br/>(entry point, object graph)"]
        DM["DownloadManager"]
        ST["DownloaderSettings<br/>(DataStore)"]
        SC["DownloadScheduler<br/>+ DispatchPlanner"]
        DB[("Room<br/>downloads, download_groups")]
        WM["WorkManager<br/>unique work 'download-&lt;id&gt;'"]
        WK["DownloadWorker<br/>(foreground, dataSync)"]
        HD["HttpDownloader<br/>(OkHttp, Range/If-Range)"]
        FS["FileStore<br/>(MediaStore / public dirs / SAF / app)"]
        NC["NotificationCoordinator"]
        NT["DownloadNotifications"]
        RX["DownloadActionReceiver"]
        NM["NetworkMonitor"]
    end

    UI -- "enqueue / pause / cancel" --> DM
    UI -. "observe (Flow)" .-> DB
    UI --> ST
    DL --> DM
    DM -- "insert / status writes" --> DB
    DM --> SC
    SC -- "reads queue" --> DB
    SC -- "schedule / cancel" --> WM
    ST -- "limits, Wi-Fi only" --> SC
    NM -- "Wi-Fi ↔ mobile" --> SC
    WM --> WK
    WK --> HD
    WK --> FS
    WK -- "progress, status" --> DB
    WK -- "slot freed" --> SC
    WK -- "progress notification" --> NT
    DB -. "changes" .-> NC
    NC --> NT
    NT -- "button taps" --> RX
    RX --> DM
```

The rules that hold it together:

1. **Room is the single source of truth.** Workers write progress and status to the database.
   Screens, notifications and your app only *read* it through Flows. Nothing keeps download state
   in memory, so rotation, process death and reboots lose nothing.
2. **WorkManager owns execution.** Each running download is one unique work item
   (`download-<id>`), so it survives process death, respects constraints (network, battery) and
   retries with backoff.
3. **The scheduler, not WorkManager, enforces the concurrency limit.** WorkManager has no "at most N
   of this kind" option. Only rows the scheduler has *dispatched* get WorkManager work, so a
   download waiting for a slot or for Wi-Fi never holds a WorkManager slot.
4. **Status writes are conditional.** Every transition is an `UPDATE … WHERE status IN (…)`, so a
   worker that is being stopped cannot undo a pause or cancel that happened meanwhile.
5. **No DI framework inside.** `DownloaderGraph` builds every object once per process. This is
   what lets the library work in any app.

### Startup

```mermaid
sequenceDiagram
    participant P as App process
    participant S as androidx.startup
    participant D as Downloader
    participant A as Application.onCreate
    participant G as DownloaderGraph

    P->>S: process starts (ContentProvider)
    S->>D: DownloaderInitializer.create()
    D->>G: build graph (reads DownloaderConfig.Provider)
    G-->>G: post start() to the main thread
    P->>A: onCreate (your DI, WorkManager config…)
    G->>G: start(): reschedule queued work,<br/>watch settings + network,<br/>start notification coordinator
```

Background work is posted until after `Application.onCreate`, so an app that configures WorkManager
in `onCreate` is never raced. A worker that WorkManager starts in a fresh process builds the graph
on demand in the same way.

### Life of a download

```mermaid
stateDiagram-v2
    [*] --> QUEUED: enqueue / enqueueAll
    QUEUED --> RUNNING: scheduler gives it a slot,<br/>worker starts
    RUNNING --> COMPLETED: saved to destination
    RUNNING --> QUEUED: system stopped the worker<br/>(constraints, quota) / retryable error
    RUNNING --> FAILED: fatal error, or 5th attempt
    QUEUED --> PAUSED: pause
    RUNNING --> PAUSED: pause (partial bytes kept)
    PAUSED --> QUEUED: resume
    FAILED --> QUEUED: retry
    QUEUED --> CANCELLED: cancel
    RUNNING --> CANCELLED: cancel (partial bytes deleted)
    PAUSED --> CANCELLED: cancel
    FAILED --> CANCELLED: cancel
    CANCELLED --> QUEUED: retry
    COMPLETED --> [*]: remove
```

Step by step, inside `DownloadWorker`:

1. **Claim the row**: `QUEUED → RUNNING` (conditional). If the user paused or cancelled while the
   work was waiting, the claim fails and the worker exits quietly. A per-download mutex makes a
   resumed worker wait until a just-stopped one has fully unwound, so two workers never write the
   same file.
2. **Go foreground** with the progress notification (type `dataSync`).
3. **Request**: `GET` with the stored headers. With partial bytes on disk and a stored `ETag` or
   `Last-Modified`, it adds `Range: bytes=<n>-` and `If-Range`.
4. **On the first response**: work out the file name (your name → `Content-Disposition` → URL path
   → `download`, plus an extension from the MIME type when there is none), the MIME type and
   category. Store them and the size, then check free space (remaining bytes, plus a second copy
   when the save copies, plus a 50 MB margin).
5. **Stream** to `no_backup/downloads/parts/<id>.part` in 64 KB chunks with `Long` counters. Before
   each chunk it checks for cancellation, so pause and cancel take effect at once. Progress and
   speed are written to Room at most every 250 ms. The notification updates once a second.
6. **Save**: move or copy the finished part file to its destination (see
   [Storage](#storage)), then mark it `COMPLETED` with the final URI. If a cancel arrived during the
   save, the saved file is deleted again.
7. **Free the slot**: whatever the outcome, the worker calls the scheduler, which starts the next
   queued download.

### Scheduling

`DownloadScheduler.dispatch()` runs whenever a slot may have freed or the rules changed: after
every enqueue, pause, resume, cancel and worker exit, when a setting changes, and when the network
switches between Wi-Fi and mobile data. It is idempotent and serialised by a mutex.

1. Read the settings (`maxConcurrent`, `wifiOnly`, `waitWhileBatteryLow`) and whether the network
   is unmetered.
2. **Stop** dispatched downloads that may no longer run (they need Wi-Fi and Wi-Fi is gone). They
   go back to the queue and their work is cancelled. The partial bytes are kept.
3. **Start** the best waiting downloads that may run (by `priority` desc, then age) until
   `maxConcurrent` are dispatched. Each gets unique WorkManager work with matching constraints
   (`UNMETERED` or `CONNECTED`, battery-not-low), expedited when quota allows.
4. If the Wi-Fi or battery setting changed, already-queued work is re-enqueued with the new
   constraints.

Lowering the limit never stops running downloads; it just starts fewer new ones. On every process
start, `reschedule()` makes sure every dispatched row still has its WorkManager work, and puts back
in the queue any row left `RUNNING` without a slot.

The planning is a pure function (`DispatchPlanner`), tested on the JVM.

### Resume rules

| Server answer to a `Range` request | What happens |
|---|---|
| `206 Partial Content` starting at our offset | Append to the part file |
| `206` starting somewhere else | Discard the part file, retry from zero |
| `200 OK` | The file changed (`If-Range` failed) or ranges aren't supported: start over from zero |
| `416` and our bytes equal the full size | Already complete: go straight to saving |
| `416` otherwise | Discard and restart once |
| No `ETag`/`Last-Modified` was stored | Partial bytes are not trusted; start from zero |

### Storage

- **Android 10+ shared storage (MediaStore):** insert with `IS_PENDING=1`, copy, then clear
  `IS_PENDING`, so other apps never see a half-written file. The free name is picked under a lock
  and counts pending entries, so two same-name downloads finishing together get distinct files. If
  a media collection rejects the MIME type, the file goes to Downloads instead.
- **Android 7–9 shared storage:** the public folder (with `WRITE_EXTERNAL_STORAGE`) or, without
  the permission, the app's external folder. Followed by a media scan.
- **Picked folder:** `DocumentsContract.createDocument` in the tree. If the folder was deleted or
  access revoked, it fails with "Can't save to the chosen folder".
- **App storage:** an atomic rename into `files/downloads/<Category>/` (no copy).
- Part files live in `no_backup/`, which the system never clears mid-download and which is not
  backed up.

### Errors and retries

| Error | Retried? | Message shown |
|---|---|---|
| Network failure / timeout / connection dropped | Yes | The I/O error |
| HTTP 408, 429, 5xx | Yes | "Server returned 503" |
| HTTP 404, 403, 410 and other 4xx | No (partial bytes deleted) | "Server returned 404" |
| Wrong byte range / truncated body | Yes | "Connection closed after X of Y bytes" |
| Not enough space (checked up front, or `ENOSPC`) | No | "Not enough storage: needs 20.0 GB, 8.1 GB free" |
| Picked folder gone or permission revoked | No | "Can't save to the chosen folder…" |
| Failure writing the destination | No | The I/O error |

Retries use WorkManager's exponential backoff starting at 10 s, for up to **5 attempts**. While
waiting, the row is `QUEUED` with `errorMessage` set. After the last attempt it becomes `FAILED`;
`retry(id)` starts over with a fresh attempt count.

### Status rules

All transitions are conditional updates in `DownloadDao`, for example
`pause = UPDATE … SET status='PAUSED' WHERE id=? AND status IN ('QUEUED','RUNNING')`. Combined with
the per-download mutex this gives:

- pause/cancel always win over a worker that is stopping at the same moment;
- a cancel that arrives while the file is being saved deletes the saved file;
- double taps, repeated notification actions and racing screens are harmless.

### Module map

| Package (`:downloader`) | Contents |
|---|---|
| `core` | `Downloader`, `DownloaderConfig`, `DownloaderInitializer`, `DownloaderGraph` |
| `core/database` | `DownloaderDatabase` (v4, auto-migrations, schemas in `downloader/schemas`), `DownloadEntity`, `DownloadDao` |
| `core/download` | `DownloadManager`, `DownloadScheduler`/`DispatchPlanner`, `DownloadWorker`, `HttpDownloader`, `FileStore`, `FileNameResolver`, `MimeTypes`, `NetworkMonitor`, `TransferRateMeter`, public helpers |
| `core/download/model` | Public models |
| `core/notification` | `DownloadNotifications`, `NotificationCoordinator` (+ transition logic), `DownloadActionReceiver` |
| `core/settings` | `DownloaderSettings` |

A longer walkthrough with diagrams is in
[`docs/downloader-blueprint.html`](docs/downloader-blueprint.html), and the phase-by-phase history
in [`docs/MODERN_DOWNLOADER_PLAN.md`](docs/MODERN_DOWNLOADER_PLAN.md).

---

## Limits and known behaviour

- **One connection per file.** No segmented/multi-connection downloads yet (the Range support makes
  them possible later).
- **Plain HTTP(S) files only.** No HLS/DASH streams, torrents or site-specific extractors.
- **Android 15+ limits `dataSync` foreground work** to about 6 hours per 24 hours. A very long
  download is stopped and continues later from where it was.
- **After the process is killed in the background**, Android may wait several minutes before
  restarting the work. Opening the app reschedules it at once.
- **A download waiting in retry backoff keeps its slot** (at most 5 attempts).
- **Cleartext `http://`** follows your app's network security config. Android blocks it by default.
- **One instance per process.** The library is a process-wide singleton; multi-process apps
  should use it from one process.
- **Tested on** Android 9 (API 28) and Android 17 (API 37) emulators: the full device test suite
  plus manual checks of saving, notifications, pause/resume/cancel and opening files. The
  MediaStore tests run only on Android 10+. Android 7–8 and 10–16 aren't tested on a device.

---

## The demo app

`:app` is a complete downloader built on the library (screenshots in
[A tour of the app](#a-tour-of-the-app)):

- **Downloads**: filter chips (All / Active / Done / Failed, plus file types), batch cards with
  progress and Pause all, rows with speed and time left, swipe to cancel/remove with Undo,
  long-press multi-select, tap to open.
- **Add sheet**: paste any text, links are found automatically. File name for one link or batch
  name for several, Save to, Wi-Fi only.
- **Share target**: "Share → Downloader" from any app.
- **Browse**: a Paging 3 photo grid (picsum.photos) with multi-select → one batch.
- **Settings**: Save to (with folder picker), downloads at once, Wi-Fi only, battery, notification
  permission status.

How it uses the library: `DownloadModule` hands `Downloader.manager(context)` and
`Downloader.settings(context)` to Hilt, and ViewModels inject them. The app's `Application` class
is plain. It doesn't even implement `DownloaderConfig.Provider`, because the defaults suit it.

| Package (`:app`) | Contents |
|---|---|
| `di` | Hilt modules (network for Browse, the library's objects) |
| `data` | Picsum API and paging source |
| `ui` | Compose screens: Downloads, Add sheet, Browse, Settings, theme |
| `debug` (debug builds) | adb receiver for driving downloads |

---

## Building, testing and publishing

Requirements: Android Studio 2026.2+, JDK 17+.

```bash
./gradlew assembleDebug                      # debug APK
./gradlew assembleRelease                    # R8-shrunk release APK (signed when keystore.properties exists)
./gradlew :downloader:publishToMavenLocal    # library AAR + sources into ~/.m2
```

Checks:

```bash
./gradlew spotlessCheck               # ktlint formatting (spotlessApply fixes it)
./gradlew lint                        # Android lint for both modules; any warning fails the build
./gradlew testDebugUnitTest           # JVM tests: engine against MockWebServer, naming/MIME, scheduling, UI logic
./gradlew connectedDebugAndroidTest   # device tests: Room + migrations, MediaStore, worker end to end, notifications, Compose UI
```

Most tests are in the library (`downloader/src/test`, `downloader/src/androidTest`). The device
tests run the real `DownloadWorker` against a local MockWebServer, which the library's test APK
alone may reach over cleartext. Note that `connectedDebugAndroidTest` uninstalls the app when it
finishes, which clears its data and notification permission on that device.

### Releasing

Releases are published on GitHub only: a signed APK and the library AAR on the
[Releases](https://github.com/rahulabrol/Downloader/releases) page, and the library in this
repository's **Packages**. Versions follow `MAJOR.MINOR.PATCH`:

| Bump | When |
|---|---|
| `MAJOR` | A breaking change to the library's public API or behaviour (e.g. a removed method, a changed default) |
| `MINOR` | New features that keep existing code working |
| `PATCH` | Bug fixes only |

The app and the library share one version. `VERSION_NAME` in `gradle.properties` is what local
builds use. A release takes its version from the git tag instead, and the app's `versionCode` is
derived as `MAJOR × 10000 + MINOR × 100 + PATCH` (so `MINOR` and `PATCH` stay below 100).

**To release** (from `master`, after merging):

```bash
# 1. set VERSION_NAME in gradle.properties to the new version, commit it
# 2. tag and push — the tag starts the release workflow
git tag v1.2.0
git push origin v1.2.0
```

`.github/workflows/release.yml` then:
1. checks the tag is `vMAJOR.MINOR.PATCH`;
2. runs the formatting check, lint and unit tests;
3. builds the signed release APK and the library AAR, and verifies the APK signature;
4. publishes `com.github.rahulabrol:downloader:<version>` to GitHub Packages;
5. creates the GitHub Release `v<version>` with `Downloader-<version>.apk`,
   `downloader-<version>.aar`, `SHA256SUMS.txt` and notes generated from the merged pull requests.

A version can only be published to GitHub Packages once. To fix a bad release, release the next
`PATCH` version.

**Signing.** The release key is never committed (`*.jks`, `*.keystore` and `keystore.properties`
are git-ignored).

- *Locally*: `keystore.properties` in the project root, with `storeFile`, `storePassword`,
  `keyAlias`, `keyPassword`. Without it, `assembleRelease` builds an unsigned APK.
- *On GitHub*: repository secrets `SIGNING_KEYSTORE_BASE64` (output of
  `base64 -i release.jks`), `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`.
  The workflow writes the keystore to a temporary file and deletes it afterwards.
- `RELEASE_TOKEN`: the maintainer's own GitHub token with `repo` and `write:packages`. The release
  and the package are published with it, so they show the maintainer as author rather than the
  github-actions bot.

Keep a backup of the keystore and its passwords. Android only installs an update over an existing
app if it's signed with the same key, so losing the key means users have to uninstall to update.

### Debug tools

Debug builds of the app include a receiver for driving downloads from the command line. It isn't
in release builds, and it's protected by the `DUMP` permission so only the adb shell can use it:

```bash
adb shell am broadcast -n com.downloader/.debug.DebugDownloadReceiver \
    -a com.downloader.debug.ENQUEUE --es url https://example.org/big.zip
adb shell am broadcast -n com.downloader/.debug.DebugDownloadReceiver \
    -a com.downloader.debug.ENQUEUE_BATCH --es urls "https://a,https://b" --es name "'My batch'"
# also PAUSE / RESUME / CANCEL with --el id N, and PAUSE_GROUP / RESUME_GROUP / CANCEL_GROUP with --el group N
```

The app must have been opened once after install before broadcasts reach it.
