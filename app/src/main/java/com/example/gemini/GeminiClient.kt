package com.example.gemini

import android.util.Base64
import com.example.audio.AudioCondition
import com.example.data.ArabicDialect
import com.example.data.FemaleVoice
import com.example.data.TranslationSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

sealed class GeminiResult<out T> {
    data class Success<T>(val value: T) : GeminiResult<T>()
    data object InvalidKey : GeminiResult<Nothing>()
    data object NetworkError : GeminiResult<Nothing>()
    data class TransientError(val code: Int, val message: String) : GeminiResult<Nothing>()
}

data class DiscoveredModels(
    val textAudioModel: String,
    val ttsModel: String,
)

/**
 * Direct Gemini REST API client powered strictly by the user's encrypted API key.
 * - Uses x-goog-api-key header (never appends key to URL query params).
 * - Never logs keys, audio payloads, or translated dialogue.
 * - Supports dynamic model discovery, structured audio translation, and female-only TTS.
 */
class GeminiClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(28, TimeUnit.SECONDS)
        .writeTimeout(18, TimeUnit.SECONDS)
        .build(),
) {

    suspend fun validateKeyAndDiscoverModels(apiKey: String): GeminiResult<DiscoveredModels> =
        withContext(Dispatchers.IO) {
            val cleanKey = apiKey.trim()
            if (cleanKey.isEmpty()) return@withContext GeminiResult.InvalidKey

            val request = Request.Builder()
                .url("$BASE_URL/models")
                .header(HEADER_API_KEY, cleanKey)
                .header("Accept", "application/json")
                .get()
                .build()

            try {
                client.newCall(request).execute().use { response ->
                    when (response.code) {
                        200 -> {
                            val body = response.body?.string().orEmpty()
                            val models = parseDiscoveredModels(body)
                            GeminiResult.Success(models)
                        }
                        400, 401, 403 -> GeminiResult.InvalidKey
                        else -> GeminiResult.TransientError(response.code, "http_${response.code}")
                    }
                }
            } catch (_: IOException) {
                GeminiResult.NetworkError
            }
        }

    suspend fun translateAudioChunk(
        apiKey: String,
        modelName: String,
        sequenceId: Long,
        wavBytes: ByteArray,
        dialect: ArabicDialect,
        condition: AudioCondition,
        contextDialogue: String,
        isRetryPass: Boolean = false,
    ): GeminiResult<List<TranslationSegment>> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) return@withContext GeminiResult.InvalidKey

        val audioBase64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
        val systemInstruction = buildTranslationSystemPrompt(dialect, condition, isRetryPass)
        val userPrompt = buildString {
            if (contextDialogue.isNotBlank()) {
                append("سياق الحوار السابق (للفهم والاستمرارية فقط، لا تعيد ترجمته):\n")
                append(contextDialogue)
                append("\n\n")
            }
            append("حلل هذا المقطع الصوتي فقط وأعد النتيجة بصيغة JSON المطلوبة بدقة.")
        }

        val payload = JSONObject().apply {
            put(
                "system_instruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction))),
            )
            put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray()
                            .put(JSONObject().put("text", userPrompt))
                            .put(
                                JSONObject().put(
                                    "inline_data",
                                    JSONObject()
                                        .put("mime_type", "audio/wav")
                                        .put("data", audioBase64),
                                ),
                            ),
                    ),
                ),
            )
            put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.15)
                    .put("responseMimeType", "application/json"),
            )
        }

        val safeModel = sanitizeModelName(modelName, DEFAULT_TEXT_MODEL)
        val request = Request.Builder()
            .url("$BASE_URL/models/$safeModel:generateContent")
            .header(HEADER_API_KEY, cleanKey)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                when (response.code) {
                    200 -> {
                        val jsonText = extractCandidateText(body)
                        val segments = parseTranslationSegments(jsonText, sequenceId)
                        GeminiResult.Success(segments)
                    }
                    401, 403 -> GeminiResult.InvalidKey
                    400 -> {
                        if (isInvalidKeyBody(body)) {
                            GeminiResult.InvalidKey
                        } else {
                            GeminiResult.TransientError(400, "bad_request")
                        }
                    }
                    else -> GeminiResult.TransientError(response.code, "http_${response.code}")
                }
            }
        } catch (_: IOException) {
            GeminiResult.NetworkError
        }
    }

    suspend fun synthesizeFemaleSpeech(
        apiKey: String,
        ttsModelName: String,
        arabicText: String,
        femaleVoice: FemaleVoice,
        dialect: ArabicDialect,
        emotion: String,
        speechRate: Float,
    ): GeminiResult<ByteArray> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) return@withContext GeminiResult.InvalidKey
        val trimmedText = arabicText.trim()
        if (trimmedText.isEmpty()) return@withContext GeminiResult.Success(ByteArray(0))

        // Enforce female-only catalog strictly
        val verifiedVoice = FemaleVoice.fromGeminiName(femaleVoice.geminiVoiceName)
        val stylePrompt = buildTtsDirective(trimmedText, dialect, emotion, speechRate)

        val payload = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", stylePrompt)),
                    ),
                ),
            )
            put(
                "generationConfig",
                JSONObject()
                    .put("responseModalities", JSONArray().put("AUDIO"))
                    .put(
                        "speechConfig",
                        JSONObject().put(
                            "voiceConfig",
                            JSONObject().put(
                                "prebuiltVoiceConfig",
                                JSONObject().put("voiceName", verifiedVoice.geminiVoiceName),
                            ),
                        ),
                    ),
            )
        }

        val safeModel = sanitizeModelName(ttsModelName, DEFAULT_TTS_MODEL)
        val request = Request.Builder()
            .url("$BASE_URL/models/$safeModel:generateContent")
            .header(HEADER_API_KEY, cleanKey)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                when (response.code) {
                    200 -> {
                        val audioBytes = extractInlineAudioBytes(body)
                        if (audioBytes.isEmpty()) {
                            GeminiResult.TransientError(200, "empty_audio")
                        } else {
                            GeminiResult.Success(stripWavHeaderIfPresent(audioBytes))
                        }
                    }
                    401, 403 -> GeminiResult.InvalidKey
                    400 -> {
                        if (isInvalidKeyBody(body)) {
                            GeminiResult.InvalidKey
                        } else {
                            GeminiResult.TransientError(400, "tts_bad_request")
                        }
                    }
                    else -> GeminiResult.TransientError(response.code, "http_${response.code}")
                }
            }
        } catch (_: IOException) {
            GeminiResult.NetworkError
        }
    }

    private fun buildTranslationSystemPrompt(
        dialect: ArabicDialect,
        condition: AudioCondition,
        isRetryPass: Boolean,
    ): String = """
أنت نظام ترجمة ودبلجة فورية احترافي للأفلام والمسلسلات والبث المباشر والإعلانات والأغاني.
مهمتك: تحليل الصوت الداخلي المرفق وترجمته إلى العربية بأعلى دقة وسلاسة.

القواعد الصارمة:
1. اكتشف لغة كل متحدث بصورة مستقلة، واكتشف تغيّر اللغة داخل نفس المشهد.
2. ترجم الكلام إلى: ${dialect.promptInstruction}.
3. اعرض الترجمة العربية فقط. إذا كان الكلام الأصلي بالعربية، أعِد كتابته كما هو بدون دبلجة واجعل isArabic=true.
4. حافظ على أسماء الأشخاص والأماكن والعلامات التجارية والمصطلحات الأجنبية كما هي.
5. عالج المتحدثين المتداخلين وميّز كل متحدث بمعرّف ثابت قدر الإمكان (S1, S2, S3...). لا توجد معالجة خاصة للراوي.
6. ترجم الإعلانات والأغاني والكلام المغنّى قدر الإمكان.
7. تعرّف على الأحداث غير الكلامية المهمة وضع وصفاً عربياً مختصراً في nonSpeechTag مثل: [ضحك] أو [صراخ] أو [موسيقى] أو [تصفيق].
8. لا تختلق أبداً أي كلمات غير مسموعة أو غير واضحة! إذا كان الكلام غير واضح، ضع needsRetry=true وأعِد فقط الأجزاء المؤكدة فعلاً.
9. حالة جودة الصوت الحالية: ${condition.promptHint}
${if (isRetryPass) "ملاحظة: هذه إعادة تحليل لمقطع غامض؛ أعد فقط الجزء الواضح المؤكد دون تخمين." else ""}

أعد JSON فقط بهذا الشكل بدون أي نص إضافي:
{
  "segments": [
    {
      "speakerId": "S1",
      "languageCode": "en",
      "isArabic": false,
      "arabicText": "النص العربي فقط",
      "emotion": "neutral|excited|sad|angry|calm|whisper|urgent",
      "speechRate": 1.0,
      "nonSpeechTag": null,
      "segmentType": "dialogue|song|ad|opening|ending|silence",
      "needsRetry": false,
      "confident": true
    }
  ]
}
إذا كان المقطع صمتاً فقط، أعد {"segments":[]}.
""".trimIndent()

    private fun buildTtsDirective(
        arabicText: String,
        dialect: ArabicDialect,
        emotion: String,
        speechRate: Float,
    ): String {
        val emotionLabel = when (emotion.lowercase()) {
            "excited" -> "بحماس وحيوية"
            "sad" -> "بنبرة حزينة ومتأثرة"
            "angry" -> "بنبرة غاضبة وحازمة"
            "calm" -> "بهدوء وسكينة"
            "whisper" -> "بصوت منخفض هامس"
            "urgent" -> "بنبرة سريعة ومستعجلة"
            else -> "بنبرة طبيعية ومعبّرة"
        }
        val paceLabel = when {
            speechRate >= 1.2f -> "بإيقاع سريع"
            speechRate <= 0.88f -> "بإيقاع هادئ وبطيء قليلاً"
            else -> "بإيقاع متوازن وطبيعي"
        }
        return "اقرئي النص التالي بصوت نسائي طبيعي $emotionLabel و$paceLabel حسب أسلوب ${dialect.displayName} دون إضافة أي كلمات أخرى:\n$arabicText"
    }

    internal fun parseDiscoveredModels(responseBody: String): DiscoveredModels {
        val names = mutableListOf<String>()
        runCatching {
            val arr = JSONObject(responseBody).optJSONArray("models") ?: return@runCatching
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val rawName = obj.optString("name").removePrefix("models/")
                val methods = obj.optJSONArray("supportedGenerationMethods")
                val supportsGenerate = if (methods == null) {
                    true
                } else {
                    (0 until methods.length()).any { methods.optString(it) == "generateContent" }
                }
                if (supportsGenerate && rawName.isNotBlank()) {
                    names.add(rawName)
                }
            }
        }

        val preferredText = listOf(
            "gemini-2.5-flash",
            "gemini-3.5-flash",
            "gemini-2.5-pro",
            "gemini-2.0-flash",
        ).firstOrNull { it in names }
            ?: names.firstOrNull {
                it.contains("gemini") && it.contains("flash") && !it.contains("tts") && !it.contains("image") && !it.contains("lite")
            }
            ?: names.firstOrNull { it.contains("gemini") && !it.contains("tts") && !it.contains("image") }
            ?: DEFAULT_TEXT_MODEL

        val preferredTts = listOf(
            "gemini-3.8-flash-tts",
            "gemini-2.5-flash-preview-tts",
            "gemini-2.5-pro-preview-tts",
        ).firstOrNull { it in names }
            ?: names.firstOrNull { it.contains("tts") && it.contains("flash") }
            ?: names.firstOrNull { it.contains("tts") }
            ?: DEFAULT_TTS_MODEL

        return DiscoveredModels(textAudioModel = preferredText, ttsModel = preferredTts)
    }

    internal fun parseTranslationSegments(
        jsonText: String,
        sequenceId: Long,
    ): List<TranslationSegment> {
        val cleaned = jsonText
            .trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        if (cleaned.isEmpty()) return emptyList()

        return runCatching {
            val root = JSONObject(cleaned)
            val arr = root.optJSONArray("segments") ?: return@runCatching emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val arabicText = obj.optString("arabicText").trim()
                    val nonSpeechTag = if (obj.isNull("nonSpeechTag")) {
                        null
                    } else {
                        obj.optString("nonSpeechTag").trim().ifEmpty { null }
                    }
                    val segmentType = obj.optString("segmentType", "dialogue").lowercase()
                    if (segmentType == "silence" && arabicText.isEmpty() && nonSpeechTag == null) {
                        continue
                    }
                    if (arabicText.isEmpty() && nonSpeechTag == null && !obj.optBoolean("needsRetry", false)) {
                        continue
                    }
                    val rawLang = obj.optString("languageCode", "und").lowercase()
                    val isArabic = obj.optBoolean("isArabic", rawLang.startsWith("ar"))
                    add(
                        TranslationSegment(
                            sequenceId = sequenceId,
                            speakerId = obj.optString("speakerId", "S1").ifBlank { "S1" },
                            languageCode = rawLang,
                            isArabic = isArabic,
                            arabicText = arabicText,
                            emotion = obj.optString("emotion", "neutral").lowercase(),
                            speechRate = obj.optDouble("speechRate", 1.0).toFloat().coerceIn(0.8f, 1.4f),
                            nonSpeechTag = nonSpeechTag,
                            segmentType = segmentType,
                            needsRetry = obj.optBoolean("needsRetry", false),
                            confident = obj.optBoolean("confident", true),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun extractCandidateText(responseBody: String): String = runCatching {
        val parts = JSONObject(responseBody)
            .optJSONArray("candidates")
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts") ?: return@runCatching ""
        buildString {
            for (i in 0 until parts.length()) {
                val t = parts.optJSONObject(i)?.optString("text").orEmpty()
                if (t.isNotEmpty()) append(t)
            }
        }
    }.getOrDefault("")

    private fun extractInlineAudioBytes(responseBody: String): ByteArray = runCatching {
        val parts = JSONObject(responseBody)
            .optJSONArray("candidates")
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts") ?: return@runCatching ByteArray(0)
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            val inline = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data") ?: continue
            val data = inline.optString("data")
            if (data.isNotBlank()) {
                return@runCatching Base64.decode(data, Base64.DEFAULT)
            }
        }
        ByteArray(0)
    }.getOrDefault(ByteArray(0))

    /** Strips 44-byte RIFF/WAV header if returned by unary TTS response so AudioTrack gets pure PCM16. */
    private fun stripWavHeaderIfPresent(bytes: ByteArray): ByteArray {
        if (bytes.size > 44 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte()
        ) {
            // Find "data" chunk offset safely
            var idx = 12
            while (idx + 8 < bytes.size) {
                val isData = bytes[idx] == 'd'.code.toByte() &&
                    bytes[idx + 1] == 'a'.code.toByte() &&
                    bytes[idx + 2] == 't'.code.toByte() &&
                    bytes[idx + 3] == 'a'.code.toByte()
                val chunkSize = ByteBuffer.wrap(bytes, idx + 4, 4)
                    .order(ByteOrder.LITTLE_ENDIAN).int
                if (isData) {
                    val start = idx + 8
                    val end = (start + chunkSize).coerceAtMost(bytes.size)
                    return if (end > start) bytes.copyOfRange(start, end) else bytes.copyOfRange(44, bytes.size)
                }
                if (chunkSize < 0) break
                idx += 8 + chunkSize
            }
            return bytes.copyOfRange(44, bytes.size)
        }
        return bytes
    }

    private fun isInvalidKeyBody(body: String): Boolean {
        val lower = body.lowercase()
        return lower.contains("api key not valid") ||
            lower.contains("api_key_invalid") ||
            lower.contains("expired") ||
            lower.contains("invalid api key")
    }

    private fun sanitizeModelName(model: String, fallback: String): String {
        val clean = model.trim().removePrefix("models/")
        return if (clean.matches(Regex("^[a-zA-Z0-9._-]+$"))) clean else fallback
    }

    companion object {
        private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
        private const val HEADER_API_KEY = "x-goog-api-key"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        const val DEFAULT_TEXT_MODEL = "gemini-2.5-flash"
        const val DEFAULT_TTS_MODEL = "gemini-2.5-flash-preview-tts"
    }
}
