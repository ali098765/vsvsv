package com.example.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioPlaybackConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Internal-only audio playback capture using Android AudioPlaybackCapture API (Android 10+).
 * NEVER uses microphone (AudioSource.MIC is strictly excluded).
 */
class AudioCaptureEngine(
    private val context: Context,
    private val dsp: AudioSignalProcessor,
    private val syncCoordinator: SyncCoordinator,
) {
    private val sampleRate = AudioSignalProcessor.SAMPLE_RATE
    private val channelMask = AudioFormat.CHANNEL_IN_MONO
    private val encoding = AudioFormat.ENCODING_PCM_16BIT

    private val _audioChunks = MutableSharedFlow<ProcessedAudioChunk>(extraBufferCapacity = 8)
    val audioChunks: SharedFlow<ProcessedAudioChunk> = _audioChunks.asSharedFlow()

    private val _isOtherMediaActive = MutableStateFlow(false)
    val isOtherMediaActive: StateFlow<Boolean> = _isOtherMediaActive.asStateFlow()

    private val _isCaptureBlocked = MutableStateFlow(false)
    val isCaptureBlocked: StateFlow<Boolean> = _isCaptureBlocked.asStateFlow()

    private val running = AtomicBoolean(false)
    private val sequenceCounter = AtomicLong(0L)
    private var audioRecord: AudioRecord? = null
    private var playbackCallback: AudioManager.AudioPlaybackCallback? = null

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val ownUid = android.os.Process.myUid()

    @SuppressLint("MissingPermission")
    suspend fun startCapture(mediaProjection: MediaProjection) = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            _isCaptureBlocked.value = true
            return@withContext
        }
        if (!running.compareAndSet(false, true)) return@withContext

        registerPlaybackStateObserver()
        dsp.reset()

        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .excludeUid(ownUid) // Never capture Sada's own female dubbing voice!
            .build()

        val audioFormat = AudioFormat.Builder()
            .setEncoding(encoding)
            .setSampleRate(sampleRate)
            .setChannelMask(channelMask)
            .build()

        val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelMask, encoding)
            .coerceAtLeast(sampleRate / 2)
        val bufferSizeBytes = maxOf(minBuf * 4, sampleRate * 2)

        val record = try {
            AudioRecord.Builder()
                .setAudioFormat(audioFormat)
                .setBufferSizeInBytes(bufferSizeBytes)
                .setAudioPlaybackCaptureConfig(captureConfig)
                .build()
        } catch (_: Throwable) {
            running.set(false)
            _isCaptureBlocked.value = true
            unregisterPlaybackStateObserver()
            return@withContext
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record.release() }
            running.set(false)
            _isCaptureBlocked.value = true
            unregisterPlaybackStateObserver()
            return@withContext
        }

        audioRecord = record
        runCatching { record.startRecording() }

        val readBlock = ShortArray(sampleRate / 10) // 100ms chunks
        val segmentBuffer = ArrayList<Short>(sampleRate * 4)
        val overlapSamples = (sampleRate * OVERLAP_MS / 1000).toInt()
        var lastTailOverlap = ShortArray(0)
        var consecutiveDigitalSilenceMs = 0L
        var currentSilenceGapMs = 0L
        var segmentStartMs = System.currentTimeMillis()
        var speechDetectedInSegment = false

        try {
            while (currentCoroutineContext().isActive && running.get()) {
                val readCount = record.read(readBlock, 0, readBlock.size)
                if (readCount < 0) {
                    delay(120)
                    continue
                }
                if (readCount == 0) {
                    delay(25)
                    continue
                }

                val slice = if (readCount == readBlock.size) readBlock else readBlock.copyOf(readCount)
                val blockQuality = dsp.analyze(slice)
                val blockDurationMs = (readCount * 1000L) / sampleRate

                if (blockQuality.isDigitalSilence) {
                    consecutiveDigitalSilenceMs += blockDurationMs
                    currentSilenceGapMs += blockDurationMs
                    // If another app is playing media yet captured stream is pure zeros -> capture is blocked
                    val mediaNowPlaying = _isOtherMediaActive.value
                    _isCaptureBlocked.value = mediaNowPlaying && consecutiveDigitalSilenceMs >= BLOCKED_DETECT_MS
                } else {
                    if (blockQuality.hasSpeechEnergy) {
                        if (dsp.detectSeekDiscontinuity(blockQuality.rms, currentSilenceGapMs)) {
                            syncCoordinator.onSeekDetected()
                        }
                        currentSilenceGapMs = 0L
                        speechDetectedInSegment = true
                    } else {
                        currentSilenceGapMs += blockDurationMs
                    }
                    consecutiveDigitalSilenceMs = 0L
                    _isCaptureBlocked.value = false
                }

                // Append to sequential rolling buffer
                if (segmentBuffer.isEmpty() && lastTailOverlap.isNotEmpty() && speechDetectedInSegment) {
                    for (s in lastTailOverlap) segmentBuffer.add(s)
                }
                for (i in 0 until readCount) segmentBuffer.add(slice[i])

                val elapsedMs = (segmentBuffer.size * 1000L) / sampleRate
                val targetDurationMs = syncCoordinator.recommendedSegmentDurationMs()
                val shouldFlushOnPause = speechDetectedInSegment &&
                    currentSilenceGapMs >= NATURAL_PAUSE_MS &&
                    elapsedMs >= MIN_SEGMENT_MS
                val shouldFlushOnLength = elapsedMs >= targetDurationMs

                if (shouldFlushOnPause || shouldFlushOnLength) {
                    val rawSegment = segmentBuffer.toShortArray()
                    segmentBuffer.clear()
                    val fullQuality = dsp.analyze(rawSegment)

                    // Save 300ms overlap so words crossing chunk boundaries are never lost
                    lastTailOverlap = if (rawSegment.size > overlapSamples) {
                        rawSegment.copyOfRange(rawSegment.size - overlapSamples, rawSegment.size)
                    } else {
                        rawSegment.copyOf()
                    }

                    if (fullQuality.hasSpeechEnergy && !syncCoordinator.isPaused()) {
                        val enhanced = dsp.enhance(rawSegment, fullQuality, aggressiveRetry = false)
                        val retryEnhanced = dsp.enhance(rawSegment, fullQuality, aggressiveRetry = true)
                        val chunk = ProcessedAudioChunk(
                            sequenceId = sequenceCounter.incrementAndGet(),
                            wavBytes = dsp.encodeWav(enhanced),
                            enhancedRetryWavBytes = dsp.encodeWav(retryEnhanced),
                            quality = fullQuality,
                            capturedAtMs = segmentStartMs,
                            durationMs = elapsedMs,
                            pcmEnergySignature = fullQuality.rms,
                        )
                        _audioChunks.tryEmit(chunk)
                    }
                    segmentStartMs = System.currentTimeMillis()
                    speechDetectedInSegment = false
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } finally {
            stopInternal()
        }
    }

    fun stop() {
        running.set(false)
        stopInternal()
    }

    private fun stopInternal() {
        unregisterPlaybackStateObserver()
        audioRecord?.let { rec ->
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
        audioRecord = null
        _isCaptureBlocked.value = false
    }

    private fun registerPlaybackStateObserver() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val cb = object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
                val externalMediaPlaying = configs.any { cfg ->
                    val usage = cfg.audioAttributes.usage
                    (usage == AudioAttributes.USAGE_MEDIA || usage == AudioAttributes.USAGE_GAME) &&
                        !isProbablyOwnPlayback(cfg)
                }
                val wasPlaying = _isOtherMediaActive.value
                _isOtherMediaActive.value = externalMediaPlaying
                if (wasPlaying && !externalMediaPlaying) {
                    syncCoordinator.setMediaPaused(true)
                } else if (!wasPlaying && externalMediaPlaying) {
                    syncCoordinator.setMediaPaused(false)
                }
            }
        }
        playbackCallback = cb
        runCatching {
            audioManager.registerAudioPlaybackCallback(cb, Handler(Looper.getMainLooper()))
            _isOtherMediaActive.value = audioManager.activePlaybackConfigurations.any { cfg ->
                val usage = cfg.audioAttributes.usage
                usage == AudioAttributes.USAGE_MEDIA || usage == AudioAttributes.USAGE_GAME
            }
        }
    }

    private fun unregisterPlaybackStateObserver() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        playbackCallback?.let { cb ->
            runCatching { audioManager.unregisterAudioPlaybackCallback(cb) }
        }
        playbackCallback = null
        _isOtherMediaActive.value = false
    }

    private fun isProbablyOwnPlayback(cfg: AudioPlaybackConfiguration): Boolean {
        return cfg.audioAttributes.contentType == AudioAttributes.CONTENT_TYPE_SPEECH &&
            cfg.audioAttributes.usage == AudioAttributes.USAGE_MEDIA &&
            !audioManager.isMusicActive
    }

    companion object {
        private const val OVERLAP_MS = 300L
        private const val MIN_SEGMENT_MS = 1000L
        private const val NATURAL_PAUSE_MS = 450L
        private const val BLOCKED_DETECT_MS = 2200L
    }
}
