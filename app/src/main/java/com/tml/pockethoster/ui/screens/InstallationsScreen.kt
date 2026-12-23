package com.tml.pockethoster.ui.screens

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.install.Bytes
import com.tml.pockethoster.install.Compatibility
import com.tml.pockethoster.install.DependencyLine
import com.tml.pockethoster.install.DependencyOverview
import com.tml.pockethoster.install.CompatibilityChecker
import com.tml.pockethoster.install.ComponentCategory
import com.tml.pockethoster.install.ComponentId
import com.tml.pockethoster.install.DeviceInfo
import com.tml.pockethoster.install.DotnetSource
import com.tml.pockethoster.install.EnqueueResult
import com.tml.pockethoster.install.InstallLayout
import com.tml.pockethoster.install.InstallNotificationModel
import com.tml.pockethoster.install.InstallationLine
import com.tml.pockethoster.install.InstallationsOverview
import com.tml.pockethoster.install.InstalledComponent
import com.tml.pockethoster.install.JobPhase
import com.tml.pockethoster.install.LineAction
import com.tml.pockethoster.install.LineStatus
import com.tml.pockethoster.install.RemoteArtifact
import com.tml.pockethoster.install.RemoveResult
import com.tml.pockethoster.service.InstallNotifications
import com.tml.pockethoster.service.InstallationsController
import com.tml.pockethoster.ui.components.GridBackground
import com.tml.pockethoster.ui.model.icon
import com.tml.pockethoster.ui.theme.UiSectionLabel
import com.tml.pockethoster.ui.theme.UiTokens
import com.tml.pockethoster.ui.components.rememberInstallStarter
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InstallationsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** A job a notification was tapped for: its details open once the screen has loaded. */
    focusJobId: String? = null,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val snapshot by InstallationsController.state.collectAsState()
    val catalog by InstallationsController.catalog.collectAsState()
    var device by remember { mutableStateOf<DeviceInfo?>(null) }
    var layout by remember { mutableStateOf<InstallLayout?>(null) }
    var detailsKey by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemove by remember { mutableStateOf<Pair<InstallationLine, InstalledComponent>?>(null) }
    var notificationsAllowed by remember { mutableStateOf(InstallNotifications.canPost(context)) }
    var dependencyDetailsKey by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDependency by remember { mutableStateOf<DependencyLine?>(null) }
    var selfTestDistro by rememberSaveable { mutableStateOf<ComponentId?>(null) }
    var focusHandled by rememberSaveable(focusJobId) { mutableStateOf(false) }
    val starter = rememberInstallStarter { granted -> notificationsAllowed = granted }

    LaunchedEffect(Unit) {
        layout = withContext(Dispatchers.IO) { InstallationsController.manager(context).layout }
        InstallationsController.refresh(context)
        InstallationsController.loadCatalog()
    }
    // Free space changes as installs land, so it is re-read with every change in state.
    LaunchedEffect(snapshot.installed, snapshot.jobs.map { it.phase }) {
        device = withContext(Dispatchers.IO) { InstallationsController.deviceInfo(context) }
    }

    val sections = remember(catalog.entries, catalog.loading, snapshot, device) {
        // Debian 13 is set up by the first-launch dialog, so Linux distributions are not listed here.
        device?.let { d ->
            InstallationsOverview.build(catalog.entries, snapshot.installed, snapshot.jobs, d)
                .filter { it.category != ComponentCategory.LINUX_DISTRIBUTION }
        }
    }

    // One card per server kind: everything that kind needs beyond Debian, queued with one tap.
    val quickSetups = remember(sections) {
        if (sections == null) return@remember null
        val lines = sections.flatMap { it.lines }
        fun needed(line: InstallationLine?) = line?.latest?.takeIf { line.installed.isEmpty() && line.job == null }
        val dotnet8 = lines.firstOrNull { it.component == ComponentId.DOTNET_RUNTIME && it.key == "dotnet-${DotnetSource.CHANNEL}" }
        val terraria = lines.firstOrNull { it.component == ComponentId.TERRARIA_SERVER }
        val tml = lines.firstOrNull { it.component == ComponentId.TMODLOADER_SERVER }
        listOf(
            QuickSetup(
                id = "terraria",
                title = "Terraria server",
                subtitle = "Terraria dedicated server",
                icon = ServerSoftware.TERRARIA.icon(),
                needed = listOfNotNull(needed(terraria)),
                installing = terraria?.job != null,
            ),
            QuickSetup(
                id = "tmodloader",
                title = "tModLoader server",
                subtitle = ".NET 8 + tModLoader",
                icon = ServerSoftware.TMODLOADER.icon(),
                needed = listOfNotNull(needed(dotnet8), needed(tml)),
                installing = listOfNotNull(dotnet8, tml).any { it.job != null },
            ),
        )
    }

    /** Asks for the notification permission once per app run (shared with the Create wizard). */
    fun startWithNotifications(action: () -> Unit) = starter.start {
        notificationsAllowed = starter.notificationsAllowed
        action()
    }

    // Always list Mono alongside .NET 8 dependencies when a distribution is installed so
    // users sent here from Create (before any Terraria server exists) can install Mono directly.
    val dependencyLines = remember(snapshot) {
        DependencyOverview.build(snapshot.installed, snapshot.distroPackages, snapshot.dependencyRecords, snapshot.jobs, snapshot.packageInstall, hasVanillaServer = true)
    }

    // Opening from a notification shows that job's details.
    LaunchedEffect(focusJobId, sections, dependencyLines) {
        if (focusJobId == null || focusHandled || sections == null) return@LaunchedEffect
        val job = snapshot.jobs.firstOrNull { it.id == focusJobId } ?: return@LaunchedEffect
        if (job.isDependency) {
            dependencyLines.firstOrNull { it.key == job.installKey }?.let { dependencyDetailsKey = it.key }
        } else {
            sections?.flatMap { it.lines }?.firstOrNull { line -> line.job?.id == job.id || line.component == job.component }?.let { detailsKey = it.key }
        }
        focusHandled = true
    }

    fun installDependencies(line: DependencyLine) = startWithNotifications {
        InstallationsController.installDependencies(context, line.set.distro, line.set.id) { result ->
            scope.launch { snackbar.showSnackbar(dependencyEnqueueMessage(result, line)) }
        }
    }

    fun install(artifact: RemoteArtifact) = startWithNotifications {
        InstallationsController.install(context, artifact) { result ->
            scope.launch { snackbar.showSnackbar(enqueueMessage(result, artifact)) }
        }
    }

    fun act(line: InstallationLine, action: LineAction) {
        val job = line.job
        when (action) {
            LineAction.INSTALL, LineAction.UPDATE -> line.latest?.let { install(it) }
            LineAction.PAUSE -> job?.let { InstallationsController.pause(context, it.id) }
            LineAction.CANCEL -> job?.let { InstallationsController.cancel(context, it.id) }
            LineAction.RESUME, LineAction.RETRY -> job?.let { j -> startWithNotifications { InstallationsController.resume(context, j.id) } }
        }
    }

    /** Queues every missing piece of a Quick setup card, in order, with one summary message. */
    fun installAll(setup: QuickSetup) = startWithNotifications {
        fun next(index: Int) {
            val artifact = setup.needed.getOrNull(index) ?: return
            InstallationsController.install(context, artifact) { result ->
                when (result) {
                    is EnqueueResult.Enqueued -> {
                        if (index == 0) scope.launch {
                            snackbar.showSnackbar("Setting up ${setup.title}: ${setup.needed.size} download(s) queued")
                        }
                        next(index + 1)
                    }
                    is EnqueueResult.AlreadyInstalled, is EnqueueResult.AlreadyRunning -> next(index + 1)
                    is EnqueueResult.NotInstallable -> scope.launch {
                        snackbar.showSnackbar("${artifact.component.displayName}: ${result.reason}")
                    }
                }
            }
        }
        next(0)
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        GridBackground(modifier = Modifier.matchParentSize())
        Column(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.installations_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.installations_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { InstallationsController.loadCatalog(force = true) }, enabled = !catalog.loading) {
                    Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.installations_refresh))
                }
            }
            if (catalog.loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp))
            }
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = UiTokens.ScreenPadding, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "device") {
                    DeviceCard(device = device, installed = snapshot.installed, notificationsAllowed = notificationsAllowed)
                }
                if (quickSetups != null) {
                    item(key = "header-quick-setup") {
                        UiSectionLabel(
                            title = "Quick setup",
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    items(quickSetups, key = { "quick-${it.id}" }) { setup ->
                        QuickSetupCard(setup = setup, onSetUp = { installAll(setup) })
                    }
                }
                if (dependencyLines.isNotEmpty()) {
                    item(key = "header-dependencies") {
                        DependenciesHeader()
                    }
                    items(dependencyLines, key = { "dep-${it.key}" }) { line ->
                        DependencyCard(
                            line = line,
                            onInstall = { pendingDependency = line },
                            onRetry = { pendingDependency = line },
                            onCancel = { line.job?.let { InstallationsController.cancel(context, it.id) } },
                            onResume = { line.job?.let { j -> startWithNotifications { InstallationsController.resume(context, j.id) } } },
                            onDetails = { dependencyDetailsKey = line.key },
                        )
                    }
                }
                sections?.forEach { section ->
                    item(key = "header-${section.category.name}") {
                        UiSectionLabel(
                            title = section.category.title,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    items(section.lines, key = { it.key }) { line ->
                        LineCard(
                            line = line,
                            layout = layout,
                            onAction = { act(line, it) },
                            onDetails = { detailsKey = line.key },
                            onRemove = { installed -> pendingRemove = line to installed },
                            onSelfTest = if (line.component.category == ComponentCategory.LINUX_DISTRIBUTION && line.installed.isNotEmpty()) {
                                { selfTestDistro = line.component }
                            } else {
                                null
                            },
                        )
                    }
                }
            }
        }
        SnackbarHost(hostState = snackbar, modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }

    val detailsLine = sections?.flatMap { it.lines }?.firstOrNull { it.key == detailsKey }
    if (detailsLine != null && device != null) {
        ModalBottomSheet(
            onDismissRequest = { detailsKey = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = UiTokens.sheetContainerColor(),
            scrimColor = UiTokens.sheetScrimColor(),
        ) {
            DetailsSheet(
                line = detailsLine,
                device = device!!,
                layout = layout,
                onInstall = { artifact ->
                    detailsKey = null
                    install(artifact)
                },
                onRemove = { installed -> pendingRemove = detailsLine to installed },
            )
        }
    }

    dependencyLines.firstOrNull { it.key == dependencyDetailsKey }?.let { line ->
        ModalBottomSheet(
            onDismissRequest = { dependencyDetailsKey = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = UiTokens.sheetContainerColor(),
            scrimColor = UiTokens.sheetScrimColor(),
        ) {
            DependencyDetailsSheet(
                line = line,
                onInstall = {
                    dependencyDetailsKey = null
                    pendingDependency = line
                },
                onCancel = { line.job?.let { InstallationsController.cancel(context, it.id) } },
            )
        }
    }

    selfTestDistro?.let { distro ->
        ModalBottomSheet(
            onDismissRequest = { selfTestDistro = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = UiTokens.sheetContainerColor(),
            scrimColor = UiTokens.sheetScrimColor(),
        ) {
            LinuxSelfTestSheet(distro)
        }
    }

    pendingDependency?.let { line ->
        DependencyInstallDialog(
            line = line,
            onConfirm = {
                pendingDependency = null
                installDependencies(line)
            },
            onDismiss = { pendingDependency = null },
        )
    }

    pendingRemove?.let { (line, installed) ->
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = { Text(stringResource(R.string.installations_remove_title, line.title, installed.version)) },
            text = {
                Text(
                    stringResource(
                        R.string.installations_remove_message,
                        "App storage › ${installed.relativePath}",
                        Bytes.format(installed.sizeBytes),
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingRemove = null
                    InstallationsController.remove(context, installed.installKey) { result ->
                        scope.launch { snackbar.showSnackbar(removeMessage(result, line, installed)) }
                    }
                }) { Text(stringResource(R.string.installations_remove)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemove = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun DeviceCard(device: DeviceInfo?, installed: List<InstalledComponent>, notificationsAllowed: Boolean) {
    InfoSurface {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (device == null) {
                Text(stringResource(R.string.installations_loading), style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            Text(
                text = stringResource(R.string.installations_device_abis, device.supportedAbis.joinToString()),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(
                    R.string.installations_storage,
                    Bytes.format(device.freeBytes),
                    Bytes.format(installed.sumOf { it.sizeBytes }),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!device.isSupportedArm) {
                Text(
                    text = stringResource(R.string.installations_not_arm64),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Text(
                text = stringResource(R.string.installations_no_launch_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!notificationsAllowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Text(
                    text = stringResource(R.string.installations_notifications_off),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LineCard(
    line: InstallationLine,
    layout: InstallLayout?,
    onAction: (LineAction) -> Unit,
    onDetails: () -> Unit,
    onRemove: (InstalledComponent) -> Unit,
    /** Set for an installed Linux distribution: opens its self-test. */
    onSelfTest: (() -> Unit)? = null,
) {
    InfoSurface(modifier = Modifier.clickable(role = Role.Button, onClick = onDetails)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = line.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = listOfNotNull(line.displayVersion, line.architecture).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StatusChip(line)
            }
            line.installed.forEach { installed ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.installations_installed_version, installed.version, Bytes.format(installed.sizeBytes)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = layout?.locationLabel(installed.component, installed.version) ?: "App storage › ${installed.relativePath}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (line.canRemove) {
                        TextButton(onClick = { onRemove(installed) }) { Text(stringResource(R.string.installations_remove)) }
                    }
                }
            }
            line.job?.takeIf { it.phase.active || it.phase == JobPhase.PAUSED }?.let { job ->
                val fraction = if (job.phase == JobPhase.DOWNLOADING || job.phase == JobPhase.PAUSED) job.downloadFraction else job.phaseProgress
                if (job.phase.active) {
                    if (fraction != null) {
                        LinearProgressIndicator(progress = { fraction.toFloat() }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
                val spec = InstallNotificationModel.map(job)
                Text(
                    text = "${job.phase.label} ${job.version}" + (spec?.text?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            line.notes.forEach { note ->
                Text(text = note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                line.actions.sortedBy { it.ordinal }.forEach { action ->
                    val label = actionLabel(action, line)
                    if (action == LineAction.INSTALL || action == LineAction.UPDATE || action == LineAction.RESUME || action == LineAction.RETRY) {
                        Button(onClick = { onAction(action) }) { Text(label) }
                    } else {
                        OutlinedButton(onClick = { onAction(action) }) { Text(label) }
                    }
                }
                if (onSelfTest != null && line.job?.phase?.active != true) {
                    OutlinedButton(onClick = onSelfTest) { Text(stringResource(R.string.selftest_action)) }
                }
                TextButton(onClick = onDetails) { Text(stringResource(R.string.installations_details)) }
            }
        }
    }
}

@Composable
private fun actionLabel(action: LineAction, line: InstallationLine): String = when (action) {
    LineAction.INSTALL -> stringResource(R.string.installations_install_version, line.latest?.version.orEmpty())
    LineAction.UPDATE -> stringResource(R.string.installations_update_to, line.latest?.version.orEmpty())
    LineAction.PAUSE -> stringResource(R.string.installations_pause)
    LineAction.RESUME -> stringResource(R.string.installations_resume)
    LineAction.CANCEL -> stringResource(R.string.cancel)
    LineAction.RETRY -> stringResource(R.string.installations_retry)
}

@Composable
private fun StatusChip(line: InstallationLine) {
    val (container, content) = when (line.status) {
        LineStatus.INSTALLED -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        LineStatus.UPDATE_AVAILABLE, LineStatus.IN_PROGRESS -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.onPrimary
        LineStatus.FAILED, LineStatus.NOT_COMPATIBLE -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        else -> Color.Transparent to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = container,
        border = if (container == Color.Transparent) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
    ) {
        Text(
            text = line.statusText,
            style = MaterialTheme.typography.labelMedium,
            color = content,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun DetailsSheet(
    line: InstallationLine,
    device: DeviceInfo,
    layout: InstallLayout?,
    onInstall: (RemoteArtifact) -> Unit,
    onRemove: (InstalledComponent) -> Unit,
) {
    val installedVersions = line.installed.map { it.version }.toSet()
    val choices = line.versions.filter { it.notInstallableReason == null && it.version !in installedVersions }
    var selected by remember(line.key) { mutableStateOf(line.latest?.takeIf { it.version !in installedVersions } ?: choices.firstOrNull()) }
    val busy = line.job?.let { it.phase.active || it.phase == JobPhase.PAUSED } == true
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(line.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(line.statusText, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        when (val c = line.compatibility) {
            is Compatibility.Incompatible -> DetailText(stringResource(R.string.installations_detail_incompatible, c.reason), error = true)
            is Compatibility.Unverified -> DetailText(c.reason)
            Compatibility.Compatible -> DetailText(stringResource(R.string.installations_detail_arm64))
            null -> Unit
        }
        line.notes.forEach { DetailText(it) }

        line.installed.forEach { installed ->
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            Text(stringResource(R.string.installations_installed_header, installed.version), style = MaterialTheme.typography.titleSmall)
            KeyValue(stringResource(R.string.installations_detail_location), layout?.locationLabel(installed.component, installed.version) ?: installed.relativePath)
            KeyValue(stringResource(R.string.installations_detail_size), Bytes.format(installed.sizeBytes))
            KeyValue(stringResource(R.string.installations_detail_arch), installed.architecture)
            KeyValue(stringResource(R.string.installations_detail_installed_at), DateFormat.getDateTimeInstance().format(Date(installed.installedAtMillis)))
            KeyValue(
                stringResource(R.string.installations_detail_integrity),
                installed.checksum?.let { "${it.algorithm.label} verified" } ?: stringResource(R.string.installations_size_only),
            )
            installed.requiredDotnet?.let { KeyValue(stringResource(R.string.installations_detail_required_dotnet), it) }
            if (installed.skippedSpecialFiles > 0) {
                DetailText(stringResource(R.string.installations_detail_skipped_special, installed.skippedSpecialFiles))
            }
            if (installed.hardlinksCopied > 0) {
                DetailText(stringResource(R.string.installations_detail_hardlinks_copied, installed.hardlinksCopied))
            }
            KeyValue(stringResource(R.string.installations_detail_source), installed.sourceUrl, mono = true)
            if (line.canRemove) {
                OutlinedButton(onClick = { onRemove(installed) }) { Text(stringResource(R.string.installations_remove)) }
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        Text(stringResource(R.string.installations_available_header), style = MaterialTheme.typography.titleSmall)
        if (line.versions.isEmpty()) {
            DetailText(line.catalogError?.let { stringResource(R.string.installations_versions_failed, it) } ?: stringResource(R.string.installations_loading))
        }
        line.versions.forEach { artifact ->
            val selectable = artifact.notInstallableReason == null && artifact.version !in installedVersions
            Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                RadioButton(
                    selected = selected == artifact,
                    onClick = { selected = artifact },
                    enabled = selectable && !busy,
                )
                Column(modifier = Modifier.weight(1f).padding(top = 12.dp)) {
                    Text(
                        text = buildString {
                            append(artifact.version)
                            if (artifact.prerelease) append(" (preview)")
                            if (artifact.version in installedVersions) append(" — installed")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = listOfNotNull(
                            artifact.architecture,
                            artifact.sizeBytes?.let { "Download ${Bytes.format(it)}" },
                            CompatibilityChecker.requiredBytes(artifact)?.let { "needs ~${Bytes.format(it)} free" },
                            artifact.publishedAt?.take(10),
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = artifact.checksum?.let { "${it.algorithm.label} ${it.hex.take(16)}…" } ?: stringResource(R.string.installations_no_checksum),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    artifact.platformNote?.let { DetailText(it) }
                    if (artifact.isEndOfLife) DetailText(stringResource(R.string.installations_eol), error = true)
                    artifact.notInstallableReason?.let { DetailText(it, error = true) }
                    Text(
                        text = stringResource(R.string.installations_detail_source_named, artifact.sourceName),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        val choice = selected
        if (choice != null && !busy) {
            val compatibility = CompatibilityChecker.evaluate(choice, device)
            if (compatibility.installable) {
                Spacer(modifier = Modifier.height(4.dp))
                Button(onClick = { onInstall(choice) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.installations_install_version, choice.version))
                }
            }
        }
    }
}

@Composable
private fun KeyValue(key: String, value: String, mono: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = key,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(120.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = if (mono) FontFamily.Monospace else null,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DetailText(text: String, error: Boolean = false) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun InfoSurface(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.CardRadius),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        content = content,
    )
}

private fun enqueueMessage(result: EnqueueResult, artifact: RemoteArtifact): String = when (result) {
    is EnqueueResult.Enqueued -> "Installing ${artifact.component.displayName} ${artifact.version}"
    is EnqueueResult.AlreadyRunning -> "${artifact.component.displayName} already has an install in progress"
    is EnqueueResult.AlreadyInstalled -> "${artifact.component.displayName} ${artifact.version} is already installed"
    is EnqueueResult.NotInstallable -> result.reason
}

private fun removeMessage(result: RemoveResult, line: InstallationLine, installed: InstalledComponent): String = when (result) {
    RemoveResult.Removed -> "Removed ${line.title} ${installed.version}"
    RemoveResult.NotInstalled -> "${line.title} ${installed.version} was not installed"
    is RemoveResult.Busy -> "Finish or cancel the running install first"
    is RemoveResult.Failed -> "Could not remove: ${result.reason}"
}

/** One server kind and everything it still needs, queued together with one tap. */
private data class QuickSetup(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    /** Missing installs, in install order. Empty when everything is installed or installing. */
    val needed: List<RemoteArtifact>,
    /** A job for one of its components is already running. */
    val installing: Boolean,
)

@Composable
private fun QuickSetupCard(setup: QuickSetup, onSetUp: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.CardRadius),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = setup.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = setup.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = setup.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                when {
                    setup.needed.isNotEmpty() -> Button(onClick = onSetUp) { Text("Set up") }
                    setup.installing -> Text(
                        text = "Installing…",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    else -> Icon(
                        imageVector = Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (setup.needed.isNotEmpty()) {
                val size = setup.needed.mapNotNull { it.sizeBytes }.sum().takeIf { it > 0L }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = buildString {
                        append(setup.needed.joinToString(" · ") { it.component.displayName })
                        if (size != null) append(" · ${Bytes.format(size)}")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
