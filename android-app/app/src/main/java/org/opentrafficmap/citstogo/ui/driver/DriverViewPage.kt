package org.opentrafficmap.citstogo.ui.driver

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.testTag
import org.opentrafficmap.citstogo.data.PhonePlacement
import org.opentrafficmap.citstogo.ui.components.PlacementOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.intersection.DriverSignal
import org.opentrafficmap.citstogo.intersection.SignalColor
import org.opentrafficmap.citstogo.intersection.TimingQuality
import org.opentrafficmap.citstogo.intersection.TurnDirection
import org.opentrafficmap.citstogo.intersection.cardColorResId
import org.opentrafficmap.citstogo.livemap.MapPresentation
import org.opentrafficmap.citstogo.ui.map.MapLibreSurface
import org.opentrafficmap.citstogo.ui.theme.CitsTheme

/** A heading-up, tilted map of the intersection ahead with the countdown of the signal that applies, in its colour. */
@Composable
internal fun DriverViewPage(
    state: DriverUiState,
    darkTheme: Boolean,
    modifier: Modifier = Modifier,
    onChoosePlacement: (PhonePlacement) -> Unit = {},
    onLaneTap: (String, Int) -> Unit = { _, _ -> },
    onClearChoice: () -> Unit = {},
) {
    if (state.askPlacement) PlacementDialog(PhonePlacement.defaultFor(state.profile), onChoosePlacement)
    var follow by rememberSaveable { mutableStateOf(true) }
    // A mounted phone should not go dark at the red light it is counting down.
    val view = LocalView.current
    DisposableEffect(view) {
        val before = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = before }
    }

    var bottomHeightPx by remember { mutableIntStateOf(0) }
    Box(modifier.fillMaxSize()) {
        MapLibreSurface(
            frame = MapPresentation.Empty,
            focus = null,
            currentPosition = state.position,
            ownVehicleProfile = null,
            ownTrailer = false,
            follow = follow,
            darkTheme = darkTheme,
            onFollowChange = { follow = it },
            onMarkerTap = {},
            onFocusShown = {},
            onStatusChange = {},
            modifier = Modifier.fillMaxSize(),
            driverIntersections = state.intersections,
            driverBottomOverlayPx = bottomHeightPx,
            onDriverLaneTap = onLaneTap,
            onDriverEmptyTap = onClearChoice,
        )
        // Only the signal belongs at the top; everything else stays out of the way at the bottom.
        if (state.status == DriverStatus.Active) {
            SignalCards(state.signals, Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(8.dp))
        }
        Column(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            horizontalAlignment = Alignment.End,
        ) {
            if (!follow) {
                SmallFloatingActionButton(
                    onClick = { follow = true },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    containerColor = CitsTheme.colors.card,
                    contentColor = MaterialTheme.colorScheme.primary,
                ) {
                    Icon(Icons.Rounded.MyLocation, contentDescription = stringResource(R.string.driver_recenter))
                }
            }
            if (state.chosenArm != null) ManualChip(onClearChoice, Modifier.padding(horizontal = 12.dp))
            // Measured around the bar, so that the compass also moves down when there is no text.
            Box(Modifier.fillMaxWidth().onSizeChanged { bottomHeightPx = it.height }) {
                StatusBar(state, Modifier.fillMaxWidth())
            }
        }
    }
}

/** Shows that the pressed arm is followed rather than the matcher's, and undoes that. */
@Composable
private fun ManualChip(onClear: () -> Unit, modifier: Modifier) {
    val description = stringResource(R.string.driver_manual_clear)
    AssistChip(
        onClick = onClear,
        label = { Text(stringResource(R.string.driver_manual)) },
        trailingIcon = { Icon(Icons.Rounded.Close, contentDescription = null) },
        colors = AssistChipDefaults.assistChipColors(containerColor = CitsTheme.colors.card),
        modifier = modifier.testTag("driver_manual_chip").semantics { contentDescription = description },
    )
}

/** Asked once; the answer can be changed in the settings, so dismissing it keeps the suggestion. */
@Composable
private fun PlacementDialog(suggested: PhonePlacement, onChoose: (PhonePlacement) -> Unit) {
    var selected by rememberSaveable(suggested) { mutableStateOf(suggested) }
    AlertDialog(
        onDismissRequest = { onChoose(suggested) },
        title = { Text(stringResource(R.string.placement_title)) },
        text = { PlacementOptions(selected, onSelect = { selected = it }) },
        confirmButton = {
            TextButton(onClick = { onChoose(selected) }, modifier = Modifier.testTag("placement_confirm")) {
                Text(stringResource(R.string.placement_confirm))
            }
        },
    )
}

@Composable
private fun StatusBar(state: DriverUiState, modifier: Modifier) {
    val text = when (state.status) {
        DriverStatus.WaitingForPosition -> stringResource(R.string.driver_waiting_position)
        DriverStatus.NoApproach -> stringResource(R.string.driver_no_approach, state.profile.displayName)
        DriverStatus.NoSignalData -> stringResource(R.string.driver_no_signal)
        DriverStatus.Active -> listOfNotNull(
            state.distanceToStopLineM?.takeIf { it >= 0 }?.let { stringResource(R.string.driver_distance, it) },
            state.intersectionName,
        ).joinToString(" · ")
    }
    if (text.isEmpty()) return
    Text(
        text,
        modifier = modifier
            .background(CitsTheme.colors.card.copy(alpha = 0.94f))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

/** Which lane the driver is in is unknown, so every direction gets a card, left to right. */
@Composable
private fun SignalCards(signals: List<DriverSignal>, modifier: Modifier) {
    Row(modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val single = signals.size == 1
        signals.forEach { SignalCard(it, single, Modifier.weight(1f).fillMaxHeight()) }
    }
}

/** The whole card is the signal. The phase is also written out, so colour is never the only cue. */
@Composable
private fun SignalCard(signal: DriverSignal, single: Boolean, modifier: Modifier) {
    val description = signalDescription(signal)
    val icons = signal.turns.mapNotNull { turnIcon(it) }
    val phase = phaseLabel(signal.color).uppercase()
    val countdown = countdownText(signal, compact = true)
    val ink = colorResource(R.color.driver_card_text)
    Column(
        modifier = modifier
            .background(colorResource(signal.color.cardColorResId()), RoundedCornerShape(16.dp))
            .padding(horizontal = 4.dp, vertical = 8.dp)
            .clearAndSetSemantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (icons.isNotEmpty()) {
            TurnArrows(icons, ink, if (single) 96.dp else 72.dp)
        } else if (!single) {
            // A direction without an arrow (other) is written out, as there is nothing to draw.
            FittedText(turnLabel(signal.turns.first()), 30.sp, ink)
        }
        if (single) {
            // A lone signal without a known direction needs no word for it.
            listOfNotNull(phase, countdownLabel(signal)).takeIf { it.isNotEmpty() }
                ?.let { FittedText(it.joinToString(" · "), 22.sp, ink) }
        }
        FittedText(countdown ?: stringResource(R.string.driver_timing_unknown), if (single) 72.sp else 44.sp, ink)
        if (!single) FittedText(phase, 16.sp, ink)
    }
}

/** The turn arrows, large enough to read at a glance; several share the width and shrink rather than clip. */
@Composable
private fun TurnArrows(icons: List<Int>, ink: Color, height: Dp) {
    // Each arrow is a square as large as the height allows, and shrinks only when several would not fit the width.
    BoxWithConstraints(Modifier.fillMaxWidth().height(height)) {
        val side = minOf(maxHeight, maxWidth / icons.size)
        Row(
            Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            icons.forEach { icon ->
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    tint = ink,
                    modifier = Modifier.size(side),
                )
            }
        }
    }
}

/** One bold line that shrinks, down to [MIN_TEXT], instead of wrapping or being cut off. */
@Composable
private fun FittedText(text: String, size: TextUnit, color: Color) {
    var fitted by remember(text, size) { mutableStateOf(size) }
    Text(
        text,
        color = color,
        fontSize = fitted,
        lineHeight = fitted * 1.15f,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        softWrap = false,
        textAlign = TextAlign.Center,
        onTextLayout = { if (it.didOverflowWidth && fitted > MIN_TEXT) fitted = maxOf(MIN_TEXT.value, fitted.value * 0.9f).sp },
    )
}

private val MIN_TEXT = 16.sp

/** Bold arrows drawn to fill their whole box, so they read from a distance. */
private fun turnIcon(turn: TurnDirection): Int? = when (turn) {
    TurnDirection.UTurn -> R.drawable.ic_turn_uturn
    TurnDirection.Left -> R.drawable.ic_turn_left
    TurnDirection.Straight -> R.drawable.ic_turn_straight
    TurnDirection.Right -> R.drawable.ic_turn_right
    TurnDirection.Other -> null
}

@Composable
private fun signalDescription(signal: DriverSignal): String {
    val turns = signal.turns.map { turnLabel(it) }
    return (turns + listOfNotNull(phaseLabel(signal.color), countdownLabel(signal), countdownText(signal)))
        .joinToString(", ")
}

@Composable
private fun phaseLabel(color: SignalColor): String = stringResource(
    when (color) {
        SignalColor.Red -> R.string.driver_phase_red
        SignalColor.RedAmber -> R.string.driver_phase_red_amber
        SignalColor.Green -> R.string.driver_phase_green
        SignalColor.Amber -> R.string.driver_phase_amber
        SignalColor.Flashing -> R.string.driver_phase_flashing
        SignalColor.Dark -> R.string.driver_phase_dark
        SignalColor.Unknown -> R.string.driver_phase_unknown
    },
)

/** What the countdown counts to; null when the phase has nothing to count down. */
@Composable
private fun countdownLabel(signal: DriverSignal): String? = when {
    signal.quality == TimingQuality.Unknown -> null
    signal.countsToGreen -> stringResource(R.string.driver_green_in)
    signal.color == SignalColor.Green || signal.color == SignalColor.Amber -> stringResource(R.string.driver_red_in)
    else -> null
}

@Composable
private fun countdownText(signal: DriverSignal, compact: Boolean = false): String? {
    val low = signal.lowSeconds ?: return null
    return when (signal.quality) {
        TimingQuality.Exact -> stringResource(R.string.driver_seconds, low)
        TimingQuality.Range -> signal.highSeconds
            ?.takeIf { it != low }
            ?.let { stringResource(R.string.driver_seconds_range, low, it) }
            ?: stringResource(R.string.driver_seconds, low)
        TimingQuality.MinimumOnly -> stringResource(
            if (compact) R.string.driver_seconds_at_least_short else R.string.driver_seconds_at_least,
            low,
        )
        TimingQuality.Unknown -> null
    }
}

@Composable
private fun turnLabel(turn: TurnDirection): String = stringResource(
    when (turn) {
        TurnDirection.Straight -> R.string.driver_turn_straight
        TurnDirection.Left -> R.string.driver_turn_left
        TurnDirection.Right -> R.string.driver_turn_right
        TurnDirection.UTurn -> R.string.driver_turn_uturn
        TurnDirection.Other -> R.string.driver_turn_other
    },
)
