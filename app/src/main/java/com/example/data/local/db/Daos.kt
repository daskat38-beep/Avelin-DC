package com.example.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
    @Query(
        """
        SELECT * FROM conversations
        WHERE (:includeArchived = 1 OR isArchived = 0)
          AND (:query = '' OR title LIKE '%' || :query || '%'
               OR id IN (SELECT conversationId FROM messages WHERE content LIKE '%' || :query || '%'))
        ORDER BY isPinned DESC, updatedAt DESC
        """
    )
    fun observeConversations(query: String, includeArchived: Boolean): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE projectId = :projectId AND isArchived = 0 ORDER BY updatedAt DESC")
    fun observeProjectConversations(projectId: String): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :conversationId LIMIT 1")
    fun observeConversation(conversationId: String): Flow<ConversationEntity?>

    @Query("SELECT * FROM conversations WHERE id = :conversationId LIMIT 1")
    suspend fun getConversationById(conversationId: String): ConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConversation(entity: ConversationEntity)

    @Query("UPDATE conversations SET title = :title, updatedAt = :updatedAt WHERE id = :conversationId")
    suspend fun updateTitle(conversationId: String, title: String, updatedAt: Long)

    @Query("UPDATE conversations SET providerName = :providerName, modelId = :modelId, updatedAt = :updatedAt WHERE id = :conversationId")
    suspend fun updateModel(conversationId: String, providerName: String, modelId: String, updatedAt: Long)

    @Query("UPDATE conversations SET isCodingMode = :enabled, updatedAt = :updatedAt WHERE id = :conversationId")
    suspend fun updateCodingMode(conversationId: String, enabled: Boolean, updatedAt: Long)

    @Query("UPDATE conversations SET isPinned = :pinned, updatedAt = :updatedAt WHERE id = :conversationId")
    suspend fun updatePinned(conversationId: String, pinned: Boolean, updatedAt: Long)

    @Query("UPDATE conversations SET isArchived = :archived, updatedAt = :updatedAt WHERE id = :conversationId")
    suspend fun updateArchived(conversationId: String, archived: Boolean, updatedAt: Long)

    @Query("UPDATE conversations SET updatedAt = :updatedAt WHERE id = :conversationId")
    suspend fun touchConversation(conversationId: String, updatedAt: Long)

    @Query("DELETE FROM conversations WHERE id = :conversationId")
    suspend fun deleteConversation(conversationId: String)

    @Query("DELETE FROM conversations")
    suspend fun clearAllConversations()

    @Query("SELECT COUNT(*) FROM conversations")
    fun observeConversationCount(): Flow<Int>
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    fun observeMessages(conversationId: String): Flow<List<MessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(entity: MessageEntity)

    @Update
    suspend fun updateMessage(entity: MessageEntity)

    @Query("DELETE FROM messages WHERE conversationId = :conversationId AND createdAt > :timestampExclusive")
    suspend fun deleteMessagesAfter(conversationId: String, timestampExclusive: Long)
}

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    fun observeProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE id = :projectId LIMIT 1")
    fun observeProject(projectId: String): Flow<ProjectEntity?>

    @Query("SELECT * FROM project_files WHERE projectId = :projectId ORDER BY addedAt DESC")
    fun observeFilesForProject(projectId: String): Flow<List<ProjectFileEntity>>

    @Query("SELECT * FROM project_files")
    fun observeAllProjectFiles(): Flow<List<ProjectFileEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProject(project: ProjectEntity)

    @Update
    suspend fun updateProject(project: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :projectId")
    suspend fun deleteProject(projectId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFiles(files: List<ProjectFileEntity>)

    @Query("DELETE FROM project_files WHERE id = :fileId")
    suspend fun deleteFile(fileId: String)

    @Query("UPDATE projects SET updatedAt = :updatedAt WHERE id = :projectId")
    suspend fun touchProject(projectId: String, updatedAt: Long)

    @Query("SELECT COUNT(*) FROM projects")
    fun observeProjectCount(): Flow<Int>
}

@Dao
interface UsageDao {
    @Query("SELECT * FROM usage_stats WHERE id = 1")
    fun observeUsage(): Flow<UsageStatEntity?>

    @Query("SELECT * FROM usage_stats WHERE id = 1")
    suspend fun getUsage(): UsageStatEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertUsage(entity: UsageStatEntity)

    @Transaction
    suspend fun incrementUsage(promptTokens: Int, completionTokens: Int) {
        val current = getUsage() ?: UsageStatEntity()
        upsertUsage(
            current.copy(
                totalRequests = current.totalRequests + 1,
                totalPromptTokens = current.totalPromptTokens + promptTokens.coerceAtLeast(0),
                totalCompletionTokens = current.totalCompletionTokens + completionTokens.coerceAtLeast(0)
            )
        )
    }

    @Query("DELETE FROM usage_stats")
    suspend fun clearUsage()
}
