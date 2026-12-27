package com.personapocket

import com.personapocket.data.*
import com.personapocket.data.db.*
import org.junit.Assert.*
import org.junit.Test

class BackupSerializerTest {

    @Test
    fun exportAndImport_roundTripsPersonasSessionsMessagesFactsAndSettings() {
        val now = 1_700_000_000_000L
        val original = BackupPayload(
            personas = listOf(PersonaEntity("p1", "Amina", "Mentor", "🛠️", "Anchor", "Rules", createdAt = now, updatedAt = now)),
            lmsStates = listOf(PersonaLmsStateEntity("p1", 6.5f, 1.5f, 7.0f, 4.5f, currentMoodLabel = "warm", lastUpdatedAt = now)),
            sessions = listOf(ChatSessionEntity("s1", "p1", "My Chat", "Discussed A06", 1, false, now, now)),
            messages = listOf(ChatMessageEntity(1, "s1", "p1", "USER", "Hello", 2, false, now, "[Mood: warm]\nHello")),
            facts = listOf(MemoryFactEntity(1, null, "IDENTITY", "user_name", "User is Musa", "musa", byteArrayOf(1, 2, 3, 4), isPinned = true, createdAt = now, lastAccessedAt = now)),
            settings = AppSettings(threads = 3, ctx = 1536, ultraLowKv = false, themeMode = ThemeMode.DARK, lastPersonaId = "p1")
        )

        val json = BackupManager.serialize(original)
        val restored = BackupManager.deserialize(json).getOrThrow()

        assertEquals(1, restored.personas.size)
        assertEquals("Amina", restored.personas[0].name)
        assertEquals(1, restored.sessions.size)
        assertEquals("My Chat", restored.sessions[0].title)
        assertEquals(1, restored.messages.size)
        assertEquals("[Mood: warm]\nHello", restored.messages[0].promptText)
        assertEquals(1, restored.facts.size)
        assertTrue(restored.facts[0].isPinned)
        assertEquals(ThemeMode.DARK, restored.settings?.themeMode)
        assertEquals(3, restored.settings?.threads)
    }
}
