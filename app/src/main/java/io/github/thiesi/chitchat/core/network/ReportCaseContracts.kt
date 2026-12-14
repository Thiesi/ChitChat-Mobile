package io.github.thiesi.chitchat.core.network

import io.github.thiesi.chitchat.core.conversation.serverInstant
import io.github.thiesi.chitchat.core.moderation.CaseOutcome
import io.github.thiesi.chitchat.core.moderation.CasePage
import io.github.thiesi.chitchat.core.moderation.CasePerson
import io.github.thiesi.chitchat.core.moderation.CaseReport
import io.github.thiesi.chitchat.core.moderation.CaseRoom
import io.github.thiesi.chitchat.core.moderation.CaseStatus
import io.github.thiesi.chitchat.core.moderation.CaseSubject
import io.github.thiesi.chitchat.core.moderation.ReportCase
import io.github.thiesi.chitchat.core.moderation.ReportCaseDetail
import io.github.thiesi.chitchat.core.moderation.ReportedFile
import io.github.thiesi.chitchat.core.moderation.ReportedMessage
import io.github.thiesi.chitchat.core.reports.ReportCategory
import java.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable internal class CasePersonDto(val id: Long, val username: String) {
    fun domain(): CasePerson { incompatibleUnless(id > 0 && username.isNotBlank()); return CasePerson(id, username) }
}
@Serializable internal class CaseRoomDto(val id: Long, val name: String,
    // Only a person's report says whether the room is still there.
    @Serializable(with = StrictJsonBoolean::class) val available: Boolean = true)

@Serializable internal class CaseSummaryDto(val id: Long, @SerialName("subject_kind") val subjectKind: String,
    @SerialName("message_kind") val messageKind: String?, @SerialName("message_id") val messageId: Long?, val room: CaseRoomDto?,
    val subject: CasePersonDto, val status: String, @SerialName("assigned_to") val assignedTo: CasePersonDto?,
    @SerialName("resolution_code") val resolution: String?, @SerialName("report_count") val reportCount: Int,
    @SerialName("first_reported_at") val firstAt: String, @SerialName("last_reported_at") val lastAt: String, @SerialName("resolved_at") val closedAt: String?) {
    fun domain(): ReportCase {
        val about = when {
            subjectKind == "user" -> CaseSubject.PERSON
            subjectKind == "message" && messageKind == "room" -> CaseSubject.ROOM_MESSAGE
            subjectKind == "message" && messageKind == "direct" -> CaseSubject.DIRECT_MESSAGE
            else -> throw ApiFailure(FailureKind.INCOMPATIBLE)
        }
        incompatibleUnless(id > 0 && reportCount >= 0 && (room == null || room.id > 0))
        return ReportCase(id, about, messageId, room?.let { CaseRoom(it.id, it.name, it.available) }, subject.domain(),
            CaseStatus.entries.firstOrNull { it.wire == status } ?: throw ApiFailure(FailureKind.INCOMPATIBLE), assignedTo?.domain(),
            // A newer server may know more outcomes; the report itself stays readable.
            resolution?.let { code -> CaseOutcome.entries.firstOrNull { it.wire == code } }, reportCount, at(firstAt), at(lastAt), closedAt?.let(::at))
    }
}
private fun at(value: String): Instant = serverInstant(value) ?: throw ApiFailure(FailureKind.INCOMPATIBLE)

@Serializable internal class CasesReply(val cases: List<CaseSummaryDto>, @SerialName("has_more") @Serializable(with = StrictJsonBoolean::class) val hasMore: Boolean,
    @SerialName("next_before_id") val nextBefore: Long?, val counts: Map<String, Int>? = null) {
    fun domain(before: Long?): CasePage {
        val rows = cases.map { it.domain() }
        // Newest first, and only older ones than asked for: paging can't loop.
        incompatibleUnless(rows.zipWithNext().all { (a, b) -> a.id > b.id } && (before == null || rows.all { it.id < before }) &&
            hasMore == (nextBefore != null) && (nextBefore == null || nextBefore == rows.lastOrNull()?.id))
        return CasePage(rows, nextBefore, counts?.let { map ->
            CaseStatus.entries.associateWith { status -> map[status.wire]?.takeIf { it >= 0 } ?: throw ApiFailure(FailureKind.INCOMPATIBLE) } })
    }
}

@Serializable internal class ReportedFileDto(val name: String, @SerialName("mime_type") val mimeType: String, @SerialName("size_bytes") val bytes: Long)
@Serializable internal class EvidenceDto(@SerialName("created_at") val createdAt: String? = null, @SerialName("edited_at") val editedAt: String? = null,
    val attachment: ReportedFileDto? = null)
@Serializable internal class CaseReportDto(val id: Long, val reporter: CasePersonDto, val category: String, val details: String?,
    @SerialName("evidence_body") val body: String? = null, val evidence: EvidenceDto? = null, @SerialName("created_at") val createdAt: String) {
    fun domain(message: Boolean) = CaseReport(id, reporter.domain(), ReportCategory.entries.firstOrNull { it.wire == category }, details?.ifBlank { null },
        if (!message) null else ReportedMessage(body, evidence?.createdAt?.let(::serverInstant), evidence?.editedAt != null,
            evidence?.attachment?.let { ReportedFile(it.name, it.mimeType, it.bytes) }), at(createdAt))
}
@Serializable internal class PersonSnapshotDto(val username: String, @SerialName("avatar_url") val avatarUrl: String?)

@Serializable internal class CaseExtrasDto(val snapshot: PersonSnapshotDto? = null,
    @SerialName("avatar_changed_since_report") @Serializable(with = StrictJsonBoolean::class) val avatarChanged: Boolean = false,
    @SerialName("resolution_note") val note: String?, @SerialName("resolved_by") val resolvedBy: CasePersonDto?, val reports: List<CaseReportDto>)

@Serializable internal class CaseSummaryReply(val case: CaseSummaryDto)
@Serializable internal class CaseExtrasReply(val case: CaseExtrasDto)

/** The detail is the summary with more beside it, so both are read from the same object. */
internal fun caseDetail(summary: CaseSummaryDto, extras: CaseExtrasDto, id: Long): ReportCaseDetail {
    val case = summary.domain()
    incompatibleUnless(case.id == id && extras.reports.isNotEmpty())
    return ReportCaseDetail(case, extras.reports.map { it.domain(case.about != CaseSubject.PERSON) }, extras.snapshot?.username,
        extras.snapshot?.avatarUrl != null, extras.avatarChanged, extras.note?.ifBlank { null }, extras.resolvedBy?.domain())
}

@Serializable internal class ClaimRequest(@SerialName("case_id") val caseId: Long, val claim: Boolean)
@Serializable internal class CloseCaseRequest(@SerialName("case_id") val caseId: Long, val status: String,
    @SerialName("resolution_code") val code: String, @SerialName("resolution_note") val note: String?)
