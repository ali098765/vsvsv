package com.example.dubbing

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

/**
 * Low-latency PCM AudioTrack player for female Arabic dubbing output (24kHz mono 16-bit PCM).
 * - Independent dubbing volume control updated live.
 * - Speed matching via PlaybackParams without timbre distortion.
 * - Gentle balance ducking preserving original audio, music, and sound effects.
 * - Restores original volume automatically on pause/stop.
 */
class DubbingAudioEngine(context: Context) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    @Volatile
    private var dubbingVolume: Float = 0.90f

    @Volatile
    private var audioBalance: Float = 0.55f

    private var savedOriginalMusicVolume: Int? = null
    private val activeDubTrack = AtomicReference<AudioTrack?>(null)
    private val activeSampleTrack = AtomicReference<AudioTrack?>(null)
    private val isDucked = AtomicBoolean(false)

    fun updateVolumes(dubbingVolume: Float, audioBalance: Float) {
        this.dubbingVolume = dubbingVolume.coerceIn(0f, 1f)
        this.audioBalance = audioBalance.coerceIn(0f, 1f)
        runCatching {
            activeDubTrack.get()?.setVolume(effectiveDubGain())
            activeSampleTrack.get()?.setVolume(this.dubbingVolume)
        }
    }

    /**
     * Plays synthesized female Arabic PCM audio at the requested sync speed.
     * Applies gentle original audio balancing while dubbing is speaking and restores afterward.
     */
    suspend fun playDubbingPcm(
        pcmBytes: ByteArray,
        playbackRate: Float,
    ) = withContext(Dispatchers.IO) {
        if (pcmBytes.size < 2) return@withContext

        applyOriginalAudioDuck()
        val track = buildAudioTrack(pcmBytes.size)
        if (track == null) {
            restoreOriginalAudioVolume()
            return@withContext
        }

        activeDubTrack.set(track)
        try {
            track.setVolume(effectiveDubGain())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                runCatching {
                    val safeRate = playbackRate.coerceIn(0.85f, 1.35f)
                    track.playbackParams = PlaybackParams().setSpeed(safeRate)
                }
            }
            track.play()

            var offset = 0
            val chunkSize = 4800 // ~100ms chunks at 24kHz mono 16-bit
            while (offset < pcmBytes.size && coroutineContext.isActive) {
                val len = minOf(chunkSize, pcmBytes.size - offset)
                val written = track.write(pcmBytes, offset, len)
                if (written <= 0) break
                offset += written
            }
            // Wait briefly for tail drain
            runCatching {
                val drainMs = ((pcmBytes.size / 48L) / playbackRate.coerceIn(0.85f, 1.35f)).toLong()
                    .coerceIn(60L, 450L)
                Thread.sleep(minOf(drainMs, 180L))
            }
        } catch (_: Throwable) {
            // Ignore transient AudioTrack errors gracefully
        } finally {
            activeDubTrack.compareAndSet(track, null)
            runCatching { track.stop() }
            runCatching { track.release() }
            restoreOriginalAudioVolume()
        }
    }

    suspend fun playSamplePcm(pcmBytes: ByteArray) = withContext(Dispatchers.IO) {
        stopSample()
        if (pcmBytes.size < 2) return@withContext
        val track = buildAudioTrack(pcmBytes.size) ?: return@withContext
        activeSampleTrack.set(track)
        try {
            track.setVolume(dubbingVolume.coerceIn(0.15f, 1f))
            track.play()
            var offset = 0
            val chunkSize = 4800
            while (offset < pcmBytes.size && coroutineContext.isActive && activeSampleTrack.get() === track) {
                val len = minOf(chunkSize, pcmBytes.size - offset)
                val written = track.write(pcmBytes, offset, len)
                if (written <= 0) break
                offset += written
            }
        } catch (_: Throwable) {
            // Graceful fallback
        } finally {
            activeSampleTrack.compareAndSet(track, null)
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    fun stopDubbing() {
        val track = activeDubTrack.getAndSet(null)
        runCatching { track?.pause() }
        runCatching { track?.flush() }
        runCatching { track?.stop() }
        runCatching { track?.release() }
        restoreOriginalAudioVolume()
    }

    fun stopSample() {
        val track = activeSampleTrack.getAndSet(null)
        runCatching { track?.pause() }
        runCatching { track?.flush() }
        runCatching { track?.stop() }
        runCatching { track?.release() }
    }

    private fun effectiveDubGain(): Float {
        // Boost dubbing slightly when balance favors dubbing; never hard-clip above 1f
        val balanceFactor = 0.65f + (audioBalance * 0.35f)
        return (dubbingVolume * balanceFactor).coerceIn(0f, 1f)
    }

    private fun applyOriginalAudioDuck() {
        if (!isDucked.compareAndSet(false, true)) return
        // Only gently soften original stream if user prefers balanced or dubbing-forward mix
        if (audioBalance <= 0.15f) {
            isDucked.set(false)
            return
        }
        runCatching {
            val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (savedOriginalMusicVolume == null) {
                savedOriginalMusicVolume = current
            }
            // Ducking scale: keep original music/SFX alive! (0.5 -> ~78%, 1.0 -> ~58%)
            val duckFactor = (1f - (audioBalance * 0.42f)).coerceIn(0.55f, 0.95f)
            val target = (current * duckFactor).toInt().coerceAtLeast(1)
            if (target < current) {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            }
        }
    }

    fun restoreOriginalAudioVolume() {
        val original = savedOriginalMusicVolume ?: run {
            isDucked.set(false)
            return
        }
        savedOriginalMusicVolume = null
        isDucked.set(false)
        runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, original, 0)
        }
    }

    private fun buildAudioTrack(payloadBytes: Int): AudioTrack? = runCatching {
        val minBuffer = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(9600)
        val bufferSize = maxOf(minBuffer, minOf(payloadBytes, 96000))
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }.getOrNull()

    companion object {
        const val SAMPLE_RATE = 24000
    }
}
