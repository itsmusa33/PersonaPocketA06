package com.personapocket.data.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface PersonaDao {
    // Models
    @Query("SELECT * FROM model_registry ORDER BY is_lora_adapter ASC, added_at DESC")
    fun observeModels(): Flow<List<ModelEntity>>

    @Query("SELECT * FROM model_registry WHERE id = :id")
    suspend fun getModelById(id: String): ModelEntity?

    @Query("SELECT * FROM model_registry WHERE is_lora_adapter = 0 ORDER BY added_at DESC LIMIT 1")
    suspend fun getFirstBaseModel(): ModelEntity?

    @Upsert
    suspend fun upsertModel(model: ModelEntity)

    @Delete
    suspend fun deleteModel(model: ModelEntity)

    // Personas & L/M/S
    @Query("SELECT * FROM personas ORDER BY created_at ASC")
    fun observePersonas(): Flow<List<PersonaEntity>>

    @Query("SELECT * FROM personas ORDER BY created_at ASC")
    suspend fun getAllPersonasOnce(): List<PersonaEntity>

    @Query("SELECT * FROM personas WHERE id = :id")
    suspend fun getPersonaById(id: String): PersonaEntity?

    @Upsert
    suspend fun upsertPersona(persona: PersonaEntity)

    @Delete
    suspend fun deletePersona(persona: PersonaEntity)

    @Query("SELECT * FROM persona_lms_state WHERE persona_id = :personaId")
    fun observeLmsState(personaId: String): Flow<PersonaLmsStateEntity?>

    @Query("SELECT * FROM persona_lms_state WHERE persona_id = :personaId")
    suspend fun getLmsState(personaId: String): PersonaLmsStateEntity?

    @Query("SELECT * FROM persona_lms_state")
    suspend fun getAllLmsStatesOnce(): List<PersonaLmsStateEntity>

    @Upsert
    suspend fun upsertLmsState(state: PersonaLmsStateEntity)

    // Sessions & Chat History
    @Query("SELECT * FROM chat_sessions WHERE persona_id = :personaId AND is_archived = 0 ORDER BY updated_at DESC LIMIT 1")
    suspend fun getActiveSession(personaId: String): ChatSessionEntity?

    @Query("SELECT * FROM chat_sessions WHERE persona_id = :personaId ORDER BY updated_at DESC")
    fun observeSessionsForPersona(personaId: String): Flow<List<ChatSessionEntity>>

    @Query("SELECT * FROM chat_sessions WHERE id = :sessionId")
    suspend fun getSessionById(sessionId: String): ChatSessionEntity?

    @Query("SELECT * FROM chat_sessions ORDER BY updated_at DESC")
    suspend fun getAllSessionsOnce(): List<ChatSessionEntity>

    @Query("UPDATE chat_sessions SET title = :title, updated_at = :now WHERE id = :sessionId")
    suspend fun renameSession(sessionId: String, title: String, now: Long)

    @Query("DELETE FROM chat_sessions WHERE id = :sessionId")
    suspend fun deleteSessionById(sessionId: String)

    @Upsert
    suspend fun upsertSession(session: ChatSessionEntity)

    // Messages
    @Query("SELECT * FROM chat_messages WHERE session_id = :sessionId ORDER BY id ASC")
    fun observeMessages(sessionId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE session_id = :sessionId ORDER BY id DESC LIMIT :limit")
    suspend fun getRecentMessagesDesc(sessionId: String, limit: Int): List<ChatMessageEntity>

    @Query("SELECT * FROM chat_messages ORDER BY id ASC")
    suspend fun getAllMessagesOnce(): List<ChatMessageEntity>

    @Query("SELECT DISTINCT session_id FROM chat_messages WHERE persona_id = :personaId AND content LIKE '%' || :query || '%'")
    suspend fun findSessionIdsMatchingMessage(personaId: String, query: String): List<String>

    @Insert
    suspend fun insertMessage(msg: ChatMessageEntity): Long

    @Query("UPDATE chat_messages SET content = :content, prompt_text = NULL WHERE id = :id")
    suspend fun updateMessageContent(id: Long, content: String)

    @Query("UPDATE chat_messages SET prompt_text = :promptText WHERE id = :id")
    suspend fun updateMessagePromptText(id: Long, promptText: String)

    @Query("DELETE FROM chat_messages WHERE session_id = :sessionId AND id > :afterId")
    suspend fun deleteMessagesAfter(sessionId: String, afterId: Long)

    @Query("DELETE FROM chat_messages WHERE id = :id")
    suspend fun deleteMessageById(id: Long)

    // Tier 2 Memory Facts
    @Query("SELECT * FROM memory_facts WHERE superseded_by_id IS NULL ORDER BY is_pinned DESC, last_accessed_at DESC")
    fun observeActiveFacts(): Flow<List<MemoryFactEntity>>

    @Query("SELECT * FROM memory_facts WHERE superseded_by_id IS NULL ORDER BY id ASC")
    suspend fun getAllActiveFactsOnce(): List<MemoryFactEntity>

    @Query("SELECT * FROM memory_facts WHERE id IN (:ids)")
    suspend fun getFactsByIds(ids: List<Long>): List<MemoryFactEntity>

    @Query("""
        SELECT * FROM memory_facts
        WHERE superseded_by_id IS NULL
          AND (persona_id = :personaId OR (:includeShared = 1 AND persona_id IS NULL))
        ORDER BY is_pinned DESC, importance DESC, last_accessed_at DESC
        LIMIT :limit
    """)
    suspend fun getScopedFallbackFacts(personaId: String, includeShared: Int, limit: Int): List<MemoryFactEntity>

    @Query("""
        SELECT * FROM memory_facts
        WHERE superseded_by_id IS NULL AND category = :category AND subject = :subject
          AND ((:personaId IS NULL AND persona_id IS NULL) OR persona_id = :personaId)
    """)
    suspend fun findPotentialConflicts(personaId: String?, category: String, subject: String): List<MemoryFactEntity>

    @Insert
    suspend fun insertFact(fact: MemoryFactEntity): Long

    @Update
    suspend fun updateFact(fact: MemoryFactEntity)

    @Query("UPDATE memory_facts SET superseded_by_id = :newId WHERE id = :oldId")
    suspend fun markSuperseded(oldId: Long, newId: Long)

    @Query("UPDATE memory_facts SET access_count = access_count + 1, last_accessed_at = :now WHERE id IN (:ids)")
    suspend fun touchFacts(ids: List<Long>, now: Long)

    @Query("DELETE FROM memory_facts WHERE id = :id")
    suspend fun deleteFactById(id: Long)
}
