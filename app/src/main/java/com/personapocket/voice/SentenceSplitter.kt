package com.personapocket.voice

class SentenceSplitter {
    private val buffer = StringBuilder()

    fun append(chunk: String): List<String> {
        buffer.append(chunk)
        val ready = mutableListOf<String>()
        while (true) {
            val splitIdx = findSentenceBoundary(buffer)
            if (splitIdx < 0) break
            val raw = buffer.substring(0, splitIdx + 1)
            buffer.delete(0, splitIdx + 1)
            val cleaned = cleanForSpeech(raw)
            if (cleaned.isNotEmpty()) ready.add(cleaned)
        }
        return ready
    }

    fun flush(): String? {
        val cleaned = cleanForSpeech(buffer.toString())
        buffer.clear()
        return cleaned.ifEmpty { null }
    }

    fun reset() { buffer.clear() }

    private fun findSentenceBoundary(sb: StringBuilder): Int {
        for (i in 0 until sb.length) {
            val c = sb[i]
            val isEndPunct = (c == '.' || c == '!' || c == '?' || c == '۔' || c == '\n')
            if (!isEndPunct) continue
            // Avoid splitting decimal numbers like "1.5" or abbreviations mid-word
            if (c == '.' && i > 0 && i + 1 < sb.length && sb[i - 1].isDigit() && sb[i + 1].isDigit()) continue
            if (i >= 14 || c == '\n') {
                val atEndOrSpace = (i == sb.length - 1 || sb[i + 1].isWhitespace())
                if (atEndOrSpace) return i
            }
        }
        return -1
    }

    companion object {
        fun cleanForSpeech(text: String): String = text
            .replace(Regex("```[\\s\\S]*?```"), " ")
            .replace(Regex("[*_`#~]+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
