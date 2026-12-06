package app.rhythmdesk.mobile

import android.content.Context
import org.json.JSONObject
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** A read-only mirror; local schedules are deliberately kept in their own store. */
class LaptopConfiguration(context: Context) {
    companion object { private val refreshLock = Any() }
    private val app = context.applicationContext
    private val preferences = context.applicationContext.getSharedPreferences("laptop_configuration", Context.MODE_PRIVATE)
    private val settings = PhoneSettings(context)

    fun load(): JSONObject? = preferences.getString("snapshot", null)?.let { runCatching { LaptopConfigurationValidator.validate(it) }.getOrNull() }
    fun lastSync(): Long = preferences.getLong("updatedAt", 0L)
    fun timerSchedules(local: List<ScheduleDefinition>): List<ScheduleDefinition> {
        val protection = app.getSharedPreferences("phone_protection", Context.MODE_PRIVATE).getBoolean("strict_breaks", false) && android.provider.Settings.canDrawOverlays(app)
        return ScheduleCatalog.forTimer(local, load(), protection)
    }

    fun refresh(vault: PairingVault): JSONObject = synchronized(refreshLock) {
        val pairing = vault.load() ?: error("Pair a laptop first.")
        val client = PinnedLaptopClient(pairing.host, pairing.port, pairing.deviceId, pairing.secret, pairing.certificateFingerprint)
        val text = client.request("GET", "/v1/configuration")
        val value = LaptopConfigurationValidator.validate(text)
        val durations = value.getJSONObject("settings")
        fun values(name: String): Set<Int> {
            val array = durations.getJSONArray(name)
            return (0 until array.length()).map { array.getInt(it) }.toSet().also { require(it.isNotEmpty() && it.all { value -> value in 1..60 }) }
        }
        val extend = values("extendOptions")
        val reduce = values("preponeOptions")
        val waterEnabled = if (durations.has("waterReminderEnabled") && durations.has("waterReminderIntervalMinutes")) durations.getBoolean("waterReminderEnabled") else null
        val waterInterval = if (waterEnabled != null) durations.getInt("waterReminderIntervalMinutes") else null
        val waterDismiss = if (durations.has("waterReminderAutoDismissSeconds")) durations.getInt("waterReminderAutoDismissSeconds") else null
        settings.syncDurations(extend, reduce, waterEnabled, waterInterval, waterDismiss)
        check(preferences.edit().putString("snapshot", value.toString()).putLong("updatedAt", System.currentTimeMillis()).commit())
        value
    }

    fun clear() { synchronized(refreshLock) { check(preferences.edit().clear().commit()) } }

}

object LaptopConfigurationValidator {
    fun validate(text: String): JSONObject {
        val data = JSONObject(text)
        require(data.getInt("version") == 1) { "Unsupported laptop configuration." }
        val schedules = data.getJSONArray("schedules")
        require(schedules.length() <= 1000)
        val ids = mutableSetOf<String>()
        for (i in 0 until schedules.length()) {
            val schedule = schedules.getJSONObject(i)
            require(schedule.getString("id").isNotBlank() && ids.add(schedule.getString("id")))
            require(schedule.getString("name").isNotBlank())
            schedule.getJSONArray("activeDays")
            schedule.getString("startTime")
            schedule.getString("endTime")
        }
        LaptopDisciplineSnapshot.parse(data)
        val settings = data.getJSONObject("settings")
        for (name in listOf("extendOptions", "preponeOptions")) {
            val array = settings.getJSONArray(name)
            require(array.length() in 1..60)
            for (i in 0 until array.length()) require(array.getInt(i) in 1..60)
        }
        if (settings.has("waterReminderEnabled") || settings.has("waterReminderIntervalMinutes")) {
            require(settings.has("waterReminderEnabled") && settings.has("waterReminderIntervalMinutes"))
            require(settings.get("waterReminderEnabled") is Boolean && settings.getInt("waterReminderIntervalMinutes") in 5..60)
        }
        if (settings.has("waterReminderAutoDismissSeconds")) require(settings.getInt("waterReminderAutoDismissSeconds") in 10..120)
        return data
    }
}

@androidx.compose.runtime.Composable
fun LaptopSchedulesPanel(context: Context, onSynced: () -> Unit, allowPhoneStart: Boolean, onStart: (String) -> Unit) {
    val store = androidx.compose.runtime.remember { LaptopConfiguration(context) }
    val vault = androidx.compose.runtime.remember { PairingVault(context) }
    var snapshot by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(store.load()) }
    var updatedAt by androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(store.lastSync()) }
    var error by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var loading by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var startSchedule by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<ScheduleDefinition?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val paired = androidx.compose.runtime.remember { runCatching { vault.load() != null }.getOrDefault(false) }
    fun refresh() {
        if (loading) return
        loading = true
        scope.launch {
            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { store.refresh(vault) } }
            loading = false
            result.onSuccess { snapshot = it; updatedAt = store.lastSync(); error = null; onSynced() }.onFailure {
                error = if (it.message?.contains("(404)") == true) "Update and restart RhythmDesk on the laptop to enable schedule sync."
                    else "Could not sync. Showing the last saved copy, if available. Check laptop remote access and connection."
            }
        }
    }
    androidx.compose.runtime.LaunchedEffect(paired) {
        if (paired) while (true) { refresh(); kotlinx.coroutines.delay(300_000) }
    }
    if (paired || snapshot != null) {
        androidx.compose.material3.Surface(color = PanelRaised, shape = androidx.compose.material3.MaterialTheme.shapes.large, modifier = androidx.compose.ui.Modifier.fillMaxWidth()) {
            androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(16.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.Text("Laptop schedules", style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                androidx.compose.material3.Text("In Both mode, automatic starts follow the active laptop schedule, even if a different phone schedule was started manually. Protected phone reminders finish first. The phone continues during Important Time and pauses when the laptop disconnects.", color = SoftText, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                if (updatedAt > 0) androidx.compose.material3.Text("Last synced: ${java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(updatedAt))}", color = SoftText, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                androidx.compose.material3.Text("Checks for changes every five minutes while this screen is open.", color = SoftText, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                androidx.compose.material3.OutlinedButton(enabled = paired && !loading, onClick = { refresh() }) { androidx.compose.material3.Text(if (loading) "Syncing…" else "Sync from laptop") }
                val schedules = snapshot?.optJSONArray("schedules")
                if (schedules != null && schedules.length() == 0) androidx.compose.material3.Text("No laptop schedules.", color = SoftText)
                if (schedules != null) for (i in 0 until schedules.length()) {
                    val entry = schedules.getJSONObject(i)
                    androidx.compose.material3.HorizontalDivider()
                    androidx.compose.material3.Text(entry.getString("name"), style = androidx.compose.material3.MaterialTheme.typography.titleSmall)
                    androidx.compose.material3.Text("${entry.getString("startTime")} – ${entry.getString("endTime")} · ${if (entry.optBoolean("enabled")) "Enabled" else "Disabled"}", color = SoftText, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                    val strictAvailable = context.getSharedPreferences("phone_protection", Context.MODE_PRIVATE).getBoolean("strict_breaks", false) && android.provider.Settings.canDrawOverlays(context)
                    val mapped = ScheduleCatalog.mapLaptop(entry, strictAvailable)
                    androidx.compose.material3.Text(mapped.reason ?: "Ready for the phone timer · subject to device mode and automatic starts", color = SoftText, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                    mapped.schedule?.let { schedule ->
                        androidx.compose.material3.TextButton(enabled = allowPhoneStart, onClick = { startSchedule = schedule }) { androidx.compose.material3.Text("Start on phone now") }
                    }
                }
                error?.let { androidx.compose.material3.Text(it, color = androidx.compose.material3.MaterialTheme.colorScheme.error, style = androidx.compose.material3.MaterialTheme.typography.bodySmall) }
            }
        }
    }
    startSchedule?.let { schedule ->
        androidx.compose.material3.AlertDialog(onDismissRequest = { startSchedule = null }, title = { androidx.compose.material3.Text("Start ${schedule.name} on phone?") }, text = { androidx.compose.material3.Text("Starts its own phone timer now, including its configured break rules. This does not control the laptop. An active protected break, transition or Focus session cannot be replaced.") }, confirmButton = { androidx.compose.material3.TextButton(onClick = { startSchedule = null; onStart(schedule.id) }) { androidx.compose.material3.Text("Start on phone") } }, dismissButton = { androidx.compose.material3.TextButton(onClick = { startSchedule = null }) { androidx.compose.material3.Text("Cancel") } })
    }
}
