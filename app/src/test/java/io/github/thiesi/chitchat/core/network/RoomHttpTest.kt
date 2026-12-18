package io.github.thiesi.chitchat.core.network

import io.github.thiesi.chitchat.core.rooms.CreateRoom
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class RoomHttpTest {
    private lateinit var server: MockWebServer
    private lateinit var api: SessionHttp
    private val csrf = "a".repeat(64)
    @Before fun start() {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        server = MockWebServer().apply { useHttps(tls.sslSocketFactory()); start() }
        val address = (ServerAddress.parse(server.url("/").toString()) as AddressResult.Valid).address
        api = SessionHttp(address, OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build())
    }
    @After fun stop() { api.close(); server.close() }
    private fun json(body: String, status: Int = 200) = MockResponse.Builder().code(status)
        .addHeader("Content-Type", "application/json").body(body).build()
    private fun room(role: String = "null", id: Long = 42) = """{"id":$id,"key":"general","name":"General","info_line":"Fixture","visibility":"public","minimum_age":0,"inactivity_timeout_seconds":0,"created_by":7,"member_role":$role,"invited":false,"guest_access":"none"}"""
    private suspend fun failure(action: suspend () -> Unit): ApiFailure {
        try { action(); error("Expected room failure") } catch (failure: ApiFailure) { return failure }
    }

    @Test fun listPreservesMembershipInvitationsAndCappedUnreadWithoutGuessingEnvelopes() = runTest {
        val joined = room("\"member\"").dropLast(1) + """, "unread_count":100,"last_read_message_id":80,"muted":null,"future_field":true}"""
        server.enqueue(json("""{"rooms":[$joined,${room(id = 43).replace("\"invited\":false", "\"invited\":true")}]}"""))
        val rooms = api.rooms()
        assertEquals(2, rooms.size); assertTrue(rooms[0].isMember); assertEquals(100, rooms[0].unreadCount)
        assertEquals(80L, rooms[0].lastReadMessageId); assertTrue(rooms[1].invited); assertFalse(rooms[1].isMember)
        assertEquals("/api/v1/rooms/list.php", server.takeRequest().url.encodedPath)
    }

    // Ownership transfer (v3.10.0, #273/#302): protocol only.
    private fun member(id: Long, role: String, flag: String? = "false") =
        """{"id":$id,"username":"Fixture $id","role":"$role","joined_at":"2026-11-01T00:00:00+00:00","active_connections":0""" +
            (if (flag == null) "" else ""","can_transfer_ownership":$flag""") + "}"
    private fun snapshot(vararg members: String, roomId: Long = 42) =
        """{"room":{"id":$roomId,"key":"general","can_take_ownership":false},"members":[${members.joinToString(",")}],"invitations":[{"id":99,"username":"Invited fixture","invited_by":7,"invited_by_username":"Owner","created_at":"2026-11-01T00:00:00+00:00"}]}"""

    @Test fun transferSnapshotKeepsOnlyFlaggedCandidatesAndTheOwner() = runTest {
        server.enqueue(json(snapshot(member(7, "owner"), member(8, "moderator", "true"), member(9, "member", "false"),
            member(10, "member", null), member(11, "member", "true"), member(12, "member", "null"))))
        val result = api.roomTransferSnapshot(42)
        assertEquals(42L, result.roomId); assertEquals(7L, result.owner?.id)
        assertEquals("Only flagged rows; false or missing are never offered", listOf(8L, 11L), result.candidates.map { it.id })
        assertEquals("moderator", result.candidates.first().role)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/v1/admin/rooms/snapshot.php?room_id=42", request.url.encodedPath + "?" + request.url.encodedQuery)
        assertNull(request.headers["X-CSRF-Token"])
    }

    // Manage room (v3.10.0): the same snapshot for its members, invitations and settings, then one POST per change.
    private fun managed(members: String = member(7, "owner"), id: Long = 42, invitations: String =
        """{"id":99,"username":"Invited fixture","invited_by":7,"invited_by_username":"Owner","created_at":"2026-11-01 10:00:00+00"}""") =
        """{"room":${room("\"owner\"", id)},"members":[$members],"invitations":[$invitations]}"""

    @Test fun theManagementSnapshotKeepsMembersInvitationsAndTheRoom() = runTest {
        server.enqueue(json(managed(listOf(member(7, "owner"), member(8, "moderator").replace("\"active_connections\":0", "\"active_connections\":2"),
            member(9, "member").replace("2026-11-01T00:00:00+00:00", "soon")).joinToString(","))))
        val result = api.roomSnapshot(42)
        assertEquals("General", result.room.name)
        assertEquals(listOf("owner", "moderator", "member"), result.members.map { it.role })
        assertEquals(listOf(false, true, false), result.members.map { it.here })
        assertEquals(java.time.Instant.parse("2026-11-01T00:00:00Z"), result.members.first().joinedAt)
        assertNull("A date that can't be read is left out", result.members.last().joinedAt)
        assertEquals("Owner", result.invitations.single().invitedBy)
        assertEquals("The database's own form", java.time.Instant.parse("2026-11-01T10:00:00Z"), result.invitations.single().at)
        val request = server.takeRequest()
        assertEquals("GET", request.method); assertEquals("room_id=42", request.url.encodedQuery)
        for (body in listOf(managed(id = 43), managed(member(7, "owner") + "," + member(8, "owner")), managed(member(8, "guest")),
            managed(member(7, "owner") + "," + member(7, "member")), managed(member(0, "member")))) {
            server.enqueue(json(body)); assertEquals(body, FailureKind.INCOMPATIBLE, failure { api.roomSnapshot(42) }.kind); server.takeRequest()
        }
    }

    @Test fun eachRoomChangeIsOnePostWithItsOwnAnswer() = runTest {
        suspend fun sent(answer: String, path: String, body: String, action: suspend () -> Unit) {
            server.enqueue(json(answer)); action()
            val request = server.takeRequest()
            assertEquals("POST", request.method); assertEquals("/api/v1/$path", request.url.encodedPath)
            assertEquals(csrf, request.headers["X-CSRF-Token"]); assertEquals(body, request.body!!.utf8())
        }
        val settings = io.github.thiesi.chitchat.core.rooms.RoomSettings(" Lounge ", " Tea ", "private", 0, 0, "none")
        sent("""{"room":${room("\"owner\"")}}""", "rooms/update.php",
            """{"room_id":42,"name":"Lounge","info_line":"Tea","visibility":"private","minimum_age":0,"inactivity_timeout_seconds":0,"guest_access":"none"}""") {
            assertEquals(42L, api.updateRoom(42, settings, csrf).id) }
        sent("""{"status":"role_updated"}""", "rooms/role.php", """{"room_id":42,"target_user_id":8,"role":"moderator"}""") { api.setRoomRole(42, 8, "moderator", csrf) }
        sent("""{"status":"member_removed"}""", "admin/rooms/remove-member.php", """{"room_id":42,"target_user_id":8,"announce":false}""") { api.removeRoomMember(42, 8, false, csrf) }
        sent("""{"status":"invited"}""", "rooms/invite.php", """{"room_id":42,"target_user_id":8}""") { api.inviteToRoom(42, 8, csrf) }
        sent("""{"status":"invitation_revoked"}""", "admin/rooms/revoke-invitation.php", """{"room_id":42,"target_user_id":8}""") { api.withdrawRoomInvitation(42, 8, csrf) }
        server.enqueue(json("""{"status":"member_removed"}"""))
        assertEquals("Another answer proves nothing", FailureKind.INCOMPATIBLE, failure { api.inviteToRoom(42, 8, csrf) }.kind)
        server.enqueue(json("""{"error":{"code":"already_a_member","message":"x"}}""", 409))
        assertEquals("already_a_member", failure { api.inviteToRoom(42, 8, csrf) }.code)
        val before = server.requestCount
        assertEquals("guest_access_scope", failure { api.updateRoom(42, settings.copy(guestAccess = "read"), csrf) }.code)
        assertEquals("Nothing the server would refuse is sent", before, server.requestCount)
    }

    @Test fun peopleToInviteAreLookedUpByTheStartOfAName() = runTest {
        server.enqueue(json("""{"users":[{"id":8,"username":"Anna"},{"id":9,"username":"Anneke"}]}"""))
        assertEquals(listOf("Anna", "Anneke"), api.roomCandidates(42, "ann", csrf).map { it.username })
        val request = server.takeRequest()
        assertEquals("/api/v1/admin/rooms/search-users.php", request.url.encodedPath)
        assertEquals("room_id=42&search=ann&limit=20", request.url.encodedQuery)
        server.enqueue(json("""{"users":[{"id":8,"username":"Anna"},{"id":8,"username":"Anna"}]}"""))
        assertEquals(FailureKind.INCOMPATIBLE, failure { api.roomCandidates(42, "ann", csrf) }.kind)
        for (name in listOf("a", "a b", "a&limit=100", "ä".repeat(3), "a".repeat(33))) assertFalse(name, io.github.thiesi.chitchat.core.rooms.validRoomPersonSearch(name))
    }

    @Test fun malformedTransferSnapshotsAreIncompatible() = runTest {
        for (body in listOf(snapshot(member(7, "owner"), roomId = 43),                       // another room
            snapshot(member(7, "owner"), member(7, "member")),                               // duplicate id
            snapshot(member(7, "owner"), member(8, "owner")),                                // two owners
            snapshot(member(7, "owner", "true")),                                            // the owner offered
            snapshot(member(8, "guest")),                                                    // unknown role
            snapshot(member(8, "member", "\"true\"")),                                     // quoted Boolean
            snapshot(member(0, "member")))) {                                                // non-positive id
            server.enqueue(json(body))
            assertEquals(body, FailureKind.INCOMPATIBLE, failure { api.roomTransferSnapshot(42) }.kind)
        }
    }

    @Test fun transferPostsOnceWithCsrfAndReturnsTheRoomAsTheActorSeesIt() = runTest {
        server.enqueue(json("""{"room":${room("\"moderator\"")}}"""))
        assertEquals("moderator", api.transferRoomOwnership(42, 17, csrf).memberRole)
        val request = server.takeRequest()
        assertEquals("POST", request.method); assertEquals("/api/v1/rooms/transfer-ownership.php", request.url.encodedPath)
        assertEquals(csrf, request.headers["X-CSRF-Token"])
        assertEquals("""{"room_id":42,"target_user_id":17}""", request.body!!.utf8())
        server.enqueue(json("""{"room":${room(id = 43)}}"""))
        assertEquals(FailureKind.INCOMPATIBLE, failure { api.transferRoomOwnership(42, 17, csrf) }.kind)
    }

    @Test fun everyTransferRefusalStaysTypedAndIsNeverResent() = runTest {
        val outcomes = listOf(403 to "step_up_required", 403 to "forbidden", 404 to "room_not_found",
            404 to "membership_not_found", 409 to "already_owner", 409 to "transfer_target_not_eligible", 409 to "ownership_changed")
        for ((status, code) in outcomes) {
            server.enqueue(json("""{"error":{"code":"$code","message":"Private fixture"}}""", status))
            val refused = failure { api.transferRoomOwnership(42, 17, csrf) }
            assertEquals(status, refused.status); assertEquals(code, refused.code)
            assertFalse(refused.toString().contains("Private fixture"))
        }
        assertEquals("One request per attempt, no replay", outcomes.size, server.requestCount)
    }

    @Test fun detailUsesExactNumericIdAndAllowsNullMemberRole() = runTest {
        server.enqueue(json("""{"room":${room()}}"""))
        assertFalse(api.room(42).isMember)
        val request = server.takeRequest()
        assertEquals("GET", request.method); assertEquals("/api/v1/rooms/detail.php?room_id=42", request.url.encodedPath + "?" + request.url.encodedQuery)
        assertNull(request.headers["X-CSRF-Token"])
    }

    @Test fun existingMetadataDoesNotUseNewRoomInputLimits() = runTest {
        val existing = room().replace("\"key\":\"general\"", "\"key\":\"xy\"")
            .replace("\"name\":\"General\"", "\"name\":\"${"n".repeat(121)}\"")
            .replace("\"info_line\":\"Fixture\"", "\"info_line\":\"${"i".repeat(256)}\"")
        server.enqueue(json("""{"rooms":[$existing,${room(id = 43)}]}"""))
        val rooms = api.rooms()
        assertEquals(2, rooms.size); assertEquals("xy", rooms[0].key)
        assertEquals(121, rooms[0].name.length); assertEquals(256, rooms[0].infoLine.length)
        server.enqueue(json("""{"room":$existing}"""))
        assertEquals("xy", api.room(42).key)
        assertEquals("invalid_room_key", failure {
            api.createRoom(CreateRoom("xy", "General", "", "public", 0, 0, "none"), csrf, 7)
        }.code)
        assertEquals(2, server.requestCount)
    }

    @Test fun membershipPostsUseExistingCsrfAndRequireDocumentedSuccess() = runTest {
        server.enqueue(json("""{"room":${room("\"member\"")}}"""))
        assertTrue(api.joinRoom(42, csrf).isMember)
        val join = server.takeRequest()
        assertEquals("/api/v1/rooms/join.php", join.url.encodedPath)
        assertEquals(csrf, join.headers["X-CSRF-Token"]); assertEquals("""{"room_id":42}""", join.body!!.utf8())
        server.enqueue(json("""{"status":"left"}""")); api.leaveRoom(42, csrf)
        val leave = server.takeRequest()
        assertEquals("POST", leave.method); assertEquals("/api/v1/rooms/leave.php", leave.url.encodedPath)
        assertEquals(csrf, leave.headers["X-CSRF-Token"])
    }

    @Test fun creationNormalizesLikeBackendAndRequires201OwnedByCurrentAccount() = runTest {
        server.enqueue(json("""{"room":${room("\"owner\"")}}""", 201))
        val created = api.createRoom(CreateRoom(" GENERAL ", " General ", " Fixture ", "public", 0, 0, "none"), csrf, 7)
        assertEquals("owner", created.memberRole)
        val request = server.takeRequest()
        assertEquals("/api/v1/rooms/create.php", request.url.encodedPath)
        assertEquals("""{"key":"general","name":"General","info_line":"Fixture","visibility":"public","minimum_age":0,"inactivity_timeout_seconds":0,"guest_access":"none"}""", request.body!!.utf8())
        for ((body, status) in listOf(room("\"owner\"") to 200, room("\"member\"") to 201,
            room("\"owner\"").replace("\"created_by\":7", "\"created_by\":8") to 201)) {
            server.enqueue(json("""{"room":$body}""", status))
            assertEquals(FailureKind.INCOMPATIBLE, failure { api.createRoom(CreateRoom("general", "General", "", "public", 0, 0, "none"), csrf, 7) }.kind)
        }
    }

    @Test fun invalidCreationNeverReachesNetwork() = runTest {
        assertEquals("guest_access_scope", failure { api.createRoom(CreateRoom("general", "General", "", "private", 0, 0, "read"), csrf, 7) }.code)
        assertEquals(0, server.requestCount)
    }

    @Test fun creationPreservesHttpErrorsBeforeCheckingSuccessful201WithoutReplay() = runTest {
        val errors = listOf("unauthenticated" to 401, "forbidden" to 403, "csrf_failed" to 403,
            "fixture_conflict" to 409, "fixture_validation" to 422, "rate_limited" to 429)
        for ((code, status) in errors) {
            server.enqueue(MockResponse.Builder().code(status).addHeader("Content-Type", "application/json")
                .addHeader("Retry-After", "30").body("""{"error":{"code":"$code","message":"private fixture detail"}}""").build())
            val failure = failure { api.createRoom(CreateRoom("general", "General", "", "public", 0, 0, "none"), csrf, 7) }
            assertEquals(FailureKind.HTTP, failure.kind)
            assertEquals(status, failure.status); assertEquals(code, failure.code)
            assertEquals(30L, failure.retryAfterSeconds)
            assertFalse(failure.toString().contains("private fixture detail"))
            val request = server.takeRequest()
            assertEquals("/api/v1/rooms/create.php", request.url.encodedPath)
            assertEquals("POST", request.method); assertEquals(csrf, request.headers["X-CSRF-Token"])
        }
        assertEquals(errors.size, server.requestCount)
    }

    @Test fun metadataSchemaFailsClosedWithoutReplayingMutations() = runTest {
        val invalidRooms = listOf(room(id = 0), room(id = 43), room().replace("\"member_role\":null,", ""),
            room().replace("\"visibility\":\"public\"", "\"visibility\":\"future\""),
            room().replace("\"guest_access\":\"none\"", "\"guest_access\":\"future\""),
            room().replace("\"minimum_age\":0", "\"minimum_age\":-1"),
            room().replace("\"inactivity_timeout_seconds\":0", "\"inactivity_timeout_seconds\":-1"),
            room().dropLast(1) + """, "unread_count":-1}""")
        for (body in invalidRooms) {
            server.enqueue(json("""{"room":$body}"""))
            assertEquals(FailureKind.INCOMPATIBLE, failure { api.room(42) }.kind)
        }
        server.enqueue(json("""{"rooms":[${room()},${room()}]}"""))
        assertEquals(FailureKind.INCOMPATIBLE, failure { api.rooms() }.kind)
        server.enqueue(json("""{"room":${room()}}"""))
        assertEquals(FailureKind.INCOMPATIBLE, failure { api.joinRoom(42, csrf) }.kind)
        server.enqueue(json("""{"status":"ok"}"""))
        assertEquals(FailureKind.INCOMPATIBLE, failure { api.leaveRoom(42, csrf) }.kind)
        assertEquals(invalidRooms.size + 3, server.requestCount)
    }

    @Test fun authorizationAndRateErrorsRemainExplicitAndNeverRetryThePost() = runTest {
        for ((code, status) in listOf("birth_date_required" to 403, "minimum_age_not_met" to 403,
            "invitation_required" to 403, "owner_cannot_leave" to 409, "not_a_member" to 409,
            "room_not_found" to 404, "csrf_failed" to 403, "rate_limited" to 429)) {
            server.enqueue(json("""{"error":{"code":"$code","message":"private fixture detail"}}""", status))
            val failure = failure { api.leaveRoom(42, csrf) }
            assertEquals(code, failure.code); assertEquals(status, failure.status)
            assertFalse(failure.toString().contains("private fixture detail"))
        }
        assertEquals(8, server.requestCount)
    }
}
