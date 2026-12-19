package com.tml.pockethoster.ui.navigation

import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.data.ServerRepository
import com.tml.pockethoster.data.LegacyStorageMigration
import com.tml.pockethoster.data.PrivateServerStorage
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.provider.ServerDocumentsProvider
import com.tml.pockethoster.ui.screens.ConsoleScreen
import com.tml.pockethoster.ui.screens.CreateServerScreen
import com.tml.pockethoster.ui.screens.FilesScreen
import com.tml.pockethoster.ui.screens.HomeScreen
import com.tml.pockethoster.ui.screens.InstallationsScreen
import com.tml.pockethoster.ui.screens.ServerDetailsScreen
import com.tml.pockethoster.ui.screens.ServerSettingsScreen
import com.tml.pockethoster.ui.screens.SettingsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun MainScreen(
    modifier: Modifier = Modifier,
    /** Changes each time a notification asks to open the Installations screen. */
    openInstallationsRequest: Int = 0,
    /** The job whose notification was tapped; its details open in Installations. */
    openInstallationsJobId: String? = null,
) {
    val context = LocalContext.current.applicationContext
    val repository = remember(context) {
        // Server changes (new, renamed, deleted) also change the folders the system file
        // picker shows, so they are announced to it.
        ServerRepository(context.filesDir) { ServerDocumentsProvider.notifyAll(context) }
    }
    // Server files live in private storage; the Files tab and the document provider share them.
    val storage = remember(context) { PrivateServerStorage.repository(context.filesDir) }
    val migration = remember(context) { LegacyStorageMigration(context) }
    var migrationRevision by remember { mutableStateOf(0) }
    var servers by remember { mutableStateOf<List<ServerConfig>?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    var showCreate by rememberSaveable { mutableStateOf(false) }
    var selectedServerId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedSettingsServerId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedTab by rememberSaveable { mutableStateOf(MainTab.Home) }
    // The server whose files are open in the Files tab; null shows the server list.
    var filesServerId by rememberSaveable { mutableStateOf<String?>(null) }
    // Installations is reached from the Profile tab (or a notification), not the bottom bar.
    var showInstallations by rememberSaveable { mutableStateOf(false) }
    val stateHolder = rememberSaveableStateHolder()

    LaunchedEffect(openInstallationsRequest) {
        if (openInstallationsRequest > 0) showInstallations = true
    }

    LaunchedEffect(repository) {
        val result = withContext(Dispatchers.IO) {
            runCatching { repository.loadServers() }
        }
        result.onSuccess { servers = it }.onFailure { loadFailed = true }
    }

    // Once the profiles are loaded, move server files left in the shared folder that earlier
    // versions used (when the app can still read it) into private storage. Retry-safe and a
    // no-op when there is nothing to move.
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

    LaunchedEffect(selectedServerId, servers) {
        val id = selectedServerId
        val loaded = servers
        if (id != null && loaded != null && loaded.none { it.id == id }) {
            selectedServerId = null
        }
    }

    BackHandler(
        enabled = !showCreate &&
            selectedServerId == null &&
            selectedSettingsServerId == null &&
            selectedTab != MainTab.Home,
    ) {
        selectedTab = MainTab.Home
    }

    if (showInstallations) {
        BackHandler { showInstallations = false }
        InstallationsScreen(
            onBack = { showInstallations = false },
            modifier = modifier,
            focusJobId = openInstallationsJobId,
        )
        return
    }

    if (showCreate) {
        // Kept in the state holder so the wizard's choices survive a trip to Installations
        // (opened from its first step) and back; cleared when the wizard closes.
        stateHolder.SaveableStateProvider(CREATE_STATE_KEY) {
            CreateServerScreen(
                repository = repository,
                onServerCreated = { created ->
                    servers = listOf(created) + (servers ?: emptyList())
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
        )
        return
    }

    val selectedServer = selectedServerId?.let { id ->
        servers?.firstOrNull { it.id == id }
    }
    if (selectedServer != null) {
        ServerDetailsScreen(
            server = selectedServer,
            repository = repository,
            onServerUpdated = { updated ->
                servers = servers?.map { server ->
                    if (server.id == updated.id) updated else server
                }
            },
            onServerDeleted = { deletedId ->
                servers = servers?.filterNot { it.id == deletedId }
                selectedServerId = null
                selectedTab = MainTab.Home
            },
            onBack = { selectedServerId = null },
            modifier = modifier,
            onOpenInstallations = { showInstallations = true },
        )
        return
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            FloatingBottomNav(
                selectedTab = selectedTab,
                onSelect = { selectedTab = it },
                onCreate = { showCreate = true },
            )
        },
    ) { innerPadding ->
        stateHolder.SaveableStateProvider(selectedTab.name) {
            val screenModifier = Modifier.padding(innerPadding)
            when (selectedTab) {
                MainTab.Home -> HomeScreen(
                    servers = servers,
                    loadFailed = loadFailed,
                    onOpenServer = { selectedServerId = it.id },
                    onOpenFiles = { server ->
                        filesServerId = server.id
                        selectedTab = MainTab.Files
                    },
                    onOpenServerSettings = { selectedSettingsServerId = it.id },
                    modifier = screenModifier,
                )
                MainTab.Console -> ConsoleScreen(modifier = screenModifier)
                MainTab.Files -> FilesScreen(
                    storage = storage,
                    migration = migration,
                    servers = servers,
                    openServerId = filesServerId,
                    onOpenServer = { filesServerId = it },
                    migrationRevision = migrationRevision,
                    modifier = screenModifier,
                )
                MainTab.Settings -> SettingsScreen(
                    onOpenInstallations = { showInstallations = true },
                    modifier = screenModifier,
                )
            }
        }
    }
}

private const val CREATE_STATE_KEY = "create-server-wizard"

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
