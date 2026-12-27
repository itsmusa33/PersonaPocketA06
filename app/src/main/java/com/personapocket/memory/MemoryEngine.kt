package com.personapocket.memory

import com.personapocket.data.db.*
import com.personapocket.engine.LlamaEngine
import com.personapocket.persona.PromptBudgetAssembler
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

data class RetrievedMemory(
    val tier2Facts: List<MemoryFactEntity>,
    val tier3ArchiveSnippets: List<Pair<String, String>>
)

class MemoryEngine(private val db: AppDatabase) {
    private val dao = db.dao()

    private val archiveCueRegex = Regex(
        "\\b(last week|earlier we|remember when|previously|past conversation|before we talked|archive)\\b",
        RegexOption.IGNORE_CASE
    )

    private val fastRules = listOf(
        Triple(Regex("\\bmy name is ([A-Za-z][A-Za-z\\s]{1,24})", RegexOption.IGNORE_CASE), "IDENTITY", "user_name"),
        Triple(Regex("\\bcall me ([A-Za-z][A-Za-z\\s]{1,20})", RegexOption.IGNORE_CASE), "IDENTITY", "user_name"),
        Triple(Regex("\\bi live in ([A-Za-z][A-Za-z\\s,]{2,32})", RegexOption.IGNORE_CASE), "IDENTITY", "location"),
        Triple(Regex("\\bi work as (?:a |an )?([A-Za-z][A-Za-z\\s-]{2,36})", RegexOption.IGNORE_CASE), "IDENTITY", "occupation"),
        Triple(Regex("\\bi prefer ([^.!?\\n]{4,60})", RegexOption.IGNORE_CASE), "PREFERENCE", "preference"),
        Triple(Regex("\\bi really like ([^.!?\\n]{4,50})", RegexOption.IGNORE_CASE), "PREFERENCE", "likes"),
        Triple(Regex("\\bi hate ([^.!?\\n]{4,50})", RegexOption.IGNORE_CASE), "PREFERENCE", "dislikes"),
        Triple(Regex("\\bremember that ([^.!?\\n]{6,90})", RegexOption.IGNORE_CASE), "LORE", "explicit_note")
    )

    suspend fun retrieveForTurn(
        query: String,
        persona: PersonaEntity,
        sessionId: String,
        maxFacts: Int,
        forceArchiveSearch: Boolean = false
    ): RetrievedMemory {
        val now = System.currentTimeMillis()
        val ftsQuery = TrigramHasher.buildSafeFtsQuery(query)
        val bm25Pairs = db.queryFtsFacts(ftsQuery, persona.id, persona.shareUserMemory, 25)
        val bm25Map = bm25Pairs.toMap()
        val maxBm25 = bm25Pairs.maxOfOrNull { abs(it.second) }?.coerceAtLeast(1e-6) ?: 1.0

        val fallback = dao.getScopedFallbackFacts(persona.id, if (persona.shareUserMemory) 1 else 0, 20)
        val candidateMap = LinkedHashMap<Long, MemoryFactEntity>()
        fallback.forEach { candidateMap[it.id] = it }

        if (bm25Map.isNotEmpty()) {
            dao.getFactsByIds(bm25Map.keys.toList()).forEach { candidateMap[it.id] = it }
        }

        val querySig = TrigramHasher.computeSignature(query)
        val queryEnts = TrigramHasher.extractEntities(query)

        val scored = candidateMap.values.map { f ->
            val normBm25 = bm25Map[f.id]?.let { (abs(it) / maxBm25).toFloat() } ?: 0f
            val trigramSim = TrigramHasher.cosineSimilarity(querySig, f.trigramSig)
            val entJaccard = TrigramHasher.entityJaccard(queryEnts, f.entitiesCsv)
            val deltaDays = ((now - f.lastAccessedAt).coerceAtLeast(0L) / 86_400_000.0)
            val tau = 21.0 * (1.0 + 0.35 * ln(1.0 + f.accessCount))
            val recency = exp(-deltaDays / tau).toFloat()
            val pinBoost = if (f.isPinned) 0.20f else 0f

            val score = 0.34f * normBm25 +
                0.24f * trigramSim +
                0.14f * entJaccard +
                0.16f * recency +
                0.12f * (f.importance * f.confidence) +
                pinBoost
            f to score
        }.filter { (f, score) -> f.isPinned || score >= 0.22f }
            .sortedByDescending { it.second }

        val selected = mutableListOf<MemoryFactEntity>()
        val remaining = scored.toMutableList()
        while (selected.size < maxFacts && remaining.isNotEmpty()) {
            val bestIdx = remaining.indices.maxByOrNull { idx ->
                val (cand, rel) = remaining[idx]
                val maxSim = selected.maxOfOrNull { TrigramHasher.cosineSimilarity(cand.trigramSig, it.trigramSig) } ?: 0f
                0.80f * rel - 0.20f * maxSim
            } ?: break
            selected.add(remaining.removeAt(bestIdx).first)
        }

        if (selected.isNotEmpty()) {
            dao.touchFacts(selected.map { it.id }, now)
        }

        val tier3 = if (forceArchiveSearch || archiveCueRegex.containsMatchIn(query)) {
            db.queryTier3Archive(ftsQuery, persona.id, sessionId, 2)
        } else emptyList()

        return RetrievedMemory(selected, tier3)
    }

    suspend fun extractFastRuleFacts(userText: String, persona: PersonaEntity) {
        for ((regex, category, defaultSubject) in fastRules) {
            val match = regex.find(userText) ?: continue
            val value = match.groupValues[1].trim().trimEnd('.', ',', ';')
            if (value.length < 2) continue
            val content = when (defaultSubject) {
                "user_name" -> "User's name is $value."
                "location" -> "User lives in $value."
                "occupation" -> "User works as $value."
                "preference" -> "User prefers $value."
                "likes" -> "User likes $value."
                "dislikes" -> "User dislikes $value."
                else -> "User noted: $value."
            }
            upsertAtomicFact(
                personaId = if (persona.shareUserMemory) null else persona.id,
                category = category,
                subject = defaultSubject,
                content = content,
                importance = if (category == "IDENTITY" || defaultSubject == "explicit_note") 0.90f else 0.72f,
                isPinned = defaultSubject == "user_name",
                source = "RULE_FAST"
            )
        }
    }

    suspend fun consolidateSessionWithLlm(
        engine: LlamaEngine,
        model: ModelEntity,
        persona: PersonaEntity,
        session: ChatSessionEntity,
        recentMessages: List<ChatMessageEntity>
    ): String {
        if (engine.loadedState == null || recentMessages.isEmpty()) return session.rollingSummary
        val transcript = recentMessages.takeLast(8).joinToString("\n") {
            "${if (it.role == "USER") "User" else persona.name}: ${it.content.take(220)}"
        }
        val instruction = """
            Extract durable facts about the user and write a 2-sentence summary.
            Output ONLY lines in this exact format:
            FACT|CATEGORY|subject_key|short atomic fact under 20 words|importance_1_to_5
            SUMMARY|<2 sentences max>
            Categories: IDENTITY, PREFERENCE, PROJECT, RELATIONSHIP, EVENT. Skip small talk.
            Previous summary: ${session.rollingSummary.ifBlank { "None" }}
            Conversation:
            $transcript
        """.trimIndent()

        val (formattedPrompt, stops) = PromptBudgetAssembler.formatUtilityPrompt(model, instruction)
        val result = engine.generate(
            prompt = formattedPrompt,
            maxTokens = 160,
            temperature = 0.1f,
            topP = 0.85f,
            repeatPenalty = 1.05f,
            stopStrings = stops,
            onToken = {}
        )

        var newSummary = session.rollingSummary
        result.text.lines().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.startsWith("FACT|")) {
                val parts = line.split("|")
                if (parts.size >= 4) {
                    val cat = parts[1].trim().uppercase().take(16).ifBlank { "LORE" }
                    val subj = parts[2].trim().lowercase().replace(Regex("[^a-z0-9_]"), "_").take(28).ifBlank { "general" }
                    val content = parts[3].trim().take(140)
                    val imp = ((parts.getOrNull(4)?.trim()?.toFloatOrNull() ?: 3f) / 5f).coerceIn(0.2f, 1.0f)
                    if (content.length >= 8) {
                        upsertAtomicFact(
                            personaId = if (persona.shareUserMemory) null else persona.id,
                            category = cat, subject = subj, content = content,
                            importance = imp, isPinned = false, source = "CONSOLIDATION"
                        )
                    }
                }
            } else if (line.startsWith("SUMMARY|")) {
                val s = line.removePrefix("SUMMARY|").trim().take(420)
                if (s.length >= 12) newSummary = s
            }
        }
        return newSummary
    }

    suspend fun upsertAtomicFact(
        personaId: String?,
        category: String,
        subject: String,
        content: String,
        importance: Float,
        isPinned: Boolean,
        source: String
    ): Long {
        val now = System.currentTimeMillis()
        val sig = TrigramHasher.computeSignature("$subject $content")
        val entities = TrigramHasher.extractEntities("$subject $content").joinToString(",")

        val existing = dao.findPotentialConflicts(personaId, category, subject)
        val duplicate = existing.firstOrNull { TrigramHasher.cosineSimilarity(sig, it.trigramSig) >= 0.82f }
        if (duplicate != null) {
            dao.updateFact(duplicate.copy(lastAccessedAt = now, importance = maxOf(duplicate.importance, importance)))
            return duplicate.id
        }

        val newId = dao.insertFact(
            MemoryFactEntity(
                personaId = personaId, category = category, subject = subject, content = content,
                entitiesCsv = entities, trigramSig = sig, importance = importance,
                isPinned = isPinned, source = source, createdAt = now, lastAccessedAt = now
            )
        )
        if (subject in setOf("user_name", "location", "occupation")) {
            existing.forEach { dao.markSuperseded(it.id, newId) }
        }
        return newId
    }
}
