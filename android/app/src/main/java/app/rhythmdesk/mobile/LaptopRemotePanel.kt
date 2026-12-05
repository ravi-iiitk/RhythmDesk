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
    fun send(path: String, body: String = "") {
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching {
                val p = vault.load() ?: error("No pairing")
                val client = PinnedLaptopClient(p.host, p.port, p.deviceId, p.secret, p.certificateFingerprint)
                val response = JSONObject(client.request(if (path == "/v1/status") "GET" else "POST", path, body))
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
        while (paired && enabled) {
            if (!busy) send("/v1/status")
            delay(10_000)
        }
    }
    if (scanning) PairingScanner(onDismiss = { scanning = false }, onManual = { scanning = false; manualEntry = true }, onCode = { scanning = false; connect(it) })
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
                        Text("Paired", style = MaterialTheme.typography.headlineSmall)
                        Text("Refresh to see what's happening on your laptop.", color = SoftText)
                    } else {
                        val remaining = info.optLong("remainingMs", 0).coerceAtLeast(0) / 1000
                        val phase = info.optString("phaseLabel").ifBlank { info.optString("phase", "unknown").replace('-', ' ').replace('_', ' ').replaceFirstChar { it.uppercase() } }
                        info.optString("scheduleName").takeIf { it.isNotBlank() && it != "null" }?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = SoftText) }
                        Text(phase, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                        Text(if (remaining >= 3600) "%d:%02d:%02d".format(remaining / 3600, remaining / 60 % 60, remaining % 60) else "%02d:%02d".format(remaining / 60, remaining % 60), fontSize = 48.sp, lineHeight = 52.sp, fontWeight = FontWeight.SemiBold, color = Mint)
                        val total = info.optLong("totalMs", 0)
                        if (total > 0) LinearProgressIndicator(progress = { (1f - info.optLong("remainingMs", 0).toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(6.dp), color = Mint, trackColor = Outline)
                        Text(if (info.optBoolean("disciplineActive")) "Discipline active · controls unavailable" else if (info.optBoolean("strictBreak")) "Strict break · shortening is unavailable" else if (info.optBoolean("paused")) "Paused on laptop" else "Time remaining · updates about every 10 seconds", color = SoftText, style = MaterialTheme.typography.bodySmall)
                        info.optString("nextLabel").takeIf { it.isNotBlank() && it != "null" }?.let { Text("Up next: $it", color = SoftText, style = MaterialTheme.typography.bodyMedium) }
                    }
                    OutlinedButton(enabled = enabled && !busy, onClick = { send("/v1/status") }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Connecting…" else "Refresh laptop status") }
                }
            }
            val canControl = enabled && !busy && status != null && status?.optBoolean("disciplineActive", false) != true
            val canShorten = canControl && status?.optBoolean("strictBreak", false) != true
            val canSkip = canControl && (status?.optBoolean("canSkip", true) == true)
            val canPostpone = canControl && (status?.optBoolean("canPostpone", true) == true)
            val options = status?.optJSONArray("postponeOptions")?.let { array -> (0 until array.length()).map { array.optInt(it) }.filter { it in 1..60 }.distinct() } ?: listOf(2, 5)
            Surface(color = Panel, shape = MaterialTheme.shapes.large, border = BorderStroke(1.dp, Outline), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Activity controls", style = MaterialTheme.typography.titleMedium)
            Text("Actions follow the laptop's schedule and strict rules.", color = SoftText, style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(enabled = canControl, onClick = { send("/v1/action", "{\"action\":\"restart\"}") }) { Text("Restart") }
                OutlinedButton(enabled = canSkip, onClick = { send("/v1/action", "{\"action\":\"skip\"}") }) { Text("Skip") }
                OutlinedButton(enabled = canControl, onClick = { send("/v1/action", if (status?.optBoolean("paused") == true) "{\"action\":\"resume\"}" else "{\"action\":\"pause\"}") }) { Text(if (status?.optBoolean("paused") == true) "Resume" else "Pause") }
            }
            if (canPostpone && options.isNotEmpty()) {
                Text("Postpone", style = MaterialTheme.typography.labelLarge, color = SoftText)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { options.forEach { minutes -> OutlinedButton(enabled = canPostpone, onClick = { send("/v1/action", "{\"action\":\"postpone\",\"minutes\":$minutes}") }) { Text("${minutes}m") } } }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (status?.optBoolean("waitingNext", true) == true) OutlinedButton(enabled = canControl, onClick = { send("/v1/action", "{\"action\":\"start-next\"}") }) { Text("Start next") }
                if (status?.optBoolean("pendingBreak", true) == true) OutlinedButton(enabled = canControl, onClick = { send("/v1/action", "{\"action\":\"start-pending\"}") }) { Text("Take pending break") }
            }
            }
            }
            Surface(color = Panel, shape = MaterialTheme.shapes.large, border = BorderStroke(1.dp, Outline), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Adjust current activity or break", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(2, 5).forEach { minutes -> TextButton(enabled = canControl, onClick = { send("/v1/action", "{\"action\":\"extend\",\"minutes\":$minutes}") }) { Text("+${minutes}m") } }
                listOf(1, 2).forEach { minutes -> TextButton(enabled = canShorten, onClick = { send("/v1/action", "{\"action\":\"reduce\",\"minutes\":$minutes}") }) { Text("−${minutes}m") } }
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
