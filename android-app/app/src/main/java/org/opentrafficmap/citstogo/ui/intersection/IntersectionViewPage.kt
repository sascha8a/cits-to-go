package org.opentrafficmap.citstogo.ui.intersection

import org.opentrafficmap.citstogo.intersection.phaseColorResId
import org.opentrafficmap.citstogo.ui.IntersectionScreenStatus
import org.opentrafficmap.citstogo.ui.IntersectionUiState

import org.opentrafficmap.citstogo.intersection.IntersectionSnapshot

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.opentrafficmap.citstogo.intersection.secondsUntilChange
import org.opentrafficmap.citstogo.srem.SremProfile
import org.opentrafficmap.citstogo.ui.theme.CitsTheme
import org.opentrafficmap.citstogo.ui.DevicePosition
import org.opentrafficmap.citstogo.ui.IntersectionSortMode

private const val INTERSECTION_MAX_ZOOM = 6f
private const val LANE_TIMING_ZOOM_THRESHOLD = 2.2f
private const val DOUBLE_TAP_TIMEOUT_MS = 300L
private const val TAP_TIMEOUT_MS = 220L
private const val QUICK_SCALE_SENSITIVITY = 0.006f

@Composable
internal fun IntersectionViewPage(
    state: IntersectionUiState,
    onSortModeChange: (IntersectionSortMode) -> Unit,
    onSendSrem: (IntersectionSnapshot, Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val snapshots = state.snapshots
    val sortMode = state.sortMode
    val currentPosition = state.position
    val clock = rememberIntersectionClock()
    if (snapshots.isEmpty()) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            IntersectionPageContent(null, state.status, currentPosition, state.txApproved, state.profile, clock, onSendSrem)
        }
        return
    }

    val sortedSnapshots = remember(snapshots, sortMode, currentPosition) {
        when (sortMode) {
            IntersectionSortMode.FirstReceived -> snapshots.sortedWith(
                compareBy<IntersectionSnapshot> { it.firstReceivedAtMs }
                    .thenBy { it.updatedAtMs },
            )
            IntersectionSortMode.Distance -> snapshots.sortedWith(
                compareBy<IntersectionSnapshot> {
                    it.distanceTo(currentPosition) ?: Double.POSITIVE_INFINITY
                }.thenBy { it.firstReceivedAtMs },
            )
        }
    }
    val pagerState = rememberPagerState(pageCount = { sortedSnapshots.size })
    LaunchedEffect(snapshots.size) {
        if (pagerState.currentPage >= sortedSnapshots.lastIndex) {
            pagerState.scrollToPage(sortedSnapshots.lastIndex)
        }
    }
    LaunchedEffect(sortMode) {
        pagerState.scrollToPage(0)
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (sortedSnapshots.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${pagerState.currentPage + 1} / ${sortedSnapshots.size}",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
                TextButton(
                    onClick = {
                        onSortModeChange(when (sortMode) {
                            IntersectionSortMode.FirstReceived -> IntersectionSortMode.Distance
                            IntersectionSortMode.Distance -> IntersectionSortMode.FirstReceived
                        })
                    },
                ) {
                    Text("Sort: ${sortMode.label}")
                }
            }
        }
        if (sortedSnapshots.size > 1 && sortMode == IntersectionSortMode.Distance && currentPosition == null) {
            Text(
                "Waiting for location fix; showing first-received order.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) { page ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 2.dp),
            ) {
                IntersectionPageContent(
                    sortedSnapshots[page], state.status, currentPosition, state.txApproved, state.profile, clock, onSendSrem,
                )
            }
        }
    }
}

@Composable
private fun IntersectionPageContent(
    snapshot: IntersectionSnapshot?,
    status: IntersectionScreenStatus,
    currentPosition: DevicePosition?,
    txApproved: Boolean,
    sremProfile: SremProfile,
    clock: androidx.compose.runtime.State<Long>,
    onSendSrem: (IntersectionSnapshot, Int, Int) -> Unit,
) {
    val map = snapshot?.map
    val spat = snapshot?.spat
    var selectedCrosswalkLaneIds by rememberSaveable(map?.key.toString(), map?.revision) {
        mutableStateOf<List<Int>>(emptyList())
    }
    val selection = remember(map, sremProfile, selectedCrosswalkLaneIds) {
        validIntersectionSelection(map, sremProfile, selectedCrosswalkLaneIds)
    }
    LaunchedEffect(map, sremProfile) {
        selectedCrosswalkLaneIds = validIntersectionSelection(map, sremProfile, selectedCrosswalkLaneIds)
    }
    Column(
        Modifier
            .fillMaxWidth()
            .background(CitsTheme.colors.card, RoundedCornerShape(8.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (snapshot?.available != true) {
            Text("Waiting for MAPEM/SPATEM", style = MaterialTheme.typography.titleMedium)
            Text(
                if (status.active) "No intersection message has been decoded yet." else "Start capture to receive intersection messages.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.secondary,
            )
            return@Column
        }
        val title = map?.name?.takeIf { it.isNotBlank() } ?: "Intersection ${snapshot.map?.key ?: snapshot.spat?.key}"
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            listOfNotNull(
                map?.key?.let { "id $it" },
                snapshot.updatedAtMs.takeIf { it > 0L }?.let { "last ${formatIntersectionAge(it, clock.value)}" },
                "SREM ${sremProfile.displayName}",
            ).joinToString(" • "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
        if (map == null) {
            Text("SPATEM received; waiting for matching MAPEM geometry.", color = MaterialTheme.colorScheme.secondary)
        } else {
            Text(
                "Only ${sremProfile.displayName.lowercase()} lanes can be selected for the request; " +
                    "lanes for other vehicle types stay visible for orientation but are dimmed.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
            IntersectionRenderer(
                map = map,
                spat = spat,
                currentPosition = currentPosition,
                sremProfile = sremProfile,
                selectedCrosswalkLaneIds = selection,
                onSelectionChange = { nextSelection ->
                    selectedCrosswalkLaneIds = nextSelection
                },
                clock = clock,
            )
            val request = intersectionRequestPresentation(status, snapshot, selection, txApproved, currentPosition, clock.value)
            SremRequestPanel(
                map = map,
                selectedLaneIds = selection,
                request = request,
                onClear = { selectedCrosswalkLaneIds = emptyList() },
                onSend = {
                    val latest = intersectionRequestPresentation(
                        status, snapshot, selection, txApproved, currentPosition, System.currentTimeMillis(),
                    )
                    val pair = latest.pair ?: return@SremRequestPanel
                    if (latest.canSubmit) onSendSrem(snapshot, pair[0], pair[1])
                },
            )
        }
    }
    SignalTimingPanel(snapshot, clock, Modifier.padding(top = 12.dp))
}

private fun IntersectionSnapshot.distanceTo(position: DevicePosition?): Double? {
    val map = map ?: return null
    val devicePosition = position ?: return null
    return map.distanceTo(devicePosition.latitudeE7, devicePosition.longitudeE7)
}

@Composable
private fun SignalTimingPanel(
    snapshot: IntersectionSnapshot?,
    clock: androidx.compose.runtime.State<Long>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val map = snapshot?.map
    val spat = snapshot?.spat
    val movements = spat?.movements.orEmpty()
    if (movements.isEmpty()) return
    var expanded by rememberSaveable(map?.key.toString(), spat?.revision) { mutableStateOf(false) }
    Column(
        modifier
            .fillMaxWidth()
            .background(CitsTheme.colors.card, RoundedCornerShape(8.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Signal phases", style = MaterialTheme.typography.titleMedium)
                Text(
                    listOfNotNull(
                        "${movements.size} groups",
                        map?.let { "${it.lanes.size} lanes" },
                        map?.let { intersection -> "${intersection.lanes.count { it.connections.isNotEmpty() }} linked" },
                    ).joinToString(" • "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Hide" else "Show")
            }
        }
        if (!expanded) return@Column
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Group", modifier = Modifier.weight(0.6f), style = MaterialTheme.typography.labelMedium)
            Text("Phase", modifier = Modifier.weight(1.2f), style = MaterialTheme.typography.labelMedium)
            Text("Next change", modifier = Modifier.weight(1.0f), style = MaterialTheme.typography.labelMedium)
        }
        movements.sortedBy { it.signalGroup }.forEach { movement ->
            val event = movement.currentEvent
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "SG ${movement.signalGroup}",
                    modifier = Modifier.weight(0.6f),
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    modifier = Modifier.weight(1.2f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val laneOther = CitsTheme.colors.laneOther
                    Canvas(Modifier.width(18.dp).height(18.dp)) {
                        drawCircle(
                            event?.state?.let { Color(ContextCompat.getColor(context, it.phaseColorResId())) } ?: laneOther,
                            radius = 6.dp.toPx(),
                        )
                    }
                    Text(event?.state?.label ?: "Unknown")
                }
                Text(
                    event?.secondsUntilChange(spat, clock.value)?.let { "${it}s" } ?: "No timing",
                    modifier = Modifier.weight(1.0f),
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
        }
    }
}
