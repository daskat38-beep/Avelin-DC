package com.example.data.local.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        ProjectEntity::class,
        ProjectFileEntity::class,
        ConversationEntity::class,
        MessageEntity::class,
        UsageStatEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class CodexDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun projectDao(): ProjectDao
    abstract fun usageDao(): UsageDao
}
