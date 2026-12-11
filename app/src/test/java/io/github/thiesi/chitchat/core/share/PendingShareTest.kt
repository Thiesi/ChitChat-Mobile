package io.github.thiesi.chitchat.core.share

import io.github.thiesi.chitchat.core.media.PickedAttachmentRead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** One share at a time, offered once, and gone once it's placed, dropped or left behind (docs/milestones/share-in.md). */
class PendingShareTest {
    private val file = SharedFile { PickedAttachmentRead("photo.jpg", "image/jpeg") { error("Not read here") } }

    @Test fun aShareIsPlacedOnceWithBothPartsAndEndsWhenBothAreIn() {
        val shares = PendingShare()
        val content = SharedContent("Look", file)
        shares.offer(content)
        assertTrue(shares.place(content, ShareTarget.Room(4), withFile = true))
        assertNull(shares.state.value)
        assertFalse("Used once", shares.place(content, ShareTarget.Room(5), withFile = true))
        assertEquals(ShareTarget.Room(4), shares.placement.value!!.target)
        shares.textPlaced("Look".toCharArray().concatToString()) // Another text that only reads the same changes nothing.
        assertNotNull(shares.placement.value!!.text)
        shares.textPlaced(content.text!!)
        assertNull(shares.placement.value!!.text); assertSame(file, shares.placement.value!!.file)
        shares.filePlaced(file)
        assertNull(shares.placement.value)
    }

    @Test fun aNewerShareReplacesOneWithoutAPlaceAndOneThatIsStillGoingIn() {
        val shares = PendingShare()
        val first = SharedContent("First", null); val second = SharedContent("Second", null); val third = SharedContent("Third", null)
        shares.offer(first); shares.offer(second)
        assertFalse(shares.drop(first)); assertFalse(shares.place(first, ShareTarget.Person(8), true))
        assertTrue(shares.place(second, ShareTarget.Person(8), true))
        shares.offer(third)
        assertNull(shares.placement.value); assertSame(third, shares.state.value)
        shares.offer(null); assertSame("Nothing usable arrived: what waits stays", third, shares.state.value)
        assertTrue(shares.drop(third)); assertNull(shares.state.value)
    }

    @Test fun aGuestsShareGoesWithoutItsFileAndAFileAloneGoesNowhere() {
        val shares = PendingShare()
        val both = SharedContent("Look", file)
        shares.offer(both)
        assertTrue(shares.place(both, ShareTarget.Room(4), withFile = false)); assertNull(shares.placement.value!!.file)
        val alone = SharedContent(null, file)
        shares.offer(alone)
        assertFalse(shares.place(alone, ShareTarget.Room(4), withFile = false)); assertSame(alone, shares.state.value)
        val problem = SharedContent(null, null, SharedContent.Problem.TOO_LONG)
        shares.offer(problem)
        assertFalse(shares.place(problem, ShareTarget.Room(4), withFile = true))
    }

    @Test fun onlyTheCurrentPlacementIsAbandoned() {
        val shares = PendingShare()
        val first = SharedContent("First", null); val second = SharedContent("Second", null)
        shares.offer(first); shares.place(first, ShareTarget.Room(4), true); val old = shares.placement.value!!
        shares.offer(second); shares.place(second, ShareTarget.Room(4), true)
        shares.abandon(old); assertEquals("Second", shares.placement.value!!.text)
        shares.abandon(shares.placement.value!!); assertNull(shares.placement.value)
    }

    @Test fun aRoomAndAPersonWithTheSameNumberAreDifferentPlaces() {
        assertFalse(ShareTarget.Room(8) == ShareTarget.Person(8))
        assertTrue(ShareTarget.Person(8) == ShareTarget.Person(8))
    }

    @Test fun nothingSharedIsEverPrinted() {
        val content = SharedContent("a private text", file)
        assertEquals("SharedContent", content.toString())
        assertEquals("SharePlacement", SharePlacement(ShareTarget.Room(4), "a private text", file).toString())
    }

    @Test fun onlyAnotherAppsContentIsEverOpened() {
        val own = "de.networkxxiii.chitchat"
        assertTrue(sharedAddressAllowed("content", "media", own))
        assertTrue(sharedAddressAllowed("CONTENT", "0@media", own))
        assertTrue("Only the app's own names", sharedAddressAllowed("content", "de.networkxxiii.chitchatting.files", own))
        for ((scheme, authority) in listOf("file" to "", "file" to null, "https" to "example.org", "android.resource" to "media", null to null,
            "content" to null, "content" to "", "content" to own, "content" to "$own.files", "content" to "0@$own.files", "content" to "10@0@$own.files",
            "content" to "DE.NetworkXXIII.ChitChat.files")) assertFalse("$scheme $authority", sharedAddressAllowed(scheme, authority, own))
    }

    @Test fun theTextWinsOverTheTitleAndWhatIsWrittenStays() {
        assertEquals("https://example.org", sharedText(" https://example.org\n", "A page"))
        assertEquals("A page", sharedText("  ", "A page"))
        assertNull(sharedText(null, " ")); assertNull(sharedText("", null))
        assertEquals("Shared", draftWithShared("  ", "Shared"))
        assertEquals("Look at this:\nShared", draftWithShared("Look at this: ", "Shared"))
    }
}
