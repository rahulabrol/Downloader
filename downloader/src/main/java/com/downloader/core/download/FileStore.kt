package com.downloader.core.download

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.downloader.core.download.model.Destination
import com.downloader.core.download.model.DownloadCategory
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber

/** Moves a finished `.part` file to its destination and manages the files it saved. */
internal interface FileStore {
    data class SavedFile(val uri: String, val fileName: String)

    suspend fun save(partFile: File, fileName: String, mimeType: String?, category: DownloadCategory, destination: Destination): SavedFile

    /** Where in-progress bytes for download [id] are kept. */
    fun partFileFor(id: Long): File

    /** Free bytes on the volume that holds the `.part` files. */
    fun availableBytes(): Long

    /** True when saving copies the bytes (so a second full copy briefly exists) rather than renaming. */
    fun copiesOnSave(destination: Destination): Boolean

    /** Deletes a file this store saved earlier (file:// or content:// URI). */
    suspend fun delete(uri: String)
}

/** Which shared-storage collection and folder a finished file goes to. */
internal data class MediaTarget(val collection: Collection, val relativePath: String) {
    enum class Collection { IMAGES, VIDEO, AUDIO, DOWNLOADS }

    companion object {
        /** Folder inside Pictures, Movies, Music or Download when the app sets no other name. */
        const val DEFAULT_FOLDER = "Downloader"
        const val DOWNLOAD_DIR = "Download"

        fun of(category: DownloadCategory, destination: Destination, folder: String = DEFAULT_FOLDER): MediaTarget {
            val collection = if (destination == Destination.Downloads) {
                Collection.DOWNLOADS
            } else {
                when (category) {
                    DownloadCategory.IMAGE -> Collection.IMAGES
                    DownloadCategory.VIDEO -> Collection.VIDEO
                    DownloadCategory.AUDIO -> Collection.AUDIO
                    else -> Collection.DOWNLOADS
                }
            }
            // Same values as Environment.DIRECTORY_*, spelled out so the mapping is testable on the JVM.
            val dir = when (collection) {
                Collection.IMAGES -> "Pictures"
                Collection.VIDEO -> "Movies"
                Collection.AUDIO -> "Music"
                Collection.DOWNLOADS -> DOWNLOAD_DIR
            }
            return MediaTarget(collection, "$dir/$folder")
        }
    }
}

/**
 * - [Destination.ByFileType] / [Destination.Downloads]: MediaStore on Android 10+ (no permission
 *   needed), public folders + media scan on Android 9 and below (needs WRITE_EXTERNAL_STORAGE).
 * - [Destination.Folder]: Storage Access Framework, into a folder the user picked.
 * - [Destination.AppStorage]: `files/downloads/<Category>/`.
 *
 * Partial files live in `no_backup/downloads/parts`, which, unlike the cache dir, the system never
 * clears mid-download.
 */
internal class AndroidFileStore(
    private val context: Context,
    /** Folder created inside the shared Pictures, Movies, Music and Download folders. */
    private val folderName: String = MediaTarget.DEFAULT_FOLDER,
) : FileStore {

    private val resolver get() = context.contentResolver

    /**
     * MediaStore only renames clashes against files that are already published, so two downloads
     * with the same name finishing together could be handed the same entry. Picking the name and
     * inserting happen under this lock, counting pending entries too.
     */
    private val mediaStoreInsertLock = Mutex()

    override fun partFileFor(id: Long): File = File(context.noBackupFilesDir, "downloads/parts/$id.part")

    override fun availableBytes(): Long = StatFs(context.noBackupFilesDir.path).availableBytes

    override fun copiesOnSave(destination: Destination): Boolean = destination != Destination.AppStorage

    override suspend fun save(
        partFile: File,
        fileName: String,
        mimeType: String?,
        category: DownloadCategory,
        destination: Destination,
    ): FileStore.SavedFile = withContext(Dispatchers.IO) {
        val saved = when (destination) {
            Destination.AppStorage -> saveToAppStorage(partFile, fileName, category)

            is Destination.Folder -> saveToFolder(partFile, fileName, mimeType, destination.treeUri)

            Destination.ByFileType, Destination.Downloads -> {
                val target = MediaTarget.of(category, destination, folderName)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    saveToMediaStore(partFile, fileName, mimeType, target)
                } else {
                    saveToPublicFolder(partFile, fileName, mimeType, target)
                }
            }
        }
        partFile.delete()
        saved
    }

    // --- App storage ---

    private fun saveToAppStorage(partFile: File, fileName: String, category: DownloadCategory): FileStore.SavedFile {
        val dir = File(context.filesDir, "downloads/${category.folderName}").apply { mkdirs() }
        val target = reserveUniqueFile(dir, fileName)
        // Renaming over our own empty placeholder is atomic.
        if (!partFile.renameTo(target)) {
            try {
                partFile.copyTo(target, overwrite = true)
            } catch (e: IOException) {
                target.delete()
                throw e
            }
        }
        return FileStore.SavedFile(Uri.fromFile(target).toString(), target.name)
    }

    // --- MediaStore (Android 10+) ---

    @RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun saveToMediaStore(partFile: File, fileName: String, mimeType: String?, target: MediaTarget): FileStore.SavedFile {
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val collectionUri = when (target.collection) {
            MediaTarget.Collection.IMAGES -> MediaStore.Images.Media.getContentUri(volume)
            MediaTarget.Collection.VIDEO -> MediaStore.Video.Media.getContentUri(volume)
            MediaTarget.Collection.AUDIO -> MediaStore.Audio.Media.getContentUri(volume)
            MediaTarget.Collection.DOWNLOADS -> MediaStore.Downloads.getContentUri(volume)
        }
        fun values(relativePath: String, name: String) = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType ?: OCTET_STREAM)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            // Hidden from other apps until the bytes are all there.
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val uri = mediaStoreInsertLock.withLock {
            try {
                resolver.insert(collectionUri, values(target.relativePath, freeMediaStoreName(target.relativePath, fileName)))
            } catch (e: IllegalArgumentException) {
                // A media collection rejected the MIME type (e.g. "image/x-unknown"): use Downloads instead.
                Timber.w(e, "MediaStore rejected %s for %s", mimeType, target.collection)
                null
            } ?: run {
                val downloadsPath = "${MediaTarget.DOWNLOAD_DIR}/$folderName"
                resolver.insert(
                    MediaStore.Downloads.getContentUri(volume),
                    values(downloadsPath, freeMediaStoreName(downloadsPath, fileName)),
                )
            }
        } ?: throw IOException("Could not create the file in shared storage")

        try {
            copyInto(partFile, uri)
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) {
            resolver.delete(uri, null, null)
            throw e
        }
        // MediaStore renames on clashes ("a.jpg" → "a (1).jpg"), so read back the real name.
        return FileStore.SavedFile(uri.toString(), displayName(uri) ?: fileName)
    }

    /** [fileName], or "name (1).ext", "name (2).ext"… — the first not used in [relativePath], pending files included. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun freeMediaStoreName(relativePath: String, fileName: String): String {
        val taken = mutableSetOf<String>()
        val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
        val args = arrayOf("$relativePath/")
        val projection = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)
        val cursor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val queryArgs = Bundle().apply {
                putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            }
            resolver.query(files, projection, queryArgs, null)
        } else {
            @Suppress("DEPRECATION")
            resolver.query(MediaStore.setIncludePending(files), projection, selection, args, null)
        }
        cursor?.use { while (it.moveToNext()) it.getString(0)?.let(taken::add) }
        return nextFreeName(fileName) { it in taken }
    }

    // --- Public folders (Android 9 and below) ---

    @Suppress("DEPRECATION") // getExternalStoragePublicDirectory is only used below Android 10.
    private suspend fun saveToPublicFolder(
        partFile: File,
        fileName: String,
        mimeType: String?,
        target: MediaTarget,
    ): FileStore.SavedFile {
        val publicType = target.relativePath.substringBefore('/')
        val canWritePublic = ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
        val dir = if (canWritePublic) {
            File(Environment.getExternalStoragePublicDirectory(publicType), folderName)
        } else {
            // No permission: the app's own folder on shared storage still works and is visible over USB.
            Timber.w("Storage permission not granted; saving to the app's external folder")
            File(context.getExternalFilesDir(publicType) ?: context.filesDir, folderName)
        }
        dir.mkdirs()
        val file = reserveUniqueFile(dir, fileName)
        try {
            partFile.inputStream().use { input -> file.outputStream().use { output -> copyCancellable(input, output) } }
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
        MediaScannerConnection.scanFile(context, arrayOf(file.path), arrayOf(mimeType), null)
        return FileStore.SavedFile(Uri.fromFile(file).toString(), file.name)
    }

    // --- A folder picked by the user (SAF) ---

    private suspend fun saveToFolder(partFile: File, fileName: String, mimeType: String?, treeUri: String): FileStore.SavedFile {
        val tree = treeUri.toUri()
        val document = try {
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            // Document providers rename on clashes themselves.
            DocumentsContract.createDocument(resolver, parent, mimeType ?: OCTET_STREAM, fileName)
        } catch (e: SecurityException) {
            throw DownloadException.FolderUnavailable(e)
        } catch (e: FileNotFoundException) {
            throw DownloadException.FolderUnavailable(e)
        } catch (e: IllegalArgumentException) {
            throw DownloadException.FolderUnavailable(e)
        } ?: throw DownloadException.FolderUnavailable()

        try {
            copyInto(partFile, document)
        } catch (e: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, document) }
            throw e
        }
        return FileStore.SavedFile(document.toString(), displayName(document) ?: fileName)
    }

    // --- Shared helpers ---

    override suspend fun delete(uri: String) {
        withContext(Dispatchers.IO) {
            val parsed = uri.toUri()
            try {
                when (parsed.scheme) {
                    "file" -> parsed.path?.let { File(it).delete() }

                    "content" ->
                        if (DocumentsContract.isDocumentUri(context, parsed)) {
                            DocumentsContract.deleteDocument(resolver, parsed)
                        } else {
                            resolver.delete(parsed, null, null)
                        }
                }
            } catch (e: Exception) {
                Timber.w(e, "Could not delete %s", uri)
            }
        }
    }

    private suspend fun copyInto(partFile: File, uri: Uri) {
        val output = resolver.openOutputStream(uri, "w") ?: throw IOException("Could not open $uri for writing")
        partFile.inputStream().use { input -> output.use { copyCancellable(input, it) } }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    companion object {
        private const val OCTET_STREAM = "application/octet-stream"
        private const val BUFFER_SIZE = 64 * 1024

        /** Copies in chunks, stopping promptly if the download is paused or cancelled mid-save. */
        suspend fun copyCancellable(input: InputStream, output: OutputStream) {
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read == -1) break
                try {
                    output.write(buffer, 0, read)
                } catch (e: IOException) {
                    val diskFull = e.message?.let { "ENOSPC" in it || "No space left" in it } == true
                    throw if (diskFull) DownloadException.DiskFull(cause = e) else e
                }
            }
            output.flush()
        }

        /** "a.pdf" → "a (1).pdf" → "a (2).pdf" … the first name [isTaken] says is free. */
        fun nextFreeName(fileName: String, isTaken: (String) -> Boolean): String {
            if (!isTaken(fileName)) return fileName
            val base = fileName.substringBeforeLast('.', fileName)
            val ext = fileName.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
            var n = 1
            while (true) {
                val candidate = "$base (${n++})$ext"
                if (!isTaken(candidate)) return candidate
            }
        }

        /**
         * Creates an empty file under the first free name and returns it. createNewFile is atomic,
         * so two saves of the same name at the same moment can never pick the same file.
         */
        fun reserveUniqueFile(dir: File, fileName: String): File {
            var name = fileName
            while (true) {
                val candidate = File(dir, name)
                if (candidate.createNewFile()) return candidate
                name = nextFreeName(fileName) { File(dir, it).exists() }
            }
        }
    }
}
