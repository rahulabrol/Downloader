package com.downloader.di.module

import android.content.Context
import androidx.room.Room
import androidx.work.WorkManager
import com.downloader.core.database.DownloadDao
import com.downloader.core.database.DownloaderDatabase
import com.downloader.core.download.AndroidFileStore
import com.downloader.core.download.DownloadManager
import com.downloader.core.download.DownloadManagerImpl
import com.downloader.core.download.FileStore
import com.downloader.core.download.NetworkMonitor
import com.downloader.core.download.NetworkStatus
import com.downloader.core.download.SchedulingConfigSource
import com.downloader.core.download.WorkManagerWorkScheduler
import com.downloader.core.download.WorkScheduler
import com.downloader.core.settings.SettingsRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@InstallIn(SingletonComponent::class)
@Module
abstract class DownloadModule {

    @Binds
    abstract fun bindDownloadManager(impl: DownloadManagerImpl): DownloadManager

    @Binds
    abstract fun bindFileStore(impl: AndroidFileStore): FileStore

    @Binds
    abstract fun bindWorkScheduler(impl: WorkManagerWorkScheduler): WorkScheduler

    @Binds
    abstract fun bindSchedulingConfig(impl: SettingsRepository): SchedulingConfigSource

    @Binds
    abstract fun bindNetworkStatus(impl: NetworkMonitor): NetworkStatus

    companion object {
        @Provides
        @Singleton
        fun provideDatabase(@ApplicationContext context: Context): DownloaderDatabase =
            Room.databaseBuilder(context, DownloaderDatabase::class.java, DownloaderDatabase.NAME).build()

        @Provides
        fun provideDownloadDao(database: DownloaderDatabase): DownloadDao = database.downloadDao()

        @Provides
        @Singleton
        fun provideWorkManager(@ApplicationContext context: Context): WorkManager = WorkManager.getInstance(context)
    }
}
