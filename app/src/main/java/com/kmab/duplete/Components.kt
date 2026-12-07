package com.kmab.duplete

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
internal fun ActionIcon(drawable: Int, description: String? = null, size: Dp = 20.dp, tint: Color = LocalContentColor.current,
                        modifier: Modifier = Modifier) {
    Icon(painterResource(drawable), description, modifier.size(size), tint)
}

/** A full screen with a back affordance. Content is centred and capped so lines stay readable on tablets. */
@Composable
internal fun Page(
    title: String, back: () -> Unit, backLabel: String = "Back",
    actions: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit,
) {
    Surface(Modifier.fillMaxSize(), color = colors.bg, contentColor = colors.text) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
            val gutter = if (maxWidth >= 600.dp) Space.wideGutter else Space.gutter
            Column(Modifier.widthIn(max = Space.maxContent).fillMaxSize()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = gutter - 12.dp, end = gutter - 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = back) { ActionIcon(R.drawable.ic_back, backLabel, 22.dp) }
                    Text(title, Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() },
                        style = Type.headline, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    actions()
                }
                Column(Modifier.fillMaxSize().padding(horizontal = gutter), content = content)
            }
        }
    }
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.semantics { heading() }, style = Type.label, color = colors.muted)
}

/** A filled block that groups related content. Blocks are separated by space, never by lines. */
@Composable
internal fun Panel(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, clickLabel: String? = null,
                   padding: PaddingValues = PaddingValues(16.dp), tone: Color = colors.surface,
                   content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.clip(MaterialTheme.shapes.large).background(tone)
        .then(if (onClick != null) Modifier.clickable(onClickLabel = clickLabel, onClick = onClick) else Modifier)
        .padding(padding), content = content)
}

@Composable
internal fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: Int? = null,
                           enabled: Boolean = true, danger: Boolean = false) {
    Button(onClick, modifier.heightIn(min = 48.dp), enabled, shape = CircleShape,
        colors = if (danger) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError) else ButtonDefaults.buttonColors(),
        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp)) {
        if (icon != null) { ActionIcon(icon, size = 18.dp); Spacer(Modifier.width(8.dp)) }
        Text(text, style = Type.label)
    }
}

@Composable
internal fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: Int? = null, enabled: Boolean = true) {
    Button(onClick, modifier.heightIn(min = 48.dp), enabled, shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = colors.surface2, contentColor = colors.text,
            disabledContainerColor = colors.surface, disabledContentColor = colors.muted),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
        if (icon != null) { ActionIcon(icon, size = 18.dp); Spacer(Modifier.width(8.dp)) }
        Text(text, style = Type.label)
    }
}

@Composable
internal fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, muted: Boolean = false) {
    TextButton(onClick, modifier.heightIn(min = 48.dp), enabled, shape = CircleShape,
        colors = ButtonDefaults.textButtonColors(contentColor = if (muted) colors.muted else colors.accentText)) {
        Text(text, style = Type.label)
    }
}

/** Sizes, bitrates and durations, set in the telemetry face so columns of numbers are easy to compare. */
@Composable
internal fun Measurements(values: List<String>, modifier: Modifier = Modifier, color: Color = colors.muted) {
    if (values.isEmpty()) return
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        values.forEach { Text(it, style = Type.mono, color = color) }
    }
}

internal enum class Verdict(val label: String, val icon: Int) {
    Keep("keep", R.drawable.ic_check), Remove("remove", R.drawable.ic_trash), Choose("choose a keeper", R.drawable.ic_alert)
}

@Composable
internal fun Verdict.tone(): Color = when (this) {
    Verdict.Keep -> colors.keep
    Verdict.Remove -> colors.remove
    Verdict.Choose -> colors.open
}

/** Keep or remove, always spelled out. Colour repeats the state and never carries it alone. */
@Composable
internal fun KeepSwitch(marked: Boolean, change: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.clip(CircleShape).background(colors.surface2).padding(3.dp).selectableGroup()) {
        for (option in listOf(Verdict.Keep, Verdict.Remove)) {
            val active = marked == (option == Verdict.Remove)
            val tone = option.tone()
            val fill by animateColorAsState(if (!active) Color.Transparent else if (option == Verdict.Remove) colors.removeSoft
                else tone.copy(alpha = if (colors.dark) .2f else .16f), label = "choice")
            Row(Modifier.clip(CircleShape).selectable(active, role = Role.RadioButton) { if (!active) change(option == Verdict.Remove) }
                .clip(CircleShape).background(fill).heightIn(min = 42.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (active) ActionIcon(option.icon, size = 16.dp, tint = tone)
                Text(option.label, style = Type.label, color = if (active) colors.text else colors.muted)
            }
        }
    }
}

@Composable
internal fun VerdictTag(verdict: Verdict, modifier: Modifier = Modifier) {
    val tone = verdict.tone()
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        ActionIcon(verdict.icon, size = 14.dp, tint = tone)
        Text(verdict.label, style = Type.small, color = tone)
    }
}

@Composable
internal fun SwitchRow(label: String, checked: Boolean, change: (Boolean) -> Unit, detail: String? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(checked, role = Role.Switch, onValueChange = change)
        .semantics { stateDescription = if (checked) "On" else "Off" }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(label, style = Type.body)
            if (detail != null) Text(detail, style = Type.small, color = colors.muted)
        }
        Switch(checked, onCheckedChange = null, colors = SwitchDefaults.colors(
            checkedTrackColor = colors.accent, checkedThumbColor = colors.onAccent,
            uncheckedTrackColor = colors.surface2, uncheckedThumbColor = colors.muted, uncheckedBorderColor = colors.line2))
    }
}

@Composable
internal fun Choice(selected: Boolean, label: String, onClick: () -> Unit) {
    FilterChip(selected, onClick, { Text(label, Modifier.padding(horizontal = 4.dp), style = Type.label) }, Modifier.heightIn(min = 40.dp), shape = CircleShape,
        colors = FilterChipDefaults.filterChipColors(containerColor = colors.surface, labelColor = colors.muted,
            selectedContainerColor = colors.accentSoft, selectedLabelColor = colors.text), border = null)
}

@Composable
internal fun SearchField(query: String, change: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    OutlinedTextField(query, change, modifier, singleLine = true, shape = CircleShape, textStyle = Type.body,
        placeholder = { Text(hint, style = Type.body, color = colors.muted) },
        colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = colors.surface, focusedContainerColor = colors.surface,
            unfocusedBorderColor = Color.Transparent, focusedBorderColor = colors.accent, cursorColor = colors.accent),
        leadingIcon = { ActionIcon(R.drawable.ic_search, tint = colors.muted) },
        trailingIcon = { if (query.isNotEmpty()) IconButton({ change("") }) { ActionIcon(R.drawable.ic_close, "Clear search") } })
}

/** A message with one way forward, for empty lists and blocked states. */
@Composable
internal fun Notice(text: String, modifier: Modifier = Modifier, tone: Color = colors.muted, icon: Int? = null) {
    Row(modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (icon != null) ActionIcon(icon, size = 18.dp, tint = tone)
        Text(text, style = Type.body, color = if (icon != null) colors.text else tone)
    }
}

/** Match and keeper reasons arrive as clues joined by a middle dot. One clue per line is easier to weigh. */
@Composable
internal fun Evidence(text: String, modifier: Modifier = Modifier, style: androidx.compose.ui.text.TextStyle = Type.body,
                      color: Color = colors.text) {
    Column(modifier) {
        text.split(" · ").forEach { clue -> Text(clue.trim().replaceFirstChar { it.uppercase() }, style = style, color = color) }
    }
}
