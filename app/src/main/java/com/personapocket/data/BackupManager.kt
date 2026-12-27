package com.personapocket.data

import com.personapocket.data.db.*
import com.personapocket.memory.TrigramHasher
import org.json.JSONArray
import org.json.JSONObject

data class BackupPayload(
    val personas: List<PersonaEntity>,
    val lmsStates: List<PersonaLmsStateEntity>,
    val sessions: List<ChatSessionEntity>,
    val messages: List<ChatMessageEntity>,
    val facts: List<MemoryFactEntity>,
    val settings: AppSettings?
)

data class BackupImportSummary(
    val personas: Int,
    val sessions: Int,
    val messages: Int,
    val facts: Int,
    val settings: AppSettings?
)

object BackupManager {
    private const val SCHEMA_VERSION = 1

    fun serialize(payload: BackupPayload): String {
        val root = JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("exportedAt", System.currentTimeMillis())
        }
        payload.settings?.let { s ->
            root.put("settings", JSONObject().apply {
                put("threads", s.threads)
                put("ctx", s.ctx)
                put("ultraLowKv", s.ultraLowKv)
                put("themeMode", s.themeMode.name)
                put("lastPersonaId", s.lastPersonaId)
            })
        }

        val pArr = JSONArray()
        payload.personas.forEach { p ->
            pArr.put(JSONObject().apply {
                put("id", p.id); put("name", p.name); put("tagline", p.tagline)
                put("avatarEmoji", p.avatarEmoji); put("tier0", p.tier0IdentityAnchor)
                put("rules", p.constitutionalRules); put("forbidden", p.forbiddenPhrasesCsv)
                put("o", p.bfiOpenness); put("c", p.bfiConscientiousness); put("e", p.bfiExtraversion)
                put("a", p.bfiAgreeableness); put("n", p.bfiNeuroticism)
                put("shareUserMemory", p.shareUserMemory); put("temperature", p.temperature.toDouble())
                put("topP", p.topP.toDouble()); put("repeatPenalty", p.repeatPenalty.toDouble())
                put("createdAt", p.createdAt); put("updatedAt", p.updatedAt)
            })
        }
        root.put("personas", pArr)

        val lmsArr = JSONArray()
        payload.lmsStates.forEach { l ->
            lmsArr.put(JSONObject().apply {
                put("personaId", l.personaId); put("mMeaning", l.mMeaning.toDouble())
                put("mStrain", l.mStrain.toDouble()); put("sValence", l.sValence.toDouble())
                put("sArousal", l.sArousal.toDouble()); put("mood", l.currentMoodLabel)
                put("turns", l.turnCounter); put("updatedAt", l.lastUpdatedAt)
            })
        }
        root.put("lmsStates", lmsArr)

        val sArr = JSONArray()
        payload.sessions.forEach { s ->
            sArr.put(JSONObject().apply {
                put("id", s.id); put("personaId", s.personaId); put("title", s.title)
                put("rollingSummary", s.rollingSummary); put("turnsSince", s.turnsSinceConsolidation)
                put("isArchived", s.isArchived); put("createdAt", s.createdAt); put("updatedAt", s.updatedAt)
            })
        }
        root.put("sessions", sArr)

        val mArr = JSONArray()
        payload.messages.forEach { m ->
            mArr.put(JSONObject().apply {
                put("sessionId", m.sessionId); put("personaId", m.personaId); put("role", m.role)
                put("content", m.content); put("tokenEstimate", m.tokenEstimate)
                put("pcrRewritten", m.pcrRewritten); put("createdAt", m.createdAt)
                if (m.promptText != null) put("promptText", m.promptText)
            })
        }
        root.put("messages", mArr)

        val fArr = JSONArray()
        payload.facts.forEach { f ->
            fArr.put(JSONObject().apply {
                if (f.personaId != null) put("personaId", f.personaId)
                put("category", f.category); put("subject", f.subject); put("content", f.content)
                put("importance", f.importance.toDouble()); put("confidence", f.confidence.toDouble())
                put("isPinned", f.isPinned); put("source", f.source); put("accessCount", f.accessCount)
                put("createdAt", f.createdAt); put("lastAccessedAt", f.lastAccessedAt)
            })
        }
        root.put("facts", fArr)
        return root.toString(2)
    }

    fun deserialize(jsonStr: String): Result<BackupPayload> = runCatching {
        val root = JSONObject(jsonStr)
        val settings = root.optJSONObject("settings")?.let { s ->
            val tm = runCatching { ThemeMode.valueOf(s.optString("themeMode", "SYSTEM")) }.getOrDefault(ThemeMode.SYSTEM)
            AppSettings(
                threads = s.optInt("threads", 4).coerceIn(2, 4),
                ctx = s.optInt("ctx", 1536).coerceIn(1024, 3072),
                ultraLowKv = s.optBoolean("ultraLowKv", false),
                themeMode = tm,
                lastPersonaId = s.optString("lastPersonaId", "amina_mentor")
            )
        }

        val personas = mutableListOf<PersonaEntity>()
        val pArr = root.optJSONArray("personas") ?: JSONArray()
        for (i in 0 until pArr.length()) {
            val o = pArr.getJSONObject(i)
            personas.add(
                PersonaEntity(
                    id = o.getString("id"), name = o.getString("name"),
                    tagline = o.optString("tagline", ""), avatarEmoji = o.optString("avatarEmoji", "🧠"),
                    tier0IdentityAnchor = o.getString("tier0"), constitutionalRules = o.optString("rules", ""),
                    forbiddenPhrasesCsv = o.optString("forbidden", "As an AI,language model,personal experiences"),
                    bfiOpenness = o.optInt("o", 55), bfiConscientiousness = o.optInt("c", 55),
                    bfiExtraversion = o.optInt("e", 50), bfiAgreeableness = o.optInt("a", 60),
                    bfiNeuroticism = o.optInt("n", 35), shareUserMemory = o.optBoolean("shareUserMemory", true),
                    temperature = o.optDouble("temperature", 0.72).toFloat(),
                    topP = o.optDouble("topP", 0.90).toFloat(),
                    repeatPenalty = o.optDouble("repeatPenalty", 1.10).toFloat(),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                    updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                )
            )
        }

        val lmsStates = mutableListOf<PersonaLmsStateEntity>()
        val lArr = root.optJSONArray("lmsStates") ?: JSONArray()
        for (i in 0 until lArr.length()) {
            val o = lArr.getJSONObject(i)
            lmsStates.add(
                PersonaLmsStateEntity(
                    personaId = o.getString("personaId"),
                    mMeaning = o.optDouble("mMeaning", 5.0).toFloat().coerceIn(0f, 10f),
                    mStrain = o.optDouble("mStrain", 2.0).toFloat().coerceIn(0f, 10f),
                    sValence = o.optDouble("sValence", 5.5).toFloat().coerceIn(0f, 10f),
                    sArousal = o.optDouble("sArousal", 4.0).toFloat().coerceIn(0f, 10f),
                    currentMoodLabel = o.optString("mood", "steady"),
                    turnCounter = o.optInt("turns", 0),
                    lastUpdatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                )
            )
        }

        val sessions = mutableListOf<ChatSessionEntity>()
        val sArr = root.optJSONArray("sessions") ?: JSONArray()
        for (i in 0 until sArr.length()) {
            val o = sArr.getJSONObject(i)
            sessions.add(
                ChatSessionEntity(
                    id = o.getString("id"), personaId = o.getString("personaId"),
                    title = o.optString("title", "Restored Chat"),
                    rollingSummary = o.optString("rollingSummary", ""),
                    turnsSinceConsolidation = o.optInt("turnsSince", 0),
                    isArchived = o.optBoolean("isArchived", false),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                    updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                )
            )
        }

        val messages = mutableListOf<ChatMessageEntity>()
        val mArr = root.optJSONArray("messages") ?: JSONArray()
        for (i in 0 until mArr.length()) {
            val o = mArr.getJSONObject(i)
            messages.add(
                ChatMessageEntity(
                    sessionId = o.getString("sessionId"), personaId = o.getString("personaId"),
                    role = o.getString("role"), content = o.getString("content"),
                    tokenEstimate = o.optInt("tokenEstimate", 0),
                    pcrRewritten = o.optBoolean("pcrRewritten", false),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                    promptText = if (o.has("promptText")) o.optString("promptText") else null
                )
            )
        }

        val facts = mutableListOf<MemoryFactEntity>()
        val fArr = root.optJSONArray("facts") ?: JSONArray()
        for (i in 0 until fArr.length()) {
            val o = fArr.getJSONObject(i)
            val subj = o.optString("subject", "general")
            val content = o.getString("content")
            facts.add(
                MemoryFactEntity(
                    personaId = if (o.has("personaId")) o.optString("personaId") else null,
                    category = o.optString("category", "LORE"),
                    subject = subj, content = content,
                    entitiesCsv = TrigramHasher.extractEntities("$subj $content").joinToString(","),
                    trigramSig = TrigramHasher.computeSignature("$subj $content"),
                    importance = o.optDouble("importance", 0.65).toFloat().coerceIn(0f, 1f),
                    confidence = o.optDouble("confidence", 0.85).toFloat().coerceIn(0f, 1f),
                    isPinned = o.optBoolean("isPinned", false),
                    source = o.optString("source", "BACKUP_IMPORT"),
                    accessCount = o.optInt("accessCount", 0),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                    lastAccessedAt = o.optLong("lastAccessedAt", System.currentTimeMillis())
                )
            )
        }

        BackupPayload(personas, lmsStates, sessions, messages, facts, settings)
    }

    suspend fun exportFromDb(db: AppDatabase, settings: AppSettings): String {
        val dao = db.dao()
        return serialize(
            BackupPayload(
                personas = dao.getAllPersonasOnce(),
                lmsStates = dao.getAllLmsStatesOnce(),
                sessions = dao.getAllSessionsOnce(),
                messages = dao.getAllMessagesOnce(),
                facts = dao.getAllActiveFactsOnce(),
                settings = settings
            )
        )
    }

    suspend fun importIntoDb(db: AppDatabase, jsonStr: String): Result<BackupImportSummary> {
        val parsed = deserialize(jsonStr).getOrElse { return Result.failure(it) }
        val dao = db.dao()
        parsed.personas.forEach { dao.upsertPersona(it) }
        parsed.lmsStates.forEach { dao.upsertLmsState(it) }

        val existingSessionIds = dao.getAllSessionsOnce().map { it.id }.toSet()
        parsed.sessions.forEach { dao.upsertSession(it) }

        var insertedMsgs = 0
        parsed.messages.forEach { m ->
            if (m.sessionId !in existingSessionIds) {
                dao.insertMessage(m)
                insertedMsgs++
            }
        }

        val existingFacts = dao.getAllActiveFactsOnce()
        var insertedFacts = 0
        parsed.facts.forEach { f ->
            val dup = existingFacts.any {
                it.personaId == f.personaId && it.content.equals(f.content, ignoreCase = true)
            }
            if (!dup) {
                dao.insertFact(f)
                insertedFacts++
            }
        }
        return Result.success(
            BackupImportSummary(
                personas = parsed.personas.size,
                sessions = parsed.sessions.size,
                messages = insertedMsgs,
                facts = insertedFacts,
                settings = parsed.settings
            )
        )
    }
}
