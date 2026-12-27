package com.personapocket.persona

import com.personapocket.data.db.*
import com.personapocket.engine.TokenCounter

data class AssembledPrompt(
    val formattedPrompt: String,
    val stopStrings: Array<String>,
    val estimatedPromptTokens: Int,
    val reservedOutputTokens: Int
)

object PromptBudgetAssembler {

    suspend fun build(
        engine: TokenCounter,
        model: ModelEntity,
        persona: PersonaEntity,
        lms: PersonaLmsStateEntity,
        session: ChatSessionEntity,
        recentMessagesAsc: List<ChatMessageEntity>,
        tier2Facts: List<MemoryFactEntity>,
        tier3Snippets: List<Pair<String, String>>,
        currentUserMessage: String,
        nCtx: Int,
        pcrCorrectionNote: String? = null
    ): AssembledPrompt {
        // Snappy output budgets for fast answers on Helio G85
        val maxOutputTokens = when {
            nCtx <= 1024 -> 140
            nCtx <= 1536 -> 160
            else -> 200
        }
        val tier2Cap = if (nCtx <= 1024) 90 else 140
        val tier3Cap = 100

        // FROZEN System Prompt (100% identical across turns -> full llama.cpp KV-cache reuse!)
        val frozenSystem = buildString {
            appendLine(persona.tier0IdentityAnchor.trim())
            appendLine(persona.constitutionalRules.trim())
            appendLine("Reply naturally and concisely in 2-4 sentences unless asked for detail.")
            append(LmsStateEngine.formatBfiExpandedCue(persona))
        }

        // Dynamic context (L/M/S state + Tier 2 facts) attached to the CURRENT turn ONLY
        // so previous turns stay 100% cached in KV memory!
        val dynamicNotes = buildString {
            append("[Mood: ${lms.currentMoodLabel}]")
            if (tier2Facts.isNotEmpty()) {
                var used = 0
                val factsStr = StringBuilder()
                for (f in tier2Facts) {
                    val item = " ${f.content.trim()}"
                    val c = engine.countTokens(item)
                    if (used + c > tier2Cap) break
                    factsStr.append(item)
                    used += c
                }
                if (factsStr.isNotEmpty()) append(" [Memory:${factsStr}]")
            }
            if (tier3Snippets.isNotEmpty()) {
                var used = 0
                for ((title, summary) in tier3Snippets) {
                    val item = " [$title: ${summary.take(160)}]"
                    val c = engine.countTokens(item)
                    if (used + c > tier3Cap) break
                    append(item)
                    used += c
                }
            }
            if (session.rollingSummary.isNotBlank()) {
                append(" [Earlier: ${session.rollingSummary.take(220)}]")
            }
            if (pcrCorrectionNote != null) {
                append(" [Rule: $pcrCorrectionNote]")
            }
        }

        val enrichedUserMsg = "$dynamicNotes\n$currentUserMessage"

        val hardPromptBudget = (nCtx - maxOutputTokens - 48).coerceAtLeast(256)
        val baseCost = engine.countTokens(frozenSystem) + engine.countTokens(enrichedUserMsg) + 36
        var remainingForHistory = (hardPromptBudget - baseCost).coerceAtLeast(0)

        val keptHistory = ArrayDeque<ChatMessageEntity>()
        for (msg in recentMessagesAsc.asReversed()) {
            val cost = engine.countTokens(msg.content) + 10
            if (cost > remainingForHistory) break
            keptHistory.addFirst(msg)
            remainingForHistory -= cost
        }
        while (keptHistory.isNotEmpty() && keptHistory.first().role != "USER") {
            keptHistory.removeFirst()
        }

        val (formatted, stops) = formatForTemplate(
            family = model.chatTemplateFamily,
            disableThinking = model.disableThinking && model.architecture.contains("qwen3", ignoreCase = true),
            systemText = frozenSystem,
            history = keptHistory.toList(),
            userText = enrichedUserMsg
        )
        return AssembledPrompt(
            formattedPrompt = formatted,
            stopStrings = stops,
            estimatedPromptTokens = engine.countTokens(formatted),
            reservedOutputTokens = maxOutputTokens
        )
    }

    fun formatUtilityPrompt(model: ModelEntity, instruction: String): Pair<String, Array<String>> =
        formatForTemplate(
            family = model.chatTemplateFamily,
            disableThinking = model.disableThinking && model.architecture.contains("qwen3", ignoreCase = true),
            systemText = "Extract facts strictly in the requested format.",
            history = emptyList(),
            userText = instruction
        )

    private fun formatForTemplate(
        family: String,
        disableThinking: Boolean,
        systemText: String,
        history: List<ChatMessageEntity>,
        userText: String
    ): Pair<String, Array<String>> {
        return when (family.uppercase()) {
            "LLAMA3" -> {
                val sb = StringBuilder()
                sb.append("<|start_header_id|>system<|end_header_id|>\n\n").append(systemText).append("<|eot_id|>")
                history.forEach { m ->
                    val role = if (m.role == "USER") "user" else "assistant"
                    sb.append("<|start_header_id|>").append(role).append("<|end_header_id|>\n\n")
                        .append(m.content).append("<|eot_id|>")
                }
                sb.append("<|start_header_id|>user<|end_header_id|>\n\n").append(userText).append("<|eot_id|>")
                sb.append("<|start_header_id|>assistant<|end_header_id|>\n\n")
                sb.toString() to arrayOf("<|eot_id|>", "<|end_of_text|>")
            }
            "GEMMA3" -> {
                val sb = StringBuilder()
                var firstUser = true
                if (history.isEmpty()) {
                    sb.append("<start_of_turn>user\n").append(systemText).append("\n\n").append(userText).append("<end_of_turn>\n")
                } else {
                    history.forEach { m ->
                        val role = if (m.role == "USER") "user" else "model"
                        sb.append("<start_of_turn>").append(role).append("\n")
                        if (role == "user" && firstUser) {
                            sb.append(systemText).append("\n\n")
                            firstUser = false
                        }
                        sb.append(m.content).append("<end_of_turn>\n")
                    }
                    sb.append("<start_of_turn>user\n").append(userText).append("<end_of_turn>\n")
                }
                sb.append("<start_of_turn>model\n")
                sb.toString() to arrayOf("<end_of_turn>", "<eos>")
            }
            else -> {
                val sb = StringBuilder()
                sb.append("<|im_start|>system\n").append(systemText).append("<|im_end|>\n")
                history.forEach { m ->
                    val role = if (m.role == "USER") "user" else "assistant"
                    sb.append("<|im_start|>").append(role).append("\n").append(m.content).append("<|im_end|>\n")
                }
                sb.append("<|im_start|>user\n").append(userText).append("<|im_end|>\n")
                sb.append("<|im_start|>assistant\n")
                if (disableThinking) sb.append("<think>\n\n</think>\n")
                sb.toString() to arrayOf("<|im_end|>", "<|endoftext|>")
            }
        }
    }
}
