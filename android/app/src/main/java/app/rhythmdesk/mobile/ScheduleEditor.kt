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

@Composable
fun ScheduleEditor(store: ScheduleStore, allowPhoneStart: Boolean, onChanged: () -> Unit, onPreview: (String) -> Unit) {
    var schedules by remember { mutableStateOf(store.load()) }
    var editing by remember { mutableStateOf<ScheduleDefinition?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ScheduleDefinition?>(null) }
    var previewing by remember { mutableStateOf<ScheduleDefinition?>(null) }
    fun refresh() { schedules = store.load(); onChanged() }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Schedules", style = MaterialTheme.typography.headlineSmall)
        Text("Run saved flows manually or enable automatic starts. Strict break overlays can be enabled in Mode; phone enforcement is experimental.")
        Button(onClick = { editing = null; showEditor = true }) { Text("Add schedule") }
        if (schedules.isEmpty()) Text("No schedules yet.")
        schedules.forEach { schedule -> Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(schedule.name, style = MaterialTheme.typography.titleMedium)
                Text("${schedule.start} – ${schedule.end}${if (schedule.end < schedule.start) " (next day)" else ""} · ${if (schedule.enabled) "Enabled" else "Disabled"}")
                Text(if (schedule.days.isEmpty()) "No active days" else schedule.days.sorted().joinToString { listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")[it] })
                if (schedule.mode == ScheduleMode.FLOW_BASED) TextButton(enabled = allowPhoneStart, onClick = { previewing = schedule }) { Text("Preview flow") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { editing = schedule; showEditor = true }) { Text("Edit") }
                    OutlinedButton(onClick = { store.upsert(schedule.copy(enabled = !schedule.enabled)); refresh() }) { Text(if (schedule.enabled) "Disable" else "Enable") }
                    OutlinedButton(onClick = { deleting = schedule }) { Text("Delete") }
                }
            }
        } }
    }
    deleting?.let { schedule -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete ${schedule.name}?") }, text = { Text("This removes the saved schedule.") }, confirmButton = { TextButton(onClick = { store.delete(schedule.id); refresh(); deleting = null }) { Text("Delete") } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }) }
    previewing?.let { schedule -> AlertDialog(onDismissRequest = { previewing = null }, title = { Text("Preview ${schedule.name}?") }, text = { Text("Runs this flow immediately, outside its scheduled hours, and replaces any unprotected preview. Break rules apply; strict overlays are optional in Mode.") }, confirmButton = { TextButton(onClick = { onPreview(schedule.id); previewing = null }) { Text("Start preview") } }, dismissButton = { TextButton(onClick = { previewing = null }) { Text("Cancel") } }) }
    if (showEditor) ScheduleEditorDialog(editing, { showEditor = false }) { schedule -> store.upsert(schedule); refresh(); showEditor = false }
}

internal fun defaultSchedule(name: String, start: LocalTime, end: LocalTime, days: Set<Int>): ScheduleDefinition {
    val shortBreak = BreakDefinition(true, 28, 2, true, false, 5, false, 5, setOf(2, 5))
    val longBreak = BreakDefinition(true, 90, 7, true, false, 5, true, 2, setOf(2, 5))
    val megaBreak = BreakDefinition(true, 180, 15, true, false, 5, true, 5, setOf(2, 5))
    val steps = listOf(
        ActivityDefinition("sit", ActivityKind.SIT, 19 * 60),
        ActivityDefinition("stand-up", ActivityKind.SIT_TO_STAND, 30),
        ActivityDefinition("stand", ActivityKind.STAND, 8 * 60),
        ActivityDefinition("sit-down", ActivityKind.STAND_TO_SIT, 30),
        ActivityDefinition("short-break", ActivityKind.SHORT_BREAK, 2 * 60),
    )
    return ScheduleDefinition(UUID.randomUUID().toString(), name, true, days, start, end, 0, System.currentTimeMillis(), ScheduleMode.FLOW_BASED, steps, 19, 8, 30, 30, shortBreak, longBreak, megaBreak, "Mega Break", 5, true, true, true, true, false, 3, setOf(2, 5, 10, 15), true)
}

@Composable
private fun ScheduleEditorDialog(original: ScheduleDefinition?, onDismiss: () -> Unit, onSave: (ScheduleDefinition) -> Unit) {
    var name by remember { mutableStateOf(original?.name ?: "") }
    var start by remember { mutableStateOf(original?.start?.toString() ?: "09:00") }
    var end by remember { mutableStateOf(original?.end?.toString() ?: "17:00") }
    var days by remember { mutableStateOf(original?.days ?: (0..6).toSet()) }
    var steps by remember { mutableStateOf(original?.steps ?: defaultSchedule("Starter", LocalTime.of(9, 0), LocalTime.of(17, 0), (0..6).toSet()).steps) }
    val starter = remember { original ?: defaultSchedule("Starter", LocalTime.of(9, 0), LocalTime.of(17, 0), (0..6).toSet()) }
    var shortBreak by remember { mutableStateOf(starter.shortBreak) }
    var longBreak by remember { mutableStateOf(starter.longBreak) }
    var megaBreak by remember { mutableStateOf(starter.megaBreak) }
    var strictActivities by remember { mutableStateOf(starter.strictActivities) }
    var disableActivitySkip by remember { mutableStateOf(starter.disableActivitySkip) }
    var allowTransitionPostpone by remember { mutableStateOf(starter.allowTransitionPostpone) }
    var transitionLimit by remember { mutableIntStateOf(starter.transitionMaxPostpones) }
    var transitionDurations by remember { mutableStateOf(starter.transitionPostponeMinutes) }
    var gapMinutes by remember { mutableIntStateOf(starter.minimumBreakGapMinutes) }
    var countTransitions by remember { mutableStateOf(starter.transitionsCountAsWork) }
    var countShortBreaks by remember { mutableStateOf(starter.shortBreaksCountAsWork) }
    var autoStart by remember { mutableStateOf(starter.autoStartNext) }
    var megaName by remember { mutableStateOf(starter.megaName) }
    var invalidDurations by remember { mutableStateOf(emptySet<String>()) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (original == null) "Add schedule" else "Edit schedule") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
            OutlinedTextField(start, { start = it }, label = { Text("Start (24-hour HH:mm)") }, singleLine = true)
            OutlinedTextField(end, { end = it }, label = { Text("End (24-hour HH:mm)") }, singleLine = true)
            Text("Active days")
            listOf(0..3, 4..6).forEach { group -> Row { group.forEach { day -> FilterChip(selected = day in days, onClick = { days = if (day in days) days - day else days + day }, label = { Text(listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")[day]) }, modifier = Modifier.padding(end = 4.dp)) } } }
            if (original == null || original.mode == ScheduleMode.FLOW_BASED) {
                Text("Flow steps", style = MaterialTheme.typography.titleMedium)
                steps.forEachIndexed { index, step -> key(step.id) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(8.dp)) {
                            Text("${index + 1}. ${step.kind.name.lowercase().replace('_', ' ')}")
                            OutlinedTextField(step.label, { text -> steps = steps.toMutableList().also { it[index] = step.copy(label = text) } }, label = { Text("Label (optional)") }, singleLine = true)
                            var duration by remember(step.id) { mutableStateOf(step.durationSeconds.toString()) }
                            OutlinedTextField(duration, { text -> duration = text; val seconds = text.toIntOrNull(); invalidDurations = if (seconds != null && seconds > 0) invalidDurations - step.id else invalidDurations + step.id; if (seconds != null && seconds > 0) steps = steps.toMutableList().also { it[index] = step.copy(durationSeconds = seconds) } }, label = { Text("Duration (seconds)") }, isError = step.id in invalidDurations, singleLine = true)
                            Row {
                                TextButton(enabled = index > 0, onClick = { steps = steps.toMutableList().also { val item = it.removeAt(index); it.add(index - 1, item) } }) { Text("Up") }
                                TextButton(enabled = index < steps.lastIndex, onClick = { steps = steps.toMutableList().also { val item = it.removeAt(index); it.add(index + 1, item) } }) { Text("Down") }
                                TextButton(enabled = steps.size > 1, onClick = { steps = steps.filterIndexed { i, _ -> i != index }; invalidDurations = invalidDurations - step.id }) { Text("Remove") }
                            }
                        }
                    }
                } }
                Text("Add a step")
                listOf(listOf(ActivityKind.SIT, ActivityKind.STAND, ActivityKind.SHORT_BREAK), listOf(ActivityKind.SIT_TO_STAND, ActivityKind.STAND_TO_SIT, ActivityKind.CUSTOM)).forEach { group ->
                    Row { group.forEach { kind -> TextButton(onClick = { steps = steps + ActivityDefinition(UUID.randomUUID().toString(), kind, 60) }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(2.dp)) { Text(when (kind) { ActivityKind.SIT -> "Sit"; ActivityKind.STAND -> "Stand"; ActivityKind.SHORT_BREAK -> "Break"; ActivityKind.SIT_TO_STAND -> "Stand up"; ActivityKind.STAND_TO_SIT -> "Sit down"; ActivityKind.CUSTOM -> "Custom" }) } } }
                }
            } else Text("Rule-based settings are preserved; editing them is not available yet.")
            BreakSettings("Flow / short break", shortBreak) { shortBreak = it }
            Text("Flow breaks are defined by the steps above; the Enabled switch controls short-break rules.", style = MaterialTheme.typography.bodySmall)
            BreakSettings("Long break", longBreak) { longBreak = it }
            BreakSettings("Mega break", megaBreak) { megaBreak = it }
            OutlinedTextField(megaName, { megaName = it }, enabled = megaBreak.enabled, label = { Text("Mega break name") }, singleLine = true)
            Text("Activity controls", style = MaterialTheme.typography.titleMedium)
            SettingSwitch("Strict activities and transitions", strictActivities) { strictActivities = it }
            SettingSwitch("Disable activity skip", disableActivitySkip) { disableActivitySkip = it }
            SettingSwitch("Allow transition postponement", allowTransitionPostpone) { allowTransitionPostpone = it }
            NumberAdjuster("Daily transition postpone limit", transitionLimit, 0, allowTransitionPostpone) { transitionLimit = it }
            Row { listOf(2, 5, 10, 15).forEach { minutes -> FilterChip(selected = minutes in transitionDurations, enabled = allowTransitionPostpone, onClick = { transitionDurations = if (minutes in transitionDurations) transitionDurations - minutes else transitionDurations + minutes }, label = { Text("$minutes") }, modifier = Modifier.padding(end = 4.dp)) } }
            NumberAdjuster("Minimum gap between breaks (minutes)", gapMinutes, 0, true) { gapMinutes = it }
            SettingSwitch("Count transitions toward work", countTransitions) { countTransitions = it }
            SettingSwitch("Count short breaks toward work", countShortBreaks) { countShortBreaks = it }
            SettingSwitch("Auto-start next activity", autoStart) { autoStart = it }
            Text("Automatic starts and strict overlays are experimental and need phone testing.")
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = { TextButton(onClick = {
        val startTime = runCatching { LocalTime.parse(start.trim()) }.getOrNull()
        val endTime = runCatching { LocalTime.parse(end.trim()) }.getOrNull()
        when {
            name.isBlank() || name.trim().length > 120 -> error = "Enter a name of up to 120 characters."
            days.isEmpty() -> error = "Select at least one active day."
            invalidDurations.isNotEmpty() -> error = "Enter a positive duration for each step."
            megaBreak.enabled && megaName.isBlank() -> error = "Enter a name for the mega break."
            allowTransitionPostpone && transitionDurations.isEmpty() -> error = "Select at least one transition postponement duration."
            startTime == null || endTime == null -> error = "Enter times like 09:00 and 17:00."
            startTime == endTime -> error = "Start and end must be different."
            else -> onSave((original ?: defaultSchedule(name.trim(), startTime, endTime, days)).copy(name = name.trim(), start = startTime, end = endTime, days = days, steps = steps, shortBreak = shortBreak, longBreak = longBreak, megaBreak = megaBreak, megaName = megaName.trim(), minimumBreakGapMinutes = gapMinutes, transitionsCountAsWork = countTransitions, shortBreaksCountAsWork = countShortBreaks, strictActivities = strictActivities, disableActivitySkip = disableActivitySkip, allowTransitionPostpone = allowTransitionPostpone, transitionMaxPostpones = transitionLimit, transitionPostponeMinutes = transitionDurations, autoStartNext = autoStart))
        }
    }) { Text("Save") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, modifier = Modifier.weight(1f).padding(top = 12.dp))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun NumberAdjuster(label: String, value: Int, minimum: Int, enabled: Boolean, step: Int = 1, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("$label: $value", Modifier.weight(1f).padding(top = 12.dp))
        TextButton(enabled = enabled && value > minimum, onClick = { onChange((value - step).coerceAtLeast(minimum)) }) { Text("−") }
        TextButton(enabled = enabled && value <= Int.MAX_VALUE - step, onClick = { onChange(value + step) }) { Text("+") }
    }
}

@Composable
private fun BreakSettings(title: String, value: BreakDefinition, onChange: (BreakDefinition) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            SettingSwitch("Enabled", value.enabled) { onChange(value.copy(enabled = it)) }
            NumberAdjuster("Interval (minutes)", value.intervalMinutes, 1, value.enabled, 5) { onChange(value.copy(intervalMinutes = it)) }
            NumberAdjuster("Duration (minutes)", value.durationMinutes, 1, value.enabled) { onChange(value.copy(durationMinutes = it)) }
            SettingSwitch("Strict break", value.strict, value.enabled) { onChange(value.copy(strict = it)) }
            Text("Strict prevents ending the break early. Skip and postpone are separate.", style = MaterialTheme.typography.bodySmall)
            SettingSwitch("Allow skip", value.allowSkip, value.enabled) { onChange(value.copy(allowSkip = it)) }
            NumberAdjuster("Daily skip limit", value.maxSkips, 0, value.enabled && value.allowSkip) { onChange(value.copy(maxSkips = it)) }
            SettingSwitch("Allow postponement", value.allowPostpone, value.enabled) { onChange(value.copy(allowPostpone = it)) }
            NumberAdjuster("Daily postpone limit", value.maxPostpones, 0, value.enabled && value.allowPostpone) { onChange(value.copy(maxPostpones = it)) }
            Text("Postpone durations (minutes)", style = MaterialTheme.typography.bodyMedium)
            listOf(listOf(2, 5, 10, 15), listOf(20, 30, 45, 60)).forEach { group ->
                Row { group.forEach { minutes ->
                    FilterChip(selected = minutes == 2 || minutes in value.postponeMinutes, enabled = value.enabled && value.allowPostpone && minutes != 2, onClick = {
                        val selected = if (minutes in value.postponeMinutes) value.postponeMinutes - minutes else value.postponeMinutes + minutes
                        onChange(value.copy(postponeMinutes = selected + 2))
                    }, label = { Text("$minutes") }, modifier = Modifier.padding(end = 4.dp))
                } }
            }
            Text("2 minutes is always available when postponement is enabled.", style = MaterialTheme.typography.bodySmall)
        }
    }
}
