package com.tml.pockethoster.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerConfigCategory
import com.tml.pockethoster.domain.ServerConfigParameter
import com.tml.pockethoster.domain.ServerConfigParameters
import com.tml.pockethoster.domain.ServerConfigValueType

/**
 * The serverconfig.txt editor, shared by Android (Server settings → Server config) and iOS (the
 * server dialog). It lists the parameters of [ServerConfigParameters]; the user adds only the ones
 * they want to change, edits them, and Save hands [onSave] the server with them applied (`secure`
 * goes to the Anti-cheat switch, the rest to customConfig). The keys the app writes from its own
 * settings are not offered.
 *
 * [onClose] shows a back arrow in the header (iOS full-screen); null leaves navigation to the host.
 */
@Composable
fun ServerConfigEditor(
    server: ServerConfig,
    serverRunning: Boolean,
    saving: Boolean,
    onSave: (ServerConfig) -> Unit,
    modifier: Modifier = Modifier,
    saveError: String? = null,
    onClose: (() -> Unit)? = null,
) {
    // Re-seeded whenever the saved server changes (after a save), so the editor shows what is saved.
    val saved = remember(server) { ServerConfigParameters.editorValues(server) }
    val values = remember(server) { mutableStateMapOf<String, String>().apply { putAll(saved) } }
    var query by remember(server.id) { mutableStateOf("") }
    var category by remember(server.id) { mutableStateOf<ServerConfigCategory?>(null) }

    val current = values.toMap()
    val dirty = current != saved
    val hasErrors = current.any { (key, value) -> ServerConfigParameters.byKey(key)?.validate(value) != null }
    val shown = ServerConfigParameters.search(query, category)
    val setCount = current.keys.count { !ServerConfigParameters.isLinked(it) }

    Column(modifier = modifier.fillMaxSize()) {
        // Header: file name, what is set, Save.
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = if (onClose != null) 4.dp else 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onClose != null) {
                IconButton(onClick = onClose, enabled = !saving) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "serverconfig.txt",
                    style = MaterialTheme.typography.titleLarge,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    when {
                        dirty -> "Unsaved changes"
                        setCount == 0 -> "All parameters on their defaults"
                        setCount == 1 -> "1 custom parameter"
                        else -> "$setCount custom parameters"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (dirty) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(
                onClick = { onSave(ServerConfigParameters.applyEditorValues(server, values.toMap())) },
                enabled = dirty && !hasErrors && !saving,
                shape = RoundedCornerShape(12.dp),
            ) {
                if (saving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text("Save")
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (serverRunning) {
                item(key = "running") {
                    EditorBanner(
                        icon = Icons.Outlined.WarningAmber,
                        text = "The server is running. Saved changes are written to serverconfig.txt on its next start.",
                        accent = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
            if (saveError != null) {
                item(key = "error") {
                    EditorBanner(icon = Icons.Outlined.WarningAmber, text = saveError, accent = MaterialTheme.colorScheme.error)
                }
            }
            item(key = "search") {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Search parameters") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    trailingIcon = if (query.isNotEmpty()) {
                        { IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, contentDescription = "Clear search") } }
                    } else {
                        null
                    },
                    shape = RoundedCornerShape(14.dp),
                )
            }
            item(key = "chips") {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CategoryChip("All", current.keys.count { !ServerConfigParameters.isLinked(it) }, category == null) { category = null }
                    ServerConfigCategory.entries.forEach { c ->
                        val count = current.keys.count { key ->
                            !ServerConfigParameters.isLinked(key) && ServerConfigParameters.byKey(key)?.category == c
                        }
                        CategoryChip(c.label, count, category == c) { category = if (category == c) null else c }
                    }
                }
            }
            item(key = "info-${category?.name ?: "all"}") {
                EditorBanner(
                    icon = Icons.Outlined.Info,
                    text = category?.info
                        ?: "Add only the parameters you want to change; everything else keeps its default. " +
                            "World name, size, difficulty, seed, players, port, password and MOTD stay in World/General settings.",
                    accent = MaterialTheme.colorScheme.primary,
                )
            }
            if (shown.isEmpty()) {
                item(key = "empty") {
                    Text(
                        "No parameter matches \"${query.trim()}\".",
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(shown, key = { it.key }) { parameter ->
                ParameterCard(
                    parameter = parameter,
                    value = values[parameter.key],
                    enabled = !saving,
                    onAdd = { values[parameter.key] = parameter.defaultValue },
                    onChange = { values[parameter.key] = it },
                    onRemove = { values.remove(parameter.key) },
                )
            }
        }
    }
}

@Composable
private fun CategoryChip(label: String, count: Int, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(if (count > 0) "$label · $count" else label) },
        shape = RoundedCornerShape(10.dp),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    )
}

@Composable
private fun EditorBanner(icon: ImageVector, text: String, accent: Color) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = accent.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun Badge(text: String, color: Color, icon: ImageVector? = null) {
    Surface(shape = RoundedCornerShape(8.dp), color = color.copy(alpha = 0.14f)) {
        Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(12.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(text, style = MaterialTheme.typography.labelSmall, color = color, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun ParameterCard(
    parameter: ServerConfigParameter,
    value: String?,
    enabled: Boolean,
    onAdd: () -> Unit,
    onChange: (String) -> Unit,
    onRemove: () -> Unit,
) {
    val linked = ServerConfigParameters.isLinked(parameter.key)
    val isSet = value != null
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            if (isSet && !linked) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        parameter.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        parameter.key,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                when {
                    linked -> Badge("Anti-cheat switch", MaterialTheme.colorScheme.primary, Icons.Outlined.Link)
                    !isSet -> Badge("Not set", MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> IconButton(onClick = onRemove, enabled = enabled, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = "Remove ${parameter.key}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Text(parameter.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (value == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Default: ${parameter.displayValue(parameter.defaultValue)}",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = onAdd,
                        enabled = enabled,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add")
                    }
                }
            } else {
                ValueEditor(parameter, value, enabled, onChange)
                Text(
                    "Default: ${parameter.displayValue(parameter.defaultValue)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ValueEditor(parameter: ServerConfigParameter, value: String, enabled: Boolean, onChange: (String) -> Unit) {
    val error = parameter.validate(value)
    when (val type = parameter.type) {
        is ServerConfigValueType.Choice -> OptionDropdown(type.options, value, enabled, onChange)
        ServerConfigValueType.Bool -> OptionDropdown(listOf("0" to "Off", "1" to "On"), value, enabled, onChange)
        is ServerConfigValueType.IntRange -> OutlinedTextField(
            value = value,
            onValueChange = { text -> onChange(text.filter { it.isDigit() || it == '-' }.take(9)) },
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            singleLine = true,
            isError = error != null,
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            supportingText = { Text(error ?: "${type.min} – ${type.max}") },
            shape = RoundedCornerShape(12.dp),
        )
        is ServerConfigValueType.Text -> OutlinedTextField(
            value = value,
            onValueChange = { text -> onChange(text.filterNot { it == '\n' || it == '\r' }) },
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            singleLine = true,
            isError = error != null,
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            supportingText = error?.let { { Text(it) } },
            shape = RoundedCornerShape(12.dp),
        )
    }
}

@Composable
private fun OptionDropdown(options: List<Pair<String, String>>, value: String, enabled: Boolean, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val label = options.firstOrNull { it.first == value }?.second ?: value
    Box {
        OutlinedButton(
            onClick = { open = true },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(label, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
            Text(value, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Filled.ExpandMore, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (optionValue, optionLabel) ->
                DropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(optionLabel, modifier = Modifier.weight(1f, fill = false))
                            Spacer(Modifier.width(12.dp))
                            Text(optionValue, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    onClick = {
                        onChange(optionValue)
                        open = false
                    },
                )
            }
        }
    }
}
