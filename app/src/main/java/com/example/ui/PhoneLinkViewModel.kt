package com.example.ui

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.PhoneLinkApplication
import com.example.data.ActivityEntry
import com.example.data.AppSettings
import com.example.data.ConnectionLogEntry
import com.example.data.IpDiagnosticResult
import com.example.data.PairingConfig
import com.example.data.ThemePreference
import com.example.data.TransferRecord
import com.example.network.ConnectionState
import com.example.protocol.BatteryPayload
import com.example.protocol.ProtocolCodec
import com.example.service.PhoneLinkService
import com.example.system.AppReleaseInfo
import com.example.system.BatchTransferState
import com.example.system.EnqueueResult
import com.example.system.MacBatteryState
import com.example.system.UpdateUiState
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class InstalledAppItem(
    val packageName: String,
    val label: String,
    val isSystemApp: Boolean
)

class PhoneLinkViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as PhoneLinkApplication).container

    val pairingConfig: StateFlow<PairingConfig> = container.pairingStore.pairingConfig
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PairingConfig())

    val settings: StateFlow<AppSettings> = container.pairingStore.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    val onboardingCompleted: StateFlow<Boolean?> = container.pairingStore.settings
        .let { flow { it.collect { s -> emit(s.onboardingCompleted) } } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val connectionState: StateFlow<ConnectionState> = container.phoneLinkClient.connectionState
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ConnectionState.Idle(isPaired = false))

    val batteryState: StateFlow<BatteryPayload> = container.batteryMonitor.batteryState
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BatteryPayload(100, false))

    val macBatteryState: StateFlow<MacBatteryState?> = container.macBatteryManager.state
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val activities: StateFlow<List<ActivityEntry>> = container.activityRepository.activities
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val transfers: StateFlow<List<TransferRecord>> = container.activityRepository.transfers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val batchTransferState: StateFlow<BatchTransferState> = container.fileTransferManager.batchState
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BatchTransferState())

    val clipboardPreview: StateFlow<String> = container.clipboardHandler.currentText
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    val clipboardHistory: StateFlow<List<com.example.system.ClipboardHistoryItem>> = container.clipboardHandler.history
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val isFindPhoneRinging: StateFlow<Boolean> = container.findPhoneManager.isRinging
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val connectionLogs: StateFlow<List<ConnectionLogEntry>> = container.connectionLogRepository.logs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val lastSentType: StateFlow<String?> = container.connectionLogRepository.lastSentType
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val lastReceivedType: StateFlow<String?> = container.connectionLogRepository.lastReceivedType
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val updateUiState: StateFlow<UpdateUiState> = container.appUpdateChecker.state
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UpdateUiState.Idle)

    private val _diagnosticResults = MutableStateFlow<List<IpDiagnosticResult>>(emptyList())
    val diagnosticResults: StateFlow<List<IpDiagnosticResult>> = _diagnosticResults.asStateFlow()

    private val _isTestingConnection = MutableStateFlow(false)
    val isTestingConnection: StateFlow<Boolean> = _isTestingConnection.asStateFlow()

    private val _installedApps = MutableStateFlow<List<InstalledAppItem>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppItem>> = _installedApps.asStateFlow()

    private val _isLoadingApps = MutableStateFlow(false)
    val isLoadingApps: StateFlow<Boolean> = _isLoadingApps.asStateFlow()

    fun completeOnboarding() {
        viewModelScope.launch {
            container.pairingStore.setOnboardingCompleted(true)
        }
    }

    fun pairWithQr(rawQr: String): Result<String> {
        val parsed = ProtocolCodec.decodeQrPayload(rawQr)
            ?: return Result.failure(IllegalArgumentException("Invalid QR code"))
        container.connectionLogRepository.info(
            "PAIR",
            "QR scanned: name=${parsed.name}, port=${parsed.port}, ips=${parsed.ips.joinToString(",")}"
        )
        savePairing(parsed.ips, parsed.port, parsed.token, parsed.name)
        return Result.success(parsed.name.ifBlank { parsed.ips.first() })
    }

    fun saveManualPairing(ip: String, token: String): Result<Unit> {
        val cleanIp = ip.trim()
        if (!ProtocolCodec.isUsableMacIp(cleanIp)) {
            return Result.failure(
                IllegalArgumentException("Enter a valid Mac IP address (never localhost or 127.0.0.1).")
            )
        }
        container.connectionLogRepository.info("PAIR", "Manual pairing: ip=$cleanIp, port=8080")
        savePairing(listOf(cleanIp), 8080, token.trim(), cleanIp)
        return Result.success(Unit)
    }

    fun savePairing(ips: List<String>, port: Int, pairToken: String, macName: String) {
        viewModelScope.launch {
            container.pairingStore.savePairing(ips, port, pairToken, macName)
            PhoneLinkService.start(getApplication(), PhoneLinkService.ACTION_CONNECT)
        }
    }

    fun connect() {
        PhoneLinkService.start(getApplication(), PhoneLinkService.ACTION_CONNECT)
        container.phoneLinkClient.connectNow()
    }

    fun disconnect() {
        container.phoneLinkClient.disconnect(manual = true)
    }

    fun unpair() {
        viewModelScope.launch {
            container.phoneLinkClient.disconnect(manual = true)
            container.pairingStore.clearPairing()
        }
    }

    fun refreshClipboardPreview() {
        container.clipboardHandler.refreshLocalPreview()
    }

    fun sendCurrentClipboard(): Boolean {
        return container.clipboardHandler.readAndSendIfChanged(force = true)
    }

    fun sendCustomText(text: String): Boolean {
        return container.clipboardHandler.sendTextToMac(text, sourceLabel = "Text sent to Mac")
    }

    fun copyClipboardHistoryItem(text: String) {
        container.clipboardHandler.applyTextFromForeground(text, cancelNotification = false)
    }

    fun sendFile(uri: Uri) {
        sendFiles(listOf(uri))
    }

    fun sendFiles(uris: List<Uri>, onEnqueued: (EnqueueResult) -> Unit = {}) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val result = container.fileTransferManager.enqueueUris(
                uris = uris,
                stageToCache = false,
                openSheet = true
            )
            onEnqueued(result)
        }
    }

    fun retryTransfer(sourceUri: String) {
        runCatching { Uri.parse(sourceUri) }.getOrNull()?.let { uri ->
            sendFiles(listOf(uri))
        }
    }

    fun cancelTransfer(transferId: String) {
        container.fileTransferManager.cancelTransfer(transferId)
    }

    fun cancelBatchItem(itemId: String) {
        container.fileTransferManager.cancelBatchItem(itemId)
    }

    fun cancelAllBatch() {
        container.fileTransferManager.cancelAllBatch()
    }

    fun retryFailedBatch() {
        container.fileTransferManager.retryFailedBatch()
    }

    fun showBatchSheet() {
        container.fileTransferManager.showBatchSheet()
    }

    fun dismissBatchSheet() {
        container.fileTransferManager.dismissBatchSheet()
    }

    fun checkForAppUpdateOnStart() {
        container.appUpdateChecker.checkOnStart()
    }

    fun startAppUpdateDownload(release: AppReleaseInfo) {
        container.appUpdateChecker.startUpdateDownload(release)
    }

    fun installAppUpdate(release: AppReleaseInfo, apkFile: File) {
        container.appUpdateChecker.installApk(release, apkFile)
    }

    fun openInstallPermissionSettings() {
        container.appUpdateChecker.openInstallPermissionSettings()
    }

    fun onAppResumed() {
        container.appUpdateChecker.onAppResumed()
    }

    fun dismissUpdateDialog() {
        container.appUpdateChecker.dismiss()
    }

    fun toggleFindPhoneTest() {
        val ringing = isFindPhoneRinging.value
        container.findPhoneManager.setRinging(!ringing, sendAck = true)
    }

    fun dismissActivity(id: String) {
        container.activityRepository.dismissActivity(id)
    }

    fun dismissTransfer(transferId: String) {
        container.activityRepository.dismissTransfer(transferId)
    }

    fun dismissClipboardItem(id: String) {
        container.clipboardHandler.dismissHistoryItem(id)
    }

    fun clearActivities() {
        container.activityRepository.clearActivities()
    }

    fun setAutoReconnect(enabled: Boolean) {
        viewModelScope.launch { container.pairingStore.setAutoReconnect(enabled) }
    }

    fun setAutoClipboardInApp(enabled: Boolean) {
        viewModelScope.launch { container.pairingStore.setAutoClipboardInApp(enabled) }
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch { container.pairingStore.setNotificationsEnabled(enabled) }
    }

    fun setBatterySyncEnabled(enabled: Boolean) {
        viewModelScope.launch { container.pairingStore.setBatterySyncEnabled(enabled) }
    }

    fun setAutoAcceptFiles(enabled: Boolean) {
        viewModelScope.launch { container.pairingStore.setAutoAcceptFiles(enabled) }
    }

    fun setDemoMode(enabled: Boolean) {
        viewModelScope.launch { container.pairingStore.setDemoMode(enabled) }
    }

    fun setWarnMacBatteryLow(enabled: Boolean) {
        viewModelScope.launch { container.pairingStore.setWarnMacBatteryLow(enabled) }
    }

    fun setPackageNotificationEnabled(packageName: String, enabled: Boolean) {
        viewModelScope.launch { container.pairingStore.setPackageNotificationEnabled(packageName, enabled) }
    }

    fun setThemePreference(preference: ThemePreference) {
        viewModelScope.launch { container.pairingStore.setThemePreference(preference) }
    }

    fun runConnectionDiagnostics() {
        if (_isTestingConnection.value) return
        _isTestingConnection.value = true
        viewModelScope.launch {
            val config = pairingConfig.value
            val results = container.phoneLinkClient.runDiagnostics(config)
            _diagnosticResults.value = results
            _isTestingConnection.value = false
        }
    }

    fun exportLogsText(): String = container.connectionLogRepository.exportText()

    fun clearConnectionLogs() {
        container.connectionLogRepository.clear()
        _diagnosticResults.value = emptyList()
    }

    fun loadInstalledAppsIfNeeded() {
        if (_installedApps.value.isNotEmpty() || _isLoadingApps.value) return
        _isLoadingApps.value = true
        viewModelScope.launch(Dispatchers.IO) {
            val pm = getApplication<Application>().packageManager
            val ownPackage = getApplication<Application>().packageName
            val apps = runCatching {
                pm.getInstalledApplications(PackageManager.GET_META_DATA)
                    .asSequence()
                    .filter { it.packageName != ownPackage }
                    .filter { appInfo ->
                        val hasLauncher = pm.getLaunchIntentForPackage(appInfo.packageName) != null
                        val isUserApp = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) == 0
                        hasLauncher || isUserApp
                    }
                    .map { appInfo ->
                        InstalledAppItem(
                            packageName = appInfo.packageName,
                            label = pm.getApplicationLabel(appInfo).toString(),
                            isSystemApp = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                        )
                    }
                    .sortedBy { it.label.lowercase() }
                    .toList()
            }.getOrDefault(emptyList())

            _installedApps.value = apps
            _isLoadingApps.value = false
        }
    }
}
