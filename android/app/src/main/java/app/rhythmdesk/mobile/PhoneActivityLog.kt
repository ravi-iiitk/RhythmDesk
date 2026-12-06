package app.rhythmdesk.mobile

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class PhoneLogEntry(val time: Long, val category: String, val text: String, val schedule: String)
internal fun retainedPhoneEvents(entries: List<PhoneLogEntry>, now: Long, days: Int): List<PhoneLogEntry> {
    require(days in 7..365)
    val cutoff = now - days.toLong() * 24 * 60 * 60 * 1000
    return entries.filter { it.time >= cutoff }.take(1000)
}
/** Local, bounded journal of observed phone events. It does not fabricate missed events while the phone was off. */
class PhoneActivityLog(private val context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("phone_activity_log", Context.MODE_PRIVATE)
    fun record(category: String, text: String, schedule: String, at: Long = System.currentTimeMillis()) = synchronized(lock) {
        val old = read(at)
        val result = JSONArray().put(JSONObject().put("time", at).put("category", category).put("text", text).put("schedule", schedule))
        old.take(999).forEach { result.put(JSONObject().put("time", it.time).put("category", it.category).put("text", it.text).put("schedule", it.schedule)) }
        prefs.edit().putString("events", result.toString()).apply()
    }
    fun clear() = synchronized(lock) { prefs.edit().remove("events").apply() }
    internal fun read(now: Long = System.currentTimeMillis()): List<PhoneLogEntry> = runCatching {
        val array = JSONArray(prefs.getString("events", "[]"))
        val entries = (0 until array.length()).map { array.getJSONObject(it).let { row -> PhoneLogEntry(row.getLong("time"), row.getString("category"), row.getString("text"), row.getString("schedule")) } }
        retainedPhoneEvents(entries, now, PhoneSettings(context).logRetentionDays())
    }.getOrDefault(emptyList())
    private companion object { val lock = Any() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhoneActivityLogPanel(context: Context) {
    val log = remember { PhoneActivityLog(context) }
    var category by remember { mutableStateOf("All") }
    var refresh by remember { mutableIntStateOf(0) }
    var confirmClear by remember { mutableStateOf(false) }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, title = { Text("Clear phone activity log?") }, text = { Text("This removes the recorded phone events. Laptop history is unchanged.") }, confirmButton = { TextButton(onClick = { log.clear(); refresh++; confirmClear = false }) { Text("Clear log") } }, dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } })
    val entries = remember(refresh) { log.read() }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Activity log", style = MaterialTheme.typography.headlineMedium)
        Text("Events observed on this phone. Laptop activity stays on the laptop.", color = SoftText, style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("All", "Activities", "Breaks", "Actions").forEach { item -> FilterChip(selected = category == item, onClick = { category = item }, label = { Text(item) }) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { refresh++ }) { Text("Refresh") }
            TextButton(enabled = entries.isNotEmpty(), onClick = { confirmClear = true }) { Text("Clear log") }
        }
        val visible = entries.filter { category == "All" || it.category == category }
        if (visible.isEmpty()) Text("No recorded events yet.", color = SoftText)
        visible.forEach { entry ->
            Surface(color = Panel, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(entry.text, style = MaterialTheme.typography.titleSmall)
                    val whenText = Instant.ofEpochMilli(entry.time).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MMM d · h:mm a"))
                    Text("${entry.schedule} · $whenText", color = SoftText, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
