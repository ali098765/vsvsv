package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.ServiceStatus
import com.example.service.DubbingForegroundService
import com.example.ui.AppDestination
import com.example.ui.HomeScreen
import com.example.ui.MainViewModel
import com.example.ui.SettingsScreen
import com.example.ui.theme.SadaTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels {
        MainViewModel.Factory((application as SadaApp).container)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )

        setContent {
            SadaTheme {
                val screen by viewModel.currentScreen.collectAsStateWithLifecycle()
                val settings by viewModel.settings.collectAsStateWithLifecycle()
                val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
                val serviceStatus by viewModel.serviceStatus.collectAsStateWithLifecycle()
                val apiKeyStatus by viewModel.apiKeyStatus.collectAsStateWithLifecycle()
                val keyEditorState by viewModel.keyEditorState.collectAsStateWithLifecycle()
                val playingSampleVoice by viewModel.playingSampleVoice.collectAsStateWithLifecycle()
                val loadingSampleVoice by viewModel.loadingSampleVoice.collectAsStateWithLifecycle()
                val updateState by viewModel.updateState.collectAsStateWithLifecycle()
                val showUpdateDialog by viewModel.showUpdateDialog.collectAsStateWithLifecycle()

                // Launch MediaProjection prompt to capture internal app playback audio
                val projectionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult(),
                ) { result ->
                    if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                        val serviceIntent = Intent(this, DubbingForegroundService::class.java).apply {
                            action = DubbingForegroundService.ACTION_START
                            putExtra(DubbingForegroundService.EXTRA_RESULT_CODE, result.resultCode)
                            putExtra(DubbingForegroundService.EXTRA_PROJECTION_DATA, result.data)
                        }
                        ContextCompat.startForegroundService(this, serviceIntent)
                    }
                }

                val requestProjectionPrompt = {
                    val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    projectionLauncher.launch(manager.createScreenCaptureIntent())
                }

                val overlaySettingsLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult(),
                ) {
                    if (canDrawOverlaysCompat()) {
                        requestProjectionPrompt()
                    }
                }

                val requestPermissionsLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions(),
                ) { results ->
                    val audioGranted = results[Manifest.permission.RECORD_AUDIO] == true ||
                        hasRecordAudioPermission()
                    if (audioGranted) {
                        if (canDrawOverlaysCompat()) {
                            requestProjectionPrompt()
                        } else {
                            openOverlayPermissionScreen { overlaySettingsLauncher.launch(it) }
                        }
                    }
                }

                val startFlow = {
                    when {
                        !viewModel.hasValidApiKey() -> {
                            viewModel.openSettings()
                        }
                        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> {
                            // Internal playback capture requires Android 10+; open overlay gracefully if permitted
                            if (!canDrawOverlaysCompat()) {
                                openOverlayPermissionScreen { overlaySettingsLauncher.launch(it) }
                            }
                        }
                        !hasRecordAudioPermission() || !hasNotificationPermission() -> {
                            val needed = buildList {
                                if (!hasRecordAudioPermission()) add(Manifest.permission.RECORD_AUDIO)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    !hasNotificationPermission()
                                ) {
                                    add(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            }.toTypedArray()
                            requestPermissionsLauncher.launch(needed)
                        }
                        !canDrawOverlaysCompat() -> {
                            openOverlayPermissionScreen { overlaySettingsLauncher.launch(it) }
                        }
                        else -> requestProjectionPrompt()
                    }
                }

                val stopFlow = {
                    val stopIntent = Intent(this, DubbingForegroundService::class.java).apply {
                        action = DubbingForegroundService.ACTION_STOP
                    }
                    startService(stopIntent)
                }

                // If service discovers key expired/invalid, guide user straight to Settings to enter a new key
                LaunchedEffect(serviceStatus) {
                    if (serviceStatus == ServiceStatus.API_KEY_INVALID) {
                        viewModel.openSettings()
                    }
                }

                AnimatedContent(
                    targetState = screen,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "sada_navigation",
                ) { target ->
                    when (target) {
                        AppDestination.HOME -> {
                            HomeScreen(
                                serviceStatus = serviceStatus,
                                onToggleService = {
                                    val active = serviceStatus != ServiceStatus.STOPPED &&
                                        serviceStatus != ServiceStatus.API_KEY_INVALID
                                    if (active) stopFlow() else startFlow()
                                },
                                onOpenSettings = { viewModel.openSettings() },
                            )
                        }

                        AppDestination.SETTINGS -> {
                            SettingsScreen(
                                settings = settings,
                                isOnline = isOnline,
                                apiKeyStatus = apiKeyStatus,
                                keyEditorState = keyEditorState,
                                playingSampleVoice = playingSampleVoice,
                                loadingSampleVoice = loadingSampleVoice,
                                updateState = updateState,
                                showUpdateDialog = showUpdateDialog,
                                onBack = { viewModel.backToHome() },
                                onSaveApiKey = { viewModel.validateAndSaveApiKey(it) },
                                onClearKeyFeedback = { viewModel.clearKeyFeedback() },
                                onSelectDialect = { viewModel.selectDialect(it) },
                                onSelectVoice = { viewModel.selectVoice(it) },
                                onPlaySample = { viewModel.playVoiceSample(it) },
                                onFontSizeChange = { viewModel.setOverlayFontSize(it) },
                                onOpacityChange = { viewModel.setOverlayOpacity(it) },
                                onDubbingVolumeChange = { viewModel.setDubbingVolume(it) },
                                onAudioBalanceChange = { viewModel.setAudioBalance(it) },
                                onOpenUpdateUrl = { url ->
                                    if (url.startsWith("https://")) {
                                        runCatching {
                                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                        }
                                    }
                                },
                                onDismissUpdateDialog = { viewModel.dismissUpdateDialog() },
                            )
                        }
                    }
                }
            }
        }
    }

    private fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasNotificationPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    private fun canDrawOverlaysCompat(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(this)
        } else {
            true
        }

    private fun openOverlayPermissionScreen(launch: (Intent) -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName"),
            )
            launch(intent)
        }
    }
}
