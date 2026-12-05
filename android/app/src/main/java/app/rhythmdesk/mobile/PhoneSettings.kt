package app.rhythmdesk.mobile

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class PhoneSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("phone_settings", Context.MODE_PRIVATE)
    fun durations(key: String, fallback: Set<Int>): Set<Int> = prefs.getStringSet(key, null)?.mapNotNull { it.toIntOrNull() }?.filter { it in 1..60 }?.toSet()?.takeIf { it.isNotEmpty() } ?: fallback
    fun saveDurations(key: String, values: Set<Int>) { require(values.isNotEmpty() && values.all { it in 1..60 }); prefs.edit().putStringSet(key, values.map(Int::toString).toSet()).apply() }
    fun syncDurations(extend: Set<Int>, reduce: Set<Int>) {
        require(extend.isNotEmpty() && reduce.isNotEmpty() && (extend + reduce).all { it in 1..60 })
        check(prefs.edit().putStringSet(EXTEND, extend.map(Int::toString).toSet()).putStringSet(REDUCE, reduce.map(Int::toString).toSet()).commit())
    }
    companion object { const val EXTEND = "extend"; const val REDUCE = "reduce"; val DEFAULT_EXTEND = setOf(2, 5, 10, 15); val DEFAULT_REDUCE = setOf(1, 2, 5) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhoneSettingsPanel(context: Context) {
    val settings = remember { PhoneSettings(context) }
    var extend by remember { mutableStateOf(settings.durations(PhoneSettings.EXTEND, PhoneSettings.DEFAULT_EXTEND)) }
    var reduce by remember { mutableStateOf(settings.durations(PhoneSettings.REDUCE, PhoneSettings.DEFAULT_REDUCE)) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)
        remember { LaptopConfiguration(context).load() }?.optJSONObject("settings")?.let { laptop ->
            Surface(color = PanelRaised, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Laptop settings", style = MaterialTheme.typography.titleMedium)
                    Text("Extend and reduce options sync from your laptop in Schedules. A later sync replaces changes made here.", color = SoftText, style = MaterialTheme.typography.bodySmall)
                    fun options(name: String): String = laptop.optJSONArray(name)?.let { array -> (0 until array.length()).joinToString { "${array.optInt(it)} min" } } ?: "Unavailable"
                    Text("Extend: ${options("extendOptions")}")
                    Text("Reduce: ${options("preponeOptions")}")
                }
            }
        }
        Text("Choose the duration buttons shown in your activity controls.", color = SoftText, style = MaterialTheme.typography.bodyMedium)
        Surface(color = Panel, shape = MaterialTheme.shapes.medium) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Extend activity", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(2, 5, 10, 15, 20, 30, 45, 60).forEach { minutes ->
                    FilterChip(selected = minutes in extend, onClick = {
                        val next = if (minutes in extend) extend - minutes else extend + minutes
                        if (next.isNotEmpty()) { extend = next; settings.saveDurations(PhoneSettings.EXTEND, next) }
                    }, label = { Text("${minutes}m") })
                } }
                Text("At least one duration stays selected.", color = SoftText, style = MaterialTheme.typography.bodySmall)
                HorizontalDivider()
                Text("Reduce activity", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(1, 2, 5, 10, 15).forEach { minutes ->
                    FilterChip(selected = minutes in reduce, onClick = {
                        val next = if (minutes in reduce) reduce - minutes else reduce + minutes
                        if (next.isNotEmpty()) { reduce = next; settings.saveDurations(PhoneSettings.REDUCE, next) }
                    }, label = { Text("${minutes}m") })
                } }
                Text("Reduction leaves at least 30 seconds on the timer.", color = SoftText, style = MaterialTheme.typography.bodySmall)
            }
        }
        Surface(color = Panel, shape = MaterialTheme.shapes.medium) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Notifications & sound", style = MaterialTheme.typography.titleMedium)
                Text("Choose notification sounds and permissions in Android settings.", color = SoftText, style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }) { Text("Open notification settings") }
            }
        }
        Text("A running phone timer keeps the screen awake while RhythmDesk is open.", color = SoftText, style = MaterialTheme.typography.bodySmall)
    }
}
