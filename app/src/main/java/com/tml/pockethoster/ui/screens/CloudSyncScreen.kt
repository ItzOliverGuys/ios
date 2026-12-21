package com.tml.pockethoster.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.linux.MemoryAllocation
import com.tml.pockethoster.sync.DEFAULT_SYNC_SERVER_URL
import com.tml.pockethoster.sync.ServerSyncCoordinator
import com.tml.pockethoster.sync.ServerSyncLink
import com.tml.pockethoster.sync.SyncApiClient
import com.tml.pockethoster.sync.SyncExpiryWarning
import com.tml.pockethoster.sync.SyncGroup
import com.tml.pockethoster.sync.SyncSession
import com.tml.pockethoster.sync.SyncStore
import com.tml.pockethoster.ui.theme.UiSectionLabel
import com.tml.pockethoster.ui.theme.UiTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CloudSyncScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { SyncStore(context.filesDir) }
    val api = remember(store) { SyncApiClient(store) }

    var serverUrl by remember { mutableStateOf(store.getServerUrl()) }
    var session by remember { mutableStateOf<SyncSession?>(store.loadSession()) }
    var groups by remember { mutableStateOf<List<SyncGroup>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var isRegisterMode by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    var showCreateDialog by remember { mutableStateOf(false) }
    var showJoinDialog by remember { mutableStateOf(false) }
    var confirmRemoveGroup by remember { mutableStateOf<SyncGroup?>(null) }

    fun refreshGroups() {
        if (store.loadSession() == null) {
            groups = emptyList()
            return
        }
        scope.launch {
            busy = true
            errorMessage = null
            runCatching { withContext(Dispatchers.IO) { api.listGroups() } }
                .onSuccess {
                    groups = it
                    session = store.loadSession()
                }
                .onFailure { err ->
                    session = store.loadSession()
                    errorMessage = err.message ?: "Failed to load groups"
                }
            busy = false
        }
    }

    LaunchedEffect(Unit) {
        if (session != null) refreshGroups()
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Cloud Group Sync",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Share one world & modpack — one host at a time",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (session != null) {
                    IconButton(onClick = { refreshGroups() }, enabled = !busy) {
                        Icon(
                            Icons.Outlined.Refresh,
                            contentDescription = "Refresh groups",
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
                if (errorMessage != null) {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                        ) {
                            Text(
                                text = errorMessage!!,
                                modifier = Modifier.padding(12.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }

                item { UiSectionLabel(title = "Sync Server") }

                item {
                    SyncCard {
                        OutlinedTextField(
                            value = serverUrl,
                            onValueChange = { serverUrl = it },
                            label = { Text("Sync Server URL") },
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
                            ) {
                                Text("Save URL")
                            }
                            TextButton(
                                onClick = {
                                    serverUrl = store.setServerUrl(DEFAULT_SYNC_SERVER_URL)
                                    Toast.makeText(context, "Reset to default sync server", Toast.LENGTH_SHORT).show()
                                },
                                enabled = !busy && serverUrl != DEFAULT_SYNC_SERVER_URL,
                            ) {
                                Text("Reset Default")
                            }
                        }
                    }
                }

                item { UiSectionLabel(title = "Account") }

                item {
                    val activeSession = session
                    if (activeSession == null) {
                        SyncCard {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = !isRegisterMode,
                                    onClick = { isRegisterMode = false; errorMessage = null },
                                    label = { Text("Sign In") },
                                )
                                FilterChip(
                                    selected = isRegisterMode,
                                    onClick = { isRegisterMode = true; errorMessage = null },
                                    label = { Text("Create Account") },
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedTextField(
                                value = username,
                                onValueChange = { username = it },
                                label = { Text("Username") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = { Text("Password (min 8 chars)") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        errorMessage = null
                                        runCatching {
                                            withContext(Dispatchers.IO) {
                                                store.setServerUrl(serverUrl)
                                                if (isRegisterMode) {
                                                    api.register(username, password)
                                                } else {
                                                    api.login(username, password)
                                                }
                                            }
                                        }.onSuccess { signedIn ->
                                            session = signedIn
                                            password = ""
                                            refreshGroups()
                                        }.onFailure { err ->
                                            errorMessage = err.message ?: "Authentication failed"
                                        }
                                        busy = false
                                    }
                                },
                                enabled = !busy && username.trim().length >= 3 && password.length >= 8,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                if (busy) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Text(if (isRegisterMode) "Create Account" else "Sign In")
                                }
                            }
                        }
                    } else {
                        SyncCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "@${activeSession.user.username}",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = "Signed in · link a server in Server Settings → Cloud Sync",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            withContext(Dispatchers.IO) { api.logout() }
                                            session = null
                                            groups = emptyList()
                                            busy = false
                                        }
                                    },
                                    enabled = !busy,
                                ) {
                                    Text("Sign Out")
                                }
                            }
                        }
                    }
                }

                if (session != null) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            UiSectionLabel(title = "Your Groups (${groups.size})")
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Button(
                                    onClick = { showCreateDialog = true },
                                    enabled = !busy,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Create Group")
                                }
                                OutlinedButton(
                                    onClick = { showJoinDialog = true },
                                    enabled = !busy,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Outlined.GroupAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Join with Code")
                                }
                            }
                        }
                    }

                    if (groups.isEmpty() && !busy) {
                        item {
                            SyncCard {
                                Text(
                                    text = "No groups yet. Create a group and share its invite code with friends, or join one with a code.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    items(groups, key = { it.id }) { group ->
                        GroupCard(
                            group = group,
                            busy = busy,
                            onCopy = { label, value -> copyText(context, label, value) },
                            onKeepAlive = {
                                scope.launch {
                                    busy = true
                                    runCatching { withContext(Dispatchers.IO) { api.keepAliveWorld(group.id) } }
                                        .onSuccess {
                                            Toast.makeText(context, "World timer reset for 30 days", Toast.LENGTH_SHORT).show()
                                            refreshGroups()
                                        }
                                        .onFailure { errorMessage = it.message ?: "Keep alive failed" }
                                    busy = false
                                }
                            },
                            onRotateInvite = {
                                scope.launch {
                                    busy = true
                                    runCatching { withContext(Dispatchers.IO) { api.rotateInvite(group.id) } }
                                        .onSuccess { code ->
                                            copyText(context, "New invite code", code)
                                            refreshGroups()
                                        }
                                        .onFailure { errorMessage = it.message ?: "Failed to rotate invite" }
                                    busy = false
                                }
                            },
                            onRemove = { confirmRemoveGroup = group },
                        )
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var groupName by remember { mutableStateOf("") }
        var worldName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("Create Sync Group") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = groupName,
                        onValueChange = { groupName = it },
                        label = { Text("Group Name") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = worldName,
                        onValueChange = { worldName = it },
                        label = { Text("World Name (optional)") },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showCreateDialog = false
                        scope.launch {
                            busy = true
                            errorMessage = null
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    api.createGroup(groupName, worldName = worldName.ifBlank { null })
                                }
                            }.onSuccess { created ->
                                copyText(context, "Invite code", created.inviteCode)
                                refreshGroups()
                            }.onFailure { errorMessage = it.message ?: "Failed to create group" }
                            busy = false
                        }
                    },
                    enabled = groupName.trim().isNotEmpty(),
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            },
        )
    }

    if (showJoinDialog) {
        var code by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showJoinDialog = false },
            title = { Text("Join Sync Group") },
            text = {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.uppercase() },
                    label = { Text("8-char Invite Code") },
                    singleLine = true,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showJoinDialog = false
                        scope.launch {
                            busy = true
                            errorMessage = null
                            runCatching { withContext(Dispatchers.IO) { api.joinGroup(code) } }
                                .onSuccess { refreshGroups() }
                                .onFailure { errorMessage = it.message ?: "Failed to join group" }
                            busy = false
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

    confirmRemoveGroup?.let { target ->
        val isOwner = target.role == "owner"
        AlertDialog(
            onDismissRequest = { confirmRemoveGroup = null },
            title = { Text(if (isOwner) "Delete '${target.name}'?" else "Leave '${target.name}'?") },
            text = {
                Text(
                    if (isOwner) {
                        "Deleting removes this group and its cloud world snapshots for all members."
                    } else {
                        "You will no longer be able to host or pull snapshots for this group."
                    },
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmRemoveGroup = null
                        scope.launch {
                            busy = true
                            errorMessage = null
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    if (isOwner) api.deleteGroup(target.id) else api.leaveGroup(target.id)
                                    store.getLinkForGroup(target.id)?.let { store.removeLinkForServer(it.serverId) }
                                }
                            }.onSuccess { refreshGroups() }
                                .onFailure { errorMessage = it.message ?: "Action failed" }
                            busy = false
                        }
                    },
                ) { Text(if (isOwner) "Delete" else "Leave") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemoveGroup = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
fun ServerCloudSyncPage(
    server: ServerConfig,
    onOpenCloudSyncAccount: () -> Unit,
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
    var busy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    fun reload() {
        session = store.loadSession()
        link = store.getLinkForServer(server.id)
        if (session == null) return
        scope.launch {
            busy = true
            runCatching {
                withContext(Dispatchers.IO) {
                    val all = coordinator.api.listGroups()
                    val currentLink = store.getLinkForServer(server.id)
                    val detail = currentLink?.let { l -> all.firstOrNull { it.id == l.groupId } }
                    all to detail
                }
            }.onSuccess { (all, detail) ->
                groups = all
                remoteGroup = detail
            }.onFailure { err ->
                isError = true
                statusMessage = err.message ?: "Could not reach sync server"
            }
            busy = false
        }
    }

    LaunchedEffect(server.id) { reload() }
    BackHandler { onBack() }

    Column(
        modifier = modifier
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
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
            Text(
                text = "Cloud Group Sync",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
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
            if (statusMessage != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        text = statusMessage!!,
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }

            if (session == null) {
                SyncCard {
                    Text(
                        text = "Sign in to Cloud Group Sync first to link '${server.name}' to a shared group.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(onClick = onOpenCloudSyncAccount) {
                        Icon(Icons.Outlined.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Open Cloud Group Sync")
                    }
                }
            } else {
                val activeLink = link
                if (activeLink == null) {
                    UiSectionLabel(title = "Link to a Group")
                    if (groups.isEmpty()) {
                        SyncCard {
                            Text(
                                text = "You aren't in any sync groups yet. Create or join one in Settings → Cloud Group Sync.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(onClick = onOpenCloudSyncAccount) {
                                Text("Manage Groups")
                            }
                        }
                    } else {
                        groups.forEach { g ->
                            SyncCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(g.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            text = "Invite ${g.inviteCode} · World rev ${g.world.revision}",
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
                                            statusMessage = "Linked '${server.name}' to '${g.name}'. Starting this server will automatically claim the host lock and sync the world."
                                        },
                                        enabled = !busy,
                                    ) { Text("Link") }
                                }
                            }
                        }
                    }
                } else {
                    UiSectionLabel(title = "Linked Group")
                    SyncCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(activeLink.groupName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = "Local rev ${activeLink.localWorldRevision} · Remote rev ${remoteGroup?.world?.revision ?: "?"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(
                                onClick = {
                                    store.removeLinkForServer(server.id)
                                    link = null
                                    remoteGroup = null
                                    statusMessage = "Unlinked from '${activeLink.groupName}'."
                                    isError = false
                                },
                                enabled = !busy,
                            ) {
                                Icon(Icons.Outlined.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Unlink")
                            }
                        }

                        remoteGroup?.host?.takeIf { it.active }?.let { host ->
                            Spacer(modifier = Modifier.height(8.dp))
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "Live host: ${host.username ?: "member"}${host.address?.let { " · $it" }.orEmpty()}",
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (!host.address.isNullOrBlank()) {
                                        IconButton(
                                            onClick = { copyText(context, "Server address", host.address) },
                                            modifier = Modifier.size(28.dp),
                                        ) {
                                            Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy address", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }

                        remoteGroup?.world?.expiryWarning?.let { warn ->
                            Spacer(modifier = Modifier.height(8.dp))
                            ExpiryWarningBanner(
                                warning = warn,
                                busy = busy,
                                onKeepAlive = {
                                    scope.launch {
                                        busy = true
                                        runCatching { withContext(Dispatchers.IO) { coordinator.api.keepAliveWorld(activeLink.groupId) } }
                                            .onSuccess {
                                                isError = false
                                                statusMessage = "Cloud world expiry reset for 30 days."
                                                reload()
                                            }
                                            .onFailure {
                                                isError = true
                                                statusMessage = it.message ?: "Keep alive failed"
                                            }
                                        busy = false
                                    }
                                },
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Auto-sync world while hosting",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ServerSyncLink.INTERVAL_OPTIONS.forEach { mins ->
                                FilterChip(
                                    selected = activeLink.syncIntervalMinutes == mins,
                                    onClick = {
                                        val updated = activeLink.copy(syncIntervalMinutes = mins)
                                        store.saveLink(updated)
                                        link = updated
                                    },
                                    label = { Text(if (mins == 0) "Stop only" else "${mins}m") },
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        Spacer(modifier = Modifier.height(12.dp))

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        runCatching { withContext(Dispatchers.IO) { coordinator.pullLatestToServer(server) } }
                                            .onSuccess { summary ->
                                                isError = false
                                                statusMessage = summary
                                                reload()
                                            }
                                            .onFailure { err ->
                                                isError = true
                                                statusMessage = err.message ?: "Pull failed"
                                            }
                                        busy = false
                                    }
                                },
                                enabled = !busy,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Pull Latest")
                            }
                            if (server.software.supportsMods) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            runCatching { withContext(Dispatchers.IO) { coordinator.pushModManifestFromServer(server) } }
                                                .onSuccess { summary ->
                                                    isError = false
                                                    statusMessage = summary
                                                    reload()
                                                }
                                                .onFailure { err ->
                                                    isError = true
                                                    statusMessage = err.message ?: "Push mods failed"
                                                }
                                            busy = false
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Push Mods")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupCard(
    group: SyncGroup,
    busy: Boolean,
    onCopy: (String, String) -> Unit,
    onKeepAlive: () -> Unit,
    onRotateInvite: () -> Unit,
    onRemove: () -> Unit,
) {
    SyncCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = group.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (group.world.revision > 0) {
                        "World rev ${group.world.revision} · ${MemoryAllocation.formatBytes(group.world.sizeBytes)}"
                    } else {
                        "No cloud world uploaded yet"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
            ) {
                Text(
                    text = group.role.uppercase(),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (group.host.active) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (group.host.active) {
                        "Hosting: ${group.host.username ?: "member"}${group.host.address?.let { " · $it" }.orEmpty()}"
                    } else {
                        "Idle · any member can host"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (group.host.active) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.weight(1f),
                )
                if (group.host.active && !group.host.address.isNullOrBlank()) {
                    IconButton(
                        onClick = { onCopy("Server address", group.host.address) },
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy address", modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        group.world.expiryWarning?.let { warn ->
            Spacer(modifier = Modifier.height(8.dp))
            ExpiryWarningBanner(warning = warn, busy = busy, onKeepAlive = onKeepAlive)
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            OutlinedButton(
                onClick = { onCopy("Invite code", group.inviteCode) },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(group.inviteCode, style = MaterialTheme.typography.labelMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (group.role == "owner") {
                    TextButton(onClick = onRotateInvite, enabled = !busy) { Text("New Code") }
                }
                IconButton(onClick = onRemove, enabled = !busy) {
                    Icon(
                        Icons.Outlined.DeleteOutline,
                        contentDescription = if (group.role == "owner") "Delete group" else "Leave group",
                        tint = MaterialTheme.colorScheme.error,
                    )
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
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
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

private fun copyText(context: Context, label: String, value: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, value))
    Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
}
