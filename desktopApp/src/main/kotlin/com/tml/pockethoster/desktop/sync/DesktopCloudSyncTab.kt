package com.tml.pockethoster.desktop.sync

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Logout
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.desktop.DesktopPaths
import com.tml.pockethoster.desktop.mods.DesktopModMemoryStore
import com.tml.pockethoster.desktop.mods.DesktopModRepository
import com.tml.pockethoster.desktop.mods.DesktopWorkshopBridge
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.TerrariaServerConfigText
import com.tml.pockethoster.ui.app.LocalIsWideLayout
import com.tml.pockethoster.ui.app.readableDialogContainerColor
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DesktopCloudSyncTab(
    paths: DesktopPaths,
    workshop: DesktopWorkshopBridge,
    servers: List<ServerConfig>,
    onServersChanged: () -> Unit,
) {
    val wide = LocalIsWideLayout.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val store = remember(paths) { SyncStore(paths.syncRootDir) }
    val api = remember(store) { SyncApiClient(store) }

    var session by remember { mutableStateOf(store.loadSession()) }
    var serverUrl by remember { mutableStateOf(store.getServerUrl()) }
    var groups by remember { mutableStateOf<List<SyncGroup>>(emptyList()) }
    var links by remember { mutableStateOf<List<ServerSyncLink>>(emptyList()) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var busyMessage by remember { mutableStateOf<String?>(null) }
    var feedback by remember { mutableStateOf<Pair<String, Boolean>?>(null) }

    var authRegisterMode by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    var showCreateGroup by remember { mutableStateOf(false) }
    var showJoinGroup by remember { mutableStateOf(false) }
    var linkTargetGroup by remember { mutableStateOf<SyncGroup?>(null) }

    LaunchedEffect(session?.user?.id, refreshTick) {
        links = withContext(Dispatchers.IO) { store.loadAllLinks() }
        if (session == null) {
            groups = emptyList()
            return@LaunchedEffect
        }
        busyMessage = "Loading Cloud Sync groups…"
        val res = withContext(Dispatchers.IO) { runCatching { api.listGroups() } }
        busyMessage = null
        res.onSuccess { groups = it }
            .onFailure { err -> feedback = (err.message ?: "Failed to load groups.") to true }
    }

    fun pullGroupIntoServer(group: SyncGroup, server: ServerConfig) {
        busyMessage = "Pulling world and mods from ${group.name}…"
        feedback = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val existingLink = store.getLinkForServer(server.id)
                    val tmpZip = File(paths.runDir, "sync-pull-${server.id}.zip").apply { parentFile?.mkdirs() }
                    try {
                        val dl = api.downloadWorld(group.id, tmpZip, ifNoneMatchSha256 = existingLink?.localWorldSha256)
                        if (!dl.notModified && tmpZip.isFile && tmpZip.length() > 0L) {
                            WorldSyncPacker.extractWorldBundle(
                                zipFile = tmpZip,
                                worldsDir = paths.worldsDir(server.id).apply { mkdirs() },
                                modConfigsDir = paths.modConfigsDir(server.id).apply { mkdirs() },
                            )
                        }
                        var downloadedMods = 0
                        if (server.software == ServerSoftware.TMODLOADER) {
                            val manifestResp = api.getMods(group.id)
                            val manifest = manifestResp.manifest
                            val libDir = paths.sharedModsLibraryDir.apply { mkdirs() }
                            val libMem = DesktopModMemoryStore(libDir).load()
                            val installedWids = libMem.workshopRecords.values.map { it.workshopId }.toSet()
                            val missingWids = manifest.workshopIds.filter { it.isNotBlank() && it !in installedWids }
                            if (missingWids.isNotEmpty() && workshop.isBridgeAvailable()) {
                                missingWids.forEachIndexed { i, wid ->
                                    busyMessage = "[${i + 1}/${missingWids.size}] Downloading Workshop mod #$wid…"
                                    val wdl = workshop.download(DesktopWorkshopBridge.APP_TMODLOADER, wid) { m, _ ->
                                        busyMessage = "Mod #$wid: $m"
                                    }
                                    workshop.installDownload(wdl, server.id, isPlugin = false, autoEnable = false)
                                    downloadedMods++
                                }
                            }
                            if (manifest.enabled.isNotEmpty()) {
                                val modRepo = DesktopModRepository(paths.modsDir(server.id), libDir)
                                modRepo.replaceEnabledIds(manifest.enabled)
                                modRepo.syncEnabledModsToServerDir(manifest.enabled)
                            }
                        }
                        store.saveLink(
                            ServerSyncLink(
                                serverId = server.id,
                                groupId = group.id,
                                groupName = group.name,
                                localWorldRevision = dl.revision,
                                localWorldSha256 = dl.sha256,
                                localModManifestRevision = group.modManifestRevision,
                                lastSyncedAtMillis = System.currentTimeMillis(),
                            ),
                        )
                        "Pulled rev #${dl.revision} into ${server.name}" +
                            if (downloadedMods > 0) " (+ $downloadedMods Steam mod(s))." else "."
                    } finally {
                        tmpZip.delete()
                    }
                }
            }
            busyMessage = null
            res.onSuccess { msg ->
                feedback = msg to false
                onServersChanged()
                refreshTick++
            }.onFailure { err ->
                feedback = "Pull failed: ${err.message}" to true
            }
        }
    }

    fun pushServerToGroup(group: SyncGroup, server: ServerConfig) {
        busyMessage = "Packing and uploading ${server.name} to ${group.name}…"
        feedback = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val tmpZip = File(paths.runDir, "sync-push-${server.id}.zip").apply { parentFile?.mkdirs() }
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
                                val libDir = paths.sharedModsLibraryDir
                                val modRepo = DesktopModRepository(paths.modsDir(server.id), libDir)
                                val enabledIds = modRepo.readEnabledIds()
                                val libMem = DesktopModMemoryStore(libDir).load()
                                val wids = enabledIds.mapNotNull { libMem.recordForMod(it)?.workshopId?.takeIf(String::isNotBlank) }.distinct()
                                val modResp = api.putMods(
                                    groupId = group.id,
                                    manifest = SyncModManifest(enabled = enabledIds, workshopIds = wids),
                                    software = "tmodloader",
                                    softwareVersion = server.version,
                                    leaseToken = claim.leaseToken,
                                )
                                modRev = modResp.revision
                            }
                            store.saveLink(
                                ServerSyncLink(
                                    serverId = server.id,
                                    groupId = group.id,
                                    groupName = group.name,
                                    localWorldRevision = upload.revision,
                                    localWorldSha256 = upload.sha256,
                                    localModManifestRevision = modRev,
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
            res.onSuccess { msg ->
                feedback = msg to false
                refreshTick++
            }.onFailure { err ->
                feedback = "Upload failed: ${err.message}" to true
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = if (wide) 1100.dp else 680.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.CloudSync, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Cloud Sync & Groups", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(
                            session?.let { "Signed in as ${it.user.username} · Same backend as Android" }
                                ?: "Share worlds and mod lists between your PC and Android devices",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (session != null) {
                        IconButton(onClick = { refreshTick++ }) { Icon(Icons.Outlined.Refresh, contentDescription = "Refresh") }
                        IconButton(
                            onClick = {
                                scope.launch {
                                    withContext(Dispatchers.IO) { runCatching { api.logout() } }
                                    session = null
                                    groups = emptyList()
                                    feedback = "Signed out." to false
                                }
                            },
                        ) { Icon(Icons.Outlined.Logout, contentDescription = "Sign out") }
                    }
                }
            }

            if (busyMessage != null) {
                item {
                    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(busyMessage.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }

            feedback?.let { (msg, isErr) ->
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = if (isErr) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            msg,
                            modifier = Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isErr) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }

            if (session == null) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                                    busyMessage = if (authRegisterMode) "Creating account…" else "Signing in…"
                                    feedback = null
                                    scope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            runCatching {
                                                store.setServerUrl(serverUrl)
                                                if (authRegisterMode) api.register(username.trim(), password)
                                                else api.login(username.trim(), password)
                                            }
                                        }
                                        busyMessage = null
                                        res.onSuccess { s ->
                                            session = s
                                            password = ""
                                            feedback = "Welcome, ${s.user.username}!" to false
                                            refreshTick++
                                        }.onFailure { err ->
                                            feedback = (err.message ?: "Authentication failed.") to true
                                        }
                                    }
                                },
                                enabled = username.isNotBlank() && password.length >= 4 && busyMessage == null,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(if (authRegisterMode) "Register" else "Sign In") }
                        }
                    }
                }
            } else {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { showCreateGroup = true }) {
                            Icon(Icons.Outlined.GroupAdd, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Create Group")
                        }
                        OutlinedButton(onClick = { showJoinGroup = true }) {
                            Icon(Icons.Outlined.Link, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Join by Invite Code")
                        }
                    }
                }

                if (groups.isEmpty() && busyMessage == null) {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Text(
                                "You haven't joined any sync groups yet. Create a group or paste an invite code from your friends.",
                                modifier = Modifier.padding(18.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(groups, key = { it.id }) { group ->
                        val linkedServerId = links.firstOrNull { it.groupId == group.id }?.serverId
                        val linkedServer = linkedServerId?.let { id -> servers.firstOrNull { it.id == id } }
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(group.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                        Text(
                                            "${group.software} · World rev #${group.world.revision} · Role: ${group.role}" +
                                                if (group.host.active) " · Active host: ${group.host.username ?: "online"}" else "",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(group.inviteCode))
                                            feedback = "Copied invite code: ${group.inviteCode}" to false
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    ) {
                                        Icon(Icons.Outlined.ContentCopy, null, Modifier.size(15.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(group.inviteCode, style = MaterialTheme.typography.labelMedium)
                                    }
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    OutlinedButton(onClick = { linkTargetGroup = group }) {
                                        Icon(Icons.Outlined.Link, null, Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(linkedServer?.let { "Linked: ${it.name}" } ?: "Link Local Server", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (linkedServer != null) {
                                        Button(
                                            onClick = { pullGroupIntoServer(group, linkedServer) },
                                            enabled = busyMessage == null,
                                        ) {
                                            Icon(Icons.Outlined.CloudDownload, null, Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Pull World & Mods")
                                        }
                                        OutlinedButton(
                                            onClick = { pushServerToGroup(group, linkedServer) },
                                            enabled = busyMessage == null,
                                        ) {
                                            Icon(Icons.Outlined.CloudUpload, null, Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Push World")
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
                        busyMessage = "Creating group…"
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                runCatching { api.createGroup(groupName.trim(), if (isTml) "tmodloader" else "terraria", null) }
                            }
                            busyMessage = null
                            res.onSuccess { g ->
                                feedback = "Created group '${g.name}' (Invite: ${g.inviteCode})." to false
                                refreshTick++
                            }.onFailure { feedback = (it.message ?: "Failed to create group.") to true }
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
                        busyMessage = "Joining group…"
                        scope.launch {
                            val res = withContext(Dispatchers.IO) { runCatching { api.joinGroup(code.trim()) } }
                            busyMessage = null
                            res.onSuccess { g ->
                                feedback = "Joined group '${g.name}'." to false
                                refreshTick++
                            }.onFailure { feedback = (it.message ?: "Invalid invite code.") to true }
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
            title = { Text("Link Server to ${group.name}") },
            text = {
                if (servers.isEmpty()) {
                    Text("Create a local server first, then link it here.", style = MaterialTheme.typography.bodySmall)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        servers.forEach { srv ->
                            OutlinedButton(
                                onClick = {
                                    linkTargetGroup = null
                                    store.saveLink(ServerSyncLink(serverId = srv.id, groupId = group.id, groupName = group.name))
                                    feedback = "Linked ${srv.name} to ${group.name}." to false
                                    refreshTick++
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("${srv.name} (${srv.software.name})") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { linkTargetGroup = null }) { Text("Close") } },
        )
    }
}
