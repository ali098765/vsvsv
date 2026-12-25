package com.example.data

enum class ArabicDialect(
    val code: String,
    val displayName: String,
    val promptInstruction: String,
    val samplePhrase: String,
) {
    MSA(
        code = "msa",
        displayName = "الفصحى",
        promptInstruction = "Modern Standard Arabic (العربية الفصحى السلسة والطبيعية المناسبة للأفلام والمسلسلات)",
        samplePhrase = "مرحباً بك، هذا الصوت مخصص للدبلجة الفورية باللغة العربية الفصحى بوضوح وهدوء.",
    ),
    GULF(
        code = "gulf",
        displayName = "الخليجية",
        promptInstruction = "Natural Gulf Arabic dialect (اللهجة الخليجية البيضاء المفهومة والطبيعية)",
        samplePhrase = "يا هلا وغلا، هذا الصوت جاهز للدبلجة الفورية باللهجة الخليجية بشكل طبيعي وسلس.",
    ),
    EGYPTIAN(
        code = "egyptian",
        displayName = "المصرية",
        promptInstruction = "Natural Egyptian Arabic dialect (اللهجة المصرية العامية الطبيعية الواضحة)",
        samplePhrase = "أهلاً بيك، ده الصوت الجاهز للدبلجة الفورية باللهجة المصرية بطريقة طبيعية وواضحة.",
    ),
    LEVANTINE(
        code = "levantine",
        displayName = "الشامية",
        promptInstruction = "Natural Levantine Arabic dialect (اللهجة الشامية البيضاء الطبيعية)",
        samplePhrase = "أهلاً وسهلاً، هاد الصوت جاهز للدبلجة الفورية باللهجة الشامية بكل سلاسة ووضوح.",
    ),
    MAGHREBI(
        code = "maghrebi",
        displayName = "المغاربية",
        promptInstruction = "Accessible Maghrebi Arabic dialect (اللهجة المغاربية الواضحة والمفهومة عربياً)",
        samplePhrase = "مرحبا بيك، هاد الصوت واجد للدبلجة الفورية بلهجة مغاربية واضحة ومفهومة.",
    ),
    IRAQI(
        code = "iraqi",
        displayName = "العراقية",
        promptInstruction = "Natural Iraqi Arabic dialect (اللهجة العراقية البيضاء الطبيعية)",
        samplePhrase = "هلا بيكم، هذا الصوت جاهز للدبلجة الفورية باللهجة العراقية بشكل طبيعي وحلو.",
    );

    companion object {
        fun fromCode(code: String?): ArabicDialect =
            entries.firstOrNull { it.code == code } ?: MSA
    }
}

/**
 * Verified female-only prebuilt Gemini TTS voice catalog.
 * Only female voices are permitted by product requirements.
 */
data class FemaleVoice(
    val geminiVoiceName: String,
    val arabicName: String,
    val toneLabel: String,
) {
    companion object {
        val CATALOG: List<FemaleVoice> = listOf(
            FemaleVoice("Kore", "ليلى", "رزين وواثق"),
            FemaleVoice("Aoede", "نور", "دافئ وطبيعي"),
            FemaleVoice("Leda", "ريم", "شاب وحيوي"),
            FemaleVoice("Zephyr", "سارة", "مشرق وواضح"),
            FemaleVoice("Callirrhoe", "منى", "لطيف وسلس"),
            FemaleVoice("Autonoe", "دانة", "مبهج وصافٍ"),
            FemaleVoice("Despina", "هالة", "ناعم وهادئ"),
            FemaleVoice("Erinome", "رنا", "واضح ودقيق"),
            FemaleVoice("Laomedeia", "جنى", "متفائل ونشيط"),
            FemaleVoice("Achernar", "سلمى", "رقيق ودافئ"),
            FemaleVoice("Gacrux", "نجوى", "ناضج ومتزن"),
            FemaleVoice("Vindemiatrix", "عبير", "حنون ومريح"),
            FemaleVoice("Sulafat", "ميرا", "دافئ وعميق"),
        )

        val DEFAULT: FemaleVoice = CATALOG.first()

        fun fromGeminiName(name: String?): FemaleVoice =
            CATALOG.firstOrNull { it.geminiVoiceName == name } ?: DEFAULT
    }
}

data class OverlaySettings(
    /** Normalized center X position (0f..1f of usable screen width) for portrait/landscape adaptation. */
    val xFraction: Float = 0.5f,
    /** Normalized top/center Y position (0f..1f of usable screen height). */
    val yFraction: Float = 0.80f,
    /** Normalized width (0.45f..0.98f of screen width). */
    val widthFraction: Float = 0.88f,
    /** Preferred height in dp (64..180 dp, adapts cleanly to font size). */
    val heightDp: Float = 90f,
    /** Background opacity (0.15f..1.0f). Higher = darker solid black. */
    val backgroundOpacity: Float = 0.86f,
    /** Subtitle font size in sp (14f..32f). */
    val fontSizeSp: Float = 19f,
) {
    fun clamped(): OverlaySettings = copy(
        xFraction = xFraction.coerceIn(0.05f, 0.95f),
        yFraction = yFraction.coerceIn(0.05f, 0.95f),
        widthFraction = widthFraction.coerceIn(0.45f, 0.98f),
        heightDp = heightDp.coerceIn(64f, 180f),
        backgroundOpacity = backgroundOpacity.coerceIn(0.15f, 1.0f),
        fontSizeSp = fontSizeSp.coerceIn(14f, 32f),
    )
}

data class UserSettings(
    val dialect: ArabicDialect = ArabicDialect.MSA,
    val primaryVoiceName: String = FemaleVoice.DEFAULT.geminiVoiceName,
    val dubbingVolume: Float = 0.90f,
    /** 0f = keep original louder, 0.5f = balanced, 1f = prioritize dubbing clarity. */
    val audioBalance: Float = 0.55f,
    val overlay: OverlaySettings = OverlaySettings(),
    val preferredTextModel: String = "gemini-2.5-flash",
    val preferredTtsModel: String = "gemini-2.5-flash-preview-tts",
)

enum class ServiceStatus {
    STOPPED,
    STARTING,
    RUNNING,
    WAITING_CAPTURABLE_APP,
    RECONNECTING,
    PAUSED_MEDIA,
    API_KEY_INVALID,
}

data class TranslationSegment(
    val sequenceId: Long,
    val speakerId: String,
    val languageCode: String,
    val isArabic: Boolean,
    val arabicText: String,
    val emotion: String,
    val speechRate: Float,
    val nonSpeechTag: String?,
    val segmentType: String,
    val needsRetry: Boolean,
    val confident: Boolean,
) {
    fun displayText(): String {
        val tag = nonSpeechTag?.trim().orEmpty()
        val body = arabicText.trim()
        return when {
            body.isNotEmpty() && tag.isNotEmpty() -> "$tag $body"
            body.isNotEmpty() -> body
            tag.isNotEmpty() -> tag
            else -> ""
        }
    }
}

sealed class ApiKeyStatus {
    data object Missing : ApiKeyStatus()
    data class Valid(val maskedKey: String) : ApiKeyStatus()
    data class Invalid(val maskedKey: String?) : ApiKeyStatus()
}

sealed class KeySaveResult {
    data class Saved(val maskedKey: String, val textModel: String, val ttsModel: String) : KeySaveResult()
    data object Empty : KeySaveResult()
    data object Offline : KeySaveResult()
    data object Invalid : KeySaveResult()
}

sealed class UpdateCheckState {
    data object Idle : UpdateCheckState()
    data object Checking : UpdateCheckState()
    data object UpToDate : UpdateCheckState()
    data class Available(val latestVersion: String, val releaseUrl: String) : UpdateCheckState()
    data object Unavailable : UpdateCheckState()
}
