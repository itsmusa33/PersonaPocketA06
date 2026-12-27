package com.personapocket.data.db

import androidx.room.*

@Entity(
    tableName = "model_registry",
    indices = [Index(value = ["file_path"], unique = true)]
)
data class ModelEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "file_path") val filePath: String,
    @ColumnInfo(name = "file_size_bytes") val fileSizeBytes: Long,
    val quantization: String,
    @ColumnInfo(name = "param_billions") val paramBillions: Float,
    val architecture: String,
    @ColumnInfo(name = "chat_template_family") val chatTemplateFamily: String,
    @ColumnInfo(name = "disable_thinking") val disableThinking: Boolean = true,
    @ColumnInfo(name = "is_lora_adapter") val isLoraAdapter: Boolean = false,
    @ColumnInfo(name = "recommended_ctx") val recommendedCtx: Int = 1536,
    @ColumnInfo(name = "added_at") val addedAt: Long
)

@Entity(
    tableName = "personas",
    foreignKeys = [
        ForeignKey(ModelEntity::class, ["id"], ["bound_model_id"], onDelete = ForeignKey.SET_NULL),
        ForeignKey(ModelEntity::class, ["id"], ["bound_lora_id"], onDelete = ForeignKey.SET_NULL)
    ],
    indices = [Index("bound_model_id"), Index("bound_lora_id")]
)
data class PersonaEntity(
    @PrimaryKey val id: String,
    val name: String,
    val tagline: String,
    @ColumnInfo(name = "avatar_emoji") val avatarEmoji: String = "🧠",
    @ColumnInfo(name = "tier0_identity_anchor") val tier0IdentityAnchor: String,
    @ColumnInfo(name = "constitutional_rules") val constitutionalRules: String,
    @ColumnInfo(name = "forbidden_phrases_csv") val forbiddenPhrasesCsv: String = "As an AI,language model,personal experiences,I cannot feel",
    @ColumnInfo(name = "bfi_openness") val bfiOpenness: Int = 55,
    @ColumnInfo(name = "bfi_conscientiousness") val bfiConscientiousness: Int = 55,
    @ColumnInfo(name = "bfi_extraversion") val bfiExtraversion: Int = 50,
    @ColumnInfo(name = "bfi_agreeableness") val bfiAgreeableness: Int = 60,
    @ColumnInfo(name = "bfi_neuroticism") val bfiNeuroticism: Int = 35,
    @ColumnInfo(name = "share_user_memory") val shareUserMemory: Boolean = true,
    @ColumnInfo(name = "bound_model_id") val boundModelId: String? = null,
    @ColumnInfo(name = "bound_lora_id") val boundLoraId: String? = null,
    @ColumnInfo(name = "lora_scale") val loraScale: Float = 1.0f,
    val temperature: Float = 0.72f,
    @ColumnInfo(name = "top_p") val topP: Float = 0.90f,
    @ColumnInfo(name = "repeat_penalty") val repeatPenalty: Float = 1.10f,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

@Entity(
    tableName = "persona_lms_state",
    foreignKeys = [ForeignKey(PersonaEntity::class, ["id"], ["persona_id"], onDelete = ForeignKey.CASCADE)]
)
data class PersonaLmsStateEntity(
    @PrimaryKey @ColumnInfo(name = "persona_id") val personaId: String,
    @ColumnInfo(name = "m_meaning") val mMeaning: Float = 5.0f,
    @ColumnInfo(name = "m_strain") val mStrain: Float = 2.0f,
    @ColumnInfo(name = "s_valence") val sValence: Float = 5.5f,
    @ColumnInfo(name = "s_arousal") val sArousal: Float = 4.0f,
    @ColumnInfo(name = "baseline_valence") val baselineValence: Float = 5.5f,
    @ColumnInfo(name = "baseline_arousal") val baselineArousal: Float = 4.0f,
    @ColumnInfo(name = "current_mood_label") val currentMoodLabel: String = "steady",
    @ColumnInfo(name = "turn_counter") val turnCounter: Int = 0,
    @ColumnInfo(name = "last_updated_at") val lastUpdatedAt: Long
)

@Entity(
    tableName = "memory_facts",
    foreignKeys = [
        ForeignKey(PersonaEntity::class, ["id"], ["persona_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(MemoryFactEntity::class, ["id"], ["superseded_by_id"], onDelete = ForeignKey.SET_NULL)
    ],
    indices = [
        Index(value = ["persona_id", "superseded_by_id", "is_pinned"]),
        Index(value = ["category", "subject"]),
        Index(value = ["superseded_by_id"])
    ]
)
data class MemoryFactEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "persona_id") val personaId: String?,
    val category: String,
    val subject: String,
    val content: String,
    @ColumnInfo(name = "entities_csv") val entitiesCsv: String,
    @ColumnInfo(name = "trigram_sig") val trigramSig: ByteArray,
    val importance: Float = 0.65f,
    val confidence: Float = 0.85f,
    @ColumnInfo(name = "is_pinned") val isPinned: Boolean = false,
    val source: String = "CONSOLIDATION",
    @ColumnInfo(name = "access_count") val accessCount: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "last_accessed_at") val lastAccessedAt: Long,
    @ColumnInfo(name = "superseded_by_id") val supersededById: Long? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MemoryFactEntity) return false
        return id == other.id && personaId == other.personaId && category == other.category &&
            subject == other.subject && content == other.content && entitiesCsv == other.entitiesCsv &&
            trigramSig.contentEquals(other.trigramSig) && importance == other.importance &&
            confidence == other.confidence && isPinned == other.isPinned && source == other.source &&
            accessCount == other.accessCount && createdAt == other.createdAt &&
            lastAccessedAt == other.lastAccessedAt && supersededById == other.supersededById
    }

    override fun hashCode(): Int {
        var r = id.hashCode()
        r = 31 * r + (personaId?.hashCode() ?: 0)
        r = 31 * r + content.hashCode()
        r = 31 * r + trigramSig.contentHashCode()
        r = 31 * r + isPinned.hashCode()
        return r
    }
}

@Entity(
    tableName = "chat_sessions",
    foreignKeys = [ForeignKey(PersonaEntity::class, ["id"], ["persona_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["persona_id", "updated_at"])]
)
data class ChatSessionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "persona_id") val personaId: String,
    val title: String,
    @ColumnInfo(name = "rolling_summary") val rollingSummary: String = "",
    @ColumnInfo(name = "turns_since_consolidation") val turnsSinceConsolidation: Int = 0,
    @ColumnInfo(name = "is_archived") val isArchived: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

@Entity(
    tableName = "chat_messages",
    foreignKeys = [
        ForeignKey(ChatSessionEntity::class, ["id"], ["session_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(PersonaEntity::class, ["id"], ["persona_id"], onDelete = ForeignKey.CASCADE)
    ],
    indices = [Index(value = ["session_id", "id"]), Index(value = ["persona_id"])]
)
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "persona_id") val personaId: String,
    val role: String,
    val content: String,
    @ColumnInfo(name = "token_estimate") val tokenEstimate: Int = 0,
    @ColumnInfo(name = "pcr_rewritten") val pcrRewritten: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    // Exact prompt text sent for USER turns (preserves [Mood/Memory] for 100% KV-cache reuse)
    @ColumnInfo(name = "prompt_text") val promptText: String? = null
)
