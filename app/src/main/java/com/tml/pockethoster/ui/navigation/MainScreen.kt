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
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.tml.pockethoster.R
import com.tml.pockethoster.data.LegacyStorageMigration
import com.tml.pockethoster.data.ModRepository
import com.tml.pockethoster.data.PrivateServerStorage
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
import com.tml.pockethoster.install.CreateAutoStart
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
import com.tml.pockethoster.ui.components.GridBackground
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
import com.tml.pockethoster.ui.screens.InstallationsScreen
import com.tml.pockethoster.ui.screens.ModsScreen
import com.tml.pockethoster.ui.screens.ServerDetailsScreen
import com.tml.pockethoster.ui.screens.ServerSettingsScreen
import com.tml.pockethoster.ui.screens.SettingsScreen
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
    val runtimeSnapshot by runtimeController.snapshot.collectAsState()
    val copyJobs by ServerCopyController.state.collectAsState()
    val copier = remember(context) { TmlServerCopier(context.filesDir) }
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

    // Additive overlays for our Mod System and Console selection
    var showModsScreen by rememberSaveable { mutableStateOf(false) }
    var modsServerId by rememberSaveable { mutableStateOf<String?>(null) }
    // True when the Mods screen was opened from the Files tab's Workshop button: it opens on
    // the Steam Workshop browser and Back returns to the same Files folder.
    var modsOpenedForWorkshop by rememberSaveable { mutableStateOf(false) }
    // Set once the user pressed Install in the required-components dialog: from then on, a step
    // that becomes installable (the .NET 8 dependencies once Debian 13 lands) is queued too.
    var linuxSetupRequested by rememberSaveable { mutableStateOf(false) }
    // Shown when Start is pressed for a tModLoader server with no tModLoader package installed.
    var showTmlMissing by remember { mutableStateOf(false) }
    var consoleServerId by rememberSaveable { mutableStateOf<String?>(null) }

    var runtimeRefreshTick by remember { mutableIntStateOf(0) }
    var modsRefreshTick by remember { mutableIntStateOf(0) }
    var installedTmlVersions by remember { mutableStateOf<List<InstalledTmlVersion>>(emptyList()) }
    var pendingLaunchServer by remember { mutableStateOf<ServerConfig?>(null) }
    // The Console line for a start the user chose to run despite missing mod dependencies.
    var pendingLaunchNotice by remember { mutableStateOf<String?>(null) }
    // Open "Missing mod dependencies" dialog (Start, Restart or the start after Create).
    var depPrompt by remember { mutableStateOf<DependencyPrompt?>(null) }
    var depBusy by remember { mutableStateOf(false) }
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
            consoleServerId = pending.id
            selectedServerId = null
            runtimeController.startServer(pending.id, pending.name, notice)
            selectedTab = MainTab.Console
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
        consoleServerId = server.id
        selectedServerId = null
        runtimeController.startServer(server.id, server.name, notice)
        selectedTab = MainTab.Console
    }

    val linuxSetup = remember(installs, catalog.entries) {
        LinuxSetup.state(
            installed = installs.installed,
            jobs = installs.jobs,
            distroPackages = installs.distroPackages,
            records = installs.dependencyRecords,
            packageInstall = installs.packageInstall,
            catalog = catalog.entries,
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
                runCatching { ModRepository(ServerRuntimePaths.modsDir(context.filesDir, server.id)).dependencyReport() }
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
        val active = runtimeSnapshot.activeServerId?.let { id -> servers?.firstOrNull { it.id == id } }
        if (active == null) {
            runtimeController.restartServer()
            return
        }
        withDependencyCheck(active, restart = true) { notice -> runtimeController.restartServer(notice) }
    }

    fun requestStartServer(server: ServerConfig) {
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
            LinuxStartGate.START -> withDependencyCheck(server, restart = false) { notice ->
                executeServerLaunch(server, notice)
            }
            LinuxStartGate.INSTALL_COMPONENTS -> InstallationsController.refresh(context)
            LinuxStartGate.INSTALL_TMODLOADER -> showTmlMissing = true
        }
    }

    fun openModsFor(server: ServerConfig, workshop: Boolean = false) {
        if (!server.software.supportsMods) return
        modsServerId = server.id
        modsOpenedForWorkshop = workshop
        modsWorkshopSearch = null
        showModsScreen = true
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
                srv.id to ModRepository(ServerRuntimePaths.modsDir(context.filesDir, srv.id)).readEnabledIds().size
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
    LaunchedEffect(servers, copyJobs, runtimeSnapshot.state) {
        val list = servers ?: return@LaunchedEffect
        copyPresent = withContext(Dispatchers.IO) {
            list.filter { it.software == ServerSoftware.TMODLOADER }.associate { it.id to copier.isCopyPresent(it.id) }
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
    val anyServerActive = runtimeSnapshot.state == ServerRunState.RUNNING ||
        runtimeSnapshot.state == ServerRunState.STARTING ||
        runtimeSnapshot.state == ServerRunState.STOPPING

    BackHandler(
        enabled = !showCreate &&
            !showInstallations &&
            !showModsScreen &&
            selectedServerId == null &&
            selectedSettingsServerId == null &&
            selectedTab != MainTab.Home,
    ) {
        selectedTab = MainTab.Home
    }

    // Launch-time "Install required components" dialog for the Linux engine: Debian 13, the
    // .NET 8 linux-arm64 runtime and the .NET 8 dependencies for Debian. It cannot be dismissed
    // while any of them is missing and is never shown while a server is running. Emitted before
    // the overlays so it shows above every screen.
    if (LinuxSetup.shouldShowDialog(installs.loaded, linuxSetup.allInstalled, anyServerActive)) {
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
    val linuxDialogShowing = LinuxSetup.shouldShowDialog(installs.loaded, linuxSetup.allInstalled, anyServerActive)
    val launchPrompt = BackgroundAccessPolicy.nextLaunchPrompt(
        state = backgroundAccess,
        otherDialogShowing = linuxDialogShowing || showTmlMissing || deleteServerId != null || depPrompt != null ||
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

    if (showTmlMissing) {
        AlertDialog(
            onDismissRequest = { showTmlMissing = false },
            title = { Text(stringResource(R.string.tml_missing_title)) },
            text = { Text(stringResource(R.string.tml_missing_body)) },
            confirmButton = {
                Button(onClick = {
                    showTmlMissing = false
                    showInstallations = true
                }) { Text(stringResource(R.string.tml_missing_open)) }
            },
            dismissButton = {
                TextButton(onClick = { showTmlMissing = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    depPrompt?.let { prompt ->
        MissingDependenciesDialog(
            serverName = prompt.server.name,
            report = prompt.report,
            isRestart = prompt.restart,
            busy = depBusy,
            message = prompt.message,
            onEnable = { dependency ->
                depBusy = true
                scope.launch {
                    val repo = ModRepository(ServerRuntimePaths.modsDir(context.filesDir, prompt.server.id))
                    val (outcome, report) = withContext(Dispatchers.IO) {
                        val outcome = runCatching { repo.setModEnabled(dependency, enable = true) }.getOrNull()
                        outcome to runCatching { repo.dependencyReport() }.getOrDefault(DependencyReport.EMPTY)
                    }
                    depBusy = false
                    modsRefreshTick++
                    runCatching { ServerDocumentsProvider.notifyAll(context) }
                    if (!report.hasMissing) {
                        // Everything the start needs is enabled now: carry on with the Start
                        // (or Restart) the user already asked for.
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
            onFindOnWorkshop = { dependency ->
                depPrompt = null
                modsServerId = prompt.server.id
                modsWorkshopSearch = dependency
                modsOpenedForWorkshop = true
                showModsScreen = true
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

    // Overlay 1: Oliver's InstallationsScreen (preserved untouched)
    if (showInstallations) {
        BackHandler { showInstallations = false }
        InstallationsScreen(
            onBack = { showInstallations = false },
            modifier = modifier,
            focusJobId = openInstallationsJobId,
        )
        return
    }

    // Overlay 3: Dedicated Mods & Steam Workshop Screen (Installed | Steam Mods | Steam Plugins).
    // Only servers that can load mods (tModLoader) are offered here.
    if (showModsScreen) {
        val moddableServers = serverList.filter { it.software.supportsMods }
        val activeModServer = modsServerId?.let { id -> moddableServers.firstOrNull { it.id == id } }
            ?: selectedServerId?.let { id -> moddableServers.firstOrNull { it.id == id } }
            ?: moddableServers.firstOrNull()
        ModsScreen(
            servers = moddableServers,
            selectedServer = activeModServer,
            linuxReady = linuxSetup.allInstalled,
            openOnWorkshop = modsOpenedForWorkshop,
            workshopSearch = modsWorkshopSearch,
            onSelectServer = { modsServerId = it.id },
            onOpenFiles = { server ->
                filesServerId = server.id
                showModsScreen = false
                modsOpenedForWorkshop = false
                modsWorkshopSearch = null
                selectedServerId = null
                selectedTab = MainTab.Files
            },
            onModsChanged = { modsRefreshTick++ },
            onBack = {
                showModsScreen = false
                modsOpenedForWorkshop = false
                modsWorkshopSearch = null
            },
            modifier = modifier,
        )
        return
    }

    // Overlay 4: Oliver's CreateServerScreen; a new tModLoader server starts right after Create.
    if (showCreate) {
        stateHolder.SaveableStateProvider(CREATE_STATE_KEY) {
            CreateServerScreen(
                repository = repository,
                onServerCreated = { created ->
                    servers = listOf(created) + (servers ?: emptyList())
                    modsRefreshTick++
                    val after = CreateAutoStart.decide(
                        isTModLoaderServer = created.software == ServerSoftware.TMODLOADER,
                        startGate = LinuxSetup.startGate(
                            isTModLoaderServer = created.software == ServerSoftware.TMODLOADER,
                            allInstalled = linuxSetup.allInstalled,
                            hasTModLoaderInstalled = installedTmlVersions.isNotEmpty(),
                        ),
                        anotherServerActive = anyServerActive,
                    )
                    when (after) {
                        // Same path as Start: the server service copies tModLoader into the new
                        // server's folder (progress in the Console), then launches it.
                        AfterCreate.START_AND_OPEN_CONSOLE -> {
                            stateHolder.removeState(CREATE_STATE_KEY)
                            showCreate = false
                            consoleServerId = created.id
                            selectedTab = MainTab.Console
                            requestStartServer(created)
                        }
                        AfterCreate.OTHER_SERVER_RUNNING -> {
                            ServerCopyController.start(context, created)
                            stateHolder.removeState(CREATE_STATE_KEY)
                            showCreate = false
                            consoleServerId = created.id
                            selectedTab = MainTab.Console
                            Toast.makeText(
                                context,
                                context.getString(R.string.create_autostart_other_running, created.name),
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                        // The required-components dialog shows by itself; the copy still runs now.
                        AfterCreate.SETUP_INCOMPLETE -> {
                            ServerCopyController.start(context, created)
                            InstallationsController.refresh(context)
                        }
                        AfterCreate.TMODLOADER_MISSING -> showTmlMissing = true
                        AfterCreate.NOTHING -> Unit
                    }
                },
                onDone = {
                    stateHolder.removeState(CREATE_STATE_KEY)
                    showCreate = false
                    selectedTab = MainTab.Home
                },
                onOpenInstallations = { showInstallations = true },
                modifier = modifier,
            )
        }
        return
    }

    // Overlay 5: Oliver's ServerSettingsScreen (preserved untouched)
    val settingsServerId = selectedSettingsServerId
    if (settingsServerId != null) {
        ServerSettingsScreen(
            serverId = settingsServerId,
            repository = repository,
            onServerUpdated = { updated ->
                servers = servers?.map { server ->
                    if (server.id == updated.id) updated else server
                }
            },
            onBack = { selectedSettingsServerId = null },
            modifier = modifier,
            onOpenMods = { server -> openModsFor(server) },
        )
        return
    }

    // Overlay 6: Oliver's ServerDetailsScreen (preserved + Start/Stop/Mods/Console actions)
    val selectedServer = selectedServerId?.let { id ->
        servers?.firstOrNull { it.id == id }
    }
    if (selectedServer != null) {
        val isThisActive = runtimeSnapshot.activeServerId == selectedServer.id
        ServerDetailsScreen(
            server = selectedServer,
            repository = repository,
            enabledModsCount = enabledModCounts[selectedServer.id] ?: 0,
            isActiveServer = isThisActive,
            runState = runtimeSnapshot.state,
            anotherServerRunning = anyServerActive && !isThisActive,
            linuxReady = linuxSetup.allInstalled,
            hasTmlInstalled = installedTmlVersions.isNotEmpty(),
            onStartServer = { requestStartServer(selectedServer) },
            onStopServer = { runtimeController.stopServer() },
            onRestartServer = { requestRestartServer() },
            onForceStopServer = { runtimeController.forceKillServer() },
            onOpenMods = { openModsFor(selectedServer) },
            onOpenConsole = {
                consoleServerId = selectedServer.id
                selectedServerId = null
                selectedTab = MainTab.Console
            },
            onServerUpdated = { updated ->
                servers = servers?.map { server ->
                    if (server.id == updated.id) updated else server
                }
            },
            onServerDeleted = { deletedId ->
                servers = servers?.filterNot { it.id == deletedId }
                selectedServerId = null
                selectedTab = MainTab.Home
                modsRefreshTick++
            },
            onBack = { selectedServerId = null },
            modifier = modifier,
            onOpenInstallations = { showInstallations = true },
        )
        return
    }

    serverList.firstOrNull { it.id == deleteServerId }?.let { target ->
        DeleteServerDialog(
            server = target,
            repository = repository,
            onDeleted = { deletedId ->
                servers = servers?.filterNot { it.id == deletedId }
                deleteServerId = null
                modsRefreshTick++
            },
            onDismiss = { deleteServerId = null },
        )
    }

    val activeConsoleServer = remember(serverList, consoleServerId, runtimeSnapshot.activeServerId) {
        serverList.firstOrNull { it.id == consoleServerId }
            ?: serverList.firstOrNull { it.id == runtimeSnapshot.activeServerId }
            ?: serverList.firstOrNull()
    }

    val focusManager = LocalFocusManager.current

    // Oliver's EXACT 4-tab Scaffold + FloatingBottomNav (Home, Console, (+), Files, Profile)
    Box(modifier = modifier.fillMaxSize()) {
        // One shared backdrop: switching tabs must not tear down and restart the Liquid Glass loop.
        GridBackground(modifier = Modifier.matchParentSize())
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            bottomBar = {
                FloatingBottomNav(
                    selectedTab = selectedTab,
                    onSelect = { tab ->
                        if (tab != selectedTab) focusManager.clearFocus()
                        selectedTab = tab
                    },
                    onCreate = { showCreate = true },
                )
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                // Keep every tab composition alive after startup so the first click does not pay
                // debug-build class loading/JIT. Only the selected tab is drawn, hit-tested and
                // exposed to accessibility; the rest stay composed off-screen in the same box.
                MainTab.entries.forEach { tab ->
                    val active = tab == selectedTab
                    key(tab) {
                        stateHolder.SaveableStateProvider(tab.name) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .zIndex(if (active) 1f else 0f)
                                    .then(
                                        if (active) {
                                            Modifier.pointerInput(Unit) {
                                                // Blocks pointer hits from reaching hidden tabs below.
                                                awaitPointerEventScope {
                                                    while (true) awaitPointerEvent()
                                                }
                                            }
                                        } else {
                                            Modifier
                                                .drawWithContent { /* hidden tab: skip drawing */ }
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
                                        onOpenFiles = { server ->
                                            filesServerId = server.id
                                            selectedTab = MainTab.Files
                                        },
                                        onOpenServerSettings = { selectedSettingsServerId = it.id },
                                        runtimeSnapshot = runtimeSnapshot,
                                        linuxReady = linuxSetup.allInstalled,
                                        hasTmlInstalled = installedTmlVersions.isNotEmpty(),
                                        copyStates = serverCopyStates(serverList, copyPresent, copyJobs),
                                        onStartServer = ::requestStartServer,
                                        onStopServer = { runtimeController.stopServer() },
                                        onRestartServer = { requestRestartServer() },
                                        onForceStopServer = { runtimeController.forceKillServer() },
                                    )
                                    MainTab.Console -> ConsoleScreen(
                                        servers = serverList,
                                        selectedServer = activeConsoleServer,
                                        onSelectServer = { consoleServerId = it.id },
                                        runtimeSnapshot = runtimeSnapshot,
                                        linuxReady = linuxSetup.allInstalled,
                                        hasTmlInstalled = installedTmlVersions.isNotEmpty(),
                                        onOpenMods = { server -> openModsFor(server) },
                                        onStartServer = ::requestStartServer,
                                        onStopServer = { runtimeController.stopServer() },
                                        onRestartServer = { requestRestartServer() },
                                        onForceKillServer = { runtimeController.forceKillServer() },
                                        onSendCommand = { runtimeController.sendCommand(it) },
                                        onLocalMessage = { runtimeController.appendLocalLine(it) },
                                        onClearConsole = { runtimeController.clearLocalConsole() },
                                    )
                                    MainTab.Files -> FilesScreen(
                                        storage = storage,
                                        migration = migration,
                                        servers = servers,
                                        openServerId = filesServerId,
                                        onOpenServer = { filesServerId = it },
                                        migrationRevision = migrationRevision,
                                        onOpenWorkshop = { server -> openModsFor(server, workshop = true) },
                                        externalRefresh = modsRefreshTick,
                                        runningServerId = runtimeSnapshot.activeServerId.takeIf { anyServerActive },
                                    )
                                    MainTab.Settings -> SettingsScreen(
                                        appearance = appearance,
                                        onAppearanceChange = onAppearanceChange,
                                        onOpenInstallations = { showInstallations = true },
                                        onOpenModsWorkshop = {
                                            val moddable = serverList.filter { it.software.supportsMods }
                                            modsServerId = modsServerId?.takeIf { id -> moddable.any { it.id == id } }
                                                ?: moddable.firstOrNull()?.id
                                            modsOpenedForWorkshop = false
                                            modsWorkshopSearch = null
                                            showModsScreen = true
                                        },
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

private const val CREATE_STATE_KEY = "create-server-wizard"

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
    onCreate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .height(88.dp),
        ) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(72.dp),
                shape = RoundedCornerShape(30.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.9f),
                ),
                shadowElevation = 10.dp,
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MainTab.entries.forEach { tab ->
                        BottomNavItem(
                            tab = tab,
                            selected = tab == selectedTab,
                            onClick = { onSelect(tab) },
                            modifier = Modifier.weight(1f),
                        )
                        if (tab == MainTab.Console) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
            CreateNavButton(
                onClick = onCreate,
                modifier = Modifier.align(Alignment.TopCenter),
            )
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
    Column(
        modifier = modifier
            .fillMaxHeight()
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.Tab,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        Spacer(modifier = Modifier.height(4.dp))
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

@Composable
private fun CreateNavButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .width(76.dp)
            .height(88.dp)
            .clip(RoundedCornerShape(24.dp))
            .selectable(
                selected = false,
                onClick = onClick,
                role = Role.Button,
            ),
        contentAlignment = Alignment.TopCenter,
    ) {
        Surface(
            modifier = Modifier.size(56.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary,
            shadowElevation = 6.dp,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = null,
                    modifier = Modifier.size(30.dp),
                    tint = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
        Text(
            text = stringResource(R.string.nav_create),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 10.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}
