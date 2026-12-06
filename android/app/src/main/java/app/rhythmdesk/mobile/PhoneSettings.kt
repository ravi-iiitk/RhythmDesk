package app.rhythmdesk.mobile

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.os.PowerManager
import android.net.Uri
import android.app.NotificationManager
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class PhoneSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("phone_settings", Context.MODE_PRIVATE)
    fun durations(key: String, fallback: Set<Int>): Set<Int> = prefs.getStringSet(key, null)?.mapNotNull { it.toIntOrNull() }?.filter { it in 1..60 }?.toSet()?.takeIf { it.isNotEmpty() } ?: fallback
    fun saveDurations(key: String, values: Set<Int>) { require(values.isNotEmpty() && values.all { it in 1..60 }); prefs.edit().putStringSet(key, values.map(Int::toString).toSet()).apply() }
    fun syncDurations(extend: Set<Int>, reduce: Set<Int>, waterEnabled: Boolean? = null, waterInterval: Int? = null, waterDismissSeconds: Int? = null) {
        require(extend.isNotEmpty() && reduce.isNotEmpty() && (extend + reduce).all { it in 1..60 })
        val edit = prefs.edit().putStringSet(EXTEND, extend.map(Int::toString).toSet()).putStringSet(REDUCE, reduce.map(Int::toString).toSet())
        if (waterEnabled != null && waterInterval != null) {
            require(waterInterval in 5..60)
            if (waterEnabled != waterEnabled() || waterInterval != waterInterval()) edit.putLong("water_last", 0)
            edit.putBoolean("water_enabled", waterEnabled).putInt("water_interval", waterInterval)
        }
        if (waterDismissSeconds != null) { require(waterDismissSeconds in 10..120); edit.putInt("water_dismiss_seconds", waterDismissSeconds) }
        check(edit.commit())
    }
    fun waterEnabled() = prefs.getBoolean("water_enabled", false)
    fun waterInterval() = prefs.getInt("water_interval", 10).coerceIn(5, 60)
    fun setWaterEnabled(value: Boolean) { prefs.edit().putBoolean("water_enabled", value).putLong("water_last", 0).apply() }
    fun setWaterInterval(value: Int) { require(value in 5..60); prefs.edit().putInt("water_interval", value).putLong("water_last", 0).apply() }
    fun waterLast() = prefs.getLong("water_last", 0)
    fun waterDismissSeconds() = prefs.getInt("water_dismiss_seconds", 30).coerceIn(10, 120)
    fun setWaterDismissSeconds(value: Int) { require(value in 10..120); prefs.edit().putInt("water_dismiss_seconds", value).apply() }
    fun setWaterLast(value: Long) { prefs.edit().putLong("water_last", value).apply() }
    fun logRetentionDays() = prefs.getInt("log_retention_days", 90).coerceIn(7, 365)
    fun setLogRetentionDays(value: Int) { require(value in 7..365); prefs.edit().putInt("log_retention_days", value).apply() }
    fun screenOffIdleEnabled() = prefs.getBoolean("screen_off_idle", false)
    fun setScreenOffIdleEnabled(value: Boolean) { prefs.edit().putBoolean("screen_off_idle", value).apply() }
    fun screenOffIdleMinutes() = prefs.getInt("screen_off_idle_minutes", 15).coerceIn(1, 60)
    fun setScreenOffIdleMinutes(value: Int) { require(value in 1..60); prefs.edit().putInt("screen_off_idle_minutes", value).apply() }
    companion object { const val EXTEND = "extend"; const val REDUCE = "reduce"; val DEFAULT_EXTEND = setOf(2, 5, 10, 15); val DEFAULT_REDUCE = setOf(1, 2, 5) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhoneSettingsPanel(context: Context) {
    val settings = remember { PhoneSettings(context) }
    var extend by remember { mutableStateOf(settings.durations(PhoneSettings.EXTEND, PhoneSettings.DEFAULT_EXTEND)) }
    var reduce by remember { mutableStateOf(settings.durations(PhoneSettings.REDUCE, PhoneSettings.DEFAULT_REDUCE)) }
    var water by remember { mutableStateOf(settings.waterEnabled()) }
    var waterInterval by remember { mutableIntStateOf(settings.waterInterval()) }
    var waterDismiss by remember { mutableIntStateOf(settings.waterDismissSeconds()) }
    var logRetention by remember { mutableIntStateOf(settings.logRetentionDays()) }
    var screenOffIdle by remember { mutableStateOf(settings.screenOffIdleEnabled()) }
    var screenOffMinutes by remember { mutableIntStateOf(settings.screenOffIdleMinutes()) }
    var soundVolume by remember { mutableIntStateOf(PhoneSounds.volume(context)) }
    var soundRefresh by remember { mutableIntStateOf(0) }
    var permissionRefresh by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val lifecycle = (context as? ComponentActivity)?.lifecycle
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) permissionRefresh++ }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    val exactAlarm = remember(permissionRefresh) { ScheduleWake(context).canSchedule() }
    val overlay = remember(permissionRefresh) { Settings.canDrawOverlays(context) }
    val notifications = remember(permissionRefresh) { (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).areNotificationsEnabled() }
    val batteryExempt = remember(permissionRefresh) { (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(context.packageName) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)
        Surface(color = Panel, shape = MaterialTheme.shapes.medium) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Background reliability", style = MaterialTheme.typography.titleMedium)
                Text("Android controls when reminders and overlays can appear. Check these after changing device settings.", color = SoftText, style = MaterialTheme.typography.bodySmall)
                Text("Exact alarms: ${if (exactAlarm) "Allowed" else "Not allowed"}")
                if (!exactAlarm && android.os.Build.VERSION.SDK_INT >= 31) OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))) }) { Text("Allow exact alarms") }
                Text("Overlay: ${if (overlay) "Allowed" else "Not allowed"}")
                if (!overlay) OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))) }) { Text("Allow overlays") }
                Text("Notifications: ${if (notifications) "Enabled" else "Disabled"}")
                if (!notifications) OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }) { Text("Open notification settings") }
                Text("Battery optimization: ${if (batteryExempt) "Unrestricted" else "Android may restrict background work"}")
                if (!batteryExempt) {
                    Text("Choose unrestricted battery access for more reliable reminders. Device-specific power controls can still affect delivery.", color = SoftText, style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }) { Text("Open battery settings") }
                }
            }
        }
        remember { LaptopConfiguration(context).load() }?.optJSONObject("settings")?.let { laptop ->
            Surface(color = PanelRaised, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Laptop settings", style = MaterialTheme.typography.titleMedium)
                    Text("Extend, reduce and water reminder settings sync from your laptop in Schedules. A later sync replaces changes made here.", color = SoftText, style = MaterialTheme.typography.bodySmall)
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
                Text("Water reminders", style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Remind me to drink water", Modifier.weight(1f))
                    Switch(checked = water, onCheckedChange = { water = it; settings.setWaterEnabled(it) })
                }
                if (water) {
                    Text("Every $waterInterval minutes while a phone schedule is active", color = SoftText)
                    Slider(value = waterInterval.toFloat(), onValueChange = { waterInterval = (it / 5).toInt().coerceIn(1, 12) * 5 }, onValueChangeFinished = { settings.setWaterInterval(waterInterval) }, valueRange = 5f..60f, steps = 10)
                    Text("Dismiss notification after $waterDismiss seconds", color = SoftText)
                    Slider(value = waterDismiss.toFloat(), onValueChange = { waterDismiss = ((it / 5).toInt() * 5).coerceIn(10, 120) }, onValueChangeFinished = { settings.setWaterDismissSeconds(waterDismiss) }, valueRange = 10f..120f, steps = 21)
                    Text("Shows a dismissible full-screen reminder when overlays are allowed; otherwise a notification appears.", color = SoftText, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Surface(color = Panel, shape = MaterialTheme.shapes.medium) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Notifications & sound", style = MaterialTheme.typography.titleMedium)
                Text("Volume: $soundVolume%", style = MaterialTheme.typography.bodyMedium)
                Slider(value = soundVolume.toFloat(), onValueChange = { soundVolume = it.toInt().coerceIn(0, 100) }, onValueChangeFinished = { PhoneSounds.setVolume(context, soundVolume) }, valueRange = 0f..100f)
                Text("Sound also respects phone volume, silent mode, calls, Do Not Disturb and notification permissions.", color = SoftText, style = MaterialTheme.typography.bodySmall)
                PhoneSounds.events.forEach { event ->
                    key(event.id, soundRefresh) {
                        val enabled = PhoneSounds.enabled(context, event.id)
                        val selected = PhoneSounds.selected(context, event)
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text(event.label, Modifier.weight(1f))
                            Switch(checked = enabled, onCheckedChange = { PhoneSounds.setEnabled(context, event.id, it); soundRefresh++ })
                        }
                        if (enabled) {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                PhoneSounds.tones.keys.forEach { tone -> FilterChip(selected = tone == selected, onClick = { PhoneSounds.setSelected(context, event.id, tone); soundRefresh++ }, label = { Text(tone.replaceFirstChar { it.uppercase() }) }) }
                            }
                            OutlinedButton(onClick = { PhoneSounds.register(context, event.id, event.label); PhoneSounds.play(context, event.id) }) { Text("Preview ${event.label.lowercase()} sound") }
                        }
                        HorizontalDivider()
                    }
                }
                Text("Android notification settings control whether reminders appear.", color = SoftText, style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }) { Text("Open notification settings") }
                listOf(Triple("posture_reminders", "Posture reminders", "Posture reminder sound"), Triple("water_reminders", "Water reminders", "Water reminder sound"), Triple("break_starts", "Break starts", "Break start sound"), Triple("break_completions", "Break completions", "Break completion sound")).forEach { (id, name, label) ->
                    OutlinedButton(onClick = {
                        PhoneSounds.register(context, id, name)
                        context.startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, PhoneSounds.channelId(id)))
                    }) { Text(label) }
                }
                PhoneEventNotifications.configurable.forEach { channel ->
                    OutlinedButton(onClick = {
                        PhoneEventNotifications.register(context, channel)
                        context.startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, PhoneSounds.channelId(channel.id)))
                    }) { Text(channel.settingsLabel) }
                }
            }
        }
        Surface(color = Panel, shape = MaterialTheme.shapes.medium) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Activity log retention", style = MaterialTheme.typography.titleMedium)
                Text("Show phone events from the last $logRetention days, up to 1,000 events. Older events are removed when a new event is recorded. Laptop history is managed separately.", color = SoftText, style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(7, 14, 30, 60, 90, 180, 365).forEach { days ->
                        FilterChip(selected = logRetention == days, onClick = { logRetention = days; settings.setLogRetentionDays(days) }, label = { Text(if (days == 365) "1 year" else "$days days") })
                    }
                }
            }
        }
        Surface(color = Panel, shape = MaterialTheme.shapes.medium) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Screen-off pause", style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Pause the phone timer when the screen is off", Modifier.weight(1f))
                    Switch(checked = screenOffIdle, onCheckedChange = { screenOffIdle = it; settings.setScreenOffIdleEnabled(it) })
                }
                Text("Phone-only mode: pause after the screen stays off. Protected breaks and Important Time continue. The timer resumes when the screen turns on. This does not use laptop idle detection.", color = SoftText, style = MaterialTheme.typography.bodySmall)
                if (screenOffIdle) {
                    Text("Pause after $screenOffMinutes minutes", color = SoftText)
                    Slider(value = screenOffMinutes.toFloat(), onValueChange = { screenOffMinutes = it.toInt().coerceIn(1, 60) }, onValueChangeFinished = { settings.setScreenOffIdleMinutes(screenOffMinutes) }, valueRange = 1f..60f, steps = 58)
                }
            }
        }
        Text("A running phone timer keeps the screen awake while RhythmDesk is open.", color = SoftText, style = MaterialTheme.typography.bodySmall)
    }
}
