package com.tml.pockethoster.ui.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerConfigValidator
import com.tml.pockethoster.domain.ServerDraft
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.ValidationIssue
import com.tml.pockethoster.domain.WorldSettings
import com.tml.pockethoster.engine.Engine
import com.tml.pockethoster.engine.EngineAvailability
import com.tml.pockethoster.engine.EngineResult
import com.tml.pockethoster.engine.EngineRunState
import com.tml.pockethoster.engine.InstallProgress
import com.tml.pockethoster.engine.RuntimeComponents
import com.tml.pockethoster.engine.RuntimeInstallRequest
import com.tml.pockethoster.install.TerrariaServerPackageSpec
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private sealed class Screen {
    data object Home : Screen()
    data object Create : Screen()
    data class Server(val id: String) : Screen()
}

/**
 * The iOS app: create a vanilla Terraria server, install its files from terraria.org, start and
 * stop it on this iPhone's [engine], and use its console. Server profiles live in memory for now
 * (not saved across launches yet).
 */
@Composable
fun PocketHosterIosApp(engine: Engine) {
    val servers = remember { mutableStateListOf<ServerConfig>() }
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }

    PocketHosterTheme {
        Box(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            when (val s = screen) {
                Screen.Home -> HomeScreen(engine, servers, onCreate = { screen = Screen.Create }, onOpen = { screen = Screen.Server(it) })
                Screen.Create -> CreateScreen(
                    onCancel = { screen = Screen.Home },
                    onCreated = { server ->
                        servers += server
                        screen = Screen.Server(server.id)
                    },
                )
                is Screen.Server -> {
                    val server = servers.firstOrNull { it.id == s.id }
                    if (server == null) screen = Screen.Home else ServerScreen(engine, server, onBack = { screen = Screen.Home })
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(engine: Engine, servers: List<ServerConfig>, onCreate: () -> Unit, onOpen: (String) -> Unit) {
    val state by engine.state.collectAsState(engine.currentState)
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Text("tML Pocket Hoster", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(16.dp))
        EngineStatusRow(engine)
        Spacer(Modifier.height(24.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Servers on this iPhone", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f))
            Button(onClick = onCreate) { Text("Create") }
        }
        Spacer(Modifier.height(12.dp))
        if (servers.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("No servers yet", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Create a vanilla Terraria server. Its files are downloaded from terraria.org when you install it.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(servers, key = { it.id }) { server ->
                    val running = state.serverId == server.id && state.runState != EngineRunState.STOPPED
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { onOpen(server.id) },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text(server.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                            Text(
                                "Terraria ${server.version ?: "?"} · port ${server.world.port}" + if (running) " · ${runLabel(state.runState)}" else "",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EngineStatusRow(engine: Engine) {
    val availability = remember { engine.availability() }
    val available = availability is EngineAvailability.Available
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(10.dp).background(
                    if (available) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    CircleShape,
                ),
            )
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    "${engine.displayName}: " + if (available) "available (experimental)" else "not available yet",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                )
                val detail = when (availability) {
                    is EngineAvailability.Unavailable -> availability.reason
                    EngineAvailability.Available -> "Embedded Mono runtime in interpreter mode. Vanilla Terraria only."
                }
                Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@OptIn(ExperimentalUuidApi::class, ExperimentalTime::class)
@Composable
private fun CreateScreen(onCancel: () -> Unit, onCreated: (ServerConfig) -> Unit) {
    var name by remember { mutableStateOf("My Terraria server") }
    var worldName by remember { mutableStateOf("Pocket World") }
    var version by remember { mutableStateOf(TerrariaServerPackageSpec.KNOWN_VERSIONS.first()) }
    var maxPlayers by remember { mutableStateOf("8") }
    var port by remember { mutableStateOf("7777") }
    var versionMenu by remember { mutableStateOf(false) }
    var issues by remember { mutableStateOf<List<ValidationIssue>>(emptyList()) }

    Column(Modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Create server", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
        Text("Vanilla Terraria. tModLoader can't run on iOS (it needs JIT, which iOS forbids).", color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(name, { name = it }, label = { Text("Server name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(worldName, { worldName = it }, label = { Text("World name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Box {
            OutlinedButton(onClick = { versionMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Terraria $version") }
            DropdownMenu(expanded = versionMenu, onDismissRequest = { versionMenu = false }) {
                TerrariaServerPackageSpec.KNOWN_VERSIONS.forEach { v ->
                    DropdownMenuItem(text = { Text(v) }, onClick = { version = v; versionMenu = false })
                }
            }
        }
        OutlinedTextField(maxPlayers, { maxPlayers = it.filter(Char::isDigit).take(3) }, label = { Text("Max players") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, label = { Text("Port") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        issues.forEach { Text(issueText(it), color = MaterialTheme.colorScheme.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(onClick = onCancel) { Text("Cancel") }
            Button(onClick = {
                val draft = ServerDraft(
                    name = name, software = ServerSoftware.TERRARIA, version = version, worldName = worldName,
                    maxPlayers = maxPlayers.toIntOrNull() ?: 0, port = port.toIntOrNull() ?: 0,
                )
                issues = ServerConfigValidator.validate(draft)
                if (issues.isEmpty()) {
                    onCreated(
                        ServerConfig(
                            id = Uuid.random().toString(),
                            name = draft.name.trim(),
                            software = ServerSoftware.TERRARIA,
                            version = version,
                            world = WorldSettings(draft.worldName.trim(), draft.worldSize, draft.difficulty, draft.seed, draft.maxPlayers, draft.port),
                            createdAt = Clock.System.now().toEpochMilliseconds(),
                        ),
                    )
                }
            }) { Text("Create") }
        }
    }
}

@Composable
private fun ServerScreen(engine: Engine, server: ServerConfig, onBack: () -> Unit) {
    val state by engine.state.collectAsState(engine.currentState)
    val lines by engine.console.collectAsState(emptyList())
    val request = remember(server.version) { RuntimeInstallRequest(RuntimeComponents.TERRARIA_SERVER, server.version.orEmpty()) }
    var installed by remember { mutableStateOf(engine.isRuntimeInstalled(request)) }
    var installing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<InstallProgress?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var command by remember { mutableStateOf("") }
    val isThisServer = state.serverId == server.id
    val active = isThisServer && state.runState in setOf(EngineRunState.STARTING, EngineRunState.RUNNING, EngineRunState.STOPPING)
    val listState = rememberLazyListState()
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) listState.scrollToItem(lines.lastIndex) }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ Servers") }
            Spacer(Modifier.weight(1f))
            Text(if (isThisServer) runLabel(state.runState) else "Stopped", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        }
        Text(server.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
        Text("Terraria ${server.version} · world ${server.world.worldName} · port ${server.world.port}", color = MaterialTheme.colorScheme.onSurfaceVariant)

        if (!installed) {
            Button(enabled = !installing, onClick = {
                installing = true
                message = null
                engine.installRuntime(
                    request,
                    onProgress = { progress = it },
                    onResult = { result ->
                        installing = false
                        installed = engine.isRuntimeInstalled(request)
                        message = resultText(result)
                    },
                )
            }) { Text(if (installing) "Installing…" else "Install Terraria ${server.version} from terraria.org") }
            progress?.let { p ->
                if (p.bytesTotal > 0) {
                    LinearProgressIndicator(progress = { (p.bytesDone.toFloat() / p.bytesTotal).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    Text("${mb(p.bytesDone)} of ${mb(p.bytesTotal)} downloaded", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(enabled = !active, onClick = { message = resultText(engine.start(server)) }) { Text("Start") }
                OutlinedButton(enabled = active && state.runState != EngineRunState.STOPPING, onClick = { message = resultText(engine.stop()) }) { Text("Stop") }
            }
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }

        Text("Console", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().weight(1f)
                .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp)).padding(10.dp),
        ) {
            items(if (isThisServer) lines else emptyList()) { line ->
                Text(
                    "${line.timestamp} ${line.text}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = if (line.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(command, { command = it }, placeholder = { Text("Command (help, save, say …)") }, singleLine = true, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Button(enabled = active, onClick = {
                val result = engine.sendCommand(command)
                if (result is EngineResult.Accepted) command = "" else message = resultText(result)
            }) { Text("Send") }
        }
    }
}

private fun runLabel(state: EngineRunState): String = when (state) {
    EngineRunState.STOPPED -> "Stopped"
    EngineRunState.STARTING -> "Starting"
    EngineRunState.RUNNING -> "Running"
    EngineRunState.STOPPING -> "Stopping"
    EngineRunState.ERROR -> "Error"
}

private fun resultText(result: EngineResult): String = when (result) {
    is EngineResult.Accepted -> result.detail
    is EngineResult.Failed -> result.reason
    is EngineResult.NotAvailable -> result.reason
}

private fun mb(bytes: Long): String {
    val tenths = (bytes * 10 + 524_288) / 1_048_576
    return "${tenths / 10}.${tenths % 10} MB"
}

private fun issueText(issue: ValidationIssue): String = when (issue) {
    ValidationIssue.NAME_REQUIRED -> "Enter a server name."
    ValidationIssue.NAME_TOO_LONG -> "The server name is too long."
    ValidationIssue.NAME_INVALID -> "The server name has characters that can't be used."
    ValidationIssue.WORLD_NAME_REQUIRED -> "Enter a world name."
    ValidationIssue.WORLD_NAME_TOO_LONG -> "The world name is too long."
    ValidationIssue.WORLD_NAME_INVALID -> "The world name has characters that can't be used."
    ValidationIssue.MAX_PLAYERS_OUT_OF_RANGE -> "Max players must be 1 to 255."
    ValidationIssue.PORT_OUT_OF_RANGE -> "The port must be 1 to 65535."
    else -> issue.name
}
