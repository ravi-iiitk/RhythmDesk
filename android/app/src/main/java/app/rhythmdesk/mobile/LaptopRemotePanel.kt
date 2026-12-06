package app.rhythmdesk.mobile

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import org.json.JSONObject

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LaptopRemotePanel(context: Context, enabled: Boolean, onChangeMode: () -> Unit) {
    val vault = remember { PairingVault(context) }
    val scope = rememberCoroutineScope()
    var paired by remember { mutableStateOf(runCatching { vault.load() != null }.getOrDefault(false)) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var manualEntry by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<JSONObject?>(null) }
    var confirmAction by remember { mutableStateOf<String?>(null) }
    var focusMinutes by remember { mutableIntStateOf(30) }
    var focusMode by remember { mutableStateOf("strict") }
    var restName by remember { mutableStateOf("Rest") }
    var restMinutes by remember { mutableStateOf("15") }
    var restStrict by remember { mutableStateOf(false) }
    var quickBreakMinutes by remember { mutableStateOf("") }
    val laptopSettings = LaptopConfiguration(context).load()?.optJSONObject("settings")
    fun durations(key: String, fallback: List<Int>): List<Int> = laptopSettings?.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.optInt(it) }.filter { it in 1..60 }.distinct().sorted() }?.takeIf { it.isNotEmpty() } ?: fallback
    fun send(path: String, body: String = "") {
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching {
                val p = vault.load() ?: error("No pairing")
                val client = PinnedLaptopClient(p.host, p.port, p.deviceId, p.secret, p.certificateFingerprint)
                val response = if (path == "/v1/status") {
                    val original = runCatching { client.request("GET", path) }
                    JSONObject(original.getOrNull() ?: LaptopDiscovery.recover(p, vault) ?: throw original.exceptionOrNull()!!)
                } else JSONObject(client.request("POST", path, body))
                val refreshed = if (path == "/v1/status") response else runCatching { JSONObject(client.request("GET", "/v1/status")) }.getOrNull()
                response to refreshed
            } }
            busy = false
            result.onSuccess { (response, refreshed) ->
                status = refreshed
                if (path == "/v1/status") message = null
                else message = if (response.optBoolean("applied", false)) "Action applied on the laptop." else "Laptop rules did not allow that action."
            }.onFailure { error ->
                val category = PairingDiagnostics.category(error, "request")
                android.util.Log.w("RhythmDeskPairing", "Remote request failed: category=$category")
                status = null; message = PairingDiagnostics.explanation(category)
            }
        }
    }
    fun connect(supplied: String) {
        busy = true
        code = ""
        message = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { PairingClient(vault).connect(supplied) } }
            busy = false
            if (result.isSuccess) { LaptopConfiguration(context).clear(); paired = true; message = "Pairing saved. Refresh status to connect to the laptop." }
            else {
                val error = result.exceptionOrNull()!!
                PairingDiagnostics.log("Pairing task failed: types=${PairingDiagnostics.types(error)}", warning = true)
                message = PairingDiagnostics.explanation((error as? PairingFailure)?.category ?: "connection_failed")
            }
        }
    }
    LaunchedEffect(paired, enabled) {
        if (!enabled) status = null
        while (paired && enabled) {
            if (!busy) send("/v1/status")
            delay(10_000)
        }
    }
    if (scanning) PairingScanner(onDismiss = { scanning = false }, onManual = { scanning = false; manualEntry = true }, onCode = { scanning = false; connect(it) })
    confirmAction?.let { action ->
        val label = when (action) { "reset-session" -> "Reset laptop session"; "reset-counters" -> "Reset laptop counters"; "shuffle" -> "Shuffle laptop flow"; "start-focus" -> "Start laptop Focus"; "start-rest" -> "Start laptop rest"; else -> "Reverse laptop flow" }
        AlertDialog(onDismissRequest = { confirmAction = null }, title = { Text("$label?") }, text = { Text(when (action) { "reset-session" -> "This resets the current laptop session. Laptop protection rules still apply."; "reset-counters" -> "This resets today's laptop work, break and daily limit counters."; "start-focus" -> "Start $focusMode Focus on the laptop for $focusMinutes minutes? The laptop screen will be protected."; "start-rest" -> "Start ${if (restStrict) "strict " else ""}$restName for $restMinutes minutes?${if (restStrict) " Strict rest cannot be ended early." else ""}"; else -> "This changes the laptop's flow order. Laptop protection rules still apply." }) }, confirmButton = { TextButton(onClick = { confirmAction = null; val body = when (action) { "start-focus" -> JSONObject().put("action", action).put("minutes", focusMinutes).put("mode", focusMode); "start-rest" -> JSONObject().put("action", action).put("minutes", restMinutes.toIntOrNull() ?: 0).put("name", restName.trim()).put("strict", restStrict); else -> JSONObject().put("action", action) }; send("/v1/action", body.toString()) }) { Text(label) } }, dismissButton = { TextButton(onClick = { confirmAction = null }) { Text("Cancel") } })
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Laptop remote", style = MaterialTheme.typography.headlineSmall)
        Text(if (paired) "Control your paired laptop on the same network." else "On your laptop, open Settings → Phone remote and create a pairing code. Keep both devices on the same network.", color = SoftText)
        if (!enabled) {
            Text("You can pair now. To control the laptop, choose Laptop remote only or Phone and laptop mode.", color = SoftText, style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = onChangeMode) { Text("Choose device mode") }
        }
        if (paired) {
            Surface(color = PanelRaised, shape = MaterialTheme.shapes.large, border = BorderStroke(1.dp, Outline), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("YOUR LAPTOP", style = MaterialTheme.typography.labelMedium, color = Mint)
                    val info = status
                    if (info == null) {
                        Text(if (!enabled) "Remote control is off" else if (busy) "Connecting…" else "Disconnected", style = MaterialTheme.typography.headlineSmall)
                        Text(if (!enabled) "Choose a mode that includes the laptop to see its status." else "Paired, but the laptop's current state is unavailable. Check remote access and your network.", color = SoftText)
                    } else {
                        val discipline = info.optBoolean("disciplineActive")
                        val focus = info.optBoolean("focusActive")
                        val importantUntil = info.optLong("importantUntil", 0)
                        val access = importantUntil > System.currentTimeMillis()
                        val name = if (discipline) info.optString("disciplineName").takeUnless { it.isBlank() || it == "null" } ?: "Discipline" else info.optString("focusName").takeUnless { it.isBlank() || it == "null" } ?: "Focus"
                        val endsAt = if (discipline) info.optLong("disciplineEndsAt", 0) else info.optLong("focusEndsAt", 0)
                        Text("Connected", color = Mint, style = MaterialTheme.typography.labelLarge)
                        if (discipline || focus) {
                            Text(if (discipline) "Discipline: $name" else "Focus: $name", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                            if (endsAt > System.currentTimeMillis()) Text("Until " + java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(endsAt)), color = SoftText)
                            if (focus) info.optString("focusMode").takeUnless { it.isBlank() || it == "null" }?.let { Text("Mode: $it", color = SoftText) }
                        }
                        if (access) Text("Important Time active until " + java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(importantUntil)), color = Mint)
                        val remaining = info.optLong("remainingMs", 0).coerceAtLeast(0) / 1000
                        val phase = info.optString("phaseLabel").ifBlank { info.optString("phase", "unknown").replace('-', ' ').replace('_', ' ').replaceFirstChar { it.uppercase() } }
                        info.optString("scheduleName").takeIf { it.isNotBlank() && it != "null" }?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = SoftText) }
                        Text(if (info.optString("phase") == "idle") "No active schedule" else phase, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                        Text(if (remaining >= 3600) "%d:%02d:%02d".format(remaining / 3600, remaining / 60 % 60, remaining % 60) else "%02d:%02d".format(remaining / 60, remaining % 60), fontSize = 48.sp, lineHeight = 52.sp, fontWeight = FontWeight.SemiBold, color = Mint)
                        val total = info.optLong("totalMs", 0)
                        if (total > 0) LinearProgressIndicator(progress = { (1f - info.optLong("remainingMs", 0).toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(6.dp), color = Mint, trackColor = Outline)
                        Text(if (info.optBoolean("disciplineActive")) "Discipline active · controls unavailable" else if (info.optBoolean("strictBreak")) "Strict break · shortening is unavailable" else if (info.optBoolean("paused")) "Paused on laptop" else "Time remaining · updates about every 10 seconds", color = SoftText, style = MaterialTheme.typography.bodySmall)
                        info.optString("nextLabel").takeIf { it.isNotBlank() && it != "null" }?.let { Text("Up next: $it", color = SoftText, style = MaterialTheme.typography.bodyMedium) }
                    }
                    OutlinedButton(enabled = enabled && !busy, onClick = { send("/v1/status") }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Connecting…" else "Refresh laptop status") }
                }
            }
            val canManageRest = enabled && !busy && status != null && status?.optBoolean("disciplineActive", false) != true
            val canControl = canManageRest && status?.optJSONObject("rest") == null
            val canShorten = canControl && status?.optBoolean("strictBreak", false) != true
            val canSkip = canControl && (status?.optBoolean("canSkip", false) == true)
            val canPostpone = canControl && (status?.optBoolean("canPostpone", false) == true)
            val options = status?.optJSONArray("postponeOptions")?.let { array -> (0 until array.length()).map { array.optInt(it) }.filter { it in 1..60 }.distinct() } ?: listOf(2, 5)
            Surface(color = Panel, shape = MaterialTheme.shapes.large, border = BorderStroke(1.dp, Outline), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Activity controls", style = MaterialTheme.typography.titleMedium)
            Text("Actions follow the laptop's schedule and strict rules.", color = SoftText, style = MaterialTheme.typography.bodySmall)
            Text("Start a laptop break", style = MaterialTheme.typography.labelLarge, color = SoftText)
            val quickChoices = listOf("Short" to (status?.optInt("quickShortMinutes", 5) ?: 5), "Long" to (status?.optInt("quickLongMinutes", 15) ?: 15), "10 min" to 10, "20 min" to 20).filter { it.second in 1..60 }
            val canStartBreak = canControl && status?.optBoolean("strictBreak") != true && status?.optBoolean("focusActive") != true
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { quickChoices.forEach { (label, minutes) -> OutlinedButton(enabled = canStartBreak, onClick = { send("/v1/action", JSONObject().put("action", "start-break").put("minutes", minutes).toString()) }) { Text("$label · ${minutes}m") } } }
            OutlinedTextField(value = quickBreakMinutes, onValueChange = { quickBreakMinutes = it.filter(Char::isDigit).take(2) }, label = { Text("Custom break minutes (1–60)") }, singleLine = true, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
            val customBreak = quickBreakMinutes.toIntOrNull() ?: 0
            OutlinedButton(enabled = canStartBreak && customBreak in 1..60, onClick = { send("/v1/action", JSONObject().put("action", "start-break").put("minutes", customBreak).toString()) }) { Text("Start custom laptop break") }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(enabled = canControl, onClick = { send("/v1/action", "{\"action\":\"restart\"}") }) { Text("Restart") }
                OutlinedButton(enabled = canSkip, onClick = { send("/v1/action", "{\"action\":\"skip\"}") }) { Text("Skip") }
                OutlinedButton(enabled = canControl, onClick = { send("/v1/action", if (status?.optBoolean("paused") == true) "{\"action\":\"resume\"}" else "{\"action\":\"pause\"}") }) { Text(if (status?.optBoolean("paused") == true) "Resume" else "Pause") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(enabled = canShorten, onClick = { confirmAction = "reset-session" }) { Text("Reset session") }
                OutlinedButton(enabled = canShorten && status?.optBoolean("focusActive") != true, onClick = { confirmAction = "reset-counters" }) { Text("Reset counters") }
                OutlinedButton(enabled = canShorten, onClick = { confirmAction = "shuffle" }) { Text("Shuffle") }
                OutlinedButton(enabled = canShorten, onClick = { confirmAction = "reverse" }) { Text("Reverse") }
            }
            if (canPostpone && options.isNotEmpty()) {
                Text("Postpone", style = MaterialTheme.typography.labelLarge, color = SoftText)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { options.forEach { minutes -> OutlinedButton(enabled = canPostpone, onClick = { send("/v1/action", "{\"action\":\"postpone\",\"minutes\":$minutes}") }) { Text("${minutes}m") } } }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (status?.optBoolean("waitingNext", false) == true) OutlinedButton(enabled = canControl, onClick = { send("/v1/action", "{\"action\":\"start-next\"}") }) { Text("Start next") }
                if (status?.optBoolean("pendingBreak", false) == true) OutlinedButton(enabled = canControl, onClick = { send("/v1/action", "{\"action\":\"start-pending\"}") }) { Text("Take pending break") }
            }
            }
            }
            Surface(color = Panel, shape = MaterialTheme.shapes.large, border = BorderStroke(1.dp, Outline), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Laptop rest", style = MaterialTheme.typography.titleMedium)
                    val rest = status?.optJSONObject("rest")
                    if (rest != null) {
                        Text("${rest.optString("name", "Rest")} · ${(rest.optLong("remainingMs").coerceAtLeast(0) + 59_999) / 60_000} min left", color = SoftText)
                        if (rest.optBoolean("strict")) Text("Strict rest cannot be ended early.", color = SoftText)
                        else OutlinedButton(enabled = canManageRest, onClick = { send("/v1/action", JSONObject().put("action", "stop-rest").toString()) }) { Text("End laptop rest") }
                    } else {
                        Text("Pause the laptop schedule for time away.", color = SoftText, style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("Bio" to 2, "Quick" to 5, "Dinner" to 30, "Lunch" to 60, "2 hours" to 120).forEach { (name, minutes) ->
                                AssistChip(onClick = { restName = name; restMinutes = minutes.toString() }, label = { Text(name) })
                            }
                        }
                        OutlinedTextField(value = restName, onValueChange = { restName = it.take(80) }, label = { Text("Rest name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = restMinutes, onValueChange = { restMinutes = it.filter(Char::isDigit).take(3) }, label = { Text("Minutes (1–720)") }, singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(checked = restStrict, onCheckedChange = { restStrict = it }); Text("Strict rest") }
                        val minutes = restMinutes.toIntOrNull() ?: 0
                        OutlinedButton(enabled = canControl && status?.optBoolean("strictBreak") != true && status?.optBoolean("focusActive") != true && restName.isNotBlank() && minutes in 1..720, onClick = { confirmAction = "start-rest" }) { Text("Start laptop rest") }
                    }
                }
            }
            Surface(color = Panel, shape = MaterialTheme.shapes.large, border = BorderStroke(1.dp, Outline), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Laptop Focus", style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(15, 30, 60, 90).forEach { minutes -> FilterChip(selected = focusMinutes == minutes, onClick = { focusMinutes = minutes }, label = { Text("${minutes}m") }) } }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("strict", "semi-strict").forEach { option -> FilterChip(selected = focusMode == option, onClick = { focusMode = option }, label = { Text(option.replaceFirstChar { it.uppercase() }) }) } }
                    OutlinedButton(enabled = canControl && status?.optBoolean("strictBreak") != true && status?.optBoolean("focusActive") != true, onClick = { confirmAction = "start-focus" }) { Text("Start laptop Focus") }
                }
            }
            Surface(color = Panel, shape = MaterialTheme.shapes.large, border = BorderStroke(1.dp, Outline), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Adjust current activity or break", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                durations("extendOptions", listOf(2, 5, 10, 15)).forEach { minutes -> TextButton(enabled = canControl, onClick = { send("/v1/action", "{\"action\":\"extend\",\"minutes\":$minutes}") }) { Text("+${minutes}m") } }
                durations("preponeOptions", listOf(1, 2, 5)).forEach { minutes -> TextButton(enabled = canShorten, onClick = { send("/v1/action", "{\"action\":\"reduce\",\"minutes\":$minutes}") }) { Text("−${minutes}m") } }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(enabled = canShorten, onClick = { send("/v1/action", "{\"action\":\"reset-duration\"}") }) { Text("Reset duration") }
                TextButton(enabled = canShorten, onClick = { send("/v1/action", "{\"action\":\"undo\"}") }) { Text("Undo") }
            }
            }
            }
            Text("Laptop schedules can be viewed in Schedules. Phone schedules and settings still run separately.", color = SoftText, style = MaterialTheme.typography.bodySmall)
            TextButton(enabled = !busy, onClick = { runCatching { vault.clear(); LaptopConfiguration(context).clear() }.onSuccess { paired = false; status = null; message = "Pairing removed from this phone. Revoke the phone on the laptop too." }.onFailure { message = "Could not remove this pairing." } }) { Text("Forget laptop on this phone") }
        } else {
            Button(enabled = !busy, onClick = { scanning = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if (busy) "Connecting…" else "Scan laptop QR code") }
            TextButton(enabled = !busy, onClick = { manualEntry = !manualEntry }) { Text(if (manualEntry) "Hide manual entry" else "Enter code manually") }
            if (manualEntry) {
                OutlinedTextField(code, { code = it }, enabled = !busy, label = { Text("Laptop pairing code") }, modifier = Modifier.fillMaxWidth(), visualTransformation = PasswordVisualTransformation())
                OutlinedButton(enabled = !busy && code.isNotBlank(), onClick = { connect(code) }) { Text("Pair laptop") }
            }
        }
        message?.let { Text(it) }
    }
}
