package com.example.di

import android.content.Context
import androidx.room.Room
import com.example.data.local.db.CodexDatabase
import com.example.data.local.db.ConversationDao
import com.example.data.local.db.MessageDao
import com.example.data.local.db.ProjectDao
import com.example.data.local.db.UsageDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideCodexDatabase(@ApplicationContext context: Context): CodexDatabase =
        Room.databaseBuilder(
            context,
            CodexDatabase::class.java,
            "codex_ai_database.db"
        ).fallbackToDestructiveMigration(dropAllTables = true).build()

    @Provides
    fun provideConversationDao(db: CodexDatabase): ConversationDao = db.conversationDao()

    @Provides
    fun provideMessageDao(db: CodexDatabase): MessageDao = db.messageDao()

    @Provides
    fun provideProjectDao(db: CodexDatabase): ProjectDao = db.projectDao()

    @Provides
    fun provideUsageDao(db: CodexDatabase): UsageDao = db.usageDao()
}
