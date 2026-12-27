package com.personapocket

import com.personapocket.voice.SentenceSplitter
import org.junit.Assert.*
import org.junit.Test

class SentenceSplitterTest {

    @Test
    fun streamsSentencesIncrementallyWithoutSplittingDecimals() {
        val splitter = SentenceSplitter()
        assertTrue(splitter.append("Running at 1.5 ").isEmpty())
        val s1 = splitter.append("gigahertz on your phone. Next ")
        assertEquals(listOf("Running at 1.5 gigahertz on your phone."), s1)
        val s2 = splitter.append("sentence is **ready**! ")
        assertEquals(listOf("Next sentence is ready!"), s2)
        assertEquals("Final bit", splitter.append("Final bit").ifEmpty { listOfNotNull(splitter.flush()) }.first())
    }
}
