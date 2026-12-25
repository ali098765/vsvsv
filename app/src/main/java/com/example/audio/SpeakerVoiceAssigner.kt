package com.example.audio

import com.example.data.FemaleVoice
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Maintains consistent female voice assignment per detected speaker across a movie or episode.
 * - Uses ONLY verified female Gemini TTS voices.
 * - Keeps the same female voice for each speaker throughout the movie.
 * - Falls back to the user's selected primary female voice if speaker ID is unknown.
 * - Supports live primary voice switching without stopping translation.
 * - No special narrator handling; all speakers are treated uniformly.
 */
class SpeakerVoiceAssigner(
    initialPrimaryVoice: String = FemaleVoice.DEFAULT.geminiVoiceName,
) {
    private val mutex = Mutex()
    private var primaryVoiceName: String = FemaleVoice.fromGeminiName(initialPrimaryVoice).geminiVoiceName
    private val assignments = LinkedHashMap<String, String>()

    fun updatePrimaryVoiceSync(voiceName: String) {
        val validated = FemaleVoice.fromGeminiName(voiceName).geminiVoiceName
        synchronized(this) {
            val previousPrimary = primaryVoiceName
            primaryVoiceName = validated
            // Update the primary speaker (if mapped to the old default) live on the next segment.
            val firstSpeaker = assignments.entries.firstOrNull { it.value == previousPrimary }
            if (firstSpeaker != null) {
                assignments[firstSpeaker.key] = validated
            }
        }
    }

    suspend fun assignVoice(speakerId: String?): FemaleVoice = mutex.withLock {
        synchronized(this) {
            val normalized = normalizeSpeakerId(speakerId)
            if (normalized == null) {
                return FemaleVoice.fromGeminiName(primaryVoiceName)
            }
            val existing = assignments[normalized]
            if (existing != null) {
                return FemaleVoice.fromGeminiName(existing)
            }
            val chosen = if (assignments.isEmpty()) {
                primaryVoiceName
            } else {
                val usedVoices = assignments.values.toSet()
                FemaleVoice.CATALOG.firstOrNull { it.geminiVoiceName !in usedVoices }?.geminiVoiceName
                    ?: FemaleVoice.CATALOG[assignments.size % FemaleVoice.CATALOG.size].geminiVoiceName
            }
            assignments[normalized] = chosen
            return FemaleVoice.fromGeminiName(chosen)
        }
    }

    fun getAssignedVoiceName(speakerId: String?): String {
        val normalized = normalizeSpeakerId(speakerId) ?: return primaryVoiceName
        return synchronized(this) {
            assignments[normalized] ?: primaryVoiceName
        }
    }

    fun shouldDub(isArabic: Boolean, arabicText: String): Boolean {
        if (isArabic) return false
        val cleaned = arabicText.trim()
        if (cleaned.isEmpty()) return false
        // Skip pure non-speech tags like [موسيقى] or [ضحك]
        if (cleaned.startsWith("[") && cleaned.endsWith("]")) return false
        return true
    }

    fun reset() {
        synchronized(this) {
            assignments.clear()
        }
    }

    private fun normalizeSpeakerId(raw: String?): String? {
        val trimmed = raw?.trim()?.uppercase().orEmpty()
        if (trimmed.isEmpty() || trimmed == "UNKNOWN" || trimmed == "NONE" || trimmed == "?") {
            return null
        }
        return trimmed
    }
}
