package com.example

import android.app.Application
import android.content.Context
import com.example.data.ActivityRepository
import com.example.data.ConnectionLogRepository
import com.example.data.PairingStore
import com.example.network.PhoneLinkClient
import com.example.system.AppUpdateChecker
import com.example.system.BatteryMonitor
import com.example.system.CallHandler
import com.example.system.ClipboardHandler
import com.example.system.ContactsHandler
import com.example.system.FileTransferManager
import com.example.system.FindPhoneManager
import com.example.system.GalleryHandler
import com.example.system.MacBatteryManager
import com.example.system.MediaStreamServer
import com.example.system.MessageRouter
import com.example.system.SmsHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val pairingStore = PairingStore(context)
    val activityRepository = ActivityRepository()
    val connectionLogRepository = ConnectionLogRepository()

    val phoneLinkClient: PhoneLinkClient = PhoneLinkClient(
        logRepository = connectionLogRepository,
        onMacNameUpdated = { name ->
            appScope.launch { pairingStore.updateMacName(name) }
        },
        onLastWorkingIp = { ip ->
            appScope.launch { pairingStore.updateLastWorkingIp(ip) }
        }
    )

    val batteryMonitor = BatteryMonitor(context, phoneLinkClient, pairingStore, activityRepository)
    val macBatteryManager = MacBatteryManager(context, pairingStore, connectionLogRepository)
    val mediaStreamServer = MediaStreamServer(context, connectionLogRepository)
    val smsHandler = SmsHandler(context, phoneLinkClient, activityRepository, connectionLogRepository)
    val contactsHandler = ContactsHandler(context, phoneLinkClient, connectionLogRepository)
    val callHandler = CallHandler(context, phoneLinkClient, smsHandler, activityRepository, connectionLogRepository)
    val clipboardHandler = ClipboardHandler(context, phoneLinkClient, pairingStore, activityRepository, connectionLogRepository)
    val fileTransferManager = FileTransferManager(context, phoneLinkClient, pairingStore, activityRepository, connectionLogRepository)
    val galleryHandler = GalleryHandler(context, phoneLinkClient, fileTransferManager, mediaStreamServer, connectionLogRepository)
    val findPhoneManager = FindPhoneManager(context, phoneLinkClient, activityRepository, connectionLogRepository)
    val appUpdateChecker = AppUpdateChecker(context, connectionLogRepository)

    val messageRouter = MessageRouter(
        client = phoneLinkClient,
        logRepository = connectionLogRepository,
        smsHandler = smsHandler,
        contactsHandler = contactsHandler,
        callHandler = callHandler,
        clipboardHandler = clipboardHandler,
        fileTransferManager = fileTransferManager,
        galleryHandler = galleryHandler,
        findPhoneManager = findPhoneManager,
        macBatteryManager = macBatteryManager
    )
}

class PhoneLinkApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
