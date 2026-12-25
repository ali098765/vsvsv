package com.example

import com.example.audio.AudioCondition
import com.example.audio.AudioSignalProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class AudioSignalProcessorTest {

    private val dsp = AudioSignalProcessor(sampleRate = 16000)

    @Test
    fun `digital silence is classified as SILENT without speech energy`() {
        val silence = ShortArray(16000)
        val report = dsp.analyze(silence)
        assertTrue(report.isDigitalSilence)
        assertFalse(report.hasSpeechEnergy)
        assertEquals(AudioCondition.SILENT, report.condition)
    }

    @Test
    fun `whisper level speech is detected and boosted safely by AGC`() {
        val sampleRate = 16000
        val whisper = ShortArray(sampleRate) { i ->
            (sin(2.0 * PI * 320.0 * i / sampleRate) * 420.0).toInt().toShort()
        }
        val report = dsp.analyze(whisper)
        assertTrue(report.hasSpeechEnergy)
        assertEquals(AudioCondition.WHISPER, report.condition)

        val enhanced = dsp.enhance(whisper, report, aggressiveRetry = false)
        val enhancedReport = dsp.analyze(enhanced)
        assertTrue("Expected boosted RMS (${enhancedReport.rms}) > original (${report.rms})", enhancedReport.rms > report.rms * 2f)
    }

    @Test
    fun `delayed repeated waveform triggers echo detection`() {
        val sampleRate = 16000
        val delaySamples = (sampleRate * 0.10).toInt()
        val signal = ShortArray(sampleRate)
        for (i in signal.indices) {
            val base = sin(2.0 * PI * 260.0 * i / sampleRate) * 7000.0
            val echo = if (i >= delaySamples) {
                sin(2.0 * PI * 260.0 * (i - delaySamples) / sampleRate) * 5200.0
            } else {
                0.0
            }
            signal[i] = (base + echo).toInt().coerceIn(-32767, 32767).toShort()
        }
        val report = dsp.analyze(signal)
        assertTrue("Expected elevated echo score, got ${report.echoScore}", report.echoScore >= AudioSignalProcessor.ECHO_SCORE_THRESHOLD)
        assertEquals(AudioCondition.ECHO, report.condition)
    }

    @Test
    fun `wav encoding produces valid RIFF WAVE header and byte size`() {
        val samples = ShortArray(800) { 1000 }
        val wav = dsp.encodeWav(samples)
        assertEquals(44 + samples.size * 2, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
    }

    @Test
    fun `seek discontinuity triggers after long silence and sharp energy jump`() {
        dsp.reset()
        assertFalse(dsp.detectSeekDiscontinuity(currentRms = 0.05f, silenceGapMs = 100L))
        assertTrue(dsp.detectSeekDiscontinuity(currentRms = 0.25f, silenceGapMs = 900L))
    }
}
