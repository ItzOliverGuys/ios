package com.tml.pockethoster.desktop.sync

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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ExitToApp
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Logout
import androidx.compose.material.icons.outlined.PersonRemove
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.desktop.DesktopPaths
import com.tml.pockethoster.desktop.mods.DesktopWorkshopBridge
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.TerrariaServerConfigText
import com.tml.pockethoster.ui.app.LocalIsWideLayout
import com.tml.pockethoster.ui.app.PixelSectionLabel
import com.tml.pockethoster.ui.app.WorldBannerCard
import com.tml.pockethoster.ui.app.WorldCoverId
import com.tml.pockethoster.ui.app.readableDialogContainerColor
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DangerRed = Color(0xFFE5484D)

@Composable
fun DesktopCloudSyncTab(
    paths: DesktopPaths,
    workshop: DesktopWorkshopBridge,
    servers: List<ServerConfig>,
    onServersChanged: () -> Unit,
    coordinator: DesktopSyncCoordinator? = null,
) {
    val wide = LocalIsWideLayout.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    val syncCoordinator = remember(paths, workshop, coordinator) {
        coordinator ?: DesktopSyncCoordinator(paths = paths, workshop = workshop)
    }
    val store = syncCoordinator.store
    val api = syncCoordinator.api

    var session by remember { mutableStateOf(store.loadSession()) }
    var serverUrl by remember { mutableStateOf(store.getServerUrl()) }
    var groups by remember { mutableStateOf<List<SyncGroup>>(emptyList()) }
    var links by remember { mutableStateOf<List<ServerSyncLink>>(emptyList()) }
    var refreshTick by remember { mutableIntStateOf(0) }

    var busyMessage by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var authRegisterMode by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    var showCreateGroup by remember { mutableStateOf(false) }
    var showJoinGroup by remember { mutableStateOf(false) }
    var linkTargetGroup by remember { mutableStateOf<SyncGroup?>(null) }
    var membersGroup by remember { mutableStateOf<SyncGroup?>(null) }
    var confirmLeaveOrDelete by remember { mutableStateOf<Pair<SyncGroup, Boolean>?>(null) }

    LaunchedEffect(session, refreshTick) {
        links = withContext(Dispatchers.IO) { store.loadAllLinks() }
        if (session == null) {
            groups = emptyList()
            return@LaunchedEffect
        }
        busyMessage = "Loading shared server groups…"
        val res = withContext(Dispatchers.IO) { runCatching { api.listGroups() } }
        busyMessage = null
        res.onSuccess { groups = it }
            .onFailure { errorMessage = it.message ?: "Failed to load sync groups." }
    }

    fun openMembers(group: SyncGroup) {
        scope.launch {
            busyMessage = "Loading members of ${group.name}…"
            val res = withContext(Dispatchers.IO) { runCatching { api.getGroup(group.id) } }
            busyMessage = null
            res.onSuccess { membersGroup = it }
                .onFailure { errorMessage = it.message ?: "Failed to load group details." }
        }
    }

    fun pullGroupIntoServer(group: SyncGroup, server: ServerConfig) {
        scope.launch {
            busyMessage = "Downloading world & mods from ${group.name}…"
            errorMessage = null
            statusMessage = null
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val existingLink = store.getLinkForServer(server.id)
                    val tmpZip = File(paths.runDir.apply { mkdirs() }, "sync-pull-${UUID.randomUUID()}.zip")
                    try {
                        val dl = api.downloadWorld(group.id, tmpZip, ifNoneMatchSha256 = existingLink?.localWorldSha256)
                        if (!dl.notModified && tmpZip.isFile) {
                            WorldSyncPacker.extractWorldBundle(
                                zipFile = tmpZip,
                                worldsDir = paths.worldsDir(server.id).apply { mkdirs() },
                                modConfigsDir = paths.modConfigsDir(server.id).apply { mkdirs() },
                            )
                        }
                        var modRev = existingLink?.localModManifestRevision ?: 0
                        if (server.software == ServerSoftware.TMODLOADER) {
                            modRev = syncCoordinator.pullModsIntoServer(group.id, server) { m, _ ->
                                busyMessage = m
                            }
                        }
                        store.saveLink(
                            ServerSyncLink(
                                serverId = server.id,
                                groupId = group.id,
                                groupName = group.name,
                                localWorldRevision = dl.revision,
                                localWorldSha256 = dl.sha256,
                                localModManifestRevision = modRev,
                                syncIntervalMinutes = existingLink?.syncIntervalMinutes ?: ServerSyncLink.DEFAULT_SYNC_INTERVAL_MINUTES,
                                lastSyncedAtMillis = System.currentTimeMillis(),
                            ),
                        )
                        if (dl.notModified) "Already up to date with ${group.name} (rev #${dl.revision})."
                        else "Pulled rev #${dl.revision} (world + mods) from ${group.name} into ${server.name}."
                    } finally {
                        tmpZip.delete()
                    }
                }
            }
            busyMessage = null
            res.onSuccess {
                statusMessage = it
                refreshTick++
                onServersChanged()
            }.onFailure {
                errorMessage = it.message ?: "Pull failed."
            }
        }
    }

    fun pushServerToGroup(group: SyncGroup, server: ServerConfig) {
        scope.launch {
            busyMessage = "Uploading ${server.name} (world + mods) to ${group.name}…"
            errorMessage = null
            statusMessage = null
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val existingLink = store.getLinkForServer(server.id)
                    val tmpZip = File(paths.runDir.apply { mkdirs() }, "sync-push-${UUID.randomUUID()}.zip")
                    try {
                        val packed = WorldSyncPacker.packWorldBundle(
                            worldsDir = paths.worldsDir(server.id),
                            modConfigsDir = paths.modConfigsDir(server.id),
                            worldFileName = TerrariaServerConfigText.worldFileName(server),
                            outputZip = tmpZip,
                        ) ?: throw IllegalStateException("No world file found yet for ${server.name}. Start the server once to create the world.")
                        val claim = api.claimHost(group.id, address = null)
                        try {
                            val upload = api.uploadWorld(
                                groupId = group.id,
                                leaseToken = claim.leaseToken,
                                bundle = packed,
                                baseRevision = claim.worldRevision,
                                worldName = server.world.worldName,
                            )
                            var modRev = claim.modManifestRevision
                            if (server.software == ServerSoftware.TMODLOADER) {
                                modRev = syncCoordinator.pushModsFromServer(group.id, server, claim.leaseToken) { m, _ ->
                                    busyMessage = m
                                }
                            }
                            store.saveLink(
                                ServerSyncLink(
                                    serverId = server.id,
                                    groupId = group.id,
                                    groupName = group.name,
                                    localWorldRevision = upload.revision,
                                    localWorldSha256 = upload.sha256,
                                    localModManifestRevision = modRev,
                                    syncIntervalMinutes = existingLink?.syncIntervalMinutes ?: ServerSyncLink.DEFAULT_SYNC_INTERVAL_MINUTES,
                                    lastSyncedAtMillis = System.currentTimeMillis(),
                                ),
                            )
                            "Uploaded ${server.name} to ${group.name} (rev #${upload.revision})."
                        } finally {
                            runCatching { api.releaseHost(group.id, claim.leaseToken) }
                        }
                    } finally {
                        tmpZip.delete()
                    }
                }
            }
            busyMessage = null
            res.onSuccess {
                statusMessage = it
                refreshTick++
                onServersChanged()
            }.onFailure {
                errorMessage = it.message ?: "Push failed."
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = if (wide) 1040.dp else 680.dp).fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                WorldBannerCard(
                    title = "Shared Servers",
                    detail = session?.let { "Signed in as @${it.user.username} · Auto-sync enabled on Start/Stop" }
                        ?: "Sync worlds, ModConfigs, Workshop & custom .tmod files across PC and mobile",
                    cover = WorldCoverId.SKY,
                )
            }

            if (busyMessage != null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(busyMessage!!, style = MaterialTheme.typography.bodySmall)
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            if (statusMessage != null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(statusMessage!!, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
            }
            if (errorMessage != null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                    ) {
                        Text(errorMessage!!, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
            }

            if (session == null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = !authRegisterMode, onClick = { authRegisterMode = false }, label = { Text("Sign In") })
                                FilterChip(selected = authRegisterMode, onClick = { authRegisterMode = true }, label = { Text("Create Account") })
                            }
                            OutlinedTextField(
                                value = serverUrl,
                                onValueChange = { serverUrl = it },
                                label = { Text("Sync Server URL") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = username,
                                onValueChange = { username = it },
                                label = { Text("Username") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = { Text("Password") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                onClick = {
                                    scope.launch {
                                        busyMessage = if (authRegisterMode) "Creating account…" else "Signing in…"
                                        errorMessage = null
                                        val res = withContext(Dispatchers.IO) {
                                            runCatching {
                                                store.setServerUrl(serverUrl)
                                                if (authRegisterMode) api.register(username.trim(), password)
                                                else api.login(username.trim(), password)
                                            }
                                        }
                                        busyMessage = null
                                        res.onSuccess {
                                            session = it
                                            password = ""
                                            statusMessage = "Signed in as @${it.user.username}."
                                            refreshTick++
                                            onServersChanged()
                                        }.onFailure {
                                            errorMessage = it.message ?: "Authentication failed."
                                        }
                                    }
                                },
                                enabled = username.isNotBlank() && password.length >= 6 && busyMessage == null,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(if (authRegisterMode) "Register & Sign In" else "Sign In")
                            }
                        }
                    }
                }
            } else {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(onClick = { showCreateGroup = true }) {
                            Icon(Icons.Outlined.GroupAdd, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("New Group")
                        }
                        OutlinedButton(onClick = { showJoinGroup = true }) {
                            Icon(Icons.Outlined.Link, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Join via Invite Code")
                        }
                        OutlinedButton(onClick = { refreshTick++ }) {
                            Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Refresh")
                        }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    withContext(Dispatchers.IO) { runCatching { api.logout() } }
                                    session = null
                                    groups = emptyList()
                                    statusMessage = "Signed out."
                                    onServersChanged()
                                }
                            },
                        ) {
                            Icon(Icons.Outlined.Logout, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Sign Out")
                        }
                    }
                }

                item { PixelSectionLabel(title = "Your Sync Groups", trailing = groups.size.toString()) }

                if (groups.isEmpty() && busyMessage == null) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Text(
                                text = "No sync groups yet. Create a new group or join a friend's group using their invite code.",
                                modifier = Modifier.padding(16.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(groups, key = { it.id }) { group ->
                        val activeLink = links.firstOrNull { it.groupId == group.id }
                        val linkedServer = activeLink?.let { l -> servers.firstOrNull { it.id == l.serverId } }
                        val isOwner = session?.user?.id == group.ownerId || group.role.equals("owner", ignoreCase = true)

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Column(Modifier.weight(1f)) {
                                        Text(group.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                        Text(
                                            text = "${group.software.uppercase()} · World rev #${group.world.revision} · Role: ${group.role}" +
                                                if (group.host.active) " · Hosted by ${group.host.username ?: "member"}" else "",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (group.host.active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                                        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(group.inviteCode, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelMedium)
                                            IconButton(
                                                onClick = {
                                                    clipboard.setText(AnnotatedString(group.inviteCode))
                                                    statusMessage = "Copied invite code ${group.inviteCode}"
                                                },
                                                modifier = Modifier.size(26.dp),
                                            ) {
                                                Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy invite code", modifier = Modifier.size(14.dp))
                                            }
                                        }
                                    }
                                }

                                group.world.expiryWarning?.let { warn ->
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color(0xFFEAB308).copy(alpha = 0.14f),
                                        border = BorderStroke(1.dp, Color(0xFFEAB308).copy(alpha = 0.4f)),
                                    ) {
                                        Row(
                                            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(warn.message, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                            TextButton(
                                                onClick = {
                                                    scope.launch {
                                                        val res = withContext(Dispatchers.IO) { runCatching { api.keepAliveWorld(group.id) } }
                                                        res.onSuccess {
                                                            statusMessage = "Extended cloud world retention for ${group.name}."
                                                            refreshTick++
                                                        }.onFailure { errorMessage = it.message }
                                                    }
                                                },
                                            ) { Text("Keep Alive") }
                                        }
                                    }
                                }

                                if (linkedServer != null && activeLink != null) {
                                    Text(
                                        text = "Linked to local server: ${linkedServer.name} (local rev #${activeLink.localWorldRevision})",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text("Auto-upload:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        ServerSyncLink.INTERVAL_OPTIONS.forEach { mins ->
                                            FilterChip(
                                                selected = activeLink.syncIntervalMinutes == mins,
                                                onClick = {
                                                    store.saveLink(activeLink.copy(syncIntervalMinutes = mins))
                                                    refreshTick++
                                                    onServersChanged()
                                                },
                                                label = { Text(if (mins == 0) "On stop only" else "${mins}m") },
                                            )
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Button(onClick = { pullGroupIntoServer(group, linkedServer) }, enabled = busyMessage == null) {
                                            Icon(Icons.Outlined.CloudDownload, null, Modifier.size(16.dp))
                                            Spacer(Modifier.width(5.dp))
                                            Text("Pull World & Mods")
                                        }
                                        OutlinedButton(onClick = { pushServerToGroup(group, linkedServer) }, enabled = busyMessage == null) {
                                            Icon(Icons.Outlined.CloudUpload, null, Modifier.size(16.dp))
                                            Spacer(Modifier.width(5.dp))
                                            Text("Push World & Mods")
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                store.removeLinkForServer(linkedServer.id)
                                                statusMessage = "Unlinked ${linkedServer.name}."
                                                refreshTick++
                                                onServersChanged()
                                            },
                                        ) { Text("Unlink") }
                                    }
                                } else {
                                    OutlinedButton(onClick = { linkTargetGroup = group }, enabled = servers.isNotEmpty()) {
                                        Icon(Icons.Outlined.Link, null, Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(if (servers.isEmpty()) "Create a local server first" else "Link to a Local Server")
                                    }
                                }

                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                                // Group Management Actions (Members, Rotate Invite, Leave / Delete)
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedButton(onClick = { openMembers(group) }) {
                                        Icon(Icons.Outlined.Groups, null, Modifier.size(16.dp))
                                        Spacer(Modifier.width(5.dp))
                                        Text("Members")
                                    }
                                    if (isOwner) {
                                        OutlinedButton(
                                            onClick = {
                                                scope.launch {
                                                    busyMessage = "Rotating invite code…"
                                                    val res = withContext(Dispatchers.IO) { runCatching { api.rotateInvite(group.id) } }
                                                    busyMessage = null
                                                    res.onSuccess { code ->
                                                        statusMessage = "New invite code for ${group.name}: $code"
                                                        refreshTick++
                                                    }.onFailure { errorMessage = it.message }
                                                }
                                            },
                                        ) {
                                            Icon(Icons.Outlined.VpnKey, null, Modifier.size(16.dp))
                                            Spacer(Modifier.width(5.dp))
                                            Text("Rotate Invite")
                                        }
                                        OutlinedButton(
                                            onClick = { confirmLeaveOrDelete = group to true },
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = DangerRed),
                                        ) {
                                            Icon(Icons.Outlined.Delete, null, Modifier.size(16.dp))
                                            Spacer(Modifier.width(5.dp))
                                            Text("Delete Group")
                                        }
                                    } else {
                                        OutlinedButton(
                                            onClick = { confirmLeaveOrDelete = group to false },
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = DangerRed),
                                        ) {
                                            Icon(Icons.Outlined.ExitToApp, null, Modifier.size(16.dp))
                                            Spacer(Modifier.width(5.dp))
                                            Text("Leave Group")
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

    if (showCreateGroup) {
        var groupName by remember { mutableStateOf("") }
        var isTml by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { showCreateGroup = false },
            containerColor = readableDialogContainerColor(),
            title = { Text("Create Sync Group") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = groupName, onValueChange = { groupName = it }, label = { Text("Group Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = isTml, onClick = { isTml = true }, label = { Text("tModLoader") })
                        FilterChip(selected = !isTml, onClick = { isTml = false }, label = { Text("Terraria") })
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showCreateGroup = false
                        scope.launch {
                            busyMessage = "Creating group…"
                            val res = withContext(Dispatchers.IO) {
                                runCatching { api.createGroup(groupName.trim(), if (isTml) "tmodloader" else "terraria", null) }
                            }
                            busyMessage = null
                            res.onSuccess {
                                statusMessage = "Created group '${it.name}' (invite: ${it.inviteCode})."
                                refreshTick++
                            }.onFailure { errorMessage = it.message }
                        }
                    },
                    enabled = groupName.isNotBlank(),
                ) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showCreateGroup = false }) { Text("Cancel") } },
        )
    }

    if (showJoinGroup) {
        var code by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showJoinGroup = false },
            containerColor = readableDialogContainerColor(),
            title = { Text("Join Sync Group") },
            text = {
                OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text("Invite Code") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {
                Button(
                    onClick = {
                        showJoinGroup = false
                        scope.launch {
                            busyMessage = "Joining group…"
                            val res = withContext(Dispatchers.IO) { runCatching { api.joinGroup(code.trim()) } }
                            busyMessage = null
                            res.onSuccess {
                                statusMessage = "Joined '${it.name}'!"
                                refreshTick++
                            }.onFailure { errorMessage = it.message }
                        }
                    },
                    enabled = code.isNotBlank(),
                ) { Text("Join") }
            },
            dismissButton = { TextButton(onClick = { showJoinGroup = false }) { Text("Cancel") } },
        )
    }

    linkTargetGroup?.let { group ->
        AlertDialog(
            onDismissRequest = { linkTargetGroup = null },
            containerColor = readableDialogContainerColor(),
            title = { Text("Link '${group.name}' to a Server") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    servers.forEach { srv ->
                        Surface(
                            onClick = {
                                store.saveLink(ServerSyncLink(serverId = srv.id, groupId = group.id, groupName = group.name))
                                linkTargetGroup = null
                                statusMessage = "Linked ${srv.name} to ${group.name}."
                                refreshTick++
                                onServersChanged()
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                Text(srv.name, fontWeight = FontWeight.SemiBold)
                                Text(srv.software.name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { linkTargetGroup = null }) { Text("Close") } },
        )
    }

    membersGroup?.let { grp ->
        val isOwner = session?.user?.id == grp.ownerId || grp.role.equals("owner", ignoreCase = true)
        AlertDialog(
            onDismissRequest = { membersGroup = null },
            containerColor = readableDialogContainerColor(),
            title = { Text("Members · ${grp.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (grp.members.isEmpty()) {
                        Text("No member details returned.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        grp.members.forEach { member ->
                            val canRemove = isOwner && member.id != session?.user?.id
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("@${member.username}", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(member.role, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (canRemove) {
                                    IconButton(
                                        onClick = {
                                            scope.launch {
                                                val res = withContext(Dispatchers.IO) { runCatching { api.removeMember(grp.id, member.id) } }
                                                res.onSuccess {
                                                    statusMessage = "Removed @${member.username}."
                                                    openMembers(grp)
                                                }.onFailure { errorMessage = it.message }
                                            }
                                        },
                                    ) {
                                        Icon(Icons.Outlined.PersonRemove, contentDescription = "Remove member", tint = DangerRed)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { membersGroup = null }) { Text("Close") } },
        )
    }

    confirmLeaveOrDelete?.let { (grp, isDelete) ->
        AlertDialog(
            onDismissRequest = { confirmLeaveOrDelete = null },
            containerColor = readableDialogContainerColor(),
            title = { Text(if (isDelete) "Delete '${grp.name}'?" else "Leave '${grp.name}'?") },
            text = {
                Text(
                    if (isDelete) "This permanently deletes the cloud group and its stored world/mods for all members. Local worlds on your PC are kept."
                    else "You will lose access to this shared group until invited again. Local worlds on your PC are kept.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmLeaveOrDelete = null
                        scope.launch {
                            busyMessage = if (isDelete) "Deleting group…" else "Leaving group…"
                            val res = withContext(Dispatchers.IO) {
                                runCatching {
                                    if (isDelete) api.deleteGroup(grp.id) else api.leaveGroup(grp.id)
                                    store.getLinkForGroup(grp.id)?.let { store.removeLinkForServer(it.serverId) }
                                }
                            }
                            busyMessage = null
                            res.onSuccess {
                                statusMessage = if (isDelete) "Deleted ${grp.name}." else "Left ${grp.name}."
                                refreshTick++
                                onServersChanged()
                            }.onFailure { errorMessage = it.message }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed, contentColor = Color.White),
                ) { Text(if (isDelete) "Delete" else "Leave") }
            },
            dismissButton = { TextButton(onClick = { confirmLeaveOrDelete = null }) { Text("Cancel") } },
        )
    }
}
