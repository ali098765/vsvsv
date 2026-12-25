package com.example

import com.example.audio.SyncCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncCoordinatorTest {

    @Test
    fun `tightens segment duration and speeds playback smoothly under backlog`() {
        val coordinator = SyncCoordinator()
        assertEquals(2900L, coordinator.recommendedSegmentDurationMs())

        coordinator.updateQueueDepth(2)
        assertEquals(2100L, coordinator.recommendedSegmentDurationMs())

        coordinator.updateQueueDepth(4)
        assertEquals(1600L, coordinator.recommendedSegmentDurationMs())

        val normalSpeed = coordinator.computePlaybackRate(actorSpeechRate = 1.0f, queueDepth = 0)
        val catchUpSpeed = coordinator.computePlaybackRate(actorSpeechRate = 1.0f, queueDepth = 4)
        assertTrue(catchUpSpeed > normalSpeed)
        assertTrue(catchUpSpeed <= 1.35f)
    }

    @Test
    fun `seek and reconnect invalidate stale epochs and clear context on seek`() {
        val coordinator = SyncCoordinator(maxContextLines = 3)
        val initialEpoch = coordinator.currentEpoch()
        coordinator.appendContextLine("S1", "مرحباً")
        coordinator.appendContextLine("S2", "أهلاً")
        assertTrue(coordinator.buildContextPrompt().contains("مرحباً"))

        coordinator.onSeekDetected()
        assertTrue(coordinator.isStale(initialEpoch))
        assertEquals("", coordinator.buildContextPrompt())

        val afterSeekEpoch = coordinator.currentEpoch()
        assertFalse(coordinator.setOffline(true))
        assertTrue(coordinator.setOffline(false)) // reconnected
        assertTrue(coordinator.isStale(afterSeekEpoch))
    }

    @Test
    fun `context window stays strictly bounded in RAM and clears on stop`() {
        val coordinator = SyncCoordinator(maxContextLines = 2)
        coordinator.appendContextLine("S1", "السطر الأول")
        coordinator.appendContextLine("S2", "السطر الثاني")
        coordinator.appendContextLine("S1", "السطر الثالث")

        val prompt = coordinator.buildContextPrompt()
        assertFalse(prompt.contains("الأول"))
        assertTrue(prompt.contains("الثاني"))
        assertTrue(prompt.contains("الثالث"))

        coordinator.clearAll()
        assertEquals("", coordinator.buildContextPrompt())
    }
}
