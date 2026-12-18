package com.example.system

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.example.BuildConfig
import com.example.data.ConnectionLogRepository
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

data class AppReleaseInfo(
    val tagName: String,
    val releaseName: String,
    val notes: String,
    val apkUrl: String,
    val apkFileName: String
)

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data class Available(val release: AppReleaseInfo) : UpdateUiState
    data class Downloading(val release: AppReleaseInfo) : UpdateUiState
    data class ReadyToInstall(val release: AppReleaseInfo, val apkFile: File) : UpdateUiState
    data class PermissionRequired(val release: AppReleaseInfo, val apkFile: File) : UpdateUiState
    data class Error(val release: AppReleaseInfo, val message: String) : UpdateUiState
}

@Serializable
private data class GitHubReleaseResponse(
    @SerialName("tag_name") val tagName: String = "",
    @SerialName("name") val name: String = "",
    @SerialName("body") val body: String = "",
    @SerialName("assets") val assets: List<GitHubReleaseAsset> = emptyList()
)

@Serializable
private data class GitHubReleaseAsset(
    @SerialName("name") val name: String = "",
    @SerialName("browser_download_url") val browserDownloadUrl: String = ""
)

class AppUpdateChecker(
    private val context: Context,
    private val logRepository: ConnectionLogRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private var hasCheckedThisSession = false
    private var activeDownloadId: Long = -1L
    private var pendingRelease: AppReleaseInfo? = null
    private var pendingApkFile: File? = null
    private var receiverRegistered = false

    private val downloadCompleteReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
            val completedId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (completedId == -1L || completedId != activeDownloadId) return
            handleDownloadCompleted(completedId)
        }
    }

    fun checkOnStart() {
        if (hasCheckedThisSession) return
        hasCheckedThisSession = true
        checkForUpdate()
    }

    fun checkForUpdate() {
        if (!isRepoConfigured(GITHUB_REPO)) {
            logRepository.info("UPDATE", "Skipping update check: set GITHUB_REPO in AppUpdateChecker.kt")
            return
        }

        scope.launch {
            val url = "https://api.github.com/repos/$GITHUB_REPO/releases/latest"
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "PhoneLink-Android/${BuildConfig.VERSION_NAME}")
                .build()

            runCatching {
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("GitHub API HTTP ${response.code}")
                    }
                    val body = response.body?.string().orEmpty()
                    val parsed = json.decodeFromString(GitHubReleaseResponse.serializer(), body)
                    val apkAsset = parsed.assets.firstOrNull { asset ->
                        asset.name.endsWith(".apk", ignoreCase = true) &&
                            asset.browserDownloadUrl.startsWith("https://")
                    } ?: return@runCatching null

                    val currentVersion = BuildConfig.VERSION_NAME
                    if (!isNewerVersion(parsed.tagName, currentVersion)) {
                        logRepository.info(
                            "UPDATE",
                            "Up to date (current=$currentVersion, latest=${parsed.tagName})"
                        )
                        return@runCatching null
                    }

                    AppReleaseInfo(
                        tagName = parsed.tagName,
                        releaseName = parsed.name.ifBlank { parsed.tagName },
                        notes = parsed.body.trim(),
                        apkUrl = apkAsset.browserDownloadUrl,
                        apkFileName = sanitizeApkName(apkAsset.name)
                    )
                }
            }.onSuccess { release ->
                if (release != null) {
                    logRepository.info("UPDATE", "Update available: ${release.tagName} (${release.apkFileName})")
                    _state.value = UpdateUiState.Available(release)
                }
            }.onFailure { err ->
                logRepository.warn("UPDATE", "Update check failed: ${err.message ?: "unknown error"}")
            }
        }
    }

    fun startUpdateDownload(release: AppReleaseInfo) {
        if (!release.apkUrl.startsWith("https://")) {
            _state.value = UpdateUiState.Error(release, "Invalid download URL")
            return
        }

        val manager = context.getSystemService(DownloadManager::class.java)
        if (manager == null) {
            _state.value = UpdateUiState.Error(release, "DownloadManager unavailable")
            return
        }

        val downloadsDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        if (downloadsDir == null) {
            _state.value = UpdateUiState.Error(release, "Storage unavailable")
            return
        }

        val destinationFile = File(downloadsDir, release.apkFileName)
        if (destinationFile.exists()) {
            destinationFile.delete()
        }

        registerDownloadReceiverIfNeeded()
        pendingRelease = release
        pendingApkFile = destinationFile

        runCatching {
            val request = DownloadManager.Request(Uri.parse(release.apkUrl))
                .setTitle("PhoneLink ${release.tagName}")
                .setDescription("Downloading update")
                .setMimeType(APK_MIME_TYPE)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalFilesDir(
                    context,
                    Environment.DIRECTORY_DOWNLOADS,
                    release.apkFileName
                )
            activeDownloadId = manager.enqueue(request)
            _state.value = UpdateUiState.Downloading(release)
            logRepository.info("UPDATE", "Downloading ${release.apkFileName} (id=$activeDownloadId)")
        }.onFailure { err ->
            _state.value = UpdateUiState.Error(release, err.message ?: "Could not start download")
            logRepository.error("UPDATE", "Failed to start download: ${err.message}")
        }
    }

    fun installApk(release: AppReleaseInfo, apkFile: File) {
        if (!apkFile.exists() || apkFile.length() <= 0L) {
            _state.value = UpdateUiState.Error(release, "Downloaded APK not found")
            return
        }

        if (!context.packageManager.canRequestPackageInstalls()) {
            _state.value = UpdateUiState.PermissionRequired(release, apkFile)
            return
        }

        runCatching {
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, APK_MIME_TYPE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(installIntent)
            _state.value = UpdateUiState.ReadyToInstall(release, apkFile)
            logRepository.info("UPDATE", "Opened installer for ${apkFile.name}")
        }.onFailure { err ->
            _state.value = UpdateUiState.Error(release, err.message ?: "Could not open installer")
            logRepository.error("UPDATE", "Failed to launch installer: ${err.message}")
        }
    }

    fun openInstallPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun onAppResumed() {
        val current = _state.value
        if (current is UpdateUiState.PermissionRequired && context.packageManager.canRequestPackageInstalls()) {
            installApk(current.release, current.apkFile)
        }
    }

    fun dismiss() {
        _state.value = UpdateUiState.Idle
    }

    private fun handleDownloadCompleted(downloadId: Long) {
        val release = pendingRelease ?: return
        val apkFile = pendingApkFile ?: return
        val manager = context.getSystemService(DownloadManager::class.java) ?: return

        scope.launch {
            val query = DownloadManager.Query().setFilterById(downloadId)
            var success = false
            var reasonText = "Download failed"
            runCatching {
                manager.query(query)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val statusIdx = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                        val reasonIdx = cursor.getColumnIndex(DownloadManager.COLUMN_REASON)
                        val status = if (statusIdx >= 0) cursor.getInt(statusIdx) else -1
                        if (status == DownloadManager.STATUS_SUCCESSFUL) {
                            success = true
                        } else if (reasonIdx >= 0) {
                            reasonText = "Download failed (code ${cursor.getInt(reasonIdx)})"
                        }
                    }
                }
            }

            withContext(Dispatchers.Main) {
                if (success && apkFile.exists() && apkFile.length() > 0L) {
                    logRepository.info("UPDATE", "Download complete: ${apkFile.name} (${apkFile.length()} B)")
                    installApk(release, apkFile)
                } else {
                    logRepository.error("UPDATE", reasonText)
                    _state.value = UpdateUiState.Error(release, reasonText)
                }
            }
        }
    }

    private fun registerDownloadReceiverIfNeeded() {
        if (receiverRegistered) return
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        runCatching {
            ContextCompat.registerReceiver(
                context,
                downloadCompleteReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            receiverRegistered = true
        }
    }

    private fun sanitizeApkName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
        return if (base.endsWith(".apk", ignoreCase = true)) base else "PhoneLink-update.apk"
    }

    companion object {
        // Single place to configure your GitHub repository ("owner/repo").
        const val GITHUB_REPO = "YOUR_GITHUB_USERNAME/YOUR_REPO_NAME"

        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

        internal fun isRepoConfigured(repo: String): Boolean {
            val parts = repo.trim().split('/')
            return parts.size == 2 &&
                parts[0].isNotBlank() &&
                parts[1].isNotBlank() &&
                !repo.contains("YOUR_GITHUB_USERNAME") &&
                !repo.contains("YOUR_REPO_NAME")
        }

        internal fun isNewerVersion(latestTag: String, currentVersion: String): Boolean {
            val latestParts = parseVersionParts(latestTag)
            val currentParts = parseVersionParts(currentVersion)
            if (latestParts.isEmpty() || currentParts.isEmpty()) return false
            val maxLen = maxOf(latestParts.size, currentParts.size)
            for (i in 0 until maxLen) {
                val l = latestParts.getOrElse(i) { 0 }
                val c = currentParts.getOrElse(i) { 0 }
                if (l > c) return true
                if (l < c) return false
            }
            return false
        }

        private fun parseVersionParts(raw: String): List<Int> {
            val cleaned = raw.trim().removePrefix("v").removePrefix("V")
                .substringBefore('-')
                .substringBefore('+')
            if (cleaned.isEmpty()) return emptyList()
            val segments = cleaned.split('.')
            val parsed = segments.map { it.toIntOrNull() }
            return if (parsed.any { it == null }) emptyList() else parsed.filterNotNull()
        }
    }
}
