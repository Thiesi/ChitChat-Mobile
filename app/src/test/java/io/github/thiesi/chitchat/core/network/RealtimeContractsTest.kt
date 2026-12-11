package io.github.thiesi.chitchat.core.network

import io.github.thiesi.chitchat.core.realtime.RealtimeSignal
import org.junit.Assert.*
import org.junit.Test

class RealtimeContractsTest {
    private fun envelope(id: Long = 41, type: String = "rooms_changed", room: String = "null",
        actor: String = "7", payload: String = "{}", time: String = "2026-07-17 08:00:00+00") =
        """{"id":$id,"type":"$type","room_id":$room,"actor_user_id":$actor,"payload":$payload,"created_at":"$time"}"""
    private fun event(data: String = envelope(), id: String? = "41", type: String? = "rooms_changed") =
        (decodeRealtimeSignal(id, type, data) as RealtimeSignal.Event).value
    private fun rejected(data: String, id: String? = "41", type: String? = "rooms_changed") {
        assertEquals(FailureKind.INCOMPATIBLE,
            assertThrows(ApiFailure::class.java) { decodeRealtimeSignal(id, type, data) }.kind)
    }
    /** #431: a stored event that fails validation but has a valid frame position is skipped at that position. */
    private fun skipped(data: String, id: String = "41", type: String? = "rooms_changed", position: Long = id.toLong()) =
        assertEquals(position, (decodeRealtimeSignal(id, type, data) as RealtimeSignal.Skipped).position)

    @Test fun validatesEnvelopeAndPreservesGappedIdsAndCanonicalTime() {
        val value = event()
        assertEquals(41L, value.id); assertTrue(value.known); assertNull(value.roomId)
        assertEquals("2026-07-17T08:00:00Z", value.createdAt.toString())
        assertEquals(999L, event(envelope(999), "999").id)
    }
    /** Settled resume (v3.10.0): the frame id is a resume position, independent of data.id. */
    @Test fun theFrameIdIsAPositionThatMayDifferFromTheEventIdAndMayBeZero() {
        val lower = event(envelope(41), "17")
        assertEquals(41L, lower.id); assertEquals(17L, lower.position)
        assertEquals(0L, event(envelope(41), "0").position)
        assertEquals(41L, event(envelope(41), "41").position)
        assertEquals(9_223_372_036_854_775_807L, event(envelope(41), "9223372036854775807").position)
    }
    @Test fun phpEmptyArrayRoomSignalAndDocumentedObjectBothWork() {
        assertTrue(event(envelope(payload = "[]")).payload.isEmpty())
        assertTrue(event().payload.isEmpty())
        skipped(envelope(payload = "[1]")); skipped(envelope(payload = "null"))
        skipped(envelope(type = "presence_changed", room = "42", payload = "[]"), type = "presence_changed")
    }
    @Test fun inheritedIdDoesNotHideUnnumberedForcedLogout() {
        for (id in listOf(null, "41")) assertSame(RealtimeSignal.SessionInvalidated,
            decodeRealtimeSignal(id, "forced_logout", """{"reason":"session_invalidated"}"""))
    }
    /** #431: removing this phone under signed-in sessions sends session_revoked (v3.22.1); any reason ends the session. */
    @Test fun everyUnnumberedForcedLogoutEndsTheSessionWhateverItsReason() {
        for (id in listOf(null, "41")) assertSame(RealtimeSignal.SignedOutElsewhere,
            decodeRealtimeSignal(id, "forced_logout", """{"reason":"session_revoked"}"""))
        for (data in listOf("{}", """{"reason":42}""", """{"reason":"future_reason"}"""))
            for (id in listOf(null, "41")) assertSame(data, RealtimeSignal.SessionInvalidated, decodeRealtimeSignal(id, "forced_logout", data))
        assertTrue("A numbered one is still the persistent event", event(envelope(type = "forced_logout"), type = "forced_logout")
            .invalidatesSession(3))
    }
    @Test fun persistentLogoutVersionDoesNotKillAFreshlyReauthenticatedSession() {
        val value = event(envelope(type = "forced_logout", payload = """{"session_version":3,"reason":"Private fixture"}"""),
            type = "forced_logout")
        assertTrue(value.invalidatesSession(2)); assertFalse(value.invalidatesSession(3)); assertFalse(value.invalidatesSession(4))
        assertTrue(event(envelope(type = "forced_logout"), type = "forced_logout").invalidatesSession(3))
        // #431 (a): a malformed version is skipped like any malformed event, never a sign-out a replay would repeat.
        for (version in listOf("0", "-1", "\"3\"", "null", "3.5")) skipped(
            envelope(type = "forced_logout", payload = """{"session_version":$version}"""), type = "forced_logout")
        assertFalse(value.toString().contains("Private fixture"))
    }
    @Test fun unknownTypeIsExplicitAndNeverMistakenForAnAppliedMessage() {
        val value = event(envelope(type = "future_notice", payload = """{"private":"content"}"""), type = "future_notice")
        assertFalse(value.known); assertEquals("future_notice", value.type)
        assertFalse(value.toString().contains("content"))
        assertFalse(event(envelope(type = "Future.Notice"), type = "Future.Notice").known)
    }
    @Test fun streamErrorControlsRequireReconnectNotAnAcknowledgedEvent() {
        for (code in listOf("stream_error", "internal_error")) {
            val error = assertThrows(ApiFailure::class.java) {
                decodeRealtimeSignal("41", "error", """{"code":"$code"}""")
            }
            assertEquals(FailureKind.NETWORK, error.kind); assertEquals(code, error.code)
        }
    }
    /** #431 (b): an unknown code reconnects like a known one (NETWORK), and only a known code is kept. */
    @Test fun anUnknownStreamErrorCodeReconnectsAndKeepsNoCode() {
        for (data in listOf("""{"code":"unknown"}""", """{"code":42}""", "{}")) {
            val error = assertThrows(ApiFailure::class.java) { decodeRealtimeSignal("41", "error", data) }
            assertEquals(FailureKind.NETWORK, error.kind); assertNull(error.code)
        }
    }
    /** #431: with a valid frame position these are skipped at it; without one there is nothing to move past. */
    @Test fun mismatchedIdsTypesRoomActorAndTimestampAreSkippedAtTheirPosition() {
        skipped(envelope(id = 0)); skipped(envelope(), type = "ping")
        skipped(envelope(room = "0")); skipped(envelope(actor = "0")); skipped(envelope(time = "no offset"))
        skipped(envelope(type = "room_message"), type = "room_message")
        skipped(envelope(type = "global_broadcast", room = "42"), type = "global_broadcast")
        skipped(envelope().replace("\"actor_user_id\":7,", ""))
        skipped(envelope(payload = "[1]")); skipped("invalid private fixture"); skipped("[]")
        skipped(envelope(id = 0), id = "0", position = 0); skipped(envelope(id = 0), id = "9223372036854775807")
    }
    @Test fun withoutAValidFramePositionAMalformedFrameStaysTerminal() {
        for (id in listOf(null, "", "-1", "1e1", "4.2", " 41", "9223372036854775808")) {
            rejected(envelope(), id); rejected(envelope(id = 0), id); rejected("invalid private fixture", id)
        }
    }
    /** #431: the reader has already buffered an oversized frame, so it stays terminal even with a valid position. */
    @Test fun eventByteBudgetAppliesBeforeDeserializationIncludingMultibytePayloads() {
        rejected("x".repeat(1_048_577))
        rejected(envelope(payload = """{"body":"${"€".repeat(360_000)}"}"""))
        rejected("x".repeat(1_048_577), type = "forced_logout")
    }
}
