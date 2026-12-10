package io.github.thiesi.chitchat.core.realtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #432: only a different default network than the last available one is a change (a handover). */
class DefaultNetworkTrackerTest {
    @Test fun aDifferentNetworkIsAChangeAndTheSameOneIsNot() {
        val tracker = DefaultNetworkTracker("wifi")
        assertFalse("The same network again", tracker.available("wifi"))
        assertTrue("Wi-Fi to mobile", tracker.available("mobile"))
        assertFalse(tracker.available("mobile"))
        assertTrue("Back to Wi-Fi", tracker.available("wifi"))
    }

    @Test fun theFirstNetworkAfterNoneIsNotAChangeButAHandoverAcrossALossIs() {
        val none = DefaultNetworkTracker<String>(null)
        assertFalse("The first network is availability, not a change", none.available("wifi"))
        // A loss doesn't reset it: onLost isn't reported to the tracker, so wifi, lost, mobile still reads as a handover.
        assertTrue(none.available("mobile"))
    }
}
