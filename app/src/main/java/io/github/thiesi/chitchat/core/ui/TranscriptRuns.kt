package io.github.thiesi.chitchat.core.ui

import io.github.thiesi.chitchat.core.conversation.serverInstant
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId

/** What grouping needs to know about one message, oldest first. */
internal class TranscriptItem(
    val senderId: Long?,
    val createdAt: String,
    /** Ignored, deleted, emote, system and requested messages always stand alone. */
    val alone: Boolean = false,
    /** The "New" line sits above this message, so a run can't reach across it. */
    val startsSection: Boolean = false,
)

/** Where a message sits in its run, and the day its separator names (null: no separator above it). */
internal data class TranscriptPlace(val first: Boolean, val last: Boolean, val day: LocalDate?)

private val RUN_GAP: Duration = Duration.ofMinutes(5)

/**
 * Runs (P-80): consecutive messages from one sender on one day, each at most five minutes after the one before. This is
 * presentation only: it never affects selection, read proof or anchors. An unreadable time or sender stands alone.
 */
internal fun transcriptPlaces(items: List<TranscriptItem>, zone: ZoneId): List<TranscriptPlace> {
    val times = items.map { serverInstant(it.createdAt) }
    val days = times.map { it?.atZone(zone)?.toLocalDate() }
    val joined = BooleanArray(items.size + 1) { index -> // joined[i]: message i continues the run of message i - 1.
        if (index == 0 || index == items.size) return@BooleanArray false
        val before = items[index - 1]
        val item = items[index]
        val start = times[index - 1]
        val end = times[index]
        !before.alone && !item.alone && !item.startsSection && item.senderId != null && item.senderId == before.senderId &&
            start != null && end != null && days[index] == days[index - 1] && Duration.between(start, end).abs() <= RUN_GAP
    }
    var shown: LocalDate? = null
    return items.indices.map { index ->
        val day = days[index]?.takeIf { it != shown }?.also { shown = it }
        TranscriptPlace(first = !joined[index], last = !joined[index + 1], day = day)
    }
}

internal const val BUBBLE_MAX_WIDTH_DP = 600f
/** The pebble and its gap beside incoming room messages. */
internal const val TRANSCRIPT_GUTTER_DP = 40f
private const val TRANSCRIPT_SIDES_DP = 32f

/**
 * The widest a bubble may get: about four fifths of the transcript, so both sides stay recognizable, and never more than
 * 600dp (A-12). From 150% text on, words need the room more, so a bubble may use all of it.
 */
internal fun bubbleMaxWidthDp(transcriptWidthDp: Float, gutter: Boolean, fontScale: Float): Float {
    val available = (transcriptWidthDp - TRANSCRIPT_SIDES_DP - if (gutter) TRANSCRIPT_GUTTER_DP else 0f).coerceAtLeast(1f)
    val share = if (fontScale >= 1.5f) available else transcriptWidthDp * 0.8f
    return minOf(share, available, BUBBLE_MAX_WIDTH_DP)
}
