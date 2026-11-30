package com.downloader.core.download

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import java.io.File

/** Intents for handing a saved download to another app. */
object FileIntents {

    /** Opens the file in whatever app handles its type. App-storage files go through our FileProvider. */
    fun view(context: Context, uriString: String, mimeType: String?): Intent {
        val parsed = uriString.toUri()
        val uri = if (parsed.scheme == "file") {
            FileProvider.getUriForFile(context, "${context.packageName}.files", File(parsed.path!!))
        } else {
            parsed
        }
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mimeType ?: "*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
