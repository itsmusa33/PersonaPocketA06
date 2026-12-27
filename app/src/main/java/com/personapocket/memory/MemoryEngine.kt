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

data class AutoMemoryOutcome(
    val newSummary: String,
    val factsSavedCount: Int
)

data class FastRuleCandidate(
    val category: String,
    val subject: String,
    val content: String,
    val importance: Float,
    val isPinned: Boolean = false
)

object FastMemoryRuleParser {
    // Words/phrases that express temporary mood/state or vague quantifiers — NEVER an occupation!
    private val nonOccupationLeadWords = setOf(
        "bit", "little", "lot", "very", "so", "really", "pretty", "quite", "kind", "sort",
        "tired", "sleepy", "exhausted", "hungry", "thirsty", "bored", "stressed", "sad",
        "happy", "angry", "upset", "busy", "sick", "ill", "fine", "okay", "ok", "good",
        "bad", "great", "nervous", "worried", "anxious", "confused", "lost", "done", "ready",
        "mess", "wreck", "fan", "big", "huge", "person", "guy", "girl", "man", "woman", "human",
        "friend", "brother", "sister", "son", "daughter", "husband", "wife", "boy", "kid", "child"
    )

    private val knownOccupations = setOf(
        "engineer", "developer", "programmer", "coder", "student", "intern", "doctor", "nurse",
        "surgeon", "dentist", "pharmacist", "teacher", "professor", "lecturer", "tutor", "lawyer",
        "advocate", "accountant", "auditor", "analyst", "manager", "director", "architect", "designer",
        "artist", "writer", "author", "journalist", "editor", "photographer", "musician", "chef",
        "baker", "driver", "pilot", "mechanic", "technician", "electrician", "plumber", "carpenter",
        "tailor", "barber", "farmer", "soldier", "officer", "scientist", "researcher", "chemist",
        "physicist", "biologist", "economist", "historian", "therapist", "counselor", "consultant",
        "freelancer", "founder", "entrepreneur", "contractor", "merchant", "shopkeeper", "banker",
        "cashier", "waiter", "receptionist", "librarian", "translator", "marketer", "recruiter",
        "coach", "trainer", "clerk", "worker", "specialist", "coordinator", "operator", "assistant"
    )

    private val explicitJobRegex = Regex(
        "\\b(?:i work as|my job is|my profession is|i am employed as)\\s+(?:a |an )?([A-Za-z][A-Za-z\\s-]{2,36})",
        RegexOption.IGNORE_CASE
    )
    private val iamRoleRegex = Regex(
        "\\b(?:i am|i'm)\\s+(?:a|an)\\s+([A-Za-z][A-Za-z\\s-]{2,36})",
        RegexOption.IGNORE_CASE
    )

    private val generalRules = listOf(
        Triple(Regex("\\bmy name is ([A-Za-z][A-Za-z\\s]{1,24})", RegexOption.IGNORE_CASE), "IDENTITY", "user_name"),
        Triple(Regex("\\bcall me ([A-Za-z][A-Za-z\\s]{1,20})", RegexOption.IGNORE_CASE), "IDENTITY", "user_name"),
        Triple(Regex("\\bi(?:'m| am) from ([A-Za-z][A-Za-z\\s,]{2,32})", RegexOption.IGNORE_CASE), "IDENTITY", "location"),
        Triple(Regex("\\bi live in ([A-Za-z][A-Za-z\\s,]{2,32})", RegexOption.IGNORE_CASE), "IDENTITY", "location"),
        Triple(Regex("\\bi (?:study|am studying) ([^.!?\\n]{3,55})", RegexOption.IGNORE_CASE), "IDENTITY", "education"),
        Triple(Regex("\\bi(?:'m| am) (?:working on|building) ([^.!?\\n]{4,65})", RegexOption.IGNORE_CASE), "PROJECT", "current_project"),
        Triple(Regex("\\bmy goal is ([^.!?\\n]{4,65})", RegexOption.IGNORE_CASE), "PROJECT", "goal"),
        Triple(Regex("\\bi prefer ([^.!?\\n]{4,60})", RegexOption.IGNORE_CASE), "PREFERENCE", "preference"),
        Triple(Regex("\\bmy favorite ([a-z\\s]{2,20} is [^.!?\\n]{2,45})", RegexOption.IGNORE_CASE), "PREFERENCE", "favorite"),
        Triple(Regex("\\bi (?:really like|love) ([^.!?\\n]{4,50})", RegexOption.IGNORE_CASE), "PREFERENCE", "likes"),
        Triple(Regex("\\bi (?:hate|don't like|dislike) ([^.!?\\n]{4,50})", RegexOption.IGNORE_CASE), "PREFERENCE", "dislikes"),
        Triple(Regex("\\bremember that ([^.!?\\n]{6,90})", RegexOption.IGNORE_CASE), "LORE", "explicit_note")
    )

    private fun cleanOccupationPhrase(raw: String, strictRoleCheck: Boolean): String? {
        val trimmed = raw
            .split(Regex("\\b(today|now|right now|lately|recently|because|and|but|so|at|in|for|with|who|that)\\b", RegexOption.IGNORE_CASE))[0]
            .trim()
            .trimEnd('.', ',', ';', '!', '?')
        val words = trimmed.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty() || words.size > 4) return null
        if (words.any { it in nonOccupationLeadWords }) return null
        if (strictRoleCheck) {
            val head = words.last()
            val isRole = head in knownOccupations ||
                (head.length >= 6 && (head.endsWith("eer") || head.endsWith("ist") || head.endsWith("ian") || head.endsWith("developer") || head.endsWith("manager")))
            if (!isRole) return null
        }
        return trimmed
    }

    fun extractCandidates(userText: String): List<FastRuleCandidate> {
        val out = mutableListOf<FastRuleCandidate>()

        // 1. Strict occupation parsing (fixes "I am a bit tired today" false positive!)
        val explicitJob = explicitJobRegex.find(userText)?.groupValues?.get(1)?.let { cleanOccupationPhrase(it, strictRoleCheck = false) }
        val implicitJob = if (explicitJob == null) {
            iamRoleRegex.find(userText)?.groupValues?.get(1)?.let { cleanOccupationPhrase(it, strictRoleCheck = true) }
        } else null
        val job = explicitJob ?: implicitJob
        if (job != null) {
            out.add(FastRuleCandidate("IDENTITY", "occupation", "User works as $job.", 0.88f))
        }

        // 2. General durable personal rules
        for ((regex, category, subject) in generalRules) {
            val value = regex.find(userText)?.groupValues?.get(1)?.trim()?.trimEnd('.', ',', ';') ?: continue
            if (value.length < 2) continue
            val content = when (subject) {
                "user_name" -> "User's name is $value."
                "location" -> "User lives in $value."
                "education" -> "User studies $value."
                "current_project" -> "User is working on $value."
                "goal" -> "User's goal is $value."
                "preference" -> "User prefers $value."
                "favorite" -> "User's favorite $value."
                "likes" -> "User likes $value."
                "dislikes" -> "User dislikes $value."
                else -> "User noted: $value."
            }
            out.add(
                FastRuleCandidate(
                    category = category,
                    subject = subject,
                    content = content,
                    importance = if (category == "IDENTITY" || subject == "explicit_note") 0.90f else 0.74f,
                    isPinned = subject == "user_name"
                )
            )
        }
        return out
    }
}

class MemoryEngine(private val db: AppDatabase) {
    private val dao = db.dao()

    private val archiveCueRegex = Regex(
        "\\b(last week|earlier we|remember when|previously|past conversation|before we talked|archive)\\b",
        RegexOption.IGNORE_CASE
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

    suspend fun extractFastRuleFacts(userText: String, persona: PersonaEntity): Int {
        val candidates = FastMemoryRuleParser.extractCandidates(userText)
        candidates.forEach { c ->
            upsertAtomicFact(
                personaId = if (persona.shareUserMemory) null else persona.id,
                category = c.category,
                subject = c.subject,
                content = c.content,
                importance = c.importance,
                isPinned = c.isPinned,
                source = "RULE_FAST"
            )
        }
        return candidates.size
    }

    suspend fun autoDecideAndConsolidateMemory(
        engine: LlamaEngine,
        model: ModelEntity,
        persona: PersonaEntity,
        session: ChatSessionEntity,
        recentMessages: List<ChatMessageEntity>
    ): AutoMemoryOutcome {
        if (engine.loadedState == null || recentMessages.isEmpty()) {
            return AutoMemoryOutcome(session.rollingSummary, 0)
        }
        val transcript = recentMessages.takeLast(6).joinToString("\n") {
            "${if (it.role == "USER") "User" else persona.name}: ${it.content.take(200)}"
        }
        val instruction = """
            Decide whether the User's messages contain any durable personal fact, preference, goal, project, or relationship worth remembering later.
            Ignore temporary moods (tired, busy), greetings, and small talk.
            If nothing is worth storing long-term, output: STORE|NONE
            Otherwise output 1-3 lines: FACT|CATEGORY|subject_key|short atomic fact under 18 words|importance_1_to_5
            Also output: SUMMARY|<1-2 sentence summary>
            Previous summary: ${session.rollingSummary.ifBlank { "None" }}
            Conversation:
            $transcript
        """.trimIndent()

        val (formattedPrompt, stops) = PromptBudgetAssembler.formatUtilityPrompt(model, instruction)
        val result = engine.generate(
            prompt = formattedPrompt,
            maxTokens = 110,
            temperature = 0.1f,
            topP = 0.85f,
            repeatPenalty = 1.05f,
            stopStrings = stops,
            onToken = {}
        )

        var newSummary = session.rollingSummary
        var savedCount = 0
        val lines = result.text.lines().map { it.trim() }
        val skipStore = lines.any { it.equals("STORE|NONE", ignoreCase = true) }

        lines.forEach { line ->
            if (!skipStore && line.startsWith("FACT|", ignoreCase = true)) {
                val parts = line.split("|")
                if (parts.size >= 4) {
                    val cat = parts[1].trim().uppercase().take(16).ifBlank { "LORE" }
                    val subj = parts[2].trim().lowercase().replace(Regex("[^a-z0-9_]"), "_").take(28).ifBlank { "general" }
                    val content = parts[3].trim().take(140)
                    val impScore = (parts.getOrNull(4)?.trim()?.toFloatOrNull() ?: 3f).coerceIn(1f, 5f)
                    if (content.length >= 8 && impScore >= 3f) {
                        upsertAtomicFact(
                            personaId = if (persona.shareUserMemory) null else persona.id,
                            category = cat, subject = subj, content = content,
                            importance = impScore / 5f, isPinned = false, source = "AUTO_DECIDED"
                        )
                        savedCount++
                    }
                }
            } else if (line.startsWith("SUMMARY|", ignoreCase = true)) {
                val s = line.substringAfter("|").trim().take(400)
                if (s.length >= 12) newSummary = s
            }
        }
        return AutoMemoryOutcome(newSummary, savedCount)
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
        val duplicate = existing.firstOrNull { TrigramHasher.cosineSimilarity(sig, it.trigramSig) >= 0.80f }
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
        if (subject in setOf("user_name", "location", "occupation", "education")) {
            existing.forEach { dao.markSuperseded(it.id, newId) }
        }
        return newId
    }
}
