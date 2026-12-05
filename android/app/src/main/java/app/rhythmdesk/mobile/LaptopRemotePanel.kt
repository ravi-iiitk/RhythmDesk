package app.rhythmdesk.mobile

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
fun LaptopRemotePanel(context: Context, enabled: Boolean) {
    val vault = remember { PairingVault(context) }
    val scope = rememberCoroutineScope()
    var paired by remember { mutableStateOf(runCatching { vault.load() != null }.getOrDefault(false)) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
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
            }.onFailure { status = null; message = "Laptop unavailable or request rejected. Check the connection and try again." }
        }
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Laptop remote", style = MaterialTheme.typography.headlineSmall)
        Text("Connect with a short-lived pairing code on the same network. Laptop schedule rules still apply to every action.")
        if (!enabled) Text("Choose Laptop remote only or Phone and laptop mode to connect.")
        if (paired) {
            Text("Pairing saved on this phone.")
            OutlinedButton(enabled = enabled && !busy, onClick = { send("/v1/status") }) { Text("Refresh laptop status") }
            status?.let { info ->
                val remaining = info.optLong("remainingMs", 0).coerceAtLeast(0) / 1000
                Text("Laptop: ${info.optString("phase", "unknown")} · %02d:%02d${if (info.optBoolean("paused", false)) " · paused" else ""}".format(remaining / 60, remaining % 60))
                if (info.optBoolean("disciplineActive", false)) Text("Laptop Discipline is active; controls are unavailable.")
            }
            val canControl = enabled && !busy && status != null && status?.optBoolean("disciplineActive", false) != true
            Row {
                OutlinedButton(enabled = canControl, onClick = { send("/v1/action", "{\"action\":\"restart\"}") }) { Text("Restart") }
                OutlinedButton(enabled = canControl, onClick = { send("/v1/action", "{\"action\":\"skip\"}") }) { Text("Skip") }
                OutlinedButton(enabled = canControl, onClick = { send("/v1/action", if (status?.optBoolean("paused") == true) "{\"action\":\"resume\"}" else "{\"action\":\"pause\"}") }) { Text(if (status?.optBoolean("paused") == true) "Resume" else "Pause") }
            }
            Row { listOf(2, 5).forEach { minutes -> TextButton(enabled = canControl, onClick = { send("/v1/action", "{\"action\":\"postpone\",\"minutes\":$minutes}") }) { Text("Postpone ${minutes}m") } } }
            Row {
                OutlinedButton(enabled = canControl, onClick = { send("/v1/action", "{\"action\":\"start-next\"}") }) { Text("Start next") }
                OutlinedButton(enabled = canControl, onClick = { send("/v1/action", "{\"action\":\"start-pending\"}") }) { Text("Take break") }
            }
            Text("Adjust current activity or break", style = MaterialTheme.typography.titleSmall)
            Row {
                listOf(2, 5).forEach { minutes -> TextButton(enabled = canControl, onClick = { send("/v1/action", "{\"action\":\"extend\",\"minutes\":$minutes}") }) { Text("+${minutes}m") } }
                listOf(1, 2).forEach { minutes -> TextButton(enabled = canControl, onClick = { send("/v1/action", "{\"action\":\"reduce\",\"minutes\":$minutes}") }) { Text("−${minutes}m") } }
            }
            Row {
                TextButton(enabled = canControl, onClick = { send("/v1/action", "{\"action\":\"reset-duration\"}") }) { Text("Reset duration") }
                TextButton(enabled = canControl, onClick = { send("/v1/action", "{\"action\":\"undo\"}") }) { Text("Undo") }
            }
            OutlinedButton(enabled = !busy, onClick = { runCatching { vault.clear() }.onSuccess { paired = false; message = "Pairing removed from this phone. Revoke the phone on the laptop too." }.onFailure { message = "Could not remove this pairing." } }) { Text("Forget on phone") }
        } else {
            OutlinedTextField(code, { code = it }, enabled = enabled && !busy, label = { Text("Laptop pairing code") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            Button(enabled = enabled && !busy && code.isNotBlank(), onClick = {
                busy = true
                val supplied = code
                code = ""
                scope.launch {
                    val result = withContext(Dispatchers.IO) { runCatching { PairingClient(vault).connect(supplied) } }
                    busy = false
                    if (result.isSuccess) { paired = true; message = "Laptop pairing saved." }
                    else message = "Could not pair. Check the code, laptop and network, then request a new code."
                }
            }) { Text(if (busy) "Connecting…" else "Pair laptop") }
        }
        message?.let { Text(it) }
    }
}
