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
import kotlin.math.min

private const val PREFS = "sleepbot_local"
private const val KEY_NIGHTS = "nights"
private const val KEY_RUNNING = "running_start"
private const val KEY_GOAL = "goal_minutes"
private const val KEY_LATENCY = "latency_minutes"
private const val KEY_WINDOW = "rolling_days"

data class Night(val id: Long, val start: Long, val wake: Long)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { SleepbotApp(this) }
    }
}

private fun loadNights(context: Context): List<Night> {
    val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_NIGHTS, "[]") ?: "[]"
    return try {
        val a = JSONArray(raw)
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            Night(o.optLong("id"), o.optLong("start"), o.optLong("wake"))
        }.sortedByDescending { it.wake }
    } catch (_: Exception) { emptyList() }
}

private fun saveNights(context: Context, nights: List<Night>) {
    val a = JSONArray()
    nights.forEach { n ->
        a.put(JSONObject().put("id", n.id).put("start", n.start).put("wake", n.wake))
    }
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_NIGHTS, a.toString()).apply()
}

private fun stamp(ms: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.GERMANY).format(Date(ms))

private fun parseStamp(value: String): Long? =
    try { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.GERMANY).apply { isLenient = false }.parse(value)?.time } catch (_: Exception) { null }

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
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    val nights = remember { mutableStateListOf<Night>().apply { addAll(loadNights(context)) } }
    var runningStart by remember { mutableStateOf(prefs.getLong(KEY_RUNNING, 0L).takeIf { it > 0L }) }
    var goal by remember { mutableIntStateOf(prefs.getInt(KEY_GOAL, 480)) }
    var latency by remember { mutableIntStateOf(prefs.getInt(KEY_LATENCY, 15)) }
    var windowDays by remember { mutableIntStateOf(prefs.getInt(KEY_WINDOW, 14)) }
    var page by remember { mutableIntStateOf(0) }
    var editNight by remember { mutableStateOf<Night?>(null) }
    var showNew by remember { mutableStateOf(false) }

    fun persist() = saveNights(context, nights.toList())
    fun addOrReplace(n: Night) {
        val idx = nights.indexOfFirst { it.id == n.id }
        if (idx >= 0) nights[idx] = n else nights.add(n)
        val sorted = nights.sortedByDescending { it.wake }
        nights.clear(); nights.addAll(sorted); persist()
    }
    val now = System.currentTimeMillis()
    val todayBalance = nights.firstOrNull()?.let { (it.wake - it.start) / 60000L - latency - goal } ?: 0L
    val cutoff = now - windowDays.toLong() * 24 * 60 * 60 * 1000
    val balance = nights.filter { it.wake >= cutoff }.sumOf { (it.wake - it.start) / 60000L - latency - goal }

    MaterialTheme(colorScheme = lightColorScheme(
        primary = Color(0xFF315B72), secondary = Color(0xFF648A8A),
        background = Color(0xFFF5F7F8), surface = Color.White
    )) {
        Scaffold(
            containerColor = Color(0xFFF5F7F8),
            topBar = {
                Column(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 20.dp, vertical = 16.dp)) {
                    Text("Sleepbot", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = Color(0xFF24495C))
                    Text("Schlaf im Blick behalten", color = Color.Gray, fontSize = 13.sp)
                }
            },
            bottomBar = {
                NavigationBar(containerColor = Color.White) {
                    listOf("Übersicht", "Schlafen", "Statistik", "Einstellungen").forEachIndexed { i, label ->
                        NavigationBarItem(
                            selected = page == i, onClick = { page = i },
                            icon = { Text(listOf("⌂", "◷", "▥", "⚙")[i], fontSize = 19.sp) },
                            label = { Text(label, fontSize = 11.sp) }
                        )
                    }
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 12.dp)) {
                when (page) {
                    0 -> {
                        CardBlock {
                            Text(if (runningStart == null) "Bereit für die Nacht?" else "Schlafaufzeichnung läuft",
                                fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Text(if (runningStart == null) "Starte die Aufzeichnung direkt vor dem Schlafengehen."
                                else "Gestartet: ${stamp(runningStart!!)}", color = Color.Gray)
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
                                        if (wake > start) addOrReplace(Night(wake, start, wake))
                                        runningStart = null
                                        prefs.edit().remove(KEY_RUNNING).apply()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = if (runningStart == null) Color(0xFF315B72) else Color(0xFF9A5148))
                            ) { Text(if (runningStart == null) "Schlaf starten" else "Aufwachen – stoppen", fontSize = 16.sp) }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MetricCard("Schlafziel", durationText(goal.toLong()), Modifier.weight(1f))
                            MetricCard("Letzte Nacht", if (nights.isEmpty()) "–" else durationText((nights[0].wake - nights[0].start) / 60000L - latency), Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(10.dp))
                        CardBlock {
                            Text("Schlafsaldo · letzte $windowDays Tage", fontWeight = FontWeight.SemiBold)
                            Text(signedDuration(balance), fontSize = 25.sp, fontWeight = FontWeight.Bold,
                                color = if (balance < 0) Color(0xFFB34F45) else Color(0xFF32745D))
                            Text("Positives Guthaben gleicht Schlafdefizite aus.", color = Color.Gray, fontSize = 12.sp)
                        }
                        Spacer(Modifier.height(12.dp))
                        Text("Letzte Nächte", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                        Spacer(Modifier.height(6.dp))
                        if (nights.isEmpty()) Text("Noch keine Nächte gespeichert.", color = Color.Gray)
                        else nights.take(3).forEach { NightRow(it, latency, goal, { editNight = it }) }
                    }
                    1 -> {
                        CardBlock {
                            Text("Schlafaufzeichnung", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                            Text("Einmal vor dem Schlafengehen starten und morgens beim Aufstehen stoppen.", color = Color.Gray)
                            Spacer(Modifier.height(12.dp))
                            Button(onClick = {
                                if (runningStart == null) {
                                    val t = System.currentTimeMillis(); runningStart = t
                                    prefs.edit().putLong(KEY_RUNNING, t).apply()
                                } else {
                                    val start = runningStart!!; val wake = System.currentTimeMillis()
                                    if (wake > start) addOrReplace(Night(wake, start, wake))
                                    runningStart = null; prefs.edit().remove(KEY_RUNNING).apply()
                                }
                            }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                                Text(if (runningStart == null) "Schlaf starten" else "Aufzeichnung beenden", fontSize = 16.sp)
                            }
                            if (runningStart != null) {
                                Spacer(Modifier.height(8.dp))
                                Text("Beginn: ${stamp(runningStart!!)}", color = Color.Gray)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Gespeicherte Nächte", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { showNew = true }) { Text("＋ Eintrag") }
                        }
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            items(nights, key = { it.id }) { n -> NightRow(n, latency, goal, { editNight = n }) }
                        }
                    }
                    2 -> {
                        CardBlock {
                            Text("Schlafstatistik", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(7, 14, 30).forEach { d ->
                                    FilterChip(selected = windowDays == d, onClick = {
                                        windowDays = d; prefs.edit().putInt(KEY_WINDOW, d).apply()
                                    }, label = { Text("$d Tage") })
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Text("Schlafdauer je Nacht · Ziel ${durationText(goal.toLong())}", color = Color.Gray, fontSize = 12.sp)
                            SleepChart(nights, goal, latency, windowDays)
                            Text("Saldo im Zeitraum: ${signedDuration(balance)}", fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.height(12.dp))
                        Text("Einzelne Nächte", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            items(nights, key = { it.id }) { n -> NightRow(n, latency, goal, { editNight = n }) }
                        }
                    }
                    else -> {
                        CardBlock {
                            Text("Einstellungen", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                            var goalText by remember(goal) { mutableStateOf((goal / 60).toString()) }
                            var latencyText by remember(latency) { mutableStateOf(latency.toString()) }
                            var daysText by remember(windowDays) { mutableStateOf(windowDays.toString()) }
                            Text("Schlafziel (Stunden)", fontWeight = FontWeight.Medium)
                            OutlinedTextField(goalText, { goalText = it }, modifier = Modifier.fillMaxWidth(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                            Text("Einschlafpuffer (Minuten)", fontWeight = FontWeight.Medium)
                            OutlinedTextField(latencyText, { latencyText = it }, modifier = Modifier.fillMaxWidth(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                            Text("Standard-Zeitraum für Schlafsaldo (1–30 Tage)", fontWeight = FontWeight.Medium)
                            OutlinedTextField(daysText, { daysText = it }, modifier = Modifier.fillMaxWidth(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = {
                                val g = goalText.toIntOrNull()?.coerceIn(1, 16)
                                val l = latencyText.toIntOrNull()?.coerceIn(0, 180)
                                val d = daysText.toIntOrNull()?.coerceIn(1, 30)
                                if (g != null && l != null && d != null) {
                                    goal = g * 60; latency = l; windowDays = d
                                    prefs.edit().putInt(KEY_GOAL, goal).putInt(KEY_LATENCY, latency).putInt(KEY_WINDOW, windowDays).apply()
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text("Einstellungen speichern") }
                            Spacer(Modifier.height(8.dp))
                            Text("Eine Änderung des Schlafziels wird rückwirkend auf alle gespeicherten Nächte angewendet.",
                                color = Color.Gray, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }

    val selected = editNight
    if (selected != null) {
        NightEditor(selected, onDismiss = { editNight = null }, onSave = { updated -> addOrReplace(updated); editNight = null },
            onDelete = { nights.removeAll { it.id == selected.id }; persist(); editNight = null })
    }
    if (showNew) {
        val wake = System.currentTimeMillis()
        NightEditor(Night(wake, wake - 8 * 60 * 60 * 1000L, wake), onDismiss = { showNew = false },
            onSave = { addOrReplace(it); showNew = false }, onDelete = { showNew = false })
    }
}

@Composable
private fun CardBlock(content: @Composable ColumnScope.() -> Unit) {
    Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), content = content)
    }
}

@Composable
private fun MetricCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier, shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(14.dp)) {
            Text(label, color = Color.Gray, fontSize = 12.sp)
            Spacer(Modifier.height(5.dp))
            Text(value, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        }
    }
}

@Composable
private fun NightRow(night: Night, latency: Int, goal: Int, onClick: () -> Unit) {
    val slept = max(0L, (night.wake - night.start) / 60000L - latency)
    val diff = slept - goal
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick), colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(14.dp)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(SimpleDateFormat("EEE, dd.MM.yyyy", Locale.GERMANY).format(Date(night.wake)), fontWeight = FontWeight.SemiBold)
                Text("${stamp(night.start)}  →  ${stamp(night.wake)}", fontSize = 11.sp, color = Color.Gray)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(durationText(slept), fontWeight = FontWeight.SemiBold)
                Text(signedDuration(diff), color = if (diff < 0) Color(0xFFB34F45) else Color(0xFF32745D), fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun SleepChart(nights: List<Night>, goal: Int, latency: Int, days: Int) {
    val now = System.currentTimeMillis()
    val data = (days - 1 downTo 0).map { offset ->
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = now; add(java.util.Calendar.DAY_OF_YEAR, -offset) }
        val y = cal.get(java.util.Calendar.YEAR); val day = cal.get(java.util.Calendar.DAY_OF_YEAR)
        val n = nights.firstOrNull {
            val c = java.util.Calendar.getInstance().apply { timeInMillis = it.wake }
            c.get(java.util.Calendar.YEAR) == y && c.get(java.util.Calendar.DAY_OF_YEAR) == day
        }
        n?.let { max(0L, (it.wake - it.start) / 60000L - latency).toFloat() } ?: 0f
    }
    val maxValue = max(goal.toFloat() * 1.25f, (data.maxOrNull() ?: goal.toFloat()) * 1.1f).coerceAtLeast(60f)
    Canvas(Modifier.fillMaxWidth().height(190.dp).padding(top = 8.dp, bottom = 8.dp)) {
        val left = 8f; val right = size.width - 8f; val bottom = size.height - 18f; val top = 8f
        val chartH = bottom - top
        val goalY = bottom - (goal.toFloat() / maxValue) * chartH
        drawLine(Color(0xFFB65B50), Offset(left, goalY), Offset(right, goalY), strokeWidth = 2f)
        val slot = (right - left) / data.size
        data.forEachIndexed { i, v ->
            if (v > 0f) {
                val h = (v / maxValue) * chartH
                val x = left + i * slot + slot * 0.18f
                drawRoundRect(Color(0xFF648A9B), Offset(x, bottom - h), androidx.compose.ui.geometry.Size(slot * 0.64f, h), cornerRadius = androidx.compose.ui.geometry.CornerRadius(5f, 5f))
            }
        }
        drawLine(Color.LightGray, Offset(left, bottom), Offset(right, bottom), strokeWidth = 1f)
    }
    Text("Rote Linie = Schlafziel · Leere Balken = kein Eintrag", color = Color.Gray, fontSize = 11.sp)
}

@Composable
private fun NightEditor(night: Night, onDismiss: () -> Unit, onSave: (Night) -> Unit, onDelete: () -> Unit) {
    var startText by remember(night.id) { mutableStateOf(stamp(night.start)) }
    var wakeText by remember(night.id) { mutableStateOf(stamp(night.wake)) }
    val start = parseStamp(startText)
    val wake = parseStamp(wakeText)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nacht bearbeiten") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Format: JJJJ-MM-TT HH:MM", fontSize = 12.sp, color = Color.Gray)
                OutlinedTextField(startText, { startText = it }, label = { Text("Schlafbeginn") }, singleLine = true)
                OutlinedTextField(wakeText, { wakeText = it }, label = { Text("Aufgewacht") }, singleLine = true)
                if (start == null || wake == null || wake <= start) Text("Bitte gültige Zeiten eingeben; Aufwachzeit muss nach Beginn liegen.", color = Color(0xFFB34F45), fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = { if (start != null && wake != null && wake > start) onSave(night.copy(start = start, wake = wake)) },
                enabled = start != null && wake != null && wake > (start ?: 0L)) { Text("Speichern") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDelete) { Text("Löschen", color = Color(0xFFB34F45)) }
                TextButton(onClick = onDismiss) { Text("Abbrechen") }
            }
        }
    )
}
