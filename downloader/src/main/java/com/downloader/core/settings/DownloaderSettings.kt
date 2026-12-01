package com.downloader.core.settings

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.downloader.core.download.model.Destination
import com.downloader.core.download.model.SaveLocation
import com.downloader.core.download.model.SchedulingConfig
import com.downloader.core.download.model.destinationOf
import com.downloader.core.download.model.toSaveLocation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

// Its own file name, so it never meets a DataStore the app keeps.
private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "downloader_settings")

/**
 * Settings that apply to every download: where files go by default and when downloads may run.
 * Stored on the device; get it with [com.downloader.core.Downloader.settings].
 */
public class DownloaderSettings internal constructor(private val context: Context) {
    private val store = context.settingsDataStore

    /** The default "Save to" for new downloads. */
    public val destination: Flow<Destination> = store.data.map { prefs ->
        val location = prefs[KEY_SAVE_LOCATION]
            ?.let { runCatching { SaveLocation.valueOf(it) }.getOrNull() }
            ?: SaveLocation.BY_FILE_TYPE
        destinationOf(location, prefs[KEY_FOLDER_URI])
    }

    /**
     * Keeps access to a folder picked with the system picker across reboots; the picker's own grant
     * is temporary. Throws [SecurityException] if the grant cannot be kept.
     */
    public fun keepFolderAccess(treeUri: String) {
        context.contentResolver.takePersistableUriPermission(
            treeUri.toUri(),
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
    }

    public suspend fun setDestination(destination: Destination) {
        if (destination is Destination.Folder) keepFolderAccess(destination.treeUri)
        val (location, folderUri) = destination.toSaveLocation()
        store.edit { prefs ->
            prefs[KEY_SAVE_LOCATION] = location.name
            if (folderUri != null) prefs[KEY_FOLDER_URI] = folderUri else prefs.remove(KEY_FOLDER_URI)
        }
    }

    /** Downloads at once, Wi-Fi only, wait while battery is low. */
    public val schedulingConfig: Flow<SchedulingConfig> = store.data.map { prefs ->
        SchedulingConfig(
            maxConcurrent = (prefs[KEY_MAX_CONCURRENT] ?: SchedulingConfig.DEFAULT_MAX_CONCURRENT)
                .coerceIn(SchedulingConfig.ALLOWED_MAX_CONCURRENT),
            wifiOnly = prefs[KEY_WIFI_ONLY] ?: false,
            waitWhileBatteryLow = prefs[KEY_WAIT_BATTERY_LOW] ?: false,
        )
    }.distinctUntilChanged()

    public suspend fun setMaxConcurrent(value: Int) {
        store.edit { it[KEY_MAX_CONCURRENT] = value.coerceIn(SchedulingConfig.ALLOWED_MAX_CONCURRENT) }
    }

    public suspend fun setWifiOnly(value: Boolean) {
        store.edit { it[KEY_WIFI_ONLY] = value }
    }

    public suspend fun setWaitWhileBatteryLow(value: Boolean) {
        store.edit { it[KEY_WAIT_BATTERY_LOW] = value }
    }

    private companion object {
        val KEY_MAX_CONCURRENT = intPreferencesKey("max_concurrent")
        val KEY_WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val KEY_WAIT_BATTERY_LOW = booleanPreferencesKey("wait_battery_low")
        val KEY_SAVE_LOCATION = stringPreferencesKey("save_location")
        val KEY_FOLDER_URI = stringPreferencesKey("save_folder_uri")
    }
}
