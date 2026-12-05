package app.rhythmdesk.mobile

import android.app.TimePickerDialog
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun TimePickerField(label: String, value: String, onChange: (String) -> Unit) {
    val context = LocalContext.current
    val parsed = runCatching { LocalTime.parse(value) }.getOrNull()
    val shown = parsed?.format(DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())) ?: "Choose a time"
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = SoftText)
        OutlinedButton(onClick = {
            val now = parsed ?: LocalTime.now()
            TimePickerDialog(context, { _, h, m -> onChange("%02d:%02d".format(Locale.US, h, m)) }, now.hour, now.minute, false).show()
        }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(shown); Text("Change", color = Mint) }
        }
    }
}
