package app.rhythmdesk.mobile

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.time.ZoneId
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = PhoneFlowStateStore(this)
        val modeStore = DeviceModeStore(this)
        val wake = ScheduleWake(this)
        val disciplineRuntime = DisciplineRuntimeStore(this)
        fun command(action: String, minutes: Int = 0) {
            val intent = Intent(this, PreviewTimerService::class.java).setAction(action)
            if (minutes > 0) intent.putExtra(PreviewTimerService.MINUTES, minutes)
            startForegroundService(intent)
        }
        // On reopening after the OS stopped the service, reconcile the saved deadline.
        wake.refresh()
        if (wake.enabled() && wake.canSchedule()) command(PreviewTimerService.RECONCILE)
        else if (store.load() != null) command(PreviewTimerService.START)
        if (getSharedPreferences("manual_focus", MODE_PRIVATE).getLong("endsAt", 0) > System.currentTimeMillis() && Settings.canDrawOverlays(this)) startForegroundService(Intent(this, FocusProtectionService::class.java))
        else if (disciplineRuntime.enabled() && modeStore.load().phoneEnabled && Settings.canDrawOverlays(this) && DisciplineWindows.active(DisciplineStore(this).load(), System.currentTimeMillis(), ZoneId.systemDefault(), disciplineRuntime.dismissed(System.currentTimeMillis())) != null) startForegroundService(Intent(this, FocusProtectionService::class.java))
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                var state by remember { mutableStateOf(store.load()) }
                var page by remember { mutableStateOf("Preview") }
                var mode by remember { mutableStateOf(modeStore.load()) }
                var wakeEnabled by remember { mutableStateOf(wake.enabled()) }
                var disciplineEnabled by remember { mutableStateOf(disciplineRuntime.enabled()) }
                var strictBreakOverlay by remember { mutableStateOf(getSharedPreferences("phone_protection", MODE_PRIVATE).getBoolean("strict_breaks", false)) }
                val checkInPrefs = remember { getSharedPreferences("phone_check_in", MODE_PRIVATE) }
                var showCheckIn by remember {
                    val now = System.currentTimeMillis()
                    val disciplineActive = disciplineRuntime.enabled() && DisciplineWindows.active(DisciplineStore(this@MainActivity).load(), now, ZoneId.systemDefault(), disciplineRuntime.dismissed(now)) != null
                    mutableStateOf(checkInPrefs.getString("day", null) != LocalDate.now().toString() && getSharedPreferences("manual_focus", MODE_PRIVATE).getLong("endsAt", 0) <= now && !disciplineActive)
                }
                var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(Unit) {
                    while (true) { now = System.currentTimeMillis(); state = store.load(); delay(1000) }
                }
                if (showCheckIn) {
                    fun dismissCheckIn() { checkInPrefs.edit().putString("day", LocalDate.now().toString()).apply(); showCheckIn = false }
                    AlertDialog(onDismissRequest = { dismissCheckIn() }, title = { Text("Anything important today?") }, text = { Text("Plan an interview, important call or timed assignment before Focus begins.") }, confirmButton = { TextButton(onClick = { dismissCheckIn(); page = "Calendar" }) { Text("Plan important time") } }, dismissButton = { TextButton(onClick = { dismissCheckIn() }) { Text("Not now") } })
                }
                Scaffold { padding ->
                    Column(Modifier.fillMaxSize().padding(padding).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text("RhythmDesk", style = MaterialTheme.typography.headlineMedium)
                        Text("Device mode: ${mode.label}", style = MaterialTheme.typography.labelLarge)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { page = "Preview" }) { Text("Timer") }
                            TextButton(onClick = { page = "Schedules" }) { Text("Schedules") }
                            TextButton(onClick = { page = "Discipline" }) { Text("Discipline") }
                            TextButton(onClick = { page = "Devices" }, contentPadding = PaddingValues(2.dp)) { Text("Mode") }
                            TextButton(onClick = { page = "Laptop" }, contentPadding = PaddingValues(2.dp)) { Text("Laptop") }
                            TextButton(onClick = { page = "Calendar" }, contentPadding = PaddingValues(2.dp)) { Text("Important Time") }
                        }
                        when (page) {
                            "Calendar" -> PhoneCalendarPanel(this@MainActivity) { requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), 2) }
                            "Laptop" -> LaptopRemotePanel(this@MainActivity, mode.laptopEnabled)
                            "Devices" -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Choose device mode", style = MaterialTheme.typography.headlineSmall)
                                Text("The mode controls whether new phone flows may start. Switching modes does not stop an existing timer. Phone and laptop features are experimental.")
                                DeviceMode.entries.forEach { option ->
                                    Row(Modifier.fillMaxWidth()) {
                                        RadioButton(selected = mode == option, onClick = { modeStore.save(option); mode = option; wake.refresh() })
                                        Column(Modifier.padding(top = 8.dp)) {
                                            Text(option.label, style = MaterialTheme.typography.titleSmall)
                                            Text(when (option) {
                                                DeviceMode.PHONE_ONLY -> "Run your schedule on this phone."
                                                DeviceMode.LAPTOP_REMOTE -> "Control your paired laptop from this phone."
                                                DeviceMode.BOTH -> "Run phone schedules and control your paired laptop."
                                            }, style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                                Text("Experimental phone Focus", style = MaterialTheme.typography.titleMedium)
                                var focusMinutes by remember { mutableIntStateOf(30) }
                                Text("Choose a duration. The overlay has a 20-question emergency exit. Android may still allow system navigation and calls. This has not been tested on a phone.", style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    listOf(15, 30, 60, 90).forEach { minutes ->
                                        FilterChip(selected = focusMinutes == minutes, onClick = { focusMinutes = minutes }, label = { Text("${minutes}m") })
                                    }
                                }
                                Button(enabled = mode.phoneEnabled, onClick = {
                                    if (!Settings.canDrawOverlays(this@MainActivity)) startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                                    else startForegroundService(Intent(this@MainActivity, FocusProtectionService::class.java).setAction(FocusProtectionService.START).putExtra(FocusProtectionService.MINUTES, focusMinutes))
                                }) { Text(if (!Settings.canDrawOverlays(this@MainActivity)) "Allow phone overlay" else "Start $focusMinutes-minute Focus preview") }
                                Text("Experimental strict break overlay", style = MaterialTheme.typography.titleMedium)
                                Text("During timed busy events and planned commitments, the blocking screen is hidden while the posture timer keeps running. Android may allow system navigation and calls. Not yet tested on a phone.", style = MaterialTheme.typography.bodySmall)
                                Button(enabled = mode.phoneEnabled || strictBreakOverlay, onClick = {
                                    if (!strictBreakOverlay && !Settings.canDrawOverlays(this@MainActivity)) startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                                    else { strictBreakOverlay = !strictBreakOverlay; getSharedPreferences("phone_protection", MODE_PRIVATE).edit().putBoolean("strict_breaks", strictBreakOverlay).apply() }
                                }) { Text(if (strictBreakOverlay) "Disable strict break overlay" else if (!Settings.canDrawOverlays(this@MainActivity)) "Allow overlay for breaks" else "Enable strict break overlay") }
                            }
                            "Discipline" -> Column(Modifier.weight(1f)) {
                                Text("Automatic Discipline preview", style = MaterialTheme.typography.titleMedium)
                                Text("Experimental overlay: timed commitments can provide access. It has not been tested on a phone.", style = MaterialTheme.typography.bodySmall)
                                Button(enabled = mode.phoneEnabled || disciplineEnabled, onClick = {
                                    when {
                                        !disciplineEnabled && !Settings.canDrawOverlays(this@MainActivity) -> startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                                        !disciplineEnabled && !wake.canSchedule() && Build.VERSION.SDK_INT >= 31 -> startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
                                        else -> {
                                            disciplineRuntime.setEnabled(!disciplineEnabled); disciplineEnabled = disciplineRuntime.enabled(); wake.refresh()
                                            if (disciplineEnabled && DisciplineWindows.active(DisciplineStore(this@MainActivity).load(), System.currentTimeMillis(), ZoneId.systemDefault(), disciplineRuntime.dismissed(System.currentTimeMillis())) != null) startForegroundService(Intent(this@MainActivity, FocusProtectionService::class.java))
                                        }
                                    }
                                }) { Text(if (disciplineEnabled) "Disable Discipline preview" else if (!Settings.canDrawOverlays(this@MainActivity)) "Allow overlay" else if (!wake.canSchedule()) "Allow alarms" else "Enable Discipline preview") }
                                DisciplineEditor(DisciplineStore(this@MainActivity), onChanged = {
                                    wake.refresh()
                                    if (disciplineRuntime.enabled() && mode.phoneEnabled && Settings.canDrawOverlays(this@MainActivity) && DisciplineWindows.active(DisciplineStore(this@MainActivity).load(), System.currentTimeMillis(), ZoneId.systemDefault(), disciplineRuntime.dismissed(System.currentTimeMillis())) != null) startForegroundService(Intent(this@MainActivity, FocusProtectionService::class.java))
                                })
                            }
                            "Schedules" -> Column(Modifier.weight(1f)) {
                                Text("Experimental automatic phone flows", style = MaterialTheme.typography.titleMedium)
                                Text(if (!wake.canSchedule()) "Exact-alarm access is needed for scheduled starts. Tap the button to open Android settings, then return and enable it." else if (wakeEnabled) "Automatic preview is enabled. Strict break overlays can be enabled in Mode." else "Disabled. Enable this to start saved flows at their scheduled times.", style = MaterialTheme.typography.bodySmall)
                                Row {
                                    Button(enabled = mode.phoneEnabled || wakeEnabled, onClick = {
                                        if (!wakeEnabled && !wake.canSchedule() && Build.VERSION.SDK_INT >= 31) {
                                            startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
                                        } else {
                                            wake.setEnabled(!wakeEnabled); wakeEnabled = wake.enabled(); command(PreviewTimerService.RECONCILE)
                                        }
                                    }) { Text(if (wakeEnabled) "Disable automatic preview" else if (!wake.canSchedule()) "Allow alarms" else "Enable automatic preview") }
                                }
                                ScheduleEditor(ScheduleStore(this@MainActivity), mode.phoneEnabled, onChanged = { wake.refresh(); if (wake.enabled() && wake.canSchedule()) command(PreviewTimerService.RECONCILE) }) { scheduleId ->
                                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                                startForegroundService(Intent(this@MainActivity, PreviewTimerService::class.java).setAction(PreviewTimerService.START_FLOW).putExtra(PreviewTimerService.SCHEDULE_ID, scheduleId))
                                page = "Preview"
                                }
                            }
                            else -> {
                                Text("Early preview", style = MaterialTheme.typography.titleMedium)
                                Text("Experimental preview: break timers and skip limits work. Optional Focus, Discipline, break overlays and calendar access have not been verified on a phone.")
                                val current = state
                                if (current == null) {
                                    if (!mode.phoneEnabled) Text("Choose Phone only or Phone and laptop mode to start a phone flow.")
                                    Button(enabled = mode.phoneEnabled, onClick = {
                                        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                                        command(PreviewTimerService.START)
                                    }) { Text("Start preview flow") }
                                } else {
                                    if (!mode.phoneEnabled) Text("This phone timer was already running when you changed modes. Stop it here when ready.")
                                    if (current.holdSince != null) {
                                        Text("Work timer held for ${if ("discipline" in current.holdOwners) "Discipline" else "important time"}. Its previous state will be restored when the window ends.")
                                        OutlinedButton(enabled = !PhoneProtectionPolicy.strictBreak(current, strictBreakOverlay && Settings.canDrawOverlays(this@MainActivity)), onClick = { command(PreviewTimerService.STOP) }) { Text("Stop preview") }
                                    } else {
                                    if (current.periodic.active != null) {
                                        val kind = current.periodic.active
                                        val options = if (kind == BreakKind.MEGA) current.schedule.megaBreak else current.schedule.longBreak
                                        val used = if (kind == BreakKind.MEGA) current.periodic.megaUsage else current.periodic.longUsage
                                        val actions = BreakPolicy.actions(options.policy(), used)
                                        Text(if (kind == BreakKind.MEGA) current.schedule.megaName else "Long break", style = MaterialTheme.typography.headlineSmall)
                                        val seconds = ((current.periodic.endAt!! - now).coerceAtLeast(0)) / 1000
                                        Text("%02d:%02d".format(seconds / 60, seconds % 60), style = MaterialTheme.typography.displayMedium)
                                        if (options.strict) Text("Strict break: ending early is disabled in this preview.")
                                        Row {
                                            OutlinedButton(enabled = actions.canDismissEarly, onClick = { command(PreviewTimerService.FINISH_BREAK) }) { Text("Done early") }
                                            OutlinedButton(enabled = actions.canSkip, onClick = { command(PreviewTimerService.SKIP) }) { Text("Skip") }
                                            OutlinedButton(enabled = !PhoneProtectionPolicy.strictBreak(current, strictBreakOverlay && Settings.canDrawOverlays(this@MainActivity)), onClick = { command(PreviewTimerService.STOP) }) { Text("Stop preview") }
                                        }
                                        if (actions.postponeMinutes.isNotEmpty()) {
                                            Text("Postpone")
                                            actions.postponeMinutes.sorted().chunked(4).forEach { group -> Row { group.forEach { minutes -> TextButton(onClick = { command(PreviewTimerService.POSTPONE, minutes) }) { Text("${minutes}m") } } } }
                                        }
                                    } else {
                                    Text(current.current.displayLabel(), style = MaterialTheme.typography.headlineSmall)
                                    val seconds = PhoneFlowEngine.remaining(current, now) / 1000
                                    Text("%02d:%02d".format(seconds / 60, seconds % 60), style = MaterialTheme.typography.displayMedium)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(enabled = current.paused || !PhoneProtectionPolicy.strictBreak(current, strictBreakOverlay && Settings.canDrawOverlays(this@MainActivity)), onClick = { command(if (current.paused) PreviewTimerService.RESUME else PreviewTimerService.PAUSE) }) { Text(if (current.paused) "Resume" else "Pause") }
                                        OutlinedButton(enabled = !(current.current.kind == ActivityKind.SHORT_BREAK && current.schedule.shortBreak.strict), onClick = { command(PreviewTimerService.RESTART) }) { Text("Restart") }
                                        OutlinedButton(enabled = !PhoneProtectionPolicy.strictBreak(current, strictBreakOverlay && Settings.canDrawOverlays(this@MainActivity)), onClick = { command(PreviewTimerService.STOP) }) { Text("Stop") }
                                    }
                                    if (current.periodic.pending != null) {
                                        val kind = current.periodic.pending
                                        val options = if (kind == BreakKind.MEGA) current.schedule.megaBreak else current.schedule.longBreak
                                        val used = if (kind == BreakKind.MEGA) current.periodic.megaUsage else current.periodic.longUsage
                                        Text("${if (kind == BreakKind.MEGA) current.schedule.megaName else "Long break"} postponed")
                                        OutlinedButton(enabled = BreakPolicy.actions(options.policy(), used).canSkip, onClick = { command(PreviewTimerService.SKIP) }) { Text("Skip pending break") }
                                    } else if (current.pendingShort != null) {
                                        Text("Short break postponed")
                                        OutlinedButton(enabled = ShortBreakActions.skipPending(current) is PhoneFlowResult.Applied, onClick = { command(PreviewTimerService.SKIP) }) { Text("Skip pending break") }
                                    } else {
                                        val skipResult = PhoneFlowEngine.skip(current, now, ZoneId.systemDefault())
                                        OutlinedButton(enabled = skipResult is PhoneFlowResult.Applied, onClick = { command(PreviewTimerService.SKIP) }) { Text("Skip activity") }
                                        if (skipResult is PhoneFlowResult.Denied) Text(skipResult.reason, style = MaterialTheme.typography.bodySmall)
                                    }
                                    if (current.current.kind == ActivityKind.SHORT_BREAK && current.pendingShort == null) {
                                        val allowed = BreakPolicy.actions(current.schedule.shortBreak.policy(), BreakUsage(current.shortSkips, current.shortPostpones)).postponeMinutes
                                        allowed.sorted().chunked(4).forEach { group -> Row { group.forEach { minutes -> TextButton(onClick = { command(PreviewTimerService.POSTPONE, minutes) }) { Text("${minutes}m") } } } }
                                    }
                                    }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
