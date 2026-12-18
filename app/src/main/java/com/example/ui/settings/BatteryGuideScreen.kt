package com.example.ui.settings

import android.os.Build
import android.os.PowerManager
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.ui.components.ChipTone
import com.example.ui.components.PhoneLinkCard
import com.example.ui.components.PhoneLinkIconButton
import com.example.ui.components.PhoneLinkTokens
import com.example.ui.components.PrimaryButton
import com.example.ui.components.SectionHeader
import com.example.ui.components.SecondaryButton
import com.example.ui.components.StatusChip
import com.example.ui.theme.LocalExtendedColors

private data class OemBatteryGuide(
    val brand: String,
    val skin: String,
    val steps: List<String>
)

private val oemGuides = listOf(
    OemBatteryGuide(
        brand = "Xiaomi",
        skin = "MIUI / HyperOS",
        steps = listOf(
            "Open Settings → Apps → Manage apps → PhoneLink.",
            "Enable Autostart.",
            "Tap Battery saver → select No restrictions.",
            "In Recents, long-press PhoneLink and tap the Lock icon."
        )
    ),
    OemBatteryGuide(
        brand = "Oppo",
        skin = "ColorOS",
        steps = listOf(
            "Open Settings → Apps → App management → PhoneLink.",
            "Tap Battery usage → enable Allow background activity and Allow auto-launch.",
            "Turn off Manage app if unused."
        )
    ),
    OemBatteryGuide(
        brand = "Vivo",
        skin = "Funtouch OS / OriginOS",
        steps = listOf(
            "Open Settings → Battery → Background power consumption management.",
            "Find PhoneLink and select High background power usage.",
            "Open iManager → App manager → Autostart → enable PhoneLink."
        )
    ),
    OemBatteryGuide(
        brand = "Samsung",
        skin = "One UI",
        steps = listOf(
            "Open Settings → Apps → PhoneLink → Battery → select Unrestricted.",
            "Open Settings → Device care → Battery → Background usage limits.",
            "Add PhoneLink to Never auto sleeping apps."
        )
    ),
    OemBatteryGuide(
        brand = "OnePlus",
        skin = "OxygenOS",
        steps = listOf(
            "Open Settings → Apps → App management → PhoneLink → Battery usage.",
            "Enable Allow foreground activity, Allow background activity, and Allow auto-launch.",
            "Lock PhoneLink in the Recents app switcher."
        )
    ),
    OemBatteryGuide(
        brand = "Realme",
        skin = "Realme UI",
        steps = listOf(
            "Open Settings → App management → App list → PhoneLink → Battery usage.",
            "Enable Allow background activity and Allow auto-launch.",
            "Disable Pause app activity if unused."
        )
    ),
    OemBatteryGuide(
        brand = "Huawei",
        skin = "EMUI / HarmonyOS",
        steps = listOf(
            "Open Settings → Battery → App launch.",
            "Find PhoneLink and toggle Manage automatically OFF.",
            "In the popup, enable Auto-launch, Secondary launch, and Run in background."
        )
    )
)

@Composable
fun BatteryGuideScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val extended = LocalExtendedColors.current
    var refreshTick by remember { mutableIntStateOf(0) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val isIgnoring = remember(refreshTick) {
        context.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(context.packageName) ?: false
    }

    val deviceBrand = remember { Build.MANUFACTURER.orEmpty() }
    val sortedGuides = remember(deviceBrand) {
        oemGuides.sortedByDescending { it.brand.equals(deviceBrand, ignoreCase = true) }
    }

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
                    text = "Battery & background",
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Keep PhoneLink alive across OEM power savers",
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
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Ignore battery optimization",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (isIgnoring) {
                                    "Unrestricted access granted. Android won't throttle the WebSocket service."
                                } else {
                                    "Recommended so your Mac stays reachable while the screen is off."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = extended.secondaryText
                            )
                        }
                        StatusChip(
                            label = if (isIgnoring) "Granted" else "Needed",
                            tone = if (isIgnoring) ChipTone.SUCCESS else ChipTone.WARNING
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (!isIgnoring) {
                            PrimaryButton(
                                text = "Allow Unrestricted",
                                onClick = { requestIgnoreBatteryOptimizations(context) },
                                icon = Icons.Outlined.BatterySaver,
                                modifier = Modifier.weight(1f),
                                testTag = "ignore_battery_opt_button"
                            )
                        }
                        SecondaryButton(
                            text = "App Battery Settings",
                            onClick = { openAppDetailsSettings(context) },
                            icon = Icons.Outlined.Settings,
                            modifier = Modifier.weight(1f),
                            testTag = "open_app_battery_settings_button"
                        )
                    }
                }
            }

            item {
                SectionHeader(title = "Device guides", modifier = Modifier.padding(top = 8.dp))
            }

            items(sortedGuides, key = { it.brand }) { guide ->
                val isCurrentBrand = guide.brand.equals(deviceBrand, ignoreCase = true)
                var expanded by remember { mutableStateOf(isCurrentBrand) }

                PhoneLinkCard(onClick = { expanded = !expanded }) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = guide.brand,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                if (isCurrentBrand) {
                                    StatusChip(label = "This device", tone = ChipTone.ACCENT)
                                }
                            }
                            Text(
                                text = guide.skin,
                                style = MaterialTheme.typography.bodySmall,
                                color = extended.secondaryText
                            )
                        }
                        Icon(
                            imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            contentDescription = if (expanded) "Collapse" else "Expand",
                            tint = extended.secondaryText
                        )
                    }

                    AnimatedVisibility(visible = expanded) {
                        Column(
                            modifier = Modifier.padding(top = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            guide.steps.forEachIndexed { index, step ->
                                Text(
                                    text = "${index + 1}. $step",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
