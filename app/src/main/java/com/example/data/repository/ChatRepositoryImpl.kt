package com.example.data.repository

import com.example.data.local.db.ConversationDao
import com.example.data.local.db.ConversationEntity
import com.example.data.local.db.MessageDao
import com.example.data.local.db.MessageEntity
import com.example.domain.model.AiProviderType
import com.example.domain.model.AttachmentItem
import com.example.domain.model.AttachmentKind
import com.example.domain.model.ChatMessage
import com.example.domain.model.Conversation
import com.example.domain.model.MessageRole
import com.example.domain.model.TokenUsage
import com.example.domain.model.WebSearchResult
import com.example.domain.repository.ChatRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ChatRepositoryImpl @Inject constructor(
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao
) : ChatRepository {

    override fun observeConversations(query: String, includeArchived: Boolean): Flow<List<Conversation>> =
        conversationDao.observeConversations(query.trim(), includeArchived)
            .map { list -> list.map { it.toDomain() } }

    override fun observeProjectConversations(projectId: String): Flow<List<Conversation>> =
        conversationDao.observeProjectConversations(projectId)
            .map { list -> list.map { it.toDomain() } }

    override fun observeConversation(conversationId: String): Flow<Conversation?> =
        conversationDao.observeConversation(conversationId).map { it?.toDomain() }

    override fun observeMessages(conversationId: String): Flow<List<ChatMessage>> =
        messageDao.observeMessages(conversationId).map { list -> list.map { it.toDomain() } }

    override suspend fun createConversation(
        title: String,
        projectId: String?,
        provider: AiProviderType,
        modelId: String,
        isCodingMode: Boolean,
        id: String?
    ): Conversation {
        val now = System.currentTimeMillis()
        val entity = ConversationEntity(
            id = id ?: UUID.randomUUID().toString(),
            title = title.ifBlank { "New Conversation" },
            projectId = projectId,
            providerName = provider.name,
            modelId = modelId,
            isCodingMode = isCodingMode,
            isPinned = false,
            isArchived = false,
            updatedAt = now,
            createdAt = now
        )
        conversationDao.insertConversation(entity)
        return entity.toDomain()
    }

    override suspend fun updateConversationTitle(conversationId: String, title: String) {
        conversationDao.updateTitle(conversationId, title.trim().take(120), System.currentTimeMillis())
    }

    override suspend fun updateConversationModel(
        conversationId: String,
        provider: AiProviderType,
        modelId: String
    ) {
        conversationDao.updateModel(conversationId, provider.name, modelId, System.currentTimeMillis())
    }

    override suspend fun updateConversationCodingMode(conversationId: String, enabled: Boolean) {
        conversationDao.updateCodingMode(conversationId, enabled, System.currentTimeMillis())
    }

    override suspend fun togglePin(conversationId: String, pinned: Boolean) {
        conversationDao.updatePinned(conversationId, pinned, System.currentTimeMillis())
    }

    override suspend fun toggleArchive(conversationId: String, archived: Boolean) {
        conversationDao.updateArchived(conversationId, archived, System.currentTimeMillis())
    }

    override suspend fun deleteConversation(conversationId: String) {
        conversationDao.deleteConversation(conversationId)
    }

    override suspend fun clearAllConversations() {
        conversationDao.clearAllConversations()
    }

    override suspend fun saveMessage(message: ChatMessage) {
        messageDao.insertMessage(message.toEntity())
        conversationDao.touchConversation(message.conversationId, message.createdAt)
    }

    override suspend fun deleteMessagesAfter(conversationId: String, timestampExclusive: Long) {
        messageDao.deleteMessagesAfter(conversationId, timestampExclusive)
    }

    override suspend fun updateMessage(message: ChatMessage) {
        messageDao.updateMessage(message.toEntity())
        conversationDao.touchConversation(message.conversationId, System.currentTimeMillis())
    }

    private fun ConversationEntity.toDomain(): Conversation = Conversation(
        id = id,
        title = title,
        projectId = projectId,
        provider = runCatching { AiProviderType.valueOf(providerName) }.getOrDefault(AiProviderType.GEMINI_BUILTIN),
        modelId = modelId,
        isCodingMode = isCodingMode,
        isPinned = isPinned,
        isArchived = isArchived,
        updatedAt = updatedAt,
        createdAt = createdAt
    )

    private fun ChatMessage.toEntity(): MessageEntity = MessageEntity(
        id = id,
        conversationId = conversationId,
        roleName = role.name,
        content = content,
        attachmentsJson = encodeAttachments(attachments),
        providerUsedName = providerUsed?.name,
        modelUsed = modelUsed,
        promptTokens = tokenUsage?.promptTokens ?: 0,
        completionTokens = tokenUsage?.completionTokens ?: 0,
        webSourcesJson = encodeWebSources(webSources),
        isCodingMode = isCodingMode,
        isPlaceholderNotice = isPlaceholderNotice,
        isError = isError,
        createdAt = createdAt
    )

    private fun MessageEntity.toDomain(): ChatMessage = ChatMessage(
        id = id,
        conversationId = conversationId,
        role = runCatching { MessageRole.valueOf(roleName) }.getOrDefault(MessageRole.USER),
        content = content,
        attachments = decodeAttachments(attachmentsJson),
        providerUsed = providerUsedName?.let { runCatching { AiProviderType.valueOf(it) }.getOrNull() },
        modelUsed = modelUsed,
        tokenUsage = if (promptTokens > 0 || completionTokens > 0) {
            TokenUsage(promptTokens, completionTokens)
        } else null,
        webSources = decodeWebSources(webSourcesJson),
        isCodingMode = isCodingMode,
        isPlaceholderNotice = isPlaceholderNotice,
        isError = isError,
        createdAt = createdAt
    )

    private fun encodeAttachments(items: List<AttachmentItem>): String {
        if (items.isEmpty()) return "[]"
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("fileName", item.fileName)
                    put("mimeType", item.mimeType)
                    put("kind", item.kind.name)
                    put("sizeBytes", item.sizeBytes)
                    put("textContent", item.textContent?.take(20_000) ?: "")
                    put("localUri", item.localUri ?: "")
                }
            )
        }
        return arr.toString()
    }

    private fun decodeAttachments(json: String): List<AttachmentItem> = runCatching {
        val arr = JSONArray(json)
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                add(
                    AttachmentItem(
                        id = obj.optString("id"),
                        fileName = obj.optString("fileName"),
                        mimeType = obj.optString("mimeType"),
                        kind = runCatching { AttachmentKind.valueOf(obj.optString("kind")) }
                            .getOrDefault(AttachmentKind.CODE),
                        sizeBytes = obj.optLong("sizeBytes"),
                        textContent = obj.optString("textContent").ifBlank { null },
                        localUri = obj.optString("localUri").ifBlank { null }
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    private fun encodeWebSources(items: List<WebSearchResult>): String {
        if (items.isEmpty()) return "[]"
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("title", item.title)
                    put("url", item.url)
                    put("snippet", item.snippet)
                    put("source", item.source)
                }
            )
        }
        return arr.toString()
    }

    private fun decodeWebSources(json: String): List<WebSearchResult> = runCatching {
        val arr = JSONArray(json)
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                add(
                    WebSearchResult(
                        title = obj.optString("title"),
                        url = obj.optString("url"),
                        snippet = obj.optString("snippet"),
                        source = obj.optString("source")
                    )
                )
            }
        }
    }.getOrDefault(emptyList())
}
