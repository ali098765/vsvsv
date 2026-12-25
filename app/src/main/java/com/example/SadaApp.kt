package com.example

import android.app.Application
import com.example.data.NetworkMonitor
import com.example.data.SecureKeyStore
import com.example.data.SettingsRepository
import com.example.data.UpdateChecker
import com.example.dubbing.DubbingAudioEngine
import com.example.gemini.GeminiClient

class AppContainer(application: Application) {
    val settingsRepository = SettingsRepository(application)
    val secureKeyStore = SecureKeyStore(application)
    val networkMonitor = NetworkMonitor(application).apply { start() }
    val geminiClient = GeminiClient()
    val dubbingSampleEngine = DubbingAudioEngine(application)
    val updateChecker = UpdateChecker()
}

class SadaApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
