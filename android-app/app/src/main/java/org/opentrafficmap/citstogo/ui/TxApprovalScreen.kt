package org.opentrafficmap.citstogo.ui

import org.opentrafficmap.citstogo.data.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Rule
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import android.os.SystemClock
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import kotlin.math.sin
import kotlinx.coroutines.delay
import org.opentrafficmap.citstogo.ui.components.DragConfirmDirection
import org.opentrafficmap.citstogo.ui.components.DragConfirmSlider
import org.opentrafficmap.citstogo.ui.theme.CitsTheme

private const val CONFETTI_DURATION_MS = 1_600L

@Composable
fun TxApprovalSlider(
    position: Float,
    onPositionChange: (Float) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val ink = if (enabled) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onSurfaceVariant
    DragConfirmSlider(
        position = position,
        onPositionChange = onPositionChange,
        enabled = enabled,
        direction = DragConfirmDirection.LeftToRight,
        trackColor = if (enabled) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.outlineVariant,
        fillColor = if (enabled) MaterialTheme.colorScheme.error else CitsTheme.colors.disabled,
        thumbRingColor = if (enabled) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.outline,
        modifier = modifier.height(96.dp),
    ) { center, _ ->
        val arrowLength = 22.dp.toPx()
        val arrowHead = 8.dp.toPx()
        val arrowStart = Offset(center.x - arrowLength / 2f, center.y)
        val arrowEnd = Offset(center.x + arrowLength / 2f, center.y)
        drawLine(ink, arrowStart, arrowEnd, 4.dp.toPx(), StrokeCap.Round)
        drawLine(ink, arrowEnd, Offset(arrowEnd.x - arrowHead, arrowEnd.y - arrowHead), 4.dp.toPx(), StrokeCap.Round)
        drawLine(ink, arrowEnd, Offset(arrowEnd.x - arrowHead, arrowEnd.y + arrowHead), 4.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
fun ConfettiOverlay(run: Int) {
    if (run <= 0) return
    var progress by remember(run) { mutableStateOf(0f) }
    val colors = CitsTheme.colors.confetti
    val confetti = remember(run) {
        List(72) { index ->
            ConfettiPiece(
                startX = ((index * 37) % 100) / 100f,
                drift = (((index * 17) % 41) - 20) / 100f,
                spin = ((index % 9) + 2).toFloat(),
                color = colors[index % colors.size],
            )
        }
    }
    LaunchedEffect(run) {
        val startMs = SystemClock.elapsedRealtime()
        do {
            progress = ((SystemClock.elapsedRealtime() - startMs) / CONFETTI_DURATION_MS.toFloat()).coerceIn(0f, 1f)
            delay(16L)
        } while (progress < 1f)
    }
    if (progress >= 1f) return
    androidx.compose.foundation.Canvas(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.safeDrawing),
    ) {
        val eased = 1f - (1f - progress) * (1f - progress)
        confetti.forEachIndexed { index, piece ->
            val x = size.width * (
                piece.startX +
                    piece.drift * eased +
                    sin((progress * piece.spin + index) * 2.1f) * 0.025f
                )
            val y = size.height * (-0.1f + eased * 1.15f) - ((index % 6) * 22.dp.toPx())
            if (y < -24.dp.toPx() || y > size.height + 24.dp.toPx()) return@forEachIndexed
            drawRoundRect(
                color = piece.color.copy(alpha = (1f - progress).coerceIn(0.2f, 1f)),
                topLeft = Offset(x, y),
                size = Size(8.dp.toPx(), 16.dp.toPx()),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            )
        }
    }
}

private data class ConfettiPiece(
    val startX: Float,
    val drift: Float,
    val spin: Float,
    val color: Color,
)

@Composable
fun TxApprovalScreen(
    state: TxApprovalPromptState,
    onGrantApproval: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state == TxApprovalPromptState.Hidden) return
    var sliderPosition by rememberSaveable(state) {
        mutableStateOf(if (state == TxApprovalPromptState.Granting) 1f else 0f)
    }
    var submitted by rememberSaveable(state) { mutableStateOf(state == TxApprovalPromptState.Granting) }
    var confirmed by rememberSaveable(state) { mutableStateOf(state == TxApprovalPromptState.Granting) }
    val granting = state == TxApprovalPromptState.Granting
    Column(
        modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            TxApprovalSectionCard(
                icon = Icons.Rounded.PrivacyTip,
                containerColor = CitsTheme.colors.errorLight,
                iconTint = MaterialTheme.colorScheme.error,
                title = "Regulation",
                subtitle = "The 5.9 GHz ITS band is protected spectrum",
            ) {
                TxApprovalBullet("Reserved for road-safety communications and regulated in most countries.")
                TxApprovalBullet("In the EU, use follows Commission Decision 2009/449/EC and the ETSI EN 302 663 / EN 302 636 standards.")
                TxApprovalBullet("Elsewhere, national spectrum authorities set the rules, and a licence may be required.")
                TxApprovalBullet("This app grants no rights and cannot verify your authorisation.")
            }
            TxApprovalSectionCard(
                icon = Icons.Rounded.Rule,
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                iconTint = MaterialTheme.colorScheme.tertiary,
                title = "Implications",
                subtitle = "What approving commits you to",
            ) {
                TxApprovalBullet("You act as the radio operator and are responsible for everything this device transmits.")
                TxApprovalBullet("Transmit only where you are authorised, or inside a shielded test setup.")
                TxApprovalBullet("Never inject deceptive or spoofed traffic into a live road environment.")
                TxApprovalBullet("Approval covers CAM broadcast and SREM requests until you revoke it in Settings.")
            }
            if (granting) {
                Text(
                    "TX approval granted. Returning home...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.secondary,
                )
            } else {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = CitsTheme.colors.card,
                    ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = confirmed,
                            onCheckedChange = { confirmed = it },
                            modifier = Modifier.testTag("tx_approval_confirm"),
                        )
                        Text(
                            "I confirm that I am authorised to transmit in this environment.",
                            modifier = Modifier.padding(start = 4.dp, end = 8.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        }
        Text(
            when {
                granting -> "TX approval granted."
                confirmed -> "Pull the red handle fully from left to right to approve TX."
                else -> "Tick the confirmation above to unlock the red handle."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
        TxApprovalSlider(
            position = sliderPosition,
            onPositionChange = {
                sliderPosition = it
                if (!submitted && it >= 0.995f) {
                    submitted = true
                    sliderPosition = 1f
                    onGrantApproval()
                }
            },
            enabled = confirmed && !granting,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
                .testTag("tx_approval_slider"),
        )
    }
}

@Composable
private fun TxApprovalSectionCard(
    icon: ImageVector,
    containerColor: Color,
    iconTint: Color,
    title: String,
    subtitle: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = CitsTheme.colors.card,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(containerColor),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                ) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.padding(vertical = 4.dp),
            )
            content()
        }
    }
}

@Composable
private fun TxApprovalBullet(text: String) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "•",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
