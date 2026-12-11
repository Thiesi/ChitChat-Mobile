package io.github.thiesi.chitchat.core.network

import io.github.thiesi.chitchat.core.admin.BackupHealth
import io.github.thiesi.chitchat.core.admin.DirectoryBan
import io.github.thiesi.chitchat.core.admin.DirectoryMute
import io.github.thiesi.chitchat.core.admin.DirectoryPerson
import io.github.thiesi.chitchat.core.admin.PeopleFilter
import io.github.thiesi.chitchat.core.admin.PeoplePage
import io.github.thiesi.chitchat.core.admin.PushHealth
import io.github.thiesi.chitchat.core.admin.ServerStatus
import io.github.thiesi.chitchat.core.conversation.serverInstant
import java.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private fun at(value: String): Instant = serverInstant(value) ?: throw ApiFailure(FailureKind.INCOMPATIBLE)

@Serializable internal class DirectoryNameDto(val username: String)
@Serializable internal class DirectoryRoomDto(val name: String)
@Serializable internal class DirectoryBanDto(val reason: String, @SerialName("expires_at") val expiresAt: String?, @SerialName("starts_at") val startsAt: String,
    @SerialName("created_by") val createdBy: DirectoryNameDto)
@Serializable internal class DirectoryMuteDto(val scope: String, val room: DirectoryRoomDto?, @SerialName("expires_at") val expiresAt: String?,
    @SerialName("room_mute_count") val rooms: Int) {
    fun domain(): DirectoryMute {
        incompatibleUnless(scope == "everywhere" && room == null || scope == "room" && room != null)
        return DirectoryMute(room?.name, expiresAt?.let(::at), rooms.coerceAtLeast(0))
    }
}
@Serializable internal class DirectoryClosingDto(@SerialName("purge_at") val purgeAt: String)

// The server sends every one of these fields; a missing one means that this isn't the directory this app was built for.
@Serializable internal class DirectoryPersonDto(val id: Long, val username: String, val roles: List<String>, @SerialName("created_at") val createdAt: String,
    @SerialName("last_login_at") val lastLoginAt: String?, @SerialName("active_ban") val ban: DirectoryBanDto?,
    @SerialName("active_mute") val mute: DirectoryMuteDto?, val closing: DirectoryClosingDto?) {
    fun domain(): DirectoryPerson {
        incompatibleUnless(id > 0 && username.isNotBlank())
        return DirectoryPerson(id, username, roles, at(createdAt), lastLoginAt?.let(::at),
            ban?.let { DirectoryBan(it.reason, at(it.startsAt), it.expiresAt?.let(::at), it.createdBy.username) }, mute?.domain(), closing?.let { at(it.purgeAt) })
    }
}
@Serializable internal class DirectoryCountsDto(val all: Int, val staff: Int, val banned: Int, val muted: Int, val closing: Int)
@Serializable internal class DirectoryReply(val users: List<DirectoryPersonDto>, val counts: DirectoryCountsDto, @SerialName("next_cursor") val next: String?) {
    fun domain(): PeoplePage {
        val people = users.map { it.domain() }
        incompatibleUnless(people.distinctBy { it.id }.size == people.size && (next == null || people.isNotEmpty() && CURSOR.matches(next)))
        return PeoplePage(people, mapOf(PeopleFilter.EVERYONE to counts.all, PeopleFilter.STAFF to counts.staff, PeopleFilter.BANNED to counts.banned,
            PeopleFilter.MUTED to counts.muted, PeopleFilter.CLOSING to counts.closing), next)
    }
}
/** The server's own alphabet for its markers, which also needs no escaping in an address. */
internal val CURSOR = Regex("[A-Za-z0-9_-]{1,1024}")

@Serializable internal class StatusApplicationDto(val version: String, val environment: String)
@Serializable internal class StatusDatabaseDto(@SerialName("size_bytes") val bytes: Long, @SerialName("query_latency_ms") val millis: Double)
@Serializable internal class StatusFilesDto(@SerialName("tracked_files") val files: Long, @SerialName("tracked_bytes") val bytes: Long,
    @SerialName("disk_total_bytes") val total: Long?, @SerialName("disk_free_bytes") val free: Long?)
@Serializable internal class StatusRealtimeDto(@SerialName("active_sse_connections") val connections: Long, @SerialName("active_sse_users") val people: Long,
    @SerialName("active_presence_users") val inRooms: Long)
@Serializable internal class StatusSecurityDto(@SerialName("failed_logins_24h") val failedSignIns: Long)
@Serializable internal class StatusRunDto(@SerialName("finished_at") val finishedAt: String? = null)
@Serializable internal class StatusMaintenanceDto(@SerialName("latest_successful_destructive_run") val lastSuccess: StatusRunDto?,
    @Serializable(with = StrictJsonBoolean::class) val overdue: Boolean)
@Serializable internal class StatusPushDto(val status: String)
@Serializable internal class StatusBackupsDto(val status: String, @SerialName("latest_success") val lastSuccess: StatusRunDto? = null)
@Serializable internal class StatusDto(val application: StatusApplicationDto, val database: StatusDatabaseDto, val attachments: StatusFilesDto,
    val realtime: StatusRealtimeDto, val security: StatusSecurityDto, val maintenance: StatusMaintenanceDto,
    val push: StatusPushDto? = null, val backups: StatusBackupsDto? = null) {
    fun domain() = ServerStatus(application.version, application.environment, database.bytes.coerceAtLeast(0), database.millis, attachments.files,
        attachments.bytes.coerceAtLeast(0), attachments.free?.takeIf { it >= 0 }, attachments.total?.takeIf { it > 0 }, realtime.connections, realtime.people,
        realtime.inRooms, security.failedSignIns, maintenance.lastSuccess?.finishedAt?.let(::serverInstant), maintenance.overdue,
        push?.let { found -> PushHealth.entries.firstOrNull { it.wire == found.status } },
        backups?.let { found -> BackupHealth.entries.firstOrNull { it.wire == found.status } }, backups?.lastSuccess?.finishedAt?.let(::serverInstant))
}
@Serializable internal class StatusReply(val status: StatusDto)

@Serializable internal class LockdownStatusDto(@Serializable(with = StrictJsonBoolean::class) val enabled: Boolean, val message: String,
    @SerialName("custom_message") val custom: String?, val since: String?, @SerialName("signed_out") val signedOut: Int? = null) {
    fun domain() = io.github.thiesi.chitchat.core.admin.Lockdown(enabled, message, custom?.ifBlank { null }, since?.let(::serverInstant), signedOut?.takeIf { it >= 0 })
}
@Serializable internal class LockdownReply(val lockdown: LockdownStatusDto)
@Serializable internal class LockdownRequest(val enabled: Boolean, val message: String?, @SerialName("sign_out_others") val signOutOthers: Boolean)
