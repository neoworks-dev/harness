// The settings of an issue or pull request, as one sheet: title, labels, assignees, milestone,
// issue type and the organization's issue fields. Nothing is sent until Save, and then only what
// changed (`edit` for the first five, `set_field` for each field).
package dev.neoworks.neo.github

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.neoworks.ui.Button
import dev.neoworks.ui.ButtonVariant
import dev.neoworks.ui.LoadingSpinner
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography

@Composable
fun SettingsSheet(viewModel: GithubItemViewModel, state: ItemState, detail: Detail, onClose: () -> Unit) {
    LaunchedEffect(Unit) { viewModel.loadSettings() }
    val data = state.settings
    if (data == null) {
        Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
            LoadingSpinner(color = NeoTheme.colors.muted)
        }
        return
    }
    Form(viewModel, state, detail, data, onClose)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Form(viewModel: GithubItemViewModel, state: ItemState, detail: Detail, data: SettingsData, onClose: () -> Unit) {
    val colors = NeoTheme.colors
    val before = remember(detail) { IssueSettings.of(detail) }
    var title by remember(detail.number) { mutableStateOf(detail.title) }
    var labels by remember(detail.number) { mutableStateOf(before.labels) }
    var assignees by remember(detail.number) { mutableStateOf(before.assignees) }
    var milestone by remember(detail.number) { mutableStateOf(before.milestone) }
    var issueType by remember(detail.number) { mutableStateOf(before.issueType) }
    var values by remember(detail.number, data.values) { mutableStateOf(data.values) }
    val after = IssueSettings(title, labels, assignees, milestone, issueType)
    val dirty = editArgs("", viewModel.kind, detail.number, before, after) != null || fieldChanges(data.fields, data.values, values).isNotEmpty()
    // The issue's own labels first, then the repository's others.
    val allLabels = remember(data, detail) {
        val known = data.labels.associateBy { it.name }
        (detail.labels.map { known[it] ?: Label(it) } + data.labels.filter { it.name !in detail.labels })
    }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (detail.isPr) "Pull request settings" else "Issue settings",
                Modifier.weight(1f),
                style = NeoTypography.Title.copy(fontWeight = FontWeight.Medium),
            )
            Button(
                onClick = {
                    viewModel.saveSettings(after, values) { ok -> if (ok) onClose() }
                },
                variant = ButtonVariant.Primary,
                enabled = dirty && !state.busy,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Save") }
        }
        Section("Title") {
            GhField(title, { title = it }, "Title", minHeight = 48)
        }
        if (allLabels.isNotEmpty()) {
            Section("Labels") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    allLabels.forEach { label ->
                        Chip(label.name, label.name in labels, dot = Color((0xFF000000 or label.rgb).toInt())) {
                            labels = if (label.name in labels) labels - label.name else labels + label.name
                        }
                    }
                }
            }
        }
        if (data.people.isNotEmpty()) {
            Section("Assignees") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Whoever is assigned and can't be offered (left the repository) stays listed, to be removed.
                    (data.people.map { it.login } + (before.assignees - data.people.map { it.login }.toSet())).forEach { login ->
                        Chip(login, login in assignees) {
                            assignees = if (login in assignees) assignees - login else assignees + login
                        }
                    }
                }
            }
        }
        if (data.milestones.isNotEmpty() || milestone.isNotEmpty()) {
            Section("Milestone") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("None", milestone.isEmpty()) { milestone = "" }
                    (data.milestones + listOf(milestone).filter { it.isNotEmpty() && it !in data.milestones }).forEach {
                        Chip(it, milestone == it) { milestone = it }
                    }
                }
            }
        }
        if (data.issueTypes.isNotEmpty()) {
            Section("Type") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("None", issueType.isEmpty()) { issueType = "" }
                    data.issueTypes.forEach { Chip(it, issueType == it) { issueType = it } }
                }
            }
        }
        data.fields.forEach { field ->
            Section(field.name) {
                if (field.isSelect) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        field.options.forEach { option ->
                            Chip(option, values[field.name] == option) { values = values + (field.name to option) }
                        }
                    }
                } else {
                    GhField(
                        values[field.name].orEmpty(),
                        { values = values + (field.name to it) },
                        if (field.dataType == "date") "YYYY-MM-DD" else field.name,
                        singleLine = true,
                        keyboard = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            keyboardType = if (field.dataType == "number") KeyboardType.Decimal else KeyboardType.Text,
                        ),
                    )
                }
            }
        }
        if (data.labels.isEmpty() && data.people.isEmpty() && data.fields.isEmpty()) {
            Text(
                "Nothing else to set here.",
                Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                style = NeoTypography.BodySmall,
                color = colors.faint,
            )
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title.uppercase(), style = NeoTypography.Label, color = NeoTheme.colors.muted)
        content()
    }
}

/** A choice as a pill a finger can hit: filled when picked; [dot] is a label's colour. */
@Composable
private fun Chip(text: String, selected: Boolean, dot: Color? = null, onClick: () -> Unit) {
    val colors = NeoTheme.colors
    Row(
        Modifier
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .background(if (selected) colors.accent.copy(alpha = 0.16f) else colors.sunken)
            .border(1.dp, if (selected) colors.accent else colors.line, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (dot != null) Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
        Text(
            text,
            style = NeoTypography.BodySmall.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
            color = if (selected) colors.text else colors.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
