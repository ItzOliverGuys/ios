package com.tml.pockethoster.sync

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SyncClientAndPackerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun syncStorePersistsConfigSessionAndLinksOutsideServersDir() {
        val filesDir = tmp.newFolder("files")
        val store = SyncStore(filesDir)

        assertEquals(DEFAULT_SYNC_SERVER_URL, store.getServerUrl())
        assertEquals("https://sync.example.com", store.setServerUrl("sync.example.com/"))
        assertEquals("https://sync.example.com", store.getServerUrl())

        val session = SyncSession(
            user = SyncUser("u1", "Gurt"),
            accessToken = "acc-1",
            refreshToken = "ref-1",
            updatedAtMillis = 1234L,
        )
        store.saveSession(session)
        assertEquals(session, store.loadSession())

        val link = ServerSyncLink(
            serverId = "srv-1",
            groupId = "grp-1",
            groupName = "Calamity Boys",
            localWorldRevision = 3,
            localWorldSha256 = "abc",
            syncIntervalMinutes = 5,
        )
        store.saveLink(link)
        assertEquals(link, store.getLinkForServer("srv-1"))
        assertEquals(link, store.getLinkForGroup("grp-1"))

        assertFalse(File(filesDir, "servers").exists())
        assertTrue(File(File(filesDir, "sync"), "session.json").isFile)

        store.removeLinkForServer("srv-1")
        assertNull(store.getLinkForServer("srv-1"))
        store.clearSession()
        assertNull(store.loadSession())
    }

    @Test
    fun worldSyncPackerRoundTripsDeterministicallyAndBlocksZipSlip() {
        val worldsDir = tmp.newFolder("worlds")
        val configsDir = tmp.newFolder("configs")
        File(worldsDir, "MyWorld.wld").writeText("wld-bytes")
        File(worldsDir, "MyWorld.twld").writeText("twld-bytes")
        File(configsDir, "Calamity.json").writeText("{\"bosses\":true}")

        // Fallback resolves imported worlds whose filename differs from configured worldName
        assertEquals("MyWorld.wld", WorldSyncPacker.resolveWorldFile(worldsDir, "DifferentConfiguredName")?.name)

        val zip1 = File(tmp.root, "bundle1.zip")
        val zip2 = File(tmp.root, "bundle2.zip")
        val packed1 = WorldSyncPacker.packWorldBundle(worldsDir, configsDir, "MyWorld", zip1)!!
        val packed2 = WorldSyncPacker.packWorldBundle(worldsDir, configsDir, "MyWorld", zip2)!!

        assertEquals(packed1.sha256, packed2.sha256)
        assertEquals(3, packed1.entryCount)

        val destWorlds = tmp.newFolder("destWorlds")
        val destConfigs = tmp.newFolder("destConfigs")
        val extracted = WorldSyncPacker.extractWorldBundle(
            zipFile = zip1,
            worldsDir = destWorlds,
            modConfigsDir = destConfigs,
            targetWorldFileName = "RenamedLocalWorld",
        )
        assertEquals(3, extracted.size)
        assertEquals("wld-bytes", File(destWorlds, "RenamedLocalWorld.wld").readText())
        assertEquals("twld-bytes", File(destWorlds, "RenamedLocalWorld.twld").readText())
        assertEquals("{\"bosses\":true}", File(destConfigs, "Calamity.json").readText())

        val maliciousZip = File(tmp.root, "evil.zip")
        ZipOutputStream(FileOutputStream(maliciousZip)).use { zos ->
            zos.putNextEntry(ZipEntry("Worlds/../../escape.wld"))
            zos.write("bad".toByteArray())
            zos.closeEntry()
        }
        try {
            WorldSyncPacker.extractWorldBundle(maliciousZip, destWorlds, destConfigs)
            fail("Expected IOException for zip-slip entry")
        } catch (_: IOException) {
            // Expected
        }
    }

    @Test
    fun apiClientHandlesAuthRefreshLeaseConflictWorldUpload304AndExpiryWarning() {
        var uploadedBytes: ByteArray? = null
        var uploadedSha: String? = null
        var refreshed = false

        val server = MiniHttpServer { req ->
            when {
                req.path == "/auth/login" && req.method == "POST" -> jsonResponse(
                    200,
                    JSONObject()
                        .put("user", JSONObject().put("id", "u1").put("username", "Alice"))
                        .put("accessToken", "expired-token")
                        .put("refreshToken", "ref-1"),
                )
                req.path == "/auth/refresh" && req.method == "POST" -> {
                    refreshed = true
                    jsonResponse(
                        200,
                        JSONObject()
                            .put("user", JSONObject().put("id", "u1").put("username", "Alice"))
                            .put("accessToken", "fresh-token")
                            .put("refreshToken", "ref-2"),
                    )
                }
                req.headers["authorization"] != "Bearer fresh-token" -> jsonResponse(
                    401,
                    JSONObject().put("error", "Expired"),
                )
                req.path == "/groups" && req.method == "GET" -> {
                    val group = JSONObject()
                        .put("id", "g1")
                        .put("name", "TMLP Squad")
                        .put("role", "owner")
                        .put("ownerId", "u1")
                        .put("inviteCode", "ABCD2345")
                        .put("software", "tmodloader")
                        .put("softwareVersion", JSONObject.NULL)
                        .put("modManifestRevision", 1)
                        .put("createdAt", 1000L)
                        .put("host", JSONObject().put("active", true).put("userId", "u2").put("username", "Bob").put("address", JSONObject.NULL))
                        .put(
                            "world",
                            JSONObject()
                                .put("name", JSONObject.NULL)
                                .put("revision", 2)
                                .put("sha256", uploadedSha ?: JSONObject.NULL)
                                .put("sizeBytes", uploadedBytes?.size ?: 0)
                                .put("updatedBy", JSONObject.NULL)
                                .put("expiresAt", 999999L)
                                .put(
                                    "expiryWarning",
                                    JSONObject()
                                        .put("expiresAt", 999999L)
                                        .put("daysRemaining", 4)
                                        .put("message", "World cloud backup will expire in 4 day(s)."),
                                ),
                        )
                    jsonResponse(200, JSONObject().put("groups", JSONArray().put(group)))
                }
                req.path == "/groups/g1/host/claim" && req.method == "POST" -> jsonResponse(
                    409,
                    JSONObject()
                        .put("error", "Already hosted")
                        .put(
                            "host",
                            JSONObject()
                                .put("active", true)
                                .put("userId", "u2")
                                .put("username", "Bob")
                                .put("address", "frp.tmlp.net:27777"),
                        ),
                )
                req.path == "/groups/g1/world" && req.method == "PUT" -> {
                    uploadedBytes = req.body
                    uploadedSha = req.headers["x-world-sha256"]
                    jsonResponse(
                        201,
                        JSONObject()
                            .put("unchanged", false)
                            .put("revision", 1)
                            .put("sha256", uploadedSha)
                            .put("sizeBytes", uploadedBytes!!.size),
                    )
                }
                req.path == "/groups/g1/world" && req.method == "GET" -> {
                    val inm = req.headers["if-none-match"]?.trim('"')
                    if (inm != null && inm == uploadedSha) {
                        MiniResponse(
                            status = 304,
                            headers = mapOf("X-World-Revision" to "1", "X-World-Sha256" to uploadedSha!!),
                            body = ByteArray(0),
                        )
                    } else {
                        MiniResponse(
                            status = 200,
                            headers = mapOf(
                                "Content-Type" to "application/zip",
                                "X-World-Revision" to "1",
                                "X-World-Sha256" to uploadedSha!!,
                            ),
                            body = uploadedBytes!!,
                        )
                    }
                }
                else -> jsonResponse(404, JSONObject().put("error", "Not found"))
            }
        }

        server.use {
            val store = SyncStore(tmp.newFolder("client-files"))
            store.setServerUrl("http://127.0.0.1:${server.port}")
            val api = SyncApiClient(store)

            val session = api.login("Alice", "password123")
            assertEquals("Alice", session.user.username)

            // First call gets 401 -> auto-refreshes -> succeeds
            val groups = api.listGroups()
            assertTrue(refreshed)
            assertEquals("ref-2", store.loadSession()?.refreshToken)
            assertEquals(1, groups.size)
            assertNull(groups[0].softwareVersion)
            assertNull(groups[0].world.name)
            assertNull(groups[0].world.sha256)
            assertNull(groups[0].world.updatedBy)
            assertNull(groups[0].host.address)
            assertNotNull(groups[0].world.expiryWarning)
            assertEquals(4, groups[0].world.expiryWarning?.daysRemaining)

            // 409 lease conflict surfaces active host details
            try {
                api.claimHost("g1")
                fail("Expected 409 SyncApiException")
            } catch (err: SyncApiException) {
                assertEquals(409, err.statusCode)
                assertEquals("Bob", err.conflictHost?.username)
                assertEquals("frp.tmlp.net:27777", err.conflictHost?.address)
            }

            // World upload + download + 304 cache hit
            val worldsDir = tmp.newFolder("u-worlds")
            File(worldsDir, "Test.wld").writeText("hello-terraria")
            val packed = WorldSyncPacker.packWorldBundle(worldsDir, null, "Test", File(tmp.root, "up.zip"))!!
            val up = api.uploadWorld("g1", "lease-1", packed, baseRevision = 0, worldName = "Test")
            assertEquals(1, up.revision)
            assertEquals(packed.sha256, up.sha256)

            val dlFile = File(tmp.root, "dl.zip")
            val dl = api.downloadWorld("g1", dlFile)
            assertFalse(dl.notModified)
            assertEquals(packed.sha256, WorldSyncPacker.sha256File(dlFile))

            val cached = api.downloadWorld("g1", dlFile, ifNoneMatchSha256 = packed.sha256)
            assertTrue(cached.notModified)
        }
    }

    private data class MiniRequest(val method: String, val path: String, val headers: Map<String, String>, val body: ByteArray)
    private data class MiniResponse(val status: Int, val headers: Map<String, String>, val body: ByteArray)

    private fun jsonResponse(status: Int, json: JSONObject): MiniResponse = MiniResponse(
        status = status,
        headers = mapOf("Content-Type" to "application/json"),
        body = json.toString().toByteArray(Charsets.UTF_8),
    )

    private class MiniHttpServer(private val handler: (MiniRequest) -> MiniResponse) : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val pool = Executors.newCachedThreadPool { r -> Thread(r, "sync-test-http").apply { isDaemon = true } }
        val port: Int get() = socket.localPort

        init {
            pool.execute {
                while (!socket.isClosed) {
                    val client = try {
                        socket.accept()
                    } catch (_: IOException) {
                        break
                    }
                    pool.execute { runCatching { client.use(::handle) } }
                }
            }
        }

        private fun handle(client: Socket) {
            val input = BufferedInputStream(client.getInputStream())
            val reqLine = readLine(input) ?: return
            val parts = reqLine.split(' ')
            if (parts.size < 2) return
            val headers = HashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: return
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }
            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            val body = ByteArray(contentLength)
            var readTotal = 0
            while (readTotal < contentLength) {
                val n = input.read(body, readTotal, contentLength - readTotal)
                if (n < 0) break
                readTotal += n
            }

            val resp = handler(MiniRequest(parts[0], parts[1].substringBefore('?'), headers, body))
            val out = client.getOutputStream()
            val headerBuf = StringBuilder("HTTP/1.1 ${resp.status} OK\r\nConnection: close\r\n")
            resp.headers.forEach { (k, v) -> headerBuf.append("$k: $v\r\n") }
            if (resp.status != 304) {
                headerBuf.append("Content-Length: ${resp.body.size}\r\n")
            }
            headerBuf.append("\r\n")
            out.write(headerBuf.toString().toByteArray(Charsets.US_ASCII))
            if (resp.status != 304 && resp.body.isNotEmpty()) {
                out.write(resp.body)
            }
            out.flush()
        }

        private fun readLine(input: BufferedInputStream): String? {
            val out = ByteArrayOutputStream()
            var prev = -1
            while (true) {
                val b = input.read()
                if (b < 0) return if (out.size() == 0) null else out.toString("ISO-8859-1")
                if (b == '\n'.code) {
                    val bytes = out.toByteArray()
                    val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                    return String(bytes, 0, len, Charsets.ISO_8859_1)
                }
                out.write(b)
                prev = b
            }
        }

        override fun close() {
            runCatching { socket.close() }
            pool.shutdownNow()
        }
    }
}
