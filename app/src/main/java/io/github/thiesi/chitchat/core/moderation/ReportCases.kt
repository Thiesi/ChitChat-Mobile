package io.github.thiesi.chitchat.core.moderation

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.reports.ReportCategory
import io.github.thiesi.chitchat.core.reports.ReportDetails
import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.session.RateBudget
import io.github.thiesi.chitchat.core.session.SessionRepository
import io.github.thiesi.chitchat.core.session.SessionState
import java.time.Instant
import kotlinx.coroutines.flow.StateFlow

/*
 * What people reported (docs/design/moderation.md; ChitChat v3.10.0 docs/api/moderation-reports.md). The server decides on
 * every request who may see which report. Evidence, names, details and notes stay in memory and never reach a log.
 */

enum class CaseStatus(val wire: String) {
    OPEN("open"), IN_REVIEW("in_review"), RESOLVED("resolved"), DISMISSED("dismissed");
    val closed get() = this == RESOLVED || this == DISMISSED
}
/** [REMOVABLE]: this account may remove it now. [THERE]: it's still in the room, but that's for someone else to do. */
enum class ReportedMessageState { THERE, REMOVABLE, GONE }
enum class CaseSubject { ROOM_MESSAGE, DIRECT_MESSAGE, PERSON }

/** What came of a report. The server takes [NO_VIOLATION] only for a dismissal and everything else only for a resolution. */
enum class CaseOutcome(val wire: String, val personOnly: Boolean = false) {
    NO_VIOLATION("no_violation"), CONTENT_REMOVED("content_removed"), USER_WARNED("user_warned"), ACCOUNT_RESTRICTED("account_restricted"),
    PICTURE_REMOVED("profile_picture_removed", personOnly = true), NAME_REQUIRED("username_change_required", personOnly = true), OTHER("other");
    val status get() = if (this == NO_VIOLATION) CaseStatus.DISMISSED else CaseStatus.RESOLVED
    companion object { fun offered(subject: CaseSubject) = entries.filter { !it.personOnly || subject == CaseSubject.PERSON } }
}

class CasePerson(val id: Long, val username: String)
/** [available] is false once the room is gone; its name is then only history. */
class CaseRoom(val id: Long, val name: String, val available: Boolean)

class ReportCase(val id: Long, val about: CaseSubject, val messageId: Long?, val room: CaseRoom?, val person: CasePerson, val status: CaseStatus,
    val assignedTo: CasePerson?, val outcome: CaseOutcome?, val reports: Int, val firstAt: Instant, val lastAt: Instant, val closedAt: Instant?)

/** The reported message as it was kept with one report: plain text, never formatted, and no file to download. */
data class ReportedMessage(val text: String?, val sentAt: Instant?, val edited: Boolean, val file: ReportedFile?) {
    override fun toString() = "ReportedMessage"
}
data class ReportedFile(val name: String, val mimeType: String, val bytes: Long) { override fun toString() = "ReportedFile" }

/** [category] is null for one this app doesn't know. */
class CaseReport(val id: Long, val reporter: CasePerson, val category: ReportCategory?, val details: String?, val message: ReportedMessage?, val at: Instant)

/** [nameThen] and [hasPicture] are how the person was at the first report; [pictureChanged] compares that with today. */
class ReportCaseDetail(val case: ReportCase, val reports: List<CaseReport>, val nameThen: String?, val hasPicture: Boolean, val pictureChanged: Boolean,
    val note: String?, val closedBy: CasePerson?) {
    /** The different versions that were reported, oldest first: someone may have edited the message in between. */
    val messages: List<ReportedMessage> get() = reports.mapNotNull { it.message }.distinct()
}

/** [status] null: all of them. [person]: only what was reported about that person. */
data class CaseFilter(val status: CaseStatus? = CaseStatus.OPEN, val people: Boolean? = null, val personId: Long? = null)
/** [counts] comes only with a person's filter. */
class CasePage(val cases: List<ReportCase>, val nextBefore: Long?, val counts: Map<CaseStatus, Int>?)

const val CASE_PAGE = 50
const val CASE_NOTE_MAX = ReportDetails.MAX

/** Someone with a global moderation role; again only a hint. */
fun looksAfterEveryRoom(user: SessionUser?) = user?.roles.orEmpty().any { it in setOf("super_admin", "admin", "chat_admin", "global_moderator") }

/** Only a hint for whether asking is worthwhile: the server decides who may review reports. */
fun mayReviewReports(user: SessionUser?, rooms: List<RoomInfo>) = user != null && !user.guest &&
    (looksAfterEveryRoom(user) || rooms.any { it.memberRole == "owner" || it.memberRole == "moderator" })

interface ReportCaseOperations {
    val session: StateFlow<SessionState>
    suspend fun cases(expected: SessionState, filter: CaseFilter, before: Long? = null, limit: Int = CASE_PAGE): CasePage
    suspend fun case(expected: SessionState, id: Long): ReportCaseDetail
    /** The picture from the first report, or null when there's none. Held in memory only. */
    suspend fun picture(expected: SessionState, id: Long): ByteArray?
    /** The reported room message as it is today, for whether it can still be removed. */
    suspend fun message(expected: SessionState, case: ReportCase): ReportedMessageState
    /** One POST. The server's log keeps the report's number as the reason. */
    suspend fun removeMessage(expected: SessionState, case: ReportCase)
    /** Each of these is one POST, and returns the case as it is afterwards. */
    suspend fun claim(expected: SessionState, id: Long, claim: Boolean): ReportCaseDetail
    suspend fun close(expected: SessionState, id: Long, outcome: CaseOutcome, note: String): ReportCaseDetail
}

internal class SessionReportCaseRepository(private val sessions: SessionRepository) : ReportCaseOperations {
    override val session = sessions.state
    override suspend fun cases(expected: SessionState, filter: CaseFilter, before: Long?, limit: Int): CasePage =
        sessions.authorized(sessions.openAccess(expected), RateBudget.MODERATION_QUEUE) { reportCases(filter, before, limit) }
    override suspend fun case(expected: SessionState, id: Long): ReportCaseDetail =
        sessions.authorized(sessions.openAccess(expected), RateBudget.MODERATION_QUEUE) { reportCase(id) }
    override suspend fun picture(expected: SessionState, id: Long): ByteArray? =
        sessions.authorized(sessions.openAccess(expected), RateBudget.MODERATION_QUEUE) { reportedPicture(id) }
    override suspend fun message(expected: SessionState, case: ReportCase): ReportedMessageState {
        val room = checkNotNull(case.room); val message = checkNotNull(case.messageId)
        return sessions.authorized(sessions.openAccess(expected)) { reportedMessage(room.id, message) }
    }
    override suspend fun removeMessage(expected: SessionState, case: ReportCase) {
        val access = sessions.openAccess(expected); val message = checkNotNull(case.messageId)
        // The website writes the same words.
        sessions.authorized(access) { removeRoomMessage(message, "Report case #${case.id}", access.csrf) }
    }
    override suspend fun claim(expected: SessionState, id: Long, claim: Boolean): ReportCaseDetail {
        val access = sessions.openAccess(expected)
        return sessions.authorized(access, RateBudget.MODERATION_ACTION) { claimReport(id, claim, access.csrf) }
    }
    override suspend fun close(expected: SessionState, id: Long, outcome: CaseOutcome, note: String): ReportCaseDetail {
        if (ReportDetails.tooLong(note) || outcome == CaseOutcome.OTHER && ReportDetails.wire(note) == null)
            throw ApiFailure(FailureKind.HTTP, 400, "validation_error")
        val access = sessions.openAccess(expected)
        return sessions.authorized(access, RateBudget.MODERATION_ACTION) { closeReport(id, outcome, ReportDetails.wire(note), access.csrf) }
    }
}
