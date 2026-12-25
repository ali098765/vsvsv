package com.example

import com.example.data.SecureKeyStore
import com.example.data.UpdateChecker
import com.example.gemini.GeminiClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GeminiParsingAndSecurityTest {

    private val client = GeminiClient()

    @Test
    fun `discovers preferred audio and female TTS models from Gemini models list`() {
        val payload = """
            {
              "models": [
                {"name": "models/gemini-2.5-flash", "supportedGenerationMethods": ["generateContent"]},
                {"name": "models/gemini-3.8-flash-tts", "supportedGenerationMethods": ["generateContent"]}
              ]
            }
        """.trimIndent()
        val discovered = client.parseDiscoveredModels(payload)
        assertEquals("gemini-2.5-flash", discovered.textAudioModel)
        assertEquals("gemini-3.8-flash-tts", discovered.ttsModel)
    }

    @Test
    fun `parses structured translation JSON including non-speech tags and retry flag`() {
        val json = """
            ```json
            {
              "segments": [
                {
                  "speakerId": "S2",
                  "languageCode": "fr",
                  "isArabic": false,
                  "arabicText": "سنصل إلى باريس قريباً.",
                  "emotion": "excited",
                  "speechRate": 1.15,
                  "nonSpeechTag": "[ضحك]",
                  "segmentType": "dialogue",
                  "needsRetry": false,
                  "confident": true
                },
                {
                  "speakerId": "S1",
                  "languageCode": "ar",
                  "isArabic": true,
                  "arabicText": "أهلاً بكم",
                  "segmentType": "dialogue",
                  "needsRetry": true,
                  "confident": false
                }
              ]
            }
            ```
        """.trimIndent()
        val segments = client.parseTranslationSegments(json, sequenceId = 9L)
        assertEquals(2, segments.size)
        assertEquals("S2", segments[0].speakerId)
        assertEquals("[ضحك] سنصل إلى باريس قريباً.", segments[0].displayText())
        assertFalse(segments[0].isArabic)
        assertTrue(segments[1].isArabic)
        assertTrue(segments[1].needsRetry)
    }

    @Test
    fun `maskKey never reveals full API key`() {
        val fakeKey = "TEST_KEY_NOT_REAL_1234567890WXYZ"
        val masked = SecureKeyStore.maskKey(fakeKey)
        assertFalse(masked.contains("TEST_KEY"))
        assertTrue(masked.endsWith("WXYZ"))
    }

    @Test
    fun `update checker compares semantic versions accurately`() {
        assertTrue(UpdateChecker.isNewerVersion("1.2.0", "1.1.9"))
        assertTrue(UpdateChecker.isNewerVersion("2.0", "1.9.9"))
        assertFalse(UpdateChecker.isNewerVersion("1.0.0", "1.0"))
        assertFalse(UpdateChecker.isNewerVersion("0.9.5", "1.0.0"))
    }
}
