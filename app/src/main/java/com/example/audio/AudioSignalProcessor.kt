package com.example.audio

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tanh

enum class AudioCondition(val promptHint: String) {
    SILENT("الصوت صامت أو شبه منعدم."),
    CLEAN("الصوت واضح ونقي نسبياً."),
    WHISPER("الصوت منخفض جداً أو همس؛ ركّز على التقاط الكلمات الخافتة دون اختلاق أي كلمة غير مسموعة."),
    NOISY("يوجد ضوضاء أو موسيقى خلفية مرتفعة؛ افصل الكلام البشري بدقة وتجاهل التشويش."),
    ECHO("يوجد صدى أو ارتداد صوتي؛ استخلص الكلام الأصلي وتجاهل الصدى المكرر."),
    LOUD_MIX("المزيج الصوتي عالٍ ومتداخل مع مؤثرات وموسيقى؛ ركّز على حوار المتحدثين قدر الإمكان."),
}

data class AudioQualityReport(
    val rms: Float,
    val rmsDb: Float,
    val peak: Float,
    val noiseFloor: Float,
    val snrDb: Float,
    val echoScore: Float,
    val clippingRatio: Float,
    val zeroCrossingRate: Float,
    val isDigitalSilence: Boolean,
    val hasSpeechEnergy: Boolean,
    val condition: AudioCondition,
)

data class ProcessedAudioChunk(
    val sequenceId: Long,
    val wavBytes: ByteArray,
    val enhancedRetryWavBytes: ByteArray,
    val quality: AudioQualityReport,
    val capturedAtMs: Long,
    val durationMs: Long,
    val pcmEnergySignature: Float,
)

/**
 * Pure Kotlin DSP pipeline for internal playback audio:
 * - Quality & silence analysis (RMS, SNR, echo autocorrelation, clipping, ZCR)
 * - 80Hz DC/rumble high-pass filter
 * - Adaptive soft-knee AGC (lifts whisper/low speech safely)
 * - Pre-emphasis speech clarity filter for noisy/echo conditions
 * - Soft tanh limiter to prevent harsh clipping
 * - Valid RIFF WAV encoding (16kHz mono 16-bit PCM)
 */
class AudioSignalProcessor(
    private val sampleRate: Int = SAMPLE_RATE,
) {
    private var adaptiveNoiseFloor: Float = 0.004f
    private var lastEnergySignature: Float = 0f

    fun analyze(samples: ShortArray): AudioQualityReport {
        if (samples.isEmpty()) {
            return AudioQualityReport(
                rms = 0f,
                rmsDb = -96f,
                peak = 0f,
                noiseFloor = adaptiveNoiseFloor,
                snrDb = 0f,
                echoScore = 0f,
                clippingRatio = 0f,
                zeroCrossingRate = 0f,
                isDigitalSilence = true,
                hasSpeechEnergy = false,
                condition = AudioCondition.SILENT,
            )
        }

        var sumSquares = 0.0
        var peak = 0f
        var clipped = 0
        var zeroCrossings = 0
        var prev = samples[0].toInt()
        var nonZeroCount = 0

        for (i in samples.indices) {
            val raw = samples[i].toInt()
            if (raw != 0) nonZeroCount++
            val norm = raw / 32768f
            val absNorm = abs(norm)
            if (absNorm > peak) peak = absNorm
            if (absNorm >= 0.985f) clipped++
            sumSquares += norm * norm
            if ((raw >= 0 && prev < 0) || (raw < 0 && prev >= 0)) zeroCrossings++
            prev = raw
        }

        val rms = sqrt(sumSquares / samples.size).toFloat()
        val rmsDb = if (rms > 1e-6f) (20.0 * log10(rms.toDouble())).toFloat() else -96f
        val clippingRatio = clipped.toFloat() / samples.size
        val zcr = zeroCrossings.toFloat() / samples.size
        val isDigitalSilence = nonZeroCount == 0 || peak < 0.0004f

        // Smooth noise floor tracking when audio is relatively quiet
        val frameFloor = estimateLowerPercentileEnergy(samples)
        if (!isDigitalSilence && frameFloor < adaptiveNoiseFloor * 1.8f) {
            adaptiveNoiseFloor = (adaptiveNoiseFloor * 0.85f + frameFloor * 0.15f).coerceIn(0.001f, 0.25f)
        }
        val effectiveFloor = max(adaptiveNoiseFloor, 0.001f)
        val snrDb = if (rms > effectiveFloor) {
            (20.0 * log10((rms / effectiveFloor).toDouble())).toFloat().coerceIn(0f, 60f)
        } else {
            0f
        }

        val echoScore = estimateEchoScore(samples, rms)
        val hasSpeechEnergy = !isDigitalSilence && rms >= WHISPER_RMS_THRESHOLD && peak >= 0.006f

        val condition = when {
            !hasSpeechEnergy -> AudioCondition.SILENT
            echoScore >= ECHO_SCORE_THRESHOLD -> AudioCondition.ECHO
            rms in WHISPER_RMS_THRESHOLD..LOW_SPEECH_RMS_THRESHOLD -> AudioCondition.WHISPER
            clippingRatio >= 0.02f || rms >= LOUD_RMS_THRESHOLD -> AudioCondition.LOUD_MIX
            snrDb < 11f && rms > 0.02f -> AudioCondition.NOISY
            else -> AudioCondition.CLEAN
        }

        return AudioQualityReport(
            rms = rms,
            rmsDb = rmsDb,
            peak = peak,
            noiseFloor = effectiveFloor,
            snrDb = snrDb,
            echoScore = echoScore,
            clippingRatio = clippingRatio,
            zeroCrossingRate = zcr,
            isDigitalSilence = isDigitalSilence,
            hasSpeechEnergy = hasSpeechEnergy,
            condition = condition,
        )
    }

    /**
     * Enhances speech intelligibility adaptively according to detected audio condition.
     */
    fun enhance(
        samples: ShortArray,
        quality: AudioQualityReport,
        aggressiveRetry: Boolean = false,
    ): ShortArray {
        if (samples.isEmpty() || quality.isDigitalSilence) return samples.copyOf()

        val targetRms = when {
            aggressiveRetry -> 0.18f
            quality.condition == AudioCondition.WHISPER -> 0.16f
            quality.condition == AudioCondition.NOISY -> 0.15f
            quality.condition == AudioCondition.ECHO -> 0.14f
            quality.condition == AudioCondition.LOUD_MIX -> 0.12f
            else -> 0.14f
        }
        val maxGain = when {
            aggressiveRetry -> 10.0f
            quality.condition == AudioCondition.WHISPER -> 8.5f
            quality.condition == AudioCondition.NOISY -> 4.0f
            quality.condition == AudioCondition.ECHO -> 3.0f
            quality.condition == AudioCondition.LOUD_MIX -> 1.3f
            else -> 3.5f
        }
        val rawGain = if (quality.rms > 1e-4f) targetRms / quality.rms else 1f
        val gain = rawGain.coerceIn(0.65f, maxGain)

        val applyPreEmphasis = aggressiveRetry ||
            quality.condition == AudioCondition.NOISY ||
            quality.condition == AudioCondition.ECHO ||
            quality.condition == AudioCondition.WHISPER
        val preEmphasisAlpha = if (aggressiveRetry) 0.72f else 0.55f

        // 1st-order high-pass filter (~80Hz) to strip low rumble and DC offset
        val hpAlpha = 1f / (1f + (2f * Math.PI.toFloat() * 80f / sampleRate))
        var prevIn = 0f
        var prevHp = 0f
        var prevEmph = 0f

        val output = ShortArray(samples.size)
        for (i in samples.indices) {
            val x = samples[i] / 32768f
            val hp = hpAlpha * (prevHp + x - prevIn)
            prevIn = x
            prevHp = hp

            var y = if (applyPreEmphasis) {
                val e = hp - preEmphasisAlpha * prevEmph
                prevEmph = hp
                e
            } else {
                hp
            }

            // Gentle downward expansion only for deep noise floor when aggressive retry is active
            if (aggressiveRetry && abs(y) < quality.noiseFloor * 0.65f) {
                y *= 0.45f
            }

            val gained = y * gain
            // Soft limiter (tanh knee above ~0.85 prevents digital clipping distortion)
            val limited = if (abs(gained) > 0.75f) {
                tanh(gained.toDouble()).toFloat()
            } else {
                gained
            }
            output[i] = (limited.coerceIn(-0.99f, 0.99f) * 32767f).toInt().toShort()
        }
        return output
    }

    /**
     * Detects sudden acoustic discontinuity suggesting the user scrubbed/seeked the movie.
     */
    fun detectSeekDiscontinuity(currentRms: Float, silenceGapMs: Long): Boolean {
        val jumpRatio = if (lastEnergySignature > 0.005f) {
            abs(currentRms - lastEnergySignature) / lastEnergySignature
        } else {
            0f
        }
        val isJump = silenceGapMs >= 650L && jumpRatio >= 1.6f
        lastEnergySignature = if (currentRms > 0.001f) currentRms else lastEnergySignature * 0.8f
        return isJump
    }

    fun reset() {
        adaptiveNoiseFloor = 0.004f
        lastEnergySignature = 0f
    }

    /** Encodes 16-bit mono PCM samples into a valid RIFF/WAVE payload. */
    fun encodeWav(samples: ShortArray, rate: Int = sampleRate): ByteArray {
        val dataSize = samples.size * 2
        val totalSize = 44 + dataSize
        val buffer = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)

        buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        buffer.putInt(36 + dataSize)
        buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
        buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
        buffer.putInt(16) // PCM chunk size
        buffer.putShort(1) // Audio format = PCM
        buffer.putShort(1) // Channels = Mono
        buffer.putInt(rate)
        buffer.putInt(rate * 2) // Byte rate = sampleRate * channels * bytesPerSample
        buffer.putShort(2) // Block align
        buffer.putShort(16) // Bits per sample
        buffer.put("data".toByteArray(Charsets.US_ASCII))
        buffer.putInt(dataSize)
        for (s in samples) {
            buffer.putShort(s)
        }
        return buffer.array()
    }

    /** Wraps raw 24kHz mono 16-bit PCM bytes into a playable WAV buffer (utility for tests/tools). */
    fun pcmBytesToWav(pcmBytes: ByteArray, rate: Int = 24000): ByteArray {
        val out = ByteArrayOutputStream(44 + pcmBytes.size)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + pcmBytes.size)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1)
        header.putShort(1)
        header.putInt(rate)
        header.putInt(rate * 2)
        header.putShort(2)
        header.putShort(16)
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(pcmBytes.size)
        out.write(header.array())
        out.write(pcmBytes)
        return out.toByteArray()
    }

    private fun estimateLowerPercentileEnergy(samples: ShortArray): Float {
        val window = (sampleRate / 25).coerceAtLeast(160) // 40ms frames
        if (samples.size < window * 2) return adaptiveNoiseFloor
        val energies = ArrayList<Float>(samples.size / window)
        var i = 0
        while (i + window <= samples.size) {
            var sum = 0.0
            for (j in i until i + window) {
                val v = samples[j] / 32768f
                sum += v * v
            }
            energies.add(sqrt(sum / window).toFloat())
            i += window
        }
        energies.sort()
        return energies[(energies.size / 5).coerceIn(0, energies.lastIndex)]
    }

    /**
     * Normalized autocorrelation across 65ms..180ms lag range to detect room echo / slap-back reverb.
     */
    private fun estimateEchoScore(samples: ShortArray, rms: Float): Float {
        if (rms < 0.015f || samples.size < sampleRate / 3) return 0f
        val step = 4 // Downsample 4x for fast real-time check
        val minLag = (sampleRate * 0.065f).toInt() / step
        val maxLag = min((sampleRate * 0.18f).toInt() / step, samples.size / (step * 3))
        if (maxLag <= minLag) return 0f

        val decimatedSize = samples.size / step
        val energy = FloatArray(decimatedSize) { idx -> samples[idx * step] / 32768f }
        val totalSamples = min(decimatedSize - maxLag, 1200)
        if (totalSamples < 100) return 0f

        var refEnergy = 1e-6
        for (i in 0 until totalSamples) {
            val v = energy[i]
            refEnergy += v * v
        }

        var maxCorr = 0f
        var lag = minLag
        while (lag <= maxLag) {
            var dot = 0.0
            var lagEnergy = 1e-6
            for (i in 0 until totalSamples) {
                val a = energy[i]
                val b = energy[i + lag]
                dot += a * b
                lagEnergy += b * b
            }
            val normCorr = (abs(dot) / sqrt(refEnergy * lagEnergy)).toFloat()
            if (normCorr > maxCorr) maxCorr = normCorr
            lag += 6
        }
        return maxCorr.coerceIn(0f, 1f)
    }

    companion object {
        const val SAMPLE_RATE = 16000
        const val WHISPER_RMS_THRESHOLD = 0.0045f
        const val LOW_SPEECH_RMS_THRESHOLD = 0.025f
        const val LOUD_RMS_THRESHOLD = 0.28f
        const val ECHO_SCORE_THRESHOLD = 0.48f
    }
}
