package app.rhythmdesk.mobile

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.LocalTime
import java.time.format.DateTimeFormatter

@Composable
fun PhoneCalendarPanel(context: Context, requestPermission: () -> Unit) {
    var events by remember { mutableStateOf<List<PhoneCalendarEvent>>(emptyList()) }
    var accounts by remember { mutableStateOf<List<String>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var checkingPermission by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val plannedStore = remember { PlannedPhoneAccess(context) }
    var commitments by remember { mutableStateOf(plannedStore.list(System.currentTimeMillis())) }
    var reason by remember { mutableStateOf(PhoneCommitmentReason.INTERVIEW) }
    var startText by remember { mutableStateOf("") }
    var endText by remember { mutableStateOf("") }
    var planError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { while (true) { checkingPermission = System.currentTimeMillis(); delay(1000) } }
    val granted = remember(checkingPermission) { context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED }
    LaunchedEffect(granted, refresh) {
        if (!granted) { events = emptyList(); accounts = emptyList(); return@LaunchedEffect }
        while (true) {
            val now = System.currentTimeMillis()
            val result = withContext(Dispatchers.IO) { runCatching { DeviceCalendar(context).let { it.accounts() to it.load(now, now + 2 * 24 * 60 * 60_000L) } } }
            result.onSuccess { (names, rows) -> accounts = names; events = rows; error = null }.onFailure { events = emptyList(); accounts = emptyList(); error = "Could not read calendars on this phone." }
            delay(5 * 60_000L)
        }
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Important Time", style = MaterialTheme.typography.headlineSmall)
        Text("Plan today", style = MaterialTheme.typography.titleMedium)
        Text("Plan a call, interview or assignment before a strict session starts. Your posture timer keeps running.", color = SoftText, style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.horizontalScroll(rememberScrollState())) { PhoneCommitmentReason.entries.forEach { option -> FilterChip(selected = option == reason, onClick = { reason = option }, label = { Text(option.label) }, modifier = Modifier.padding(end = 4.dp)) } }
        TimePickerField("Start today", startText) { startText = it }
        TimePickerField("End time", endText) { endText = it }
        val runtime = DisciplineRuntimeStore(context)
        val disciplineActive = runtime.enabled() && DisciplineWindows.active(DisciplineStore(context).load(), checkingPermission, ZoneId.systemDefault(), runtime.dismissed(checkingPermission)) != null
        val flow = PhoneFlowStateStore(context).load()
        val strictBreak = when (flow?.periodic?.active) { BreakKind.LONG -> flow.schedule.longBreak.strict; BreakKind.MEGA -> flow.schedule.megaBreak.strict; else -> flow?.current?.kind == ActivityKind.SHORT_BREAK && flow.schedule.shortBreak.strict }
        val focusActive = context.getSharedPreferences("manual_focus", Context.MODE_PRIVATE).getLong("endsAt", 0) > checkingPermission || disciplineActive || strictBreak
        Button(enabled = !focusActive, onClick = {
            val result = runCatching {
                val zone = ZoneId.systemDefault()
                val now = System.currentTimeMillis()
                val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
                val start = LocalTime.parse(startText.trim())
                val end = LocalTime.parse(endText.trim())
                require(start != end) { "Start and end must be different." }
                val endDate = if (end < start) today.plusDays(1) else today
                plannedStore.add(reason, today.atTime(start).atZone(zone).toInstant().toEpochMilli(), endDate.atTime(end).atZone(zone).toInstant().toEpochMilli(), now, zone)
            }
            result.onSuccess { commitments = plannedStore.list(System.currentTimeMillis()); startText = ""; endText = ""; planError = null }.onFailure { planError = "Enter valid times in 24-hour HH:mm format, starting today and ending in the future." }
        }) { Text("Add commitment") }
        if (focusActive) Text("Planning is unavailable while Focus, Discipline or a strict break is active.", style = MaterialTheme.typography.bodySmall)
        planError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        commitments.filter { it.end > checkingPermission }.forEach { item ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${item.reason.label} · ${format(item.start)} – ${format(item.end)}", Modifier.weight(1f))
                TextButton(enabled = !focusActive, onClick = { runCatching { plannedStore.remove(item.id, System.currentTimeMillis()); commitments = plannedStore.list(System.currentTimeMillis()) }.onFailure { planError = "Could not remove the commitment." } }) { Text("Remove") }
            }
        }
        HorizontalDivider()
        Text("Google Calendar", style = MaterialTheme.typography.titleMedium)
        Text("Timed busy events provide access during the event. Your posture routine continues. Calendars are read from this phone every five minutes.", color = SoftText, style = MaterialTheme.typography.bodyMedium)
        if (!granted) Button(onClick = requestPermission) { Text("Allow calendar access") }
        else {
            OutlinedButton(onClick = { refresh++ }) { Text("Refresh") }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (accounts.isEmpty() && error == null) Text("No visible Google calendars found on this phone.")
            val colors = listOf(Color(0xFF4B668B), Color(0xFF676190), Color(0xFF416F68), Color(0xFF85604E))
            val grouped = events.groupBy { it.account }
            accounts.forEachIndexed { index, account ->
                val rows = grouped[account].orEmpty()
                Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = Panel, border = androidx.compose.foundation.BorderStroke(1.dp, Outline)) {
                    Column {
                        Surface(color = colors[index % colors.size]) {
                            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                                Text("GOOGLE ACCOUNT", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = .8f))
                                Text(account, style = MaterialTheme.typography.titleSmall, color = Color.White)
                            }
                        }
                        if (rows.isEmpty()) Text("No upcoming events in the next two days.", Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall, color = SoftText)
                        rows.forEach { event ->
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(event.title, style = MaterialTheme.typography.titleSmall)
                                Text("${format(event.start)} – ${format(event.end)}", style = MaterialTheme.typography.bodySmall, color = SoftText)
                                Text(if (event.isEligible()) "Access during event" else "No access", style = MaterialTheme.typography.labelSmall, color = if (event.isEligible()) Mint else SoftText)
                            }
                            if (event != rows.last()) HorizontalDivider(color = Outline)
                        }
                    }
                }
            }
        }
    }
}

private fun format(time: Long): String = DateTimeFormatter.ofPattern("EEE, MMM d · h:mm a").format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()))
