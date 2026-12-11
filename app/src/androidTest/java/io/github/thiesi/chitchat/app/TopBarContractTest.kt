package io.github.thiesi.chitchat.app

import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.policies.PolicyDocumentName
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.showContent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * P-222 (#459): every top-bar title is at most two lines, never ellipsized, never broken mid-word, with its full text
 * read once as a heading, and the bar grows to fit. Back and the actions stay centred on the title's first line with a
 * 48dp hit target where they're drawn.
 *
 * Rendered on CI's screen, 320×640dp: stricter than P-222's 360dp, since a narrower line can only add breaks (PL, TL).
 * Every route in [BAR_ROUTES] (BarRoutesTest keeps it equal to the nav graph) goes through the shell's own [ShellTopBar],
 * a tab route both as its root and pushed, and every policy document through Guidelines' [DocumentBar].
 *
 * The first-line check is also the guard for the Material 1.4.0 measure order [onBarFirstLine] relies on: an upgrade
 * that places the slots before measuring the title fails it. The first-frame row checks the frame drawn right after a
 * 2.0 relaunch with the clock paused, and the frames right after a title wraps and unwraps, not only a settled bar.
 */
class TopBarContractTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @After fun reset() { FontScaleTestActivity.requestedFontScale = 1f }

    private class Case(val route: String?, val tabRoot: Boolean, val document: PolicyDocumentName? = null) {
        override fun toString() = document?.let { "document $it" } ?: "$route${if (tabRoot) " (root)" else ""}"
    }

    private val cases = BAR_ROUTES.flatMap { route ->
        if (tabOf(route) != null) listOf(Case(route, true), Case(route, false)) else listOf(Case(route, false))
    } + PolicyDocumentName.entries.map { Case(null, false, it) }

    /** The PL's capture scenes (7566460083), light, at default and 2.0. */
    private val scenes = listOf(
        "privacy-security" to Case("account", false),
        "notification-settings" to Case("notification_settings", false),
        "licences" to Case(BAR_ROUTES.single { it == "licences" }, false),
        "search" to Case(BAR_ROUTES.single { it.startsWith("message-search") }, false),
        "rooms-root" to Case(ROOMS_ROUTE, true),
        "direct-root" to Case(DIRECT_INBOX_ROUTE, true),
        "activity-root" to Case(NOTIFICATIONS_ROUTE, true),
    )

    @Composable private fun Bar(case: Case) = Box(Modifier.testTag("bar")) {
        val document = case.document
        if (document != null) DocumentBar(document, "document_back") {}
        else ShellTopBar(case.route, case.tabRoot,
            // The actions production shows: Search on the Rooms and Direct roots, Settings on the signed-out home bar.
            search = if (case.tabRoot && (case.route == ROOMS_ROUTE || case.route == DIRECT_INBOX_ROUTE)) { {} } else null,
            settings = if (case.route == HOME_ROUTE) { {} } else null, onBack = {})
    }

    private fun host(fontScale: Float, first: Case, block: (ActivityScenario<FontScaleTestActivity>, MutableState<Case>) -> Unit) {
        FontScaleTestActivity.requestedFontScale = fontScale
        val case = mutableStateOf(first)
        ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
            scenario.onActivity { it.showContent { Content(case) } }
            compose.waitForIdle()
            block(scenario, case)
        }
    }

    @Composable private fun Content(case: MutableState<Case>) = ChitChatTheme(dark = false) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Column { Bar(case.value) } }
    }

    private fun title(case: Case) = case.document?.let { io.github.thiesi.chitchat.feature.policies.policyBarTitle(it) }
        ?: barTitleFor(case.route, case.tabRoot)

    private fun node(tag: String): SemanticsNode = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
    private fun present(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun centreY(node: SemanticsNode) = node.positionInRoot.y + node.size.height / 2f
    private fun layout(node: SemanticsNode): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }

    /** Every P-222 condition for the bar currently shown. */
    private fun assertContract(case: Case, scale: Float) {
        val what = "$case at $scale"
        val minTarget = 48 * context.resources.displayMetrics.density - 0.5f
        val bar = node("bar")
        val headings = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and hasAnyAncestor(hasTestTag("bar")),
            useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals("$what: the title is read once, as a heading", 1, headings.size)
        val firstLineCentre: Float
        if (title(case) == R.string.app_name) {
            val wordmark = node("bar_wordmark")
            assertEquals("$what: the wordmark is one line", 1, layout(wordmark).lineCount)
            firstLineCentre = centreY(wordmark)
        } else {
            val title = node("bar_title")
            val full = context.getString(title(case))
            assertEquals("$what: the full text", full, title.config[SemanticsProperties.Text].joinToString("") { it.text })
            val result = layout(title)
            assertTrue("$what: at most two lines, got ${result.lineCount}", result.lineCount <= 2)
            for (line in 0 until result.lineCount) assertFalse("$what: line $line ellipsized", result.isLineEllipsized(line))
            assertFalse("$what: text cut off", result.hasVisualOverflow)
            for (line in 1 until result.lineCount) {
                val start = result.getLineStart(line)
                assertTrue("$what: line $line starts mid-word (\"${full.substring(0, start)}|${full.substring(start)}\")",
                    full[start - 1].isWhitespace())
            }
            val top = title.positionInRoot.y
            assertTrue("$what: the title lies inside the bar (${title.positionInRoot.y}+${title.size.height} vs " +
                "${bar.positionInRoot.y}+${bar.size.height})",
                top >= bar.positionInRoot.y - 1 && top + title.size.height <= bar.positionInRoot.y + bar.size.height + 1)
            firstLineCentre = top + result.getLineBottom(0) / 2f
        }
        val controls = listOf("nav_back", "document_back", "message_search_open").filter(::present).map(::node) +
            if (case.route == HOME_ROUTE) listOf(compose.onNode(hasAnyAncestor(hasTestTag("bar")) and
                SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick), useUnmergedTree = true).fetchSemanticsNode()) else emptyList()
        assertEquals("$what: Back and the actions shown", (if (case.document != null || barHasBack(case.route, case.tabRoot)) 1 else 0) +
            (if (case.tabRoot && (case.route == ROOMS_ROUTE || case.route == DIRECT_INBOX_ROUTE)) 1 else 0) +
            (if (case.route == HOME_ROUTE) 1 else 0), controls.size)
        for (control in controls) {
            val label = control.config.getOrNull(SemanticsProperties.TestTag) ?: "settings"
            assertTrue("$what: $label centred on the first line (${centreY(control)} vs $firstLineCentre)",
                abs(centreY(control) - firstLineCentre) <= 1f)
            val touch = control.touchBoundsInRoot
            assertTrue("$what: $label hit target ${touch.width}×${touch.height}", touch.width >= minTarget && touch.height >= minTarget)
            assertTrue("$what: $label's hit target is where it's drawn",
                touch.contains(androidx.compose.ui.geometry.Offset(control.positionInRoot.x + control.size.width / 2f, centreY(control))))
        }
    }

    private fun save(name: String, bitmap: Bitmap) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-bar-presentation")
        check(folder.isDirectory || folder.mkdirs())
        java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val bitmap = compose.onNodeWithTag("bar").captureToImage().asAndroidBitmap()
        try { save(name, bitmap) } finally { bitmap.recycle() }
    }

    /**
     * The bar's own content: the captured bar from the top of the title's 64dp box down, so without the window inset
     * above it (TopAppBar's default windowInsets padding). That inset can still be 0 on the relaunch's first layout
     * (seen on API35 at 1bc855f: the first frame was the settled bar minus its 24px status-bar band, every row equal),
     * which is the platform delivering insets, not the title. Returns the content and the inset's height in pixels.
     */
    private fun barContent(): Pair<Bitmap, Int> {
        val bar = node("bar")
        val title = node("bar_title")
        val minBar = (64 * context.resources.displayMetrics.density).roundToInt() // TopAppBarExpandedHeight.roundToPx()
        val room = (minBar - ceil(layout(title).getLineBottom(0)).toInt()).coerceAtLeast(0) // BarTitle's padding.
        val inset = (title.positionInRoot.y - bar.positionInRoot.y).roundToInt() - room / 2
        val image = compose.onNodeWithTag("bar").captureToImage().asAndroidBitmap()
        // Not recycled here: with no inset, createBitmap can return the captured bitmap itself.
        return Bitmap.createBitmap(image, 0, inset, image.width, image.height - inset) to inset
    }

    private fun capturesThenContract(scale: Float, name: String) = host(scale, scenes.first().second) { _, case ->
        // Every capture first, so a failing assert still leaves its frame (PL).
        for ((scene, shown) in scenes) { case.value = shown; compose.waitForIdle(); capture("bar-$scene-$name") }
        for (shown in cases) { case.value = shown; compose.waitForIdle(); assertContract(shown, scale) }
    }

    @Test fun everyBarMeetsP222AtDefault() = capturesThenContract(1f, "default")
    @Test fun everyBarMeetsP222AtDoubleFontScale() = capturesThenContract(2f, "font200")

    @Test fun aWrappedTitlesControlsAreOnItsFirstLineInTheFirstFrame() {
        val wrapped = scenes.first().second // Privacy and security wraps at 2.0.
        val oneLine = Case(ROOMS_ROUTE, false) // "Rooms", pushed: one line, with Back.
        FontScaleTestActivity.requestedFontScale = 2f
        val case = mutableStateOf(wrapped)
        var reshows = 0
        ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
            // Its own callback: this deliberate relaunch isn't a re-show sighting.
            scenario.onActivity { it.show({ _, _, _ -> reshows++ }) { Content(case) } }
            compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            try {
                scenario.recreate()
                // The relaunched instance's first composition and layout, with no frame advanced: a layout that needed a
                // recomposition or a later frame to place the controls would show them off the first line here. The capture
                // is the bar's own content, below any window inset (barContent), so it compares like with like (PL, TL).
                val (first, firstInset) = barContent()
                save("bar-privacy-security-font200-firstframe", first)
                assertEquals("The relaunch re-showed the content", 1, reshows)
                assertTrue("Privacy and security wraps at 2.0", layout(node("bar_title")).lineCount == 2)
                assertContract(wrapped, 2f)
                // The first frame after the title unwraps, then wraps again: a stale offset would fail here.
                case.value = oneLine
                compose.mainClock.advanceTimeByFrame()
                assertEquals(1, layout(node("bar_title")).lineCount)
                assertContract(oneLine, 2f)
                case.value = wrapped
                compose.mainClock.advanceTimeByFrame()
                assertEquals(2, layout(node("bar_title")).lineCount)
                assertContract(wrapped, 2f)
                // The settled bar, clock running again: its content is the first frame's, pixel for pixel.
                compose.mainClock.autoAdvance = true
                compose.waitForIdle()
                val (settled, settledInset) = barContent()
                // Both written before the assert, so a failure keeps its evidence (PL).
                save("bar-privacy-security-font200-settledcontent", settled)
                try {
                    assertTrue("The first frame's bar content (inset $firstInset px) equals the settled one's (inset " +
                        "$settledInset px): ${first.width}×${first.height} vs ${settled.width}×${settled.height}", first.sameAs(settled))
                } finally { settled.recycle() }
                first.recycle()
            } finally {
                compose.mainClock.autoAdvance = true
            }
        }
    }

    /**
     * A conversation's own title: its name is the heading and is read whole however long it is, the line under it is
     * shown, the bar grows to hold both, Back keeps its target, and a tap opens the details once.
     */
    @Test fun aConversationNamesItselfAndOpensItsDetails() {
        val long = "A room whose owner gave it a really very long name that never fits into one line of a phone"
        for (scale in listOf(1f, 2f)) {
            var opened = 0
            val bar = mutableStateOf(io.github.thiesi.chitchat.core.ui.ConversationBar("entry", "Lounge", "4 here", 42, room = true, lively = true) { opened++ })
            FontScaleTestActivity.requestedFontScale = scale
            ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.showContent { ChitChatTheme(dark = false) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Column { Box(Modifier.testTag("bar")) {
                        ShellTopBar("conversation/{roomId}", tabRoot = false, search = null, settings = null, conversation = bar.value) {}
                    } } }
                } } }
                compose.waitForIdle()
                capture("bar-conversation-${if (scale == 1f) "default" else "font200"}")
                for (name in listOf("Lounge", long)) {
                    bar.value = bar.value.copy(name = name); compose.waitForIdle()
                    val what = "\"${name.take(8)}\" at $scale"
                    val header = node("conversation_header")
                    val frame = node("bar")
                    val heading = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and hasAnyAncestor(hasTestTag("bar")),
                        useUnmergedTree = true).fetchSemanticsNodes().single()
                    assertEquals("$what: the name is read whole", name, heading.config[SemanticsProperties.Text].joinToString("") { it.text })
                    compose.onNodeWithText("4 here", useUnmergedTree = true).assertExists()
                    assertTrue("$what: the title lies inside the bar", header.positionInRoot.y >= frame.positionInRoot.y - 1 &&
                        header.positionInRoot.y + header.size.height <= frame.positionInRoot.y + frame.size.height + 1)
                    val back = node("nav_back").touchBoundsInRoot
                    val target = 48 * context.resources.displayMetrics.density - 0.5f
                    assertTrue("$what: Back's target ${back.width}×${back.height}", back.width >= target && back.height >= target)
                }
                compose.onNodeWithTag("conversation_header").performClick()
                compose.runOnIdle { assertEquals(1, opened) }
            }
        }
    }
}
