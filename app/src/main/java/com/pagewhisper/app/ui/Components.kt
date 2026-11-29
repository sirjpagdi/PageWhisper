package com.pagewhisper.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A rounded panel. With a [title] it gets a header row (with an [icon] in an accent circle); with [collapsible] the header
 * folds the panel open and shut, and [startOpen] says how it starts.
 */
@Composable
fun PwCard(
    title: String? = null, modifier: Modifier = Modifier, icon: String? = null, collapsible: Boolean = false, startOpen: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = LocalPw.current
    var open by rememberSaveable(title) { mutableStateOf(startOpen || !collapsible) }
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier.fillMaxWidth().padding(bottom = 12.dp).clip(shape).background(c.panel).border(1.dp, c.line, shape).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (title != null) {
            Row(
                Modifier.fillMaxWidth().then(if (collapsible) Modifier.clickable { open = !open } else Modifier),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (icon != null) Box(Modifier.size(32.dp).clip(CircleShape).background(c.accent.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                    PwIcon(icon, tint = c.accent, size = 18.dp)
                }
                Text(title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = c.text)
                if (collapsible) PwIcon(if (open) "chev-up" else "chev-down", tint = c.muted, size = 22.dp)
            }
        }
        if (open) content()
    }
}

/** A small heading that groups cards: an accent dot and spaced capitals, like "YOUR LIBRARY · 5". */
@Composable
fun SectionHeader(text: String, trailing: String? = null, modifier: Modifier = Modifier.fillMaxWidth()) {
    val c = LocalPw.current
    Row(modifier.padding(start = 4.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(c.accent))
        Text(text.uppercase() + if (trailing != null) " · $trailing" else "", fontSize = 12.sp, fontWeight = FontWeight.Medium, letterSpacing = 1.4.sp, color = c.muted)
    }
}

/** A pill that can be switched on, for filters. */
@Composable
fun PwChip(text: String, selected: Boolean, icon: String? = null, onClick: () -> Unit) {
    val c = LocalPw.current
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.clip(shape).background(if (selected) c.accent.copy(alpha = 0.16f) else c.panel)
            .border(1.dp, if (selected) c.accent else c.line, shape).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) PwIcon(icon, tint = if (selected) c.accent else c.muted, size = 16.dp)
        Text(text, fontSize = 13.sp, color = if (selected) c.accent else c.muted)
    }
}

/** A big tappable tile: an icon in an accent circle, a title and a line of help. */
@Composable
fun ActionTile(icon: String, title: String, subtitle: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val c = LocalPw.current
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.clip(shape).background(c.panel).border(1.dp, c.line, shape).alpha(if (enabled) 1f else 0.5f)
            .clickable(enabled = enabled, onClick = onClick).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(c.accent.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) { PwIcon(icon, tint = c.accent, size = 22.dp) }
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.text)
        Text(subtitle, fontSize = 12.sp, lineHeight = 16.sp, color = c.muted)
    }
}

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, fontSize = 12.sp, lineHeight = 18.sp, textAlign = TextAlign.Justify, color = LocalPw.current.muted)
}

@Composable
fun Label(text: String) {
    Text(text.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp, color = LocalPw.current.muted)
}

@Composable
fun StatusText(text: String, error: Boolean = false, modifier: Modifier = Modifier) {
    if (text.isEmpty()) return
    val c = LocalPw.current
    Text(text, modifier, fontSize = 12.sp, color = if (error) c.red else c.muted)
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: String? = null) {
    val c = LocalPw.current
    Button(
        onClick, modifier.heightIn(min = 48.dp), enabled = enabled, shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = accentContentColor(c.accent)),
    ) {
        if (icon != null) { PwIcon(icon, size = 20.dp); Box(Modifier.size(8.dp)) }
        Text(text, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun SoftButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, selected: Boolean = false, icon: String? = null) {
    val c = LocalPw.current
    OutlinedButton(
        onClick, modifier.heightIn(min = 44.dp), enabled = enabled, shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (selected) c.accent else c.line),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (selected) c.accent else c.panel2,
            contentColor = if (selected) accentContentColor(c.accent) else c.text,
            disabledContainerColor = c.panel2.copy(alpha = 0.4f), disabledContentColor = c.muted,
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    ) {
        if (icon != null) { PwIcon(icon, size = 18.dp); Box(Modifier.size(6.dp)) }
        Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
    }
}

/** A row of options of which one is chosen (alignment, theme, order...): a track with the chosen option raised in the accent color. */
@Composable
fun Segmented(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    val c = LocalPw.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.panel2).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for ((id, label) in options) {
            val on = id == selected
            Box(
                Modifier.weight(1f).heightIn(min = 40.dp).clip(RoundedCornerShape(11.dp)).background(if (on) c.accent else Color.Transparent).clickable { onSelect(id) },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = if (on) accentContentColor(c.accent) else c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun CheckRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = LocalPw.current
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onChange, colors = CheckboxDefaults.colors(checkedColor = c.accent))
        Text(text, Modifier.padding(start = 4.dp), fontSize = 14.sp, color = c.text)
    }
}

@Composable
fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int = 0, display: String, onChange: (Float) -> Unit) {
    val c = LocalPw.current
    Column {
        Label(label)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Slider(value, onChange, Modifier.weight(1f), valueRange = range, steps = steps)
            Text(display, Modifier.padding(start = 10.dp), fontSize = 12.sp, color = c.muted)
        }
    }
}

@Composable
fun SheetHeader(title: String, doneText: String = "Done", onDone: () -> Unit, extra: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        extra?.invoke()
        if (extra != null) Box(Modifier.size(8.dp))
        PrimaryButton(doneText, onDone)
    }
}
