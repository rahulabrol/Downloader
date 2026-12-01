package com.downloader

import android.app.Application
import dagger.hilt.android.HiltAndroidApp

/**
 * Created by Rahul Abrol on 4/9/20.
 *
 * The download library starts itself with the process (androidx.startup), so there is nothing to
 * set up here. An app that wants a different notification icon, OkHttp client or shared-storage
 * folder implements com.downloader.core.DownloaderConfig.Provider on this class.
 */
@HiltAndroidApp
class DownloaderApp : Application()
