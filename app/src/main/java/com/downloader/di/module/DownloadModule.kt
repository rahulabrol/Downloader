package com.downloader.di.module

import android.content.Context
import com.downloader.core.Downloader
import com.downloader.core.download.DownloadManager
import com.downloader.core.settings.DownloaderSettings
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent

/** Hands the download library's objects to Hilt, so screens get them injected. */
@InstallIn(SingletonComponent::class)
@Module
object DownloadModule {

    @Provides
    fun provideDownloadManager(@ApplicationContext context: Context): DownloadManager = Downloader.manager(context)

    @Provides
    fun provideDownloaderSettings(@ApplicationContext context: Context): DownloaderSettings = Downloader.settings(context)
}
