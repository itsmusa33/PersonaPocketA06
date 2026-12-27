package com.personapocket

import com.personapocket.data.db.MemoryFactEntity
import com.personapocket.memory.TrigramHasher
import org.junit.Assert.*
import org.junit.Test

class TrigramHasherTest {

    @Test
    fun trigramSimilarity_matchesExactAndTypoVariants() {
        val sigA = TrigramHasher.computeSignature("Samsung Galaxy A06 offline phone")
        val sigSame = TrigramHasher.computeSignature("Samsung Galaxy A06 offline phone")
        val sigTypo = TrigramHasher.computeSignature("Samsng Galxy A06 ofline phone")
        val sigUnrelated = TrigramHasher.computeSignature("chocolate cake baking recipe")

        assertTrue(TrigramHasher.cosineSimilarity(sigA, sigSame) > 0.99f)
        assertTrue(TrigramHasher.cosineSimilarity(sigA, sigTypo) > 0.45f)
        assertTrue(TrigramHasher.cosineSimilarity(sigA, sigUnrelated) < 0.20f)
    }

    @Test
    fun safeFtsQuery_sanitizesDangerousPunctuation() {
        val q = TrigramHasher.buildSafeFtsQuery("What's my \"coffee\" preference? (dark-roast) *OR* DROP;")
        assertFalse(q.contains(";"))
        assertFalse(q.contains("("))
        assertTrue(q.contains("\"coffee\"*"))
        assertTrue(q.contains("\"roast\"*"))
    }

    @Test
    fun memoryFactEntity_usesContentEqualityForByteArray() {
        val now = 1000L
        val a = MemoryFactEntity(1, null, "IDENTITY", "name", "User is Musa", "musa", byteArrayOf(1, 2, 3, 4), createdAt = now, lastAccessedAt = now)
        val b = MemoryFactEntity(1, null, "IDENTITY", "name", "User is Musa", "musa", byteArrayOf(1, 2, 3, 4), createdAt = now, lastAccessedAt = now)
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
    }
}
