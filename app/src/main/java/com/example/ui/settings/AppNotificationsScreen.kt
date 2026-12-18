package com.example.ui.settings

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
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.ui.InstalledAppItem
import com.example.ui.components.EmptyState
import com.example.ui.components.ListRow
import com.example.ui.components.PhoneLinkCard
import com.example.ui.components.PhoneLinkIconButton
import com.example.ui.components.PhoneLinkSwitch
import com.example.ui.components.PhoneLinkTokens
import com.example.ui.components.SearchField
import com.example.ui.components.ShimmerBox
import com.example.ui.theme.LocalExtendedColors

@Composable
fun AppNotificationsScreen(
    apps: List<InstalledAppItem>,
    isLoading: Boolean,
    disabledPackages: Set<String>,
    onLoadApps: () -> Unit,
    onToggleApp: (packageName: String, enabled: Boolean) -> Unit,
    onBack: () -> Unit
) {
    val extended = LocalExtendedColors.current
    var query by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        onLoadApps()
    }

    val filtered = remember(apps, query) {
        val clean = query.trim().lowercase()
        if (clean.isEmpty()) apps
        else apps.filter {
            it.label.lowercase().contains(clean) || it.packageName.lowercase().contains(clean)
        }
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
                    text = "App notifications",
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Choose which apps forward alerts to your Mac",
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
                SearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "Search installed apps…",
                    testTag = "app_filter_search"
                )
            }

            if (isLoading) {
                item {
                    PhoneLinkCard(contentPadding = PaddingValues(0.dp)) {
                        repeat(6) { idx ->
                            Column(modifier = Modifier.padding(16.dp)) {
                                ShimmerBox(modifier = Modifier.fillMaxWidth(0.5f).height(16.dp))
                                Spacer(modifier = Modifier.height(6.dp))
                                ShimmerBox(modifier = Modifier.fillMaxWidth(0.75f).height(12.dp))
                            }
                            if (idx < 5) {
                                androidx.compose.material3.HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    thickness = 1.dp,
                                    color = extended.divider
                                )
                            }
                        }
                    }
                }
            } else if (filtered.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Outlined.Apps,
                        title = "No matching apps",
                        subtitle = "Try a different app name or package search.",
                        actionLabel = "Clear search",
                        onAction = { query = "" }
                    )
                }
            } else {
                item {
                    PhoneLinkCard(contentPadding = PaddingValues(0.dp)) {
                        filtered.forEachIndexed { idx, app ->
                            val enabled = app.packageName !in disabledPackages
                            ListRow(
                                title = app.label,
                                subtitle = app.packageName,
                                showDivider = idx < filtered.lastIndex,
                                trailingContent = {
                                    PhoneLinkSwitch(
                                        checked = enabled,
                                        onCheckedChange = { onToggleApp(app.packageName, it) }
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
