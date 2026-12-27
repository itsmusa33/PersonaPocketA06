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
        val maxOutputTokens = when {
            nCtx <= 1024 -> 180
            nCtx <= 1536 -> 224
            nCtx <= 2048 -> 256
            else -> 352
        }
        val tier2Cap = when {
            nCtx <= 1024 -> 110
            nCtx <= 1536 -> 160
            nCtx <= 2048 -> 200
            else -> 300
        }
        val tier3Cap = if (nCtx <= 1536) 110 else 160
        val summaryCap = if (nCtx <= 1536) 100 else 140

        val tier0 = buildString {
            appendLine(persona.tier0IdentityAnchor.trim())
            appendLine(persona.constitutionalRules.trim())
            append(LmsStateEngine.formatBfiExpandedCue(persona))
        }

        val tier1A = "[State: mood=${lms.currentMoodLabel}, meaning=${"%.1f".format(lms.mMeaning)}/10, strain=${"%.1f".format(lms.mStrain)}/10]"

        val tier2Block = StringBuilder()
        var t2Tokens = 0
        for (fact in tier2Facts) {
            val line = "- ${fact.content.trim()}\n"
            val cost = engine.countTokens(line)
            if (t2Tokens + cost > tier2Cap) break
            tier2Block.append(line)
            t2Tokens += cost
        }

        val tier3Block = StringBuilder()
        var t3Tokens = 0
        for ((title, summary) in tier3Snippets) {
            val line = "- [$title]: ${summary.trim()}\n"
            val cost = engine.countTokens(line)
            if (t3Tokens + cost > tier3Cap) break
            tier3Block.append(line)
            t3Tokens += cost
        }

        val systemBlock = buildString {
            append(tier0)
            append("\n\n").append(tier1A)
            if (tier2Block.isNotEmpty()) {
                append("\n\nRemembered facts:\n").append(tier2Block.toString().trimEnd())
            }
            if (tier3Block.isNotEmpty()) {
                append("\n\nArchive recall:\n").append(tier3Block.toString().trimEnd())
            }
            if (session.rollingSummary.isNotBlank()) {
                append("\n\nEarlier summary: ").append(session.rollingSummary.take(summaryCap * 4))
            }
            if (pcrCorrectionNote != null) {
                append("\n\n[Correction]: ").append(pcrCorrectionNote)
            }
        }

        val hardPromptBudget = (nCtx - maxOutputTokens - 48).coerceAtLeast(256)
        val baseCost = engine.countTokens(systemBlock) + engine.countTokens(currentUserMessage) + 36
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
            systemText = systemBlock,
            history = keptHistory.toList(),
            userText = currentUserMessage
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
            systemText = "You are a concise, literal structured data extractor. Follow the output format strictly.",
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
