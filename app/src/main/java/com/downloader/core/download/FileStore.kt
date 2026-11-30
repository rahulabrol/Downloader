package com.downloader.core.download

import android.content.Context
import android.net.Uri
import com.downloader.core.download.model.DownloadCategory
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Moves a finished `.part` file to where the user will find it. Phase 2 adds MediaStore and SAF. */
interface FileStore {
    data class SavedFile(val uri: String, val fileName: String)

    suspend fun save(partFile: File, fileName: String, mimeType: String?, category: DownloadCategory): SavedFile

    /** Where in-progress bytes for download [id] are kept. */
    fun partFileFor(id: Long): File

    /** Deletes a file this store saved earlier. */
    suspend fun delete(uri: String)
}

/**
 * App-private storage: `files/downloads/<Category>/<name>`. Partial files live in
 * `no_backup/downloads/parts`, which, unlike the cache dir, the system never clears mid-download.
 */
@Singleton
class AppPrivateFileStore @Inject constructor(
    @ApplicationContext private val context: Context,
) : FileStore {

    override fun partFileFor(id: Long): File = File(context.noBackupFilesDir, "downloads/parts/$id.part")

    override suspend fun save(
        partFile: File,
        fileName: String,
        mimeType: String?,
        category: DownloadCategory,
    ): FileStore.SavedFile = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "downloads/${category.folderName}").apply { mkdirs() }
        val target = uniqueFile(dir, fileName)
        if (!partFile.renameTo(target)) {
            partFile.copyTo(target, overwrite = false)
            partFile.delete()
        }
        FileStore.SavedFile(uri = Uri.fromFile(target).toString(), fileName = target.name)
    }

    override suspend fun delete(uri: String) {
        withContext(Dispatchers.IO) {
            Uri.parse(uri).path?.let { File(it).delete() }
        }
    }

    companion object {
        /** "a.pdf" → "a (1).pdf" → "a (2).pdf" … until the name is free. */
        fun uniqueFile(dir: File, fileName: String): File {
            var candidate = File(dir, fileName)
            if (!candidate.exists()) return candidate
            val base = fileName.substringBeforeLast('.', fileName)
            val ext = fileName.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
            var n = 1
            while (candidate.exists()) candidate = File(dir, "$base (${n++})$ext")
            return candidate
        }
    }
}
