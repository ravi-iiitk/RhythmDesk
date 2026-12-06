package app.rhythmdesk.mobile

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
fun LaptopDisciplinePanel(context: Context) {
    val store = remember { LaptopConfiguration(context) }
    val vault = remember { PairingVault(context) }
    var snapshot by remember { mutableStateOf(store.load()) }
    var updatedAt by remember { mutableLongStateOf(store.lastSync()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val paired = remember { runCatching { vault.load() != null }.getOrDefault(false) }
    val scope = rememberCoroutineScope()
    fun refresh() {
        if (loading || !paired) return
        loading = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { store.refresh(vault) } }
            loading = false
            result.onSuccess { snapshot = it; updatedAt = store.lastSync(); error = null }
                .onFailure { error = "Could not sync. Showing the last saved copy if available; check the laptop connection." }
        }
    }
    LaunchedEffect(paired) {
        if (paired) while (true) { refresh(); delay(300_000) }
    }
    Surface(color = PanelRaised, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Laptop sessions · read-only", style = MaterialTheme.typography.titleMedium)
            Text("For reference. Edit these on your laptop; they do not create phone sessions.", color = SoftText, style = MaterialTheme.typography.bodySmall)
            if (updatedAt > 0) Text("Last synced: ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(updatedAt))}", color = SoftText, style = MaterialTheme.typography.bodySmall)
            if (paired) OutlinedButton(onClick = { refresh() }, enabled = !loading) { Text(if (loading) "Syncing…" else "Sync from laptop") }
            if (!paired) Text("Pair a laptop to view its sessions.", color = SoftText, style = MaterialTheme.typography.bodySmall)
            val sessions = snapshot?.let { LaptopDisciplineSnapshot.parse(it) }
            if (snapshot != null && sessions == null) Text("Update and restart RhythmDesk on the laptop to show its Discipline sessions.", color = SoftText, style = MaterialTheme.typography.bodySmall)
            if (sessions?.isEmpty() == true) Text("No laptop Discipline sessions.", color = SoftText, style = MaterialTheme.typography.bodySmall)
            sessions?.forEach { session ->
                HorizontalDivider()
                Text(session.name, style = MaterialTheme.typography.titleSmall)
                Text("${session.start} – ${session.end}${if (session.end < session.start) " (next day)" else ""} · ${if (session.strict) "Strict" else "Flexible"} · ${if (session.enabled) "Enabled" else "Disabled"}", style = MaterialTheme.typography.bodySmall)
                Text(session.repeat, color = SoftText, style = MaterialTheme.typography.bodySmall)
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
