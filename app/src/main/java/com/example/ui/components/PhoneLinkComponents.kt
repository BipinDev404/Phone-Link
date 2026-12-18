package com.example.ui.components

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ui.theme.LocalExtendedColors
import com.example.ui.theme.rememberReduceMotion
import com.example.ui.theme.tabular
import java.util.UUID
import kotlinx.coroutines.delay

object PhoneLinkTokens {
    val ScreenPadding = 16.dp
    val CardGap = 16.dp
    val CardPadding = 16.dp
    val SectionGap = 32.dp
    val MaxContentWidth = 640.dp

    val CardRadius = 20.dp
    val ButtonRadius = 14.dp
    val FieldRadius = 12.dp
    val ChipRadius = 10.dp
    val PopupRadius = 24.dp
    val SheetTopRadius = 28.dp
    val IconTileRadius = 10.dp
    val IconTileSize = 36.dp
}

@Composable
private fun rememberPressScale(interactionSource: MutableInteractionSource): Float {
    val reduceMotion = rememberReduceMotion()
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) 0.97f else 1f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 400f),
        label = "press_scale"
    )
    return scale
}

@Composable
fun PhoneLinkCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(PhoneLinkTokens.CardPadding),
    elevated: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val extended = LocalExtendedColors.current
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val scale = if (onClick != null) rememberPressScale(interactionSource) else 1f
    val shape = RoundedCornerShape(PhoneLinkTokens.CardRadius)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .scale(scale)
            .then(
                if (onClick != null) {
                    Modifier
                        .clip(shape)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onClick()
                        }
                } else {
                    Modifier
                }
            ),
        shape = shape,
        color = if (elevated) extended.cardElevated else extended.card,
        border = BorderStroke(1.dp, extended.cardBorder)
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content
        )
    }
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    actionTestTag: String? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (actionLabel != null && onAction != null) {
            PhoneLinkTextButton(
                text = actionLabel,
                onClick = onAction,
                testTag = actionTestTag
            )
        }
    }
}

@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    iconTint: Color? = null,
    subtitle: String? = null,
    trailingText: String? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    showChevron: Boolean = false,
    showDivider: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    testTag: String? = null
) {
    val extended = LocalExtendedColors.current
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val rowModifier = modifier
        .fillMaxWidth()
        .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
        .then(
            if (onClick != null) {
                Modifier.clickable(
                    enabled = enabled,
                    interactionSource = interactionSource,
                    indication = androidx.compose.material3.ripple()
                ) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
            } else {
                Modifier
            }
        )

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = rowModifier
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .alpha(if (enabled) 1f else 0.55f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier
                        .size(PhoneLinkTokens.IconTileSize)
                        .clip(RoundedCornerShape(PhoneLinkTokens.IconTileRadius))
                        .background(extended.cardElevated),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint ?: MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = extended.secondaryText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (trailingText != null) {
                Text(
                    text = trailingText,
                    style = MaterialTheme.typography.bodySmall.tabular(),
                    color = extended.secondaryText,
                    maxLines = 1
                )
            }
            if (trailingContent != null) {
                trailingContent()
            }
            if (showChevron) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = extended.tertiaryText,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        if (showDivider) {
            val startInset = if (icon != null) 64.dp else 16.dp
            HorizontalDivider(
                modifier = Modifier.padding(start = startInset, end = 16.dp),
                thickness = 1.dp,
                color = extended.divider
            )
        }
    }
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    testTag: String? = null
) {
    val extended = LocalExtendedColors.current
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale = rememberPressScale(interactionSource)
    val bgColor by animateColorAsState(
        targetValue = if (pressed) extended.primaryPressed else MaterialTheme.colorScheme.primary,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 400f),
        label = "primary_btn_bg"
    )

    Button(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .heightIn(min = 48.dp)
            .scale(scale)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        shape = RoundedCornerShape(PhoneLinkTokens.ButtonRadius),
        colors = ButtonDefaults.buttonColors(
            containerColor = bgColor,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            disabledContainerColor = extended.cardElevated,
            disabledContentColor = extended.tertiaryText
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    isDestructive: Boolean = false,
    testTag: String? = null
) {
    val extended = LocalExtendedColors.current
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val scale = rememberPressScale(interactionSource)

    OutlinedButton(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .heightIn(min = 48.dp)
            .scale(scale)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        shape = RoundedCornerShape(PhoneLinkTokens.ButtonRadius),
        border = BorderStroke(1.dp, extended.cardBorder),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = extended.cardElevated,
            contentColor = if (isDestructive) extended.danger else MaterialTheme.colorScheme.onSurface,
            disabledContentColor = extended.tertiaryText
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun PhoneLinkTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isDestructive: Boolean = false,
    testTag: String? = null
) {
    val extended = LocalExtendedColors.current
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .heightIn(min = 48.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        shape = RoundedCornerShape(PhoneLinkTokens.ButtonRadius),
        colors = ButtonDefaults.textButtonColors(
            contentColor = if (isDestructive) extended.danger else MaterialTheme.colorScheme.primary,
            disabledContentColor = extended.tertiaryText
        )
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun PhoneLinkIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    elevated: Boolean = true,
    testTag: String? = null
) {
    val extended = LocalExtendedColors.current
    IconButton(
        onClick = onClick,
        modifier = modifier.then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
    ) {
        Box(
            modifier = Modifier
                .size(PhoneLinkTokens.IconTileSize)
                .clip(RoundedCornerShape(PhoneLinkTokens.IconTileRadius))
                .background(if (elevated) extended.cardElevated else Color.Transparent),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint ?: MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

enum class StatusTone {
    CONNECTED,
    CONNECTING,
    OFFLINE,
    ERROR
}

@Composable
fun StatusDot(
    tone: StatusTone,
    modifier: Modifier = Modifier,
    size: Dp = 8.dp
) {
    val extended = LocalExtendedColors.current
    val reduceMotion = rememberReduceMotion()
    val targetColor = when (tone) {
        StatusTone.CONNECTED -> MaterialTheme.colorScheme.primary
        StatusTone.CONNECTING -> extended.warning
        StatusTone.ERROR -> extended.danger
        StatusTone.OFFLINE -> extended.muted
    }
    val dotColor by animateColorAsState(
        targetValue = targetColor,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 400f),
        label = "status_dot_color"
    )

    val shouldPulse = tone == StatusTone.CONNECTING && !reduceMotion
    val infiniteTransition = rememberInfiniteTransition(label = "status_dot_pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (shouldPulse) 1.9f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse_scale"
    )
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = if (shouldPulse) 0.45f else 0f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse_alpha"
    )

    Box(
        modifier = modifier.size(size * 2),
        contentAlignment = Alignment.Center
    ) {
        if (shouldPulse) {
            Box(
                modifier = Modifier
                    .size(size)
                    .scale(pulseScale)
                    .alpha(pulseAlpha)
                    .clip(CircleShape)
                    .background(dotColor)
            )
        }
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(dotColor)
        )
    }
}

enum class ChipTone {
    SUCCESS,
    WARNING,
    ERROR,
    ACCENT,
    NEUTRAL
}

@Composable
fun StatusChip(
    label: String,
    tone: ChipTone,
    modifier: Modifier = Modifier
) {
    val extended = LocalExtendedColors.current
    val (bg, fg) = when (tone) {
        ChipTone.SUCCESS -> extended.success.copy(alpha = 0.14f) to extended.success
        ChipTone.WARNING -> extended.warning.copy(alpha = 0.14f) to extended.warning
        ChipTone.ERROR -> extended.danger.copy(alpha = 0.14f) to extended.danger
        ChipTone.ACCENT -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) to MaterialTheme.colorScheme.primary
        ChipTone.NEUTRAL -> extended.cardElevated to extended.secondaryText
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(PhoneLinkTokens.ChipRadius),
        color = bg
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
            color = fg,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun UnreadBadge(
    count: Int,
    modifier: Modifier = Modifier
) {
    if (count <= 0) return
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primary
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            style = MaterialTheme.typography.labelSmall.tabular().copy(fontWeight = FontWeight.SemiBold),
            color = Color.White,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
fun PhoneLinkProgressBar(
    progress: Float,
    modifier: Modifier = Modifier
) {
    val extended = LocalExtendedColors.current
    LinearProgressIndicator(
        progress = { progress.coerceIn(0f, 1f) },
        modifier = modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(CircleShape),
        color = MaterialTheme.colorScheme.primary,
        trackColor = extended.cardElevated,
        strokeCap = StrokeCap.Round
    )
}

@Composable
fun PhoneLinkAvatar(
    name: String,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp
) {
    val extended = LocalExtendedColors.current
    val initials = remember(name) {
        val parts = name.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        when {
            parts.size >= 2 -> "${parts[0].first()}${parts[1].first()}".uppercase()
            parts.size == 1 -> parts[0].take(2).uppercase()
            else -> "MC"
        }
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(extended.cardElevated),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initials,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
fun SegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    testTags: List<String> = emptyList()
) {
    val extended = LocalExtendedColors.current
    val haptic = LocalHapticFeedback.current

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        shape = RoundedCornerShape(14.dp),
        color = extended.surfaceBase,
        border = BorderStroke(1.dp, extended.cardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            options.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                val containerColor by animateColorAsState(
                    targetValue = if (selected) extended.cardElevated else Color.Transparent,
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = 400f),
                    label = "seg_bg_$index"
                )
                val textColor by animateColorAsState(
                    targetValue = if (selected) MaterialTheme.colorScheme.onSurface else extended.secondaryText,
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = 400f),
                    label = "seg_fg_$index"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(containerColor)
                        .then(
                            if (index < testTags.size) Modifier.testTag(testTags[index]) else Modifier
                        )
                        .clickable(role = Role.Tab) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(index)
                        }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        ),
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    testTag: String? = null
) {
    val extended = LocalExtendedColors.current
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        shape = RoundedCornerShape(PhoneLinkTokens.FieldRadius),
        color = extended.card,
        border = BorderStroke(1.dp, extended.cardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                tint = extended.secondaryText,
                modifier = Modifier.size(18.dp)
            )
            Box(modifier = Modifier.weight(1f)) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyLarge,
                        color = extended.tertiaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (value.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(extended.cardElevated)
                        .clickable { onValueChange("") },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Clear search",
                        tint = extended.secondaryText,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun DisconnectedBanner(
    onReconnect: () -> Unit,
    modifier: Modifier = Modifier,
    message: String = "Mac not connected"
) {
    val extended = LocalExtendedColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = extended.surfaceBase,
        border = BorderStroke(1.dp, extended.cardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            StatusDot(tone = StatusTone.OFFLINE)
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = extended.secondaryText,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            PhoneLinkTextButton(
                text = "Reconnect",
                onClick = onReconnect,
                testTag = "disconnected_banner_reconnect"
            )
        }
    }
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    actionTestTag: String? = null
) {
    val extended = LocalExtendedColors.current
    PhoneLinkCard(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(if (isError) extended.danger.copy(alpha = 0.12f) else extended.cardElevated),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (isError) extended.danger else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(40.dp)
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyLarge,
                color = extended.secondaryText,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 320.dp)
            )
            if (actionLabel != null && onAction != null) {
                Spacer(modifier = Modifier.height(4.dp))
                PrimaryButton(
                    text = actionLabel,
                    onClick = onAction,
                    testTag = actionTestTag
                )
            }
        }
    }
}

@Composable
fun PermissionRow(
    icon: ImageVector,
    title: String,
    reason: String,
    granted: Boolean,
    onGrant: () -> Unit,
    modifier: Modifier = Modifier,
    showDivider: Boolean = false,
    testTag: String? = null
) {
    ListRow(
        title = title,
        subtitle = reason,
        icon = icon,
        showDivider = showDivider,
        modifier = modifier,
        trailingContent = {
            if (granted) {
                StatusChip(label = "Granted", tone = ChipTone.SUCCESS)
            } else {
                PrimaryButton(
                    text = "Grant",
                    onClick = onGrant,
                    testTag = testTag
                )
            }
        }
    )
}

@Composable
fun PhoneLinkSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    testTag: String? = null
) {
    val haptic = LocalHapticFeedback.current
    val extended = LocalExtendedColors.current
    Switch(
        checked = checked,
        onCheckedChange = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onCheckedChange(it)
        },
        modifier = modifier.then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = MaterialTheme.colorScheme.primary,
            uncheckedThumbColor = extended.secondaryText,
            uncheckedTrackColor = extended.cardElevated,
            uncheckedBorderColor = extended.cardBorder
        )
    )
}

@Composable
fun ShimmerBox(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp
) {
    val extended = LocalExtendedColors.current
    val reduceMotion = rememberReduceMotion()
    if (reduceMotion) {
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(cornerRadius))
                .background(extended.cardElevated)
        )
        return
    }
    val transition = rememberInfiniteTransition(label = "shimmer")
    val translate by transition.animateFloat(
        initialValue = -300f,
        targetValue = 900f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmer_x"
    )
    val brush = Brush.linearGradient(
        colors = listOf(
            extended.cardElevated,
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
            extended.cardElevated
        ),
        start = Offset(translate, 0f),
        end = Offset(translate + 300f, 150f)
    )
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(brush)
    )
}

@Composable
fun PhoneLinkDialog(
    onDismissRequest: () -> Unit,
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    icon: ImageVector? = null,
    dismissLabel: String? = "Cancel",
    onDismiss: (() -> Unit)? = null,
    isDestructive: Boolean = false,
    dismissOnConfirm: Boolean = true
) {
    val extended = LocalExtendedColors.current
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(extended.scrim)
                .then(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Modifier.blur(8.dp)
                    } else {
                        Modifier
                    }
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismissRequest
                ),
            contentAlignment = Alignment.Center
        ) {}

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.88f)
                    .widthIn(max = 400.dp)
                    .shadow(
                        elevation = 16.dp,
                        shape = RoundedCornerShape(PhoneLinkTokens.PopupRadius),
                        ambientColor = extended.popupShadow,
                        spotColor = extended.popupShadow
                    ),
                shape = RoundedCornerShape(PhoneLinkTokens.PopupRadius),
                color = extended.card,
                border = BorderStroke(1.dp, extended.cardBorder)
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = if (icon != null) Alignment.CenterHorizontally else Alignment.Start
                ) {
                    if (icon != null) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isDestructive) extended.danger.copy(alpha = 0.14f)
                                    else MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = if (isDestructive) extended.danger else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                    }

                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = if (icon != null) TextAlign.Center else TextAlign.Start
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyLarge,
                        color = extended.secondaryText,
                        textAlign = if (icon != null) TextAlign.Center else TextAlign.Start
                    )
                    Spacer(modifier = Modifier.height(24.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (dismissLabel != null) {
                            SecondaryButton(
                                text = dismissLabel,
                                onClick = {
                                    onDismiss?.invoke()
                                    onDismissRequest()
                                },
                                modifier = Modifier.weight(1f),
                                testTag = "dialog_dismiss_button"
                            )
                        }
                        if (isDestructive) {
                            SecondaryButton(
                                text = confirmLabel,
                                onClick = {
                                    onConfirm()
                                    if (dismissOnConfirm) onDismissRequest()
                                },
                                isDestructive = true,
                                modifier = Modifier.weight(1f),
                                testTag = "dialog_confirm_button"
                            )
                        } else {
                            PrimaryButton(
                                text = confirmLabel,
                                onClick = {
                                    onConfirm()
                                    if (dismissOnConfirm) onDismissRequest()
                                },
                                modifier = Modifier.weight(1f),
                                testTag = "dialog_confirm_button"
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneLinkBottomSheet(
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val extended = LocalExtendedColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        shape = RoundedCornerShape(
            topStart = PhoneLinkTokens.SheetTopRadius,
            topEnd = PhoneLinkTokens.SheetTopRadius
        ),
        containerColor = extended.card,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        scrimColor = extended.scrim,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 8.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(extended.tertiaryText)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            content = content
        )
    }
}

enum class ToastTone {
    INFO,
    SUCCESS,
    ERROR
}

data class PhoneLinkToastItem(
    val id: String = UUID.randomUUID().toString(),
    val message: String,
    val tone: ToastTone = ToastTone.INFO
)

@Stable
class ToastController {
    private val _items = mutableStateListOf<PhoneLinkToastItem>()
    val items: List<PhoneLinkToastItem> get() = _items

    fun show(message: String, tone: ToastTone = ToastTone.INFO) {
        val next = PhoneLinkToastItem(message = message, tone = tone)
        _items.add(next)
        while (_items.size > 2) {
            _items.removeAt(0)
        }
    }

    fun dismiss(id: String) {
        _items.removeAll { it.id == id }
    }
}

val LocalToastController = staticCompositionLocalOf<ToastController> {
    error("ToastController not provided")
}

@Composable
fun ToastHost(
    controller: ToastController,
    modifier: Modifier = Modifier
) {
    val extended = LocalExtendedColors.current
    val reduceMotion = rememberReduceMotion()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        controller.items.forEach { toast ->
            LaunchedEffect(toast.id) {
                delay(3_000L)
                controller.dismiss(toast.id)
            }

            var dragOffset by remember(toast.id) { mutableFloatStateOf(0f) }
            val icon = when (toast.tone) {
                ToastTone.SUCCESS -> Icons.Outlined.CheckCircle
                ToastTone.ERROR -> Icons.Outlined.ErrorOutline
                ToastTone.INFO -> Icons.Outlined.Info
            }
            val iconTint = when (toast.tone) {
                ToastTone.SUCCESS -> extended.success
                ToastTone.ERROR -> extended.danger
                ToastTone.INFO -> MaterialTheme.colorScheme.primary
            }

            AnimatedVisibility(
                visible = true,
                enter = if (reduceMotion) fadeIn() else fadeIn() + slideInVertically { it / 2 },
                exit = if (reduceMotion) fadeOut() else fadeOut() + slideOutVertically { it / 2 }
            ) {
                Surface(
                    modifier = Modifier
                        .shadow(
                            elevation = 12.dp,
                            shape = CircleShape,
                            ambientColor = extended.popupShadow,
                            spotColor = extended.popupShadow
                        )
                        .pointerInput(toast.id) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    if (kotlin.math.abs(dragOffset) > 48f) {
                                        controller.dismiss(toast.id)
                                    }
                                    dragOffset = 0f
                                }
                            ) { _, dragAmount ->
                                dragOffset += dragAmount
                            }
                        }
                        .semantics { contentDescription = toast.message },
                    shape = CircleShape,
                    color = extended.cardElevated,
                    border = BorderStroke(1.dp, extended.cardBorder)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = toast.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
