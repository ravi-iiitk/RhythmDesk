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
        if (!granted) { events = emptyList(); return@LaunchedEffect }
        while (true) {
            val now = System.currentTimeMillis()
            val result = withContext(Dispatchers.IO) { runCatching { DeviceCalendar(context).load(now, now + 2 * 24 * 60 * 60_000L) } }
            result.onSuccess { events = it; error = null }.onFailure { events = emptyList(); error = "Could not read calendars on this phone." }
            delay(5 * 60_000L)
        }
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Important Time", style = MaterialTheme.typography.headlineSmall)
        Text("Plan today", style = MaterialTheme.typography.titleMedium)
        Text("Plan interviews, important calls or timed assignments before Focus starts. Access lasts only for the planned time.")
        Row(Modifier.horizontalScroll(rememberScrollState())) { PhoneCommitmentReason.entries.forEach { option -> FilterChip(selected = option == reason, onClick = { reason = option }, label = { Text(option.label) }, modifier = Modifier.padding(end = 4.dp)) } }
        OutlinedTextField(startText, { startText = it }, label = { Text("Start today (HH:mm)") }, singleLine = true)
        OutlinedTextField(endText, { endText = it }, label = { Text("End (HH:mm)") }, singleLine = true)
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
        Text("Read-only Google calendars synced to this phone. RhythmDesk rereads the phone calendar every five minutes; Google account sync timing is controlled by Android. Timed busy events temporarily release experimental Focus and Discipline overlays.")
        if (!granted) Button(onClick = requestPermission) { Text("Allow calendar access") }
        else {
            OutlinedButton(onClick = { refresh++ }) { Text("Refresh") }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (events.isEmpty() && error == null) Text("No events found in visible Google calendars for the next two days.")
            events.groupBy { it.account }.toSortedMap().forEach { (account, rows) ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(account, style = MaterialTheme.typography.titleMedium)
                        rows.forEach { event ->
                            HorizontalDivider()
                            Text(event.title, style = MaterialTheme.typography.titleSmall)
                            Text("${format(event.start)} – ${format(event.end)}", style = MaterialTheme.typography.bodySmall)
                            Text(if (event.isEligible()) "Timed busy event" else "Does not qualify for access", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

private fun format(time: Long): String = DateTimeFormatter.ofPattern("EEE, MMM d · h:mm a").format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()))
