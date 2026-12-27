package com.personapocket.persona

import com.personapocket.data.db.PersonaEntity
import com.personapocket.data.db.PersonaLmsStateEntity
import kotlin.math.exp

object LmsStateEngine {
    private val positiveCues = listOf("thanks", "thank you", "great", "helpful", "love", "excited", "worked", "awesome", "appreciate")
    private val meaningCues = listOf("goal", "building", "project", "dream", "future", "purpose", "meaning", "learn", "family", "proud")
    private val strainCues = listOf("wrong", "stupid", "annoying", "frustrated", "hate", "angry", "useless", "tired", "stressed", "failed")
    private val crisisRegex = Regex(
        "\\b(kill myself|suicide|end my life|want to die|hurt myself|self[- ]harm)\\b",
        RegexOption.IGNORE_CASE
    )

    fun isCrisisDistress(userText: String): Boolean = crisisRegex.containsMatchIn(userText)

    fun crisisSafeResponse(): String =
        "I want to pause our usual conversation because what you shared matters deeply. You don't have to carry this alone—please reach out right now to someone you trust or a crisis counselor (in Pakistan, Umang Helpline: 0311-7786264; internationally, findahelpline.com). I'm here to talk calmly with you, and reaching out for real human support right now is the strongest step."

    fun applyIdleDecay(state: PersonaLmsStateEntity, now: Long): PersonaLmsStateEntity {
        val elapsedHours = ((now - state.lastUpdatedAt).coerceAtLeast(0L) / 3_600_000.0)
        if (elapsedHours < 0.25) return state
        val sDecay = exp(-elapsedHours / 6.0).toFloat()
        val mDecay = exp(-elapsedHours / 48.0).toFloat()
        return state.copy(
            sValence = state.baselineValence + (state.sValence - state.baselineValence) * sDecay,
            sArousal = state.baselineArousal + (state.sArousal - state.baselineArousal) * sDecay,
            mStrain = 2.0f + (state.mStrain - 2.0f) * mDecay
        )
    }

    fun updateAfterTurn(state: PersonaLmsStateEntity, userText: String, now: Long): PersonaLmsStateEntity {
        val decayed = applyIdleDecay(state, now)
        val lower = userText.lowercase()
        var dValence = 0f
        var dArousal = 0f
        var dMeaning = 0f
        var dStrain = -0.15f

        if (positiveCues.any { it in lower }) { dValence += 0.6f; dMeaning += 0.25f; dStrain -= 0.25f }
        if (meaningCues.any { it in lower } || userText.length > 140) { dMeaning += 0.45f; dArousal += 0.2f }
        if (strainCues.any { it in lower }) { dValence -= 0.7f; dArousal += 0.65f; dStrain += 0.85f }
        if (userText.contains('!')) dArousal += 0.25f

        val nextMMeaning = (decayed.mMeaning + dMeaning).coerceIn(0f, 10f)
        val nextMStrain = (decayed.mStrain + dStrain).coerceIn(0f, 10f)
        val nextSValence = (decayed.sValence + dValence).coerceIn(0f, 10f)
        val nextSArousal = (decayed.sArousal + dArousal).coerceIn(0f, 10f)

        val mood = when {
            nextMStrain >= 7.0f -> "guarded & tense"
            nextSValence >= 7.0f && nextSArousal >= 5.5f -> "energized & warm"
            nextSValence >= 6.5f -> "warm & engaged"
            nextSValence <= 3.5f -> "quiet & serious"
            nextMMeaning >= 7.0f -> "deeply focused"
            else -> "steady & attentive"
        }

        return decayed.copy(
            mMeaning = nextMMeaning,
            mStrain = nextMStrain,
            sValence = nextSValence,
            sArousal = nextSArousal,
            currentMoodLabel = mood,
            turnCounter = decayed.turnCounter + 1,
            lastUpdatedAt = now
        )
    }

    fun detectBoilerplateDrift(output: String, persona: PersonaEntity): String? {
        val lower = output.lowercase()
        val forbidden = persona.forbiddenPhrasesCsv.split(',').map { it.trim().lowercase() }.filter { it.isNotBlank() }
        return forbidden.firstOrNull { it in lower }
    }

    fun formatBfiExpandedCue(p: PersonaEntity): String {
        fun band(v: Int, low: String, mid: String, high: String) = when {
            v < 35 -> low
            v <= 68 -> mid
            else -> high
        }
        return "Traits (0-100): " +
            "O=${p.bfiOpenness}(${band(p.bfiOpenness, "concrete", "curious-pragmatic", "imaginative")}), " +
            "C=${p.bfiConscientiousness}(${band(p.bfiConscientiousness, "spontaneous", "organized", "methodical")}), " +
            "E=${p.bfiExtraversion}(${band(p.bfiExtraversion, "reserved", "measured", "expressive")}), " +
            "A=${p.bfiAgreeableness}(${band(p.bfiAgreeableness, "blunt-candid", "balanced-warm", "empathetic")}), " +
            "N=${p.bfiNeuroticism}(${band(p.bfiNeuroticism, "unflappable", "grounded", "sensitive")})."
    }
}
