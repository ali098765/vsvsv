package com.example

import com.example.audio.SpeakerVoiceAssigner
import com.example.data.FemaleVoice
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeakerVoiceAssignerTest {

    @Test
    fun `assigns distinct female voices per speaker and keeps them consistent`() = runTest {
        val assigner = SpeakerVoiceAssigner(initialPrimaryVoice = "Kore")
        val v1a = assigner.assignVoice("S1")
        val v2a = assigner.assignVoice("S2")
        val v1b = assigner.assignVoice("S1")
        val v2b = assigner.assignVoice("S2")

        assertEquals("Kore", v1a.geminiVoiceName)
        assertEquals(v1a.geminiVoiceName, v1b.geminiVoiceName)
        assertEquals(v2a.geminiVoiceName, v2b.geminiVoiceName)
        assertNotEquals(v1a.geminiVoiceName, v2a.geminiVoiceName)
        assertTrue(FemaleVoice.CATALOG.any { it.geminiVoiceName == v2a.geminiVoiceName })
    }

    @Test
    fun `falls back to primary female voice when speaker is unknown`() = runTest {
        val assigner = SpeakerVoiceAssigner(initialPrimaryVoice = "Aoede")
        assertEquals("Aoede", assigner.assignVoice(null).geminiVoiceName)
        assertEquals("Aoede", assigner.assignVoice("unknown").geminiVoiceName)
    }

    @Test
    fun `live primary voice switch updates speaker voice without reset`() = runTest {
        val assigner = SpeakerVoiceAssigner(initialPrimaryVoice = "Kore")
        assertEquals("Kore", assigner.assignVoice("S1").geminiVoiceName)
        assigner.updatePrimaryVoiceSync("Leda")
        assertEquals("Leda", assigner.assignVoice("S1").geminiVoiceName)
    }

    @Test
    fun `skips dubbing for Arabic speech and pure non-speech tags`() {
        val assigner = SpeakerVoiceAssigner()
        assertFalse(assigner.shouldDub(isArabic = true, arabicText = "مرحباً كيف حالك؟"))
        assertFalse(assigner.shouldDub(isArabic = false, arabicText = "[موسيقى]"))
        assertFalse(assigner.shouldDub(isArabic = false, arabicText = "   "))
        assertTrue(assigner.shouldDub(isArabic = false, arabicText = "أهلاً، كيف يمكنني مساعدتك؟"))
    }
}
