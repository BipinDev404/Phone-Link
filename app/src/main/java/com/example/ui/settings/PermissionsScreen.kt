package com.example.ui.settings

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.PhoneCallback
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.service.PhoneLinkNotificationListener
import com.example.ui.components.PermissionRow
import com.example.ui.components.PhoneLinkCard
import com.example.ui.components.PhoneLinkDialog
import com.example.ui.components.PhoneLinkIconButton
import com.example.ui.components.PhoneLinkProgressBar
import com.example.ui.components.PhoneLinkTokens
import com.example.ui.components.SectionHeader
import com.example.ui.components.SecondaryButton
import com.example.ui.theme.LocalExtendedColors
import com.example.ui.theme.tabular

private data class PendingPermissionPrompt(
    val icon: ImageVector,
    val title: String,
    val reason: String,
    val onContinue: () -> Unit
)

@Composable
fun PermissionsScreen(
    onBack: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val extended = LocalExtendedColors.current
    var refreshTick by remember { mutableIntStateOf(0) }
    var pendingPrompt by remember { mutableStateOf<PendingPermissionPrompt?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val runtimeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshTick++
    }

    val status = remember(refreshTick) {
        PermissionSnapshot.capture(context)
    }

    fun requestOrOpenSettings(perms: Array<String>) {
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            openAppDetailsSettings(context)
        } else {
            runtimeLauncher.launch(missing.toTypedArray())
        }
    }

    fun promptThenLaunch(
        icon: ImageVector,
        title: String,
        reason: String,
        onContinue: () -> Unit
    ) {
        pendingPrompt = PendingPermissionPrompt(
            icon = icon,
            title = title,
            reason = reason,
            onContinue = onContinue
        )
    }

    if (pendingPrompt != null) {
        val prompt = pendingPrompt!!
        PhoneLinkDialog(
            onDismissRequest = { pendingPrompt = null },
            icon = prompt.icon,
            title = prompt.title,
            message = prompt.reason,
            confirmLabel = "Continue",
            dismissLabel = "Not now",
            onConfirm = prompt.onContinue
        )
    }

    val permChecks = buildList {
        add(status.notificationListener)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(status.postNotifications)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) add(status.fullScreenIntent)
        add(status.sms)
        add(status.contacts)
        add(status.readPhoneState)
        add(status.readCallLog)
        add(status.answerPhoneCalls)
        add(status.callPhone)
        add(status.media)
        add(status.camera)
        add(status.ignoreBatteryOptimizations)
    }
    val grantedCount = permChecks.count { it }
    val totalCount = permChecks.size

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = PhoneLinkTokens.MaxContentWidth)
                .padding(horizontal = PhoneLinkTokens.ScreenPadding, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PhoneLinkIconButton(
                icon = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = "Back",
                onClick = onBack
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Permissions",
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Everything PhoneLink needs to stay in sync",
                    style = MaterialTheme.typography.bodySmall,
                    color = extended.secondaryText
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = PhoneLinkTokens.MaxContentWidth),
            contentPadding = PaddingValues(PhoneLinkTokens.ScreenPadding),
            verticalArrangement = Arrangement.spacedBy(PhoneLinkTokens.CardGap)
        ) {
            item {
                PhoneLinkCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "$grantedCount of $totalCount granted",
                            style = MaterialTheme.typography.titleLarge.tabular(),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${((grantedCount.toFloat() / totalCount.coerceAtLeast(1)) * 100).toInt()}%",
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    PhoneLinkProgressBar(
                        progress = grantedCount.toFloat() / totalCount.coerceAtLeast(1).toFloat()
                    )
                }
            }

            item {
                PhoneLinkCard(contentPadding = PaddingValues(0.dp)) {
                    PermissionRow(
                        icon = Icons.Outlined.NotificationsActive,
                        title = "Notification access",
                        reason = "Read, dismiss, and reply to notifications from your Mac.",
                        granted = status.notificationListener,
                        showDivider = true,
                        onGrant = {
                            promptThenLaunch(
                                icon = Icons.Outlined.NotificationsActive,
                                title = "Enable notification access",
                                reason = "PhoneLink needs Notification Access so you can view, dismiss, and reply to alerts on your Mac."
                            ) { openNotificationListenerSettings(context) }
                        },
                        testTag = "perm_notification_listener"
                    )

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        PermissionRow(
                            icon = Icons.Outlined.Notifications,
                            title = "Post notifications",
                            reason = "Show connection status, Clipboard alerts, and Find My Phone.",
                            granted = status.postNotifications,
                            showDivider = true,
                            onGrant = {
                                promptThenLaunch(
                                    icon = Icons.Outlined.Notifications,
                                    title = "Allow notifications",
                                    reason = "Used for the persistent connection indicator, clipboard copy alerts, and Find My Phone."
                                ) { requestOrOpenSettings(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) }
                            },
                            testTag = "perm_post_notifications"
                        )
                    }

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        PermissionRow(
                            icon = Icons.Outlined.NotificationsActive,
                            title = "Full-screen Find My Phone",
                            reason = "Wake and show the STOP screen even while locked.",
                            granted = status.fullScreenIntent,
                            showDivider = true,
                            onGrant = {
                                promptThenLaunch(
                                    icon = Icons.Outlined.NotificationsActive,
                                    title = "Allow full-screen alerts",
                                    reason = "Lets Find My Phone display its full-screen STOP button when your phone is locked."
                                ) {
                                    runCatching {
                                        context.startActivity(
                                            Intent(
                                                Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                                                Uri.parse("package:${context.packageName}")
                                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    }.onFailure { openAppDetailsSettings(context) }
                                }
                            },
                            testTag = "perm_full_screen_intent"
                        )
                    }

                    PermissionRow(
                        icon = Icons.Outlined.Sms,
                        title = "SMS messages",
                        reason = "View conversations and send texts from your Mac.",
                        granted = status.sms,
                        showDivider = true,
                        onGrant = {
                            promptThenLaunch(
                                icon = Icons.Outlined.Sms,
                                title = "Allow SMS access",
                                reason = "Lets you read SMS threads and send messages directly from your paired Mac."
                            ) {
                                requestOrOpenSettings(
                                    arrayOf(
                                        Manifest.permission.READ_SMS,
                                        Manifest.permission.SEND_SMS,
                                        Manifest.permission.RECEIVE_SMS
                                    )
                                )
                            }
                        },
                        testTag = "perm_sms"
                    )

                    PermissionRow(
                        icon = Icons.Outlined.Contacts,
                        title = "Contacts",
                        reason = "Resolve caller and SMS names for your Mac.",
                        granted = status.contacts,
                        showDivider = true,
                        onGrant = {
                            promptThenLaunch(
                                icon = Icons.Outlined.Contacts,
                                title = "Allow contacts access",
                                reason = "Matches incoming phone numbers and SMS threads to contact names on your Mac."
                            ) { requestOrOpenSettings(arrayOf(Manifest.permission.READ_CONTACTS)) }
                        },
                        testTag = "perm_contacts"
                    )

                    PermissionRow(
                        icon = Icons.Outlined.Call,
                        title = "Read phone state",
                        reason = "Detect ringing, active, and ended calls.",
                        granted = status.readPhoneState,
                        showDivider = true,
                        onGrant = {
                            promptThenLaunch(
                                icon = Icons.Outlined.Call,
                                title = "Allow phone state access",
                                reason = "Notifies your Mac when an incoming or outgoing call starts or ends."
                            ) { requestOrOpenSettings(arrayOf(Manifest.permission.READ_PHONE_STATE)) }
                        },
                        testTag = "perm_read_phone_state"
                    )

                    PermissionRow(
                        icon = Icons.Outlined.PhoneCallback,
                        title = "Read call log",
                        reason = "Show the caller number on incoming calls.",
                        granted = status.readCallLog,
                        showDivider = true,
                        onGrant = {
                            promptThenLaunch(
                                icon = Icons.Outlined.PhoneCallback,
                                title = "Allow call log access",
                                reason = "Android 9+ requires Call Log access to show caller phone numbers on your Mac."
                            ) { requestOrOpenSettings(arrayOf(Manifest.permission.READ_CALL_LOG)) }
                        },
                        testTag = "perm_read_call_log"
                    )

                    PermissionRow(
                        icon = Icons.Outlined.Call,
                        title = "Answer & end calls",
                        reason = "Accept, reject, or hang up calls from your Mac.",
                        granted = status.answerPhoneCalls,
                        showDivider = true,
                        onGrant = {
                            promptThenLaunch(
                                icon = Icons.Outlined.Call,
                                title = "Allow call control",
                                reason = "Allows your Mac to answer or end phone calls on your behalf."
                            ) { requestOrOpenSettings(arrayOf(Manifest.permission.ANSWER_PHONE_CALLS)) }
                        },
                        testTag = "perm_answer_calls"
                    )

                    PermissionRow(
                        icon = Icons.Outlined.Call,
                        title = "Place calls",
                        reason = "Dial phone numbers directly from your Mac.",
                        granted = status.callPhone,
                        showDivider = true,
                        onGrant = {
                            promptThenLaunch(
                                icon = Icons.Outlined.Call,
                                title = "Allow placing calls",
                                reason = "Lets you initiate phone calls from contacts or numbers on your Mac."
                            ) { requestOrOpenSettings(arrayOf(Manifest.permission.CALL_PHONE)) }
                        },
                        testTag = "perm_call_phone"
                    )

                    PermissionRow(
                        icon = Icons.Outlined.PhotoLibrary,
                        title = "Photos & videos",
                        reason = "Browse gallery thumbnails, previews, and stream videos.",
                        granted = status.media,
                        showDivider = true,
                        onGrant = {
                            val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                arrayOf(
                                    Manifest.permission.READ_MEDIA_IMAGES,
                                    Manifest.permission.READ_MEDIA_VIDEO
                                )
                            } else {
                                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                            }
                            promptThenLaunch(
                                icon = Icons.Outlined.PhotoLibrary,
                                title = "Allow photos & videos",
                                reason = "Lets your paired Mac browse thumbnails, 2048px previews, and stream videos over Wi-Fi."
                            ) { requestOrOpenSettings(perms) }
                        },
                        testTag = "perm_media"
                    )

                    PermissionRow(
                        icon = Icons.Outlined.CameraAlt,
                        title = "Camera",
                        reason = "Scan your Mac's QR pairing code.",
                        granted = status.camera,
                        showDivider = true,
                        onGrant = {
                            promptThenLaunch(
                                icon = Icons.Outlined.CameraAlt,
                                title = "Allow camera access",
                                reason = "Only used to scan the pairing QR code displayed in the PhoneLink Mac app."
                            ) { requestOrOpenSettings(arrayOf(Manifest.permission.CAMERA)) }
                        },
                        testTag = "perm_camera"
                    )

                    PermissionRow(
                        icon = Icons.Outlined.BatterySaver,
                        title = "Unrestricted battery",
                        reason = "Keep the local link alive with the screen off.",
                        granted = status.ignoreBatteryOptimizations,
                        showDivider = false,
                        onGrant = {
                            promptThenLaunch(
                                icon = Icons.Outlined.BatterySaver,
                                title = "Disable battery optimization",
                                reason = "Prevents Android from pausing the local WebSocket bridge when your screen turns off."
                            ) { requestIgnoreBatteryOptimizations(context) }
                        },
                        testTag = "perm_battery"
                    )
                }
            }

            item {
                SectionHeader(title = "Tips", modifier = Modifier.padding(top = 8.dp))
            }

            item {
                PhoneLinkCard {
                    Text(
                        text = "Phone brands & background pop-ups",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "• Xiaomi / Redmi: Enable Autostart, \"Display pop-up windows in background\", and \"Show on lock screen\".\n" +
                            "• Vivo / Oppo: Allow background activity and auto-launch under Battery / App Management.\n" +
                            "• Samsung: Set App Battery usage to Unrestricted.",
                        style = MaterialTheme.typography.bodySmall,
                        color = extended.secondaryText
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SecondaryButton(
                            text = "App Permissions",
                            onClick = { openAppDetailsSettings(context) },
                            modifier = Modifier.weight(1f),
                            testTag = "perm_oem_app_settings_button"
                        )
                        SecondaryButton(
                            text = "Battery Settings",
                            onClick = { requestIgnoreBatteryOptimizations(context) },
                            modifier = Modifier.weight(1f),
                            testTag = "perm_oem_battery_settings_button"
                        )
                    }
                }
            }

            item {
                PhoneLinkCard {
                    Text(
                        text = "Do Not Disturb & Find My Phone",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Find My Phone plays on the Alarm stream even in Silent mode. Ensure Alarms are allowed during Do Not Disturb.",
                        style = MaterialTheme.typography.bodySmall,
                        color = extended.secondaryText
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    SecondaryButton(
                        text = "Open Do Not Disturb Settings",
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent("android.settings.ZEN_MODE_SETTINGS")
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }.onFailure {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_SOUND_SETTINGS)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

fun openNotificationListenerSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.onFailure { openAppDetailsSettings(context) }
}

private data class PermissionSnapshot(
    val notificationListener: Boolean,
    val postNotifications: Boolean,
    val fullScreenIntent: Boolean,
    val sms: Boolean,
    val contacts: Boolean,
    val readPhoneState: Boolean,
    val readCallLog: Boolean,
    val answerPhoneCalls: Boolean,
    val callPhone: Boolean,
    val media: Boolean,
    val camera: Boolean,
    val ignoreBatteryOptimizations: Boolean
) {
    companion object {
        fun capture(context: Context): PermissionSnapshot {
            fun has(perm: String): Boolean =
                ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED

            val postNotif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                has(Manifest.permission.POST_NOTIFICATIONS)
            } else true

            val fullScreen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                context.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() ?: true
            } else true

            val smsGranted = has(Manifest.permission.READ_SMS) &&
                has(Manifest.permission.SEND_SMS) &&
                has(Manifest.permission.RECEIVE_SMS)

            val mediaGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                has(Manifest.permission.READ_MEDIA_IMAGES) && has(Manifest.permission.READ_MEDIA_VIDEO)
            } else {
                has(Manifest.permission.READ_EXTERNAL_STORAGE)
            }

            val pm = context.getSystemService(PowerManager::class.java)
            val batteryIgnored = pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false

            return PermissionSnapshot(
                notificationListener = PhoneLinkNotificationListener.isAccessEnabled(context),
                postNotifications = postNotif,
                fullScreenIntent = fullScreen,
                sms = smsGranted,
                contacts = has(Manifest.permission.READ_CONTACTS),
                readPhoneState = has(Manifest.permission.READ_PHONE_STATE),
                readCallLog = has(Manifest.permission.READ_CALL_LOG),
                answerPhoneCalls = has(Manifest.permission.ANSWER_PHONE_CALLS),
                callPhone = has(Manifest.permission.CALL_PHONE),
                media = mediaGranted,
                camera = has(Manifest.permission.CAMERA),
                ignoreBatteryOptimizations = batteryIgnored
            )
        }
    }
}

fun requestIgnoreBatteryOptimizations(context: Context) {
    val intent = Intent(
        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        Uri.parse("package:${context.packageName}")
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }.onFailure {
        openAppDetailsSettings(context)
    }
}

fun openAppDetailsSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:${context.packageName}")
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
