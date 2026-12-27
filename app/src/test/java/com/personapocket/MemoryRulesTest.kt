package com.personapocket

import com.personapocket.memory.FastMemoryRuleParser
import org.junit.Assert.*
import org.junit.Test

class MemoryRulesTest {

    @Test
    fun temporaryMoodOrState_neverSavedAsOccupation() {
        val falseCases = listOf(
            "I am a bit tired today",
            "I'm a little stressed right now",
            "I am a bit busy today with stuff",
            "I am a huge fan of cricket",
            "I am a messy person honestly"
        )
        falseCases.forEach { text ->
            val occ = FastMemoryRuleParser.extractCandidates(text).filter { it.subject == "occupation" }
            assertTrue("Should NOT save occupation for: $text", occ.isEmpty())
        }
    }

    @Test
    fun realOccupations_areStillDetectedCleanly() {
        val c1 = FastMemoryRuleParser.extractCandidates("I am a software engineer at a startup")
        assertTrue(c1.any { it.subject == "occupation" && it.content.contains("software engineer", true) })

        val c2 = FastMemoryRuleParser.extractCandidates("I work as a graphic designer")
        assertTrue(c2.any { it.subject == "occupation" && it.content.contains("graphic designer", true) })

        val c3 = FastMemoryRuleParser.extractCandidates("I am a medical student in Lahore")
        assertTrue(c3.any { it.subject == "occupation" && it.content.contains("medical student", true) })
    }
}
