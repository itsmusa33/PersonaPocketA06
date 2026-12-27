package com.personapocket.persona

import com.personapocket.data.db.*
import com.personapocket.engine.TokenCounter

data class AssembledPrompt(
    val formattedPrompt: String,
    val renderedUserMessage: String,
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
        isVoiceMode: Boolean = false,
        pcrCorrectionNote: String? = null
    ): AssembledPrompt {
        val maxOutputTokens = when {
            isVoiceMode -> 80 // Phase 4.5: Voice mode strict <= 80 tokens
            nCtx <= 1024 -> 140
            nCtx <= 1536 -> 160
            else -> 200
        }
        val tier2Cap = if (nCtx <= 1024) 90 else 140
        val tier3Cap = 100

        // FROZEN System Prompt (never mutates across turns -> 100% KV-cache prefix stability)
        val frozenSystem = buildString {
            appendLine(persona.tier0IdentityAnchor.trim())
            appendLine(persona.constitutionalRules.trim())
            appendLine("Reply naturally and concisely in 2-4 sentences unless asked for detail.")
            append(LmsStateEngine.formatBfiExpandedCue(persona))
        }

        // Phase 3.2: Avoid repeating facts already embedded in prior promptText turns in this window
        val alreadyInjected = recentMessagesAsc.mapNotNull { it.promptText }.joinToString("\n")
        val freshFacts = tier2Facts.filter { f -> !alreadyInjected.contains(f.content.trim(), ignoreCase = true) }

        val dynamicNotes = buildString {
            append("[Mood: ${lms.currentMoodLabel}]")
            if (isVoiceMode) {
                append(" [Voice: reply in 1-2 short natural spoken sentences, plain text only, no lists or markdown.]")
            }
            if (freshFacts.isNotEmpty()) {
                var used = 0
                val factsStr = StringBuilder()
                for (f in freshFacts) {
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
            if (session.rollingSummary.isNotBlank() && !alreadyInjected.contains(session.rollingSummary.take(40))) {
                append(" [Earlier: ${session.rollingSummary.take(220)}]")
            }
            if (pcrCorrectionNote != null) {
                append(" [Rule: $pcrCorrectionNote]")
            }
        }

        val renderedUserMsg = "$dynamicNotes\n$currentUserMessage"

        val hardPromptBudget = (nCtx - maxOutputTokens - 48).coerceAtLeast(256)
        val baseCost = engine.countTokens(frozenSystem) + engine.countTokens(renderedUserMsg) + 36
        var remainingForHistory = (hardPromptBudget - baseCost).coerceAtLeast(0)

        val keptHistory = ArrayDeque<ChatMessageEntity>()
        for (msg in recentMessagesAsc.asReversed()) {
            // Replay exact promptText for past USER turns so KV-cache prefix matches 100% byte-for-byte!
            val effectiveText = if (msg.role == "USER") (msg.promptText ?: msg.content) else msg.content
            val cost = engine.countTokens(effectiveText) + 10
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
            userText = renderedUserMsg
        )
        return AssembledPrompt(
            formattedPrompt = formatted,
            renderedUserMessage = renderedUserMsg,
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
                    val txt = if (m.role == "USER") (m.promptText ?: m.content) else m.content
                    sb.append("<|start_header_id|>").append(role).append("<|end_header_id|>\n\n")
                        .append(txt).append("<|eot_id|>")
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
                        val txt = if (m.role == "USER") (m.promptText ?: m.content) else m.content
                        sb.append("<start_of_turn>").append(role).append("\n")
                        if (role == "user" && firstUser) {
                            sb.append(systemText).append("\n\n")
                            firstUser = false
                        }
                        sb.append(txt).append("<end_of_turn>\n")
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
                    val txt = if (m.role == "USER") (m.promptText ?: m.content) else m.content
                    sb.append("<|im_start|>").append(role).append("\n").append(txt).append("<|im_end|>\n")
                }
                sb.append("<|im_start|>user\n").append(userText).append("<|im_end|>\n")
                sb.append("<|im_start|>assistant\n")
                if (disableThinking) sb.append("<think>\n\n</think>\n")
                sb.toString() to arrayOf("<|im_end|>", "<|endoftext|>")
            }
        }
    }
}
