package org.opentrafficmap.citstogo.ui.stations

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DateRangePickerState
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import org.opentrafficmap.citstogo.station.END_OF_DAY
import org.opentrafficmap.citstogo.station.StationColumn
import org.opentrafficmap.citstogo.station.StationColumnKind
import org.opentrafficmap.citstogo.station.StationFilter
import org.opentrafficmap.citstogo.station.TextMatchMode
import org.opentrafficmap.citstogo.station.TimeShortcut
import org.opentrafficmap.citstogo.ui.color

/** Filter editor for one column; the controls depend on [StationColumn.kind]. */
@Composable
internal fun StationFilterDialog(
    column: StationColumn,
    initialFilter: StationFilter?,
    onApply: (StationFilter?) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    when (column.kind) {
        StationColumnKind.Text -> StationTextFilterDialog(column, initialFilter, onApply, onClear, onDismiss)
        StationColumnKind.Count -> StationCountFilterDialog(column, initialFilter, onApply, onClear, onDismiss)
        StationColumnKind.Signal -> StationSignalFilterDialog(column, initialFilter, onApply, onClear, onDismiss)
        StationColumnKind.Timestamp -> StationTimeFilterDialog(column, initialFilter, onApply, onClear, onDismiss)
        StationColumnKind.Position -> Unit // the header has no funnel for this kind
    }
}

@Composable
private fun StationFilterDialogScaffold(
    column: StationColumn,
    hasStoredFilter: Boolean,
    confirmEnabled: Boolean,
    onApply: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Filter ${column.title}", fontSize = 18.sp) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) { content() }
        },
        confirmButton = { TextButton(onClick = onApply, enabled = confirmEnabled) { Text("Apply") } },
        dismissButton = {
            Row {
                if (hasStoredFilter) {
                    TextButton(onClick = onClear) { Text("Clear") }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

/** Stronger than Material's default unchecked border, which is too faint inside a dialog. */
@Composable
private fun StationFilterChipBorder(selected: Boolean): BorderStroke = FilterChipDefaults.filterChipBorder(
    enabled = true,
    selected = selected,
    borderColor = MaterialTheme.colorScheme.outline,
    selectedBorderColor = MaterialTheme.colorScheme.primary,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StationTextFilterDialog(
    column: StationColumn,
    initialFilter: StationFilter?,
    onApply: (StationFilter?) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val stored = initialFilter as? StationFilter.Text
    var query by remember(column) { mutableStateOf(stored?.query.orEmpty()) }
    var mode by remember(column) { mutableStateOf(stored?.mode ?: TextMatchMode.Contains) }
    StationFilterDialogScaffold(
        column = column,
        hasStoredFilter = initialFilter != null,
        confirmEnabled = true,
        onApply = { onApply(StationFilter.Text(mode, query)) },
        onClear = onClear,
        onDismiss = onDismiss,
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TextMatchMode.entries.forEach { option ->
                FilterChip(
                    selected = mode == option,
                    onClick = { mode = option },
                    border = StationFilterChipBorder(mode == option),
                    label = { Text(option.label, fontSize = 12.sp) },
                )
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(column.title) },
            placeholder = { Text("02:1a", fontSize = 13.sp) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            textStyle = TextStyle(fontSize = 14.sp),
        )
        Text(
            "Upper and lower case are treated the same. An empty query removes the filter.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.secondary,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StationCountFilterDialog(
    column: StationColumn,
    initialFilter: StationFilter?,
    onApply: (StationFilter?) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val stored = initialFilter as? StationFilter.NumberRange
    var minText by remember(column) { mutableStateOf(stored?.min?.toString().orEmpty()) }
    var maxText by remember(column) { mutableStateOf(stored?.max?.toString().orEmpty()) }
    val min = minText.trim().toLongOrNull()
    val max = maxText.trim().toLongOrNull()
    val notWholeNumbers = (minText.isNotBlank() && min == null) || (maxText.isNotBlank() && max == null)
    val reversed = min != null && max != null && min > max
    StationFilterDialogScaffold(
        column = column,
        hasStoredFilter = initialFilter != null,
        confirmEnabled = !notWholeNumbers && !reversed,
        onApply = { onApply(StationFilter.NumberRange(min = min, max = max)) },
        onClear = onClear,
        onDismiss = onDismiss,
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = min == 1L && max == null,
                onClick = {
                    minText = "1"
                    maxText = ""
                },
                border = StationFilterChipBorder(min == 1L && max == null),
                label = { Text("Sent at least one", fontSize = 12.sp) },
            )
            FilterChip(
                selected = min == 0L && max == 0L,
                onClick = {
                    minText = "0"
                    maxText = "0"
                },
                border = StationFilterChipBorder(min == 0L && max == 0L),
                label = { Text("Sent none", fontSize = 12.sp) },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StationNumberField(minText, { minText = it }, "At least", Modifier.weight(1f))
            StationNumberField(maxText, { maxText = it }, "At most", Modifier.weight(1f))
        }
        when {
            notWholeNumbers -> StationFilterError("Counts are whole numbers.")
            reversed -> StationFilterError("The minimum must not be above the maximum.")
        }
        Text(
            "Leave a bound empty to keep the range open there.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.secondary,
        )
    }
}

/** A bound at the edge of this range means "no limit". */
private val RSSI_FILTER_RANGE_DBM = -110f..-20f

@Composable
private fun StationSignalFilterDialog(
    column: StationColumn,
    initialFilter: StationFilter?,
    onApply: (StationFilter?) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val stored = initialFilter as? StationFilter.NumberRange
    var missingOnly by remember(column) { mutableStateOf(stored?.missingOnly == true) }
    var bounds by remember(column) {
        mutableStateOf(
            (stored?.min?.toFloat() ?: RSSI_FILTER_RANGE_DBM.start)..
                (stored?.max?.toFloat() ?: RSSI_FILTER_RANGE_DBM.endInclusive),
        )
    }
    val atLeast = bounds.start.roundToInt().takeIf { it > RSSI_FILTER_RANGE_DBM.start.toInt() }
    val atMost = bounds.endInclusive.roundToInt().takeIf { it < RSSI_FILTER_RANGE_DBM.endInclusive.toInt() }
    StationFilterDialogScaffold(
        column = column,
        hasStoredFilter = initialFilter != null,
        confirmEnabled = true,
        onApply = {
            onApply(
                if (missingOnly) {
                    StationFilter.NumberRange(missingOnly = true)
                } else {
                    StationFilter.NumberRange(min = atLeast?.toLong(), max = atMost?.toLong())
                },
            )
        },
        onClear = onClear,
        onDismiss = onDismiss,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Checkbox(checked = missingOnly, onCheckedChange = { missingOnly = it })
            Text("Only stations without any RSSI", fontSize = 13.sp)
        }
        Column(Modifier.padding(top = 2.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "${RSSI_FILTER_RANGE_DBM.start.toInt()} dBm",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Text(
                    "${RSSI_FILTER_RANGE_DBM.endInclusive.toInt()} dBm",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            // 2 dBm steps.
            RangeSlider(
                value = bounds,
                onValueChange = { bounds = it },
                valueRange = RSSI_FILTER_RANGE_DBM,
                steps = 44,
                enabled = !missingOnly,
            )
            Text(
                text = when {
                    atLeast != null && atMost != null -> "Keeps signals between $atLeast and $atMost dBm."
                    atLeast != null -> "Keeps signals of $atLeast dBm or stronger."
                    atMost != null -> "Keeps signals of $atMost dBm or weaker."
                    else -> "Drag both ends of the slider to narrow the signal range."
                },
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        Text(
            "A stronger signal is closer to zero: -50 dBm beats -80 dBm.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.secondary,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StationTimeFilterDialog(
    column: StationColumn,
    initialFilter: StationFilter?,
    onApply: (StationFilter?) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val stored = initialFilter as? StationFilter.TimeRange
    var shortcut by remember(column) { mutableStateOf(stored?.shortcut ?: TimeShortcut.None) }
    var fromDay by remember(column) { mutableStateOf(stored?.startMs?.let(::dayOf)) }
    var toDay by remember(column) { mutableStateOf(stored?.endMs?.let(::dayOf)) }
    var pickingRange by remember(column) { mutableStateOf(false) }

    val custom = shortcut == TimeShortcut.None
    val startMs = fromDay?.let(::dayStartMs)
    val endMs = toDay?.let(::dayEndMs)
    val reversed = custom && startMs != null && endMs != null && startMs > endMs

    StationFilterDialogScaffold(
        column = column,
        hasStoredFilter = initialFilter != null,
        confirmEnabled = !reversed,
        onApply = {
            onApply(
                if (custom) {
                    StationFilter.TimeRange(startMs = startMs, endMs = endMs)
                } else {
                    StationFilter.TimeRange(shortcut = shortcut)
                },
            )
        },
        onClear = onClear,
        onDismiss = onDismiss,
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TimeShortcut.entries.forEach { option ->
                FilterChip(
                    selected = shortcut == option,
                    onClick = { shortcut = option },
                    border = StationFilterChipBorder(shortcut == option),
                    label = { Text(option.label, fontSize = 12.sp) },
                )
            }
        }
        StationDateRangeButton(fromDay, toDay, Modifier.fillMaxWidth()) { pickingRange = true }
        if (reversed) {
            StationFilterError("The last day must not be before the first day.")
        }
    }

    if (pickingRange) {
        StationDateRangePickerDialog(fromDay, toDay, onDismiss = { pickingRange = false }) { from, to ->
            fromDay = from
            toDay = to
            shortcut = TimeShortcut.None
            pickingRange = false
        }
    }
}

@Composable
private fun StationDateRangeButton(
    fromDay: LocalDate?,
    toDay: LocalDate?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val from = fromDay?.let(FILTER_DAY_FORMAT::format)
    val to = toDay?.let(FILTER_DAY_FORMAT::format)
    OutlinedCard(modifier = modifier.clickable(onClick = onClick)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text("Date range", fontSize = 11.sp, color = MaterialTheme.colorScheme.secondary)
            Text(
                text = when {
                    from != null && to != null -> "$from – $to"
                    from != null -> "since $from"
                    to != null -> "until $to"
                    else -> "any day"
                },
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

/**
 * Material3 has no `DateRangePickerDialog`, and an `AlertDialog` wraps content and squeezes the
 * month grid, so this dialog takes the full screen width.
 */
@Composable
private fun StationDateRangePickerDialog(
    initialFrom: LocalDate?,
    initialTo: LocalDate?,
    onDismiss: () -> Unit,
    onPick: (LocalDate?, LocalDate?) -> Unit,
) {
    // The picker works in UTC; the caller converts the selected dates to local time.
    val pickerState = rememberDateRangePickerState(
        initialSelectedStartDateMillis = initialFrom?.toPickerUtcMillis(),
        initialSelectedEndDateMillis = initialTo?.toPickerUtcMillis(),
    )
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(Modifier.padding(top = 14.dp)) {
                // Bounded height; the picker scrolls its months itself.
                Box(modifier = Modifier.heightIn(max = 520.dp)) {
                    DateRangePicker(
                        state = pickerState,
                        modifier = Modifier.fillMaxWidth(),
                        dateFormatter = DatePickerDefaults.dateFormatter(selectedDateSkeleton = "dd.MM.yy"),
                        title = {
                            Text(
                                "Select dates",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 16.dp, top = 20.dp, end = 16.dp),
                            )
                        },
                        headline = {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = rangeHeadline(pickerState),
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    modifier = Modifier.weight(1f).padding(top = 8.dp, bottom = 16.dp),
                                )
                                val onTextInput = pickerState.displayMode == DisplayMode.Input
                                IconButton(
                                    onClick = {
                                        pickerState.displayMode =
                                            if (onTextInput) DisplayMode.Picker else DisplayMode.Input
                                    },
                                ) {
                                    Icon(
                                        imageVector = if (onTextInput) Icons.Rounded.CalendarMonth else Icons.Rounded.Edit,
                                        contentDescription = if (onTextInput) "Switch to calendar" else "Switch to text input",
                                    )
                                }
                            }
                        },
                        showModeToggle = false,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    TextButton(onClick = {
                        onPick(
                            pickerState.selectedStartDateMillis?.toPickerUtcDay(),
                            pickerState.selectedEndDateMillis?.toPickerUtcDay(),
                        )
                    }) { Text("Apply") }
                }
            }
        }
    }
}

private fun LocalDate.toPickerUtcMillis(): Long = atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()

private fun Long.toPickerUtcDay(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

private val FILTER_HEADLINE_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yy")

/** e.g. `15.10.26 – 17.10.26` */
private fun rangeHeadline(state: DateRangePickerState): String {
    fun part(millis: Long?) =
        millis?.let { FILTER_HEADLINE_FORMAT.format(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC)) } ?: "----"
    return "${part(state.selectedStartDateMillis)} – ${part(state.selectedEndDateMillis)}"
}

@Composable
private fun StationNumberField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Number,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        singleLine = true,
        label = { Text(label, fontSize = 13.sp) },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
        textStyle = TextStyle(fontSize = 14.sp),
    )
}

@Composable
private fun StationFilterError(text: String) {
    Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
}

private val FILTER_DAY_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy")

private fun dayOf(epochMs: Long): LocalDate =
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDate()

private fun dayStartMs(day: LocalDate): Long =
    day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

private fun dayEndMs(day: LocalDate): Long =
    day.atTime(END_OF_DAY).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
