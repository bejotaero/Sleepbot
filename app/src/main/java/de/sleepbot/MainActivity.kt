package de.sleepbot

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

private const val PREFS = "sleepbot_local"
private const val KEY_NIGHTS = "nights"
private const val KEY_RUNNING = "running_start"
private const val KEY_GOAL = "goal_minutes"
private const val KEY_LATENCY = "latency_minutes"

data class Night(val id: Long, val start: Long, val wake: Long)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { SleepbotApp(this) }
    }
}

private fun loadNights(context: Context): List<Night> {
    val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(KEY_NIGHTS, "[]") ?: "[]"
    return try {
        val a = JSONArray(raw)
        val cutoff = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
        val recent = (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            Night(o.optLong("id"), o.optLong("start"), o.optLong("wake"))
        }.filter { it.wake >= cutoff }
        if (recent.size != a.length()) saveNights(context, recent)
        recent.sortedByDescending { it.wake }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun saveNights(context: Context, nights: List<Night>) {
    val a = JSONArray()
    nights.forEach { n ->
        a.put(JSONObject().put("id", n.id).put("start", n.start).put("wake", n.wake))
    }
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .edit().putString(KEY_NIGHTS, a.toString()).apply()
}

private fun stamp(ms: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.GERMANY).format(Date(ms))

private fun parseStamp(value: String): Long? =
    try {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.GERMANY)
            .apply { isLenient = false }.parse(value)?.time
    } catch (_: Exception) {
        null
    }

private fun durationText(minutes: Long): String {
    val h = minutes / 60
    val m = minutes % 60
    return "${h} h ${m.toString().padStart(2, '0')} min"
}

private fun signedDuration(minutes: Long): String {
    val sign = if (minutes > 0) "+" else if (minutes < 0) "−" else ""
    return sign + durationText(kotlin.math.abs(minutes))
}

@Composable
private fun SleepbotApp(context: Context) {
    val prefs = remember {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }
    val nights = remember {
        mutableStateListOf<Night>().apply { addAll(loadNights(context)) }
    }
    var runningStart by remember {
        mutableStateOf(prefs.getLong(KEY_RUNNING, 0L).takeIf { it > 0L })
    }
    var goal by remember { mutableIntStateOf(prefs.getInt(KEY_GOAL, 480)) }
    var latency by remember { mutableIntStateOf(prefs.getInt(KEY_LATENCY, 15)) }
    var chartDays by remember { mutableIntStateOf(14) }
    var page by remember { mutableIntStateOf(0) }
    var editNight by remember { mutableStateOf<Night?>(null) }
    var showNew by remember { mutableStateOf(false) }

    fun persist() = saveNights(context, nights.toList())

    fun addOrReplace(n: Night) {
        val idx = nights.indexOfFirst { it.id == n.id }
        if (idx >= 0) nights[idx] = n else nights.add(n)

        val cutoff30 = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
        val sorted = nights.filter { it.wake >= cutoff30 }.sortedByDescending { it.wake }
        nights.clear()
        nights.addAll(sorted)
        persist()
    }

    val now = System.currentTimeMillis()

    fun calendarForOffset(offset: Int) =
        java.util.Calendar.getInstance().apply {
            timeInMillis = now
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
            add(java.util.Calendar.DAY_OF_YEAR, -offset)
        }

    fun belongsToDate(night: Night, dayCal: java.util.Calendar): Boolean {
        val wakeCal = java.util.Calendar.getInstance().apply {
            timeInMillis = night.wake
        }
        return wakeCal.get(java.util.Calendar.YEAR) ==
            dayCal.get(java.util.Calendar.YEAR) &&
            wakeCal.get(java.util.Calendar.DAY_OF_YEAR) ==
            dayCal.get(java.util.Calendar.DAY_OF_YEAR)
    }

    // Alle gültigen Schlafaufzeichnungen eines Tages berücksichtigen.
    fun validNightsForDate(dayCal: java.util.Calendar): List<Night> =
        nights.filter {
            belongsToDate(it, dayCal) &&
                (it.wake - it.start) / 60000L >= latency
        }

    // Mehrere Schlafaufzeichnungen am selben Tag werden addiert.
    fun sleepMinutesForDate(dayCal: java.util.Calendar): Long =
        validNightsForDate(dayCal).sumOf {
            max(0L, (it.wake - it.start) / 60000L - latency)
        }

    // Tage ohne gültigen Eintrag erzeugen kein künstliches Defizit.
    // Bei mehreren Einträgen wird das Schlafziel nur einmal abgezogen.
    fun balanceFor(days: Int): Long =
        (0 until days).sumOf { offset ->
            val dayCal = calendarForOffset(offset)
            val dayNights = validNightsForDate(dayCal)

            if (dayNights.isEmpty()) {
                0L
            } else {
                sleepMinutesForDate(dayCal) - goal.toLong()
            }
        }

    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Color(0xFF315B72),
            secondary = Color(0xFF648A8A),
            background = Color(0xFFF5F7F8),
            surface = Color.White
        )
    ) {
        Scaffold(
            containerColor = Color(0xFFF5F7F8),
            topBar = {
                Column(
                    Modifier.fillMaxWidth()
                        .background(Color.White)
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(
                            start = 20.dp,
                            end = 20.dp,
                            top = 26.dp,
                            bottom = 16.dp
                        )
                ) {
                    Text(
                        "Sleepbot by BJ",
                        fontSize = 25.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF24495C)
                    )
                    Text(
                        "Schlaf im Blick behalten",
                        color = Color.Gray,
                        fontSize = 13.sp
                    )
                }
            },
            bottomBar = {
                NavigationBar(containerColor = Color.White) {
                    listOf("Übersicht", "Statistik", "Einstellungen")
                        .forEachIndexed { i, label ->
                            NavigationBarItem(
                                selected = page == i,
                                onClick = { page = i },
                                icon = {
                                    Text(
                                        listOf("⌂", "▥", "⚙")[i],
                                        fontSize = 19.sp
                                    )
                                },
                                label = { Text(label, fontSize = 11.sp) }
                            )
                        }
                }
            }
        ) { padding ->
            Column(
                Modifier.fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                when (page) {
                    0 -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MetricCard(
                                "Schlafziel",
                                durationText(goal.toLong()),
                                Modifier.weight(1f)
                            )
                            MetricCard(
                                "Letzte Nacht",
                                if (nights.isEmpty()) "–"
                                else durationText(
                                    max(
                                        0L,
                                        (nights[0].wake - nights[0].start) / 60000L - latency
                                    )
                                ),
                                Modifier.weight(1f)
                            )
                        }

                        Spacer(Modifier.height(10.dp))

                        CardBlock {
                            val balance7 = balanceFor(7)
                            Text(
                                "Schlafsaldo · letzte 7 Tage",
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                signedDuration(balance7),
                                fontSize = 25.sp,
                                fontWeight = FontWeight.Bold,
                                color = when {
                                    balance7 < 0 -> Color(0xFFB34F45)
                                    balance7 > 0 -> Color(0xFF32745D)
                                    else -> Color.Gray
                                }
                            )
                            Text(
                                "Positives Guthaben gleicht Schlafdefizite aus.",
                                color = Color.Gray,
                                fontSize = 12.sp
                            )
                        }

                        Spacer(Modifier.height(10.dp))

                        CardBlock {
                            val balance14 = balanceFor(14)
                            Text(
                                "Schlafsaldo · letzte 14 Tage",
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                signedDuration(balance14),
                                fontSize = 25.sp,
                                fontWeight = FontWeight.Bold,
                                color = when {
                                    balance14 < 0 -> Color(0xFFB34F45)
                                    balance14 > 0 -> Color(0xFF32745D)
                                    else -> Color.Gray
                                }
                            )
                            Text(
                                "Positives Guthaben gleicht Schlafdefizite aus.",
                                color = Color.Gray,
                                fontSize = 12.sp
                            )
                        }

                        Spacer(Modifier.height(10.dp))

                        CardBlock {
                            Text(
                                "Schlafaufzeichnung",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                if (runningStart == null)
                                    "Vor dem Schlafengehen starten und morgens beim Aufstehen stoppen."
                                else
                                    "Gestartet: ${stamp(runningStart!!)}",
                                color = Color.Gray
                            )
                            Spacer(Modifier.height(14.dp))
                            Button(
                                onClick = {
                                    if (runningStart == null) {
                                        val t = System.currentTimeMillis()
                                        runningStart = t
                                        prefs.edit().putLong(KEY_RUNNING, t).apply()
                                    } else {
                                        val start = runningStart!!
                                        val wake = System.currentTimeMillis()
                                        if (wake > start) {
                                            addOrReplace(Night(wake, start, wake))
                                        }
                                        runningStart = null
                                        prefs.edit().remove(KEY_RUNNING).apply()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (runningStart == null)
                                        Color(0xFF315B72)
                                    else
                                        Color(0xFF9A5148)
                                )
                            ) {
                                Text(
                                    if (runningStart == null)
                                        "Schlaf starten"
                                    else
                                        "Schlaf stoppen",
                                    fontSize = 16.sp
                                )
                            }
                        }
                    }

                    1 -> {
                        val averageMinutes =
                            (0 until chartDays).sumOf { offset ->
                                sleepMinutesForDate(calendarForOffset(offset))
                            } / chartDays

                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            item {
                                CardBlock {
                                    Text(
                                        "Schlafstatistik",
                                        fontSize = 19.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        listOf(7, 14).forEach { d ->
                                            FilterChip(
                                                selected = chartDays == d,
                                                onClick = { chartDays = d },
                                                label = { Text("$d Tage") }
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        "Schlafdauer je Nacht · Ziel ${durationText(goal.toLong())}",
                                        color = Color.Gray,
                                        fontSize = 12.sp
                                    )
                                    SleepChart(nights, goal, latency, chartDays)

                                    val chartBalance = balanceFor(chartDays)
                                    Text(
                                        "Saldo im Zeitraum: ${signedDuration(chartBalance)}",
                                        fontWeight = FontWeight.SemiBold,
                                        color = when {
                                            chartBalance < 0 -> Color(0xFFB34F45)
                                            chartBalance > 0 -> Color(0xFF32745D)
                                            else -> Color.Gray
                                        }
                                    )

                                    Spacer(Modifier.height(5.dp))
                                    Text(
                                        "Ø Schlaf pro Tag im Zeitraum: ${durationText(averageMinutes)}",
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }

                            item {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "Gespeicherte Nächte",
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 17.sp
                                    )
                                    Spacer(Modifier.weight(1f))
                                    TextButton(onClick = { showNew = true }) {
                                        Text("＋ Eintrag")
                                    }
                                }
                            }

                            if (nights.isEmpty()) {
                                item {
                                    Text(
                                        "Noch keine Nächte gespeichert.",
                                        color = Color.Gray
                                    )
                                }
                            } else {
                                items(nights, key = { it.id }) { n ->
                                    NightRow(n, latency, goal, { editNight = n })
                                }
                            }
                        }
                    }

                    else -> {
                        CardBlock {
                            Text(
                                "Einstellungen",
                                fontSize = 19.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            var goalText by remember(goal) {
                                mutableStateOf((goal / 60).toString())
                            }
                            var latencyText by remember(latency) {
                                mutableStateOf(latency.toString())
                            }

                            Text(
                                "Schlafziel (Stunden)",
                                fontWeight = FontWeight.Medium
                            )
                            OutlinedTextField(
                                goalText,
                                { goalText = it },
                                modifier = Modifier.fillMaxWidth(),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number
                                ),
                                singleLine = true
                            )

                            Text(
                                "Zeit bis zum Einschlafen (Minuten)",
                                fontWeight = FontWeight.Medium
                            )
                            OutlinedTextField(
                                latencyText,
                                { latencyText = it },
                                modifier = Modifier.fillMaxWidth(),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number
                                ),
                                singleLine = true
                            )

                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = {
                                    val g = goalText.toIntOrNull()?.coerceIn(1, 16)
                                    val l = latencyText.toIntOrNull()?.coerceIn(0, 180)
                                    if (g != null && l != null) {
                                        goal = g * 60
                                        latency = l
                                        prefs.edit()
                                            .putInt(KEY_GOAL, goal)
                                            .putInt(KEY_LATENCY, latency)
                                            .apply()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Einstellungen speichern")
                            }

                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Eine Änderung des Schlafziels wird rückwirkend auf alle gespeicherten Nächte angewendet.",
                                color = Color.Gray,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }
    }

    val selected = editNight
    if (selected != null) {
        NightEditor(
            selected,
            title = "Nacht bearbeiten",
            onDismiss = { editNight = null },
            onSave = { updated ->
                addOrReplace(updated)
                editNight = null
            },
            onDelete = {
                nights.removeAll { it.id == selected.id }
                persist()
                editNight = null
            }
        )
    }

    if (showNew) {
        val wake = System.currentTimeMillis()
        NightEditor(
            Night(wake, wake - 8 * 60 * 60 * 1000L, wake),
            title = "Nacht hinzufügen",
            onDismiss = { showNew = false },
            onSave = {
                addOrReplace(it)
                showNew = false
            },
            onDelete = { showNew = false }
        )
    }
}

@Composable
private fun CardBlock(content: @Composable ColumnScope.() -> Unit) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), content = content)
    }
}

@Composable
private fun MetricCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White)
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(label, color = Color.Gray, fontSize = 12.sp)
            Spacer(Modifier.height(5.dp))
            Text(value, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        }
    }
}

@Composable
private fun NightRow(
    night: Night,
    latency: Int,
    goal: Int,
    onClick: () -> Unit
) {
    val slept = max(0L, (night.wake - night.start) / 60000L - latency)
    val diff = slept - goal

    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    SimpleDateFormat(
                        "EEE, dd.MM.yyyy",
                        Locale.GERMANY
                    ).format(Date(night.wake)),
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "${stamp(night.start)}  →  ${stamp(night.wake)}",
                    fontSize = 11.sp,
                    color = Color.Gray
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(durationText(slept), fontWeight = FontWeight.SemiBold)
                Text(
                    signedDuration(diff),
                    color = if (diff < 0)
                        Color(0xFFB34F45)
                    else
                        Color(0xFF32745D),
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun SleepChart(
    nights: List<Night>,
    goal: Int,
    latency: Int,
    days: Int
) {
    val today = java.util.Calendar.getInstance()

    val data = (days - 1 downTo 0).map { offset ->
        val dayCal = (today.clone() as java.util.Calendar).apply {
            add(java.util.Calendar.DAY_OF_YEAR, -offset)
        }
        val year = dayCal.get(java.util.Calendar.YEAR)
        val day = dayCal.get(java.util.Calendar.DAY_OF_YEAR)

        // Sämtliche gültigen Einträge des jeweiligen Tages addieren.
        val dayNights = nights.filter {
            val wakeCal = java.util.Calendar.getInstance().apply {
                timeInMillis = it.wake
            }
            wakeCal.get(java.util.Calendar.YEAR) == year &&
                wakeCal.get(java.util.Calendar.DAY_OF_YEAR) == day &&
                (it.wake - it.start) / 60000L >= latency
        }

        val minutes = dayNights.sumOf {
            max(0L, (it.wake - it.start) / 60000L - latency)
        }

        val label = String.format(
            Locale.ROOT,
            "%02d.%02d.",
            dayCal.get(java.util.Calendar.DAY_OF_MONTH),
            dayCal.get(java.util.Calendar.MONTH) + 1
        )

        label to minutes.toFloat()
    }

    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().height(250.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                Modifier.width(30.dp).fillMaxHeight().padding(vertical = 2.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                listOf("12", "9", "6", "3", "0").forEach {
                    Text(it, fontSize = 10.sp, color = Color.Gray)
                }
            }

            Spacer(Modifier.width(6.dp))

            Canvas(Modifier.weight(1f).fillMaxHeight()) {
                val left = 2f
                val right = size.width - 2f
                val top = 4f
                val bottom = size.height - 4f
                val chartHeight = bottom - top

                fun yFor(minutes: Float) =
                    bottom - (minutes.coerceIn(0f, 720f) / 720f) * chartHeight

                listOf(0f, 180f, 360f, 540f, 720f).forEach { value ->
                    val y = yFor(value)
                    drawLine(
                        Color(0xFFE1E6E9),
                        Offset(left, y),
                        Offset(right, y),
                        strokeWidth = 1f
                    )
                }

                val goalY = yFor(goal.toFloat())
                drawLine(
                    Color(0xFFFF0000),
                    Offset(left, goalY),
                    Offset(right, goalY),
                    strokeWidth = 5f
                )

                // Jeder Messpunkt liegt mittig in seinem Beschriftungsfeld.
                val points = data.mapIndexed { index, item ->
                    val x = if (data.size <= 1) {
                        (left + right) / 2f
                    } else {
                        left + (right - left) *
                            (index + 0.5f) / data.size
                    }
                    Offset(x, yFor(item.second))
                }

                if (points.size > 1) {
                    val path = Path().apply {
                        moveTo(points.first().x, points.first().y)
                        points.drop(1).forEach {
                            lineTo(it.x, it.y)
                        }
                    }
                    drawPath(
                        path,
                        Color(0xFF648A9B),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            width = 3f
                        )
                    )
                }

                points.forEach {
                    drawCircle(
                        Color(0xFF315B72),
                        radius = 4.5f,
                        center = it
                    )
                }
            }
        }

        // Zwei Zeilen: Tag und Monat jeweils mittig unter dem Datenpunkt.
        Column(
            Modifier.fillMaxWidth()
                .padding(start = 36.dp, top = 5.dp)
        ) {
            Row(Modifier.fillMaxWidth()) {
                data.forEach { item ->
                    Box(
                        Modifier.weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            item.first.substringBefore("."),
                            fontSize = if (days >= 14) 8.sp else 9.sp,
                            color = Color.Gray,
                            maxLines = 1
                        )
                    }
                }
            }

            Row(Modifier.fillMaxWidth()) {
                data.forEach { item ->
                    Box(
                        Modifier.weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            item.first.substringAfter(".").removeSuffix("."),
                            fontSize = if (days >= 14) 8.sp else 9.sp,
                            color = Color.Gray,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(5.dp))
        Text(
            "Rote Linie = Schlafziel\nTag ohne Eintrag = 0",
            color = Color.Gray,
            fontSize = 10.sp
        )
    }
}

@Composable
private fun NightEditor(
    night: Night,
    title: String,
    onDismiss: () -> Unit,
    onSave: (Night) -> Unit,
    onDelete: () -> Unit
) {
    var startText by remember(night.id) {
        mutableStateOf(stamp(night.start))
    }
    var wakeText by remember(night.id) {
        mutableStateOf(stamp(night.wake))
    }

    val start = parseStamp(startText)
    val wake = parseStamp(wakeText)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Format: JJJJ-MM-TT HH:MM",
                    fontSize = 12.sp,
                    color = Color.Gray
                )
                OutlinedTextField(
                    startText,
                    { startText = it },
                    label = { Text("Schlafbeginn") },
                    singleLine = true
                )
                OutlinedTextField(
                    wakeText,
                    { wakeText = it },
                    label = { Text("Aufgewacht") },
                    singleLine = true
                )
                if (start == null || wake == null || wake <= start) {
                    Text(
                        "Bitte gültige Zeiten eingeben; Aufwachzeit muss nach Beginn liegen.",
                        color = Color(0xFFB34F45),
                        fontSize = 12.sp
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (start != null && wake != null && wake > start) {
                        onSave(night.copy(start = start, wake = wake))
                    }
                },
                enabled = start != null && wake != null && wake > (start ?: 0L)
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
