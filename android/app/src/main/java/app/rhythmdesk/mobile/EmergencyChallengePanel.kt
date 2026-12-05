package app.rhythmdesk.mobile

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Presented by a protected session; completion is deliberately delegated to its owner. */
@Composable
fun EmergencyChallengePanel(onCancel: () -> Unit, onComplete: () -> Unit) {
    var startedAt by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var challenge by remember { mutableStateOf(EmergencyChallenge.create(startedAt)) }
    var seen by remember { mutableStateOf(challenge.questions.map { it.prompt }.toSet()) }
    var now by remember { mutableLongStateOf(startedAt) }
    var answer by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var generation by remember { mutableIntStateOf(0) }
    LaunchedEffect(generation) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            if (challenge.expired(now)) {
                startedAt = now
                challenge = EmergencyChallenge.create(now, seen)
                seen = seen + challenge.questions.map { it.prompt }
                answer = ""
                error = "Time expired. A fresh set of 20 questions has started."
                generation++
                break
            }
            delay(250)
        }
    }
    val remaining = ((EmergencyChallenge.TIME_LIMIT_MS - (now - startedAt)).coerceAtLeast(0) + 999) / 1000
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Emergency access", style = MaterialTheme.typography.headlineSmall)
        Text("Answer 20 questions correctly within 10 minutes. If time runs out, a new set starts.")
        Text("Question ${challenge.currentIndex + 1} of 20 · %d:%02d left".format(remaining / 60, remaining % 60))
        Text(challenge.current(now)?.prompt ?: "Preparing a new question…", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(answer, { answer = it }, label = { Text("Answer") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val attemptTime = SystemClock.elapsedRealtime()
                val value = answer.trim().toIntOrNull()
                when {
                    challenge.expired(attemptTime) -> { now = attemptTime; error = "Time expired." }
                    value == null -> error = "Enter a whole-number answer."
                    !challenge.submit(value, attemptTime) -> error = "That answer is not correct. Try again."
                    challenge.complete(attemptTime) -> onComplete()
                    else -> { answer = ""; error = null; generation++ }
                }
            }) { Text("Check answer") }
            OutlinedButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}
