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
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.LocalTime
import java.time.LocalDate
import android.app.DatePickerDialog
import java.time.format.DateTimeFormatter

@Composable
fun PhoneCalendarPanel(context: Context, requestPermission: () -> Unit) {
    var events by remember { mutableStateOf<List<PhoneCalendarEvent>>(emptyList()) }
    var accounts by remember { mutableStateOf<List<String>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val selectionStore = remember { SelectedCalendarAccounts(context) }
    var selectedAccounts by remember { mutableStateOf(selectionStore.load()) }
    var selectionChangedAt by remember { mutableLongStateOf(0L) }
    var checkingPermission by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val plannedStore = remember { PlannedPhoneAccess(context) }
    var commitments by remember { mutableStateOf(plannedStore.list(System.currentTimeMillis())) }
    var reason by remember { mutableStateOf(PhoneCommitmentReason.INTERVIEW) }
    var startText by remember { mutableStateOf("") }
    var endText by remember { mutableStateOf("") }
    var startDate by remember { mutableStateOf(LocalDate.now()) }
    var endDate by remember { mutableStateOf(LocalDate.now()) }
    var planError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { while (true) { checkingPermission = System.currentTimeMillis(); delay(1000) } }
    val granted = remember(checkingPermission) { context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED }
    LaunchedEffect(granted, refresh) {
        if (!granted) { events = emptyList(); accounts = emptyList(); return@LaunchedEffect }
        while (true) {
            val now = maxOf(System.currentTimeMillis(), selectionChangedAt + 1)
            val result = withContext(Dispatchers.IO) { runCatching { DeviceCalendar(context).let { it.accounts() to it.load(now, now + 2 * 24 * 60 * 60_000L) } } }
            result.onSuccess { (names, rows) -> accounts = names; events = rows.filter { it.account in selectedAccounts }; PhoneCalendarSnapshots.update(rows, now, System.currentTimeMillis()); error = null }.onFailure { events = emptyList(); accounts = emptyList(); error = "Could not read calendars on this phone." }
            delay(5 * 60_000L)
        }
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Important Time", style = MaterialTheme.typography.headlineSmall)
        Text("Plan important time", style = MaterialTheme.typography.titleMedium)
        Text("Plan a call, interview or assignment before a strict session starts. Your posture timer keeps running.", color = SoftText, style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.horizontalScroll(rememberScrollState())) { PhoneCommitmentReason.entries.forEach { option -> FilterChip(selected = option == reason, onClick = { reason = option }, label = { Text(option.label) }, modifier = Modifier.padding(end = 4.dp)) } }
        fun chooseDate(date: LocalDate, onSelect: (LocalDate) -> Unit) {
            DatePickerDialog(context, { _, year, month, day -> onSelect(LocalDate.of(year, month + 1, day)) }, date.year, date.monthValue - 1, date.dayOfMonth).show()
        }
        OutlinedButton(onClick = { chooseDate(startDate) { selected -> startDate = selected; if (endDate < selected) endDate = selected } }, modifier = Modifier.fillMaxWidth()) { Text("Start date · $startDate") }
        TimePickerField("Start time", startText) { startText = it }
        OutlinedButton(onClick = { chooseDate(endDate) { endDate = it } }, modifier = Modifier.fillMaxWidth()) { Text("End date · $endDate") }
        TimePickerField("End time", endText) { endText = it }
        val planningRestriction = runCatching { plannedStore.ensureEditable(checkingPermission) }.exceptionOrNull()?.message
        val focusActive = planningRestriction != null
        Button(enabled = !focusActive, onClick = {
            val result = runCatching {
                val zone = ZoneId.systemDefault()
                val now = System.currentTimeMillis()
                val start = LocalTime.parse(startText.trim())
                val end = LocalTime.parse(endText.trim())
                plannedStore.add(reason, startDate.atTime(start).atZone(zone).toInstant().toEpochMilli(), endDate.atTime(end).atZone(zone).toInstant().toEpochMilli(), now, zone)
            }
            result.onSuccess { commitments = plannedStore.list(System.currentTimeMillis()); startText = ""; endText = ""; planError = null }.onFailure { planError = "Choose a start date of today or later and an end after the start and current time." }
        }) { Text("Add commitment") }
        if (focusActive) Text(planningRestriction ?: "Planning is unavailable during this session.", style = MaterialTheme.typography.bodySmall)
        planError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        commitments.filter { it.end > checkingPermission }.forEach { item ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${item.reason.label} · ${format(item.start)} – ${format(item.end)}", Modifier.weight(1f))
                TextButton(enabled = !focusActive, onClick = { runCatching { plannedStore.remove(item.id, System.currentTimeMillis()); commitments = plannedStore.list(System.currentTimeMillis()) }.onFailure { planError = "Could not remove the commitment." } }) { Text("Remove") }
            }
        }
        HorizontalDivider()
        Text("Google Calendar", style = MaterialTheme.typography.titleMedium)
        Text("Choose which phone accounts RhythmDesk can use. Only selected accounts' timed busy events provide access; your posture routine continues. Calendar events refresh every five minutes.", color = SoftText, style = MaterialTheme.typography.bodyMedium)
        Text("Calendar access from a paired laptop is managed separately on the laptop.", color = SoftText, style = MaterialTheme.typography.bodySmall)
        if (!granted) Button(onClick = requestPermission) { Text("Allow calendar access") }
        else {
            OutlinedButton(onClick = { refresh++ }) { Text("Refresh") }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (accounts.isEmpty() && error == null) Text("No visible Google calendars found on this phone.")
            if (accounts.isNotEmpty()) Text("${accounts.count { it in selectedAccounts }} of ${accounts.size} accounts selected. New accounts are off until you choose them.", color = SoftText, style = MaterialTheme.typography.bodySmall)
            val colors = listOf(Color(0xFF4B668B), Color(0xFF676190), Color(0xFF416F68), Color(0xFF85604E))
            val grouped = events.groupBy { it.account }
            accounts.forEachIndexed { index, account ->
                val rows = grouped[account].orEmpty()
                Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = Panel, border = androidx.compose.foundation.BorderStroke(1.dp, Outline)) {
                    Column {
                        val selected = account in selectedAccounts
                        Surface(color = if (selected) colors[index % colors.size] else PanelRaised) {
                            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("GOOGLE ACCOUNT", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = .8f))
                                    Text(account, style = MaterialTheme.typography.titleSmall, color = Color.White)
                                }
                                Switch(checked = selected, onCheckedChange = { enabled ->
                                    runCatching { selectionStore.setSelected(account, enabled) }.onSuccess { next ->
                                        selectedAccounts = next
                                        selectionChangedAt = System.currentTimeMillis()
                                        PhoneCalendarSnapshots.restrictTo(next, selectionChangedAt)
                                        events = events.filter { it.account in next }
                                        error = null
                                        refresh++
                                    }.onFailure { error = "Could not save account selection. Please try again." }
                                }, modifier = Modifier.semantics { contentDescription = "Use $account in RhythmDesk" })
                            }
                        }
                        if (!selected) Text("Not used by RhythmDesk. Turn on to include its events.", Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall, color = SoftText)
                        else if (rows.isEmpty()) Text("No upcoming events in the next two days.", Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall, color = SoftText)
                        if (selected) rows.forEach { event ->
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
