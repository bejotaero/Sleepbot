package de.sleepbot

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

private fun editorDayStart(timeMillis: Long): Long =
    Calendar.getInstance().apply {
        timeInMillis = timeMillis
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

private fun editorPickerDate(timeMillis: Long): Long {
    val local = Calendar.getInstance().apply { timeInMillis = timeMillis }
    return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(
            local.get(Calendar.YEAR),
            local.get(Calendar.MONTH),
            local.get(Calendar.DAY_OF_MONTH)
        )
    }.timeInMillis
}

private fun editorDateFromPicker(currentDate: Long, pickedUtcDate: Long): Long {
    val picked = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        timeInMillis = pickedUtcDate
    }
    return Calendar.getInstance().apply {
        timeInMillis = currentDate
        set(Calendar.YEAR, picked.get(Calendar.YEAR))
        set(Calendar.MONTH, picked.get(Calendar.MONTH))
        set(Calendar.DAY_OF_MONTH, picked.get(Calendar.DAY_OF_MONTH))
    }.timeInMillis
}

private fun editorAddDays(date: Long, days: Int): Long =
    Calendar.getInstance().apply {
        timeInMillis = date
        add(Calendar.DAY_OF_YEAR, days)
    }.timeInMillis

private fun editorTimestamp(date: Long, hour: Int, minute: Int): Long =
    Calendar.getInstance().apply {
        timeInMillis = date
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

@Composable
private fun NumberWheel(
    initialIndex: Int,
    range: Int,
    modifier: Modifier = Modifier,
    onSettled: (Int) -> Unit
) {
    val listState = key(initialIndex) {
        rememberLazyListState(initialFirstVisibleItemIndex = initialIndex - 2)
    }
    val flingBehavior = rememberSnapFlingBehavior(
        lazyListState = listState,
        snapPosition = SnapPosition.Center
    )
    val centeredIndex by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val center = (info.viewportStartOffset + info.viewportEndOffset) / 2
            info.visibleItemsInfo.minByOrNull {
                abs((it.offset + it.size / 2) - center)
            }?.index ?: initialIndex
        }
    }

    LaunchedEffect(listState) {
        var userHasScrolled = false
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) {
                userHasScrolled = true
            } else if (userHasScrolled) {
                delay(120)
                if (!listState.isScrollInProgress) {
                    onSettled(centeredIndex)
                }
            }
        }
    }

    LazyColumn(
        state = listState,
        flingBehavior = flingBehavior,
        modifier = modifier.height(150.dp)
    ) {
        items(10000) { index ->
            val selected = index == centeredIndex
            Box(
                Modifier.fillMaxWidth()
                    .height(30.dp)
                    .then(
                        if (selected) Modifier.background(
                            Color(0xFFE8F0F3),
                            RoundedCornerShape(8.dp)
                        ) else Modifier
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    (index % range).toString().padStart(2, '0'),
                    fontSize = if (selected) 22.sp else 16.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    color = if (selected) Color(0xFF24495C) else Color.Gray
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WheelTimePicker(
    date: Long,
    hour: Int,
    minute: Int,
    hourWheelIndex: Int,
    minuteWheelIndex: Int,
    onHourWheelIndex: (Int) -> Unit,
    onMinuteWheelIndex: (Int) -> Unit,
    onTimeChanged: (Long, Int, Int, Int, Int) -> Unit
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        NumberWheel(
            initialIndex = hourWheelIndex,
            range = 24,
            modifier = Modifier.width(78.dp)
        ) { selectedIndex ->
            val delta = selectedIndex - hourWheelIndex
            if (delta != 0) {
                val totalMinutes = hour * 60 + minute + delta * 60
                val dayDelta = Math.floorDiv(totalMinutes, 1440)
                val normalized = Math.floorMod(totalMinutes, 1440)
                val newHour = normalized / 60
                val newMinute = normalized % 60
                onHourWheelIndex(5000 + newHour)
                onTimeChanged(
                    editorAddDays(date, dayDelta),
                    newHour,
                    newMinute,
                    5000 + newHour,
                    minuteWheelIndex
                )
            }
        }

        Text(
            ":",
            fontSize = 25.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 4.dp)
        )

        NumberWheel(
            initialIndex = minuteWheelIndex,
            range = 60,
            modifier = Modifier.width(78.dp)
        ) { selectedIndex ->
            val direction = (selectedIndex - minuteWheelIndex).compareTo(0)
            val newMinute = Math.floorMod(selectedIndex, 60)
            val minuteDelta = when {
                direction > 0 -> Math.floorMod(newMinute - minute, 60)
                direction < 0 -> -Math.floorMod(minute - newMinute, 60)
                else -> 0
            }
            if (minuteDelta != 0) {
                val totalMinutes = hour * 60 + minute + minuteDelta
                val dayDelta = Math.floorDiv(totalMinutes, 1440)
                val normalized = Math.floorMod(totalMinutes, 1440)
                val newHour = normalized / 60
                val normalizedMinute = normalized % 60
                onMinuteWheelIndex(selectedIndex)
                onTimeChanged(
                    editorAddDays(date, dayDelta),
                    newHour,
                    normalizedMinute,
                    5000 + newHour,
                    selectedIndex
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateSelectionButton(
    date: Long,
    onDateSelected: (Long) -> Unit
) {
    var showPicker by remember { mutableStateOf(false) }
    val formatter = remember {
        SimpleDateFormat("EEEE, dd.MM.yyyy", Locale.GERMANY)
    }

    OutlinedButton(
        onClick = { showPicker = true },
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(formatter.format(Date(date)))
    }

    if (showPicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = editorPickerDate(date)
        )
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let {
                        onDateSelected(editorDateFromPicker(date, it))
                    }
                    showPicker = false
                }) {
                    Text("Übernehmen")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPicker = false }) {
                    Text("Abbrechen")
                }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NightEditor(
    night: Night,
    title: String,
    onDismiss: () -> Unit,
    onSave: (Night) -> Unit,
    onDelete: () -> Unit
) {
    val initialStart = remember(night.id) {
        Calendar.getInstance().apply { timeInMillis = night.start }
    }
    val initialWake = remember(night.id) {
        Calendar.getInstance().apply { timeInMillis = night.wake }
    }

    var startDate by remember(night.id) {
        mutableLongStateOf(editorDayStart(night.start))
    }
    var wakeDate by remember(night.id) {
        mutableLongStateOf(editorDayStart(night.wake))
    }
    var startHour by remember(night.id) {
        mutableIntStateOf(initialStart.get(Calendar.HOUR_OF_DAY))
    }
    var startMinute by remember(night.id) {
        mutableIntStateOf(initialStart.get(Calendar.MINUTE))
    }
    var wakeHour by remember(night.id) {
        mutableIntStateOf(initialWake.get(Calendar.HOUR_OF_DAY))
    }
    var wakeMinute by remember(night.id) {
        mutableIntStateOf(initialWake.get(Calendar.MINUTE))
    }

    var startHourWheel by remember(night.id) {
        mutableIntStateOf(5000 + initialStart.get(Calendar.HOUR_OF_DAY))
    }
    var startMinuteWheel by remember(night.id) {
        mutableIntStateOf(5000 + initialStart.get(Calendar.MINUTE))
    }
    var wakeHourWheel by remember(night.id) {
        mutableIntStateOf(5000 + initialWake.get(Calendar.HOUR_OF_DAY))
    }
    var wakeMinuteWheel by remember(night.id) {
        mutableIntStateOf(5000 + initialWake.get(Calendar.MINUTE))
    }

    val start = editorTimestamp(startDate, startHour, startMinute)
    val wake = editorTimestamp(wakeDate, wakeHour, wakeMinute)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .heightIn(max = 540.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text("Datum", fontWeight = FontWeight.SemiBold)
                DateSelectionButton(startDate) { startDate = it }

                Text(
                    "Wähle Einschlafzeit",
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF24495C)
                )
                WheelTimePicker(
                    date = startDate,
                    hour = startHour,
                    minute = startMinute,
                    hourWheelIndex = startHourWheel,
                    minuteWheelIndex = startMinuteWheel,
                    onHourWheelIndex = { startHourWheel = it },
                    onMinuteWheelIndex = { startMinuteWheel = it },
                    onTimeChanged = { date, hour, minute, hourIndex, minuteIndex ->
                        startDate = date
                        startHour = hour
                        startMinute = minute
                        startHourWheel = hourIndex
                        startMinuteWheel = minuteIndex
                    }
                )

                HorizontalDivider(color = Color(0xFFE1E6E9))

                Text("Datum", fontWeight = FontWeight.SemiBold)
                DateSelectionButton(wakeDate) { wakeDate = it }

                Text(
                    "Wähle Aufwachzeit",
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF24495C)
                )
                WheelTimePicker(
                    date = wakeDate,
                    hour = wakeHour,
                    minute = wakeMinute,
                    hourWheelIndex = wakeHourWheel,
                    minuteWheelIndex = wakeMinuteWheel,
                    onHourWheelIndex = { wakeHourWheel = it },
                    onMinuteWheelIndex = { wakeMinuteWheel = it },
                    onTimeChanged = { date, hour, minute, hourIndex, minuteIndex ->
                        wakeDate = date
                        wakeHour = hour
                        wakeMinute = minute
                        wakeHourWheel = hourIndex
                        wakeMinuteWheel = minuteIndex
                    }
                )

                if (wake <= start) {
                    Text(
                        "Die Aufwachzeit muss nach der Einschlafzeit liegen.",
                        color = Color(0xFFB34F45),
                        fontSize = 12.sp
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (wake > start) {
                        onSave(night.copy(start = start, wake = wake))
                    }
                },
                enabled = wake > start
            ) {
                Text("Speichern")
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDelete) {
                    Text("Löschen", color = Color(0xFFB34F45))
                }
                TextButton(onClick = onDismiss) {
                    Text("Abbrechen")
                }
            }
        }
    )
}
