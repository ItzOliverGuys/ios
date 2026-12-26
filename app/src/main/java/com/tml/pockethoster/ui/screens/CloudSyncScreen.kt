package com.tml.pockethoster.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import com.tml.pockethoster.R
import com.tml.pockethoster.ui.components.ToolHeading
import com.tml.pockethoster.ui.components.WorldBanner
import com.tml.pockethoster.ui.components.WorldCover
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.data.ImportSource
import com.tml.pockethoster.data.PrivateServerStorage
import com.tml.pockethoster.data.ServerFiles
import com.tml.pockethoster.data.ServerRepository
import com.tml.pockethoster.data.ServerRuntimePaths
import com.tml.pockethoster.data.TreeImportSource
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerConfigValidator
import com.tml.pockethoster.domain.ServerDraft
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.linux.MemoryAllocation
import com.tml.pockethoster.sync.DEFAULT_SYNC_SERVER_URL
import com.tml.pockethoster.sync.MissingModsSummary
import com.tml.pockethoster.sync.ServerSyncCoordinator
import com.tml.pockethoster.sync.ServerSyncLink
import com.tml.pockethoster.sync.SyncApiClient
import com.tml.pockethoster.sync.SyncApiException
import com.tml.pockethoster.sync.SyncExpiryWarning
import com.tml.pockethoster.sync.SyncGroup
import com.tml.pockethoster.sync.SyncSession
import com.tml.pockethoster.sync.SyncStore
import com.tml.pockethoster.ui.theme.UiSectionLabel
import com.tml.pockethoster.ui.theme.UiStatusPill
import com.tml.pockethoster.ui.theme.UiTokens
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Aternos-style **Shared Servers (Friend Access)** hub.
 * Lets friends sign in, share a local server in one tap, join a friend's shared server via invite
 * code (automatically adding it to My Servers), see who is hosting live + copy IP, and manage
 * group access.
 */
@Composable
fun CloudSyncScreen(
    servers: List<ServerConfig>,
    repository: ServerRepository,
    onServersChanged: () -> Unit,
    onSyncStateChanged: () -> Unit,
    onOpenServerSync: (ServerConfig) -> Unit,
    onStartServer: (ServerConfig) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { SyncStore(context.filesDir) }
    val coordinator = remember(context, store) { ServerSyncCoordinator(context.filesDir, store) }
    val api = coordinator.api

    var serverUrl by remember { mutableStateOf(store.getServerUrl()) }
    var showAdvancedServer by remember { mutableStateOf(false) }
    var session by remember { mutableStateOf<SyncSession?>(store.loadSession()) }
    var groups by remember { mutableStateOf<List<SyncGroup>>(emptyList()) }
    var links by remember { mutableStateOf<List<ServerSyncLink>>(store.loadAllLinks()) }

    var busy by remember { mutableStateOf(false) }
    var busyLabel by remember { mutableStateOf<String?>(null) }
    var bannerMessage by remember { mutableStateOf<String?>(null) }
    var bannerIsError by remember { mutableStateOf(false) }

    var isRegisterMode by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    var showShareDialog by remember { mutableStateOf(false) }
    var showJoinDialog by remember { mutableStateOf(false) }
    var linkExistingForGroup by remember { mutableStateOf<SyncGroup?>(null) }
    var manageFriendsGroup by remember { mutableStateOf<SyncGroup?>(null) }
    var manageFriendsDetail by remember { mutableStateOf<SyncGroup?>(null) }
    var confirmRemoveGroup by remember { mutableStateOf<SyncGroup?>(null) }

    val linkedServerIds = remember(links) { links.map { it.serverId }.toSet() }
    val unlinkedServers = remember(servers, linkedServerIds) { servers.filter { it.id !in linkedServerIds } }

    fun setBanner(msg: String?, isError: Boolean = false) {
        bannerMessage = msg
        bannerIsError = isError
    }

    // Keep the refresh in the action that requested it. Otherwise that action can re-enable
    // sign-out while an older group list is still in flight.
    suspend fun refreshAll() {
        busy = true
        busyLabel = "Refreshing shared servers…"
        try {
            links = withContext(Dispatchers.IO) { store.loadAllLinks() }
            val account = withContext(Dispatchers.IO) { store.loadSession() }
            session = account
            if (account == null) {
                groups = emptyList()
                return
            }
            runCatching { withContext(Dispatchers.IO) { api.listGroups() } }
                .onSuccess {
                    session = withContext(Dispatchers.IO) { store.loadSession() }
                    groups = if (session?.user?.id == account.user.id) it else emptyList()
                    onSyncStateChanged()
                }
                .onFailure { err ->
                    if (err is kotlinx.coroutines.CancellationException) throw err
                    session = store.loadSession()
                    if (session?.user?.id != account.user.id) groups = emptyList()
                    setBanner(err.message ?: "Could not load shared servers", isError = true)
                }
        } finally {
            busy = false
            busyLabel = null
        }
    }

    LaunchedEffect(Unit) {
        if (session != null) refreshAll()
    }

    BackHandler { onBack() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = UiTokens.MaxContentWidth)
                .fillMaxSize(),
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
                ToolHeading("Shared Servers", R.drawable.pixel_cloud, Modifier.weight(1f),
                    session?.let { "@${it.user.username}  ·  ${groups.size} shared" })
                if (session != null) {
                    IconButton(onClick = { scope.launch { refreshAll() } }, enabled = !busy) {
                        Icon(
                            Icons.Outlined.Refresh,
                            contentDescription = "Refresh",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = UiTokens.ScreenPadding, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(UiTokens.SectionGap),
            ) {
                if (session == null) item(key = "shared-cover") {
                    WorldBanner("Host together", "Share worlds and mods with friends", WorldCover.HARBOR)
                }
                val loadingMessage = busyLabel
                if (busy && loadingMessage != null) {
                    item(key = "busy-banner") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text(
                                    text = loadingMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                            }
                        }
                    }
                }

                val notice = bannerMessage
                if (notice != null) {
                    item(key = "status-banner") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = if (bannerIsError) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                            },
                        ) {
                            Text(
                                text = notice,
                                modifier = Modifier.padding(12.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (bannerIsError) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                },
                            )
                        }
                    }
                }

                val activeSession = session
                if (activeSession == null) {
                    item(key = "how-it-works") {
                        SyncCard {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    Icons.Outlined.Groups,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(24.dp),
                                )
                                Text(
                                    text = "How Friend Hosting Works",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            BulletLine("1.", "Share a server to get an 8-character invite code for your friends.")
                            Spacer(modifier = Modifier.height(4.dp))
                            BulletLine("2.", "Anyone in the group can tap Start when it's offline — the latest world & mods download automatically.")
                            Spacer(modifier = Modifier.height(4.dp))
                            BulletLine("3.", "Only one phone hosts at a time, and friends can copy the live IP right from the card.")
                        }
                    }

                    item(key = "auth-card") {
                        SyncCard {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = !isRegisterMode,
                                    onClick = { if (!busy) { isRegisterMode = false; setBanner(null) } },
                                    label = { Text("Sign In") },
                                )
                                FilterChip(
                                    selected = isRegisterMode,
                                    onClick = { if (!busy) { isRegisterMode = true; setBanner(null) } },
                                    label = { Text("Create Account") },
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedTextField(
                                value = username,
                                onValueChange = { username = it },
                                label = { Text("Username (3+ chars)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = { Text("Password (min 8 chars)") },
                                singleLine = true,
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { showPassword = !showPassword }) {
                                        Icon(
                                            imageVector = if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                            contentDescription = if (showPassword) "Hide password" else "Show password",
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Button(
                                onClick = {
                                    val register = isRegisterMode
                                    val user = username.trim()
                                    val secret = password
                                    busy = true
                                    scope.launch {
                                        busyLabel = if (register) "Creating account…" else "Signing in…"
                                        setBanner(null)
                                        runCatching {
                                            withContext(Dispatchers.IO) {
                                                if (register) api.register(user, secret) else api.login(user, secret)
                                            }
                                        }.onSuccess { signedIn ->
                                            session = signedIn
                                            password = ""
                                            showPassword = false
                                            onSyncStateChanged()
                                            refreshAll()
                                        }.onFailure { err ->
                                            setBanner(err.message ?: "Authentication failed", isError = true)
                                            busy = false
                                            busyLabel = null
                                        }
                                    }
                                },
                                enabled = !busy && username.trim().length >= 3 && password.length >= 8,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(if (isRegisterMode) "Create Free Account" else "Sign In")
                            }
                        }
                    }
                } else {
                    // Compact Account Header
                    item(key = "account-header") {
                        SyncCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = activeSession.user.username.firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "@${activeSession.user.username}",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${groups.size} shared server${if (groups.size == 1) "" else "s"}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            busyLabel = "Signing out…"
                                            withContext(Dispatchers.IO) { api.logout() }
                                            session = null
                                            groups = emptyList()
                                            setBanner(null)
                                            onSyncStateChanged()
                                            busy = false
                                            busyLabel = null
                                        }
                                    },
                                    enabled = !busy,
                                ) {
                                    Text("Sign Out")
                                }
                            }
                        }
                    }

                    // Primary Aternos-style Actions
                    item(key = "primary-actions") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = { showShareDialog = true },
                                enabled = !busy,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Share a Server", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = { showJoinDialog = true },
                                enabled = !busy,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Outlined.GroupAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Join with Code", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }

                    item(key = "groups-label") {
                        UiSectionLabel(
                            title = "Your Shared Servers",
                            trailing = "${groups.size}",
                        )
                    }

                    if (groups.isEmpty() && !busy) {
                        item(key = "empty-groups") {
                            SyncCard {
                                Text(
                                    text = "No shared servers yet",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Tap \"Share a Server\" to turn one of your servers into a friend-hosted server, or tap \"Join with Code\" to join a friend's server.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    items(groups, key = { it.id }) { group ->
                        val link = links.firstOrNull { it.groupId == group.id }
                        val localServer = link?.let { l -> servers.firstOrNull { it.id == l.serverId } }
                        SharedServerCard(
                            group = group,
                            localServer = localServer,
                            canLinkExisting = localServer == null && unlinkedServers.isNotEmpty(),
                            busy = busy,
                            onCopy = { label, value -> copyText(context, label, value) },
                            onShareInvite = { shareInviteCode(context, group.name, group.inviteCode) },
                            onStartLocal = {
                                if (localServer != null) {
                                    onBack()
                                    onStartServer(localServer)
                                }
                            },
                            onManageLocal = {
                                if (localServer != null) {
                                    onBack()
                                    onOpenServerSync(localServer)
                                }
                            },
                            onAddToMyServers = {
                                scope.launch {
                                    busy = true
                                    busyLabel = "Adding '${group.name}' to My Servers…"
                                    setBanner(null)
                                    runCatching {
                                        withContext(Dispatchers.IO) {
                                            val created = coordinator.createLinkedLocalServer(repository, group)
                                            val pullNote = if (group.world.revision > 0 || group.modManifestRevision > 0) {
                                                runCatching { coordinator.pullLatestToServer(created) }
                                                    .getOrElse { err -> "Sync warning: ${err.message ?: err.javaClass.simpleName}" }
                                            } else {
                                                "No cloud world uploaded yet — start the server to create the first world"
                                            }
                                            created to pullNote
                                        }
                                    }.onSuccess { (created, pullNote) ->
                                        onServersChanged()
                                        links = store.loadAllLinks()
                                        onSyncStateChanged()
                                        val suffix = pullNote?.let { " · $it" }.orEmpty()
                                        setBanner("Added '${created.name}' to your Servers list$suffix")
                                    }.onFailure { err ->
                                        setBanner(err.message ?: "Failed to create local server", isError = true)
                                    }
                                    busy = false
                                    busyLabel = null
                                }
                            },
                            onLinkExisting = { linkExistingForGroup = group },
                            onOpenFriends = {
                                manageFriendsGroup = group
                                manageFriendsDetail = null
                                scope.launch {
                                    runCatching { withContext(Dispatchers.IO) { api.getGroup(group.id) } }
                                        .onSuccess { manageFriendsDetail = it }
                                }
                            },
                            onKeepAlive = {
                                scope.launch {
                                    busy = true
                                    busyLabel = "Extending cloud backup…"
                                    runCatching { withContext(Dispatchers.IO) { api.keepAliveWorld(group.id) } }
                                        .onSuccess {
                                            Toast.makeText(context, "Backup timer reset for 30 days", Toast.LENGTH_SHORT).show()
                                            refreshAll()
                                        }
                                        .onFailure { setBanner(it.message ?: "Keep alive failed", isError = true) }
                                    busy = false
                                    busyLabel = null
                                }
                            },
                        )
                    }
                }

                // Collapsed Advanced Backend section at the bottom
                item(key = "advanced-backend") {
                    SyncCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showAdvancedServer = !showAdvancedServer },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Advanced: Sync Server URL",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = if (serverUrl == DEFAULT_SYNC_SERVER_URL) {
                                        "Using default free sync backend"
                                    } else {
                                        serverUrl
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(
                                imageVector = if (showAdvancedServer) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (showAdvancedServer) {
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedTextField(
                                value = serverUrl,
                                onValueChange = { serverUrl = it },
                                label = { Text("Custom Sync Server URL") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        serverUrl = store.setServerUrl(serverUrl)
                                        Toast.makeText(context, "Saved sync URL", Toast.LENGTH_SHORT).show()
                                    },
                                    enabled = !busy,
                                ) { Text("Save") }
                                TextButton(
                                    onClick = {
                                        serverUrl = store.setServerUrl(DEFAULT_SYNC_SERVER_URL)
                                        Toast.makeText(context, "Reset to default", Toast.LENGTH_SHORT).show()
                                    },
                                    enabled = !busy && serverUrl != DEFAULT_SYNC_SERVER_URL,
                                ) { Text("Reset Default") }
                            }
                        }
                    }
                }
            }
        }
    }

    // Folder import: pick an existing server folder, copy it in, and share it as-is.
    val importFolderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            busyLabel = "Importing server folder…"
            setBanner(null)
            runCatching {
                withContext(Dispatchers.IO) {
                    val source = TreeImportSource.fromTree(context.contentResolver, uri)
                    val fileNames = source.allFileNames()
                    // The kind of server comes from what the folder holds.
                    val software = when {
                        fileNames.any { it.endsWith(".tmod", ignoreCase = true) || it.equals("tModLoader.dll", ignoreCase = true) } ->
                            ServerSoftware.TMODLOADER
                        fileNames.any { it.equals("TerrariaServer.exe", ignoreCase = true) } -> ServerSoftware.TERRARIA
                        else -> ServerSoftware.TMODLOADER
                    }
                    val worldName = fileNames.firstOrNull { it.endsWith(".wld", ignoreCase = true) }
                        ?.dropLast(4)
                        ?.takeIf { ServerConfigValidator.validateWorldName(it) == null }
                    val created = repository.createServer(
                        ServerDraft(
                            name = source.name.take(ServerConfigValidator.MAX_NAME_LENGTH),
                            software = software,
                            worldName = (worldName ?: source.name).take(ServerConfigValidator.MAX_WORLD_NAME_LENGTH),
                        ),
                    )
                    try {
                        val serverFiles = ServerFiles(PrivateServerStorage.repository(context.filesDir), created.id)
                        serverFiles.ensureExists()
                        serverFiles.importItems(listOf(source), emptyList())
                        if (software.supportsMods) {
                            ServerRuntimePaths.ensureSubdirectories(context.filesDir, created.id)
                        } else {
                            ServerRuntimePaths.worldsDir(context.filesDir, created.id).mkdirs()
                            ServerRuntimePaths.logsDir(context.filesDir, created.id).mkdirs()
                        }
                    } catch (err: Exception) {
                        runCatching { repository.deleteServer(created.id) }
                        throw err
                    }
                    coordinator.shareLocalServer(created, groupName = created.name)
                }
            }.onSuccess { result ->
                onServersChanged()
                copyText(context, "Invite code", result.group.inviteCode)
                setBanner("${result.summary} · Invite code ${result.group.inviteCode} copied!")
                refreshAll()
            }.onFailure { err ->
                setBanner(err.message ?: "Could not import the folder", isError = true)
            }
            busy = false
            busyLabel = null
        }
    }

    // Dialog 1: Share a Server (1-tap Aternos-style creation + link + upload)
    if (showShareDialog) {
        var selectedServerId by remember(unlinkedServers) { mutableStateOf(unlinkedServers.firstOrNull()?.id) }
        var groupName by remember(unlinkedServers) { mutableStateOf(unlinkedServers.firstOrNull()?.name.orEmpty()) }
        var uploadWorld by remember { mutableStateOf(true) }
        var uploadMods by remember { mutableStateOf(true) }

        AlertDialog(
            onDismissRequest = { showShareDialog = false },
            title = { Text("Share a Server") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (unlinkedServers.isNotEmpty()) {
                        Text(
                            text = "Pick which server to share with friends:",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        unlinkedServers.forEach { srv ->
                            val picked = selectedServerId == srv.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        selectedServerId = srv.id
                                        if (groupName.isBlank() || unlinkedServers.any { it.name == groupName }) {
                                            groupName = srv.name
                                        }
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = picked, onClick = {
                                    selectedServerId = srv.id
                                    groupName = srv.name
                                })
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(srv.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                    Text(
                                        text = "${if (srv.software == ServerSoftware.TERRARIA) "Vanilla" else "tModLoader"} · World: ${srv.world.worldName}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { selectedServerId = null }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selectedServerId == null, onClick = { selectedServerId = null })
                            Text("Create empty shared group (link later)", style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        Text(
                            text = "All your local servers are already shared (or none created yet). This will create a new shared group you can add or link anytime.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    OutlinedTextField(
                        value = groupName,
                        onValueChange = { groupName = it },
                        label = { Text("Shared Server Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    OutlinedButton(
                        onClick = {
                            showShareDialog = false
                            importFolderLauncher.launch(null)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Choose a server folder…") }
                    Text(
                        text = "Terraria or tModLoader is detected from the folder. Everything in it is copied to the shared server, so friends don't re-download the world or mods.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    if (selectedServerId != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { uploadWorld = !uploadWorld },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = uploadWorld, onCheckedChange = { uploadWorld = it })
                            Text(
                                text = "Upload world files",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { uploadMods = !uploadMods },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = uploadMods, onCheckedChange = { uploadMods = it })
                            Text(
                                text = "Upload mods & configs (friends don't re-download them)",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val chosenServer = selectedServerId?.let { id -> servers.firstOrNull { it.id == id } }
                        val finalName = groupName.trim()
                        showShareDialog = false
                        scope.launch {
                            busy = true
                            busyLabel = if (chosenServer != null) "Sharing '${chosenServer.name}'…" else "Creating shared group…"
                            setBanner(null)
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    if (chosenServer != null) {
                                        coordinator.shareLocalServer(
                                            server = chosenServer,
                                            groupName = finalName,
                                            uploadWorld = uploadWorld,
                                            uploadMods = uploadMods,
                                        )
                                    } else {
                                        val g = api.createGroup(finalName)
                                        com.tml.pockethoster.sync.ShareServerResult(
                                            group = g,
                                            link = ServerSyncLink("", g.id, g.name),
                                            summary = "Created '${g.name}'",
                                        )
                                    }
                                }
                            }.onSuccess { result ->
                                copyText(context, "Invite code", result.group.inviteCode)
                                setBanner("${result.summary} · Invite code ${result.group.inviteCode} copied!")
                                refreshAll()
                            }.onFailure { err ->
                                setBanner(err.message ?: "Failed to share server", isError = true)
                            }
                            busy = false
                            busyLabel = null
                        }
                    },
                    enabled = groupName.trim().isNotEmpty(),
                ) { Text("Share & Copy Code") }
            },
            dismissButton = {
                TextButton(onClick = { showShareDialog = false }) { Text("Cancel") }
            },
        )
    }

    // Dialog 2: Join with Code (+ auto-create matching local server!)
    if (showJoinDialog) {
        var code by remember { mutableStateOf("") }
        var autoAddLocal by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { showJoinDialog = false },
            title = { Text("Join a Friend's Server") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Enter the 8-character invite code your friend shared.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it.uppercase(Locale.US).filter { ch -> ch.isLetterOrDigit() }.take(12) },
                        label = { Text("Invite Code") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { autoAddLocal = !autoAddLocal },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = autoAddLocal, onCheckedChange = { autoAddLocal = it })
                        Text(
                            text = "Add to My Servers list automatically",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = code.trim()
                        showJoinDialog = false
                        scope.launch {
                            busy = true
                            busyLabel = "Joining shared server…"
                            setBanner(null)
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    val joined = api.joinGroup(trimmed)
                                    var extra = ""
                                    val existingLink = store.getLinkForGroup(joined.id)
                                    val existingValid = existingLink != null && repository.loadServer(existingLink.serverId) != null
                                    if (existingLink != null && !existingValid) {
                                        store.removeLinkForServer(existingLink.serverId)
                                    }
                                    if (autoAddLocal && !existingValid) {
                                        val created = coordinator.createLinkedLocalServer(repository, joined)
                                        val pullMsg = if (joined.world.revision > 0 || joined.modManifestRevision > 0) {
                                            // World only: mods are synced when the server is actually hosted.
                                            runCatching { coordinator.pullLatestToServer(created, includeMods = false) }
                                                .getOrElse { err -> "Sync warning: ${err.message ?: err.javaClass.simpleName}" }
                                        } else {
                                            "No cloud world uploaded yet — start the server to create it."
                                        }
                                        extra = " Added '${created.name}' to your Servers list. $pullMsg"
                                    }
                                    joined to extra
                                }
                            }.onSuccess { (joined, extra) ->
                                onServersChanged()
                                setBanner("Joined '${joined.name}'!$extra")
                                refreshAll()
                            }.onFailure { err ->
                                setBanner(err.message ?: "Failed to join group", isError = true)
                            }
                            busy = false
                            busyLabel = null
                        }
                    },
                    enabled = code.trim().length >= 4,
                ) { Text("Join") }
            },
            dismissButton = {
                TextButton(onClick = { showJoinDialog = false }) { Text("Cancel") }
            },
        )
    }

    // Dialog 3: Link an existing local server to a joined group
    linkExistingForGroup?.let { group ->
        AlertDialog(
            onDismissRequest = { linkExistingForGroup = null },
            title = { Text("Link Local Server to '${group.name}'") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Pick an existing server on this phone to sync with '${group.name}':",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    unlinkedServers.forEach { srv ->
                        OutlinedButton(
                            onClick = {
                                store.saveLink(ServerSyncLink(serverId = srv.id, groupId = group.id, groupName = group.name))
                                links = store.loadAllLinks()
                                onSyncStateChanged()
                                setBanner("Linked '${srv.name}' to '${group.name}'.")
                                linkExistingForGroup = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("${srv.name} (${srv.world.worldName})")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { linkExistingForGroup = null }) { Text("Cancel") }
            },
        )
    }

    // Dialog 4: Friends & Access Manager
    manageFriendsGroup?.let { group ->
        val detail = manageFriendsDetail ?: group
        val isOwner = detail.role == "owner"
        val currentUserId = session?.user?.id
        FriendsAccessDialog(
            group = detail,
            isOwner = isOwner,
            currentUserId = currentUserId,
            busy = busy,
            onCopyInvite = { copyText(context, "Invite code", detail.inviteCode) },
            onShareInvite = { shareInviteCode(context, detail.name, detail.inviteCode) },
            onRotateInvite = {
                scope.launch {
                    busy = true
                    runCatching { withContext(Dispatchers.IO) { api.rotateInvite(detail.id) } }
                        .onSuccess { newCode ->
                            copyText(context, "New invite code", newCode)
                            manageFriendsDetail = runCatching { withContext(Dispatchers.IO) { api.getGroup(detail.id) } }.getOrNull()
                            refreshAll()
                        }
                        .onFailure { setBanner(it.message ?: "Failed to rotate invite", isError = true) }
                    busy = false
                }
            },
            onRemoveMember = { memberId, memberName ->
                scope.launch {
                    busy = true
                    runCatching { withContext(Dispatchers.IO) { api.removeMember(detail.id, memberId) } }
                        .onSuccess {
                            Toast.makeText(context, "Removed @$memberName", Toast.LENGTH_SHORT).show()
                            manageFriendsDetail = runCatching { withContext(Dispatchers.IO) { api.getGroup(detail.id) } }.getOrNull()
                            refreshAll()
                        }
                        .onFailure { setBanner(it.message ?: "Failed to remove member", isError = true) }
                    busy = false
                }
            },
            onRequestLeaveOrDelete = {
                manageFriendsGroup = null
                confirmRemoveGroup = detail
            },
            onDismiss = { manageFriendsGroup = null },
        )
    }

    // Dialog 5: Confirm Leave / Delete
    confirmRemoveGroup?.let { target ->
        val isOwner = target.role == "owner"
        AlertDialog(
            onDismissRequest = { confirmRemoveGroup = null },
            title = { Text(if (isOwner) "Delete '${target.name}'?" else "Leave '${target.name}'?") },
            text = {
                Text(
                    if (isOwner) {
                        "Deleting removes this shared group and its cloud world backups for all friends. Your local server files stay safe on your phone."
                    } else {
                        "You will lose access to this shared server. Your local copy stays on your phone."
                    },
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmRemoveGroup = null
                        scope.launch {
                            busy = true
                            busyLabel = if (isOwner) "Deleting shared group…" else "Leaving group…"
                            setBanner(null)
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    if (isOwner) api.deleteGroup(target.id) else api.leaveGroup(target.id)
                                    store.getLinkForGroup(target.id)?.let { store.removeLinkForServer(it.serverId) }
                                }
                            }.onSuccess {
                                setBanner(if (isOwner) "Deleted '${target.name}'." else "Left '${target.name}'.")
                                refreshAll()
                            }.onFailure { setBanner(it.message ?: "Action failed", isError = true) }
                            busy = false
                            busyLabel = null
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) { Text(if (isOwner) "Delete" else "Leave") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemoveGroup = null }) { Text("Cancel") }
            },
        )
    }
}

/**
 * Per-server **Friend Access & Cloud Sync** page (opened from Server Settings OR directly by
 * tapping a server's Shared badge on the Home screen).
 */
@Composable
fun ServerCloudSyncPage(
    server: ServerConfig,
    isServerRunningLocally: Boolean = false,
    syncRefreshTick: Int = 0,
    onOpenCloudSyncAccount: () -> Unit,
    onSyncStateChanged: () -> Unit = {},
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { SyncStore(context.filesDir) }
    val coordinator = remember(context, store) { ServerSyncCoordinator(context.filesDir, store) }

    var session by remember { mutableStateOf(store.loadSession()) }
    var link by remember(server.id) { mutableStateOf(store.getLinkForServer(server.id)) }
    var groups by remember { mutableStateOf<List<SyncGroup>>(emptyList()) }
    var remoteGroup by remember { mutableStateOf<SyncGroup?>(null) }
    var missingMods by remember { mutableStateOf<MissingModsSummary?>(null) }
    var hasLocalWorld by remember(server.id) { mutableStateOf(coordinator.findLocalWorldFile(server) != null) }

    var busy by remember { mutableStateOf(false) }
    var progressText by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    var showJoinDialog by remember { mutableStateOf(false) }
    var showFriendsDialog by remember { mutableStateOf(false) }
    var confirmOverwriteRev by remember { mutableStateOf<Int?>(null) }
    var confirmUnlink by remember { mutableStateOf(false) }

    fun reload() {
        session = store.loadSession()
        link = store.getLinkForServer(server.id)
        hasLocalWorld = coordinator.findLocalWorldFile(server) != null
        if (session == null) {
            groups = emptyList()
            remoteGroup = null
            missingMods = null
            return
        }
        scope.launch {
            busy = true
            runCatching {
                withContext(Dispatchers.IO) {
                    val all = coordinator.api.listGroups()
                    val currentLink = store.getLinkForServer(server.id)
                    val detail = currentLink?.let { l ->
                        runCatching { coordinator.api.getGroup(l.groupId) }.getOrNull()
                            ?: all.firstOrNull { it.id == l.groupId }
                    }
                    val missing = if (server.software.supportsMods && detail?.modManifest != null) {
                        coordinator.inspectMissingMods(server, detail.modManifest)
                    } else {
                        null
                    }
                    Triple(all, detail, missing)
                }
            }.onSuccess { (all, detail, missing) ->
                groups = all
                remoteGroup = detail
                missingMods = missing
                hasLocalWorld = coordinator.findLocalWorldFile(server) != null
            }.onFailure { err ->
                isError = true
                statusMessage = err.message ?: "Could not reach sync server"
            }
            busy = false
        }
    }

    LaunchedEffect(server.id, syncRefreshTick) { reload() }
    BackHandler { onBack() }

    Column(
        modifier = modifier
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            ToolHeading("Friend Access & Sync", R.drawable.pixel_cloud, Modifier.weight(1f), server.name)
            IconButton(onClick = { reload() }, enabled = !busy) {
                Icon(
                    Icons.Outlined.Refresh,
                    contentDescription = "Refresh",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val progress = progressText
            if (busy && progress != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = progress,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }

            val status = statusMessage
            if (status != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                ) {
                    Text(
                        text = status,
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }

            if (session == null) {
                SyncCard {
                    Text(
                        text = "Sign in to share '${server.name}'",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Create a free account so your friends can start this server when you're offline — with automatic world & mod sync.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(onClick = onOpenCloudSyncAccount, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Outlined.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Sign In / Create Account")
                    }
                }
            } else {
                val activeLink = link
                if (activeLink == null) {
                    // 1-tap Share right from this server!
                    SyncCard {
                        Text(
                            text = "Share This Server With Friends",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Creates a shared group for '${server.name}', uploads your current world & mods (if present), and gives you an invite code.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        progressText = "Sharing '${server.name}'…"
                                        statusMessage = null
                                        runCatching {
                                            withContext(Dispatchers.IO) {
                                                coordinator.shareLocalServer(server, server.name)
                                            }
                                        }.onSuccess { res ->
                                            link = res.link
                                            remoteGroup = res.group
                                            isError = false
                                            copyText(context, "Invite code", res.group.inviteCode)
                                            statusMessage = "${res.summary} · Invite code ${res.group.inviteCode} copied!"
                                            onSyncStateChanged()
                                            reload()
                                        }.onFailure { err ->
                                            isError = true
                                            statusMessage = err.message ?: "Failed to share server"
                                        }
                                        busy = false
                                        progressText = null
                                    }
                                },
                                enabled = !busy,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Share Now")
                            }
                            OutlinedButton(
                                onClick = { showJoinDialog = true },
                                enabled = !busy,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Outlined.GroupAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Join Code")
                            }
                        }
                    }

                    if (groups.isNotEmpty()) {
                        UiSectionLabel(title = "Or Link to an Existing Group")
                        groups.forEach { g ->
                            SyncCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = g.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        Text(
                                            text = if (g.world.revision > 0) {
                                                "Code ${g.inviteCode} · Cloud world v${g.world.revision}"
                                            } else {
                                                "Code ${g.inviteCode} · No world yet"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Button(
                                        onClick = {
                                            val newLink = ServerSyncLink(
                                                serverId = server.id,
                                                groupId = g.id,
                                                groupName = g.name,
                                            )
                                            store.saveLink(newLink)
                                            link = newLink
                                            remoteGroup = g
                                            isError = false
                                            statusMessage = "Linked '${server.name}' to '${g.name}'."
                                            onSyncStateChanged()
                                            reload()
                                        },
                                        enabled = !busy,
                                    ) { Text("Link") }
                                }
                            }
                        }
                    }
                } else {
                    // LINKED STATE — Aternos-style dashboard
                    val group = remoteGroup
                    val host = group?.host
                    val isHosted = host?.active == true

                    // 1. Live Status & Invite Card
                    SyncCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = group?.name ?: activeLink.groupName,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = if (group != null && group.members.isNotEmpty()) {
                                        "${group.members.size} friend${if (group.members.size == 1) "" else "s"} have access"
                                    } else {
                                        "Shared group active"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            UiStatusPill(
                                text = if (isHosted) "Hosted" else "Offline",
                                accentColor = if (isHosted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        if (host != null && host.active) {
                            Spacer(modifier = Modifier.height(10.dp))
                            LiveHostBanner(
                                username = host.username ?: "member",
                                address = host.address,
                                onCopyAddress = { addr -> copyText(context, "Server IP", addr) },
                            )
                        }

                        if (isServerRunningLocally) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                            ) {
                                Text(
                                    text = "This server is running right now — world progress syncs automatically while hosting and on stop. Stop the server to run manual sync actions.",
                                    modifier = Modifier.padding(10.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                            }
                        }

                        group?.world?.expiryWarning?.let { warn ->
                            Spacer(modifier = Modifier.height(10.dp))
                            ExpiryWarningBanner(
                                warning = warn,
                                busy = busy,
                                onKeepAlive = {
                                    scope.launch {
                                        busy = true
                                        progressText = "Resetting backup timer…"
                                        runCatching { withContext(Dispatchers.IO) { coordinator.api.keepAliveWorld(activeLink.groupId) } }
                                            .onSuccess {
                                                isError = false
                                                statusMessage = "Cloud backup timer reset for 30 days."
                                                reload()
                                            }
                                            .onFailure {
                                                isError = true
                                                statusMessage = it.message ?: "Keep alive failed"
                                            }
                                        busy = false
                                        progressText = null
                                    }
                                },
                            )
                        }

                        if (group != null) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = { copyText(context, "Invite code", group.inviteCode) },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(group.inviteCode, maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { showFriendsDialog = true },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Outlined.People, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Friends (${group.members.size.coerceAtLeast(1)})", maxLines = 1)
                                }
                            }
                        }
                    }

                    // 2. World Sync Card
                    SyncCard {
                        Text(
                            text = "World Sync",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        val remoteRev = group?.world?.revision ?: 0
                        val worldStatusLine = when {
                            remoteRev == 0 && !hasLocalWorld ->
                                "No world yet — tap Start on Home to create and auto-upload the first world."
                            remoteRev == 0 && hasLocalWorld ->
                                "Local world ready · tap Upload World so friends can download it."
                            activeLink.localWorldRevision == remoteRev && hasLocalWorld ->
                                "Up to date · Cloud v$remoteRev (${MemoryAllocation.formatBytes(group?.world?.sizeBytes ?: 0L)}${group?.world?.updatedAtMillis?.let { " · ${formatRelativeTime(it)}" }.orEmpty()})"
                            else ->
                                "Cloud has v$remoteRev (${MemoryAllocation.formatBytes(group?.world?.sizeBytes ?: 0L)}) · This phone has v${activeLink.localWorldRevision}"
                        }
                        Text(
                            text = worldStatusLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        progressText = "Downloading latest cloud world…"
                                        runCatching { withContext(Dispatchers.IO) { coordinator.pullLatestToServer(server) } }
                                            .onSuccess { summary ->
                                                isError = false
                                                statusMessage = summary
                                                onSyncStateChanged()
                                                reload()
                                            }
                                            .onFailure { err ->
                                                isError = true
                                                statusMessage = err.message ?: "Download failed"
                                            }
                                        busy = false
                                        progressText = null
                                    }
                                },
                                enabled = !busy && !isServerRunningLocally,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Download", maxLines = 1)
                            }
                            Button(
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        progressText = "Uploading local world to cloud…"
                                        runCatching { withContext(Dispatchers.IO) { coordinator.pushWorldNow(server, forceOverwrite = false) } }
                                            .onSuccess { summary ->
                                                isError = false
                                                statusMessage = summary
                                                onSyncStateChanged()
                                                reload()
                                            }
                                            .onFailure { err ->
                                                val apiErr = err as? SyncApiException
                                                if (apiErr?.statusCode == 409 && apiErr.currentRevision != null) {
                                                    confirmOverwriteRev = apiErr.currentRevision
                                                } else {
                                                    isError = true
                                                    statusMessage = err.message ?: "Upload failed"
                                                }
                                            }
                                        busy = false
                                        progressText = null
                                    }
                                },
                                enabled = !busy && !isServerRunningLocally && hasLocalWorld && (!isHosted || host?.userId == session?.user?.id),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Upload World", maxLines = 1)
                            }
                        }
                    }

                    // 3. Modpack Sync Card (tModLoader only)
                    if (server.software.supportsMods) {
                        SyncCard {
                            Text(
                                text = "Modpack Sync",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            val modSummary = missingMods
                            val modDesc = when {
                                group == null || group.modManifestRevision == 0 ->
                                    "No shared modpack yet. Enable your mods, then tap Upload Mods so friends can install them in 1 tap."
                                modSummary == null ->
                                    "Group modpack rev ${group.modManifestRevision}"
                                modSummary.hasMissing -> {
                                    val count = modSummary.missingModIds.size.coerceAtLeast(modSummary.missingWorkshopIds.size + modSummary.missingCustomMods.size)
                                    "Group uses ${modSummary.totalEnabled} mod(s) · $count missing on this phone."
                                }
                                else ->
                                    "All ${modSummary.totalEnabled} group mod(s) are installed and ready!"
                            }
                            Text(
                                text = modDesc,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (modSummary?.hasMissing == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                val installLabel = if (modSummary?.hasMissing == true) {
                                    "Install Missing"
                                } else {
                                    "Sync Mods"
                                }
                                Button(
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            progressText = "Syncing & installing group mods…"
                                            runCatching {
                                                withContext(Dispatchers.IO) {
                                                    coordinator.syncAndInstallMods(
                                                        context = context,
                                                        server = server,
                                                        groupId = activeLink.groupId,
                                                        onProgress = { msg -> progressText = msg },
                                                    )
                                                }
                                            }.onSuccess { summary ->
                                                isError = false
                                                statusMessage = summary
                                                onSyncStateChanged()
                                                reload()
                                            }.onFailure { err ->
                                                isError = true
                                                statusMessage = err.message ?: "Mod sync failed"
                                            }
                                            busy = false
                                            progressText = null
                                        }
                                    },
                                    enabled = !busy && !isServerRunningLocally && (group?.modManifestRevision ?: 0) > 0,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(installLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            progressText = "Uploading modpack to group…"
                                            runCatching { withContext(Dispatchers.IO) { coordinator.pushModManifestFromServer(server) } }
                                                .onSuccess { summary ->
                                                    isError = false
                                                    statusMessage = summary
                                                    onSyncStateChanged()
                                                    reload()
                                                }
                                                .onFailure { err ->
                                                    isError = true
                                                    statusMessage = err.message ?: "Push mods failed"
                                                }
                                            busy = false
                                            progressText = null
                                        }
                                    },
                                    enabled = !busy && !isServerRunningLocally,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Upload Mods", maxLines = 1)
                                }
                            }
                        }
                    }

                    // 4. Auto-Backup Interval Card
                    SyncCard {
                        Text(
                            text = "Auto-Backup While Hosting",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Periodically saves and uploads your world while playing. A final save also uploads automatically when you stop.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ServerSyncLink.INTERVAL_OPTIONS.forEach { mins ->
                                FilterChip(
                                    selected = activeLink.syncIntervalMinutes == mins,
                                    onClick = {
                                        val updated = activeLink.copy(syncIntervalMinutes = mins)
                                        store.saveLink(updated)
                                        link = updated
                                        onSyncStateChanged()
                                    },
                                    label = { Text(if (mins == 0) "Stop only" else "${mins}m") },
                                )
                            }
                        }
                    }

                    // 5. Unlink Server
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        TextButton(
                            onClick = { confirmUnlink = true },
                            enabled = !busy && !isServerRunningLocally,
                        ) {
                            Icon(
                                Icons.Outlined.LinkOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Unlink from '${activeLink.groupName}'", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
        }
    }

    // Join code dialog inside Server Settings
    if (showJoinDialog) {
        var code by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showJoinDialog = false },
            title = { Text("Join & Link with Code") },
            text = {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.uppercase(Locale.US).filter { ch -> ch.isLetterOrDigit() }.take(12) },
                    label = { Text("8-char Invite Code") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = code.trim()
                        showJoinDialog = false
                        scope.launch {
                            busy = true
                            progressText = "Joining group…"
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    val joined = coordinator.api.joinGroup(trimmed)
                                    val newLink = ServerSyncLink(serverId = server.id, groupId = joined.id, groupName = joined.name)
                                    store.saveLink(newLink)
                                    joined to newLink
                                }
                            }.onSuccess { (joined, newLink) ->
                                link = newLink
                                remoteGroup = joined
                                isError = false
                                statusMessage = "Joined & linked to '${joined.name}'. Tap Download to pull the latest world."
                                onSyncStateChanged()
                                reload()
                            }.onFailure { err ->
                                isError = true
                                statusMessage = err.message ?: "Failed to join group"
                            }
                            busy = false
                            progressText = null
                        }
                    },
                    enabled = code.trim().length >= 4,
                ) { Text("Join & Link") }
            },
            dismissButton = { TextButton(onClick = { showJoinDialog = false }) { Text("Cancel") } },
        )
    }

    // Friends & Access dialog inside Server Settings
    val currentGroup = remoteGroup
    if (showFriendsDialog && currentGroup != null) {
        FriendsAccessDialog(
            group = currentGroup,
            isOwner = currentGroup.role == "owner",
            currentUserId = session?.user?.id,
            busy = busy,
            onCopyInvite = { copyText(context, "Invite code", currentGroup.inviteCode) },
            onShareInvite = { shareInviteCode(context, currentGroup.name, currentGroup.inviteCode) },
            onRotateInvite = {
                scope.launch {
                    busy = true
                    runCatching { withContext(Dispatchers.IO) { coordinator.api.rotateInvite(currentGroup.id) } }
                        .onSuccess { newCode ->
                            copyText(context, "New invite code", newCode)
                            reload()
                        }
                        .onFailure {
                            isError = true
                            statusMessage = it.message ?: "Failed to generate new code"
                        }
                    busy = false
                }
            },
            onRemoveMember = { memberId, memberName ->
                scope.launch {
                    busy = true
                    runCatching { withContext(Dispatchers.IO) { coordinator.api.removeMember(currentGroup.id, memberId) } }
                        .onSuccess {
                            Toast.makeText(context, "Removed @$memberName", Toast.LENGTH_SHORT).show()
                            reload()
                        }
                        .onFailure {
                            isError = true
                            statusMessage = it.message ?: "Failed to remove member"
                        }
                    busy = false
                }
            },
            onRequestLeaveOrDelete = {
                showFriendsDialog = false
                onOpenCloudSyncAccount()
            },
            onDismiss = { showFriendsDialog = false },
        )
    }

    // Overwrite confirmation dialog when cloud has a newer world revision
    confirmOverwriteRev?.let { cloudRev ->
        AlertDialog(
            onDismissRequest = { confirmOverwriteRev = null },
            title = { Text("Overwrite Cloud World?") },
            text = {
                Text(
                    "The cloud currently has a newer world (v$cloudRev) than this phone last synced. " +
                        "If you upload now, your local world will replace v$cloudRev for everyone in the group.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmOverwriteRev = null
                        scope.launch {
                            busy = true
                            progressText = "Uploading local world…"
                            runCatching { withContext(Dispatchers.IO) { coordinator.pushWorldNow(server, forceOverwrite = true) } }
                                .onSuccess { summary ->
                                    isError = false
                                    statusMessage = summary
                                    onSyncStateChanged()
                                    reload()
                                }
                                .onFailure { err ->
                                    isError = true
                                    statusMessage = err.message ?: "Upload failed"
                                }
                            busy = false
                            progressText = null
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) { Text("Overwrite Cloud") }
            },
            dismissButton = {
                TextButton(onClick = { confirmOverwriteRev = null }) { Text("Cancel") }
            },
        )
    }

    if (confirmUnlink) {
        val groupName = link?.groupName ?: "this group"
        AlertDialog(
            onDismissRequest = { confirmUnlink = false },
            title = { Text("Unlink Server?") },
            text = {
                Text("Stops syncing '${server.name}' with '$groupName'. Your local world and the cloud backup both stay intact.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmUnlink = false
                        store.removeLinkForServer(server.id)
                        link = null
                        remoteGroup = null
                        missingMods = null
                        isError = false
                        statusMessage = "Unlinked '${server.name}' from '$groupName'."
                        onSyncStateChanged()
                    },
                ) { Text("Unlink") }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnlink = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun SharedServerCard(
    group: SyncGroup,
    localServer: ServerConfig?,
    canLinkExisting: Boolean,
    busy: Boolean,
    onCopy: (String, String) -> Unit,
    onShareInvite: () -> Unit,
    onStartLocal: () -> Unit,
    onManageLocal: () -> Unit,
    onAddToMyServers: () -> Unit,
    onLinkExisting: () -> Unit,
    onOpenFriends: () -> Unit,
    onKeepAlive: () -> Unit,
) {
    val isHosted = group.host.active
    SyncCard {
        // Header row: Server name + software + Online/Offline pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = group.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val swLabel = if (group.software.equals("terraria", ignoreCase = true)) "Vanilla" else "tModLoader"
                val worldInfo = if (group.world.revision > 0) {
                    "World v${group.world.revision} · ${MemoryAllocation.formatBytes(group.world.sizeBytes)}" +
                        (group.world.updatedAtMillis?.let { " · ${formatRelativeTime(it)}" }.orEmpty())
                } else {
                    "No world uploaded yet"
                }
                Text(
                    text = "$swLabel · $worldInfo",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            UiStatusPill(
                text = if (isHosted) "Online" else "Offline",
                accentColor = if (isHosted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // Live Host Banner (if someone is hosting right now)
        if (isHosted) {
            Spacer(modifier = Modifier.height(10.dp))
            LiveHostBanner(
                username = group.host.username ?: "member",
                address = group.host.address,
                onCopyAddress = { addr -> onCopy("Server IP", addr) },
            )
        }

        // 30-day inactivity warning if present
        group.world.expiryWarning?.let { warn ->
            Spacer(modifier = Modifier.height(10.dp))
            ExpiryWarningBanner(warning = warn, busy = busy, onKeepAlive = onKeepAlive)
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Local server actions (Aternos-style!)
        if (localServer != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = "On this phone: ${localServer.name}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!isHosted) {
                    Button(
                        onClick = onStartLocal,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Start")
                    }
                }
                OutlinedButton(
                    onClick = onManageLocal,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Outlined.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Sync & Mods")
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onAddToMyServers,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Add to My Servers", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (canLinkExisting) {
                    OutlinedButton(
                        onClick = onLinkExisting,
                        enabled = !busy,
                    ) {
                        Icon(Icons.Outlined.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Link")
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
        Spacer(modifier = Modifier.height(8.dp))

        // Footer: Invite code copy + share + Friends & Access
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                OutlinedButton(
                    onClick = { onCopy("Invite code", group.inviteCode) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(group.inviteCode, style = MaterialTheme.typography.labelMedium)
                }
                IconButton(onClick = onShareInvite, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Outlined.Share,
                        contentDescription = "Share invite code",
                        modifier = Modifier.size(17.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TextButton(onClick = onOpenFriends, enabled = !busy) {
                Icon(Icons.Outlined.People, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(5.dp))
                Text("Friends & Access")
            }
        }
    }
}

@Composable
private fun FriendsAccessDialog(
    group: SyncGroup,
    isOwner: Boolean,
    currentUserId: String?,
    busy: Boolean,
    onCopyInvite: () -> Unit,
    onShareInvite: () -> Unit,
    onRotateInvite: () -> Unit,
    onRemoveMember: (String, String) -> Unit,
    onRequestLeaveOrDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${group.name} · Friends") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Invite Code", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(group.inviteCode, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }
                        IconButton(onClick = onCopyInvite) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy")
                        }
                        IconButton(onClick = onShareInvite) {
                            Icon(Icons.Outlined.Share, contentDescription = "Share")
                        }
                    }
                }

                if (isOwner) {
                    TextButton(onClick = onRotateInvite, enabled = !busy) {
                        Text("Generate New Invite Code")
                    }
                }

                Text(
                    text = "Members (${group.members.size.coerceAtLeast(1)})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )

                if (group.members.isEmpty()) {
                    Text(
                        text = "Loading member list…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    group.members.forEach { member ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "@${member.username}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                                if (member.role == "owner") {
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                    ) {
                                        Text(
                                            text = "OWNER",
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                            if (isOwner && member.id != currentUserId) {
                                TextButton(
                                    onClick = { onRemoveMember(member.id, member.username) },
                                    enabled = !busy,
                                ) {
                                    Text("Remove", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                TextButton(
                    onClick = onRequestLeaveOrDelete,
                    enabled = !busy,
                ) {
                    Icon(
                        Icons.Outlined.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isOwner) "Delete Shared Group" else "Leave Shared Group",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        },
    )
}

@Composable
private fun LiveHostBanner(
    username: String,
    address: String?,
    onCopyAddress: (String) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Hosted by @$username",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                    text = address ?: "Starting server / LAN only",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!address.isNullOrBlank()) {
                Button(
                    onClick = { onCopyAddress(address) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Copy IP", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun ExpiryWarningBanner(
    warning: SyncExpiryWarning,
    busy: Boolean,
    onKeepAlive: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f),
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Outlined.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = warning.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onKeepAlive, enabled = !busy) {
                Text("Keep Alive", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun BulletLine(num: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = num,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SyncCard(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.CardRadius),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            content()
        }
    }
}

private fun formatRelativeTime(timestampMillis: Long): String {
    val diffSec = ((System.currentTimeMillis() - timestampMillis) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> "just now"
        diffSec < 3600L -> "${diffSec / 60L}m ago"
        diffSec < 86_400L -> "${diffSec / 3600L}h ago"
        else -> "${diffSec / 86_400L}d ago"
    }
}

private fun copyText(context: Context, label: String, value: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, value))
    Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
}

private fun shareInviteCode(context: Context, groupName: String, code: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(
            Intent.EXTRA_TEXT,
            "Join my shared Terraria server '$groupName' in tML Pocket Hoster!\nInvite code: $code",
        )
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, "Share Invite Code"))
    }.onFailure {
        copyText(context, "Invite code", code)
    }
}

/** Every file name in an import source tree, folders not included. */
private fun ImportSource.allFileNames(): List<String> =
    if (isDirectory) children().flatMap { it.allFileNames() } else listOf(name)
