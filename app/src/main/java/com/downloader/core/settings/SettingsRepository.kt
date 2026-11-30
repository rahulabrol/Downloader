package com.downloader.core.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.downloader.core.download.model.Destination
import com.downloader.core.download.model.SaveLocation
import com.downloader.core.download.model.destinationOf
import com.downloader.core.download.model.toSaveLocation
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** User settings. Phase 5 adds the Settings screen and more keys (concurrency, Wi-Fi only…). */
@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val store = context.settingsDataStore

    /** The default "Save to" for new downloads. */
    val destination: Flow<Destination> = store.data.map { prefs ->
        val location = prefs[KEY_SAVE_LOCATION]
            ?.let { runCatching { SaveLocation.valueOf(it) }.getOrNull() }
            ?: SaveLocation.BY_FILE_TYPE
        destinationOf(location, prefs[KEY_FOLDER_URI])
    }

    suspend fun setDestination(destination: Destination) {
        if (destination is Destination.Folder) {
            // Keep access to the folder across reboots; the picker grant alone is temporary.
            context.contentResolver.takePersistableUriPermission(
                Uri.parse(destination.treeUri),
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        val (location, folderUri) = destination.toSaveLocation()
        store.edit { prefs ->
            prefs[KEY_SAVE_LOCATION] = location.name
            if (folderUri != null) prefs[KEY_FOLDER_URI] = folderUri else prefs.remove(KEY_FOLDER_URI)
        }
    }

    private companion object {
        val KEY_SAVE_LOCATION = stringPreferencesKey("save_location")
        val KEY_FOLDER_URI = stringPreferencesKey("save_folder_uri")
    }
}
