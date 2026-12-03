package org.opentrafficmap.citstogo.ui.components

import org.opentrafficmap.citstogo.data.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.os.SystemClock
import kotlinx.coroutines.delay
import org.opentrafficmap.citstogo.ui.theme.CitsTheme
import org.opentrafficmap.citstogo.ui.ActivityLevel
import org.opentrafficmap.citstogo.ui.ActivityLogEntry

/** Material's disabled-content alpha. */
internal const val DisabledContentAlpha = 0.38f

/**
 * Switch colours for switches on cards. The default unchecked handle has too little contrast with
 * this palette (target about 3:1, WCAG 1.4.11), and Material composites disabled states over
 * `surface` instead of the card.
 */
@Composable
internal fun citsSwitchColors(): SwitchColors {
    val card = CitsTheme.colors.card
    val disabled = CitsTheme.colors.disabled
    val offInk = CitsTheme.colors.switchOffInk
    val fadedHandle = disabled.copy(alpha = 0.35f).compositeOver(card)
    return SwitchDefaults.colors(
        uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        uncheckedThumbColor = offInk,
        uncheckedBorderColor = offInk.copy(alpha = 0.55f).compositeOver(card),
        disabledCheckedTrackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.20f).compositeOver(card),
        disabledCheckedThumbColor = fadedHandle,
        disabledCheckedBorderColor = Color.Transparent,
        disabledUncheckedTrackColor = disabled.copy(alpha = 0.25f).compositeOver(card),
        disabledUncheckedThumbColor = fadedHandle,
        disabledUncheckedBorderColor = disabled.copy(alpha = 0.25f).compositeOver(card),
    )
}

@Composable
fun AppHeader(title: String, onOpenMenu: () -> Unit, subtitle: String? = null, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onOpenMenu) {
                Icon(
                    imageVector = Icons.Rounded.Menu,
                    contentDescription = "Open navigation menu",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(28.dp),
                )
            }
            Text(
                title,
                fontSize = 26.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
        }
        if (subtitle != null) {
            Text(
                subtitle,
                fontSize = 14.sp,
                fontWeight = FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 44.dp, top = 4.dp, bottom = 8.dp),
            )
        }
    }
}

@Composable
fun EventLog(logLine: String, lastError: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(CitsTheme.colors.card, RoundedCornerShape(8.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (logLine.isNotBlank()) Text(logLine, style = MaterialTheme.typography.bodyMedium)
        if (lastError.isNotBlank()) Text(lastError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun ActivityRow(entry: ActivityLogEntry) {
    val levelColor = when (entry.level) {
        ActivityLevel.INFO -> CitsTheme.colors.success
        ActivityLevel.WARN -> CitsTheme.colors.warning
        ActivityLevel.ERROR -> MaterialTheme.colorScheme.error
    }
    val levelBackground = when (entry.level) {
        ActivityLevel.INFO -> CitsTheme.colors.successContainer
        ActivityLevel.WARN -> CitsTheme.colors.warningContainer
        ActivityLevel.ERROR -> MaterialTheme.colorScheme.errorContainer
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("●", color = levelColor, style = MaterialTheme.typography.labelSmall)
        Text(entry.timestamp, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.width(64.dp))
        Text(
            entry.level.name,
            modifier = Modifier.background(levelBackground, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            color = levelColor,
            fontWeight = FontWeight.SemiBold,
        )
        Text(entry.message, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
    }
}

@Composable
fun rememberPacketRate(packets: Long, running: Boolean): Double {
    val currentPackets by rememberUpdatedState(packets)
    var rate by remember { mutableStateOf(0.0) }
    val samples = remember { ArrayDeque<Pair<Long, Long>>() }
    LaunchedEffect(running) {
        samples.clear()
        rate = 0.0
        if (!running) return@LaunchedEffect
        while (true) {
            val now = SystemClock.elapsedRealtime()
            samples.addLast(now to currentPackets)
            while (samples.size > 1 && now - samples.first().first > 3_000L) samples.removeFirst()
            if (samples.size > 1) {
                val oldest = samples.first()
                val elapsedSeconds = (now - oldest.first) / 1000.0
                val delta = (currentPackets - oldest.second).coerceAtLeast(0L)
                rate = if (elapsedSeconds > 0.0) delta / elapsedSeconds else 0.0
            }
            delay(500L)
        }
    }
    return rate
}

/** Small rounded status label, e.g. a node phase. Colours come from the caller's theme roles. */
@Composable
fun StatusChip(text: String, container: Color, content: Color, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier
            .background(container, RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 3.dp),
        color = content,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
    )
}
