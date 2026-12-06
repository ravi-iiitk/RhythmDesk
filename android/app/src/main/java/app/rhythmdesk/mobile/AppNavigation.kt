package app.rhythmdesk.mobile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

private data class NavItem(val page: String, val label: String, val icon: Int)
private val navigation = listOf(NavItem("Preview", "Today", 0), NavItem("Schedules", "Schedules", 1), NavItem("Discipline", "Discipline", 2), NavItem("Calendar", "Events", 4), NavItem("More", "More", 3))

@Composable
fun RhythmNavigation(page: String, onSelect: (String) -> Unit) {
    val selected = if (page in listOf("Devices", "Laptop", "ActivityLog", "Settings")) "More" else page
    Surface(color = Panel, tonalElevation = 0.dp, shadowElevation = 8.dp) {
        Row(Modifier.fillMaxWidth().selectableGroup().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            navigation.forEach { item ->
                val active = selected == item.page
                Column(Modifier.weight(1f).height(62.dp).selectable(selected = active, role = Role.Tab, onClick = { onSelect(item.page) }), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Box(Modifier.background(if (active) Mint.copy(alpha = .15f) else Color.Transparent, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 4.dp), contentAlignment = Alignment.Center) { NavGlyph(item.icon, if (active) Mint else SoftText) }
                    Text(item.label, style = MaterialTheme.typography.labelSmall, color = if (active) Mint else SoftText, maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun NavGlyph(icon: Int, color: Color) {
    Canvas(Modifier.size(22.dp)) {
        val s = size.width; val stroke = 2.dp.toPx()
        when (icon) {
            0 -> { drawCircle(color, radius = s * .39f, style = Stroke(stroke)); drawLine(color, Offset(s*.5f,s*.22f), Offset(s*.5f,s*.5f), stroke, StrokeCap.Round); drawLine(color, Offset(s*.5f,s*.5f), Offset(s*.7f,s*.6f), stroke, StrokeCap.Round) }
            1 -> { drawRoundRect(color, topLeft = Offset(s*.12f,s*.18f), size = androidx.compose.ui.geometry.Size(s*.76f,s*.7f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(s*.1f), style = Stroke(stroke)); drawLine(color, Offset(s*.13f,s*.4f), Offset(s*.87f,s*.4f), stroke); drawLine(color, Offset(s*.33f,s*.08f), Offset(s*.33f,s*.29f), stroke, StrokeCap.Round); drawLine(color, Offset(s*.67f,s*.08f), Offset(s*.67f,s*.29f), stroke, StrokeCap.Round) }
            2 -> { drawCircle(color, radius = s*.38f, style = Stroke(stroke)); drawCircle(Panel, radius = s*.31f, center = Offset(s*.7f,s*.3f)) }
            4 -> { drawCircle(color, radius = s*.39f, style = Stroke(stroke)); drawLine(color, Offset(s*.5f,s*.23f), Offset(s*.5f,s*.52f), stroke, StrokeCap.Round); drawLine(color, Offset(s*.5f,s*.52f), Offset(s*.7f,s*.39f), stroke, StrokeCap.Round); drawCircle(color, radius = s*.055f, center = Offset(s*.5f,s*.52f)) }
            else -> { for (x in listOf(.3f,.7f)) for (y in listOf(.3f,.7f)) drawCircle(color, radius = s*.09f, center = Offset(s*x,s*y)) }
        }
    }
}

@Composable
fun MoreScreen(onSelect: (String) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Your tools", style = MaterialTheme.typography.headlineMedium)
        Text("Make RhythmDesk work the way you do.", color = SoftText, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(4.dp))
        listOf(Triple("Device mode", "Choose where your routines run", "Devices"), Triple("Laptop remote", "Pair and control your laptop", "Laptop"), Triple("Activity log", "Review events on this phone", "ActivityLog"), Triple("Settings", "Choose activity controls", "Settings")).forEach { (title, description, destination) ->
            Surface(onClick = { onSelect(destination) }, color = Panel, shape = RoundedCornerShape(18.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Outline)) {
                Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(title, style = MaterialTheme.typography.titleMedium); Text(description, style = MaterialTheme.typography.bodySmall, color = SoftText) }
                    Text("›", style = MaterialTheme.typography.headlineSmall, color = Mint)
                }
            }
        }
    }
}
