package com.downloader.ui.common

import android.provider.DocumentsContract
import androidx.core.net.toUri
import com.downloader.core.download.model.Destination

/** Human-readable names for save locations. */
object FolderLabels {

    /** "Documents/Work" for a SAF tree URI of primary:Documents/Work; "Internal storage" for the root. */
    fun folderName(treeUri: String): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri.toUri()) }.getOrNull()
            ?: return "Chosen folder"
        return docId.substringAfter(':', "").ifBlank { "Internal storage" }
    }

    fun describe(destination: Destination): String = when (destination) {
        Destination.ByFileType -> "Pictures, Movies, Music or Download, by file type"
        Destination.Downloads -> "Download folder"
        Destination.AppStorage -> "App storage only (removed with the app)"
        is Destination.Folder -> folderName(destination.treeUri)
    }
}
