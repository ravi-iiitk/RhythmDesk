package app.rhythmdesk.mobile

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

val Ink = Color(0xFF0B1020)
val Panel = Color(0xFF151E31)
val PanelRaised = Color(0xFF1B2940)
val Mint = Color(0xFF66E2C4)
val SoftText = Color(0xFF9EACC4)
val Outline = Color(0xFF2E3C54)

@Composable
fun RhythmTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(primary = Mint, onPrimary = Color(0xFF09251F), secondary = Color(0xFF9CBBFF),
            background = Ink, surface = Panel, surfaceVariant = PanelRaised, onSurface = Color(0xFFF0F5FF),
            onSurfaceVariant = SoftText, outline = Outline, error = Color(0xFFFF8E91)),
        shapes = Shapes(extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(24.dp)),
        content = content,
    )
}
