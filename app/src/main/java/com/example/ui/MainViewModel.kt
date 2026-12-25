package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.ApiKeyStatus
import com.example.data.ArabicDialect
import com.example.data.FemaleVoice
import com.example.data.KeySaveResult
import com.example.data.ServiceStatus
import com.example.data.UpdateCheckState
import com.example.data.UserSettings
import com.example.gemini.GeminiResult
import com.example.service.ServiceStateBus
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AppDestination {
    HOME,
    SETTINGS,
}

data class KeyEditorState(
    val isChecking: Boolean = false,
    val lastResult: KeySaveResult? = null,
)

class MainViewModel(
    private val container: AppContainer,
) : ViewModel() {

    val settings: StateFlow<UserSettings> = container.settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, UserSettings())

    val isOnline: StateFlow<Boolean> = container.networkMonitor.isOnline

    val serviceStatus: StateFlow<ServiceStatus> = ServiceStateBus.status

    private val _currentScreen = MutableStateFlow(AppDestination.HOME)
    val currentScreen: StateFlow<AppDestination> = _currentScreen.asStateFlow()

    private val _apiKeyStatus = MutableStateFlow(container.secureKeyStore.getStatus())
    val apiKeyStatus: StateFlow<ApiKeyStatus> = _apiKeyStatus.asStateFlow()

    private val _keyEditorState = MutableStateFlow(KeyEditorState())
    val keyEditorState: StateFlow<KeyEditorState> = _keyEditorState.asStateFlow()

    private val _playingSampleVoice = MutableStateFlow<String?>(null)
    val playingSampleVoice: StateFlow<String?> = _playingSampleVoice.asStateFlow()

    private val _loadingSampleVoice = MutableStateFlow<String?>(null)
    val loadingSampleVoice: StateFlow<String?> = _loadingSampleVoice.asStateFlow()

    private val _updateState = MutableStateFlow<UpdateCheckState>(UpdateCheckState.Idle)
    val updateState: StateFlow<UpdateCheckState> = _updateState.asStateFlow()

    private val _showUpdateDialog = MutableStateFlow(false)
    val showUpdateDialog: StateFlow<Boolean> = _showUpdateDialog.asStateFlow()

    private var sampleJob: Job? = null

    init {
        // Automatically check for updates without installing anything automatically
        checkForAppUpdates()

        // Keep API key status refreshed whenever service flags an invalid/expired key
        viewModelScope.launch {
            ServiceStateBus.status.collect { status ->
                if (status == ServiceStatus.API_KEY_INVALID) {
                    _apiKeyStatus.value = container.secureKeyStore.getStatus()
                }
            }
        }
    }

    fun openSettings() {
        _apiKeyStatus.value = container.secureKeyStore.getStatus()
        _currentScreen.value = AppDestination.SETTINGS
    }

    fun backToHome() {
        stopVoiceSample()
        _keyEditorState.value = _keyEditorState.value.copy(lastResult = null)
        _currentScreen.value = AppDestination.HOME
    }

    fun hasValidApiKey(): Boolean {
        val status = container.secureKeyStore.getStatus()
        _apiKeyStatus.value = status
        return status is ApiKeyStatus.Valid && !container.secureKeyStore.getApiKey().isNullOrBlank()
    }

    fun validateAndSaveApiKey(rawKey: String) {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) {
            _keyEditorState.value = KeyEditorState(lastResult = KeySaveResult.Empty)
            return
        }
        if (!container.networkMonitor.checkCurrentConnectivity()) {
            _keyEditorState.value = KeyEditorState(lastResult = KeySaveResult.Offline)
            return
        }

        viewModelScope.launch {
            _keyEditorState.value = KeyEditorState(isChecking = true, lastResult = null)
            when (val result = container.geminiClient.validateKeyAndDiscoverModels(trimmed)) {
                is GeminiResult.Success -> {
                    container.secureKeyStore.saveApiKey(trimmed, valid = true)
                    container.settingsRepository.savePreferredModels(
                        textModel = result.value.textAudioModel,
                        ttsModel = result.value.ttsModel,
                    )
                    val status = container.secureKeyStore.getStatus()
                    _apiKeyStatus.value = status
                    val masked = (status as? ApiKeyStatus.Valid)?.maskedKey.orEmpty()
                    if (ServiceStateBus.status.value == ServiceStatus.API_KEY_INVALID) {
                        ServiceStateBus.updateStatus(ServiceStatus.STOPPED)
                    }
                    _keyEditorState.value = KeyEditorState(
                        isChecking = false,
                        lastResult = KeySaveResult.Saved(
                            maskedKey = masked,
                            textModel = result.value.textAudioModel,
                            ttsModel = result.value.ttsModel,
                        ),
                    )
                }

                is GeminiResult.InvalidKey -> {
                    _keyEditorState.value = KeyEditorState(
                        isChecking = false,
                        lastResult = KeySaveResult.Invalid,
                    )
                }

                is GeminiResult.NetworkError, is GeminiResult.TransientError -> {
                    _keyEditorState.value = KeyEditorState(
                        isChecking = false,
                        lastResult = KeySaveResult.Offline,
                    )
                }
            }
        }
    }

    fun clearKeyFeedback() {
        _keyEditorState.value = _keyEditorState.value.copy(lastResult = null)
    }

    fun selectDialect(dialect: ArabicDialect) {
        viewModelScope.launch {
            container.settingsRepository.setDialect(dialect)
        }
    }

    fun selectVoice(voice: FemaleVoice) {
        viewModelScope.launch {
            container.settingsRepository.setPrimaryVoice(voice)
        }
    }

    fun setDubbingVolume(volume: Float) {
        container.dubbingSampleEngine.updateVolumes(volume, settings.value.audioBalance)
        viewModelScope.launch {
            container.settingsRepository.setDubbingVolume(volume)
        }
    }

    fun setAudioBalance(balance: Float) {
        container.dubbingSampleEngine.updateVolumes(settings.value.dubbingVolume, balance)
        viewModelScope.launch {
            container.settingsRepository.setAudioBalance(balance)
        }
    }

    fun setOverlayFontSize(fontSizeSp: Float) {
        viewModelScope.launch {
            container.settingsRepository.setOverlayFontSize(fontSizeSp)
        }
    }

    fun setOverlayOpacity(opacity: Float) {
        viewModelScope.launch {
            container.settingsRepository.setOverlayOpacity(opacity)
        }
    }

    fun playVoiceSample(voice: FemaleVoice) {
        if (_playingSampleVoice.value == voice.geminiVoiceName ||
            _loadingSampleVoice.value == voice.geminiVoiceName
        ) {
            stopVoiceSample()
            return
        }

        val apiKey = container.secureKeyStore.getApiKey()
        if (apiKey.isNullOrBlank()) {
            _keyEditorState.value = _keyEditorState.value.copy(lastResult = KeySaveResult.Invalid)
            return
        }
        if (!container.networkMonitor.checkCurrentConnectivity()) {
            return
        }

        stopVoiceSample()
        sampleJob = viewModelScope.launch {
            _loadingSampleVoice.value = voice.geminiVoiceName
            val currentSettings = settings.value
            val result = container.geminiClient.synthesizeFemaleSpeech(
                apiKey = apiKey,
                ttsModelName = currentSettings.preferredTtsModel,
                arabicText = currentSettings.dialect.samplePhrase,
                femaleVoice = voice,
                dialect = currentSettings.dialect,
                emotion = "neutral",
                speechRate = 1.0f,
            )
            _loadingSampleVoice.value = null

            when (result) {
                is GeminiResult.Success -> {
                    _playingSampleVoice.value = voice.geminiVoiceName
                    container.dubbingSampleEngine.updateVolumes(
                        currentSettings.dubbingVolume,
                        currentSettings.audioBalance,
                    )
                    container.dubbingSampleEngine.playSamplePcm(result.value)
                    _playingSampleVoice.value = null
                }
                is GeminiResult.InvalidKey -> {
                    container.secureKeyStore.markInvalid()
                    _apiKeyStatus.value = container.secureKeyStore.getStatus()
                    _keyEditorState.value = _keyEditorState.value.copy(lastResult = KeySaveResult.Invalid)
                }
                else -> Unit
            }
        }
    }

    fun stopVoiceSample() {
        sampleJob?.cancel()
        sampleJob = null
        _loadingSampleVoice.value = null
        _playingSampleVoice.value = null
        container.dubbingSampleEngine.stopSample()
    }

    fun checkForAppUpdates() {
        viewModelScope.launch {
            _updateState.value = UpdateCheckState.Checking
            val result = container.updateChecker.checkForUpdate()
            _updateState.value = result
            if (result is UpdateCheckState.Available) {
                _showUpdateDialog.value = true
            }
        }
    }

    fun dismissUpdateDialog() {
        _showUpdateDialog.value = false
    }

    override fun onCleared() {
        stopVoiceSample()
        super.onCleared()
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            MainViewModel(container) as T
    }
}
