package com.abdelrahmanashraf.horizonplan.data.voice

import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceCategory
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceLearning
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceMemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceMemoryTest {

    @Test
    fun `corrected words and saved titles are learned and survive storage`() {
        val learned = VoiceLearning.learn(VoiceMemory(), "Zakat report", "ZATCA report", VoiceCategory.CODE, 120)
        assertEquals("ZATCA", learned.wordFixes["zakat"])
        assertEquals(VoiceMemory.TitleHint(VoiceCategory.CODE, 120), learned.titleHints["zatca report"])
        val back = VoiceMemoryCodec.decode(VoiceMemoryCodec.encode(learned))
        assertEquals(learned.wordFixes, back.wordFixes)
        assertEquals(learned.titleHints, back.titleHints)
    }

    @Test
    fun `different word counts teach no word fixes and memory stays bounded`() {
        var m = VoiceLearning.learn(VoiceMemory(), "Call", "Call the bank", VoiceCategory.ERRAND, 15)
        assertTrue(m.wordFixes.isEmpty())
        repeat(VoiceLearning.MAX_TITLE_HINTS + 20) { m = VoiceLearning.learn(m, "t$it", "t$it", VoiceCategory.ADMIN, 30) }
        assertEquals(VoiceLearning.MAX_TITLE_HINTS, m.titleHints.size)
        assertTrue("oldest dropped first", "t0" !in m.titleHints)
    }

    @Test
    fun `broken storage falls back to an empty memory`() {
        assertEquals(VoiceMemory(), VoiceMemoryCodec.decode("{not json"))
        assertEquals(VoiceMemory(), VoiceMemoryCodec.decode(null))
    }
}
