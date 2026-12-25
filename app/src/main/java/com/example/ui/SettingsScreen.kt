package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ApiKeyStatus
import com.example.data.ArabicDialect
import com.example.data.FemaleVoice
import com.example.data.KeySaveResult
import com.example.data.UpdateCheckState
import com.example.data.UserSettings
import com.example.ui.theme.MutedGray
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianCardElevated
import com.example.ui.theme.PureWhite
import com.example.ui.theme.RoyalPurple
import com.example.ui.theme.SoftLavender
import com.example.ui.theme.StatusOffline
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.SubtleGray
import kotlin.math.roundToInt

/**
 * Simple, clear, Arabic RTL Settings Screen.
 * Contains NO translation history, NO audio log, NO API usage metrics, NO data-saver toggle.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: UserSettings,
    isOnline: Boolean,
    apiKeyStatus: ApiKeyStatus,
    keyEditorState: KeyEditorState,
    playingSampleVoice: String?,
    loadingSampleVoice: String?,
    updateState: UpdateCheckState,
    showUpdateDialog: Boolean,
    onBack: () -> Unit,
    onSaveApiKey: (String) -> Unit,
    onClearKeyFeedback: () -> Unit,
    onSelectDialect: (ArabicDialect) -> Unit,
    onSelectVoice: (FemaleVoice) -> Unit,
    onPlaySample: (FemaleVoice) -> Unit,
    onFontSizeChange: (Float) -> Unit,
    onOpacityChange: (Float) -> Unit,
    onDubbingVolumeChange: (Float) -> Unit,
    onAudioBalanceChange: (Float) -> Unit,
    onOpenUpdateUrl: (String) -> Unit,
    onDismissUpdateDialog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    var keyInput by remember { mutableStateOf("") }
    var revealKeyWhileTyping by remember { mutableStateOf(false) }

    val scrollState = rememberScrollState()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBlack),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .widthIn(max = 640.dp)
                .align(Alignment.TopCenter),
        ) {
            // Top bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("settings_back_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.settings_back_desc),
                        tint = PureWhite,
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = PureWhite,
                )
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 18.dp, vertical = 8.dp),
            ) {
                // 1. Internet status (متصل / غير متصل)
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = ObsidianCard,
                    border = BorderStroke(1.dp, ObsidianBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("connection_status_card"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (isOnline) Icons.Rounded.Wifi else Icons.Rounded.WifiOff,
                                contentDescription = null,
                                tint = if (isOnline) StatusOnline else StatusOffline,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = stringResource(R.string.settings_connection_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = PureWhite,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(if (isOnline) StatusOnline else StatusOffline),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(
                                    if (isOnline) R.string.status_online else R.string.status_offline,
                                ),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isOnline) StatusOnline else StatusOffline,
                                modifier = Modifier.testTag("connection_status_text"),
                            )
                        }
                    }
                }

                // 2. Single encrypted Gemini API Key
                SettingsSectionCard(
                    title = stringResource(R.string.settings_api_section),
                    icon = Icons.Rounded.Key,
                ) {
                    val statusColor = when (apiKeyStatus) {
                        is ApiKeyStatus.Valid -> StatusOnline
                        is ApiKeyStatus.Invalid -> StatusOffline
                        is ApiKeyStatus.Missing -> StatusWarning
                    }
                    val statusText = when (apiKeyStatus) {
                        is ApiKeyStatus.Valid ->
                            "${stringResource(R.string.settings_api_valid)}  (${apiKeyStatus.maskedKey})"
                        is ApiKeyStatus.Invalid ->
                            stringResource(R.string.settings_api_invalid)
                        is ApiKeyStatus.Missing ->
                            stringResource(R.string.settings_api_missing)
                    }
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = statusColor,
                        modifier = Modifier
                            .padding(bottom = 12.dp)
                            .testTag("api_key_status_text"),
                    )

                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = {
                            keyInput = it
                            onClearKeyFeedback()
                        },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.settings_api_hint),
                                color = SubtleGray,
                            )
                        },
                        singleLine = true,
                        visualTransformation = if (revealKeyWhileTyping) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            val visDesc = stringResource(R.string.cd_toggle_key_visibility)
                            IconButton(
                                onClick = { revealKeyWhileTyping = !revealKeyWhileTyping },
                                modifier = Modifier.semantics { contentDescription = visDesc },
                            ) {
                                Icon(
                                    imageVector = if (revealKeyWhileTyping) {
                                        Icons.Rounded.VisibilityOff
                                    } else {
                                        Icons.Rounded.Visibility
                                    },
                                    contentDescription = null,
                                    tint = MutedGray,
                                )
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = RoyalPurple,
                            unfocusedBorderColor = ObsidianBorder,
                            focusedTextColor = PureWhite,
                            unfocusedTextColor = PureWhite,
                            cursorColor = SoftLavender,
                            focusedContainerColor = ObsidianCardElevated,
                            unfocusedContainerColor = ObsidianCardElevated,
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("api_key_input"),
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            onSaveApiKey(keyInput)
                            keyInput = ""
                            revealKeyWhileTyping = false
                        },
                        enabled = !keyEditorState.isChecking,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = RoyalPurple,
                            contentColor = PureWhite,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("save_api_key_button"),
                    ) {
                        if (keyEditorState.isChecking) {
                            CircularProgressIndicator(
                                color = PureWhite,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = stringResource(R.string.settings_api_checking))
                        } else {
                            Text(
                                text = stringResource(
                                    if (apiKeyStatus is ApiKeyStatus.Valid) {
                                        R.string.settings_api_replace
                                    } else {
                                        R.string.settings_api_save
                                    },
                                ),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }

                    keyEditorState.lastResult?.let { result ->
                        val (msg, color) = when (result) {
                            is KeySaveResult.Saved ->
                                stringResource(R.string.settings_api_valid) to StatusOnline
                            is KeySaveResult.Invalid ->
                                stringResource(R.string.settings_api_invalid) to StatusOffline
                            is KeySaveResult.Offline ->
                                stringResource(R.string.settings_api_offline) to StatusWarning
                            is KeySaveResult.Empty ->
                                stringResource(R.string.settings_api_empty) to StatusWarning
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = color,
                            modifier = Modifier.testTag("api_key_feedback_text"),
                        )
                    }
                }

                // 3. Arabic Dialect selection
                SettingsSectionCard(
                    title = stringResource(R.string.settings_dialect_section),
                    icon = Icons.Rounded.Language,
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ArabicDialect.entries.forEach { dialect ->
                            val selected = settings.dialect == dialect
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectDialect(dialect) },
                                label = {
                                    Text(
                                        text = dialect.displayName,
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = RoyalPurple,
                                    selectedLabelColor = PureWhite,
                                    containerColor = ObsidianCardElevated,
                                    labelColor = MutedGray,
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = selected,
                                    borderColor = ObsidianBorder,
                                    selectedBorderColor = RoyalPurple,
                                ),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("dialect_chip_${dialect.code}"),
                            )
                        }
                    }
                }

                // 4. Female-only Dubbing Voices with Sample Preview
                SettingsSectionCard(
                    title = stringResource(R.string.settings_voice_section),
                    icon = Icons.Rounded.RecordVoiceOver,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FemaleVoice.CATALOG.forEach { voice ->
                            FemaleVoiceRow(
                                voice = voice,
                                isSelected = settings.primaryVoiceName == voice.geminiVoiceName,
                                isPlaying = playingSampleVoice == voice.geminiVoiceName,
                                isLoading = loadingSampleVoice == voice.geminiVoiceName,
                                onSelect = { onSelectVoice(voice) },
                                onToggleSample = { onPlaySample(voice) },
                            )
                        }
                    }
                }

                // 5. Floating Overlay Appearance (Font Size & Transparency + Live Preview)
                SettingsSectionCard(
                    title = stringResource(R.string.settings_overlay_section),
                    icon = Icons.Rounded.PictureInPictureAlt,
                ) {
                    OverlayLivePreview(overlay = settings.overlay)
                    Spacer(modifier = Modifier.height(14.dp))
                    SettingsSliderRow(
                        label = stringResource(R.string.settings_font_size),
                        valueText = "${settings.overlay.fontSizeSp.roundToInt()}",
                        value = settings.overlay.fontSizeSp,
                        valueRange = 14f..32f,
                        onValueChange = onFontSizeChange,
                        testTag = "overlay_font_slider",
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingsSliderRow(
                        label = stringResource(R.string.settings_transparency),
                        valueText = "${(settings.overlay.backgroundOpacity * 100f).roundToInt()}%",
                        value = settings.overlay.backgroundOpacity,
                        valueRange = 0.15f..1.0f,
                        onValueChange = onOpacityChange,
                        testTag = "overlay_opacity_slider",
                    )
                }

                // 6. Audio & Dubbing Balance
                SettingsSectionCard(
                    title = stringResource(R.string.settings_audio_section),
                    icon = Icons.Rounded.VolumeUp,
                ) {
                    SettingsSliderRow(
                        label = stringResource(R.string.settings_dubbing_volume),
                        valueText = "${(settings.dubbingVolume * 100f).roundToInt()}%",
                        value = settings.dubbingVolume,
                        valueRange = 0f..1f,
                        onValueChange = onDubbingVolumeChange,
                        testTag = "dubbing_volume_slider",
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    val balanceText = when {
                        settings.audioBalance < 0.35f -> stringResource(R.string.settings_balance_original)
                        settings.audioBalance > 0.65f -> stringResource(R.string.settings_balance_dub)
                        else -> stringResource(R.string.settings_balance_balanced)
                    }
                    SettingsSliderRow(
                        label = stringResource(R.string.settings_audio_balance),
                        valueText = balanceText,
                        value = settings.audioBalance,
                        valueRange = 0f..1f,
                        onValueChange = onAudioBalanceChange,
                        testTag = "audio_balance_slider",
                    )
                }

                // 7. App Updates (never auto-installs without user consent)
                SettingsSectionCard(
                    title = stringResource(R.string.settings_updates_section),
                    icon = Icons.Rounded.SystemUpdate,
                ) {
                    val (updateMsg, updateColor) = when (updateState) {
                        is UpdateCheckState.Checking ->
                            stringResource(R.string.settings_updates_checking) to MutedGray
                        is UpdateCheckState.Available ->
                            "${stringResource(R.string.settings_updates_available)} (${updateState.latestVersion})" to StatusOnline
                        is UpdateCheckState.Unavailable ->
                            stringResource(R.string.settings_updates_unavailable) to StatusWarning
                        else ->
                            stringResource(R.string.settings_updates_uptodate) to SoftLavender
                    }
                    Text(
                        text = updateMsg,
                        style = MaterialTheme.typography.bodyMedium,
                        color = updateColor,
                    )
                    if (updateState is UpdateCheckState.Available) {
                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(onClick = { onOpenUpdateUrl(updateState.releaseUrl) }) {
                            Text(
                                text = stringResource(R.string.settings_updates_open),
                                color = SoftLavender,
                            )
                        }
                    }
                }

                // 8. Local storage & zero-backup notice
                SettingsSectionCard(
                    title = stringResource(R.string.settings_privacy_section),
                    icon = Icons.Rounded.Lock,
                ) {
                    Text(
                        text = stringResource(R.string.settings_privacy_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedGray,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.settings_no_history_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = SoftLavender,
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }

    if (showUpdateDialog && updateState is UpdateCheckState.Available) {
        AlertDialog(
            onDismissRequest = onDismissUpdateDialog,
            containerColor = ObsidianCardElevated,
            title = {
                Text(
                    text = stringResource(R.string.update_dialog_title),
                    color = PureWhite,
                )
            },
            text = {
                Text(
                    text = "${stringResource(R.string.settings_updates_available)} (${updateState.latestVersion})",
                    color = MutedGray,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDismissUpdateDialog()
                        onOpenUpdateUrl(updateState.releaseUrl)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RoyalPurple),
                ) {
                    Text(stringResource(R.string.update_dialog_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissUpdateDialog) {
                    Text(stringResource(R.string.update_dialog_dismiss), color = SoftLavender)
                }
            },
        )
    }
}
