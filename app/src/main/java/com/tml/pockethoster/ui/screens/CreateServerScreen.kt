package com.tml.pockethoster.ui.screens

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Casino
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.compat.CompatibilityData
import com.tml.pockethoster.compat.CompatibilityRepository
import com.tml.pockethoster.compat.DeviceProfile
import com.tml.pockethoster.compat.RecommendationEngine
import com.tml.pockethoster.compat.RecommendationInput
import com.tml.pockethoster.compat.RequiredComponent
import com.tml.pockethoster.data.ServerRepository
import com.tml.pockethoster.domain.FrpRelayPreset
import com.tml.pockethoster.domain.LinuxEnvironment
import com.tml.pockethoster.domain.PublicIpConfig
import com.tml.pockethoster.domain.PublicIpPorts
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerConfigValidator
import com.tml.pockethoster.domain.ServerDraft
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.TerrariaNameGenerator
import com.tml.pockethoster.domain.ValidationIssue
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSize
import com.tml.pockethoster.install.CreateServerGate
import com.tml.pockethoster.install.CreateServerRequirements
import com.tml.pockethoster.install.EnqueueResult
import com.tml.pockethoster.install.LinuxSetup
import com.tml.pockethoster.install.RequirementState
import com.tml.pockethoster.install.RequirementStatus
import com.tml.pockethoster.install.VersionOrder
import com.tml.pockethoster.install.component
import com.tml.pockethoster.linux.DependencySetId
import com.tml.pockethoster.linux.DependencySets
import com.tml.pockethoster.linux.DpkgDatabase
import com.tml.pockethoster.linux.MemoryAllocation
import com.tml.pockethoster.linux.ProotAvailability
import com.tml.pockethoster.service.InstallationsController
import com.tml.pockethoster.ui.components.rememberInstallStarter
import com.tml.pockethoster.ui.components.GridBackground
import com.tml.pockethoster.ui.theme.UiTokens
import com.tml.pockethoster.ui.components.RamAllocationSetting
import com.tml.pockethoster.ui.model.descriptionRes
import com.tml.pockethoster.ui.model.icon
import com.tml.pockethoster.ui.model.labelRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlinx.coroutines.withContext

private const val STEP_COUNT = 5

@Composable
fun CreateServerScreen(
    repository: ServerRepository,
    onServerCreated: (ServerConfig) -> Unit,
    onDone: () -> Unit,
    /** Opens Profile → Installations so a missing install can be added. */
    onOpenInstallations: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val initialGeneratedName = rememberSaveable { TerrariaNameGenerator.generate() }
    var step by rememberSaveable { mutableStateOf(0) }
    var name by rememberSaveable { mutableStateOf(initialGeneratedName) }
    var software by rememberSaveable { mutableStateOf(ServerSoftware.TERRARIA) }
    // New servers always use Debian 13: the launch dialog installs it with .NET 8 and its dependencies.
    val linux = CreateServerRequirements.NEW_SERVER_LINUX
    // A version picked on the Version step; null means the newest installed one.
    var pickedVersion by rememberSaveable { mutableStateOf<String?>(null) }
    // Preselection from the install state happens once, and never overrides a user's pick.
    var softwarePicked by rememberSaveable { mutableStateOf(false) }
    var defaultsApplied by rememberSaveable { mutableStateOf(false) }
    var worldNameLinked by rememberSaveable { mutableStateOf(true) }
    var worldName by rememberSaveable { mutableStateOf(initialGeneratedName) }
    var worldSize by rememberSaveable { mutableStateOf(WorldSize.SMALL) }
    var difficulty by rememberSaveable { mutableStateOf(WorldDifficulty.NORMAL) }
    var seed by rememberSaveable { mutableStateOf("") }
    var maxPlayersText by rememberSaveable { mutableStateOf("8") }
    var portText by rememberSaveable { mutableStateOf("7777") }
    var publicIpEnabled by rememberSaveable { mutableStateOf(false) }
    var publicIpPreset by rememberSaveable { mutableStateOf(FrpRelayPreset.FREEFRP) }
    var publicIpRemotePort by rememberSaveable { mutableStateOf<Int?>(null) }
    // RAM allocation: Automatic (nothing saved) until the user turns it off and picks a value.
    var memoryAutomatic by rememberSaveable { mutableStateOf(true) }
    var memoryChosenMb by rememberSaveable { mutableStateOf<Int?>(null) }
    var showErrors by rememberSaveable { mutableStateOf(false) }

    var isSaving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    var createdServer by remember { mutableStateOf<ServerConfig?>(null) }

    val scope = rememberCoroutineScope()
    val context = LocalContext.current.applicationContext
    val installs by InstallationsController.state.collectAsState()
    val catalog by InstallationsController.catalog.collectAsState()
    // Bundled, researched compatibility data (assets/compat/compatibility.json).
    val compat by produceState<CompatibilityData?>(null, context) {
        value = withContext(Dispatchers.IO) { runCatching { CompatibilityRepository.load(context) }.getOrNull() }
    }
    val deviceProfile = remember(context) { DeviceProfile(Build.SUPPORTED_ABIS.toList(), readTotalRamBytes(context)) }
    val today = remember { LocalDate.now().toString() }
    var pendingInstall by remember { mutableStateOf<RequiredComponent?>(null) }
    var installMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        // Reads install manifests and jobs from disk (off the main thread) and keeps them fresh.
        withContext(Dispatchers.IO) { InstallationsController.manager(context) }
        InstallationsController.refresh(context)
        // Upstream versions, for the recommendation and its Install buttons.
        InstallationsController.loadCatalog()
    }
    LaunchedEffect(installs.loaded) {
        if (!installs.loaded || defaultsApplied) return@LaunchedEffect
        if (!softwarePicked) software = CreateServerRequirements.defaultSoftware(software, installs.installed, installs.jobs)
        defaultsApplied = true
    }

    val gate = remember(installs, software) {
        CreateServerRequirements.gate(software, installs.installed, installs.jobs)
    }
    val installedVersions = gate.software.installedVersions
    val version = pickedVersion?.takeIf { it in installedVersions } ?: installedVersions.firstOrNull()
    // Continue is allowed while the server software or its runtime is missing: Next installs them.
    val basicsReady = installs.loaded && gate.software.status != RequirementStatus.NOT_AVAILABLE_ARM64
    val requirementsStarter = rememberInstallStarter()

    /**
     * Next on the first step installs what the picked server needs and is still missing: its
     * server files (newest stable release) and its runtime, Mono for Terraria or .NET 8 for
     * tModLoader. The catalog only offers this device's architecture (arm64 or armhf).
     */
    fun installRequirements() {
        val entries = catalog.entries
        if (entries == null) {
            InstallationsController.loadCatalog(force = true)
        }
        val actions = mutableListOf<() -> Unit>()
        val softwareState = gate.software
        if (!softwareState.ready && softwareState.status != RequirementStatus.INSTALLING &&
            softwareState.status != RequirementStatus.UPDATING
        ) {
            entries?.firstOrNull { it.component == software.component }?.artifacts
                ?.filter { it.notInstallableReason == null }
                ?.let { list -> list.filter { !it.prerelease }.ifEmpty { list } }
                ?.maxWithOrNull { a, b -> VersionOrder.compare(a.version, b.version) }
                ?.let { artifact -> actions += { InstallationsController.install(context, artifact) { } } }
        }
        when (software) {
            ServerSoftware.TERRARIA -> {
                val monoSet = DependencySets.get(LinuxSetup.DISTRO, DependencySetId.MONO)
                val db = installs.distroPackages[LinuxSetup.DISTRO] ?: DpkgDatabase.EMPTY
                val monoBusy = installs.jobs.any { it.isDependency && it.component == LinuxSetup.DISTRO && it.dependencySet == DependencySetId.MONO.id && it.phase.active }
                if (monoSet != null && DependencySets.missing(monoSet, db).isNotEmpty() && !monoBusy) {
                    actions += { InstallationsController.installDependencies(context, LinuxSetup.DISTRO, DependencySetId.MONO) { } }
                }
            }
            ServerSoftware.TMODLOADER -> {
                val runtime = CreateServerRequirements.runtimeState(installs.installed, installs.jobs)
                if (!runtime.ready && runtime.status != RequirementStatus.INSTALLING && runtime.status != RequirementStatus.UPDATING) {
                    LinuxSetup.runtimeArtifact(entries)?.let { artifact -> actions += { InstallationsController.install(context, artifact) { } } }
                }
            }
        }
        if (actions.isNotEmpty()) requirementsStarter.start { actions.forEach { it() } }
    }
    // The newest installed .NET 8.0 runtime (from the launch dialog) is saved with the profile, when present.
    val dotnetRuntime = remember(installs) { CreateServerRequirements.newServerDotnet(installs.installed, installs.jobs) }

    // Recomputed whenever the software, version, Linux environment, installs or catalog change.
    val recommendation = remember(compat, software, version, linux, installs, catalog.entries, deviceProfile, today) {
        compat?.let {
            RecommendationEngine(it).recommend(
                RecommendationInput(
                    software = software,
                    selectedVersion = version,
                    selectedLinux = linux,
                    device = deviceProfile,
                    installed = installs.installed,
                    jobs = installs.jobs,
                    catalog = catalog.entries,
                    today = today,
                    distroPackages = installs.distroPackages,
                    packageInstallAvailable = installs.packageInstall is ProotAvailability.Available,
                    packageInstallUnavailableReason = (installs.packageInstall as? ProotAvailability.Unavailable)?.reason,
                ),
            )
        }
    }
    // "Use recommended" only changes the version, and only to one that is installed; the Linux
    // environment is always Debian 13.
    val useRecommended: (() -> Unit)? = recommendation?.let { r ->
        val changeVersion = r.recommendedVersionInstalled && r.recommendedVersion != null && r.recommendedVersion != version
        if (!changeVersion) null else { { pickedVersion = r.recommendedVersion } }
    }

    val successServer = createdServer
    if (successServer != null) {
        BackHandler { onDone() }
        CreationSuccessScreen(
            server = successServer,
            onDone = onDone,
            modifier = modifier,
        )
        return
    }

    fun currentPublicIpConfig(): PublicIpConfig = PublicIpConfig(
        enabled = publicIpEnabled,
        preset = publicIpPreset,
        serverAddr = publicIpPreset.serverAddr,
        serverPort = publicIpPreset.serverPort,
        authToken = publicIpPreset.authToken,
        remotePort = publicIpRemotePort,
    )

    fun draftOrNull(): ServerDraft? {
        val maxPlayers = maxPlayersText.trim().toIntOrNull() ?: return null
        val port = portText.trim().toIntOrNull() ?: return null
        return ServerDraft(
            name = name,
            software = software,
            version = version,
            worldName = worldName,
            worldSize = worldSize,
            difficulty = difficulty,
            seed = seed,
            maxPlayers = maxPlayers,
            port = port,
            linuxEnvironment = linux,
            dotnetRuntime = dotnetRuntime,
            memoryLimitMb = if (memoryAutomatic) null else memoryChosenMb?.let(MemoryAllocation::clamp),
            publicIp = currentPublicIpConfig(),
        )
    }

    fun stepIsValid(currentStep: Int): Boolean = when (currentStep) {
        0 -> ServerConfigValidator.validateName(name) == null && basicsReady
        1 -> version != null
        2 -> true
        3 -> {
            val draft = draftOrNull()
            draft != null && ServerConfigValidator.validateWorldName(draft.worldName) == null &&
                ServerConfigValidator.validateSeed(draft.seed) == null &&
                ServerConfigValidator.validateMaxPlayers(draft.maxPlayers) == null &&
                ServerConfigValidator.validatePort(draft.port) == null
        }
        else -> draftOrNull()?.let { ServerConfigValidator.validate(it).isEmpty() } == true
    }

    fun goNext() {
        if (!stepIsValid(step)) {
            showErrors = true
            return
        }
        showErrors = false
        if (step == 0) installRequirements()
        if (step < STEP_COUNT - 1) step += 1
    }

    fun goBack() {
        if (step > 0) {
            step -= 1
            showErrors = false
        }
    }

    BackHandler {
        if (step > 0) goBack() else onDone()
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        GridBackground(modifier = Modifier.matchParentSize())
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
                .navigationBarsPadding(),
        ) {
            WizardTopBar(
                step = step,
                onBack = {
                    if (step == 0) onDone() else goBack()
                },
            )
            WizardProgress(step = step)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (step) {
                    0 -> {
                        BasicInfoStep(
                            name = name,
                            worldNameLinked = worldNameLinked,
                            onNameChange = { next ->
                                name = next
                                if (worldNameLinked) {
                                    worldName = TerrariaNameGenerator.sanitizeForWorldName(next)
                                }
                                showErrors = false
                            },
                            onRandomizeName = {
                                val rolled = TerrariaNameGenerator.generate(exclude = name)
                                name = rolled
                                if (worldNameLinked) {
                                    worldName = rolled
                                }
                                showErrors = false
                            },
                            software = software,
                            onSoftwareChange = {
                                software = it
                                softwarePicked = true
                                pickedVersion = null
                                showErrors = false
                            },
                            installsLoaded = installs.loaded,
                            gate = gate,
                            onOpenInstallations = onOpenInstallations,
                            showErrors = showErrors,
                        )
                        RecommendationSection(
                            recommendation = recommendation,
                            installsLoaded = installs.loaded,
                            onUseRecommended = useRecommended,
                            onInstall = { pendingInstall = it },
                            onOpenInstallations = onOpenInstallations,
                            message = installMessage,
                        )
                    }
                    1 -> {
                        VersionStep(
                            software = software,
                            installingText = gate.software.takeIf { !it.ready && installs.loaded }?.statusText,
                            versions = installedVersions,
                            selected = version,
                            onSelect = { pickedVersion = it },
                        )
                        // Manual selection above stays; the recommendation follows it.
                        RecommendationSection(
                            recommendation = recommendation,
                            installsLoaded = installs.loaded,
                            onUseRecommended = useRecommended,
                            onInstall = { pendingInstall = it },
                            onOpenInstallations = onOpenInstallations,
                            message = installMessage,
                        )
                    }
                    2 -> MemoryStep(
                        automatic = memoryAutomatic,
                        chosenMb = memoryChosenMb,
                        onAutomaticChange = { memoryAutomatic = it },
                        onChosenChange = { memoryChosenMb = it },
                    )
                    3 -> WorldStep(
                        worldName = worldName,
                        worldNameLinked = worldNameLinked,
                        onWorldNameLinkedChange = { linked ->
                            worldNameLinked = linked
                            if (linked) {
                                val synced = TerrariaNameGenerator.sanitizeForWorldName(name)
                                if (synced.isNotBlank()) {
                                    worldName = synced
                                } else if (worldName.isNotBlank()) {
                                    name = worldName
                                }
                            }
                            showErrors = false
                        },
                        onWorldNameChange = { next ->
                            worldName = next
                            if (worldNameLinked) {
                                name = next
                            }
                            showErrors = false
                        },
                        onRandomizeWorldName = {
                            val rolled = TerrariaNameGenerator.generate(exclude = worldName)
                            worldName = rolled
                            if (worldNameLinked) {
                                name = rolled
                            }
                            showErrors = false
                        },
                        worldSize = worldSize,
                        onWorldSizeChange = { worldSize = it },
                        difficulty = difficulty,
                        onDifficultyChange = { difficulty = it },
                        seed = seed,
                        onSeedChange = {
                            seed = it
                            showErrors = false
                        },
                        maxPlayersText = maxPlayersText,
                        onMaxPlayersChange = {
                            maxPlayersText = it
                            showErrors = false
                        },
                        portText = portText,
                        onPortChange = {
                            portText = it
                            showErrors = false
                        },
                        publicIpEnabled = publicIpEnabled,
                        onPublicIpEnabledChange = { enabled ->
                            publicIpEnabled = enabled
                            if (enabled && publicIpRemotePort == null) {
                                publicIpRemotePort = PublicIpPorts.pickNonRoundPort(publicIpPreset.portRange)
                            }
                        },
                        publicIpPreset = publicIpPreset,
                        onPublicIpPresetChange = { preset ->
                            publicIpPreset = preset
                            val rp = publicIpRemotePort
                            if (rp == null || rp !in preset.portRange) {
                                publicIpRemotePort = PublicIpPorts.pickNonRoundPort(preset.portRange)
                            }
                        },
                        publicIpEndpoint = if (publicIpEnabled) currentPublicIpConfig().publicEndpoint() else null,
                        showErrors = showErrors,
                    )
                    else -> ReviewStep(
                        name = name.trim(),
                        software = software,
                        version = version,
                        linux = linux,
                        dotnetRuntime = dotnetRuntime,
                        memoryLimitMb = if (memoryAutomatic) null else memoryChosenMb?.let(MemoryAllocation::clamp),
                        worldName = worldName.trim(),
                        worldSize = worldSize,
                        difficulty = difficulty,
                        seed = seed.trim(),
                        maxPlayers = maxPlayersText.trim().toIntOrNull() ?: 0,
                        port = portText.trim().toIntOrNull() ?: 0,
                        publicIpEndpoint = if (publicIpEnabled) currentPublicIpConfig().publicEndpoint() else null,
                        onEditStep = {
                            step = it
                            showErrors = false
                        },
                    )
                }

                if (saveFailed) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = stringResource(R.string.create_failed_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                                Text(
                                    text = stringResource(R.string.create_failed_description),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (step == 0 && !basicsReady) {
                Text(
                    text = if (installs.loaded) {
                        gate.blockedReason.orEmpty()
                    } else {
                        stringResource(R.string.create_checking_installations)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, top = 10.dp),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (step > 0) {
                    OutlinedButton(
                        onClick = { goBack() },
                        enabled = !isSaving,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.back))
                    }
                }
                if (step < STEP_COUNT - 1) {
                    Button(
                        onClick = { goNext() },
                        // The first step needs the chosen server software installed (Linux and .NET 8 come from the launch dialog).
                        enabled = step != 0 || basicsReady,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.continue_label))
                    }
                } else {
                    Button(
                        onClick = {
                            val draft = draftOrNull()
                            if (!basicsReady || version == null) {
                                // An installation was removed while the wizard was open.
                                showErrors = true
                                step = 0
                                return@Button
                            }
                            if (draft == null || ServerConfigValidator.validate(draft).isNotEmpty()) {
                                showErrors = true
                                step = if (ServerConfigValidator.validateName(name) != null) 0 else 3
                                return@Button
                            }
                            isSaving = true
                            saveFailed = false
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching { repository.createServer(draft) }
                                }
                                isSaving = false
                                result.onSuccess { server ->
                                    createdServer = server
                                    onServerCreated(server)
                                }.onFailure {
                                    saveFailed = true
                                }
                            }
                        },
                        enabled = !isSaving,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.creating_profile))
                        } else {
                            Text(stringResource(R.string.create_server))
                        }
                    }
                }
            }
        }
    }

    RecommendationInstallHost(
        pending = pendingInstall,
        onDone = { pendingInstall = null },
        onResult = { message -> scope.launch { installMessage = message } },
    )
}

/**
 * Confirms and starts an install from the Recommendation card: a download through
 * InstallationManager, or distribution packages through apt inside the Linux environment (also an
 * InstallationManager job). Both ask for the notification permission exactly like Installations
 * (shared [rememberInstallStarter]); a denied permission does not stop the install, which stays
 * trackable in Profile → Installations. Readiness refreshes when the job finishes, because the
 * install state flow (and with it the recommendation) is re-read then.
 */
@Composable
private fun RecommendationInstallHost(
    pending: RequiredComponent?,
    onDone: () -> Unit,
    onResult: (String) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val starter = rememberInstallStarter()
    val component = pending ?: return
    val setId = component.dependencySet
    val distro = component.component
    if (setId != null && distro != null) {
        RecommendationPackagesDialog(
            component = component,
            onConfirm = {
                onDone()
                starter.start {
                    InstallationsController.installDependencies(context, distro, setId) { result ->
                        onResult(
                            when (result) {
                                is EnqueueResult.Enqueued -> context.getString(R.string.deps_install_started, setId.title, distro.displayName)
                                is EnqueueResult.AlreadyRunning -> "${distro.displayName} already has an install in progress"
                                is EnqueueResult.AlreadyInstalled -> "${setId.title} are already installed"
                                is EnqueueResult.NotInstallable -> result.reason
                            },
                        )
                    }
                }
            },
            onDismiss = onDone,
        )
        return
    }
    RecommendationInstallDialog(
        component = component,
        onConfirm = {
            onDone()
            val artifact = component.artifact ?: return@RecommendationInstallDialog
            // The same path as Profile → Installations: InstallationManager via the controller.
            starter.start {
                InstallationsController.install(context, artifact) { result ->
                    onResult(
                        when (result) {
                            is EnqueueResult.Enqueued -> context.getString(
                                R.string.recommendation_install_started, artifact.component.displayName, artifact.version,
                            )
                            is EnqueueResult.AlreadyRunning -> "${artifact.component.displayName} already has an install in progress"
                            is EnqueueResult.AlreadyInstalled -> "${artifact.component.displayName} ${artifact.version} is already installed"
                            is EnqueueResult.NotInstallable -> result.reason
                        },
                    )
                }
            }
        },
        onDismiss = onDone,
    )
}

@Composable
private fun WizardTopBar(
    step: Int,
    onBack: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.back),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.create_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.step_of, step + 1, STEP_COUNT),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun WizardProgress(step: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        repeat(STEP_COUNT) { index ->
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(4.dp),
                shape = RoundedCornerShape(50),
                color = if (index <= step) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                content = {},
            )
        }
    }
}

@Composable
private fun StepHeading(title: String, description: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun ValidationMessage(message: String) {
    Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
}

@Composable
internal fun issueMessage(issue: ValidationIssue): String = when (issue) {
    ValidationIssue.NAME_REQUIRED -> stringResource(R.string.error_name_required)
    ValidationIssue.NAME_TOO_LONG -> stringResource(
        R.string.error_name_too_long,
        ServerConfigValidator.MAX_NAME_LENGTH,
    )
    ValidationIssue.NAME_INVALID -> stringResource(R.string.error_name_invalid)
    ValidationIssue.WORLD_NAME_REQUIRED -> stringResource(R.string.error_world_name_required)
    ValidationIssue.WORLD_NAME_TOO_LONG -> stringResource(
        R.string.error_world_name_too_long,
        ServerConfigValidator.MAX_WORLD_NAME_LENGTH,
    )
    ValidationIssue.WORLD_NAME_INVALID -> stringResource(R.string.error_world_name_invalid)
    ValidationIssue.SEED_TOO_LONG -> stringResource(
        R.string.error_seed_too_long,
        ServerConfigValidator.MAX_SEED_LENGTH,
    )
    ValidationIssue.SEED_INVALID -> stringResource(R.string.error_seed_invalid)
    ValidationIssue.MAX_PLAYERS_OUT_OF_RANGE -> stringResource(
        R.string.error_max_players,
        ServerConfigValidator.MIN_PLAYERS,
        ServerConfigValidator.MAX_PLAYERS,
    )
    ValidationIssue.PORT_OUT_OF_RANGE -> stringResource(
        R.string.error_port,
        ServerConfigValidator.MIN_PORT,
        ServerConfigValidator.MAX_PORT,
    )
    ValidationIssue.PASSWORD_TOO_LONG -> stringResource(
        R.string.error_password_too_long,
        ServerConfigValidator.MAX_PASSWORD_LENGTH,
    )
    ValidationIssue.PASSWORD_INVALID -> stringResource(R.string.error_password_invalid)
    ValidationIssue.MOTD_TOO_LONG -> stringResource(
        R.string.error_motd_too_long,
        ServerConfigValidator.MAX_MOTD_LENGTH,
    )
    ValidationIssue.MOTD_INVALID -> stringResource(R.string.error_motd_invalid)
    ValidationIssue.FRP_SERVER_ADDR_REQUIRED -> stringResource(R.string.error_frp_addr_required)
    ValidationIssue.FRP_SERVER_ADDR_INVALID -> stringResource(R.string.error_frp_addr_invalid)
    ValidationIssue.FRP_CONTROL_PORT_OUT_OF_RANGE,
    ValidationIssue.FRP_REMOTE_PORT_OUT_OF_RANGE,
    -> stringResource(R.string.error_frp_port)
    ValidationIssue.FRP_TOKEN_INVALID -> stringResource(R.string.error_frp_token_invalid)
}

@Composable
private fun BasicInfoStep(
    name: String,
    worldNameLinked: Boolean,
    onNameChange: (String) -> Unit,
    onRandomizeName: () -> Unit,
    software: ServerSoftware,
    onSoftwareChange: (ServerSoftware) -> Unit,
    installsLoaded: Boolean,
    gate: CreateServerGate,
    onOpenInstallations: () -> Unit,
    showErrors: Boolean,
) {
    val nameIssue = ServerConfigValidator.validateName(name)
    val installs by InstallationsController.state.collectAsState()
    StepHeading(
        title = stringResource(R.string.step_basics_title),
        description = stringResource(R.string.step_basics_description),
    )
    OutlinedTextField(
        value = name,
        onValueChange = onNameChange,
        label = { Text(stringResource(R.string.field_server_name)) },
        singleLine = true,
        trailingIcon = {
            IconButton(onClick = onRandomizeName) {
                Icon(
                    imageVector = Icons.Outlined.Casino,
                    contentDescription = "Generate random Terraria name",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        },
        isError = showErrors && nameIssue != null,
        supportingText = if (showErrors && nameIssue != null) {
            { ValidationMessage(issueMessage(nameIssue)) }
        } else {
            {
                Text(
                    if (worldNameLinked) {
                        "Synced with world name · Tap dice to roll a Terraria name"
                    } else {
                        stringResource(R.string.name_length_hint, ServerConfigValidator.MAX_NAME_LENGTH)
                    },
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
    SectionTitle(stringResource(R.string.software_section))
    ServerSoftware.entries.forEach { option ->
        val selected = option == software
        // The selected option's state comes from the gate; the others are read the same way.
        val state = if (selected) {
            gate.software
        } else {
            CreateServerRequirements.state(option.component, installs.installed, installs.jobs)
        }
        val runtimeMissing = when (option) {
            ServerSoftware.TERRARIA -> {
                val monoSet = DependencySets.get(LinuxSetup.DISTRO, DependencySetId.MONO)
                val db = installs.distroPackages[LinuxSetup.DISTRO] ?: DpkgDatabase.EMPTY
                monoSet != null && DependencySets.missing(monoSet, db).isNotEmpty()
            }
            ServerSoftware.TMODLOADER -> !CreateServerRequirements.runtimeState(installs.installed, installs.jobs).ready
        }
        val runtimeHint = when {
            !installsLoaded || !runtimeMissing -> null
            option == ServerSoftware.TERRARIA -> "Mono runtime not installed"
            else -> ".NET 8 runtime not installed"
        }
        RequirementOptionCard(
            icon = option.icon(),
            title = stringResource(option.labelRes()),
            description = stringResource(option.descriptionRes()),
            selected = selected,
            state = state,
            runtimeHint = runtimeHint,
            installsLoaded = installsLoaded,
            onSelect = { onSoftwareChange(option) },
            onOpenInstallations = onOpenInstallations,
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

/**
 * A selectable server software option on the first step with its real
 * install state and, when it is not installed, a way to Profile → Installations.
 */
@Composable
private fun RequirementOptionCard(
    icon: ImageVector,
    title: String,
    description: String,
    selected: Boolean,
    state: RequirementState,
    runtimeHint: String?,
    installsLoaded: Boolean,
    onSelect: () -> Unit,
    onOpenInstallations: () -> Unit,
) {
    Surface(
        onClick = onSelect,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.CardRadius),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                if (selected) {
                    Icon(
                        imageVector = Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val statusLine = when {
                    !installsLoaded -> stringResource(R.string.create_checking_installations)
                    runtimeHint != null && state.ready -> runtimeHint
                    runtimeHint != null -> "${state.statusText} · $runtimeHint"
                    else -> state.statusText
                }
                Text(
                    text = statusLine,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = when {
                        !installsLoaded -> MaterialTheme.colorScheme.onSurfaceVariant
                        state.ready && runtimeHint == null -> MaterialTheme.colorScheme.primary
                        state.status == RequirementStatus.FAILED ||
                            state.status == RequirementStatus.NOT_AVAILABLE_ARM64 -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.weight(1f),
                )
                if (installsLoaded && (state.installable || runtimeHint != null)) {
                    TextButton(onClick = onOpenInstallations) {
                        Text(stringResource(R.string.create_open_installations))
                    }
                }
            }
        }
    }
}

@Composable
private fun VersionStep(
    software: ServerSoftware,
    /** The server files' install status while they are still being installed after Next. */
    installingText: String?,
    versions: List<String>,
    selected: String?,
    onSelect: (String) -> Unit,
) {
    val softwareName = stringResource(software.labelRes())
    StepHeading(
        title = stringResource(R.string.step_version_title),
        description = stringResource(R.string.step_version_description, softwareName),
    )
    if (versions.isEmpty() && installingText != null) {
        Text(
            text = "$softwareName: $installingText",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    if (versions.isEmpty()) {
        Text(
            text = stringResource(R.string.version_none_installed, softwareName),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
        return
    }
    versions.forEachIndexed { index, option ->
        val isSelected = option == selected
        Surface(
            onClick = { onSelect(option) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(UiTokens.CardRadius),
            color = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            border = BorderStroke(
                width = if (isSelected) 2.dp else 1.dp,
                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
            ),
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = option,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                    if (index == 0) {
                        Text(
                            text = stringResource(R.string.version_latest_installed),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

/** Memory step: the same RAM allocation control as Server settings → Performance. */
@Composable
private fun MemoryStep(
    automatic: Boolean,
    chosenMb: Int?,
    onAutomaticChange: (Boolean) -> Unit,
    onChosenChange: (Int) -> Unit,
) {
    StepHeading(
        title = stringResource(R.string.step_memory_title),
        description = stringResource(R.string.step_memory_description),
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.CardRadius),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.ram_allocation_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            RamAllocationSetting(
                automatic = automatic,
                chosenMb = chosenMb,
                enabled = true,
                onAutomaticChange = onAutomaticChange,
                onChosenChange = onChosenChange,
            )
        }
    }
}

@Composable
private fun WorldStep(
    worldName: String,
    worldNameLinked: Boolean,
    onWorldNameLinkedChange: (Boolean) -> Unit,
    onWorldNameChange: (String) -> Unit,
    onRandomizeWorldName: () -> Unit,
    worldSize: WorldSize,
    onWorldSizeChange: (WorldSize) -> Unit,
    difficulty: WorldDifficulty,
    onDifficultyChange: (WorldDifficulty) -> Unit,
    seed: String,
    onSeedChange: (String) -> Unit,
    maxPlayersText: String,
    onMaxPlayersChange: (String) -> Unit,
    portText: String,
    onPortChange: (String) -> Unit,
    publicIpEnabled: Boolean,
    onPublicIpEnabledChange: (Boolean) -> Unit,
    publicIpPreset: FrpRelayPreset,
    onPublicIpPresetChange: (FrpRelayPreset) -> Unit,
    publicIpEndpoint: String?,
    showErrors: Boolean,
) {
    val worldNameIssue = ServerConfigValidator.validateWorldName(worldName)
    val seedIssue = ServerConfigValidator.validateSeed(seed)
    val maxPlayers = maxPlayersText.trim().toIntOrNull()
    val maxPlayersIssue = if (maxPlayers == null) {
        ValidationIssue.MAX_PLAYERS_OUT_OF_RANGE
    } else {
        ServerConfigValidator.validateMaxPlayers(maxPlayers)
    }
    val port = portText.trim().toIntOrNull()
    val portIssue = if (port == null) {
        ValidationIssue.PORT_OUT_OF_RANGE
    } else {
        ServerConfigValidator.validatePort(port)
    }

    StepHeading(
        title = stringResource(R.string.step_world_title),
        description = stringResource(R.string.step_world_description),
    )
    OutlinedTextField(
        value = worldName,
        onValueChange = onWorldNameChange,
        label = { Text(stringResource(R.string.field_world_name)) },
        singleLine = true,
        trailingIcon = {
            IconButton(onClick = onRandomizeWorldName) {
                Icon(
                    imageVector = Icons.Outlined.Casino,
                    contentDescription = "Generate random Terraria world name",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        },
        isError = showErrors && worldNameIssue != null,
        supportingText = if (showErrors && worldNameIssue != null) {
            { ValidationMessage(issueMessage(worldNameIssue)) }
        } else {
            {
                Text(
                    if (worldNameLinked) {
                        "Linked to server name (edits update both)"
                    } else {
                        "Independent from server name"
                    },
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
    FilterChip(
        selected = worldNameLinked,
        onClick = { onWorldNameLinkedChange(!worldNameLinked) },
        leadingIcon = {
            Icon(
                imageVector = if (worldNameLinked) Icons.Outlined.Link else Icons.Outlined.LinkOff,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
        },
        label = {
            Text(
                if (worldNameLinked) "Synced with server name" else "Link to server name",
            )
        },
    )
    OutlinedTextField(
        value = seed,
        onValueChange = onSeedChange,
        label = { Text(stringResource(R.string.field_seed)) },
        singleLine = true,
        isError = showErrors && seedIssue != null,
        supportingText = if (showErrors && seedIssue != null) {
            { ValidationMessage(issueMessage(seedIssue)) }
        } else {
            null
        },
        modifier = Modifier.fillMaxWidth(),
    )
    Text(
        text = stringResource(R.string.world_size_label),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WorldSize.entries.forEach { size ->
            FilterChip(
                selected = size == worldSize,
                onClick = { onWorldSizeChange(size) },
                label = { Text(stringResource(size.labelRes())) },
            )
        }
    }
    Text(
        text = stringResource(R.string.difficulty_label),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WorldDifficulty.entries.chunked(2).forEach { rowItems ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowItems.forEach { option ->
                    FilterChip(
                        selected = option == difficulty,
                        onClick = { onDifficultyChange(option) },
                        label = { Text(stringResource(option.labelRes())) },
                    )
                }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = maxPlayersText,
            onValueChange = onMaxPlayersChange,
            label = { Text(stringResource(R.string.max_players_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = showErrors && maxPlayersIssue != null,
            supportingText = if (showErrors && maxPlayersIssue != null) {
                { ValidationMessage(issueMessage(maxPlayersIssue)) }
            } else {
                null
            },
            modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            value = portText,
            onValueChange = onPortChange,
            label = { Text(stringResource(R.string.port_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = showErrors && portIssue != null,
            supportingText = if (showErrors && portIssue != null) {
                { ValidationMessage(issueMessage(portIssue)) }
            } else {
                null
            },
            modifier = Modifier.weight(1f),
        )
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.Public,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.create_public_ip_toggle),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.create_public_ip_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = publicIpEnabled,
                    onCheckedChange = onPublicIpEnabledChange,
                )
            }
            if (publicIpEnabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = publicIpPreset == FrpRelayPreset.FREEFRP,
                        onClick = { onPublicIpPresetChange(FrpRelayPreset.FREEFRP) },
                        label = { Text("freefrp.com (Built-in)") },
                    )
                }
                publicIpEndpoint?.let { endpoint ->
                    Text(
                        text = stringResource(R.string.public_ip_enabled_value, endpoint),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReviewStep(
    name: String,
    software: ServerSoftware,
    version: String?,
    linux: LinuxEnvironment,
    dotnetRuntime: String?,
    memoryLimitMb: Int?,
    worldName: String,
    worldSize: WorldSize,
    difficulty: WorldDifficulty,
    seed: String,
    maxPlayers: Int,
    port: Int,
    publicIpEndpoint: String?,
    onEditStep: (Int) -> Unit,
) {
    StepHeading(
        title = stringResource(R.string.step_review_title),
        description = stringResource(R.string.step_review_description),
    )
    ReviewSection(
        title = stringResource(R.string.step_basics_title),
        onEdit = { onEditStep(0) },
    ) {
        ReviewRow(stringResource(R.string.field_server_name), name)
        ReviewRow(stringResource(R.string.review_software), stringResource(software.labelRes()))
        ReviewRow(stringResource(R.string.review_linux_environment), stringResource(linux.labelRes()))
        dotnetRuntime?.let { ReviewRow(stringResource(R.string.review_dotnet_runtime), it) }
    }
    ReviewSection(
        title = stringResource(R.string.step_version_title),
        onEdit = { onEditStep(1) },
    ) {
        ReviewRow(
            stringResource(R.string.review_version),
            version ?: stringResource(R.string.version_not_selected),
        )
    }
    ReviewSection(
        title = stringResource(R.string.step_memory_title),
        onEdit = { onEditStep(2) },
    ) {
        val context = LocalContext.current
        val phoneTotal = remember(context) { readTotalRamBytes(context) }
        ReviewRow(
            stringResource(R.string.review_memory),
            memoryLimitMb?.let(MemoryAllocation::label)
                ?: stringResource(R.string.ss_memory_auto, MemoryAllocation.label(MemoryAllocation.automaticMb(phoneTotal))),
        )
    }
    ReviewSection(
        title = stringResource(R.string.step_world_title),
        onEdit = { onEditStep(3) },
    ) {
        ReviewRow(stringResource(R.string.field_world_name), worldName)
        ReviewRow(stringResource(R.string.world_size_label), stringResource(worldSize.labelRes()))
        ReviewRow(stringResource(R.string.difficulty_label), stringResource(difficulty.labelRes()))
        ReviewRow(
            stringResource(R.string.field_seed_short),
            if (seed.isEmpty()) stringResource(R.string.review_random_seed) else seed,
        )
        ReviewRow(stringResource(R.string.max_players_label), maxPlayers.toString())
        ReviewRow(stringResource(R.string.port_label), port.toString())
        ReviewRow(
            stringResource(R.string.public_ip_details_label),
            publicIpEndpoint ?: stringResource(R.string.public_ip_disabled),
        )
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Text(
            text = stringResource(R.string.runtime_create_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(14.dp),
        )
    }
}

@Composable
private fun ReviewSection(
    title: String,
    onEdit: () -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.CardRadius),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onEdit) {
                    Text(stringResource(R.string.edit))
                }
            }
            content()
        }
    }
}

@Composable
private fun ReviewRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1.4f),
        )
    }
}

@Composable
private fun CreationSuccessScreen(
    server: ServerConfig,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        GridBackground(modifier = Modifier.matchParentSize())
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Surface(
                modifier = Modifier.size(72.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(modifier = Modifier.height(20.dp))
            Text(
                text = stringResource(R.string.success_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.success_description, server.name),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(16.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ReviewRow(
                        stringResource(R.string.review_software),
                        stringResource(server.software.labelRes()),
                    )
                    server.version?.let { ReviewRow(stringResource(R.string.review_version), it) }
                    server.linuxEnvironment?.let {
                        ReviewRow(stringResource(R.string.review_linux_environment), stringResource(it.labelRes()))
                    }
                    server.dotnetRuntime?.let { ReviewRow(stringResource(R.string.review_dotnet_runtime), it) }
                    ReviewRow(stringResource(R.string.field_world_name), server.world.worldName)
                    ReviewRow(
                        stringResource(R.string.world_size_label),
                        stringResource(server.world.worldSize.labelRes()),
                    )
                    ReviewRow(
                        stringResource(R.string.difficulty_label),
                        stringResource(server.world.difficulty.labelRes()),
                    )
                    ReviewRow(stringResource(R.string.port_label), server.world.port.toString())
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.runtime_unavailable_profile_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
            Button(
                onClick = onDone,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.back_to_home))
            }
        }
    }
}

private fun readTotalRamBytes(context: Context): Long? {
    val activityManager = context.getSystemService(ActivityManager::class.java) ?: return null
    val info = ActivityManager.MemoryInfo()
    activityManager.getMemoryInfo(info)
    return info.totalMem.takeIf { it > 0 }
}
