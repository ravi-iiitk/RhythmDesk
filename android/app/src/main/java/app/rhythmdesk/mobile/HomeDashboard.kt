package app.rhythmdesk.mobile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.ZoneId
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeDashboard(state: PhoneFlowState?, now: Long, mode: DeviceMode, protectionEnabled: Boolean, onCommand: (String, Int) -> Unit, onNavigate: (String) -> Unit, onStart: () -> Unit) {
    val context = LocalContext.current
    val phoneSettings = remember { PhoneSettings(context) }
    val extendOptions = phoneSettings.durations(PhoneSettings.EXTEND, PhoneSettings.DEFAULT_EXTEND).sorted()
    val reduceOptions = phoneSettings.durations(PhoneSettings.REDUCE, PhoneSettings.DEFAULT_REDUCE).sorted()
    var reorderAction by remember { mutableStateOf<String?>(null) }
    var reorderMessage by remember { mutableStateOf<String?>(null) }
    if (reorderAction != null && state != null) AlertDialog(
        onDismissRequest = { reorderAction = null },
        title = { Text(if (reorderAction == "shuffle") "Switch flow order?" else "Reverse flow order?") },
        text = { Text("The saved schedule will change. Your current session keeps its existing order; the new order is used the next time this schedule starts.") },
        confirmButton = { TextButton(onClick = {
            val action = reorderAction
            reorderAction = null
            try {
                val store = ScheduleStore(context)
                val saved = store.load().firstOrNull { it.id == state.schedule.id }
                val steps = saved?.let { if (action == "shuffle") PhoneFlowOrder.shuffle(it.steps) else PhoneFlowOrder.reverse(it.steps) }
                if (saved == null || steps == null) reorderMessage = "This schedule cannot be reordered. It may have changed or been removed."
                else { store.upsert(saved.copy(steps = steps)); reorderMessage = "Saved for the next session. Your current session is unchanged." }
            } catch (_: Exception) { reorderMessage = "Could not save the flow order. Please try again." }
        }) { Text("Save order") } },
        dismissButton = { TextButton(onClick = { reorderAction = null }) { Text("Cancel") } },
    )
    var restMinutes by remember { mutableStateOf("15") }
    var strictRest by remember { mutableStateOf(false) }
    var confirmStop by remember { mutableStateOf(false) }
    var confirmResetSession by remember { mutableStateOf(false) }
    var confirmResetLimits by remember { mutableStateOf(false) }
    if (confirmResetSession) AlertDialog(onDismissRequest = { confirmResetSession = false }, title = { Text("Reset session?") }, text = { Text("Return to the first activity. Counted work, break progress and daily limits stay as they are.") }, confirmButton = { TextButton(onClick = { confirmResetSession = false; onCommand(PreviewTimerService.RESET_SESSION, 0) }) { Text("Reset session") } }, dismissButton = { TextButton(onClick = { confirmResetSession = false }) { Text("Cancel") } })
    if (confirmResetLimits) AlertDialog(onDismissRequest = { confirmResetLimits = false }, title = { Text("Reset daily limits?") }, text = { Text("Skip and postponement usage returns to zero for this run. Counted work and break progress stay as they are.") }, confirmButton = { TextButton(onClick = { confirmResetLimits = false; onCommand(PreviewTimerService.RESET_LIMITS, 0) }) { Text("Reset limits") } }, dismissButton = { TextButton(onClick = { confirmResetLimits = false }) { Text("Cancel") } })
    var showControls by remember(state?.current?.kind, state?.periodic?.active, state?.pendingShort, state?.periodic?.pending) {
        mutableStateOf(state != null && (state.current.kind == ActivityKind.SIT_TO_STAND || state.current.kind == ActivityKind.STAND_TO_SIT || state.current.kind == ActivityKind.SHORT_BREAK || state.periodic.active != null || state.pendingShort != null || state.periodic.pending != null))
    }
    if (confirmStop) AlertDialog(onDismissRequest = { confirmStop = false }, title = { Text("Stop phone timer?") }, text = { Text("Your current phone activity will end.") }, confirmButton = { TextButton(onClick = { confirmStop = false; onCommand(PreviewTimerService.STOP, 0) }) { Text("Stop timer") } }, dismissButton = { TextButton(onClick = { confirmStop = false }) { Text("Cancel") } })
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Today", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(if (state == null) "Your day at a glance" else "Your current activity", style = MaterialTheme.typography.bodySmall, color = SoftText)
            }
            Surface(onClick = { onNavigate("Devices") }, shape = RoundedCornerShape(50), color = PanelRaised) { Text(mode.label, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.labelMedium, color = SoftText) }
        }
        if (state == null) {
            Surface(shape = RoundedCornerShape(24.dp), color = Panel, border = BorderStroke(1.dp, Outline)) {
                Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("A LITTLE MOVEMENT GOES A LONG WAY", style = MaterialTheme.typography.labelSmall, color = Mint, letterSpacing = 1.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("Find your rhythm.", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    Text("Alternate sitting, standing and breaks while you work. Start a sample flow or set up your own schedule.", style = MaterialTheme.typography.bodyMedium, color = SoftText)
                    Spacer(Modifier.height(4.dp))
                    Button(onClick = { onNavigate("Schedules") }, modifier = Modifier.fillMaxWidth().height(50.dp)) { Text("Set up a schedule") }
                    OutlinedButton(onClick = onStart, enabled = mode.phoneEnabled, modifier = Modifier.fillMaxWidth().height(50.dp)) { Text("Try a sample flow") }
                    if (!mode.phoneEnabled) Text("Choose a phone mode in Device mode to run a timer here.", color = SoftText, style = MaterialTheme.typography.bodySmall)
                }
            }
            Surface(color = Panel, shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, Outline)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Take a rest", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    Text("Take time away even when no schedule is running.", style = MaterialTheme.typography.bodySmall, color = SoftText)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Bio" to 2, "Quick" to 5, "Dinner" to 30, "Lunch" to 60, "2 hours" to 120).forEach { (name, minutes) ->
                            AssistChip(onClick = { restMinutes = minutes.toString() }, label = { Text("$name · ${minutes}m") })
                        }
                    }
                    OutlinedTextField(value = restMinutes, onValueChange = { restMinutes = it.filter(Char::isDigit).take(3) }, label = { Text("Duration in minutes") }, singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = strictRest, onCheckedChange = { strictRest = it }, enabled = protectionEnabled)
                        Text("Strict rest", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (!protectionEnabled) Text("Enable strict overlays in Device mode to use strict rest.", style = MaterialTheme.typography.bodySmall, color = SoftText)
                    val minutes = restMinutes.toIntOrNull() ?: 0
                    val disciplineRuntime = DisciplineRuntimeStore(context)
                    val disciplineActive = disciplineRuntime.enabled() && DisciplineWindows.active(DisciplineStore(context).load(), now, ZoneId.systemDefault(), disciplineRuntime.dismissed(now)) != null
                    Button(onClick = { onCommand(if (strictRest) PreviewTimerService.START_STRICT_REST else PreviewTimerService.START_REST, minutes) }, enabled = mode.phoneEnabled && !disciplineActive && minutes in 1..720 && (!strictRest || protectionEnabled), modifier = Modifier.fillMaxWidth()) { Text("Start rest") }
                    if (disciplineActive) Text("Rest is unavailable while Discipline is active.", style = MaterialTheme.typography.bodySmall, color = SoftText)
                    else if (!mode.phoneEnabled) Text("Choose a phone mode to start a rest on this device.", style = MaterialTheme.typography.bodySmall, color = SoftText)
                    else if (minutes !in 1..720) Text("Choose a duration from 1 to 720 minutes.", style = MaterialTheme.typography.bodySmall, color = SoftText)
                }
            }
        } else {
            val kind = state.periodic.active
            val title = if (state.manualRest != null) "Rest" else when (kind) { BreakKind.SHORT -> "Short break"; BreakKind.LONG -> "Long break"; BreakKind.MEGA -> state.schedule.megaName; else -> state.current.displayLabel() }
            val effectiveNow = state.holdSince ?: now
            val remaining = (state.manualRest?.endAt?.let { (it - now).coerceAtLeast(0) } ?: state.periodic.endAt?.let { (it - effectiveNow).coerceAtLeast(0) } ?: PhoneFlowEngine.remaining(state, effectiveNow))
            val seconds = (remaining + 999) / 1000
            val total = if (kind == BreakKind.SHORT) state.schedule.shortBreak.durationMinutes * 60_000L else if (kind == BreakKind.LONG) state.schedule.longBreak.durationMinutes * 60_000L else if (kind == BreakKind.MEGA) state.schedule.megaBreak.durationMinutes * 60_000L else state.current.durationSeconds * 1000L
            val fraction = (remaining.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f)
            Surface(shape = RoundedCornerShape(24.dp), color = Panel, border = BorderStroke(1.dp, Outline)) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(state.schedule.name.uppercase(Locale.getDefault()), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = SoftText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Surface(shape = RoundedCornerShape(50), color = Mint.copy(alpha = .12f)) { Text(if (state.manualRest != null) "RESTING" else if (state.holdSince != null) "ON HOLD" else if (state.paused && kind == null) "PAUSED" else "IN PROGRESS", Modifier.padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.labelSmall, color = Mint) }
                    }
                    Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    val clock = if (seconds >= 3600) String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60) else String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60)
                    Text(clock, fontSize = 48.sp, lineHeight = 52.sp, fontWeight = FontWeight.SemiBold, color = Mint)
                    if (state.manualRest == null) LinearProgressIndicator(progress = { 1f - fraction }, modifier = Modifier.fillMaxWidth().height(7.dp), color = Mint, trackColor = Outline)
                    Text(if (state.manualRest != null) "Rest time remaining" else if (state.holdSince != null) "On hold for Discipline" else if (kind != null) "Break time remaining" else "Time remaining", style = MaterialTheme.typography.bodySmall, color = SoftText)
                    if (kind == null && state.holdSince == null && state.pendingShort == null && state.periodic.pending == null) {
                        val next = state.shortReturn?.index ?: (state.index + 1) % state.schedule.steps.size
                        Text("Next in your flow: ${state.schedule.steps[next].displayLabel()}", color = SoftText, style = MaterialTheme.typography.bodySmall)
                    }
                    if (state.holdSince == null) {
                        val canPause = state.paused || !PhoneProtectionPolicy.protected(state, protectionEnabled)
                        if (kind == null) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { onCommand(if (state.paused) PreviewTimerService.RESUME else PreviewTimerService.PAUSE, 0) }, enabled = canPause, modifier = Modifier.weight(1f).height(48.dp)) { Text(if (state.paused) "Resume" else "Pause") }
                                OutlinedButton(onClick = { onCommand(PreviewTimerService.RESTART, 0) }, enabled = !(state.current.kind == ActivityKind.SHORT_BREAK && state.schedule.shortBreak.strict), modifier = Modifier.weight(1f).height(48.dp)) { Text("Restart") }
                            }
                        } else {
                            val options = state.schedule.breakFor(kind)
                            val usage = state.periodic.usageFor(kind)
                            val actions = BreakPolicy.actions(options.policy(), usage)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { onCommand(PreviewTimerService.FINISH_BREAK, 0) }, enabled = actions.canDismissEarly, modifier = Modifier.weight(1f)) { Text("Done early") }
                                OutlinedButton(onClick = { onCommand(PreviewTimerService.SKIP, 0) }, enabled = actions.canSkip, modifier = Modifier.weight(1f)) { Text("Skip") }
                            }
                        }
                    }
                }
            }
            state.completedBreaks?.let { completed ->
                val localToday = java.time.Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
                val (longCount, megaCount) = completed.countsOn(localToday)
                val shortCount = if (completed.day == localToday) completed.short else 0
                val countedMinutes = if (completed.day == localToday) completed.countedWorkMs / 60_000 else 0
                val countedTime = if (countedMinutes >= 60) "${countedMinutes / 60} hr ${countedMinutes % 60} min" else "$countedMinutes min"
                Surface(color = Panel, shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, Outline)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Completed breaks · today", style = MaterialTheme.typography.labelLarge, color = SoftText)
                        Text("Short $shortCount   ·   Long $longCount   ·   Mega $megaCount", style = MaterialTheme.typography.titleMedium)
                        Text("Counted time today: $countedTime", style = MaterialTheme.typography.bodyMedium)
                        Text("Counts natural completions; counted time can include transitions or short breaks. Work and short-break tracking starts when this update first runs.", style = MaterialTheme.typography.bodySmall, color = SoftText)
                    }
                }
            }
            PhoneSessionSummary.countedDuration(state)?.let { counted ->
                Surface(color = Panel, shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, Outline)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Counted time · this session", style = MaterialTheme.typography.labelLarge, color = SoftText)
                        Text(counted, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text("Includes transitions or short breaks if your schedule counts them. A new session starts a new count.", style = MaterialTheme.typography.bodySmall, color = SoftText)
                    }
                }
            }
            if (state.origin != RunOrigin.STANDALONE_REST && (state.schedule.steps.any { it.kind == ActivityKind.SHORT_BREAK } || state.schedule.longBreak.enabled || state.schedule.megaBreak.enabled)) Surface(color = Panel, shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, Outline)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Break progress", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    val shortEstimate = PhoneBreakPreview.nextShortMs(state, now)
                    if (state.schedule.steps.any { it.kind == ActivityKind.SHORT_BREAK }) {
                        Text(when {
                            state.current.kind == ActivityKind.SHORT_BREAK && state.periodic.active == null -> "Short break · in progress"
                            state.pendingShort != null -> "Short break · postponed"
                            shortEstimate != null -> "Short break · about ${(shortEstimate + 59_999) / 60_000} min away"
                            else -> "Short break · in your flow"
                        }, style = MaterialTheme.typography.bodyMedium)
                    }
                    val p = state.periodic.progress
                    listOf(Triple(BreakKind.LONG, state.schedule.longBreak, p.lastLongMs), Triple(BreakKind.MEGA, state.schedule.megaBreak, p.lastMegaMs)).forEach { (breakKind, definition, last) ->
                        val label = if (breakKind == BreakKind.LONG) "Long break" else state.schedule.megaName
                        if (definition.enabled) {
                            val interval = definition.intervalMinutes * 60_000L
                            val worked = (p.workMs - last).coerceAtLeast(0)
                            val left = ((interval - worked).coerceAtLeast(0) + 59_999) / 60_000
                            Text(when {
                                state.periodic.active == breakKind -> "$label · in progress"
                                state.periodic.pending == breakKind -> "$label · postponed"
                                left == 0L -> "$label · due"
                                else -> "$label · about $left min of work left"
                            }, style = MaterialTheme.typography.bodyMedium)
                            LinearProgressIndicator(progress = { (worked.toFloat() / interval.coerceAtLeast(1)).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(6.dp), color = Mint, trackColor = Outline)
                        }
                    }
                    Text("Estimates can change with breaks, postponements and manual actions.", style = MaterialTheme.typography.bodySmall, color = SoftText)
                }
            }
            if (state.holdSince == null) {
                Surface(color = Panel, shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, Outline)) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Activity controls", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                                Text("Adjust, skip or stop", style = MaterialTheme.typography.bodySmall, color = SoftText)
                            }
                            TextButton(onClick = { showControls = !showControls }) { Text(if (showControls) "Hide" else "Show") }
                        }
                        if (showControls) {
                        val transition = state.current.kind == ActivityKind.SIT_TO_STAND || state.current.kind == ActivityKind.STAND_TO_SIT
                        if (kind == null && transition) {
                            val options = state.schedule.transitionPostponeMinutes.sorted().filter { TransitionActions.postpone(state, it, now) is PhoneFlowResult.Applied }
                            if (options.isNotEmpty()) {
                                Text(if (state.current.kind == ActivityKind.SIT_TO_STAND) "Stay seated" else "Stay standing", color = SoftText, style = MaterialTheme.typography.bodySmall)
                                options.chunked(3).forEach { group -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { group.forEach { minutes -> AssistChip(onClick = { onCommand(PreviewTimerService.POSTPONE_TRANSITION, minutes) }, label = { Text("${minutes}m") }) } } }
                                Text("${state.transitionPostpones} of ${state.schedule.transitionMaxPostpones} used today", color = SoftText, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (PhoneDurationActions.extend(state, 2) is PhoneFlowResult.Applied) {
                            Text("Extend", style = MaterialTheme.typography.bodySmall, color = SoftText)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { extendOptions.forEach { minutes -> AssistChip(onClick = { onCommand(PreviewTimerService.EXTEND, minutes) }, enabled = PhoneDurationActions.extend(state, minutes) is PhoneFlowResult.Applied, label = { Text("+${minutes} min") }) } }
                        }
                        if (kind == null && state.current.kind in setOf(ActivityKind.SIT, ActivityKind.STAND, ActivityKind.CUSTOM)) {
                            Text("Reduce", style = MaterialTheme.typography.bodySmall, color = SoftText)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { reduceOptions.forEach { minutes -> AssistChip(onClick = { onCommand(PreviewTimerService.REDUCE, minutes) }, enabled = PhoneDurationActions.reduce(state, minutes, now) is PhoneFlowResult.Applied, label = { Text("−${minutes} min") }) } }
                        }
                        val pending = state.periodic.pending
                        if (kind == null && pending != null) {
                            val options = state.schedule.breakFor(pending)
                            val usage = state.periodic.usageFor(pending)
                            Text("${if (pending == BreakKind.MEGA) state.schedule.megaName else if (pending == BreakKind.SHORT) "Short break" else "Long break"} postponed", color = SoftText)
                            OutlinedButton(onClick = { onCommand(PreviewTimerService.SKIP, 0) }, enabled = BreakPolicy.actions(options.policy(), usage).canSkip) { Text("Skip pending break") }
                        } else if (kind == null && state.pendingShort != null) {
                            Text("Short break postponed", color = SoftText)
                            OutlinedButton(onClick = { onCommand(PreviewTimerService.SKIP, 0) }, enabled = ShortBreakActions.skipPending(state) is PhoneFlowResult.Applied) { Text("Skip pending break") }
                        } else if (kind == null) {
                            val canSkipActivity = PhoneFlowEngine.skip(state, now, ZoneId.systemDefault()) is PhoneFlowResult.Applied
                            OutlinedButton(onClick = { onCommand(PreviewTimerService.SKIP, 0) }, enabled = canSkipActivity) { Text("Skip activity") }
                            if (!canSkipActivity) Text("Skipping is unavailable for this activity.", color = SoftText, style = MaterialTheme.typography.bodySmall)
                        }
                        val postponeOptions = when {
                            kind == BreakKind.SHORT -> BreakPolicy.actions(state.schedule.shortBreak.policy(), state.periodic.shortUsage).postponeMinutes
                            kind == BreakKind.LONG -> BreakPolicy.actions(state.schedule.longBreak.policy(), state.periodic.longUsage).postponeMinutes
                            kind == BreakKind.MEGA -> BreakPolicy.actions(state.schedule.megaBreak.policy(), state.periodic.megaUsage).postponeMinutes
                            state.current.kind == ActivityKind.SHORT_BREAK && state.pendingShort == null -> BreakPolicy.actions(state.schedule.shortBreak.policy(), BreakUsage(state.shortSkips, state.shortPostpones)).postponeMinutes
                            else -> emptySet()
                        }
                        if (postponeOptions.isNotEmpty()) {
                            Text("Postpone break", color = SoftText, style = MaterialTheme.typography.bodySmall)
                            postponeOptions.sorted().chunked(3).forEach { group -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { group.forEach { minutes -> AssistChip(onClick = { onCommand(PreviewTimerService.POSTPONE, minutes) }, label = { Text("${minutes}m") }) } } }
                        }
                        val canReset = PhoneDashboardActions.resetSession(state, now, protectionEnabled) is PhoneFlowResult.Applied
                        HorizontalDivider(color = Outline)
                        Text("Session", style = MaterialTheme.typography.labelLarge, color = SoftText)
                        val savedSchedule = ScheduleStore(context).load().firstOrNull { it.id == state.schedule.id && it.mode == ScheduleMode.FLOW_BASED }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { reorderAction = "shuffle" }, enabled = canReset && savedSchedule?.let { PhoneFlowOrder.shuffle(it.steps) != null } == true, modifier = Modifier.weight(1f)) { Text("Shuffle") }
                            OutlinedButton(onClick = { reorderAction = "reverse" }, enabled = canReset && savedSchedule?.let { PhoneFlowOrder.reverse(it.steps) != null } == true, modifier = Modifier.weight(1f)) { Text("Reverse") }
                        }
                        Text("Changes apply the next time this schedule starts.", style = MaterialTheme.typography.bodySmall, color = SoftText)
                        reorderMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Mint) }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { confirmResetSession = true }, enabled = canReset, modifier = Modifier.weight(1f)) { Text("Reset session") }
                            OutlinedButton(onClick = { confirmResetLimits = true }, enabled = canReset, modifier = Modifier.weight(1f)) { Text("Reset limits") }
                        }
                        if (!canReset) Text("Resolve the current or pending break before resetting.", style = MaterialTheme.typography.bodySmall, color = SoftText)
                        TextButton(onClick = { confirmStop = true }, enabled = !PhoneProtectionPolicy.protected(state, protectionEnabled)) { Text("Stop phone timer") }
                        }
                    }
                }
            } else if (state.manualRest != null) {
                Surface(color = Panel, shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, Outline)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(if (state.manualRest.strict) "Strict rest" else "Rest", style = MaterialTheme.typography.titleMedium)
                        Text(if (state.origin == RunOrigin.STANDALONE_REST) "No schedule is running. Automatic schedules will be checked when rest ends." else "Your activity timer is on hold; scheduled break progress is preserved.", style = MaterialTheme.typography.bodySmall, color = SoftText)
                        if (!state.manualRest.strict || !protectionEnabled) TextButton(onClick = { onCommand(PreviewTimerService.FINISH_REST, 0) }) { Text("End rest") }
                        else Text("Emergency access is available in the strict overlay.", style = MaterialTheme.typography.bodySmall, color = SoftText)
                    }
                }
            } else {
                TextButton(onClick = { confirmStop = true }, enabled = !PhoneProtectionPolicy.protected(state, protectionEnabled)) { Text("Stop phone timer") }
            }
            if (state.manualRest == null && state.holdSince == null) {
                Surface(color = Panel, shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, Outline)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Take a rest", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                        Text("Pause the current activity without resetting break progress.", style = MaterialTheme.typography.bodySmall, color = SoftText)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Bio" to 2, "Quick" to 5, "Dinner" to 30, "Lunch" to 60, "2 hours" to 120).forEach { (name, minutes) ->
                                AssistChip(onClick = { restMinutes = minutes.toString() }, label = { Text("$name · ${minutes}m") })
                            }
                        }
                        OutlinedTextField(value = restMinutes, onValueChange = { restMinutes = it.filter(Char::isDigit).take(3) }, label = { Text("Duration in minutes") }, singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = strictRest, onCheckedChange = { strictRest = it }, enabled = protectionEnabled)
                            Text("Strict rest", style = MaterialTheme.typography.bodyMedium)
                        }
                        if (!protectionEnabled) Text("Enable strict overlays in Device mode to use strict rest.", style = MaterialTheme.typography.bodySmall, color = SoftText)
                        val minutes = restMinutes.toIntOrNull() ?: 0
                        val allowed = PhoneManualRestActions.start(state, minutes, strictRest, now, protectionEnabled) is PhoneFlowResult.Applied
                        Button(onClick = { onCommand(if (strictRest) PreviewTimerService.START_STRICT_REST else PreviewTimerService.START_REST, minutes) }, enabled = allowed, modifier = Modifier.fillMaxWidth()) { Text("Start rest") }
                        if (!allowed) Text("Choose 1–720 minutes and resolve any active or pending break first.", style = MaterialTheme.typography.bodySmall, color = SoftText)
                    }
                }
            }
            Surface(color = Panel, shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, Outline)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Postponements today", style = MaterialTheme.typography.titleMedium)
                    Text("Short ${state.shortPostpones}  ·  Long ${state.periodic.longUsage.postponesToday}  ·  Mega ${state.periodic.megaUsage.postponesToday}", style = MaterialTheme.typography.bodyMedium)
                    Text("Transitions ${state.transitionPostpones}", style = MaterialTheme.typography.bodySmall, color = SoftText)
                }
            }
        }
        Surface(onClick = { onNavigate("Devices") }, shape = RoundedCornerShape(18.dp), color = PanelRaised) {
            Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Focus", style = MaterialTheme.typography.titleMedium); Text("Set up a phone Focus session", color = SoftText, style = MaterialTheme.typography.bodySmall) }
                Text("›", color = Mint, style = MaterialTheme.typography.headlineSmall)
            }
        }
        Surface(onClick = { onNavigate("Calendar") }, shape = RoundedCornerShape(18.dp), color = PanelRaised) {
            Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Important Time", style = MaterialTheme.typography.titleMedium); Spacer(Modifier.height(4.dp)); Text("Make room for calls and commitments", color = SoftText, style = MaterialTheme.typography.bodySmall) }
                Text("›", color = Mint, style = MaterialTheme.typography.headlineSmall)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}
