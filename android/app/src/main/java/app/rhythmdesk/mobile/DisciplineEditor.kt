package app.rhythmdesk.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.LocalTime
import java.util.UUID

/** Session editing is deliberately labelled as planning until phone protection is wired up. */
@Composable
fun DisciplineEditor(store: DisciplineStore, onChanged: () -> Unit) {
    var rules by remember { mutableStateOf(store.load()) }
    var editing by remember { mutableStateOf<DisciplineRule?>(null) }
    var showingEditor by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<DisciplineRule?>(null) }
    fun refresh() { rules = store.load(); onChanged() }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Discipline sessions", style = MaterialTheme.typography.headlineSmall)
        Text("Experimental: enable automatic Discipline above to use these sessions. Phone overlay behavior has not been verified on a device.")
        Button(onClick = { editing = null; showingEditor = true }) { Text("Add session") }
        if (rules.isEmpty()) Text("No Discipline sessions yet.")
        rules.forEach { rule ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(rule.name, style = MaterialTheme.typography.titleMedium)
                    Text("${rule.start} – ${rule.end}${if (rule.end < rule.start) " (next day)" else ""} · ${if (rule.strict) "Strict" else "Flexible"}")
                    Text(if (rule.dates.isNotEmpty()) rule.dates.sorted().joinToString() else if (rule.days.isEmpty()) "Every day" else rule.days.sorted().joinToString { listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")[it] })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { editing = rule; showingEditor = true }) { Text("Edit") }
                        OutlinedButton(onClick = { store.upsert(rule.copy(enabled = !rule.enabled)); refresh() }) { Text(if (rule.enabled) "Disable" else "Enable") }
                        OutlinedButton(onClick = { deleting = rule }) { Text("Delete") }
                    }
                }
            }
        }
    }
    deleting?.let { rule ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete ${rule.name}?") }, text = { Text("This removes the saved session.") }, confirmButton = { TextButton(onClick = { store.delete(rule.id); refresh(); deleting = null }) { Text("Delete") } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } })
    }
    if (showingEditor) DisciplineEditorDialog(editing, onDismiss = { showingEditor = false }, onSave = { rule -> store.upsert(rule); refresh(); showingEditor = false })
}

@Composable
private fun DisciplineEditorDialog(original: DisciplineRule?, onDismiss: () -> Unit, onSave: (DisciplineRule) -> Unit) {
    var name by remember { mutableStateOf(original?.name ?: "") }
    var start by remember { mutableStateOf(original?.start?.toString() ?: "22:00") }
    var end by remember { mutableStateOf(original?.end?.toString() ?: "07:00") }
    var strict by remember { mutableStateOf(original?.strict ?: true) }
    var days by remember { mutableStateOf(original?.days ?: emptySet()) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (original == null) "Add session" else "Edit session") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(start, { start = it }, label = { Text("Start (24-hour HH:mm)") }, singleLine = true)
                OutlinedTextField(end, { end = it }, label = { Text("End (24-hour HH:mm)") }, singleLine = true)
                Row { Checkbox(strict, { strict = it }); Text("Strict") }
                Text("Start days (none selected means every day)")
                listOf(0..3, 4..6).forEach { group -> Row { group.forEach { day -> FilterChip(selected = day in days, onClick = { days = if (day in days) days - day else days + day }, label = { Text(listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")[day]) }, modifier = Modifier.padding(end = 4.dp)) } } }
                if (original?.dates?.isNotEmpty() == true) Text("Specific dates are preserved until this session is recreated.")
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = {
            val startTime = runCatching { LocalTime.parse(start.trim()) }.getOrNull()
            val endTime = runCatching { LocalTime.parse(end.trim()) }.getOrNull()
            when {
                name.isBlank() -> error = "Enter a session name."
                startTime == null || endTime == null -> error = "Enter times like 22:00 and 07:00."
                startTime == endTime -> error = "Start and end must be different."
                else -> onSave(DisciplineRule(original?.id ?: UUID.randomUUID().toString(), name.trim(), startTime, endTime, strict, original?.enabled ?: true, days, original?.dates ?: emptySet()))
            }
        }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
