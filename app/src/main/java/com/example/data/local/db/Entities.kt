package com.example.data.local.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "projects"
)
data class ProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String,
    val primaryLanguage: String,
    val systemInstructions: String,
    val updatedAt: Long,
    val createdAt: Long
)

@Entity(
    tableName = "project_files",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId")]
)
data class ProjectFileEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val fileName: String,
    val relativePath: String,
    val language: String,
    val sizeBytes: Long,
    val content: String,
    val addedAt: Long
)

@Entity(
    tableName = "conversations",
    indices = [Index("projectId"), Index("updatedAt")]
)
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val projectId: String?,
    val providerName: String,
    val modelId: String,
    val isCodingMode: Boolean,
    val isPinned: Boolean,
    val isArchived: Boolean,
    val updatedAt: Long,
    val createdAt: Long
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("conversationId"), Index("createdAt")]
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val roleName: String,
    val content: String,
    val attachmentsJson: String,
    val providerUsedName: String?,
    val modelUsed: String?,
    val promptTokens: Int,
    val completionTokens: Int,
    val webSourcesJson: String,
    val isCodingMode: Boolean,
    val isPlaceholderNotice: Boolean,
    val isError: Boolean,
    val createdAt: Long
)

@Entity(tableName = "usage_stats")
data class UsageStatEntity(
    @PrimaryKey val id: Int = 1,
    val totalRequests: Int = 0,
    val totalPromptTokens: Long = 0L,
    val totalCompletionTokens: Long = 0L
)
