package com.downloader.core

import android.content.Intent
import androidx.annotation.DrawableRes
import okhttp3.OkHttpClient

/**
 * How the library behaves inside an app. Every field has a default, so most apps need none.
 *
 * To change it, let the `Application` class implement [Provider]. The library reads it once, when
 * the process starts and before `Application.onCreate`, so it must not depend on anything that is
 * set up in `onCreate` (such as fields injected by Hilt).
 */
public class DownloaderConfig(
    /**
     * Client for the downloads, e.g. to share the app's connection pool or add interceptors.
     * Don't add a body-logging interceptor: it would buffer whole files in memory.
     */
    public val okHttpClient: OkHttpClient? = null,
    /**
     * Folder created inside the shared Pictures, Movies, Music and Download folders, as in
     * `Pictures/<folder>`. Defaults to "Downloader".
     */
    public val publicFolderName: String? = null,
    public val notifications: NotificationConfig = NotificationConfig(),
) {
    /** Implemented by the app's `Application` class to configure the library. */
    public interface Provider {
        public val downloaderConfig: DownloaderConfig
    }
}

/**
 * Notifications shown by the library. A running download always has a notification: Android
 * requires one for foreground work. The others (paused, done, failed, batch progress) are optional.
 */
public class NotificationConfig(
    /** Small icon for every notification; a monochrome drawable. */
    @DrawableRes public val smallIcon: Int = R.drawable.downloader_ic_download,
    /** Opened when a notification is tapped (except "done", which opens the file). Defaults to the app's launcher activity. */
    public val contentIntent: Intent? = null,
    /** Show paused, done and failed notices, and batch progress. */
    public val showStatusNotifications: Boolean = true,
)
