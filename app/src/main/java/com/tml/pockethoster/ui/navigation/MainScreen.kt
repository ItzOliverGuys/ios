package com.tml.pockethoster.ui.navigation

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.tml.pockethoster.R
import com.tml.pockethoster.data.LegacyStorageMigration
import com.tml.pockethoster.data.ModRepository
import com.tml.pockethoster.data.PrivateServerStorage
import com.tml.pockethoster.data.ServerFiles
import com.tml.pockethoster.data.ServerRepository
import com.tml.pockethoster.data.ServerRuntimePaths
import com.tml.pockethoster.domain.DependencyReport
import com.tml.pockethoster.domain.ModDependencyResolver
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.provider.ServerDocumentsProvider
import com.tml.pockethoster.runtime.InstalledTmlVersion
import android.widget.Toast
import com.tml.pockethoster.data.TmlServerCopier
import com.tml.pockethoster.service.ServerCopyController
import com.tml.pockethoster.service.ServerCopyStatus
import com.tml.pockethoster.ui.components.ServerCopyUi
import com.tml.pockethoster.install.AfterCreate
import com.tml.pockethoster.install.ComponentId
import com.tml.pockethoster.install.CreateLanding
import com.tml.pockethoster.install.LinuxSetup
import com.tml.pockethoster.install.LinuxSetupAction
import com.tml.pockethoster.install.LinuxStartGate
import com.tml.pockethoster.service.InstallationsController
import com.tml.pockethoster.runtime.TmlPackageManager
import com.tml.pockethoster.service.ServerRunState
import com.tml.pockethoster.service.ServerRuntimeController
import com.tml.pockethoster.ui.components.LinuxSetupDialog
import com.tml.pockethoster.ui.components.MissingDependenciesDialog
import com.tml.pockethoster.service.ConsoleCommands
import kotlinx.coroutines.launch
import com.tml.pockethoster.ui.components.rememberInstallStarter
import com.tml.pockethoster.runtime.WorkshopDependencyInstaller
import com.tml.pockethoster.ui.components.GridBackground
import com.tml.pockethoster.ui.components.LocalHasRootBackdrop
import kotlinx.coroutines.delay
import com.tml.pockethoster.ui.components.DeleteServerDialog
import com.tml.pockethoster.ui.components.BackgroundAccess
import com.tml.pockethoster.ui.components.BatteryExplainerDialog
import com.tml.pockethoster.ui.components.rememberBackgroundAccessState
import com.tml.pockethoster.service.BackgroundAccessPolicy
import com.tml.pockethoster.service.LaunchPrompt
import com.tml.pockethoster.install.NotificationPermissionPolicy
import com.tml.pockethoster.ui.screens.ConsoleScreen
import com.tml.pockethoster.ui.screens.CreateServerScreen
import com.tml.pockethoster.ui.screens.FilesScreen
import com.tml.pockethoster.ui.screens.HomeScreen
import com.tml.pockethoster.sync.ServerSyncLink
import com.tml.pockethoster.sync.SyncApiClient
import com.tml.pockethoster.sync.SyncGroup
import com.tml.pockethoster.sync.SyncStore
import com.tml.pockethoster.ui.screens.CloudSyncScreen
import com.tml.pockethoster.ui.screens.InstallationsScreen
import com.tml.pockethoster.ui.screens.ModsScreen
import com.tml.pockethoster.ui.screens.ServerDetailsScreen
import com.tml.pockethoster.ui.screens.ServerSettingsScreen
import com.tml.pockethoster.ui.screens.SettingsScreen
import com.tml.pockethoster.ui.screens.TextEditorScreen
import com.tml.pockethoster.ui.theme.AppAppearanceConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun MainScreen(
    modifier: Modifier = Modifier,
    appearance: AppAppearanceConfig = AppAppearanceConfig(),
    onAppearanceChange: (AppAppearanceConfig) -> Unit = {},
    /** Changes each time a notification asks to open the Installations screen. */
    openInstallationsRequest: Int = 0,
    /** The job whose notification was tapped; its details open in Installations. */
    openInstallationsJobId: String? = null,
) {
    val context = LocalContext.current.applicationContext
    val repository = remember(context) {
        ServerRepository(context.filesDir) { ServerDocumentsProvider.notifyAll(context) }
    }
    val storage = remember(context) { PrivateServerStorage.repository(context.filesDir) }
    val migration = remember(context) { LegacyStorageMigration(context) }
    val packageManager = remember(context) { TmlPackageManager(context) }
    val installs by InstallationsController.state.collectAsState()
    val catalog by InstallationsController.catalog.collectAsState()
    val installStarter = rememberInstallStarter()
    val runtimeController = remember(context) { ServerRuntimeController(context) }
    val runStatus by runtimeController.status.collectAsState()
    val copyJobs by ServerCopyController.state.collectAsState()
    var copyPresent by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }

    var migrationRevision by remember { mutableIntStateOf(0) }
    var servers by remember { mutableStateOf<List<ServerConfig>?>(null) }
    var enabledModCounts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var loadFailed by remember { mutableStateOf(false) }

    // Oliver's navigation state (preserved)
    var showCreate by rememberSaveable { mutableStateOf(false) }
    var selectedServerId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedSettingsServerId by rememberSaveable { mutableStateOf<String?>(null) }
    // The server whose "Delete server?" confirmation is open (from the Home card's ⋮ sheet).
    var deleteServerId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedTab by rememberSaveable { mutableStateOf(MainTab.Home) }
    var filesServerId by rememberSaveable { mutableStateOf<String?>(null) }
    var showInstallations by rememberSaveable { mutableStateOf(false) }
    var showCloudSync by rememberSaveable { mutableStateOf(false) }
    var openSettingsOnSync by rememberSaveable { mutableStateOf(false) }
    var syncRefreshTick by remember { mutableIntStateOf(0) }
    var syncLinks by remember { mutableStateOf<Map<String, ServerSyncLink>>(emptyMap()) }
    var remoteGroupsById by remember { mutableStateOf<Map<String, SyncGroup>>(emptyMap()) }
    var currentSyncUserId by remember { mutableStateOf<String?>(null) }

    // Per-server Console overlay (opened from Home card Start/Console or Server Details)
    var openConsoleServerId by rememberSaveable { mutableStateOf<String?>(null) }
    var directEditorTarget by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    // Mods tab state (selected server + optional jump into Steam Workshop)
    var modsServerId by rememberSaveable { mutableStateOf<String?>(null) }
    var modsOpenedForWorkshop by rememberSaveable { mutableStateOf(false) }
    var modsReturnToFiles by rememberSaveable { mutableStateOf(false) }
    // Set once the user pressed Install in the required-components dialog: from then on, a step
    // that becomes installable (the .NET 8 dependencies once Debian 13 lands) is queued too.
    var linuxSetupRequested by rememberSaveable { mutableStateOf(false) }
    // Shown when Start is pressed for a server whose software, Mono/.NET 8 runtime, or frpc is missing.
    var missingSetupPrompt by remember { mutableStateOf<Pair<String, String>?>(null) }
    // The "Server created" message on Home after Create; cleared when dismissed or that server starts.
    var createdNotice by remember { mutableStateOf<CreatedNotice?>(null) }

    var runtimeRefreshTick by remember { mutableIntStateOf(0) }
    var modsRefreshTick by remember { mutableIntStateOf(0) }
    var installedTmlVersions by remember { mutableStateOf<List<InstalledTmlVersion>>(emptyList()) }
    var pendingLaunchServer by remember { mutableStateOf<ServerConfig?>(null) }
    // The Console line for a start the user chose to run despite missing mod dependencies.
    var pendingLaunchNotice by remember { mutableStateOf<String?>(null) }
    // Open "Missing mod dependencies" dialog (Start or Restart).
    var depPrompt by remember { mutableStateOf<DependencyPrompt?>(null) }
    var depBusy by remember { mutableStateOf(false) }
    var depProgress by remember { mutableStateOf<String?>(null) }
    // A dependency name to search for when Mods opens from that dialog's "Find on Workshop".
    var modsWorkshopSearch by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val stateHolder = rememberSaveableStateHolder()

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ ->
        val pending = pendingLaunchServer
        val notice = pendingLaunchNotice
        pendingLaunchServer = null
        pendingLaunchNotice = null
        if (pending != null) {
            selectedServerId = null
            runtimeController.startServer(pending.id, pending.name, notice)
            openConsoleServerId = pending.id
        }
    }

    fun executeServerLaunch(server: ServerConfig, notice: String? = null) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingLaunchServer = server
            pendingLaunchNotice = notice
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        selectedServerId = null
        runtimeController.startServer(server.id, server.name, notice)
        openConsoleServerId = server.id
    }

    // Refresh Cloud Sync links + live host statuses whenever Home is shown or sync state changes
    LaunchedEffect(syncRefreshTick, selectedTab, showCloudSync, runStatus.state) {
        val store = SyncStore(context.filesDir)
        val loadedLinks = withContext(Dispatchers.IO) { store.loadAllLinks() }
        val activeSession = withContext(Dispatchers.IO) { store.loadSession() }
        syncLinks = loadedLinks.associateBy { it.serverId }
        currentSyncUserId = activeSession?.user?.id
        if (loadedLinks.isNotEmpty() && activeSession != null) {
            val fetched = withContext(Dispatchers.IO) {
                runCatching { SyncApiClient(store).listGroups() }.getOrNull()
            }
            if (fetched != null) {
                remoteGroupsById = fetched.associateBy { it.id }
            }
        } else {
            remoteGroupsById = emptyMap()
        }
    }

    // First launch only sets up Debian 13 and the packages Linux + Steam Workshop need. Picking
    // Terraria or tModLoader in Create sends the user to Installations for Mono or .NET 8, and
    // frpc for Public IP is added there too, with no second popup.
    val linuxSetup = remember(installs, catalog.entries) {
        LinuxSetup.state(
            installed = installs.installed,
            jobs = installs.jobs,
            distroPackages = installs.distroPackages,
            records = installs.dependencyRecords,
            packageInstall = installs.packageInstall,
            catalog = catalog.entries,
            includeRuntime = false,
        )
    }

    fun runLinuxSetup(retry: Boolean) {
        // A press with no usable download sources yet fetches them again; the effect below
        // queues the installs once they arrive.
        if (retry && (catalog.entries == null || linuxSetup.catalogError != null)) {
            InstallationsController.loadCatalog(force = true)
        }
        LinuxSetup.nextActions(linuxSetup, catalog.entries, retry).forEach { action ->
            when (action) {
                is LinuxSetupAction.Install -> InstallationsController.install(context, action.artifact) { }
                LinuxSetupAction.InstallDependencies ->
                    InstallationsController.installDependencies(context, LinuxSetup.DISTRO, LinuxSetup.DEPENDENCY_SET) { }
                LinuxSetupAction.InstallMono ->
                    InstallationsController.installDependencies(context, LinuxSetup.DISTRO, LinuxSetup.MONO_SET) { }
                is LinuxSetupAction.Resume -> InstallationsController.resume(context, action.jobId)
            }
        }
    }

    // Start launches right away with the mods already enabled for that server; mods are
    // enabled or disabled beforehand from the Mods screen. While the Linux components are
    // missing the install dialog is showing (it cannot be dismissed); a missing tModLoader
    // package points to Installations and is never downloaded without the user's say.
    // Start runs the server with the Linux (PRoot) engine from the server's own tModLoader copy;
    // a server without one gets it copied first (with progress in the Console).
    // Before Start or Restart of a tModLoader server, its enabled mods are checked for required
    // dependencies that will not load (not installed, disabled, too old). When some are missing
    // the dialog asks first; otherwise [proceed] runs at once with no Console notice.
    fun withDependencyCheck(server: ServerConfig, restart: Boolean, proceed: (String?) -> Unit) {
        if (!server.software.supportsMods) {
            proceed(null)
            return
        }
        scope.launch {
            val report = withContext(Dispatchers.IO) {
                runCatching { ModRepository(ServerRuntimePaths.modsDir(context.filesDir, server.id), ServerRuntimePaths.sharedModsLibraryDir(context.filesDir)).dependencyReport() }
                    .getOrDefault(DependencyReport.EMPTY)
            }
            if (report.hasMissing) {
                depPrompt = DependencyPrompt(server, restart, report)
            } else {
                proceed(null)
            }
        }
    }

    fun continueAfterDependencyCheck(prompt: DependencyPrompt, notice: String?) {
        if (prompt.restart) runtimeController.restartServer(notice) else executeServerLaunch(prompt.server, notice)
    }

    fun requestRestartServer() {
        val active = runStatus.activeServerId?.let { id -> servers?.firstOrNull { it.id == id } }
        if (active == null) {
            runtimeController.restartServer()
            return
        }
        withDependencyCheck(active, restart = true) { notice -> runtimeController.restartServer(notice) }
    }

    fun requestStartServer(server: ServerConfig) {
        if (createdNotice?.serverId == server.id) createdNotice = null
        (copyJobs[server.id] as? ServerCopyStatus.Copying)?.let {
            Toast.makeText(context, context.getString(R.string.server_copy_wait, it.percent), Toast.LENGTH_SHORT).show()
            return
        }
        when (
            LinuxSetup.startGate(
                isTModLoaderServer = server.software == ServerSoftware.TMODLOADER,
                allInstalled = linuxSetup.allInstalled,
                hasTModLoaderInstalled = installedTmlVersions.isNotEmpty(),
            )
        ) {
            LinuxStartGate.START -> {
                val missing = if (installs.loaded) {
                    LinuxSetup.missingServerRequirement(server, installs.installed, installs.distroPackages)
                } else {
                    null
                }
                if (missing != null) {
                    missingSetupPrompt = missing
                    return
                }
                withDependencyCheck(server, restart = false) { notice ->
                    executeServerLaunch(server, notice)
                }
            }
            LinuxStartGate.INSTALL_COMPONENTS -> InstallationsController.refresh(context)
            LinuxStartGate.INSTALL_TMODLOADER -> {
                missingSetupPrompt = context.getString(R.string.tml_missing_title) to context.getString(R.string.tml_missing_body)
            }
        }
    }

    fun openModsFor(server: ServerConfig, workshop: Boolean = false, returnToFiles: Boolean = false) {
        if (!server.software.supportsMods) return
        modsServerId = server.id
        modsOpenedForWorkshop = workshop
        modsWorkshopSearch = null
        modsReturnToFiles = returnToFiles
        openConsoleServerId = null
        selectedServerId = null
        selectedSettingsServerId = null
        selectedTab = MainTab.Mods
    }

    DisposableEffect(runtimeController) {
        runtimeController.bindIfRunning()
        onDispose { runtimeController.unbind() }
    }

    LaunchedEffect(openInstallationsRequest) {
        if (openInstallationsRequest > 0) showInstallations = true
    }

    LaunchedEffect(repository) {
        val result = withContext(Dispatchers.IO) {
            runCatching { repository.loadServers() }
        }
        result.onSuccess {
            servers = it
            modsRefreshTick++
        }.onFailure { loadFailed = true }
    }

    val serversLoaded = servers != null
    LaunchedEffect(serversLoaded) {
        val loaded = servers ?: return@LaunchedEffect
        val report = withContext(Dispatchers.IO) {
            runCatching { migration.migratePersisted(loaded.map { it.id }.toSet()) }.getOrNull()
        }
        if (report != null) {
            if (report.movedAnything) ServerDocumentsProvider.notifyAll(context)
            migrationRevision += 1
        }
    }

    LaunchedEffect(servers, modsRefreshTick) {
        val list = servers ?: return@LaunchedEffect
        enabledModCounts = withContext(Dispatchers.IO) {
            list.filter { it.software.supportsMods }.associate { srv ->
                srv.id to ModRepository(ServerRuntimePaths.modsDir(context.filesDir, srv.id), ServerRuntimePaths.sharedModsLibraryDir(context.filesDir)).readEnabledIds().size
            }
        }
    }

    // Read installs from disk and the download sources once at launch, for the setup dialog.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { InstallationsController.manager(context) }
        InstallationsController.refresh(context)
        InstallationsController.loadCatalog()
    }

    // After Install was pressed, queue whatever became installable (the .NET 8 dependencies need
    // Debian 13 first). Failed or interrupted steps wait for Retry instead of looping.
    LaunchedEffect(linuxSetupRequested, linuxSetup, catalog.entries) {
        if (linuxSetupRequested && !linuxSetup.allInstalled) runLinuxSetup(retry = false)
    }

    // Also refresh installed tModLoader packages whenever returning from Oliver's InstallationsScreen
    LaunchedEffect(runtimeRefreshTick, showInstallations) {
        installedTmlVersions = withContext(Dispatchers.IO) { packageManager.listInstalledTmlVersions() }
    }

    // Which tModLoader servers already hold their own tModLoader copy (read from disk), merged
    // with copies running now, for the server cards.
    LaunchedEffect(servers, copyJobs, runStatus.state) {
        val list = servers ?: return@LaunchedEffect
        copyPresent = withContext(Dispatchers.IO) {
            list.associate { it.id to TmlServerCopier.forSoftware(context.filesDir, it.software).isCopyPresent(it.id) }
        }
    }

    LaunchedEffect(selectedServerId, servers) {
        val id = selectedServerId
        val loaded = servers
        if (id != null && loaded != null && loaded.none { it.id == id }) {
            selectedServerId = null
        }
    }

    val serverList = servers.orEmpty()
    val anyServerActive = runStatus.state == ServerRunState.RUNNING ||
        runStatus.state == ServerRunState.STARTING ||
        runStatus.state == ServerRunState.STOPPING

    BackHandler(
        enabled = !showCreate &&
            !showInstallations &&
            openConsoleServerId == null &&
            selectedServerId == null &&
            selectedSettingsServerId == null &&
            selectedTab != MainTab.Home,
    ) {
        if (selectedTab == MainTab.Mods && modsReturnToFiles) {
            modsReturnToFiles = false
            selectedTab = MainTab.Files
        } else {
            selectedTab = MainTab.Home
        }
    }

    // Launch-time "Install required components" dialog for Debian 13 and the packages Linux +
    // Workshop need. It never re-pops for .NET 8, Mono or frpc (those live in Installations).
    val linuxDialogShowing = !showInstallations &&
        LinuxSetup.shouldShowDialog(installs.loaded, linuxSetup.allInstalled, anyServerActive)
    if (linuxDialogShowing) {
        LinuxSetupDialog(
            state = linuxSetup,
            catalogLoading = catalog.loading,
            catalogReady = catalog.entries != null,
            onInstall = {
                installStarter.start {
                    linuxSetupRequested = true
                    runLinuxSetup(retry = true)
                }
            },
        )
    }

    // Launch-time background access: notifications (Android 13+), then the battery explainer.
    // At most once each per launch while not granted, and never over another dialog.
    val backgroundAccess = rememberBackgroundAccessState()
    var notificationsAsked by remember { mutableStateOf(NotificationPermissionPolicy.askedThisRun) }
    var batteryAsked by remember { mutableStateOf(BackgroundAccessPolicy.batteryAskedThisRun) }
    // True while Android's notification dialog is up: the battery explainer waits for its answer.
    var notificationDialogUp by remember { mutableStateOf(false) }
    val launchPrompt = BackgroundAccessPolicy.nextLaunchPrompt(
        state = backgroundAccess,
        otherDialogShowing = linuxDialogShowing || missingSetupPrompt != null || deleteServerId != null || depPrompt != null ||
            pendingLaunchServer != null || notificationDialogUp,
        notificationsAskedThisRun = notificationsAsked,
        batteryAskedThisRun = batteryAsked,
    )
    val launchNotificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        notificationDialogUp = false
    }
    LaunchedEffect(launchPrompt) {
        if (launchPrompt == LaunchPrompt.NOTIFICATIONS) {
            NotificationPermissionPolicy.askedThisRun = true
            notificationsAsked = true
            notificationDialogUp = true
            launchNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    if (launchPrompt == LaunchPrompt.BATTERY) {
        BatteryExplainerDialog(
            onAllow = {
                BackgroundAccessPolicy.batteryAskedThisRun = true
                batteryAsked = true
                BackgroundAccess.requestBatteryExemption(context)
            },
            onNotNow = {
                BackgroundAccessPolicy.batteryAskedThisRun = true
                batteryAsked = true
            },
        )
    }

    missingSetupPrompt?.let { (title, body) ->
        AlertDialog(
            onDismissRequest = { missingSetupPrompt = null },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                Button(onClick = {
                    missingSetupPrompt = null
                    showInstallations = true
                }) { Text(stringResource(R.string.tml_missing_open)) }
            },
            dismissButton = {
                TextButton(onClick = { missingSetupPrompt = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    depPrompt?.let { prompt ->
        fun runDepDownloads(names: List<String>) {
            depBusy = true
            depProgress = "Preparing Steam Workshop download…"
            scope.launch {
                val summary = withContext(Dispatchers.IO) {
                    WorkshopDependencyInstaller.downloadDependencies(
                        context = context,
                        dependencyNames = names,
                        serverId = prompt.server.id,
                        enableForServer = true,
                        onProgress = { msg -> depProgress = msg },
                    )
                }
                val repo = ModRepository(
                    ServerRuntimePaths.modsDir(context.filesDir, prompt.server.id),
                    ServerRuntimePaths.sharedModsLibraryDir(context.filesDir),
                )
                val updatedReport = withContext(Dispatchers.IO) {
                    runCatching { repo.dependencyReport() }.getOrDefault(DependencyReport.EMPTY)
                }
                depBusy = false
                depProgress = null
                modsRefreshTick++
                runCatching { ServerDocumentsProvider.notifyAll(context) }
                if (!updatedReport.hasMissing) {
                    depPrompt = null
                    continueAfterDependencyCheck(prompt, null)
                } else {
                    depPrompt = prompt.copy(
                        report = updatedReport,
                        message = summary.summaryMessage(),
                    )
                }
            }
        }

        MissingDependenciesDialog(
            serverName = prompt.server.name,
            report = prompt.report,
            isRestart = prompt.restart,
            busy = depBusy,
            linuxReady = linuxSetup.allInstalled,
            progressMessage = depProgress,
            message = prompt.message,
            onEnable = { dependency ->
                depBusy = true
                scope.launch {
                    val repo = ModRepository(
                        ServerRuntimePaths.modsDir(context.filesDir, prompt.server.id),
                        ServerRuntimePaths.sharedModsLibraryDir(context.filesDir),
                    )
                    val (outcome, report) = withContext(Dispatchers.IO) {
                        val outcome = runCatching { repo.setModEnabled(dependency, enable = true) }.getOrNull()
                        outcome to runCatching { repo.dependencyReport() }.getOrDefault(DependencyReport.EMPTY)
                    }
                    depBusy = false
                    modsRefreshTick++
                    runCatching { ServerDocumentsProvider.notifyAll(context) }
                    if (!report.hasMissing) {
                        depPrompt = null
                        continueAfterDependencyCheck(prompt, null)
                    } else {
                        val failed = outcome?.takeIf { !it.succeeded }
                        depPrompt = prompt.copy(
                            report = report,
                            message = failed?.let {
                                context.getString(R.string.moddeps_enable_failed, dependency, it.errorMessage ?: "")
                            },
                        )
                    }
                }
            },
            onDownloadDependency = { dependency -> runDepDownloads(listOf(dependency)) },
            onDownloadAllMissing = { deps -> runDepDownloads(deps) },
            onFindOnWorkshop = { dependency ->
                depPrompt = null
                modsServerId = prompt.server.id
                modsWorkshopSearch = dependency
                modsOpenedForWorkshop = true
                modsReturnToFiles = false
                openConsoleServerId = null
                selectedServerId = null
                selectedTab = MainTab.Mods
            },
            onStartAnyway = {
                depPrompt = null
                continueAfterDependencyCheck(
                    prompt,
                    ModDependencyResolver.consoleWarning(prompt.report, ConsoleCommands.APP_PREFIX),
                )
            },
            onCancel = { depPrompt = null },
        )
    }

    // Lazy-mount + gentle background pre-warm so cold start only composes Home,
    // while switching between Home / Mods / Files / Profile is instant (<1 frame, zero re-inflation).
    var mountedTabs by remember { mutableStateOf(setOf(selectedTab)) }
    LaunchedEffect(selectedTab) {
        if (selectedTab !in mountedTabs) {
            mountedTabs = mountedTabs + selectedTab
        }
    }
    LaunchedEffect(Unit) {
        val rest = MainTab.entries.filter { it != selectedTab }
        for (tab in rest) {
            delay(140L)
            if (tab !in mountedTabs) {
                mountedTabs = mountedTabs + tab
            }
        }
    }

    val focusManager = LocalFocusManager.current
    val moddableServers = remember(serverList) { serverList.filter { it.software.supportsMods } }
    val activeModServer = remember(moddableServers, modsServerId) {
        modsServerId?.let { id -> moddableServers.firstOrNull { it.id == id } }
            ?: moddableServers.firstOrNull()
    }
    val computedCopyStates = remember(serverList, copyPresent, copyJobs) {
        serverCopyStates(serverList, copyPresent, copyJobs)
    }

    val openConsoleServer = openConsoleServerId?.let { id -> serverList.firstOrNull { it.id == id } }
    val settingsServerId = selectedSettingsServerId
    val selectedServer = selectedServerId?.let { id -> servers?.firstOrNull { it.id == id } }

    // ONE persistent Rust GLES3 backdrop for the entire app lifetime:
    // switching tabs OR opening/closing any overlay NEVER tears down or recreates a SurfaceView!
    Box(modifier = modifier.fillMaxSize()) {
        GridBackground(modifier = Modifier.matchParentSize(), isRoot = true)
        CompositionLocalProvider(LocalHasRootBackdrop provides true) {
            when {
                // Overlay 1: Oliver's InstallationsScreen
                showInstallations -> {
                    BackHandler { showInstallations = false }
                    InstallationsScreen(
                        onBack = { showInstallations = false },
                        modifier = Modifier.fillMaxSize(),
                        focusJobId = openInstallationsJobId,
                    )
                }

                // Overlay 1a: Shared Servers (Friend Access / Cloud Group Sync)
                showCloudSync -> {
                    BackHandler {
                        showCloudSync = false
                        syncRefreshTick++
                    }
                    CloudSyncScreen(
                        servers = serverList,
                        repository = repository,
                        onServersChanged = {
                            scope.launch {
                                val reloaded = withContext(Dispatchers.IO) { runCatching { repository.loadServers() }.getOrNull() }
                                if (reloaded != null) servers = reloaded
                                syncRefreshTick++
                            }
                        },
                        onSyncStateChanged = {
                            syncRefreshTick++
                            modsRefreshTick++
                        },
                        onOpenServerSync = { server ->
                            showCloudSync = false
                            openSettingsOnSync = true
                            selectedSettingsServerId = server.id
                        },
                        onStartServer = { server ->
                            showCloudSync = false
                            requestStartServer(server)
                        },
                        onBack = {
                            showCloudSync = false
                            syncRefreshTick++
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                // Overlay 1b: Direct Mod Config Editor (opened from Mods -> Mod Detail -> Edit Config)
                directEditorTarget != null -> {
                    val (editorServerId, editorPath) = directEditorTarget!!
                    val editorServer = serverList.firstOrNull { it.id == editorServerId }
                    if (editorServer == null) {
                        directEditorTarget = null
                    } else {
                        val serverFiles = remember(storage, editorServer.id) { ServerFiles(storage, editorServer.id) }
                        TextEditorScreen(
                            files = serverFiles,
                            path = editorPath,
                            serverName = editorServer.name,
                            serverRunning = runStatus.activeServerId == editorServer.id && anyServerActive,
                            onClose = { directEditorTarget = null },
                            onSaved = { modsRefreshTick++ },
                        )
                    }
                }

                // Overlay 2: Isolated Per-Server Console
                openConsoleServer != null -> {
                    ConsoleScreen(
                        server = openConsoleServer,
                        runStatus = runStatus,
                        liveConsoleLines = runtimeController.consoleLines,
                        onOpenMods = { server -> openModsFor(server) },
                        onStartServer = ::requestStartServer,
                        onStopServer = { runtimeController.stopServer() },
                        onRestartServer = { requestRestartServer() },
                        onForceKillServer = { runtimeController.forceKillServer() },
                        onSendCommand = { runtimeController.sendCommand(it) },
                        onLocalMessage = { runtimeController.appendLocalLine(it) },
                        onClearConsole = { runtimeController.clearLocalConsole() },
                        onBack = { openConsoleServerId = null },
                        modifier = Modifier.fillMaxSize(),
                        onOpenSettings = { server ->
                            openConsoleServerId = null
                            selectedSettingsServerId = server.id
                        },
                    )
                }

                // Overlay 3: CreateServerScreen
                showCreate -> {
                    stateHolder.SaveableStateProvider(CREATE_STATE_KEY) {
                        CreateServerScreen(
                            repository = repository,
                            onServerCreated = { created ->
                                servers = listOf(created) + (servers ?: emptyList())
                                modsRefreshTick++
                                val after = CreateLanding.decideFor(
                                    software = created.software,
                                    hasTModLoaderInstalled = installedTmlVersions.isNotEmpty(),
                                    hasTerrariaInstalled = installs.installed.any { it.component == ComponentId.TERRARIA_SERVER },
                                )
                                when (after) {
                                    // The server files are copied on first Start (the service does it
                                    // when they are missing), so creating a server stays instant.
                                    AfterCreate.COPY_TMODLOADER, AfterCreate.COPY_TERRARIA -> Unit
                                    AfterCreate.TMODLOADER_MISSING -> {
                                        missingSetupPrompt = context.getString(R.string.tml_missing_title) to context.getString(R.string.tml_missing_body)
                                    }
                                    AfterCreate.NOTHING -> Unit
                                }
                                stateHolder.removeState(CREATE_STATE_KEY)
                                showCreate = false
                                selectedServerId = null
                                selectedTab = MainTab.Home
                                createdNotice = CreatedNotice(
                                    serverId = created.id,
                                    text = context.getString(
                                        if (created.software.supportsMods) R.string.create_landed_mods else R.string.create_landed_plain,
                                        created.name,
                                    ),
                                )
                            },
                            onDone = {
                                stateHolder.removeState(CREATE_STATE_KEY)
                                showCreate = false
                                selectedTab = MainTab.Home
                            },
                            onOpenInstallations = { showInstallations = true },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                // Overlay 4: ServerSettingsScreen
                settingsServerId != null -> {
                    ServerSettingsScreen(
                        serverId = settingsServerId,
                        repository = repository,
                        onServerUpdated = { updated ->
                            servers = servers?.map { server ->
                                if (server.id == updated.id) updated else server
                            }
                        },
                        onBack = {
                            selectedSettingsServerId = null
                            openSettingsOnSync = false
                            syncRefreshTick++
                        },
                        modifier = Modifier.fillMaxSize(),
                        onOpenMods = { server -> openModsFor(server) },
                        onOpenInstallations = { showInstallations = true },
                        onOpenCloudSync = { showCloudSync = true },
                        initialOpenCloudSync = openSettingsOnSync,
                        isServerRunningLocally = anyServerActive && runStatus.activeServerId == settingsServerId,
                        liveRamBytes = if (runStatus.activeServerId == settingsServerId) runStatus.rssBytes else 0L,
                        syncRefreshTick = syncRefreshTick,
                        onSyncStateChanged = {
                            syncRefreshTick++
                            modsRefreshTick++
                        },
                    )
                }

                // Overlay 5: ServerDetailsScreen
                selectedServer != null -> {
                    val isThisActive = runStatus.activeServerId == selectedServer.id
                    ServerDetailsScreen(
                        server = selectedServer,
                        repository = repository,
                        enabledModsCount = enabledModCounts[selectedServer.id] ?: 0,
                        isActiveServer = isThisActive,
                        runState = runStatus.state,
                        anotherServerRunning = anyServerActive && !isThisActive,
                        linuxReady = linuxSetup.allInstalled,
                        hasTmlInstalled = installedTmlVersions.isNotEmpty(),
                        onStartServer = { requestStartServer(selectedServer) },
                        onStopServer = { runtimeController.stopServer() },
                        onRestartServer = { requestRestartServer() },
                        onForceStopServer = { runtimeController.forceKillServer() },
                        onOpenMods = { openModsFor(selectedServer) },
                        onOpenConsole = { openConsoleServerId = selectedServer.id },
                        onServerUpdated = { updated ->
                            servers = servers?.map { server ->
                                if (server.id == updated.id) updated else server
                            }
                        },
                        onServerDeleted = { deletedId ->
                            SyncStore(context.filesDir).removeLinkForServer(deletedId)
                            servers = servers?.filterNot { it.id == deletedId }
                            selectedServerId = null
                            selectedTab = MainTab.Home
                            modsRefreshTick++
                            syncRefreshTick++
                        },
                        onBack = { selectedServerId = null },
                        modifier = Modifier.fillMaxSize(),
                        onOpenInstallations = { showInstallations = true },
                        onOpenSettings = {
                            selectedServerId = null
                            selectedSettingsServerId = selectedServer.id
                        },
                    )
                }

                // Primary 4-tab Scaffold: Home · Mods · (+) · Files · Profile
                else -> {
                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        containerColor = Color.Transparent,
                        bottomBar = {
                            FloatingBottomNav(
                                selectedTab = selectedTab,
                                onSelect = { tab ->
                                    if (tab != selectedTab) {
                                        focusManager.clearFocus()
                                        if (tab == MainTab.Mods) {
                                            modsOpenedForWorkshop = false
                                            modsWorkshopSearch = null
                                            modsReturnToFiles = false
                                        }
                                        selectedTab = tab
                                    }
                                },
                            )
                        },
                    ) { innerPadding ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                                // innerPadding already reserves the bottom nav and navigation bar;
                                // mark it consumed so imePadding adds only the part of the keyboard
                                // that rises above it. Tab screens (Files search, the text editor,
                                // Workshop search) then shrink to sit on the keyboard instead of
                                // being covered, with no gap from counting the nav bar twice.
                                .consumeWindowInsets(innerPadding)
                                .imePadding(),
                        ) {
                            MainTab.entries.forEach { tab ->
                                if (tab in mountedTabs) {
                                    val active = tab == selectedTab
                                    key(tab) {
                                        stateHolder.SaveableStateProvider(tab.name) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .zIndex(if (active) 1f else 0f)
                                                    .graphicsLayer { alpha = if (active) 1f else 0f }
                                                    .then(
                                                        if (active) {
                                                            Modifier.pointerInput(Unit) {
                                                                awaitPointerEventScope {
                                                                    while (true) awaitPointerEvent()
                                                                }
                                                            }
                                                        } else {
                                                            Modifier
                                                                .drawWithContent { /* hidden tab: zero draw cost */ }
                                                                .clearAndSetSemantics {}
                                                        },
                                                    ),
                                            ) {
                                                when (tab) {
                                                    MainTab.Home -> HomeScreen(
                                                        servers = servers,
                                                        loadFailed = loadFailed,
                                                        onOpenServer = { selectedServerId = it.id },
                                                        onDeleteServer = { deleteServerId = it.id },
                                                        onOpenConsole = { openConsoleServerId = it.id },
                                                        onOpenFiles = { server ->
                                                            filesServerId = server.id
                                                            selectedTab = MainTab.Files
                                                        },
                                                        onOpenServerSettings = {
                                                            openSettingsOnSync = false
                                                            selectedSettingsServerId = it.id
                                                        },
                                                        onOpenCloudSync = { showCloudSync = true },
                                                        onOpenServerSync = { server ->
                                                            openSettingsOnSync = true
                                                            selectedSettingsServerId = server.id
                                                        },
                                                        syncLinks = syncLinks,
                                                        remoteGroupsById = remoteGroupsById,
                                                        currentSyncUserId = currentSyncUserId,
                                                        onCreateServer = { showCreate = true },
                                                        runStatus = runStatus,
                                                        linuxReady = linuxSetup.allInstalled,
                                                        hasTmlInstalled = installedTmlVersions.isNotEmpty(),
                                                        copyStates = computedCopyStates,
                                                        onStartServer = ::requestStartServer,
                                                        onStopServer = { runtimeController.stopServer() },
                                                        onRestartServer = { requestRestartServer() },
                                                        onForceStopServer = { runtimeController.forceKillServer() },
                                                        onSendCommand = { runtimeController.sendCommand(it) },
                                                        notice = createdNotice?.text,
                                                        onDismissNotice = { createdNotice = null },
                                                    )
                                                    MainTab.Mods -> ModsScreen(
                                                        servers = moddableServers,
                                                        selectedServer = activeModServer,
                                                        linuxReady = linuxSetup.allInstalled,
                                                        openOnWorkshop = modsOpenedForWorkshop,
                                                        workshopSearch = modsWorkshopSearch,
                                                        isTabActive = active,
                                                        onSelectServer = { modsServerId = it.id },
                                                        onOpenFiles = { server ->
                                                            filesServerId = server.id
                                                            selectedTab = MainTab.Files
                                                        },
                                                        onModsChanged = { modsRefreshTick++ },
                                                        onOpenModConfig = { server, relPath -> directEditorTarget = server.id to relPath },
                                                        onBack = null,
                                                    )
                                                    MainTab.Files -> FilesScreen(
                                                        storage = storage,
                                                        migration = migration,
                                                        servers = servers,
                                                        openServerId = filesServerId,
                                                        onOpenServer = { filesServerId = it },
                                                        migrationRevision = migrationRevision,
                                                        onOpenWorkshop = { server ->
                                                            openModsFor(server, workshop = true, returnToFiles = true)
                                                        },
                                                        externalRefresh = modsRefreshTick,
                                                        runningServerId = runStatus.activeServerId.takeIf { anyServerActive },
                                                    )
                                                    MainTab.Settings -> SettingsScreen(
                                                        appearance = appearance,
                                                        onAppearanceChange = onAppearanceChange,
                                                        onOpenInstallations = { showInstallations = true },
                                                        onOpenCloudSync = { showCloudSync = true },
                                                        syncRefreshTick = syncRefreshTick,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            serverList.firstOrNull { it.id == deleteServerId }?.let { target ->
                DeleteServerDialog(
                    server = target,
                    repository = repository,
                    onDeleted = { deletedId ->
                        SyncStore(context.filesDir).removeLinkForServer(deletedId)
                        servers = servers?.filterNot { it.id == deletedId }
                        deleteServerId = null
                        modsRefreshTick++
                        syncRefreshTick++
                    },
                    onDismiss = { deleteServerId = null },
                )
            }
        }
    }
}

private const val CREATE_STATE_KEY = "create-server-wizard"

/** The message Home shows after Create landed there for [serverId]. */
private data class CreatedNotice(val serverId: String, val text: String)

/** The open "Missing mod dependencies" dialog: which server, Start or Restart, and what is missing. */
private data class DependencyPrompt(
    val server: ServerConfig,
    val restart: Boolean,
    val report: DependencyReport,
    val message: String? = null,
)

/** Per-server copy state for the cards: a running copy wins over what is on disk. */
internal fun serverCopyStates(
    servers: List<ServerConfig>,
    present: Map<String, Boolean>,
    jobs: Map<String, ServerCopyStatus>,
): Map<String, ServerCopyUi> = servers.associate { server ->
    server.id to when (val job = jobs[server.id]) {
        is ServerCopyStatus.Copying -> ServerCopyUi.Copying(job.percent)
        is ServerCopyStatus.Failed -> if (present[server.id] == true) ServerCopyUi.Present else ServerCopyUi.Failed(job.message)
        else -> if (present[server.id] == true) ServerCopyUi.Present else ServerCopyUi.Missing
    }
}

@Composable
private fun FloatingBottomNav(
    selectedTab: MainTab,
    onSelect: (MainTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .height(64.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.9f),
            ),
            shadowElevation = 8.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                MainTab.entries.forEach { tab ->
                    BottomNavItem(
                        tab = tab,
                        selected = tab == selectedTab,
                        onClick = { onSelect(tab) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun BottomNavItem(
    tab: MainTab,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(18.dp))
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.Tab,
            ),
        shape = RoundedCornerShape(18.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
        } else {
            Color.Transparent
        },
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                contentDescription = null,
                modifier = Modifier.size(21.dp),
                tint = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = stringResource(tab.labelRes),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
