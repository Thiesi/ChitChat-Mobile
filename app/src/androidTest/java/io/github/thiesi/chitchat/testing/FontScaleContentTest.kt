package io.github.thiesi.chitchat.testing

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.core.app.ActivityScenario
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * #401 (TL condition 3): FontScaleTestActivity's content survives a configuration relaunch, composes once when there is
 * none, and never carries into a new launch. These rows drive `show` with their own callback, so they write no re-show
 * record of their own (an ordinary run must have none); the record itself is checked against a temporary folder.
 */
class FontScaleContentTest {
    @get:Rule val compose = createEmptyComposeRule()

    private class Reshow(val from: String, val to: String, val since: Long)

    private fun roots() = compose.onAllNodes(isRoot()).fetchSemanticsNodes(atLeastOneRootRequired = false).size
    private fun tagged(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes(atLeastOneRootRequired = false).size
    private fun instance(scenario: ActivityScenario<FontScaleTestActivity>): Int {
        var id = 0
        scenario.onActivity { id = System.identityHashCode(it) }
        return id
    }

    @Test fun aRelaunchAfterTheContentShowsItAgainOnTheNewInstance() {
        val reshows = mutableListOf<Reshow>()
        val setUps = mutableListOf<Int>()
        ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.show({ from, to, since -> reshows += Reshow(from, to, since) }, { setUps += System.identityHashCode(it) }) {
                    Box(Modifier.size(10.dp).testTag("held"))
                }
            }
            compose.waitForIdle()
            val before = instance(scenario)
            assertEquals("One root before the relaunch", 1, roots())
            scenario.recreate()
            compose.waitForIdle()
            assertNotEquals("recreate() replaced the instance", before, instance(scenario))
            assertEquals("Exactly one root after the relaunch", 1, roots())
            assertEquals("The content's tag is on the new instance", 1, tagged("held"))
            assertEquals("One re-show reported", 1, reshows.size)
            val reshow = reshows.single()
            assertEquals("FontScaleTestActivity@${Integer.toHexString(before)}", reshow.from)
            assertEquals("FontScaleTestActivity@${Integer.toHexString(instance(scenario))}", reshow.to)
            assertTrue("Elapsed since the content was shown: ${reshow.since}", reshow.since >= 0)
            assertEquals("The setup ran once on each instance", listOf(before, instance(scenario)), setUps)
        }
    }

    @Test fun withoutARelaunchTheContentComposesOnceOnTheOnlyInstance() {
        val reshows = mutableListOf<Reshow>()
        var entered = 0
        ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
            val only = instance(scenario)
            scenario.onActivity { activity ->
                activity.show({ from, to, since -> reshows += Reshow(from, to, since) }) {
                    DisposableEffect(Unit) { entered++; onDispose { } }
                    Box(Modifier.size(10.dp).testTag("held"))
                }
            }
            compose.waitForIdle()
            assertEquals("The same instance", only, instance(scenario))
            assertEquals("One root", 1, roots())
            assertEquals("Composed into the tree once", 1, entered)
            assertTrue("No re-show", reshows.isEmpty())
        }
    }

    @Test fun aRelaunchAfterClearContentShowsNothingAndReportsNoReshow() {
        val reshows = mutableListOf<Reshow>()
        ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.show({ from, to, since -> reshows += Reshow(from, to, since) }) { Box(Modifier.size(10.dp).testTag("held")) }
            }
            compose.waitForIdle()
            val before = instance(scenario)
            scenario.onActivity { it.clearContent() }
            compose.waitForIdle()
            assertEquals("The current instance keeps what it shows", 1, tagged("held"))
            scenario.recreate() // A test's own teardown relaunch.
            compose.waitForIdle()
            assertNotEquals("recreate() replaced the instance", before, instance(scenario))
            assertEquals("Nothing held, so nothing is shown again", 0, roots())
            assertTrue("No re-show reported", reshows.isEmpty())
        }
    }

    @Test fun aRelaunchBeforeAnyContentShowsNothingUntilTheTestShowsIt() {
        val reshows = mutableListOf<Reshow>()
        ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
            scenario.recreate()
            compose.waitForIdle()
            assertEquals("Nothing was held, so nothing is shown", 0, roots())
            scenario.onActivity { activity ->
                activity.show({ from, to, since -> reshows += Reshow(from, to, since) }) { Box(Modifier.size(10.dp).testTag("held")) }
            }
            compose.waitForIdle()
            assertEquals(1, roots())
            assertTrue("No re-show", reshows.isEmpty())
        }
    }

    @Test fun aNewLaunchStartsWithoutThePreviousContent() {
        ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> activity.show(null) { Box(Modifier.size(10.dp).testTag("first")) } }
            compose.waitForIdle()
            assertEquals(1, tagged("first"))
        }
        ActivityScenario.launch(FontScaleTestActivity::class.java).use {
            compose.waitForIdle()
            assertEquals("A finished activity's content isn't inherited", 0, roots())
        }
    }

    @Test fun theRecordIsOneAllowlistedLinePerReshowInTheTestsFile() {
        val folder = Files.createTempDirectory("ccm-reshow-row").toFile()
        try {
            val from = "FontScaleTestActivity@c54f93d"
            val to = "FontScaleTestActivity@bb80eb0"
            val line = "test=FontScaleContentTest.row from=$from to=$to sinceShownMs=19"
            assertEquals(line, FontScaleReshow.record("FontScaleContentTest.row", from, to, 19, folder))
            assertEquals(line, FontScaleReshow.record("FontScaleContentTest.row", from, to, 19, folder))
            assertEquals(listOf(line, line), File(folder, "FontScaleContentTest.row.txt").readLines())
            assertNull("A foreign test name", FontScaleReshow.record("not a test", from, to, 1, folder))
            assertNull("A foreign instance", FontScaleReshow.record("FontScaleContentTest.row", "Window@1", to, 1, folder))
            assertNull("A negative duration", FontScaleReshow.record("FontScaleContentTest.row", from, to, -1, folder))
            repeat(10) { FontScaleReshow.record("FontScaleContentTest.cap", from, to, 1, folder) }
            assertEquals("Capped per test", FontScaleReshow.MAX_LINES, File(folder, "FontScaleContentTest.cap.txt").readLines().size)
        } finally { folder.deleteRecursively() }
    }

    @Test fun theRecordNamesTheRunningTest() {
        ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
            var name = ""
            scenario.onActivity { name = FontScaleReshow.currentTest() }
            assertEquals("FontScaleContentTest.theRecordNamesTheRunningTest", name)
        }
    }
}
