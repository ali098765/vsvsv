package com.example.data

import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Checks for app updates over HTTPS without downloading or installing anything automatically.
 * Only reports an update when a remote HTTPS manifest explicitly advertises a newer version.
 */
class UpdateChecker(
    private val currentVersion: String = BuildConfig.VERSION_NAME,
    private val updateManifestUrl: String = DEFAULT_UPDATE_MANIFEST_URL,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build(),
) {
    suspend fun checkForUpdate(): UpdateCheckState = withContext(Dispatchers.IO) {
        if (updateManifestUrl.isBlank() || !updateManifestUrl.startsWith("https://")) {
            return@withContext UpdateCheckState.UpToDate
        }
        runCatching {
            val request = Request.Builder()
                .url(updateManifestUrl)
                .header("Accept", "application/json")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext UpdateCheckState.Unavailable
                }
                val body = response.body?.string().orEmpty()
                val json = JSONObject(body)
                val latest = json.optString("tag_name").ifBlank { json.optString("version") }
                    .trimStart('v', 'V')
                    .trim()
                val htmlUrl = json.optString("html_url").ifBlank { json.optString("url") }.trim()

                if (latest.isNotEmpty() && isNewerVersion(latest, currentVersion) &&
                    htmlUrl.startsWith("https://")
                ) {
                    UpdateCheckState.Available(latestVersion = latest, releaseUrl = htmlUrl)
                } else {
                    UpdateCheckState.UpToDate
                }
            }
        }.getOrElse { UpdateCheckState.Unavailable }
    }

    companion object {
        // Leave empty when no public release feed is hosted yet; can point to a GitHub Releases API URL.
        const val DEFAULT_UPDATE_MANIFEST_URL = ""

        fun isNewerVersion(remote: String, local: String): Boolean {
            val rParts = remote.split('.').mapNotNull { it.toIntOrNull() }
            val lParts = local.split('.').mapNotNull { it.toIntOrNull() }
            val maxLen = maxOf(rParts.size, lParts.size)
            for (i in 0 until maxLen) {
                val r = rParts.getOrElse(i) { 0 }
                val l = lParts.getOrElse(i) { 0 }
                if (r != l) return r > l
            }
            return false
        }
    }
}
