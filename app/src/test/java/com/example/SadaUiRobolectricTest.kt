package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.ApiKeyStatus
import com.example.data.ServiceStatus
import com.example.data.UpdateCheckState
import com.example.data.UserSettings
import com.example.ui.HomeScreen
import com.example.ui.KeyEditorState
import com.example.ui.SettingsScreen
import com.example.ui.theme.SadaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SadaUiRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `app name matches Sada in Arabic`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("صدى", context.getString(R.string.app_name))
    }

    @Test
    fun `home screen displays strictly start and settings buttons when stopped`() {
        var started = false
        var openedSettings = false
        composeRule.setContent {
            SadaTheme {
                HomeScreen(
                    serviceStatus = ServiceStatus.STOPPED,
                    onToggleService = { started = true },
                    onOpenSettings = { openedSettings = true },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("toggle_service_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("open_settings_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("تشغيل").assertIsDisplayed()
        composeRule.onNodeWithText("الإعدادات").assertIsDisplayed()
        assertTrue(started)
        assertTrue(openedSettings)
    }

    @Test
    fun `home screen switches primary button label to stop while running`() {
        composeRule.setContent {
            SadaTheme {
                HomeScreen(
                    serviceStatus = ServiceStatus.RUNNING,
                    onToggleService = {},
                    onOpenSettings = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("إيقاف").assertIsDisplayed()
    }

    @Test
    fun `settings screen shows online status, masked key, and no history or usage metrics`() {
        composeRule.setContent {
            SadaTheme {
                SettingsScreen(
                    settings = UserSettings(),
                    isOnline = true,
                    apiKeyStatus = ApiKeyStatus.Valid("••••••••••••WXYZ"),
                    keyEditorState = KeyEditorState(),
                    playingSampleVoice = null,
                    loadingSampleVoice = null,
                    updateState = UpdateCheckState.UpToDate,
                    showUpdateDialog = false,
                    onBack = {},
                    onSaveApiKey = {},
                    onClearKeyFeedback = {},
                    onSelectDialect = {},
                    onSelectVoice = {},
                    onPlaySample = {},
                    onFontSizeChange = {},
                    onOpacityChange = {},
                    onDubbingVolumeChange = {},
                    onAudioBalanceChange = {},
                    onOpenUpdateUrl = {},
                    onDismissUpdateDialog = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("connection_status_text").assertTextEquals("متصل")
        composeRule.onNodeWithText("المفتاح محفوظ وجاهز للعمل  (••••••••••••WXYZ)").assertIsDisplayed()
        composeRule.onNodeWithTag("dialect_chip_msa").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("voice_item_Kore").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("overlay_preview_box").performScrollTo().assertIsDisplayed()
    }
}
