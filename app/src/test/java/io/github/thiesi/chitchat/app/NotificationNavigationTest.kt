package io.github.thiesi.chitchat.app

import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.notifications.NotificationDestination
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.*
import io.github.thiesi.chitchat.feature.notifications.opensFor
import org.junit.Assert.*
import org.junit.Test

class NotificationNavigationTest {
    private val server = (ServerAddress.parse("https://chat.example.test:8443") as AddressResult.Valid).address
    private val session = SessionState(server = server, generation = 2, phase = SessionPhase.AUTHENTICATED,
        user = SessionUser(7, "Private fixture name", listOf("member"), 3, false))
    @Test fun restoredEntryCannotTransferToAnotherServerAccountGenerationVersionOrSignedOut() {
        assertTrue(matchesNotificationScope(session, 2, 7, 3, server.value))
        assertFalse(matchesNotificationScope(session, 3, 7, 3, server.value))
        assertFalse(matchesNotificationScope(session, 2, 8, 3, server.value))
        assertFalse(matchesNotificationScope(session, 2, 7, 4, server.value))
        assertFalse(matchesNotificationScope(session, 2, 7, 3, "https://other.example.test/"))
        assertFalse(matchesNotificationScope(session.copy(phase = SessionPhase.SIGNED_OUT), 2, 7, 3, server.value))
        assertTrue("A guest reads their own notices", matchesNotificationScope(session.copy(phase = SessionPhase.GUEST), 2, 7, 3, server.value))
    }
    @Test fun navigationRetainsOnlyEncodedNonSecretScopeAndRejectsAnonymousOrMissingServer() {
        assertEquals("notifications?generation=2&viewer=7&version=3&server=https%3A%2F%2Fchat.example.test%3A8443%2F", notificationRoute(session))
        assertNull(notificationRoute(session.copy(phase = SessionPhase.ANONYMOUS)))
        assertNull(notificationRoute(session.copy(server = null)))
        val guest = session.copy(phase = SessionPhase.GUEST, user = session.user!!.let { SessionUser(it.id, it.username, it.roles, it.sessionVersion, true) })
        assertEquals("A guest reads their own notices", notificationRoute(session), notificationRoute(guest))
    }
    @Test fun onlyAGuestCanOpenANoticeAboutCreatingAnAccount() {
        val member = session.user!!; val guest = SessionUser(7, "Guest", listOf("guest"), 1, true)
        assertTrue(opensFor(guest, NotificationDestination.Registration)); assertFalse(opensFor(member, NotificationDestination.Registration))
        assertFalse("Not to oneself", opensFor(member, NotificationDestination.Direct(7))); assertTrue(opensFor(member, NotificationDestination.Direct(8)))
        assertTrue(opensFor(guest, NotificationDestination.Room(42)))
    }
    @Test fun roomAndAccountDestinationsCarryTheOriginalEncodedOwnerWithoutNoticeContents() {
        val owner = "generation=2&viewer=7&version=3&server=https%3A%2F%2Fchat.example.test%3A8443%2F"
        assertEquals("notification-room/42?$owner", notificationRoomRoute(session, 42))
        assertEquals("notification-account?$owner", notificationAccountRoute(session))
        assertFalse(notificationAccountRoute(session)!!.contains("Private fixture name"))
        assertNull(notificationRoomRoute(session, 0)); assertNull(notificationRoomRoute(session, -1))
        assertNull(notificationRoomRoute(session.copy(phase = SessionPhase.SIGNED_OUT), 42))
        assertNull(notificationAccountRoute(session.copy(server = null)))
    }
}
