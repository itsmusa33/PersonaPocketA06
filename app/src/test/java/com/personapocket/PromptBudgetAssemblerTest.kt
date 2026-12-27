package com.personapocket

import com.personapocket.data.db.*
import com.personapocket.engine.TokenCounter
import com.personapocket.persona.PromptBudgetAssembler
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.ceil

class PromptBudgetAssemblerTest {

    private val fakeCounter = object : TokenCounter {
        override suspend fun countTokens(text: String): Int = ceil(text.length / 4.0).toInt()
    }

    private val persona = PersonaEntity(
        id = "p1", name = "Amina", tagline = "Mentor",
        tier0IdentityAnchor = "You are Amina, an embedded engineer.",
        constitutionalRules = "Stay in character without AI disclaimers.",
        createdAt = 0L, updatedAt = 0L
    )
    private val lms = PersonaLmsStateEntity(personaId = "p1", lastUpdatedAt = 0L)
    private val session = ChatSessionEntity("s1", "p1", "Test", "", 0, false, 0L, 0L)

    @Test
    fun budgetAssembler_respects1024EcoCeilingAndAlternatesUserFirst() = runTest {
        val model = ModelEntity("m1", "gemma3-1b", "/tmp/m.gguf", 700_000_000L, "Q4_0", 1.0f, "gemma3", "GEMMA3", false, false, 1536, 0L)
        val history = listOf(
            ChatMessageEntity(1, "s1", "p1", "ASSISTANT", "Orphaned assistant start ".repeat(20), 100, false, 1L),
            ChatMessageEntity(2, "s1", "p1", "USER", "First user question", 10, false, 2L),
            ChatMessageEntity(3, "s1", "p1", "ASSISTANT", "First assistant reply", 10, false, 3L)
        )
        val assembled = PromptBudgetAssembler.build(
            engine = fakeCounter, model = model, persona = persona, lms = lms,
            session = session, recentMessagesAsc = history,
            tier2Facts = emptyList(), tier3Snippets = emptyList(),
            currentUserMessage = "How much RAM is safe?", nCtx = 1024
        )
        assertTrue(assembled.estimatedPromptTokens + assembled.reservedOutputTokens <= 1024)
        assertTrue(assembled.formattedPrompt.startsWith("<start_of_turn>user\n"))
        assertFalse(assembled.formattedPrompt.contains("Orphaned assistant start"))
        assertTrue(assembled.stopStrings.contains("<end_of_turn>"))
    }

    @Test
    fun qwen35Template_disablesThinkingTokensForSpeed() {
        val q35 = ModelEntity("m2", "qwen3.5-0.8b", "/tmp/q.gguf", 600_000_000L, "Q4_K_M", 0.8f, "qwen35", "CHATML", true, false, 1536, 0L)
        val (prompt, stops) = PromptBudgetAssembler.formatUtilityPrompt(q35, "Extract facts.")
        assertTrue(prompt.endsWith("<think>\n\n</think>\n"))
        assertTrue(stops.contains("<|im_end|>"))
    }
}
