package com.tml.pockethoster.desktop.sync

/** Default public backend URL deployed on Cloudflare Workers + D1 + R2. */
const val DEFAULT_SYNC_SERVER_URL = "https://tml-pocket-sync.giancedeic.workers.dev"

data class SyncUser(
    val id: String,
    val username: String,
)

data class SyncSession(
    val user: SyncUser,
    val accessToken: String,
    val refreshToken: String,
    val updatedAtMillis: Long,
)

data class SyncHostStatus(
    val active: Boolean,
    val userId: String? = null,
    val username: String? = null,
    val address: String? = null,
    val startedAtMillis: Long? = null,
    val leaseExpiresAtMillis: Long? = null,
)

data class SyncExpiryWarning(
    val expiresAtMillis: Long,
    val daysRemaining: Int,
    val message: String,
)

data class SyncWorldInfo(
    val name: String?,
    val revision: Int,
    val sha256: String?,
    val sizeBytes: Long,
    val updatedAtMillis: Long?,
    val updatedBy: String?,
    val expiresAtMillis: Long?,
    val expiryWarning: SyncExpiryWarning?,
)

data class SyncGroupMember(
    val id: String,
    val username: String,
    val role: String,
    val joinedAtMillis: Long,
)

data class SyncCustomMod(
    val name: String,
    val sha256: String,
    val sizeBytes: Long,
)

data class SyncModManifest(
    val enabled: List<String> = emptyList(),
    val workshopIds: List<String> = emptyList(),
    val customMods: List<SyncCustomMod> = emptyList(),
)

data class SyncGroup(
    val id: String,
    val name: String,
    val role: String,
    val ownerId: String,
    val inviteCode: String,
    val software: String,
    val softwareVersion: String?,
    val world: SyncWorldInfo,
    val modManifestRevision: Int,
    val host: SyncHostStatus,
    val createdAtMillis: Long,
    val members: List<SyncGroupMember> = emptyList(),
    val modManifest: SyncModManifest? = null,
)

data class SyncLeaseClaim(
    val leaseToken: String,
    val leaseExpiresAtMillis: Long,
    val leaseTtlSeconds: Int,
    val host: SyncHostStatus,
    val worldRevision: Int,
    val worldSha256: String?,
    val modManifestRevision: Int,
)

data class SyncWorldUploadResult(
    val unchanged: Boolean,
    val revision: Int,
    val sha256: String,
    val sizeBytes: Long,
)

data class SyncWorldDownloadResult(
    val notModified: Boolean,
    val revision: Int,
    val sha256: String?,
    val sizeBytes: Long,
)

data class SyncModManifestResponse(
    val revision: Int,
    val software: String,
    val softwareVersion: String?,
    val manifest: SyncModManifest,
)

/** Persistent link tying one local server profile to one cloud sync group. */
data class ServerSyncLink(
    val serverId: String,
    val groupId: String,
    val groupName: String,
    val localWorldRevision: Int = 0,
    val localWorldSha256: String? = null,
    val localModManifestRevision: Int = 0,
    /** Minutes between periodic cloud world uploads while running; 0 disables periodic uploads (stop upload still runs). */
    val syncIntervalMinutes: Int = DEFAULT_SYNC_INTERVAL_MINUTES,
    val lastSyncedAtMillis: Long? = null,
) {
    companion object {
        const val DEFAULT_SYNC_INTERVAL_MINUTES = 10
        val INTERVAL_OPTIONS = listOf(0, 5, 10, 15)
    }
}

class SyncApiException(
    val statusCode: Int,
    override val message: String,
    val conflictHost: SyncHostStatus? = null,
    val retryAfterSeconds: Int? = null,
    val currentRevision: Int? = null,
) : Exception(message)
