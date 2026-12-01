# Modern Downloader — Upgrade Plan

Branch: `feature/modern-downloader`

Goal: turn the current picsum image demo into a general-purpose downloader that can fetch
**any file type** (images, video, audio, documents, archives, APKs, …), **singly or in batches**,
reliably in the background, built on **Kotlin, Coroutines/Flow, WorkManager, Room, OkHttp and Hilt**.

---

## 1. Where the project is today

| Area | Current state | Problem |
|---|---|---|
| Build | AGP 4.0.1, Kotlin 1.4.0, `jcenter()`, Groovy `ext.versions`, wrapper bumped to Gradle 8.10 | AGP 4.0.1 cannot run on Gradle 8.10 — **the project does not build as-is**. jcenter is shut down. |
| SDK | `compileSdk/targetSdk 30`, `minSdk 21` | Play Store requires a much newer targetSdk; no runtime handling for API 29+ storage, 33+ notifications, 34+ FGS types. |
| Download engine | `Downloader.java` — a raw `Thread` + `URLConnection` + `Handler` messages | No resume, no retry, no cancellation besides `interrupt()`, dies with the process, leaks the Handler, progress int overflow on >2 GB (`int fileSize`). |
| Background | `DownloaderService` (bound, only shows a notification), `DownloadService` (commented-out IntentService) | Neither actually downloads; IntentService is deprecated; background-start restrictions on API 26+. |
| Storage | `Environment.getExternalStorageDirectory()` + `WRITE_EXTERNAL_STORAGE` | Broken on API 29+ (scoped storage). Must use MediaStore / SAF. |
| File typing | `FileType` enum from URL extension; throws on unknown extension | URLs often have no extension (e.g. picsum). Should use `Content-Type` / `Content-Disposition`. |
| UI | Views + `kotlin-android-extensions` synthetics, adapter starts downloads itself | Synthetics are removed in Kotlin 1.8+. Download state lives in the ViewHolder and is lost on scroll/rotation. |
| DI | Hilt `2.28-alpha`, `ApplicationComponent`, `@ViewModelInject` | All removed APIs in stable Hilt. |
| State | `Example.isDownloaded` in memory, `Utils.isFileExistsInLocal` path guessing | No persistent download history. |

---

## 2. Target architecture

```
┌──────────────────────── UI (Jetpack Compose, Material 3) ────────────────────────┐
│  DownloadsScreen   AddDownloadSheet   BrowseScreen (picsum demo)   Settings      │
│        │ collects StateFlow                                                     │
│   ViewModels  ──────────────►  DownloadManager (public API, Hilt singleton)      │
└───────────────────────────────────────┬─────────────────────────────────────────┘
                                        │
          ┌─────────────────────────────┼──────────────────────────────┐
          ▼                             ▼                              ▼
   Room (single source of truth)   DownloadScheduler              FileStore
   downloads / groups tables       (queue + concurrency,          (MediaStore / SAF /
   Flow<List<Download>>             enqueues WorkManager)          app-private)
          ▲                             │
          │ progress/status writes      ▼
          └──────────────────── DownloadWorker (CoroutineWorker, foreground)
                                        │
                                        ▼
                                 HttpDownloader (OkHttp, Range/resume,
                                 throttled progress Flow, checksum)
```

**Principles**
- **Room is the source of truth.** Workers write progress/status to Room; UI only observes Room. No Handler, no ViewHolder state.
- **WorkManager owns execution.** Each download = one unique work (`"download-<id>"`), survives process death and reboot, retries with backoff, honours constraints (network type, battery, storage).
- **Coroutines everywhere.** `suspend` I/O on `Dispatchers.IO`, cooperative cancellation via `ensureActive()` inside the copy loop, progress as `Flow` throttled to ~4 updates/sec.

### Public API (what the UI talks to)

```kotlin
interface DownloadManager {
    suspend fun enqueue(request: DownloadRequest): Long                       // single
    suspend fun enqueueAll(requests: List<DownloadRequest>, groupName: String? = null): Long // batch → groupId
    suspend fun pause(id: Long)
    suspend fun resume(id: Long)
    suspend fun cancel(id: Long, deleteFile: Boolean = true)
    suspend fun retry(id: Long)
    suspend fun pauseGroup(groupId: Long) / resumeGroup / cancelGroup
    fun observe(id: Long): Flow<Download?>
    fun observeAll(filter: DownloadFilter = DownloadFilter.All): Flow<List<Download>>
    fun observeGroup(groupId: Long): Flow<DownloadGroupProgress>
}

data class DownloadRequest(
    val url: String,
    val fileName: String? = null,              // null → derive from Content-Disposition / URL / MIME
    val destination: Destination = Destination.Auto, // Auto | PublicDownloads | Custom(treeUri) | AppPrivate
    val headers: Map<String, String> = emptyMap(),
    val networkType: NetworkPolicy = NetworkPolicy.Any, // Any | UnmeteredOnly
    val checksum: Checksum? = null,             // optional SHA-256 / MD5 verification
    val priority: Int = 0,
)
```

### Room schema (v1)

`downloads`: `id, groupId, url, fileName, mimeType, category (IMAGE/VIDEO/AUDIO/DOCUMENT/ARCHIVE/APK/OTHER),
totalBytes (Long, -1 if unknown), downloadedBytes (Long), status (QUEUED/RUNNING/PAUSED/COMPLETED/FAILED/CANCELLED),
etag, lastModified, destinationUri, tempPath, errorMessage, retryCount, headersJson, networkPolicy, priority,
createdAt, updatedAt, completedAt`

`download_groups`: `id, name, createdAt`

### Download engine details (`HttpDownloader`)
1. `HEAD` (fall back to `GET` with `Range: bytes=0-0`) → content length, `Accept-Ranges`, `ETag`, `Content-Type`, `Content-Disposition`.
2. Resolve file name + MIME + category (`Content-Disposition` → URL path → `MimeTypeMap` extension from MIME). Sanitize name (strip `/`, `..`, control chars), de-duplicate (`file (1).pdf`).
3. Stream into a temp file in `cacheDir/downloads/<id>.part` (app-private, no permission needed).
4. **Resume:** if `.part` exists and server supports ranges, send `Range: bytes=<downloaded>-` + `If-Range: <etag>`; if server returns `200` instead of `206`, restart from 0.
5. 64 KB buffer, `Long` counters, `coroutineContext.ensureActive()` per chunk → pause/cancel is instant.
6. On completion: optional checksum verify → move into final destination via `FileStore` → mark `COMPLETED`, delete `.part`.
7. Errors mapped to retryable (IO, timeout, 5xx, 408/429) vs fatal (404, 403, 410, disk full, checksum mismatch). Retryable → `Result.retry()` with exponential backoff, capped attempts.

### Multiple / batch downloads & concurrency
- `enqueueAll` inserts rows with a shared `groupId` in one transaction.
- `DownloadScheduler` keeps at most **N concurrent** downloads (setting, default 3): it picks the next `QUEUED` rows by priority/createdAt and enqueues their unique work; when a worker finishes it calls the scheduler to pull the next. (WorkManager has no per-tag concurrency limit, so this is done by us rather than a semaphore that would hold a WorkManager slot idle.)
- Pause = cancel the unique work + set `PAUSED` (the `.part` file is kept). Resume = set `QUEUED` + reschedule.
- Group progress = `SUM(downloadedBytes)/SUM(totalBytes)` query exposed as `Flow`.

### Storage (`FileStore`)
| Destination | API 29+ | API < 29 |
|---|---|---|
| Auto (by category) | MediaStore: images → `Pictures/Downloader`, video → `Movies/Downloader`, audio → `Music/Downloader`, everything else → `MediaStore.Downloads` (`Download/Downloader`). Insert with `IS_PENDING=1`, copy, then `IS_PENDING=0`. | Public dirs with `WRITE_EXTERNAL_STORAGE` (`maxSdkVersion="28"`) + `MediaScannerConnection`. |
| Custom folder | SAF `ACTION_OPEN_DOCUMENT_TREE` + `takePersistableUriPermission`, write with `DocumentFile`. | Same. |
| App private | `filesDir/downloads` | Same. |

No more `READ/WRITE_EXTERNAL_STORAGE` on modern devices.

### Background execution & notifications
- `DownloadWorker : CoroutineWorker` (`@HiltWorker`), calls `setForeground(ForegroundInfo(..., FOREGROUND_SERVICE_TYPE_DATA_SYNC))`.
- Manifest: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS` (runtime request on 33+), `SystemForegroundService` declared with `foregroundServiceType="dataSync"`.
- Note the Android 15+ time limit on `dataSync` FGS (≈6h per 24h): for very large/long downloads we handle `onStopped` by saving progress — resume picks up later. If this becomes a real limitation, evaluate JobScheduler *user-initiated data transfer jobs* for user-triggered downloads.
- Notifications: one per active download (progress, speed, ETA, **Pause / Cancel** actions via `BroadcastReceiver` → `DownloadManager`), group summary for batches, completion notification that opens the file (`FileProvider`/content Uri with `ACTION_VIEW`).

### Entry points (how users add downloads)
- "Add URL" bottom sheet (paste, multiple URLs one per line → batch).
- **Share target**: `ACTION_SEND` / `ACTION_SEND_MULTIPLE` with `text/plain` → extract URLs.
- `ACTION_VIEW` intent filter for http(s) links (optional, "Open with Downloader").
- Existing picsum browser kept as a demo screen with **multi-select → "Download selected"**.

---

## 3. Phased implementation

### Phase 0 — Make it build on a modern toolchain ✅ done
- [x] Gradle Kotlin DSL + version catalog (`gradle/libs.versions.toml`); Groovy `ext.versions` scripts removed.
- [x] Gradle 9.9.1, AGP 9.5.1 (built-in Kotlin), Kotlin 2.4.21, Java 17 target; `namespace` in Gradle.
- [x] `google()` + `mavenCentral()` only (jcenter / sonatype snapshots removed).
- [x] `compileSdk`/`targetSdk` 37, `minSdk` 24.
- [x] kapt → KSP; Hilt 2.60.1 with `SingletonComponent` and `@HiltViewModel`.
- [x] Synthetics → ViewBinding (temporary until the Compose UI in Phase 5).
- [x] Gson/Moshi → kotlinx.serialization; Glide (+ RenderScript blur, GlidePalette) → Coil 3.
- [x] Removed `usesCleartextTraffic`; storage permissions limited to `maxSdkVersion=28`; launcher `exported=true`; Material Components theme + `LinearProgressIndicator`; edge-to-edge insets.
- [x] Spotless / ben-manes versions plugins dropped (old configs incompatible); re-add ktlint later if wanted.
- ✅ Verified: `assembleDebug`, `assembleRelease`, `testDebugUnitTest` green; app launches and loads the picsum list on an API 37 emulator.
- Known: the legacy downloader still writes via `Environment.getExternalStorageDirectory()`, which fails on Android 10+ (it already did before). Phase 1–2 replace it.

### Phase 1 — Core download engine (single download) ✅ done
- [x] Room: `DownloaderDatabase` (schema exported to `app/schemas`), `DownloadEntity`, `DownloadDao` with Flow queries. Status writes are conditional, so a stopping worker can't overwrite a pause or cancel.
- [x] `HttpDownloader`: OkHttp streaming, `Range` + `If-Range` resume (206 append / 200 restart / 416 handling), progress updates throttled to every 250 ms, cancellable mid-read.
- [x] `FileNameResolver` (caller name → Content-Disposition → URL → MIME extension, sanitized) and `MimeTypes` (replaces `FileType`).
- [x] `DownloadWorker` (`@HiltWorker` CoroutineWorker, foreground `dataSync`, retryable vs fatal errors, max 5 attempts) + Hilt `WorkerFactory` via `Configuration.Provider`.
- [x] `DownloadManager`: enqueue, pause, resume, retry, cancel, observe, observeAll, plus `reconcile()` on app start. A per-download mutex stops a resumed worker from overlapping one that's still stopping.
- [x] App-private `FileStore` (`files/downloads/<Category>/`); partial files in `no_backup/downloads/parts`.
- [x] Picsum screen now uses `DownloadManager` and reads state from Room; the old `Downloader`/`DownloaderService`/`CreateDirectory`/`FileType`/`Utils` code is deleted.
- [x] Debug-only `DebugDownloadReceiver` for driving downloads from adb.
- ✅ Verified: 21 JVM tests (MockWebServer engine tests, name/MIME rules), 7 instrumented tests (DAO state transitions). On the emulator: a picsum image saved under `Images/`. A 1 GB file was killed mid-download and resumed with a 206 from the exact offset when the app reopened; pause/resume/cancel also checked.
- Note: after a hard process kill in the background, Android waited several minutes before restarting the job; opening the app reschedules it right away.

### Phase 2 — Storage & file types ✅ done
- [x] `Destination`: by file type (default) / Downloads / a folder I choose (SAF) / app storage. Stored per download (Room v2, auto-migration + `MigrationTest`) and fixed at enqueue time.
- [x] `AndroidFileStore`: MediaStore on Android 10+ (`IS_PENDING` until complete; Pictures, Movies, Music or Download + `/Downloader`), public folders + media scan on ≤ 9 (falls back to the app's external folder if permission is denied), SAF `createDocument` for picked folders, app storage via rename.
- [x] Clashing names: MediaStore names are picked under a lock, counting pending entries (fixes a real race where two same-name downloads got one MediaStore entry); file saves reserve names atomically with `createNewFile`.
- [x] Free-space check before any bytes arrive (remaining bytes + a second copy when saving copies + 50 MB margin).
- [x] "Save to" setting in DataStore (`SettingsRepository`), exposed as a menu on the picsum screen; `WRITE_EXTERNAL_STORAGE` (maxSdk 28) requested on old devices.
- ✅ Verified: 26 JVM tests, 16 instrumented tests (real MediaStore saves, concurrent same-name saves, migration). On the emulator (API 37): photo → `Pictures/Downloader`, PDF → `Download/Downloader`, six same-name PDFs → six distinct files, picked folder → `Documents/dummy.pdf`, 10 GB file → fails at once with "needs 20.0 GB, 8.1 GB free".
- Not verified: Android 9 and below (no API ≤ 28 emulator installed).

### Phase 3 — Multiple downloads, queue & controls ✅ done
- [x] Batches: `download_groups` table (Room v3, auto-migration + test); `enqueueAll` inserts a group and its rows in one transaction and rejects the whole batch if any URL is invalid.
- [x] `DownloadScheduler`: only dispatched rows get WorkManager work, at most N at once (1–5, default 3), by priority then age. Workers call it when they finish; settings and network changes trigger it too. Pure planning logic in `DispatchPlanner`.
- [x] Wi-Fi only (global setting or per request): only dispatched while unmetered, so a waiting row never holds a slot; losing Wi-Fi stops those rows and gives their slots to the rest. "Wait while battery is low" as a WorkManager constraint.
- [x] Pause / resume / retry / cancel for single downloads and whole batches; batch progress (`observeGroup(s)`: files and bytes, cancelled files excluded).
- [x] WorkManager, settings and network behind small interfaces (`WorkScheduler`, `SchedulingConfigSource`, `NetworkStatus`) so the scheduler is tested with fakes.
- [x] Picsum screen: "Download all photos" (a batch), latest batch actions, downloads at once, Wi-Fi only, battery setting, batch progress in the toolbar.
- ✅ Verified: 33 JVM tests, 29 instrumented tests (scheduler against a real DB: 20 downloads three at a time, priority, Wi-Fi loss, group progress/pause, migrations). On the emulator: a 20-file mixed batch never ran more than 3 at once; pausing the batch froze it, resuming restarted 3 with 206 responses, all 20 finished and the six 100 MB files have identical checksums; with Wi-Fi only on mobile data a download waited and started by itself once Wi-Fi returned.
- Known: a download in WorkManager's retry backoff keeps its slot (at most 5 attempts).

### Phase 4 — Notifications ✅ done
- [x] Two channels: "Downloads in progress" (silent) and "Finished downloads".
- [x] Running download: progress, speed and time left (`TransferRateMeter`, smoothed), Pause / Cancel buttons.
- [x] `NotificationCoordinator` watches Room, like the screens do: paused (Resume / Cancel), done (tap to open the file; app-storage files go through a `FileProvider`), failed (reason + Retry) for single downloads. The first snapshot after start only records state, so old results are not re-announced.
- [x] Batches: one ongoing batch notification (Pause all / Resume all / Cancel), then a single "done" notice ("4 of 5 downloaded · 1 failed", Retry failed) instead of one per file. Batch progress counts each file's own progress while some sizes are unknown.
- [x] `DownloadActionReceiver` (not exported) runs the buttons through `DownloadManager`.
- [x] `POST_NOTIFICATIONS` asked the first time the user starts a download (Android 13+); without it downloads still work, silently.
- ✅ Verified: 49 JVM tests (text, speed meter, transition rules), 34 instrumented tests (real notifications and their buttons). On the emulator: permission prompt on first download; progress with speed/time left; Pause → paused notice → Resume → Cancel from the shade; done notice opens the photo in Google Photos; 404 shows the reason with Retry; batch shows Pause all, pausing turns it into Resume all, Cancel clears it; finished batch shows one notice with Retry failed.
- Found and fixed: making the batch notification a group summary hid its text and buttons, so it is a normal notification.

### Phase 5 — UI (Compose + Material 3) ✅ done
- [x] Single `MainActivity`, Navigation Compose (type-safe routes), bottom bar: Downloads · Browse · Settings. Material 3 theme with Material You colours on Android 12+, the blueprint palette otherwise, light and dark.
- [x] **Downloads**: status chips with counts (All / Active / Done / Failed) and file-type chips; batch cards (progress, speed, pause/resume all, cancel with confirm); rows with type badge, progress, speed and time left; one action per state (pause / resume / retry / open); swipe to cancel or remove with Undo (the action waits 4 s in an app-wide scope, so leaving the screen does not lose it); long-press multi-select with pause / resume / remove (optionally deleting files); tap a finished row to open it.
- [x] **Add downloads** sheet: finds links in any pasted or typed text (`LinkExtractor`), paste button, file name for one link or batch name for several, Save to (by type / Download / pick a folder for this download only / app), Wi-Fi only.
- [x] **Share target**: "Share → Downloader" with text opens the sheet with just the links filled in (cold start and `onNewIntent`).
- [x] **Browse**: Paging 3 grid of picsum photos, multi-select → one batch, "Saved" badge and live progress from Room.
- [x] **Settings**: Save to (radio list, folder picker), downloads at once (slider), Wi-Fi only, wait while battery is low, notification status with a shortcut to system settings.
- [x] Engine additions: speed stored per download (Room v4), `DownloadManager.remove()`, notices cleared for removed rows.
- [x] Old View UI, adapters, layouts, AppCompat/Material Components and LiveData helpers removed.
- ✅ Verified: 68 JVM tests (link extraction, list logic, sheet logic, picsum paging source), 45 instrumented tests (Compose UI for the list and the sheet, v3→v4 migration, DAO). On the emulator: typed text with three links → batch of 3 with speed and time left; swipe → Undo; Browse selection → batch with Saved badges and paging to page 5; shared link opens the sheet; dark mode.
- Found and fixed on the device: double status-bar padding; Undo did not stick (swipe state was restored as "dismissed"); the "Also delete the saved files" label did not toggle its checkbox.

### Phase 6 — Cleanup, tests, hardening ✅ done
- [x] Legacy code removed over Phases 1–5 (`Downloader`, `DownloaderService`, `CreateDirectory`, `FileType`, `Utils`, View UI); template example tests and `proguard-rules.pro` removed here.
- [x] Lint: findings fixed (toUri, plurals, merged `drawable-v24`, a test state bug); any new warning now fails the build, test sources included. Version-freshness checks are off.
- [x] R8 enabled for release (2.4 MB APK vs 22.8 MB debug); the shrunk build was installed and checked: Browse (Retrofit + kotlinx.serialization), downloads through the Hilt worker, Room, notifications.
- [x] `DownloadWorker` end-to-end tests on the device against MockWebServer: success, resume with 206, retry on 503, final failure, 404 dropping partial bytes, paused before start. A debug-only network security config allows cleartext to localhost for these tests.
- [x] ktlint 1.8 through Spotless 8.12 (`.editorconfig`: Android Studio style, 140 columns, PascalCase for `@Composable`), applied in its own formatting-only commit.
- [x] Debug adb receiver kept (debug builds only) and protected by `DUMP`, so only the adb shell can use it.
- [x] Snackbars hosted per screen so they no longer cover the Add button; README written.
- ✅ Totals: 67 JVM tests, 50 instrumented tests, lint clean, spotlessCheck clean, release build verified on an API 37 emulator.
- Not done at the time: tests on Android 9 and below (done in Phase 8). Splitting into Gradle modules was optional and not needed at this size. Release signing was not set up yet (done in Phase 9, for GitHub releases).

### Phase 7 — Download engine as a library ✅ done
- [x] New `:downloader` Android library module (namespace `com.downloader.core`) holding the whole engine, its tests and Room schemas; `:app` uses it like any other app would.
- [x] No Hilt in the library: a small internal object graph (`DownloaderGraph`) builds everything once per process. `DownloadWorker` has the plain `(Context, WorkerParameters)` constructor, so it works with WorkManager's default factory and with Hilt's (which falls back to it).
- [x] Public API kept deliberate with Kotlin explicit API mode: `Downloader`, `DownloaderConfig` / `NotificationConfig`, `DownloadManager`, `DownloaderSettings`, the models, `LinkExtractor`, `FileIntents`, `DownloadText`. Everything else is `internal`.
- [x] Starts itself through androidx.startup (`DownloaderInitializer`); the background work is posted until after `Application.onCreate` so apps that configure WorkManager there are not raced.
- [x] Configurable notification icon, tap target and status notices; configurable OkHttp client and shared-storage folder name.
- [x] Library resources prefixed `downloader_`; own FileProvider authority (`<app>.downloader.files`) and DataStore file (`downloader_settings`), so nothing clashes with the host app.
- [x] `maven-publish` set up (release AAR + sources); README section on using the library.
- ✅ Verified: 67 JVM tests (54 library, 13 app), 50 instrumented tests (42 library, 8 app), lint and spotless clean. R8 release build on the emulator: shared link → photo saved to `Pictures/Downloader` through the library's worker with its "Downloaded" notification; PDF to app storage opened in Drive's PDF viewer through the library's FileProvider.
- Note: the app's settings moved to a new DataStore file, so "Save to" and the other settings reset once after updating.
- Not re-checked on the device: tapping a "done" notification (the same intent as tapping the row, which was checked).

### Phase 8 — Android 9 (API 28) testing ✅ done
- [x] API 28 arm64 emulator image installed; full device suite run on it (39 library + 8 app tests pass; 7 MediaStore tests are Android 10+ only and skipped).
- [x] **Fixed: status notifications died on Android 9 and below.** Files saved to public folders (or the app's external folder) have `file://` URIs the FileProvider did not cover, so building the "done" notice threw and stopped every later paused/done/failed notice; tapping such a row would have crashed too. The provider now covers `Pictures/`, `Movies/`, `Music/`, `Download/` and the app's external files; the coordinator survives one failing notification; the "done" notice falls back to opening the app. New `FileIntentsTest` (fails without the fix).
- [x] **Fixed: the app never asked for storage on Android 9 and below** (lost when the View UI was replaced in Phase 5), so files always went to the app's own external folder. It now asks for storage (≤ 28) together with notifications (33+) when the user starts a download.
- [x] **Fixed: sharing a link to the app when it was not running crashed it** ("You must call setGraph() before calling getGraph()"): navigation happened during the first composition. Not specific to Android 9; moved into a `LaunchedEffect`.
- ✅ Verified on the API 28 emulator: no permission → `Android/data/com.downloader/files/Pictures/Downloader`, done notice opens it in Gallery; permission granted from the in-app dialog mid-download → `Pictures/Downloader`, indexed by the media scanner; PDF → `Download/Downloader`; notification and row "open" go through the FileProvider; pause (paused notice with progress) / resume to completion / cancel (partial file deleted) on a 100 MB file.
- Note: that emulator has no working IPv6, so each connection first waited for the IPv6 attempt to time out (~20 s); environment only.
- Note: `adb shell pm grant` of the storage permission does not give a running app write access to shared storage on API 28; installing with `-g` or granting through the dialog does.

### Phase 9 — Release signing and GitHub releases ✅ set up (first release not run yet)
- [x] One `MAJOR.MINOR.PATCH` version for the app and the library: `VERSION_NAME` in `gradle.properties`, overridden from the git tag on CI, validated by Gradle. App `versionCode` = `MAJOR*10000 + MINOR*100 + PATCH`.
- [x] Release signing from git-ignored `keystore.properties` locally or `SIGNING_*` environment variables on CI; unsigned without them. Release keystore generated outside the repo (`~/.android/downloader-release.jks`, RSA 4096, 25 years, `CN=Downloader`).
- [x] Library coordinates `com.github.rahulabrol:downloader:<version>` (fixed from `abrolrahul`), POM metadata, GitHub Packages repository.
- [x] `.github/workflows/release.yml` on `vX.Y.Z` tags: checks → signed APK + AAR → signature check → GitHub Packages → GitHub Release with APK, AAR, SHA256SUMS and generated notes.
- ✅ Verified locally: signed release APK (`apksigner verify`, `CN=Downloader`), tag-style version 1.2.3 → versionCode 10203, a malformed version rejected, the workflow's check and build commands run with environment-variable signing only. Workflow YAML parses.
- Not verified: the workflow on GitHub (needs the repository secrets and a pushed tag) and publishing to GitHub Packages.

## 4. Target dependency set

Kotlin 2.x · Coroutines · AndroidX Core/Activity/Lifecycle (`lifecycle-runtime-compose`) ·
**WorkManager** (`work-runtime-ktx`, `work-testing`) · **Room** (`room-ktx`, KSP) · **Hilt** (+ `hilt-work`, `hilt-navigation-compose`) ·
**OkHttp** (+ logging, MockWebServer) · Retrofit + Moshi (picsum API only) · Compose BOM + Material 3 + Navigation ·
Coil (thumbnails, incl. video frames) · Paging 3 · DataStore · Timber · JUnit/Turbine/Truth.

## 5. Risks / decisions to confirm
1. **Compose vs Views** — plan assumes migrating UI to Compose (synthetics must be removed anyway).
2. **minSdk 24** — drops API 21–23 (~<1% of devices) to simplify storage and APIs.
3. **Long-running FGS limits** (Android 14/15) — mitigated by resumable design; revisit user-initiated jobs if needed.
4. Out of scope for v1: streaming protocols (HLS/DASH), torrent, site-specific extractors (YouTube etc.), multi-connection segmented downloads (possible v2 on top of Range support).
