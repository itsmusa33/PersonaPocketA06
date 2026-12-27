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
    fun budgetAssembler_replaysExactPromptTextForKvCacheReuse() = runTest {
        val model = ModelEntity("m1", "qwen3.5-0.8b", "/tmp/m.gguf", 530_000_000L, "Q4_K_M", 0.8f, "qwen35", "CHATML", true, false, 1536, 0L)
        val turn1 = PromptBudgetAssembler.build(
            engine = fakeCounter, model = model, persona = persona, lms = lms,
            session = session, recentMessagesAsc = emptyList(),
            tier2Facts = emptyList(), tier3Snippets = emptyList(),
            currentUserMessage = "Hi Amina", nCtx = 1536
        )
        val savedHistory = listOf(
            ChatMessageEntity(1, "s1", "p1", "USER", "Hi Amina", 5, false, 1L, promptText = turn1.renderedUserMessage),
            ChatMessageEntity(2, "s1", "p1", "ASSISTANT", "Hey there! How is your phone?", 8, false, 2L)
        )
        val turn2 = PromptBudgetAssembler.build(
            engine = fakeCounter, model = model, persona = persona, lms = lms,
            session = session, recentMessagesAsc = savedHistory,
            tier2Facts = emptyList(), tier3Snippets = emptyList(),
            currentUserMessage = "Running great!", nCtx = 1536
        )
        // Turn 2's prompt MUST start with the exact prefix of Turn 1 (up to assistant reply) for KV-cache hit!
        val turn1Prefix = turn1.formattedPrompt.substringBefore("<|im_start|>assistant\n")
        assertTrue(turn2.formattedPrompt.startsWith(turn1Prefix))
    }

    @Test
    fun voiceMode_capsOutputAt80TokensAndUsesShortSpokenCue() = runTest {
        val model = ModelEntity("m2", "qwen2.5-0.5b", "/tmp/q.gguf", 400_000_000L, "Q4_K_M", 0.5f, "qwen2", "CHATML", false, false, 1536, 0L)
        val assembled = PromptBudgetAssembler.build(
            engine = fakeCounter, model = model, persona = persona, lms = lms,
            session = session, recentMessagesAsc = emptyList(),
            tier2Facts = emptyList(), tier3Snippets = emptyList(),
            currentUserMessage = "What is the plan today?", nCtx = 1536, isVoiceMode = true
        )
        assertEquals(80, assembled.reservedOutputTokens)
        assertTrue(assembled.formattedPrompt.contains("1-2 short natural spoken sentences"))
    }
}
