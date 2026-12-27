package com.personapocket.memory

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

object TrigramHasher {
    private const val MAX_HASHES = 32
    private val STOP_WORDS = setOf(
        "the", "and", "for", "that", "this", "with", "from", "have", "what", "when",
        "where", "about", "your", "just", "like", "into", "been", "were", "will", "would",
        "could", "should", "there", "their", "they", "them", "then", "than", "also", "very"
    )

    fun extractEntities(text: String): List<String> = text.lowercase()
        .replace(Regex("[^a-z0-9\\s]"), " ")
        .split(Regex("\\s+"))
        .filter { it.length >= 3 && it !in STOP_WORDS }
        .distinct()
        .take(12)

    fun computeSignature(text: String): ByteArray {
        val norm = " " + text.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim() + " "
        val counts = HashMap<Int, Int>()
        for (i in 0..(norm.length - 3)) {
            val h = fnv1a32(norm, i, 3)
            counts[h] = (counts[h] ?: 0) + 1
        }
        val topHashes = counts.entries
            .sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })
            .take(MAX_HASHES)
            .map { it.key }
            .sorted()

        val buf = ByteBuffer.allocate(topHashes.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        topHashes.forEach { buf.putInt(it) }
        return buf.array()
    }

    fun cosineSimilarity(sigA: ByteArray, sigB: ByteArray): Float {
        if (sigA.isEmpty() || sigB.isEmpty()) return 0f
        val a = unpack(sigA)
        val b = unpack(sigB)
        var i = 0; var j = 0; var inter = 0
        while (i < a.size && j < b.size) {
            when {
                a[i] == b[j] -> { inter++; i++; j++ }
                a[i] < b[j] -> i++
                else -> j++
            }
        }
        return inter / (sqrt((a.size * b.size).toDouble()).toFloat() + 1e-6f)
    }

    fun entityJaccard(entA: List<String>, entBCsv: String): Float {
        if (entA.isEmpty() || entBCsv.isBlank()) return 0f
        val setA = entA.toSet()
        val setB = entBCsv.split(',').filter { it.isNotBlank() }.toSet()
        val inter = setA.intersect(setB).size
        val union = setA.union(setB).size
        return if (union == 0) 0f else inter.toFloat() / union.toFloat()
    }

    fun buildSafeFtsQuery(query: String): String {
        val tokens = extractEntities(query).take(8)
        if (tokens.isEmpty()) return ""
        // Standard FTS4 prefix query syntax (tokens are strictly [a-z0-9]+)
        return tokens.joinToString(" OR ") { "$it*" }
    }

    private fun unpack(bytes: ByteArray): IntArray {
        val n = bytes.size / 4
        val out = IntArray(n)
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) out[i] = buf.int
        return out
    }

    private fun fnv1a32(s: String, start: Int, len: Int): Int {
        var hash = 0x811c9dc5.toInt()
        for (i in start until start + len) {
            hash = hash xor s[i].code
            hash *= 0x01000193
        }
        return hash
    }
}
