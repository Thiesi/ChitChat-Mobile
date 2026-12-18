package io.github.thiesi.chitchat.core.admin

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.session.RateBudget
import io.github.thiesi.chitchat.core.session.SessionRepository
import io.github.thiesi.chitchat.core.session.SessionState
import java.time.Instant
import kotlinx.coroutines.flow.StateFlow

/*
 * Looking after a server (docs/design/administration.md; ChitChat v3.10.0 docs/api/admin.md): who has an account, how the
 * server is doing, and the maintenance lockdown. The server decides on every request. Names, search words and reasons stay
 * in memory and never reach a log.
 */

/** Only hints for what to offer; the server decides again on every request. */
fun mayAdminister(user: SessionUser?) = user != null && !user.guest && user.roles.any { it == "super_admin" || it == "admin" }
fun mayLockDown(user: SessionUser?) = user != null && !user.guest && "super_admin" in user.roles

enum class PeopleFilter(val wire: String?) { EVERYONE(null), STAFF("staff"), BANNED("banned"), MUTED("muted"), CLOSING("closing") }
/** [ACCOUNT] is the order in which people joined. */
enum class PeopleSort(val wire: String) { ACCOUNT("id"), RECENT("last_sign_in") }

/** [search] is the start of a username; the server ignores its case. */
data class PeopleQuery(val search: String = "", val filter: PeopleFilter = PeopleFilter.EVERYONE, val sort: PeopleSort = PeopleSort.ACCOUNT) {
    override fun toString() = "PeopleQuery($filter, $sort)"
}
private val USERNAME_PART = Regex("[A-Za-z0-9_.-]{0,32}")
/** Whether a username can start like this at all: the server refuses anything else. */
fun isUsernamePart(text: String) = USERNAME_PART.matches(text)

/** A ban that applies now. [until] is null when it lasts until someone lifts it. */
class DirectoryBan(val reason: String, val since: Instant, val until: Instant?, val by: String)
/** A mute that applies now: everywhere, or the one in [room] that ends first, out of [rooms]. */
class DirectoryMute(val room: String?, val until: Instant?, val rooms: Int)

class DirectoryPerson(val id: Long, val username: String, val roles: List<String>, val joined: Instant, val lastSignIn: Instant?,
    val ban: DirectoryBan?, val mute: DirectoryMute?,
    /** When the account is gone for good; until then the person can bring it back. */
    val closes: Instant?)

/** [counts] follow the search but not the chosen filter. [next] is the server's own marker for the following page. */
class PeoplePage(val people: List<DirectoryPerson>, val counts: Map<PeopleFilter, Int>, val next: String?)

enum class PushHealth(val wire: String) { OFF("not_configured"), OK("ok"), DELAYED("overdue") }
enum class BackupHealth(val wire: String) { NOT_TRACKED("not_tracked"), UNKNOWN("unknown"), FAILED("failed"), OVERDUE("overdue"), OK("ok") }

/** How the server is doing. Numbers and times only: no names, addresses or messages. */
class ServerStatus(val version: String, val environment: String, val databaseBytes: Long, val databaseMillis: Double,
    val files: Long, val fileBytes: Long, val diskFree: Long?, val diskTotal: Long?,
    val connections: Long, val connectedPeople: Long, val peopleInRooms: Long, val failedSignIns: Long,
    val lastCleanup: Instant?, val cleanupOverdue: Boolean,
    /** Null for something this app doesn't know, or a server that doesn't say. */
    val push: PushHealth?, val backups: BackupHealth?, val lastBackup: Instant?)

/** [message] is what people see; [custom] only if someone wrote one. [signedOut] comes only with a change. */
class Lockdown(val on: Boolean, val message: String, val custom: String?, val since: Instant?, val signedOut: Int? = null)
const val LOCKDOWN_MESSAGE_MAX = 500

interface AdminOperations {
    val session: StateFlow<SessionState>
    suspend fun people(expected: SessionState, query: PeopleQuery, after: String? = null): PeoplePage
    suspend fun status(expected: SessionState): ServerStatus
    suspend fun lockdown(expected: SessionState): Lockdown
    /** One POST, which the server may refuse until the person has confirmed that it's them. */
    suspend fun setLockdown(expected: SessionState, on: Boolean, message: String?, signOutOthers: Boolean): Lockdown
}

internal class SessionAdminRepository(private val sessions: SessionRepository) : AdminOperations {
    override val session = sessions.state
    override suspend fun people(expected: SessionState, query: PeopleQuery, after: String?): PeoplePage {
        if (!isUsernamePart(query.search)) throw ApiFailure(FailureKind.HTTP, 400, "validation_error")
        val access = sessions.openAccess(expected)
        return sessions.authorized(access, RateBudget.ADMIN_USER_SEARCH) { directory(query, after, access.csrf) }
    }
    override suspend fun status(expected: SessionState): ServerStatus = sessions.authorized(sessions.openAccess(expected)) { serverStatus() }
    override suspend fun lockdown(expected: SessionState): Lockdown = sessions.authorized(sessions.openAccess(expected)) { lockdown() }
    override suspend fun setLockdown(expected: SessionState, on: Boolean, message: String?, signOutOthers: Boolean): Lockdown {
        val access = sessions.openAccess(expected)
        return sessions.authorized(access) { setLockdown(on, message, signOutOthers, access.csrf) }
    }
}
