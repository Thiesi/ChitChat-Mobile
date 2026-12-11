package io.github.thiesi.chitchat.core.rooms

import io.github.thiesi.chitchat.core.network.apiJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RoomListFieldsTest {
    private fun room(extra: String) = apiJson.decodeFromString<RoomInfo>("""{"id":42,"key":"lounge","name":"Lounge",
        "info_line":"","visibility":"public","minimum_age":0,"inactivity_timeout_seconds":0,"created_by":7,
        "member_role":"member","invited":false,"guest_access":"none"$extra}""")

    @Test fun presenceRecencyAndMentionsAreReadAndStayUnknownWhenAbsentOrNull() {
        val known = room(""","active_count":4,"last_activity_at":"2026-11-08T10:00:00+00:00","unread_mention_count":1""")
        assertEquals(4, known.activeCount); assertEquals("2026-11-08T10:00:00+00:00", known.lastActivityAt)
        assertEquals(1, known.unreadMentionCount)
        for (unknown in listOf(room(""), room(""","active_count":null,"last_activity_at":null,"unread_mention_count":null"""))) {
            assertNull(unknown.activeCount); assertNull(unknown.lastActivityAt); assertNull(unknown.unreadMentionCount)
        }
        assertEquals("Nobody else is a fact, not unknown", 0, room(""","active_count":0""").activeCount)
    }
}
