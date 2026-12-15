package io.github.thiesi.chitchat.testing

import io.github.thiesi.chitchat.core.conversation.*
import io.github.thiesi.chitchat.core.direct.*
import io.github.thiesi.chitchat.core.network.*
import io.github.thiesi.chitchat.core.notifications.*
import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.targets.*
import io.github.thiesi.chitchat.core.mutations.AuthorMessageActions
import io.github.thiesi.chitchat.core.mutations.MessageMutationOperations
import io.github.thiesi.chitchat.core.reactions.MessageReactionOperations
import io.github.thiesi.chitchat.core.reactions.ReactionEmoji
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.feature.auth.TestSessions
import io.github.thiesi.chitchat.feature.notifications.noticeIdentity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Typed native-journey fixtures only. No live HTTP, push, credentials or production fallback. */
internal class NativeChatFixtures(val sessions: TestSessions) {
    val policy = ChatPolicy(emptySet(), null, DisplayPreferences())
    val privacy = MessagePrivacy(DirectPrivacy(false, false, "admin", "permanently", 0),
        RevisionPrivacy(false, "super_admin", true, true, false))
    private val timestamp = "2026-10-21T10:00:00Z"
    val rooms = Rooms()
    val directs = Directs()
    val notices = Notices()
    val lookups = Lookups()
    val authorChanges = AuthorChanges()
    val reactions = Reactions()

    inner class Rooms : ConversationOperations {
        override val session = sessions.state
        val reads = mutableListOf<Long>()
        val histories = mutableListOf<Triple<Long, Long?, Int>>()
        var sends = 0
        var sendFailure: ApiFailure? = null
        val sent = java.util.concurrent.CopyOnWriteArrayList<Triple<Long, String, Long?>>()
        var sendGate: CompletableDeferred<Unit>? = null
        /** Holds every history and window read (a check reads the window once it is loaded) until completed. */
        @Volatile var historyGate: CompletableDeferred<Unit>? = null
        var ignoreSendCancellation = false
        val deleted = mutableSetOf<Pair<Long, Long>>()
        val bodyOverrides = mutableMapOf<Pair<Long, Long>, String>()
        val typeOverrides = mutableMapOf<Pair<Long, Long>, String>()
        val mentionOverrides = mutableMapOf<Pair<Long, Long>, List<MessageMention>>()
        val reactionSummaries = mutableMapOf<Pair<Long, Long>, List<MessageReaction>>()
        private val edited = mutableSetOf<Pair<Long, Long>>()
        private val posted = mutableMapOf<Long, MutableList<Triple<Long, String, Long?>>>()
        override suspend fun context(roomId: Long) = ConversationContext(RoomInfo(roomId, "room$roomId", "Room $roomId",
            "", "private", 0, 0, 7, "member", false, "none", 100, 0), checkNotNull(session.value.chatPolicy))
        private fun rows(room: Long) = (1L..100L).map {
            val removed = (room to it) in deleted
            RoomMessage(it, room, 8, "Peer", typeOverrides[room to it] ?: "text",
                if (removed) null else bodyOverrides[room to it] ?: "Room $room message $it", removed, timestamp,
                reactions = reactionSummaries[room to it].orEmpty(), mentions = mentionOverrides[room to it].orEmpty())
        } + posted[room].orEmpty().map { (id, body, reply) ->
            val removed = (room to id) in deleted
            RoomMessage(id, room, 7, "Viewer", "text", body.takeUnless { removed }, removed, timestamp,
                replyTo = reply?.takeUnless { removed }?.let { roomReply(room, it) },
                reactions = reactionSummaries[room to id].orEmpty(),
                editedAt = timestamp.takeIf { (room to id) in edited }, authorActions = AuthorMessageActions(!removed, !removed))
        }
        fun changeOwn(original: RoomMessage, body: String?, deleting: Boolean): RoomMessage {
            val messages = checkNotNull(posted[original.roomId])
            val index = messages.indexOfFirst { it.first == original.id }
            check(index >= 0)
            if (deleting) deleted += original.roomId to original.id
            else { val before = messages[index]; messages[index] = Triple(before.first, checkNotNull(body), before.third)
                edited += original.roomId to original.id }
            return rows(original.roomId).first { it.id == original.id }
        }
        private fun roomReply(room: Long, id: Long): MessageReply {
            val own = posted[room].orEmpty().firstOrNull { it.first == id }
            val available = (room to id) !in deleted && (id in 1L..100L || own != null)
            return MessageReply("room", id, available, if (available) ReplyMessage(id,
                MessagePerson(if (own == null) 8 else 7, if (own == null) "Peer" else "Viewer"), typeOverrides[room to id] ?: "text",
                own?.second ?: bodyOverrides[room to id] ?: "Room $room message $id", false) else null)
        }
        override suspend fun history(roomId: Long, beforeId: Long?, limit: Int): MessagePage {
            histories += Triple(roomId, beforeId, limit)
            historyGate?.await()
            val rows = rows(roomId).filter { beforeId == null || it.id < beforeId }.takeLast(limit)
            return MessagePage(rows, rows.firstOrNull()?.id, rows.size == limit)
        }
        override suspend fun window(roomId: Long, lowerInclusive: Long, upperInclusive: Long?): WindowSnapshot {
            historyGate?.await()
            return WindowSnapshot(rows(roomId).filter { it.id >= lowerInclusive && (upperInclusive == null || it.id <= upperInclusive) },
                true, lowerInclusive, lowerInclusive > 1)
        }
        override suspend fun pings(roomId: Long) = (100L downTo 1L).map {
            RoomPing(it, roomId, MessagePerson(if (it == 80L) 8 else 9, "Peer"), MessagePerson(7, "Viewer"), "Private ping $it", timestamp)
        }
        override suspend fun send(roomId: Long, body: String, replyId: Long?): SendResult {
            sends++; sent += Triple(roomId, body, replyId)
            sendGate?.let { if (ignoreSendCancellation) withContext(NonCancellable) { it.await() } else it.await() }
            sendFailure?.let { throw it }
            if (isPrivatePingCommand(body)) return SendResult.Ping(RoomPing(101, roomId, MessagePerson(7, "Viewer"),
                MessagePerson(8, "Peer"), body.substringAfter("/ping Peer", "").trim(), timestamp))
            if (replyId != null && rows(roomId).none { it.id == replyId })
                throw ApiFailure(FailureKind.HTTP, 400, "invalid_reply_target")
            val messages = posted.getOrPut(roomId) { mutableListOf() }
            val id = 101L + messages.size; messages += Triple(id, body, replyId)
            return SendResult.Message(rows(roomId).first { it.id == id })
        }
        override suspend fun read(roomId: Long, messageId: Long): Long { reads += roomId; return messageId }
    }

    inner class Reactions : MessageReactionOperations {
        val writes = java.util.concurrent.CopyOnWriteArrayList<Triple<Long, String, Boolean>>()
        val directWrites = java.util.concurrent.CopyOnWriteArrayList<Triple<Long, String, Boolean>>()
        var failure: ApiFailure? = null
        var gate: CompletableDeferred<Unit>? = null
        override suspend fun setRoom(expected: SessionState, original: RoomMessage, emoji: ReactionEmoji,
            selected: Boolean): List<MessageReaction> {
            val viewer = checkNotNull(expected.user)
            writes += Triple(original.id, emoji.value, selected)
            gate?.await()
            val key = original.roomId to original.id
            check(!selected || key !in rooms.deleted)
            val before = rooms.reactionSummaries[key].orEmpty()
            val users = before.firstOrNull { it.emoji == emoji.value }?.users.orEmpty().filterNot { it.id == viewer.id } +
                if (selected) listOf(MessagePerson(viewer.id, viewer.username)) else emptyList()
            val summary = before.filterNot { it.emoji == emoji.value } +
                if (users.isEmpty()) emptyList() else listOf(MessageReaction(emoji.value, users, false))
            rooms.reactionSummaries[key] = summary
            failure?.let { throw it } // Synthetic committed-but-unconfirmed result, never a production fallback.
            return summary
        }
        override suspend fun setDirect(expected: SessionState, original: DirectMessage, emoji: ReactionEmoji,
            selected: Boolean): List<MessageReaction> {
            val viewer = checkNotNull(expected.user)
            directWrites += Triple(original.id, emoji.value, selected)
            gate?.await()
            val peer = if (original.outgoing) original.recipient.id else original.sender.id
            val key = peer to original.id
            check(!selected || key !in directs.deleted)
            val before = directs.reactionSummaries[key].orEmpty()
            val users = before.firstOrNull { it.emoji == emoji.value }?.users.orEmpty().filterNot { it.id == viewer.id } +
                if (selected) listOf(MessagePerson(viewer.id, viewer.username)) else emptyList()
            val summary = before.filterNot { it.emoji == emoji.value } +
                if (users.isEmpty()) emptyList() else listOf(MessageReaction(emoji.value, users, false))
            directs.reactionSummaries[key] = summary
            failure?.let { throw it } // Synthetic committed-but-unconfirmed result, never production behavior.
            return summary
        }
    }

    inner class AuthorChanges : MessageMutationOperations {
        val writes = java.util.concurrent.CopyOnWriteArrayList<Pair<Long, Boolean>>()
        val directWrites = java.util.concurrent.CopyOnWriteArrayList<Pair<Long, Boolean>>()
        var failure: ApiFailure? = null
        var gate: CompletableDeferred<Unit>? = null
        var ignoreCancellation = false
        private suspend fun change(original: RoomMessage, body: String?, deleting: Boolean): RoomMessage {
            writes += original.id to deleting
            gate?.let { if (ignoreCancellation) withContext(NonCancellable) { it.await() } else it.await() }
            val changed = rooms.changeOwn(original, body, deleting)
            failure?.let { throw it } // Deliberately after the fake commit, as the real services can fail after commit.
            return changed
        }
        override suspend fun editRoom(expected: SessionState, original: RoomMessage, body: String) = change(original, body, false)
        override suspend fun removeRoom(expected: SessionState, original: RoomMessage, reason: String): RoomMessage = change(original, null, true)
        override suspend fun deleteRoom(expected: SessionState, original: RoomMessage) = change(original, null, true)
        private suspend fun changeDirect(original: DirectMessage, body: String?, deleting: Boolean): DirectMessage {
            directWrites += original.id to deleting
            gate?.let { if (ignoreCancellation) withContext(NonCancellable) { it.await() } else it.await() }
            val changed = directs.changeOwn(original, body, deleting)
            failure?.let { throw it } // Test-only committed-but-unconfirmed response, never a production fallback.
            return changed
        }
        override suspend fun editDirect(expected: SessionState, original: DirectMessage, body: String) = changeDirect(original, body.phpTrim(), false)
        override suspend fun deleteDirect(expected: SessionState, original: DirectMessage) = changeDirect(original, null, true)
    }

    inner class Directs : DirectOperations {
        override val session = sessions.state
        val reads = mutableListOf<Long>()
        private val readPeers = mutableSetOf<Long>()
        /** How many messages the first read of a conversation marks, by default more than were shown. */
        var firstRead = 100
        var sends = 0
        var sendFailure: ApiFailure? = null
        /** Who a search finds, whatever was typed. */
        @Volatile var found = emptyList<MessagePerson>()
        val sent = java.util.concurrent.CopyOnWriteArrayList<Triple<Long, String, Long?>>()
        var sendGate: CompletableDeferred<Unit>? = null
        /** Holds every history and window read (a check reads the window once it is loaded) until completed. */
        @Volatile var historyGate: CompletableDeferred<Unit>? = null
        var ignoreSendCancellation = false
        val deleted = mutableSetOf<Pair<Long, Long>>()
        val bodyOverrides = mutableMapOf<Pair<Long, Long>, String>()
        val mentionOverrides = mutableMapOf<Pair<Long, Long>, List<DirectMention>>()
        val reactionSummaries = mutableMapOf<Pair<Long, Long>, List<MessageReaction>>()
        private val edited = mutableSetOf<Pair<Long, Long>>()
        private val posted = mutableMapOf<Long, MutableList<Triple<Long, String, Long?>>>()
        private val relationships = mutableMapOf<Long, DirectRelationship>()
        override suspend fun context(peerId: Long) = DirectContext(MessagePerson(peerId, "Peer $peerId"),
            relationships[peerId] ?: DirectRelationship(false, true), privacy, policy.display, session.value.chatPolicy?.mutedEverywhere)
        private fun rows(peer: Long) = (1L..100L).map {
            val removed = (peer to it) in deleted
            DirectMessage(it, MessagePerson(peer, "Peer $peer"), MessagePerson(7, "Viewer"),
                if (removed) null else bodyOverrides[peer to it] ?: "Direct $peer message $it", timestamp.takeIf { peer in readPeers }, timestamp, false, removed,
                null, false, false, null, mentionOverrides[peer to it].orEmpty(), reactionSummaries[peer to it].orEmpty(), null)
        } + posted[peer].orEmpty().map { (id, body, reply) ->
            val removed = (peer to id) in deleted
            DirectMessage(id, MessagePerson(7, "Viewer"), MessagePerson(peer, "Peer $peer"), body.takeUnless { removed }, null, timestamp, true, removed,
                timestamp.takeIf { (peer to id) in edited }, !removed && relationships[peer]?.messagingAvailable != false,
                !removed, reply?.takeUnless { removed }?.let { directReply(peer, it) }, emptyList(), reactionSummaries[peer to id].orEmpty(), null)
        }
        fun changeOwn(original: DirectMessage, body: String?, deleting: Boolean): DirectMessage {
            val peer = original.recipient.id
            val messages = checkNotNull(posted[peer])
            val index = messages.indexOfFirst { it.first == original.id }
            check(index >= 0 && original.sender.id == 7L)
            if (deleting) deleted += peer to original.id
            else { val before = messages[index]; messages[index] = Triple(before.first, checkNotNull(body), before.third)
                edited += peer to original.id }
            return rows(peer).first { it.id == original.id }
        }
        private fun directReply(peer: Long, id: Long): DirectReply {
            val own = posted[peer].orEmpty().firstOrNull { it.first == id }
            val available = (peer to id) !in deleted && (id in 1L..100L || own != null)
            return DirectReply("direct", id, available, if (available) DirectReplyTarget(id,
                MessagePerson(if (own == null) peer else 7, if (own == null) "Peer $peer" else "Viewer"),
                own?.second ?: bodyOverrides[peer to id] ?: "Direct $peer message $id", false) else null)
        }
        override suspend fun history(peerId: Long, beforeId: Long?, limit: Int): DirectPage {
            historyGate?.await()
            val rows = rows(peerId).filter { beforeId == null || it.id < beforeId }.takeLast(limit)
            return DirectPage(rows, rows.firstOrNull()?.id, rows.size == limit)
        }
        override suspend fun window(peerId: Long, lower: Long, upper: Long?): DirectWindow {
            historyGate?.await()
            return DirectWindow(rows(peerId).filter { it.id >= lower && (upper == null || it.id <= upper) }, true, lower, lower > 1)
        }
        override suspend fun inbox() = DirectInbox(emptyList(), privacy, policy.display)
        /** #323b3b: the people search's refusal, for the rate presentation test. */
        var searchFailure: ApiFailure? = null
        override suspend fun search(prefix: String, limit: Int): List<MessagePerson> {
            searchFailure?.let { throw it }
            return found
        }
        override suspend fun send(peerId: Long, body: String, replyId: Long?): Long {
            sends++; sent += Triple(peerId, body, replyId)
            sendGate?.let { if (ignoreSendCancellation) withContext(NonCancellable) { it.await() } else it.await() }
            sendFailure?.let { throw it }
            if (replyId != null && rows(peerId).none { it.id == replyId })
                throw ApiFailure(FailureKind.HTTP, 400, "invalid_reply_target")
            val messages = posted.getOrPut(peerId) { mutableListOf() }
            val id = 101L + messages.size; messages += Triple(id, body, replyId); return id
        }
        override suspend fun read(peerId: Long): Int { reads += peerId; return if (readPeers.add(peerId)) firstRead else 0 }
        override suspend fun setBlocked(peerId: Long, blocked: Boolean) = DirectRelationship(blocked, !blocked).also { relationships[peerId] = it }
    }

    inner class Notices : NotificationOperations {
        override val session = sessions.state
        private val readIds = mutableSetOf<Long>()
        var posts = 0
        var cancelled = 0
        var postGate: CompletableDeferred<Unit>? = null
        val rows = listOf(
            notice(60, "/?room_id=43&message_id=20"), notice(59, "/?room_id=42&message_id=2"), notice(58, "/?room_id=42"),
            notice(57, "/messages.php?user_id=9&message_id=20"), notice(56, "/messages.php?user_id=8&message_id=18"),
            notice(55, "/messages.php?user_id=8"), notice(54, "/?room_id=43&ping_id=80"),
            notice(53, "/?room_id=43&ping_id=999"), notice(52, "/account.php"), notice(51, "https://foreign.example.test/account.php"),
            notice(50, "/?register=1"), notice(49, "/messages.php?user_id=7"), notice(48, "/unknown.php"))
        /** Opt-in older rows for one test; empty by default so other journeys see the same center. */
        @Volatile var extraRows = emptyList<AccountNotification>()
        fun notice(id: Long, link: String) = AccountNotification(id, "mentioned", "Notice $id", "Private fixture notice $id",
            emptyList(), link, false, null, timestamp)
        override suspend fun page(expected: io.github.thiesi.chitchat.core.session.SessionState, beforeId: Long?, limit: Int): NotificationPage {
            check(expected.noticeIdentity() == session.value.noticeIdentity())
            val visible = if (expected.user?.id == 7L) rows + extraRows else emptyList()
            val page = visible.filter { beforeId == null || it.id < beforeId }.take(limit).map {
                if (it.id in readIds) AccountNotification(it.id, it.kind, it.title, it.message, it.details, it.link, true, timestamp, it.createdAt) else it
            }
            return NotificationPage(page, visible.count { it.id !in readIds }, page.lastOrNull()?.id, page.size == limit)
        }
        override suspend fun markRead(expected: io.github.thiesi.chitchat.core.session.SessionState, ids: List<Long>): NotificationReadResult {
            posts++
            try { postGate?.await() } catch (failure: kotlinx.coroutines.CancellationException) { cancelled++; throw failure }
            readIds.addAll(ids); return NotificationReadResult(ids.size, rows.count { it.id !in readIds })
        }
        override suspend fun markAllRead(expected: io.github.thiesi.chitchat.core.session.SessionState) = markRead(expected, rows.map { it.id })
    }

    inner class Lookups : MessageTargetOperations {
        override val session = sessions.state
        val calls = java.util.concurrent.CopyOnWriteArrayList<TargetRequest>()
        val gates = mutableMapOf<MessageTarget, CompletableDeferred<Unit>>()
        var found = true
        var failure: ApiFailure? = null
        var ignoreCancellation = false
        override suspend fun lookup(request: TargetRequest): TargetSnapshot {
            calls += request
            failure?.let { throw it }
            val result = when (val target = request.target) {
                is MessageTarget.RoomMessage -> TargetSnapshot.RoomMessage(request, rooms.context(target.roomId),
                    if (found) rooms.history(target.roomId, beforeTarget(target.id)) else MessagePage(emptyList(), null, false), rooms.pings(target.roomId))
                is MessageTarget.RoomPing -> TargetSnapshot.RoomPing(request, rooms.context(target.roomId), rooms.pings(target.roomId))
                is MessageTarget.DirectMessage -> TargetSnapshot.DirectMessage(request, directs.context(target.peerId),
                    if (found) directs.history(target.peerId, beforeTarget(target.id)) else DirectPage(emptyList(), null, false))
            }
            // Deliberately permit stale snapshots after cancellation to exercise the real actor's fences.
            gates[request.target]?.let { if (ignoreCancellation) withContext(NonCancellable) { it.await() } else it.await() }
            return result
        }
    }
}
