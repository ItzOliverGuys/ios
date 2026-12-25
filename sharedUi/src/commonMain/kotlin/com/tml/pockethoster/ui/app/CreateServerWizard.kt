@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalUuidApi::class, ExperimentalTime::class)

package com.tml.pockethoster.ui.app

import kotlin.random.Random
import com.tml.pockethoster.domain.PublicIpConfig
import com.tml.pockethoster.domain.FreeFrpRelay
import androidx.compose.material3.Switch
import kotlin.math.roundToInt
import androidx.compose.material3.Slider
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Casino
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.VideogameAsset
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerConfigValidator
import com.tml.pockethoster.domain.ServerDraft
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.ValidationIssue
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSettings
import com.tml.pockethoster.domain.WorldSize
import com.tml.pockethoster.install.TerrariaServerPackageSpec
import com.tml.pockethoster.ui.res.*
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private const val STEP_COUNT = 5

/**
 * The Create wizard with the Android app's steps: Basics (name, software) · Version · Memory ·
 * World · Review. Software and memory the platform cannot host are shown disabled with a note.
 */
@Composable
internal fun CreateServerWizard(state: AppState, platform: AppPlatform, onCancel: () -> Unit, onCreated: (ServerConfig) -> Unit) {
    var step by remember { mutableStateOf(0) }
    // True once the Terraria version was chosen (tapped on the Version step, or that step was
    // continued with the preselected one): only then does vanilla Terraria's install start.
    var versionPicked by remember { mutableStateOf(false) }
    // Install keys (Terraria versions, TML_KEY) this wizard started, so their status stays shown.
    var startedKeys by remember { mutableStateOf(setOf<String>()) }
    val initialName = remember { TerrariaWorldNameGenerator.generate() }
    var name by remember { mutableStateOf(initialName) }
    var worldNameLinked by remember { mutableStateOf(true) }
    var version by remember { mutableStateOf(TerrariaServerPackageSpec.KNOWN_VERSIONS.first()) }
    var software by remember { mutableStateOf(if (platform.tModLoaderSupported && !platform.singleSessionTml) ServerSoftware.TMODLOADER else ServerSoftware.TERRARIA) }
    var memoryMb by remember { mutableStateOf(if (platform.maxMemoryMb >= 4096) 2048f else DEFAULT_MEMORY_MB.toFloat()) }
    val isTml = software == ServerSoftware.TMODLOADER
    var publicIp by remember { mutableStateOf(false) }
    var relayTest by remember { mutableStateOf<String?>(null) }
    var relayTesting by remember { mutableStateOf(false) }
    var worldName by remember { mutableStateOf(initialName) }
    var seed by remember { mutableStateOf("") }
    var worldSize by remember { mutableStateOf(WorldSize.SMALL) }
    var difficulty by remember { mutableStateOf(WorldDifficulty.NORMAL) }
    var maxPlayers by remember { mutableStateOf("8") }
    var port by remember { mutableStateOf("7777") }
    var showErrors by remember { mutableStateOf(false) }

    fun draft() = ServerDraft(
        name = name, software = software, version = if (isTml) TML_KEY else version, worldName = worldName,
        worldSize = worldSize, difficulty = difficulty, seed = seed,
        maxPlayers = maxPlayers.toIntOrNull() ?: 0, port = port.toIntOrNull() ?: 0,
        publicIp = publicIpConfig(publicIp, port.toIntOrNull() ?: 0),
    )

    fun stepIssues(current: Int): List<ValidationIssue> = when (current) {
        0 -> listOfNotNull(ServerConfigValidator.validateName(name))
        3 -> listOfNotNull(
            ServerConfigValidator.validateWorldName(worldName),
            ServerConfigValidator.validateSeed(seed),
            ServerConfigValidator.validateMaxPlayers(maxPlayers.toIntOrNull() ?: 0),
            ServerConfigValidator.validatePort(port.toIntOrNull() ?: 0),
        ) + ServerConfigValidator.validatePublicIp(publicIpConfig(publicIp, port.toIntOrNull() ?: 0))
        else -> emptyList()
    }

    fun goBack() {
        showErrors = false
        if (step == 0) onCancel() else step -= 1
    }

    // Picking a software starts what it needs in the background: tModLoader at once; vanilla
    // Terraria as soon as its version is chosen too. Already installing or installed is skipped,
    // and switching starts the other one without cancelling the first.
    fun autoInstall(key: String) {
        if (key.isEmpty()) return
        if (!state.isInstalled(key)) startedKeys = startedKeys + key
        state.ensureInstalled(key)
    }
    fun autoInstallSelection() {
        when {
            isTml -> if (platform.tModLoaderSupported) autoInstall(TML_KEY)
            versionPicked -> autoInstall(version)
        }
    }
    val currentKey: String? = if (isTml) TML_KEY.takeIf { platform.tModLoaderSupported } else version.takeIf { versionPicked }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val wide = LocalIsWideLayout.current
        Column(modifier = Modifier.widthIn(max = if (wide) 920.dp else 680.dp).fillMaxSize().statusBarsPadding().imePadding().navigationBarsPadding()) {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { goBack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back), tint = MaterialTheme.colorScheme.onSurface)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(Res.string.create_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                    Text(stringResource(Res.string.step_of, step + 1, STEP_COUNT), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(STEP_COUNT) { index ->
                    Surface(
                        modifier = Modifier.weight(1f).height(4.dp),
                        shape = RoundedCornerShape(50),
                        color = if (index <= step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        content = {},
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val issues = if (showErrors) stepIssues(step) else emptyList()
                when (step) {
                    0 -> {
                        StepHeading(Res.string.step_basics_title, stringResource(Res.string.step_basics_description))
                        // Public IP is the first thing on the first step so nobody misses it.
                        if (platform.publicIpSupported) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Public IP (${FreeFrpRelay.LABEL})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                    Text(
                                        "Friends anywhere join ${FreeFrpRelay.HOST}:${port.ifEmpty { "port" }} through the free relay. One port: the game " +
                                            "and the relay both use the port you set in the World step (${FreeFrpRelay.PORT_RANGE.first}-${FreeFrpRelay.PORT_RANGE.last}).",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = publicIp,
                                    onCheckedChange = { on ->
                                        publicIp = on
                                        val p = port.toIntOrNull()
                                        if (on && (p == null || p !in FreeFrpRelay.PORT_RANGE)) {
                                            port = Random.nextInt(FreeFrpRelay.PORT_RANGE.first, FreeFrpRelay.PORT_RANGE.last + 1).toString()
                                        }
                                    },
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    relayTesting = true
                                    relayTest = null
                                    platform.testRelay { _, message ->
                                        relayTesting = false
                                        relayTest = message
                                    }
                                },
                                enabled = !relayTesting,
                            ) { Text(if (relayTesting) "Testing…" else "Test Relay Connection") }
                            relayTest?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                        OutlinedTextField(
                            value = name,
                            onValueChange = { next ->
                                name = next
                                if (worldNameLinked) {
                                    worldName = TerrariaWorldNameGenerator.sanitizeForWorldName(next)
                                }
                            },
                            label = { Text(stringResource(Res.string.field_server_name)) },
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        val rolled = TerrariaWorldNameGenerator.generate(exclude = name)
                                        name = rolled
                                        if (worldNameLinked) worldName = rolled
                                    },
                                ) {
                                    Icon(Icons.Outlined.Casino, contentDescription = "Roll random Terraria name", tint = MaterialTheme.colorScheme.primary)
                                }
                            },
                            supportingText = {
                                Text(
                                    if (worldNameLinked) "Synced with world name · Click dice to roll a Terraria name"
                                    else stringResource(Res.string.name_length_hint, ServerConfigValidator.MAX_NAME_LENGTH),
                                )
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        SectionLabel(stringResource(Res.string.software_section))
                        SoftwareOption(
                            icon = Icons.Outlined.VideogameAsset,
                            title = stringResource(Res.string.server_type_terraria),
                            description = stringResource(Res.string.server_type_terraria_description),
                            selected = !isTml,
                            enabled = true,
                            onClick = {
                                software = ServerSoftware.TERRARIA
                                if (versionPicked) autoInstall(version)
                            },
                        )
                        SoftwareOption(
                            icon = Icons.Outlined.Extension,
                            title = stringResource(Res.string.server_type_tmodloader),
                            description = if (platform.tModLoaderSupported) {
                                stringResource(Res.string.server_type_tmodloader_description)
                            } else {
                                stringResource(Res.string.platform_tmodloader_cannot_run, platform.displayName)
                            },
                            selected = isTml,
                            enabled = platform.tModLoaderSupported,
                            onClick = {
                                software = ServerSoftware.TMODLOADER
                                autoInstall(TML_KEY)
                            },
                        )
                        if (currentKey != null) WizardInstallStatus(state, currentKey, startedKeys)
                    }
                    1 -> if (isTml) {
                        StepHeading(Res.string.step_version_title, "tModLoader servers use the tModLoader release in Settings › Installations.")
                        if (currentKey != null) WizardInstallStatus(state, currentKey, startedKeys)
                        NoteCard(
                            Icons.Outlined.Extension,
                            "tModLoader installs in the background once picked (the official GitHub release, or your own tModLoader.zip in the " +
                                "app's folder); Installations can reinstall it. It runs without JIT on " +
                                "${platform.displayName}: mods that need IL edits or native detours are skipped, and the first start takes a few minutes.",
                        )
                    } else {
                        StepHeading(Res.string.step_version_title, stringResource(Res.string.step_version_description, stringResource(Res.string.card_software_terraria)))
                        // The same selectable cards as Android's Version step (no 48 dp radio rows):
                        // explicit text colors, compact 14 dp padding, and a check on the chosen one.
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            TerrariaServerPackageSpec.KNOWN_VERSIONS.forEachIndexed { index, v ->
                                VersionOption(
                                    title = "Terraria $v",
                                    subtitle = if (index == 0) stringResource(Res.string.platform_latest_version) else null,
                                    selected = version == v,
                                    onClick = {
                                        version = v
                                        versionPicked = true
                                        autoInstall(v)
                                    },
                                )
                            }
                        }
                        if (currentKey != null) WizardInstallStatus(state, currentKey, startedKeys)
                    }
                    2 -> {
                        StepHeading(Res.string.step_memory_title, stringResource(Res.string.step_memory_description))
                        if (!platform.memoryAllocationSupported) {
                            NoteCard(Icons.Outlined.Memory, stringResource(Res.string.platform_memory_note, platform.displayName))
                        } else {
                            MemorySlider(value = memoryMb, onChange = { memoryMb = it }, maxMemoryMb = platform.maxMemoryMb, singleSession = platform.singleSessionTml)
                        }
                    }
                    3 -> {
                        StepHeading(Res.string.step_world_title, stringResource(Res.string.step_world_description))
                        OutlinedTextField(
                            value = worldName,
                            onValueChange = { next ->
                                worldName = next
                                if (worldNameLinked) name = next
                            },
                            label = { Text(stringResource(Res.string.field_world_name)) },
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        val rolled = TerrariaWorldNameGenerator.generate(exclude = worldName)
                                        worldName = rolled
                                        if (worldNameLinked) name = rolled
                                    },
                                ) {
                                    Icon(Icons.Outlined.Casino, contentDescription = "Roll random world name", tint = MaterialTheme.colorScheme.primary)
                                }
                            },
                            supportingText = {
                                Text(if (worldNameLinked) "Linked to server name (edits update both)" else "Independent from server name")
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        FilterChip(
                            selected = worldNameLinked,
                            onClick = {
                                worldNameLinked = !worldNameLinked
                                if (worldNameLinked) {
                                    val synced = TerrariaWorldNameGenerator.sanitizeForWorldName(name)
                                    if (synced.isNotBlank()) worldName = synced else if (worldName.isNotBlank()) name = worldName
                                }
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (worldNameLinked) Icons.Outlined.Link else Icons.Outlined.LinkOff,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = { Text(if (worldNameLinked) "Synced with server name" else "Link to server name") },
                        )
                        OutlinedTextField(seed, { seed = it }, label = { Text(stringResource(Res.string.field_seed)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        SectionLabel(stringResource(Res.string.world_size_label))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WorldSize.entries.forEach { size ->
                                FilterChip(selected = worldSize == size, onClick = { worldSize = size }, label = { Text(stringResource(size.label())) })
                            }
                        }
                        SectionLabel(stringResource(Res.string.difficulty_label))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WorldDifficulty.entries.forEach { d ->
                                FilterChip(selected = difficulty == d, onClick = { difficulty = d }, label = { Text(stringResource(d.label())) })
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedTextField(
                                maxPlayers, { maxPlayers = it.filter(Char::isDigit).take(3) },
                                label = { Text(stringResource(Res.string.max_players_label)) }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                port, { port = it.filter(Char::isDigit).take(5) },
                                label = { Text(stringResource(Res.string.port_label)) }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    else -> {
                        StepHeading(Res.string.step_review_title, stringResource(Res.string.step_review_description))
                        if (currentKey != null) WizardInstallStatus(state, currentKey, startedKeys)
                        ReviewRow(stringResource(Res.string.field_server_name), name.trim())
                        ReviewRow(stringResource(Res.string.review_software), stringResource(if (isTml) Res.string.server_type_tmodloader else Res.string.server_type_terraria))
                        if (!isTml) ReviewRow(stringResource(Res.string.review_version), version)
                        if (platform.memoryAllocationSupported) ReviewRow("RAM", memoryLabel(memoryMb.toInt()))
                        ReviewRow(stringResource(Res.string.field_world_name), worldName.trim())
                        ReviewRow(stringResource(Res.string.field_seed_short), seed.trim().ifEmpty { stringResource(Res.string.review_random_seed) })
                        ReviewRow(stringResource(Res.string.world_size_label), stringResource(worldSize.label()))
                        ReviewRow(stringResource(Res.string.difficulty_label), stringResource(difficulty.label()))
                        ReviewRow(stringResource(Res.string.max_players_label), maxPlayers)
                        ReviewRow(stringResource(Res.string.port_label), port)
                        if (publicIp) ReviewRow("Public IP", "${FreeFrpRelay.HOST}:$port")
                    }
                }
                issues.forEach { Text(issueMessage(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (step > 0) {
                    OutlinedButton(onClick = { goBack() }, modifier = Modifier.weight(1f)) { Text(stringResource(Res.string.back)) }
                }
                if (step < STEP_COUNT - 1) {
                    Button(
                        onClick = {
                            if (stepIssues(step).isNotEmpty()) {
                                showErrors = true
                            } else {
                                showErrors = false
                                // Continuing past Basics confirms the software; past Version, the
                                // (possibly preselected) Terraria version.
                                if (step == 1 && !isTml) versionPicked = true
                                if (step <= 1) autoInstallSelection()
                                step += 1
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(Res.string.continue_label)) }
                } else {
                    Button(
                        onClick = {
                            val d = draft()
                            if (ServerConfigValidator.validate(d).isNotEmpty()) {
                                showErrors = true
                                step = if (ServerConfigValidator.validateName(name) != null) 0 else 3
                                return@Button
                            }
                            onCreated(
                                ServerConfig(
                                    id = Uuid.random().toString(),
                                    name = d.name.trim(),
                                    software = software,
                                    version = if (isTml) TML_KEY else version,
                                    memoryLimitMb = if (platform.memoryAllocationSupported) snapMemory(memoryMb, platform.maxMemoryMb) else null,
                                    publicIp = d.publicIp,
                                    world = WorldSettings(d.worldName.trim(), d.worldSize, d.difficulty, d.seed.trim(), d.maxPlayers, d.port),
                                    createdAt = Clock.System.now().toEpochMilliseconds(),
                                ),
                            )
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(Res.string.create_server)) }
                }
            }
        }
    }
}

/**
 * The wizard's inline status of the background install of [key] (a Terraria version or
 * [TML_KEY]): installing with the real downloaded share, installed, or failed with Retry.
 * Shown once this wizard started it, or while it installs or has failed. The server can be
 * created meanwhile; Start keeps its own "install first" check.
 */
@Composable
private fun WizardInstallStatus(state: AppState, key: String, startedKeys: Set<String>) {
    val installing = key in state.installing
    val error = state.installErrors[key]
    val installed = !installing && state.isInstalled(key)
    if (key !in startedKeys && !installing && error == null) return
    val label = if (key == TML_KEY) "tModLoader" else "Terraria $key"
    val progress = state.installing[key]
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when {
                installing -> {
                    val known = progress?.takeIf { it.bytesTotal > 0 }
                    val fraction = known?.let { (it.bytesDone.toFloat() / it.bytesTotal).coerceIn(0f, 1f) }
                    Text(
                        if (fraction != null) "Installing $label · ${(fraction * 100).toInt()}%" else "Installing $label…",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (known != null && fraction != null) {
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        Text(
                            "${mb(known.bytesDone)} of ${mb(known.bytesTotal)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Text(
                        "Installing in the background. Keep going; the server can be created before it finishes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                installed -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Text("$label installed", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                }
                else -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (error != null) "$label: install failed" else "$label: not installed",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        )
                        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Text(
                            "You can still create the server; it starts once this is installed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(onClick = { state.ensureInstalled(key) }) { Text(if (error != null) "Retry" else "Install") }
                }
            }
        }
    }
}

@Composable
private fun VersionOption(title: String, subtitle: String?, selected: Boolean, onClick: () -> Unit) {
    val textColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = textColor,
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = textColor)
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (selected) {
                Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun StepHeading(title: StringResource, description: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
}

@Composable
private fun SoftwareOption(icon: ImageVector, title: String, description: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit = {}) {
    val alpha = if (enabled) 1f else 0.5f
    Surface(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary.copy(alpha = alpha), modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            RadioButton(selected = selected, onClick = null, enabled = enabled)
        }
    }
}

/** Public IP settings for the wizard's switch: the relay's public port is the server's single [port]. */
internal fun publicIpConfig(enabled: Boolean, port: Int): PublicIpConfig =
    if (enabled) PublicIpConfig(enabled = true, remotePort = port) else PublicIpConfig()

internal const val MIN_MEMORY_MB = 512
internal const val MAX_MEMORY_MB = 3072
internal const val DEFAULT_MEMORY_MB = 1536

/** The slider's value rounded to 128 MB steps. */
internal fun snapMemory(value: Float, maxMb: Int = MAX_MEMORY_MB): Int {
    val step = if (maxMb > 4096) 256f else 128f
    return ((value / step).roundToInt() * step.toInt()).coerceIn(MIN_MEMORY_MB, maxMb)
}

internal fun memoryLabel(mb: Int): String =
    if (mb % 1024 == 0) "${mb / 1024} GB" else "${(mb * 10 / 1024) / 10.0} GB ($mb MB)"

/**
 * RAM for the server's .NET heap, 512 MB to 3 GB. The runtime starts once per app session, so the
 * first server started after opening the app sets it for that session.
 */
@Composable
internal fun MemorySlider(
    value: Float,
    onChange: (Float) -> Unit,
    onChangeFinished: (() -> Unit)? = null,
    maxMemoryMb: Int = MAX_MEMORY_MB,
    singleSession: Boolean = true,
) {
    val step = if (maxMemoryMb > 4096) 256 else 128
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "RAM: ${memoryLabel(snapMemory(value, maxMemoryMb))}",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Slider(
            value = value.coerceIn(MIN_MEMORY_MB.toFloat(), maxMemoryMb.toFloat()),
            onValueChange = onChange,
            onValueChangeFinished = onChangeFinished,
            valueRange = MIN_MEMORY_MB.toFloat()..maxMemoryMb.toFloat(),
            steps = ((maxMemoryMb - MIN_MEMORY_MB) / step - 1).coerceAtLeast(0),
        )
        Text(
            if (singleSession) {
                "The server's .NET heap may grow to this size. The runtime starts once per app session, so the first server you " +
                    "start after opening the app sets it; to change it, close the app fully and reopen it. Too high and iOS may close " +
                    "the app; tModLoader with mods needs about 1.5 GB or more."
            } else {
                "Sets DOTNET_GCHeapHardLimit for tModLoader's .NET 8 runtime on the next server start. " +
                    "Vanilla and light packs run well at 1.5–2 GB; heavy modpacks (Calamity, Fargo's Souls) benefit from 4–8 GB."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun NoteCard(icon: ImageVector, text: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ReviewRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
    }
}

internal fun WorldSize.label(): StringResource = when (this) {
    WorldSize.SMALL -> Res.string.world_size_small
    WorldSize.MEDIUM -> Res.string.world_size_medium
    WorldSize.LARGE -> Res.string.world_size_large
}

internal fun WorldDifficulty.label(): StringResource = when (this) {
    WorldDifficulty.NORMAL -> Res.string.difficulty_normal
    WorldDifficulty.EXPERT -> Res.string.difficulty_expert
    WorldDifficulty.MASTER -> Res.string.difficulty_master
    WorldDifficulty.JOURNEY -> Res.string.difficulty_journey
}

@Composable
internal fun issueMessage(issue: ValidationIssue): String = when (issue) {
    ValidationIssue.NAME_REQUIRED -> stringResource(Res.string.error_name_required)
    ValidationIssue.NAME_TOO_LONG -> stringResource(Res.string.error_name_too_long, ServerConfigValidator.MAX_NAME_LENGTH)
    ValidationIssue.NAME_INVALID -> stringResource(Res.string.error_name_invalid)
    ValidationIssue.WORLD_NAME_REQUIRED -> stringResource(Res.string.error_world_name_required)
    ValidationIssue.WORLD_NAME_TOO_LONG -> stringResource(Res.string.error_world_name_too_long, ServerConfigValidator.MAX_WORLD_NAME_LENGTH)
    ValidationIssue.WORLD_NAME_INVALID -> stringResource(Res.string.error_world_name_invalid)
    ValidationIssue.SEED_TOO_LONG -> stringResource(Res.string.error_seed_too_long, ServerConfigValidator.MAX_SEED_LENGTH)
    ValidationIssue.SEED_INVALID -> stringResource(Res.string.error_seed_invalid)
    ValidationIssue.MAX_PLAYERS_OUT_OF_RANGE -> stringResource(Res.string.error_max_players, ServerConfigValidator.MIN_PLAYERS, ServerConfigValidator.MAX_PLAYERS)
    ValidationIssue.PORT_OUT_OF_RANGE -> stringResource(Res.string.error_port, ServerConfigValidator.MIN_PORT, ServerConfigValidator.MAX_PORT)
    ValidationIssue.PASSWORD_TOO_LONG -> stringResource(Res.string.error_password_too_long, ServerConfigValidator.MAX_PASSWORD_LENGTH)
    ValidationIssue.PASSWORD_INVALID -> stringResource(Res.string.error_password_invalid)
    ValidationIssue.MOTD_TOO_LONG -> stringResource(Res.string.error_motd_too_long, ServerConfigValidator.MAX_MOTD_LENGTH)
    ValidationIssue.MOTD_INVALID -> stringResource(Res.string.error_motd_invalid)
    ValidationIssue.FRP_REMOTE_PORT_OUT_OF_RANGE,
    ValidationIssue.FRP_PORT_OUTSIDE_RELAY_RANGE,
    -> stringResource(Res.string.error_frp_port)
}
