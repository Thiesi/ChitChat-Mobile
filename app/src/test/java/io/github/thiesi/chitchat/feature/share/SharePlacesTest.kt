package io.github.thiesi.chitchat.feature.share

import io.github.thiesi.chitchat.app.shareTargetOf
import io.github.thiesi.chitchat.core.conversation.MessagePerson
import io.github.thiesi.chitchat.core.direct.DirectConversation
import io.github.thiesi.chitchat.core.direct.DirectPreview
import io.github.thiesi.chitchat.core.direct.DirectRelationship
import io.github.thiesi.chitchat.core.media.PickedAttachmentRead
import io.github.thiesi.chitchat.core.rooms.RoomInfo
import io.github.thiesi.chitchat.core.share.ShareTarget
import io.github.thiesi.chitchat.core.share.SharedContent
import io.github.thiesi.chitchat.core.share.SharedFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharePlacesTest {
    private fun room(id: Long, role: String?, guests: String = "none") = RoomInfo(id, "room$id", "Room $id", "", "public", 0, 0, 9, role, false, guests)
    private fun person(id: Long, name: String?, available: Boolean? = null, relationship: DirectRelationship? = null) =
        DirectConversation(MessagePerson(id, name), DirectPreview(1, "Hello", "2026-10-20T12:00:00Z", false, false, null, null), 0, available, relationship)

    @Test fun onlyRoomsOneCanWriteIn() {
        val rooms = listOf(room(1, "member"), room(2, null), room(3, "member", "read"), room(4, "member", "write"))
        assertEquals(listOf(1L, 3L, 4L), shareRooms(rooms, guest = false).map { it.id })
        assertEquals(listOf(4L), shareRooms(rooms, guest = true).map { it.id })
    }

    @Test fun peopleWhoCannotBeWrittenToAreLeftOutOnlyWhenTheServerSaidSo() {
        val people = listOf(person(1, "Mara"), person(2, "Otis", available = false), person(3, "Pia", relationship = DirectRelationship(true, false)),
            person(4, "Ruben", available = true, relationship = DirectRelationship(false, true)), person(5, null))
        assertEquals(listOf(1L, 4L), sharePeople(people).map { it.peer.id })
    }

    @Test fun aGuestCanShareTextButNoFile() {
        val file = SharedFile { PickedAttachmentRead("photo.jpg", null) { error("Not read here") } }
        assertTrue(shareUsable(SharedContent(null, file), guest = false))
        assertFalse(shareUsable(SharedContent(null, file), guest = true))
        assertTrue(shareUsable(SharedContent("Look", file), guest = true))
        assertFalse(shareUsable(SharedContent(null, null, SharedContent.Problem.UNREADABLE), guest = false))
    }

    @Test fun aDestinationsConversation() {
        assertEquals(ShareTarget.Room(4), shareTargetOf("conversation/{roomId}", 4, -1))
        assertNull(shareTargetOf("rooms", -1, -1)); assertNull(shareTargetOf("share", -1, -1)); assertNull(shareTargetOf(null, null, null))
    }
}
