package app.rhythmdesk.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.LocalTime
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScheduleEditor(store: ScheduleStore, allowPhoneStart: Boolean, onChanged: () -> Unit, automaticSettings: @Composable () -> Unit, onPreview: (String) -> Unit) {
    var schedules by remember { mutableStateOf(store.load()) }
    var editing by remember { mutableStateOf<ScheduleDefinition?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ScheduleDefinition?>(null) }
    var previewing by remember { mutableStateOf<ScheduleDefinition?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val protectionAvailable = context.getSharedPreferences("phone_protection", android.content.Context.MODE_PRIVATE).getBoolean("strict_breaks", false) && android.provider.Settings.canDrawOverlays(context)
    fun refresh() { schedules = store.load(); onChanged() }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Create a routine for sitting, standing and breaks.", style = MaterialTheme.typography.bodyMedium, color = SoftText)
        LaptopSchedulesPanel(androidx.compose.ui.platform.LocalContext.current, onChanged, allowPhoneStart, onPreview)
        Text("Phone schedules", style = MaterialTheme.typography.titleMedium)
        Button(onClick = { editing = null; showEditor = true }) { Text("Add schedule") }
        if (schedules.isEmpty()) Surface(color = Panel, shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp)) { Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { Text("No schedules yet", style = MaterialTheme.typography.titleMedium); Text("Add a schedule to plan your work and movement.", color = SoftText, style = MaterialTheme.typography.bodyMedium) } }
        schedules.forEach { schedule -> Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(schedule.name, style = MaterialTheme.typography.titleMedium)
                Text("${schedule.start} – ${schedule.end}${if (schedule.end < schedule.start) " (next day)" else ""} · ${if (schedule.enabled) "Enabled" else "Disabled"}")
                Text(if (schedule.days.isEmpty()) "No active days" else schedule.days.sorted().joinToString { listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")[it] })
                if (ScheduleCatalog.needsProtection(schedule) && !protectionAvailable) Text("Enable strict overlays in Device mode before this schedule can run.", color = SoftText, style = MaterialTheme.typography.bodySmall)
                if (schedule.steps.isNotEmpty()) TextButton(enabled = allowPhoneStart && (protectionAvailable || !ScheduleCatalog.needsProtection(schedule)), onClick = { previewing = schedule }) { Text("Start now") }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { editing = schedule; showEditor = true }) { Text("Edit") }
                    OutlinedButton(onClick = { store.upsert(schedule.copy(enabled = !schedule.enabled)); refresh() }) { Text(if (schedule.enabled) "Disable" else "Enable") }
                    OutlinedButton(onClick = { store.upsert(schedule.copy(id = UUID.randomUUID().toString(), name = schedule.name.take(115) + " copy", enabled = false, createdAt = System.currentTimeMillis())); refresh() }) { Text("Copy") }
                    OutlinedButton(onClick = { deleting = schedule }) { Text("Delete") }
                }
            }
        } }
        Spacer(Modifier.height(8.dp))
        automaticSettings()
        Spacer(Modifier.height(16.dp))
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleEditorDialog(original: ScheduleDefinition?, onDismiss: () -> Unit, onSave: (ScheduleDefinition) -> Unit) {
    var name by remember { mutableStateOf(original?.name ?: "") }
    var start by remember { mutableStateOf(original?.start?.toString() ?: "09:00") }
    var end by remember { mutableStateOf(original?.end?.toString() ?: "17:00") }
    var days by remember { mutableStateOf(original?.days ?: (0..6).toSet()) }
    var steps by remember { mutableStateOf(original?.steps ?: defaultSchedule("Starter", LocalTime.of(9, 0), LocalTime.of(17, 0), (0..6).toSet()).steps) }
    val starter = remember { original ?: defaultSchedule("Starter", LocalTime.of(9, 0), LocalTime.of(17, 0), (0..6).toSet()) }
    var mode by remember { mutableStateOf(starter.mode) }
    var sitMinutes by remember { mutableIntStateOf(starter.sitMinutes) }
    var standMinutes by remember { mutableIntStateOf(starter.standMinutes) }
    var upSeconds by remember { mutableIntStateOf(starter.sitToStandSeconds) }
    var downSeconds by remember { mutableIntStateOf(starter.standToSitSeconds) }
    var focusSessions by remember { mutableStateOf(starter.focusSessions) }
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
    var invalidColors by remember { mutableStateOf(emptySet<String>()) }
    var invalidFocusNames by remember { mutableStateOf(emptySet<String>()) }
    var error by remember { mutableStateOf<String?>(null) }
    var advanced by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val dirty = focusSessions != starter.focusSessions || mode != starter.mode || sitMinutes != starter.sitMinutes || standMinutes != starter.standMinutes || upSeconds != starter.sitToStandSeconds || downSeconds != starter.standToSitSeconds || name != (original?.name ?: "") || start != (original?.start?.toString() ?: "09:00") || end != (original?.end?.toString() ?: "17:00") || days != (original?.days ?: (0..6).toSet()) || steps != starter.steps || shortBreak != starter.shortBreak || longBreak != starter.longBreak || megaBreak != starter.megaBreak || strictActivities != starter.strictActivities || disableActivitySkip != starter.disableActivitySkip || allowTransitionPostpone != starter.allowTransitionPostpone || transitionLimit != starter.transitionMaxPostpones || transitionDurations != starter.transitionPostponeMinutes || gapMinutes != starter.minimumBreakGapMinutes || countTransitions != starter.transitionsCountAsWork || countShortBreaks != starter.shortBreaksCountAsWork || autoStart != starter.autoStartNext || megaName != starter.megaName || invalidDurations.isNotEmpty()
    fun requestClose() { if (dirty) confirmDiscard = true else onDismiss() }
    if (confirmDiscard) AlertDialog(onDismissRequest = { confirmDiscard = false }, title = { Text("Discard changes?") }, text = { Text("Your schedule changes haven't been saved.") }, confirmButton = { TextButton(onClick = onDismiss) { Text("Discard") } }, dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Keep editing") } })
    Dialog(onDismissRequest = { requestClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Ink) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(if (original == null) "New schedule" else "Edit schedule", style = MaterialTheme.typography.headlineSmall)
                    TextButton(onClick = { requestClose() }) { Text("Cancel") }
                }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Schedule name") }, singleLine = true)
            TimePickerField("Start time", start) { start = it }
            TimePickerField("End time", end) { end = it }
            Text("Active days")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { (0..6).forEach { day -> FilterChip(selected = day in days, onClick = { days = if (day in days) days - day else days + day }, label = { Text(listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")[day]) }) } }
            Text("Schedule mode", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = mode == ScheduleMode.FLOW_BASED, onClick = { mode = ScheduleMode.FLOW_BASED }, label = { Text("Flow based") })
                FilterChip(selected = mode == ScheduleMode.RULE_BASED, onClick = { mode = ScheduleMode.RULE_BASED }, label = { Text("Rule based") })
            }
            if (mode == ScheduleMode.FLOW_BASED) {
                Text("Flow steps", style = MaterialTheme.typography.titleMedium)
                steps.forEachIndexed { index, step -> key(step.id) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(8.dp)) {
                            var expanded by remember(step.id) { mutableStateOf(false) }
                            TextButton(onClick = { if (step.id !in invalidDurations) expanded = !expanded }, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 8.dp)) {
                                Text("${index + 1}. ${step.displayLabel()} · ${step.durationSeconds / 60}m ${step.durationSeconds % 60}s  ${if (expanded) "⌃" else "⌄"}", modifier = Modifier.weight(1f))
                            }
                            if (expanded) {
                            OutlinedTextField(step.label, { text -> steps = steps.toMutableList().also { it[index] = step.copy(label = text) } }, label = { Text("Label (optional)") }, singleLine = true)
                            if (step.kind == ActivityKind.CUSTOM) {
                                SettingSwitch("Show activity overlay", step.showOverlay) { checked -> steps = steps.toMutableList().also { it[index] = step.copy(showOverlay = checked) } }
                                SettingSwitch("Strict activity overlay", step.strict, step.showOverlay) { checked -> steps = steps.toMutableList().also { it[index] = step.copy(strict = checked) } }
                                SettingSwitch("Allow pause on overlay", step.allowPause, step.showOverlay && !step.strict) { checked -> steps = steps.toMutableList().also { it[index] = step.copy(allowPause = checked) } }
                                SettingSwitch("Count as work", step.countsAsWork) { checked -> steps = steps.toMutableList().also { it[index] = step.copy(countsAsWork = checked) } }
                                OutlinedTextField(step.message, { text -> steps = steps.toMutableList().also { it[index] = step.copy(message = text) } }, enabled = step.showOverlay, modifier = Modifier.fillMaxWidth(), label = { Text("Overlay message (optional)") })
                                OutlinedTextField(step.color, { text ->
                                    invalidColors = if (text.isEmpty() || text.matches(Regex("#[0-9a-fA-F]{6}"))) invalidColors - step.id else invalidColors + step.id
                                    steps = steps.toMutableList().also { it[index] = step.copy(color = text) }
                                }, enabled = step.showOverlay, modifier = Modifier.fillMaxWidth(), label = { Text("Color, e.g. #3B82F6") }, isError = step.id in invalidColors, singleLine = true)
                                if (step.id in invalidColors) Text("Use a six-digit color such as #3B82F6, or leave it empty.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                            var minutesText by remember(step.id) { mutableStateOf((step.durationSeconds / 60).toString()) }
                            var secondsText by remember(step.id) { mutableStateOf((step.durationSeconds % 60).toString()) }
                            fun updateDuration(minutes: String, seconds: String) {
                                val m = minutes.toLongOrNull(); val sec = seconds.toLongOrNull()
                                val total = if (m != null && sec != null && m in 0..(Int.MAX_VALUE / 60).toLong() && sec in 0..59) m * 60 + sec else 0
                                val valid = total in 1..Int.MAX_VALUE.toLong()
                                invalidDurations = if (valid) invalidDurations - step.id else invalidDurations + step.id
                                if (valid) steps = steps.toMutableList().also { it[index] = step.copy(durationSeconds = total.toInt()) }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(minutesText, { minutesText = it; updateDuration(it, secondsText) }, modifier = Modifier.weight(1f), label = { Text("Minutes") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), isError = step.id in invalidDurations, singleLine = true)
                                OutlinedTextField(secondsText, { secondsText = it; updateDuration(minutesText, it) }, modifier = Modifier.weight(1f), label = { Text("Seconds") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), isError = step.id in invalidDurations, singleLine = true)
                            }
                            if (step.id in invalidDurations) Text("Enter a duration above zero; seconds must be 0–59.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            Row {
                                TextButton(enabled = index > 0, onClick = { steps = steps.toMutableList().also { val item = it.removeAt(index); it.add(index - 1, item) } }) { Text("Up") }
                                TextButton(enabled = index < steps.lastIndex, onClick = { steps = steps.toMutableList().also { val item = it.removeAt(index); it.add(index + 1, item) } }) { Text("Down") }
                                TextButton(enabled = steps.size > 1, onClick = { steps = steps.filterIndexed { i, _ -> i != index }; invalidDurations = invalidDurations - step.id; invalidColors = invalidColors - step.id }) { Text("Remove") }
                            }
                            }
                        }
                    }
                } }
                Text("Add a step")
                listOf(listOf(ActivityKind.SIT, ActivityKind.STAND, ActivityKind.SHORT_BREAK), listOf(ActivityKind.SIT_TO_STAND, ActivityKind.STAND_TO_SIT, ActivityKind.CUSTOM)).forEach { group ->
                    Row { group.forEach { kind -> TextButton(onClick = { steps = steps + ActivityDefinition(UUID.randomUUID().toString(), kind, 60) }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(2.dp)) { Text(when (kind) { ActivityKind.SIT -> "Sit"; ActivityKind.STAND -> "Stand"; ActivityKind.SHORT_BREAK -> "Break"; ActivityKind.SIT_TO_STAND -> "Stand up"; ActivityKind.STAND_TO_SIT -> "Sit down"; ActivityKind.CUSTOM -> "Custom" }) } } }
                }
            } else {
                Text("Alternate sitting and standing; breaks interrupt the cycle based on accumulated work.", style = MaterialTheme.typography.bodySmall, color = SoftText)
                NumberAdjuster("Sit duration (minutes)", sitMinutes, 1, true) { sitMinutes = it.coerceAtMost(1440) }
                NumberAdjuster("Stand duration (minutes)", standMinutes, 1, true) { standMinutes = it.coerceAtMost(1440) }
                NumberAdjuster("Stand up transition (seconds)", upSeconds, 1, true, 5) { upSeconds = it.coerceAtMost(3600) }
                NumberAdjuster("Sit down transition (seconds)", downSeconds, 1, true, 5) { downSeconds = it.coerceAtMost(3600) }
            }
            OutlinedButton(onClick = { advanced = !advanced }, modifier = Modifier.fillMaxWidth()) { Text(if (advanced) "Hide break & activity settings" else "Break & activity settings") }
            if (advanced) {
            BreakSettings("Flow / short break", shortBreak) { shortBreak = it }
            Text(if (mode == ScheduleMode.FLOW_BASED) "Flow breaks are defined by the steps above; the Enabled switch controls short-break rules." else "Short breaks trigger after the configured work interval.", style = MaterialTheme.typography.bodySmall)
            BreakSettings("Long break", longBreak) { longBreak = it }
            BreakSettings("Mega break", megaBreak) { megaBreak = it }
            OutlinedTextField(megaName, { megaName = it }, enabled = megaBreak.enabled, label = { Text("Mega break name") }, singleLine = true)
            Text("Activity controls", style = MaterialTheme.typography.titleMedium)
            SettingSwitch("Strict activities and transitions", strictActivities) { strictActivities = it }
            SettingSwitch("Disable activity skip", disableActivitySkip) { disableActivitySkip = it }
            SettingSwitch("Allow transition postponement", allowTransitionPostpone) { allowTransitionPostpone = it }
            NumberAdjuster("Daily transition postpone limit", transitionLimit, 0, allowTransitionPostpone) { transitionLimit = it }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { listOf(2, 5, 10, 15).forEach { minutes -> FilterChip(selected = minutes in transitionDurations, enabled = allowTransitionPostpone, onClick = { transitionDurations = if (minutes in transitionDurations) transitionDurations - minutes else transitionDurations + minutes }, label = { Text("$minutes") }, modifier = Modifier.padding(end = 4.dp)) } }
            NumberAdjuster("Minimum gap between breaks (minutes)", gapMinutes, 0, true) { gapMinutes = it }
            SettingSwitch("Count transitions toward work", countTransitions) { countTransitions = it }
            SettingSwitch("Count short breaks toward work", countShortBreaks) { countShortBreaks = it }
            SettingSwitch("Auto-start next activity", autoStart) { autoStart = it }
            Text("Scheduled Focus", style = MaterialTheme.typography.titleMedium)
            Text("Focus runs on this phone while this schedule is active. Important Time releases the overlay while posture reminders continue.", style = MaterialTheme.typography.bodySmall, color = SoftText)
            focusSessions.forEachIndexed { index, focus -> key(focus.id) {
                Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    var focusName by remember(focus.id) { mutableStateOf(focus.name) }
                    OutlinedTextField(focusName, { text -> focusName = text; invalidFocusNames = if (text.isBlank()) invalidFocusNames + focus.id else invalidFocusNames - focus.id; if (text.isNotBlank()) focusSessions = focusSessions.toMutableList().also { it[index] = focus.copy(name = text) } }, label = { Text("Focus name") }, singleLine = true, isError = focus.id in invalidFocusNames, modifier = Modifier.fillMaxWidth())
                    TimePickerField("Focus start", focus.start.toString()) { text -> val time = runCatching { LocalTime.parse(text) }.getOrNull(); if (time != null && time != focus.end) { focusSessions = focusSessions.toMutableList().also { it[index] = focus.copy(start = time) }; error = null } else error = "Focus start and end must be different." }
                    TimePickerField("Focus end", focus.end.toString()) { text -> val time = runCatching { LocalTime.parse(text) }.getOrNull(); if (time != null && time != focus.start) { focusSessions = focusSessions.toMutableList().also { it[index] = focus.copy(end = time) }; error = null } else error = "Focus start and end must be different." }
                    SettingSwitch("Strict Focus", focus.strict) { checked -> focusSessions = focusSessions.toMutableList().also { it[index] = focus.copy(strict = checked) } }
                    Text(if (focus.strict) "Strict Focus keeps the overlay until it ends." else "Semi-strict Focus permits configured break skips and postponements.", style = MaterialTheme.typography.bodySmall, color = SoftText)
                    SettingSwitch("Enabled", focus.enabled) { checked -> focusSessions = focusSessions.toMutableList().also { it[index] = focus.copy(enabled = checked) } }
                    Text("Days (none selected means every day)", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { (0..6).forEach { day -> FilterChip(selected = day in focus.days, onClick = { focusSessions = focusSessions.toMutableList().also { it[index] = focus.copy(days = if (day in focus.days) focus.days - day else focus.days + day, dates = emptySet()) } }, label = { Text(listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")[day]) }) } }
                    TextButton(onClick = { focusSessions = focusSessions.filterIndexed { i, _ -> i != index }; invalidFocusNames = invalidFocusNames - focus.id }) { Text("Remove Focus") }
                } }
            } }
            OutlinedButton(onClick = { focusSessions = focusSessions + DisciplineRule(UUID.randomUUID().toString(), "Focus", LocalTime.of(9, 0), LocalTime.of(10, 0), true) }) { Text("Add Focus session") }
            }
            Text("Automatic starts and strict overlays are experimental and need phone testing.", style = MaterialTheme.typography.bodySmall, color = SoftText)
        }
        error?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.error) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.End) {
            Button(onClick = {
        val startTime = runCatching { LocalTime.parse(start.trim()) }.getOrNull()
        val endTime = runCatching { LocalTime.parse(end.trim()) }.getOrNull()
        when {
            name.isBlank() || name.trim().length > 120 -> error = "Enter a name of up to 120 characters."
            days.isEmpty() -> error = "Select at least one active day."
            mode == ScheduleMode.FLOW_BASED && invalidDurations.isNotEmpty() -> error = "Check the highlighted duration in your flow steps."
            mode == ScheduleMode.FLOW_BASED && invalidColors.isNotEmpty() -> error = "Check the highlighted custom activity color."
            invalidFocusNames.isNotEmpty() -> error = "Enter a name for each Focus session."
            megaBreak.enabled && megaName.isBlank() -> error = "Enter a name for the mega break."
            allowTransitionPostpone && transitionDurations.isEmpty() -> error = "Select at least one transition postponement duration."
            startTime == null || endTime == null -> error = "Enter times like 09:00 and 17:00."
            startTime == endTime -> error = "Start and end must be different."
            else -> onSave((original ?: defaultSchedule(name.trim(), startTime, endTime, days)).copy(name = name.trim(), start = startTime, end = endTime, days = days, mode = mode, steps = if (mode == ScheduleMode.RULE_BASED) RuleBasedSchedule.workCycle(sitMinutes, standMinutes, upSeconds, downSeconds) else steps, sitMinutes = sitMinutes, standMinutes = standMinutes, sitToStandSeconds = upSeconds, standToSitSeconds = downSeconds, shortBreak = shortBreak, longBreak = longBreak, megaBreak = megaBreak, megaName = megaName.trim(), minimumBreakGapMinutes = gapMinutes, transitionsCountAsWork = countTransitions, shortBreaksCountAsWork = countShortBreaks, strictActivities = strictActivities, disableActivitySkip = disableActivitySkip, allowTransitionPostpone = allowTransitionPostpone, transitionMaxPostpones = transitionLimit, transitionPostponeMinutes = transitionDurations, autoStartNext = autoStart, focusSessions = focusSessions))
        }
    }, modifier = Modifier.fillMaxWidth().height(50.dp)) { Text("Save schedule") }
        }
            }
        }
    }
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

@OptIn(ExperimentalLayoutApi::class)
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
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { group.forEach { minutes ->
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
