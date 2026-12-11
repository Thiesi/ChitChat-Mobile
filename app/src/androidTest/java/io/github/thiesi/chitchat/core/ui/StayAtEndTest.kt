package io.github.thiesi.chitchat.core.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The messages' list when the keyboard, a reply or a notice takes space from its lower end. */
class StayAtEndTest {
    @get:Rule val compose = createComposeRule()
    private val timeline = LazyListState()
    private var room by mutableStateOf(400.dp)

    private fun show() = compose.setContent {
        StayAtEnd(timeline)
        LazyColumn(Modifier.height(room), timeline) { items(30) { Box(Modifier.requiredHeight(50.dp)) { Text("Message $it") } } }
    }

    @Test fun aListAtItsEndStaysThereThroughEveryStep() {
        show()
        compose.runOnIdle { runBlocking { timeline.scrollToItem(29) } }
        compose.runOnIdle { assertFalse(timeline.canScrollForward) }
        for (step in listOf(380.dp, 300.dp, 160.dp)) {
            room = step
            compose.runOnIdle { assertFalse("At the end at $step", timeline.canScrollForward) }
        }
    }

    @Test fun anywhereElseWhatIsBeingReadKeepsItsPlace() {
        show()
        compose.runOnIdle { runBlocking { timeline.scrollToItem(10, 7) } }
        room = 160.dp
        compose.runOnIdle {
            assertEquals(10 to 7, timeline.firstVisibleItemIndex to timeline.firstVisibleItemScrollOffset)
            assertTrue(timeline.canScrollForward)
        }
    }
}
