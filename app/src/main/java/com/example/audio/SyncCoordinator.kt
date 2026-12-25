package com.example.audio

import java.util.ArrayDeque

/**
 * Coordinates real-time synchronization, latency catch-up, seek/pause recovery,
 * and RAM-only rolling dialogue context (never written to disk).
 */
class SyncCoordinator(
    private val maxContextLines: Int = 6,
) {
    private val contextWindow = ArrayDeque<String>(maxContextLines)
    private var generationEpoch: Long = 0L
    private var lastQueueDepth: Int = 0
    private var isMediaPaused: Boolean = false
    private var isOffline: Boolean = false

    @Synchronized
    fun currentEpoch(): Long = generationEpoch

    @Synchronized
    fun setMediaPaused(paused: Boolean): Boolean {
        val changed = isMediaPaused != paused
        isMediaPaused = paused
        return changed
    }

    @Synchronized
    fun isPaused(): Boolean = isMediaPaused

    @Synchronized
    fun setOffline(offline: Boolean): Boolean {
        val reconnected = isOffline && !offline
        isOffline = offline
        if (reconnected) {
            // Jump back to current live audio when internet returns
            generationEpoch++
        }
        return reconnected
    }

    @Synchronized
    fun onSeekDetected() {
        // Flush queued stale segments immediately so translation resyncs with the new scene
        generationEpoch++
        contextWindow.clear()
    }

    @Synchronized
    fun onContentBoundaryDetected() {
        contextWindow.clear()
    }

    @Synchronized
    fun updateQueueDepth(depth: Int) {
        lastQueueDepth = depth.coerceAtLeast(0)
    }

    /**
     * Dynamically chooses capture segment duration:
     * normal high-context window when caught up, tighter catch-up window under backlog.
     */
    @Synchronized
    fun recommendedSegmentDurationMs(): Long = when {
        lastQueueDepth >= 3 -> 1600L
        lastQueueDepth == 2 -> 2100L
        else -> 2900L
    }

    /**
     * Gently matches actor speed and adds subtle catch-up acceleration when behind,
     * never sacrificing intelligibility.
     */
    @Synchronized
    fun computePlaybackRate(actorSpeechRate: Float, queueDepth: Int): Float {
        val base = actorSpeechRate.coerceIn(0.85f, 1.25f)
        val catchUpBoost = when {
            queueDepth >= 4 -> 0.16f
            queueDepth >= 2 -> 0.08f
            else -> 0f
        }
        return (base + catchUpBoost).coerceIn(0.85f, 1.35f)
    }

    @Synchronized
    fun appendContextLine(speakerId: String, arabicLine: String) {
        val cleaned = arabicLine.trim()
        if (cleaned.isEmpty()) return
        if (contextWindow.size >= maxContextLines) {
            contextWindow.removeFirst()
        }
        contextWindow.addLast("$speakerId: $cleaned")
    }

    @Synchronized
    fun buildContextPrompt(): String {
        if (contextWindow.isEmpty()) return ""
        return contextWindow.joinToString(separator = "\n")
    }

    @Synchronized
    fun isStale(segmentEpoch: Long): Boolean = segmentEpoch < generationEpoch

    @Synchronized
    fun clearAll() {
        generationEpoch++
        lastQueueDepth = 0
        isMediaPaused = false
        contextWindow.clear()
    }
}
