package com.example.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.SadaApp
import com.example.audio.AudioCaptureEngine
import com.example.audio.AudioSignalProcessor
import com.example.audio.ProcessedAudioChunk
import com.example.audio.SpeakerVoiceAssigner
import com.example.audio.SyncCoordinator
import com.example.data.ServiceStatus
import com.example.data.TranslationSegment
import com.example.data.UserSettings
import com.example.dubbing.DubbingAudioEngine
import com.example.gemini.GeminiClient
import com.example.gemini.GeminiResult
import com.example.overlay.OverlayWindowManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Background ForegroundService (mediaProjection type) running:
 * 1. Internal-only AudioPlaybackCapture + DSP
 * 2. Sequential Gemini translation (with auto-retry for unclear segments)
 * 3. Female-only Arabic dubbing via Gemini TTS + AudioTrack
 * 4. Draggable, resizable, 2-line floating Arabic subtitle overlay
 *
 * Uses START_NOT_STICKY so it never auto-restarts after a crash or reboot.
 */
class DubbingForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var pipelineJob: Job? = null
    private var settingsJob: Job? = null
    private var networkJob: Job? = null
    private var blockedJob: Job? = null

    private var mediaProjection: MediaProjection? = null
    private var overlayManager: OverlayWindowManager? = null
    private var captureEngine: AudioCaptureEngine? = null
    private var dubbingEngine: DubbingAudioEngine? = null

    private val dsp = AudioSignalProcessor()
    private val syncCoordinator = SyncCoordinator()
    private val speakerAssigner = SpeakerVoiceAssigner()
    private val geminiClient = GeminiClient()

    private val isRunning = AtomicBoolean(false)
    private val queueDepth = AtomicInteger(0)

    @Volatile
    private var latestSettings: UserSettings = UserSettings()

    private val appContainer by lazy { (application as SadaApp).container }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopPipelineAndSelf()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val projectionData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_PROJECTION_DATA)
                }

                if (resultCode != Activity.RESULT_OK || projectionData == null) {
                    ServiceStateBus.updateStatus(ServiceStatus.STOPPED)
                    stopSelf()
                    return START_NOT_STICKY
                }

                startForegroundWithType(buildNotification(getString(R.string.service_notification_text)))
                if (isRunning.compareAndSet(false, true)) {
                    launchPipeline(resultCode, projectionData)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlayManager?.onConfigurationChanged()
    }

    override fun onDestroy() {
        cleanupPipeline()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun launchPipeline(resultCode: Int, projectionData: Intent) {
        ServiceStateBus.updateStatus(ServiceStatus.STARTING)

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = runCatching {
            projectionManager.getMediaProjection(resultCode, projectionData)
        }.getOrNull()

        if (projection == null) {
            stopPipelineAndSelf()
            return
        }

        projection.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() {
                    stopPipelineAndSelf()
                }
            },
            null,
        )
        mediaProjection = projection

        val dubEngine = DubbingAudioEngine(applicationContext)
        dubbingEngine = dubEngine

        val overlay = OverlayWindowManager(
            context = applicationContext,
            scope = serviceScope,
            onGeometryChanged = { x, y, w, h ->
                serviceScope.launch {
                    appContainer.settingsRepository.saveOverlayGeometry(x, y, w, h)
                }
            },
        )
        overlayManager = overlay

        val capture = AudioCaptureEngine(applicationContext, dsp, syncCoordinator)
        captureEngine = capture

        // Observe live Settings changes without stopping translation!
        settingsJob = serviceScope.launch {
            appContainer.settingsRepository.settingsFlow.collectLatest { settings ->
                latestSettings = settings
                speakerAssigner.updatePrimaryVoiceSync(settings.primaryVoiceName)
                dubEngine.updateVolumes(settings.dubbingVolume, settings.audioBalance)
                overlay.applyStyleSettings(settings.overlay)
            }
        }

        // Observe network drops and auto-reconnect cleanly
        networkJob = serviceScope.launch {
            appContainer.networkMonitor.isOnline.collectLatest { online ->
                val reconnected = syncCoordinator.setOffline(!online)
                if (!online && isRunning.get()) {
                    ServiceStateBus.updateStatus(ServiceStatus.RECONNECTING)
                    updateNotification(getString(R.string.service_notification_reconnecting))
                } else if (online && isRunning.get()) {
                    if (reconnected) {
                        overlay.clearText()
                    }
                    if (!capture.isCaptureBlocked.value) {
                        ServiceStateBus.updateStatus(ServiceStatus.RUNNING)
                        updateNotification(getString(R.string.service_notification_text))
                    }
                }
            }
        }

        // Observe apps that block AudioPlaybackCapture (wait cleanly without stopping service)
        blockedJob = serviceScope.launch {
            capture.isCaptureBlocked.collectLatest { blocked ->
                if (!isRunning.get()) return@collectLatest
                if (blocked && appContainer.networkMonitor.isOnline.value) {
                    ServiceStateBus.updateStatus(ServiceStatus.WAITING_CAPTURABLE_APP)
                    updateNotification(getString(R.string.service_notification_waiting))
                } else if (!blocked && appContainer.networkMonitor.isOnline.value && !syncCoordinator.isPaused()) {
                    ServiceStateBus.updateStatus(ServiceStatus.RUNNING)
                    updateNotification(getString(R.string.service_notification_text))
                }
            }
        }

        pipelineJob = serviceScope.launch {
            latestSettings = appContainer.settingsRepository.currentSettings()
            speakerAssigner.updatePrimaryVoiceSync(latestSettings.primaryVoiceName)
            dubEngine.updateVolumes(latestSettings.dubbingVolume, latestSettings.audioBalance)

            launch(Dispatchers.Main.immediate) {
                overlay.show(latestSettings.overlay)
            }

            ServiceStateBus.updateStatus(ServiceStatus.RUNNING)

            val chunkChannel = Channel<ProcessedAudioChunk>(capacity = 6)

            // Producer: internal playback capture
            val captureJob = launch(Dispatchers.IO) {
                capture.startCapture(projection)
            }

            val collectorJob = launch {
                capture.audioChunks.collect { chunk ->
                    // If backlog exceeds safe threshold, drop oldest to resync smoothly
                    if (chunkChannel.trySend(chunk).isFailure) {
                        chunkChannel.tryReceive()
                        chunkChannel.trySend(chunk)
                    } else {
                        syncCoordinator.updateQueueDepth(queueDepth.incrementAndGet())
                    }
                }
            }

            // Consumer: strict sequential processing preserves dialogue order
            val consumerJob = launch(Dispatchers.IO) {
                for (chunk in chunkChannel) {
                    val remaining = queueDepth.decrementAndGet().coerceAtLeast(0)
                    syncCoordinator.updateQueueDepth(remaining)

                    if (!isRunning.get()) break
                    if (!appContainer.networkMonitor.isOnline.value) {
                        // Drop offline stale chunk; wait to reconnect on live audio
                        continue
                    }

                    val apiKey = appContainer.secureKeyStore.getApiKey()
                    if (apiKey.isNullOrBlank()) {
                        handleInvalidApiKey()
                        break
                    }

                    val chunkEpoch = syncCoordinator.currentEpoch()
                    val settingsNow = latestSettings
                    val contextPrompt = syncCoordinator.buildContextPrompt()

                    val result = geminiClient.translateAudioChunk(
                        apiKey = apiKey,
                        modelName = settingsNow.preferredTextModel,
                        sequenceId = chunk.sequenceId,
                        wavBytes = chunk.wavBytes,
                        dialect = settingsNow.dialect,
                        condition = chunk.quality.condition,
                        contextDialogue = contextPrompt,
                        isRetryPass = false,
                    )

                    when (result) {
                        is GeminiResult.InvalidKey -> {
                            handleInvalidApiKey()
                            break
                        }

                        is GeminiResult.NetworkError -> {
                            ServiceStateBus.updateStatus(ServiceStatus.RECONNECTING)
                            delay(600)
                        }

                        is GeminiResult.TransientError -> {
                            // Silently skip transient hiccup without disturbing user
                            delay(250)
                        }

                        is GeminiResult.Success -> {
                            if (syncCoordinator.isStale(chunkEpoch)) continue
                            var segments = result.value

                            // Auto-retry unclear segment once using aggressive clarity-boosted audio
                            if (segments.any { it.needsRetry } && !syncCoordinator.isStale(chunkEpoch)) {
                                val retry = geminiClient.translateAudioChunk(
                                    apiKey = apiKey,
                                    modelName = settingsNow.preferredTextModel,
                                    sequenceId = chunk.sequenceId,
                                    wavBytes = chunk.enhancedRetryWavBytes,
                                    dialect = settingsNow.dialect,
                                    condition = chunk.quality.condition,
                                    contextDialogue = contextPrompt,
                                    isRetryPass = true,
                                )
                                if (retry is GeminiResult.Success && retry.value.isNotEmpty()) {
                                    segments = retry.value
                                }
                            }

                            if (!syncCoordinator.isStale(chunkEpoch)) {
                                processSegments(
                                    segments = segments,
                                    apiKey = apiKey,
                                    chunkDurationMs = chunk.durationMs,
                                    chunkEpoch = chunkEpoch,
                                    overlay = overlay,
                                    dubEngine = dubEngine,
                                )
                            }
                        }
                    }
                }
            }

            captureJob.join()
            collectorJob.cancel()
            chunkChannel.close()
            consumerJob.join()
        }
    }

    private suspend fun processSegments(
        segments: List<TranslationSegment>,
        apiKey: String,
        chunkDurationMs: Long,
        chunkEpoch: Long,
        overlay: OverlayWindowManager,
        dubEngine: DubbingAudioEngine,
    ) {
        for (segment in segments) {
            if (!isRunning.get() || syncCoordinator.isStale(chunkEpoch)) break

            // Detect movie/episode opening or ending boundaries to reset speaker map cleanly
            if (segment.segmentType == "opening" || segment.segmentType == "ending") {
                speakerAssigner.reset()
                syncCoordinator.onContentBoundaryDetected()
            }

            val displayText = segment.displayText()
            if (displayText.isEmpty()) continue

            // Always read live settings so mid-playback voice/dialect changes take effect immediately!
            val settingsNow = latestSettings
            val shouldDub = speakerAssigner.shouldDub(segment.isArabic, segment.arabicText)

            // Show Arabic translation progressively in the 2-line floating window
            overlay.showTextProgressively(displayText, durationHintMs = (chunkDurationMs * 0.72f).toLong())
            syncCoordinator.appendContextLine(segment.speakerId, segment.arabicText)

            // Skip dubbing when original audio is already Arabic or pure non-speech tag
            if (!shouldDub) continue

            val assignedVoice = speakerAssigner.assignVoice(segment.speakerId)
            val ttsResult = geminiClient.synthesizeFemaleSpeech(
                apiKey = apiKey,
                ttsModelName = settingsNow.preferredTtsModel,
                arabicText = segment.arabicText,
                femaleVoice = assignedVoice,
                dialect = settingsNow.dialect,
                emotion = segment.emotion,
                speechRate = segment.speechRate,
            )

            when (ttsResult) {
                is GeminiResult.InvalidKey -> {
                    handleInvalidApiKey()
                    return
                }
                is GeminiResult.Success -> {
                    if (!syncCoordinator.isStale(chunkEpoch) && ttsResult.value.isNotEmpty()) {
                        val speed = syncCoordinator.computePlaybackRate(segment.speechRate, queueDepth.get())
                        dubEngine.playDubbingPcm(ttsResult.value, speed)
                    }
                }
                else -> {
                    // Subtitle still remains visible seamlessly even if a single TTS chunk fails
                }
            }
        }
    }

    private fun handleInvalidApiKey() {
        appContainer.secureKeyStore.markInvalid()
        ServiceStateBus.updateStatus(ServiceStatus.API_KEY_INVALID)
        cleanupPipeline(keepStatus = true)
        stopForegroundCompat()
        stopSelf()
    }

    private fun stopPipelineAndSelf() {
        cleanupPipeline()
        stopForegroundCompat()
        stopSelf()
    }

    private fun cleanupPipeline(keepStatus: Boolean = false) {
        isRunning.set(false)
        settingsJob?.cancel()
        networkJob?.cancel()
        blockedJob?.cancel()
        pipelineJob?.cancel()

        captureEngine?.stop()
        captureEngine = null

        dubbingEngine?.stopDubbing()
        dubbingEngine = null

        overlayManager?.hide()
        overlayManager = null

        mediaProjection?.stop()
        mediaProjection = null

        // Never retain dialogue context or speaker state after stop
        syncCoordinator.clearAll()
        speakerAssigner.reset()
        dsp.reset()
        queueDepth.set(0)

        if (!keepStatus) {
            ServiceStateBus.updateStatus(ServiceStatus.STOPPED)
        }
    }

    private fun startForegroundWithType(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    private fun updateNotification(contentText: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(contentText))
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this,
            101,
            Intent(this, DubbingForegroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.service_notification_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.service_notification_stop), stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.service_notification_channel),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setShowBadge(false)
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    companion object {
        const val ACTION_START = "com.example.action.START_DUBBING"
        const val ACTION_STOP = "com.example.action.STOP_DUBBING"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_PROJECTION_DATA = "extra_projection_data"
        private const val CHANNEL_ID = "sada_dubbing_channel"
        private const val NOTIFICATION_ID = 4201
    }
}
