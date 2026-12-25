package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.sadaSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "sada_local_settings",
)

/**
 * Strictly local settings repository.
 * Stores ONLY user preferences (voice, dialect, overlay layout/style, audio balance, model names).
 * Never stores translation history, audio recordings, or API usage data.
 */
class SettingsRepository(private val context: Context) {

    val settingsFlow: Flow<UserSettings> = context.sadaSettingsDataStore.data.map { prefs ->
        val overlay = OverlaySettings(
            xFraction = prefs[KEY_OVERLAY_X] ?: 0.5f,
            yFraction = prefs[KEY_OVERLAY_Y] ?: 0.80f,
            widthFraction = prefs[KEY_OVERLAY_W] ?: 0.88f,
            heightDp = prefs[KEY_OVERLAY_H_DP] ?: 90f,
            backgroundOpacity = prefs[KEY_OVERLAY_ALPHA] ?: 0.86f,
            fontSizeSp = prefs[KEY_OVERLAY_FONT_SP] ?: 19f,
        ).clamped()

        UserSettings(
            dialect = ArabicDialect.fromCode(prefs[KEY_DIALECT]),
            primaryVoiceName = FemaleVoice.fromGeminiName(prefs[KEY_VOICE]).geminiVoiceName,
            dubbingVolume = (prefs[KEY_DUB_VOLUME] ?: 0.90f).coerceIn(0f, 1f),
            audioBalance = (prefs[KEY_AUDIO_BALANCE] ?: 0.55f).coerceIn(0f, 1f),
            overlay = overlay,
            preferredTextModel = prefs[KEY_TEXT_MODEL] ?: "gemini-2.5-flash",
            preferredTtsModel = prefs[KEY_TTS_MODEL] ?: "gemini-2.5-flash-preview-tts",
        )
    }

    suspend fun currentSettings(): UserSettings = settingsFlow.first()

    suspend fun setDialect(dialect: ArabicDialect) {
        context.sadaSettingsDataStore.edit { it[KEY_DIALECT] = dialect.code }
    }

    suspend fun setPrimaryVoice(voice: FemaleVoice) {
        context.sadaSettingsDataStore.edit { it[KEY_VOICE] = voice.geminiVoiceName }
    }

    suspend fun setDubbingVolume(volume: Float) {
        context.sadaSettingsDataStore.edit { it[KEY_DUB_VOLUME] = volume.coerceIn(0f, 1f) }
    }

    suspend fun setAudioBalance(balance: Float) {
        context.sadaSettingsDataStore.edit { it[KEY_AUDIO_BALANCE] = balance.coerceIn(0f, 1f) }
    }

    suspend fun setOverlayFontSize(fontSizeSp: Float) {
        context.sadaSettingsDataStore.edit { it[KEY_OVERLAY_FONT_SP] = fontSizeSp.coerceIn(14f, 32f) }
    }

    suspend fun setOverlayOpacity(opacity: Float) {
        context.sadaSettingsDataStore.edit { it[KEY_OVERLAY_ALPHA] = opacity.coerceIn(0.15f, 1.0f) }
    }

    suspend fun saveOverlayGeometry(
        xFraction: Float,
        yFraction: Float,
        widthFraction: Float,
        heightDp: Float,
    ) {
        context.sadaSettingsDataStore.edit {
            it[KEY_OVERLAY_X] = xFraction.coerceIn(0.05f, 0.95f)
            it[KEY_OVERLAY_Y] = yFraction.coerceIn(0.05f, 0.95f)
            it[KEY_OVERLAY_W] = widthFraction.coerceIn(0.45f, 0.98f)
            it[KEY_OVERLAY_H_DP] = heightDp.coerceIn(64f, 180f)
        }
    }

    suspend fun savePreferredModels(textModel: String, ttsModel: String) {
        context.sadaSettingsDataStore.edit {
            it[KEY_TEXT_MODEL] = textModel
            it[KEY_TTS_MODEL] = ttsModel
        }
    }

    companion object {
        private val KEY_DIALECT = stringPreferencesKey("dialect_code")
        private val KEY_VOICE = stringPreferencesKey("female_voice_name")
        private val KEY_DUB_VOLUME = floatPreferencesKey("dubbing_volume")
        private val KEY_AUDIO_BALANCE = floatPreferencesKey("audio_balance")
        private val KEY_OVERLAY_X = floatPreferencesKey("overlay_x_fraction")
        private val KEY_OVERLAY_Y = floatPreferencesKey("overlay_y_fraction")
        private val KEY_OVERLAY_W = floatPreferencesKey("overlay_width_fraction")
        private val KEY_OVERLAY_H_DP = floatPreferencesKey("overlay_height_dp")
        private val KEY_OVERLAY_ALPHA = floatPreferencesKey("overlay_bg_opacity")
        private val KEY_OVERLAY_FONT_SP = floatPreferencesKey("overlay_font_sp")
        private val KEY_TEXT_MODEL = stringPreferencesKey("gemini_text_model")
        private val KEY_TTS_MODEL = stringPreferencesKey("gemini_tts_model")
    }
}
