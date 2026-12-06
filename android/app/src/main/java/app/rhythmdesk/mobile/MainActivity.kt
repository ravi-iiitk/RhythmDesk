package app.rhythmdesk.mobile

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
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
        fun command(action: String, minutes: Int = 0, name: String? = null) {
            val intent = Intent(this, PreviewTimerService::class.java).setAction(action)
            if (minutes > 0) intent.putExtra(PreviewTimerService.MINUTES, minutes)
            if (name != null) intent.putExtra(PreviewTimerService.REST_NAME, name)
            startForegroundService(intent)
        }
        // On reopening after the OS stopped the service, reconcile the saved deadline.
        wake.refresh()
        if (wake.enabled() && wake.canSchedule()) command(PreviewTimerService.RECONCILE)
        else if (store.load() != null) command(PreviewTimerService.START)
        if (getSharedPreferences("manual_focus", MODE_PRIVATE).getLong("endsAt", 0) > System.currentTimeMillis() && Settings.canDrawOverlays(this)) startForegroundService(Intent(this, FocusProtectionService::class.java))
        else if (disciplineRuntime.enabled() && modeStore.load().phoneEnabled && Settings.canDrawOverlays(this) && DisciplineWindows.active(DisciplineStore(this).load(), System.currentTimeMillis(), ZoneId.systemDefault(), disciplineRuntime.dismissed(System.currentTimeMillis())) != null) startForegroundService(Intent(this, FocusProtectionService::class.java))
        setContent {
            RhythmTheme {
                var state by remember { mutableStateOf(store.load()) }
                var page by remember { mutableStateOf("Preview") }
                BackHandler(enabled = page != "Preview") { page = if (page in listOf("Devices", "Laptop", "ActivityLog", "Settings")) "More" else "Preview" }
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
                DisposableEffect(state != null && (state?.paused != true || state?.periodic?.active != null) && state?.holdSince == null) {
                    val keepAwake = state != null && (state?.paused != true || state?.periodic?.active != null) && state?.holdSince == null
                    if (keepAwake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                }
                if (showCheckIn) {
                    fun dismissCheckIn() { checkInPrefs.edit().putString("day", LocalDate.now().toString()).apply(); showCheckIn = false }
                    AlertDialog(onDismissRequest = { dismissCheckIn() }, title = { Text("Anything important today?") }, text = { Text("Plan an interview, important call or timed assignment before Focus begins.") }, confirmButton = { TextButton(onClick = { dismissCheckIn(); page = "Calendar" }) { Text("Plan important time") } }, dismissButton = { TextButton(onClick = { dismissCheckIn() }) { Text("Not now") } })
                }
                Scaffold(containerColor = Ink, bottomBar = { RhythmNavigation(page) { page = it } }) { padding ->
                    Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Image(painterResource(R.drawable.rhythmdesk_logo), contentDescription = null, modifier = Modifier.size(40.dp))
                            Spacer(Modifier.width(10.dp))
                            Text("RhythmDesk", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                            if (page in listOf("Devices", "Laptop", "ActivityLog", "Settings")) TextButton(onClick = { page = "More" }) { Text("‹  All tools") }
                        }
                        when (page) {
                            "More" -> MoreScreen { page = it }
                            "Calendar" -> PhoneCalendarPanel(this@MainActivity) { requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), 2) }
                            "ActivityLog" -> PhoneActivityLogPanel(this@MainActivity)
                            "Settings" -> PhoneSettingsPanel(this@MainActivity)
                            "Laptop" -> LaptopRemotePanel(this@MainActivity, mode.laptopEnabled) { page = "Devices" }
                            "Devices" -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Device mode", style = MaterialTheme.typography.headlineMedium)
                                Text("Choose where RhythmDesk runs. An existing phone timer keeps running if you change modes.", style = MaterialTheme.typography.bodyMedium, color = SoftText)
                                DeviceMode.entries.forEach { option ->
                                    Surface(onClick = { modeStore.save(option); mode = option; wake.refresh(); if (wake.enabled() && wake.canSchedule()) command(PreviewTimerService.RECONCILE) }, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = if (mode == option) PanelRaised else Panel, border = androidx.compose.foundation.BorderStroke(1.dp, if (mode == option) Mint else Outline)) {
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                        RadioButton(selected = mode == option, onClick = null)
                                        Column(Modifier.padding(vertical = 12.dp)) {
                                            Text(option.label, style = MaterialTheme.typography.titleSmall)
                                            Text(when (option) {
                                                DeviceMode.PHONE_ONLY -> "Run your schedule on this phone."
                                                DeviceMode.LAPTOP_REMOTE -> "Control your paired laptop from this phone."
                                                DeviceMode.BOTH -> "Run phone schedules and control your paired laptop."
                                            }, style = MaterialTheme.typography.bodySmall, color = SoftText)
                                        }
                                    }
                                    }
                                }
                                Text("Experimental phone Focus", style = MaterialTheme.typography.titleMedium)
                                var focusMinutes by remember { mutableIntStateOf(30) }
                                var focusMode by remember { mutableStateOf("strict") }
                                Text("Choose a duration. The overlay has a 20-question emergency exit. Android may still allow system navigation and calls. This has not been tested on a phone.", style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    listOf(15, 30, 60, 90).forEach { minutes ->
                                        FilterChip(selected = focusMinutes == minutes, onClick = { focusMinutes = minutes }, label = { Text("${minutes}m") })
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    listOf("strict", "semi-strict").forEach { option -> FilterChip(selected = focusMode == option, onClick = { focusMode = option }, label = { Text(if (option == "strict") "Strict" else "Semi-strict") }) }
                                }
                                Text(if (focusMode == "strict") "Break skip and postponement are blocked during Focus." else "Configured break skip and postponement remain available during Focus.", style = MaterialTheme.typography.bodySmall)
                                Button(enabled = mode.phoneEnabled, onClick = {
                                    if (!Settings.canDrawOverlays(this@MainActivity)) startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                                    else startForegroundService(Intent(this@MainActivity, FocusProtectionService::class.java).setAction(FocusProtectionService.START).putExtra(FocusProtectionService.MINUTES, focusMinutes).putExtra(FocusProtectionService.MODE, focusMode))
                                }) { Text(if (!Settings.canDrawOverlays(this@MainActivity)) "Allow phone overlay" else "Start $focusMinutes-minute Focus preview") }
                                Text("Experimental strict break and transition overlays", style = MaterialTheme.typography.titleMedium)
                                Text("During timed busy events and planned commitments, the blocking screen is hidden while the posture timer keeps running. Android may allow system navigation and calls. Not yet tested on a phone.", style = MaterialTheme.typography.bodySmall)
                                val activeProtectionRequired = state?.let { it.manualRest?.strict == true || ScheduleCatalog.needsProtection(it.schedule) } == true || FocusProtectionService.overlayShowing
                                Button(enabled = (mode.phoneEnabled || strictBreakOverlay) && (!strictBreakOverlay || !activeProtectionRequired), onClick = {
                                    if (!strictBreakOverlay && !Settings.canDrawOverlays(this@MainActivity)) startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                                    else { strictBreakOverlay = !strictBreakOverlay; getSharedPreferences("phone_protection", MODE_PRIVATE).edit().putBoolean("strict_breaks", strictBreakOverlay).apply(); wake.refresh(); if (wake.enabled() && wake.canSchedule()) command(PreviewTimerService.RECONCILE) }
                                }) { Text(if (strictBreakOverlay) "Disable strict overlays" else if (!Settings.canDrawOverlays(this@MainActivity)) "Allow strict overlays" else "Enable strict overlays") }
                                if (strictBreakOverlay && activeProtectionRequired) Text("Stop the current schedule or protected rest before disabling overlays.", style = MaterialTheme.typography.bodySmall, color = SoftText)
                            }
                            "Discipline" -> Column(Modifier.weight(1f)) {
                                DisciplineEditor(DisciplineStore(this@MainActivity), automaticSettings = {
                                Surface(color = Panel, shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp)) { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Phone Discipline protection · experimental", style = MaterialTheme.typography.titleMedium)
                                Text("Controls automatic protection for phone sessions only. Laptop sessions remain read-only. Timed commitments can provide access.", style = MaterialTheme.typography.bodySmall)
                                Button(enabled = mode.phoneEnabled || disciplineEnabled, onClick = {
                                    when {
                                        !disciplineEnabled && !Settings.canDrawOverlays(this@MainActivity) -> startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                                        !disciplineEnabled && !wake.canSchedule() && Build.VERSION.SDK_INT >= 31 -> startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
                                        else -> {
                                            disciplineRuntime.setEnabled(!disciplineEnabled); disciplineEnabled = disciplineRuntime.enabled(); wake.refresh()
                                            if (disciplineEnabled && DisciplineWindows.active(DisciplineStore(this@MainActivity).load(), System.currentTimeMillis(), ZoneId.systemDefault(), disciplineRuntime.dismissed(System.currentTimeMillis())) != null) startForegroundService(Intent(this@MainActivity, FocusProtectionService::class.java))
                                        }
                                    }
                                }) { Text(if (disciplineEnabled) "Disable phone protection" else if (!Settings.canDrawOverlays(this@MainActivity)) "Allow overlay" else if (!wake.canSchedule()) "Allow alarms" else "Enable phone protection") }
                                } }
                                }, onChanged = {
                                    wake.refresh()
                                    if (disciplineRuntime.enabled() && mode.phoneEnabled && Settings.canDrawOverlays(this@MainActivity) && DisciplineWindows.active(DisciplineStore(this@MainActivity).load(), System.currentTimeMillis(), ZoneId.systemDefault(), disciplineRuntime.dismissed(System.currentTimeMillis())) != null) startForegroundService(Intent(this@MainActivity, FocusProtectionService::class.java))
                                })
                            }
                            "Schedules" -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("Schedules", style = MaterialTheme.typography.headlineMedium)
                                ScheduleEditor(ScheduleStore(this@MainActivity), mode.phoneEnabled, onChanged = { wake.refresh(); if (wake.enabled() && wake.canSchedule()) command(PreviewTimerService.RECONCILE) }, automaticSettings = {
                                Surface(color = Panel, shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp)) {
                                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Automatic schedule starts", style = MaterialTheme.typography.titleMedium)
                                Text(if (!wake.canSchedule()) "Allow exact alarms in Android settings, then return and enable automatic starts." else if (wakeEnabled) "Enabled. Eligible phone and laptop schedules start at their configured times. Strict schedules also need strict overlays enabled in Device mode." else "Enable to run eligible phone and laptop schedules at their configured times.", style = MaterialTheme.typography.bodySmall)
                                Row {
                                    Button(enabled = mode.phoneEnabled || wakeEnabled, onClick = {
                                        if (!wakeEnabled && !wake.canSchedule() && Build.VERSION.SDK_INT >= 31) {
                                            startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
                                        } else {
                                            wake.setEnabled(!wakeEnabled); wakeEnabled = wake.enabled(); command(PreviewTimerService.RECONCILE)
                                        }
                                    }) { Text(if (wakeEnabled) "Disable automatic starts" else if (!wake.canSchedule()) "Allow alarms" else "Enable automatic starts") }
                                }
                                }
                                }
                                }) { scheduleId ->
                                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                                startForegroundService(Intent(this@MainActivity, PreviewTimerService::class.java).setAction(PreviewTimerService.START_FLOW).putExtra(PreviewTimerService.SCHEDULE_ID, scheduleId))
                                page = "Preview"
                                }
                            }
                            else -> HomeDashboard(state, now, mode, strictBreakOverlay && Settings.canDrawOverlays(this@MainActivity), onCommand = { action, minutes -> command(action, minutes) }, onRest = { action, minutes, name -> command(action, minutes, name) }, onNavigate = { page = it }, onStart = {
                                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                                command(PreviewTimerService.START)
                            })
                        }
                    }
                }
            }
        }
    }
}
