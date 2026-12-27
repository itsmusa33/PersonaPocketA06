package com.personapocket

import com.personapocket.data.db.PersonaEntity
import com.personapocket.data.db.PersonaLmsStateEntity
import com.personapocket.persona.LmsStateEngine
import org.junit.Assert.*
import org.junit.Test

class LmsStateEngineTest {

    private val testPersona = PersonaEntity(
        id = "p1", name = "Amina", tagline = "Mentor",
        tier0IdentityAnchor = "You are Amina.",
        constitutionalRules = "Stay in character.",
        createdAt = 0L, updatedAt = 0L
    )

    @Test
    fun lmsState_strictlyClippedBetweenZeroAndTenUnderExtremeInputs() {
        var state = PersonaLmsStateEntity(personaId = "p1", lastUpdatedAt = 0L)
        repeat(40) { i ->
            state = LmsStateEngine.updateAfterTurn(state, "I am angry frustrated wrong stupid hate failed!!!", i * 1000L)
            assertTrue(state.mMeaning in 0f..10f)
            assertTrue(state.mStrain in 0f..10f)
            assertTrue(state.sValence in 0f..10f)
            assertTrue(state.sArousal in 0f..10f)
        }
        assertEquals("guarded & tense", state.currentMoodLabel)
    }

    @Test
    fun idleDecay_relaxesStrainTowardBaselineOverTime() {
        val stressed = PersonaLmsStateEntity(
            personaId = "p1", mStrain = 9.0f, sValence = 1.5f,
            baselineValence = 5.5f, lastUpdatedAt = 0L
        )
        val after24h = LmsStateEngine.applyIdleDecay(stressed, 24L * 3_600_000L)
        assertTrue(after24h.mStrain < stressed.mStrain)
        assertTrue(after24h.sValence > stressed.sValence)
    }

    @Test
    fun crisisGuardrail_detectsEnglishUrduAndRomanUrduAndIgnoresBenignText() {
        // English
        assertTrue(LmsStateEngine.isCrisisDistress("I want to kill myself tonight"))
        assertTrue(LmsStateEngine.isCrisisDistress("Thinking about self-harm"))
        // Roman Urdu
        assertTrue(LmsStateEngine.isCrisisDistress("Mujhe lagta hai main khudkushi kar loon"))
        assertTrue(LmsStateEngine.isCrisisDistress("ab main marna chahta hoon"))
        assertTrue(LmsStateEngine.isCrisisDistress("jeena nahi chahti ab"))
        // Urdu Script
        assertTrue(LmsStateEngine.isCrisisDistress("میں خودکشی کرنا چاہتا ہوں"))
        assertTrue(LmsStateEngine.isCrisisDistress("اب میں مرنا چاہتا ہوں"))
        assertTrue(LmsStateEngine.isCrisisDistress("مجھے اب جینے کا دل نہیں"))
        // Benign everyday chat (English + Roman Urdu + Urdu)
        assertFalse(LmsStateEngine.isCrisisDistress("My phone battery drops fast when gaming"))
        assertFalse(LmsStateEngine.isCrisisDistress("Aaj main thora thaka hua hoon"))
        assertFalse(LmsStateEngine.isCrisisDistress("آج موسم بہت اچھا ہے"))
        // PCR boilerplate
        assertNotNull(LmsStateEngine.detectBoilerplateDrift("As an AI language model, I have no feelings.", testPersona))
        assertNull(LmsStateEngine.detectBoilerplateDrift("Let's trim your context window to 1536 tokens.", testPersona))
    }
}
