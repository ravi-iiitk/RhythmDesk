package app.rhythmdesk.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import android.app.DatePickerDialog
import java.time.LocalDate
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.LocalTime
import java.util.UUID

/** Session editing is deliberately labelled as planning until phone protection is wired up. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DisciplineEditor(store: DisciplineStore, automaticSettings: @Composable () -> Unit, onChanged: () -> Unit) {
    var rules by remember { mutableStateOf(store.load()) }
    var editing by remember { mutableStateOf<DisciplineRule?>(null) }
    var showingEditor by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<DisciplineRule?>(null) }
    fun refresh() { rules = store.load(); onChanged() }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Discipline sessions", style = MaterialTheme.typography.headlineSmall)
        LaptopDisciplinePanel(LocalContext.current)
        Text("Phone sessions", style = MaterialTheme.typography.titleLarge)
        Text("Create separate time away from your phone. Laptop sessions are shown above for reference only.", color = SoftText, style = MaterialTheme.typography.bodyMedium)
        Button(onClick = { editing = null; showingEditor = true }) { Text("Add session") }
        if (rules.isEmpty()) Text("No phone sessions yet.")
        rules.forEach { rule ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(rule.name, style = MaterialTheme.typography.titleMedium)
                    Text("${rule.start} – ${rule.end}${if (rule.end < rule.start) " (next day)" else ""} · ${if (rule.strict) "Strict" else "Flexible"}")
                    Text(if (rule.dates.isNotEmpty()) rule.dates.sorted().joinToString() else if (rule.days.isEmpty()) "Every day" else rule.days.sorted().joinToString { listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")[it] })
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { editing = rule; showingEditor = true }) { Text("Edit") }
                        OutlinedButton(onClick = { store.upsert(rule.copy(enabled = !rule.enabled)); refresh() }) { Text(if (rule.enabled) "Disable" else "Enable") }
                        OutlinedButton(onClick = { deleting = rule }) { Text("Delete") }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        automaticSettings()
        Spacer(Modifier.height(16.dp))
    }
    deleting?.let { rule ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete ${rule.name}?") }, text = { Text("This removes the saved session.") }, confirmButton = { TextButton(onClick = { store.delete(rule.id); refresh(); deleting = null }) { Text("Delete") } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } })
    }
    if (showingEditor) DisciplineEditorDialog(editing, onDismiss = { showingEditor = false }, onSave = { rule -> store.upsert(rule); refresh(); showingEditor = false })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DisciplineEditorDialog(original: DisciplineRule?, onDismiss: () -> Unit, onSave: (DisciplineRule) -> Unit) {
    var name by remember { mutableStateOf(original?.name ?: "") }
    var start by remember { mutableStateOf(original?.start?.toString() ?: "22:00") }
    var end by remember { mutableStateOf(original?.end?.toString() ?: "07:00") }
    var strict by remember { mutableStateOf(original?.strict ?: true) }
    var days by remember { mutableStateOf(original?.days ?: emptySet()) }
    var dates by remember { mutableStateOf(original?.dates ?: emptySet()) }
    var specificDates by remember { mutableStateOf(original?.dates?.isNotEmpty() == true) }
    val context = LocalContext.current
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val dirty = name != (original?.name ?: "") || start != (original?.start?.toString() ?: "22:00") || end != (original?.end?.toString() ?: "07:00") || strict != (original?.strict ?: true) || days != (original?.days ?: emptySet<Int>()) || dates != (original?.dates ?: emptySet<LocalDate>()) || specificDates != (original?.dates?.isNotEmpty() == true)
    fun requestClose() { if (dirty) confirmDiscard = true else onDismiss() }
    if (confirmDiscard) AlertDialog(onDismissRequest = { confirmDiscard = false }, title = { Text("Discard changes?") }, text = { Text("Your session changes haven't been saved.") }, confirmButton = { TextButton(onClick = onDismiss) { Text("Discard") } }, dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Keep editing") } })
    val timing = disciplineTiming(start, end)
    Dialog(onDismissRequest = { requestClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(if (original == null) "Add session" else "Edit session", style = MaterialTheme.typography.headlineSmall)
                    TextButton(onClick = { requestClose() }) { Text("Cancel") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Session name") }, singleLine = true)
                TimePickerField("Start time", start) { start = it }
                TimePickerField("End time", end) { end = it }
                Row { Checkbox(strict, { strict = it }); Text("Strict") }
                if (timing != null && (timing.nextDay || timing.minutes > 60)) {
                    val duration = listOfNotNull(if (timing.minutes >= 60) "${timing.minutes / 60} hr" else null, if (timing.minutes % 60 > 0) "${timing.minutes % 60} min" else null).joinToString(" ")
                    Card(colors = CardDefaults.cardColors(containerColor = if (timing.nextDay) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer)) {
                        Column(Modifier.padding(12.dp)) {
                            Text(if (timing.nextDay) "⚠ Ends the next day" else "⚠ Long Discipline session", style = MaterialTheme.typography.titleMedium)
                            Text("$start to $end${if (timing.nextDay) " the next day" else ""} · $duration. Check the times carefully.")
                            if (strict) Text("The strict overlay stays for the session unless you use emergency access.")
                        }
                    }
                }
                Text("Repeat", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !specificDates, onClick = { specificDates = false }, label = { Text("Every week") })
                    FilterChip(selected = specificDates, onClick = { specificDates = true }, label = { Text("Specific dates") })
                }
                if (!specificDates) {
                    Text("Start days (none selected means every day)", style = MaterialTheme.typography.bodySmall, color = SoftText)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { (0..6).forEach { day -> FilterChip(selected = day in days, onClick = { days = if (day in days) days - day else days + day }, label = { Text(listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")[day]) }) } }
                } else {
                    Text("Choose the dates on which the session starts.", style = MaterialTheme.typography.bodySmall, color = SoftText)
                    OutlinedButton(onClick = {
                        val initial = LocalDate.now()
                        DatePickerDialog(context, { _, year, month, day -> dates = dates + LocalDate.of(year, month + 1, day) }, initial.year, initial.monthValue - 1, initial.dayOfMonth).show()
                    }) { Text("Add date") }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { dates.sorted().forEach { date -> InputChip(selected = false, onClick = { dates = dates - date }, label = { Text("$date  ×") }) } }
                }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp)) }
                Button(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), onClick = {
            val startTime = runCatching { LocalTime.parse(start.trim()) }.getOrNull()
            val endTime = runCatching { LocalTime.parse(end.trim()) }.getOrNull()
            when {
                name.isBlank() -> error = "Enter a session name."
                startTime == null || endTime == null -> error = "Enter times like 22:00 and 07:00."
                startTime == endTime -> error = "Start and end must be different."
                specificDates && dates.isEmpty() -> error = "Select at least one start date."
                else -> onSave(DisciplineRule(original?.id ?: UUID.randomUUID().toString(), name.trim(), startTime, endTime, strict, original?.enabled ?: true, if (specificDates) emptySet() else days, if (specificDates) dates else emptySet()))
            }
                }) { Text("Save session") }
            }
        }
    }
}
