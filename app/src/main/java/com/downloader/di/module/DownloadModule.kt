package com.downloader.di.module

import android.content.Context
import androidx.room.Room
import androidx.work.WorkManager
import com.downloader.core.database.DownloadDao
import com.downloader.core.database.DownloaderDatabase
import com.downloader.core.download.AppPrivateFileStore
import com.downloader.core.download.DownloadManager
import com.downloader.core.download.DownloadManagerImpl
import com.downloader.core.download.FileStore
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
    abstract fun bindFileStore(impl: AppPrivateFileStore): FileStore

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
