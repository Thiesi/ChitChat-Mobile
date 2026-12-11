package io.github.thiesi.chitchat.core.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.mutations.AuthorChangeKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.session.RateBudget
import io.github.thiesi.chitchat.core.session.RateLimitNotice
import io.github.thiesi.chitchat.core.session.RateWait
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.nativeAuthorSaveGeometry
import io.github.thiesi.chitchat.testing.nativeAuthorImeBottom
import io.github.thiesi.chitchat.testing.caretToEnd
import io.github.thiesi.chitchat.testing.tapNativeInput
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import io.github.thiesi.chitchat.testing.current
import io.github.thiesi.chitchat.testing.showContent

/**
 * #323b2 (PL list 5–8): the shared message-mutation wait in the edit dialog (directly after the field, brought into
 * view), the delete dialog and
 * the reaction picker (above the emoji rows), and in an edit dialog opened during a wait a reaction started (the known
 * wait shows at opening; opening sends nothing). Captures `rate-mutation-*` for the PL's J, taken before asserts. The
 * ViewModel and gate behaviour (definite, nothing unknown, no request during the wait, the budgets gating each other)
 * is covered by the JVM tests; this is presentation only. No network.
 */
class RateMutationPresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    @After fun reset() { FontScaleTestActivity.requestedFontScale = 1f }
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val now = 1_000_000L

    /** A known wait of five minutes on room_message_mutation, on the injected monotonic clock. */
    private val session = SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
        user = SessionUser(7, "Viewer", listOf("member"), 1, false),
        rateWaits = mapOf(RateBudget.ROOM_MESSAGE_MUTATION to RateWait(now + 300_000, 1, 7)))
    private val full get() = context.getString(R.string.rate_wait_mutations,
        context.resources.getQuantityString(R.plurals.wait_about_minutes, 5, 5))

    private fun show(fontScale: Float, dark: Boolean, content: @androidx.compose.runtime.Composable () -> Unit) {
        FontScaleTestActivity.requestedFontScale = fontScale
        ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertEquals("A real Configuration font scale", fontScale, activity.resources.configuration.fontScale)
                activity.showContent { CompositionLocalProvider(LocalMonotonicClock provides { now }, androidx.compose.ui.platform.LocalCursorBlinkEnabled provides false) {
                    ChitChatTheme(dark = dark) { content() }
                } }
            }
            compose.waitForIdle()
            block?.invoke()
        }
    }
    private var block: (() -> Unit)? = null

    private val scales = listOf("default" to 1f, "font200" to 2f)

    @androidx.compose.runtime.Composable
    private fun Line(notice: RateLimitNotice?, tag: String, slot: RateLineSlot? = null, waits: SessionState = session) =
        RateWaitDialogLine(waits, mutationNotice(waits, notice, RateBudget.ROOM_MESSAGE_MUTATION), R.string.rate_wait_mutations,
            R.string.rate_wait_mutations_unknown, tag, drawnPadding = slot?.padding, modifier = slot?.modifier ?: androidx.compose.ui.Modifier,
            onShown = slot?.onShown)

    private fun edit(kind: AuthorChangeKind, notice: RateLimitNotice?) =
        @androidx.compose.runtime.Composable {
            MessageAuthorChangeDialog(AuthorDialogPresentation(kind, "Proposed private edit", "Original private body", null,
                checked = false, pendingMessageId = null), targetCurrent = true, available = true, busy = false,
                onChange = {}, onConfirm = {}, onDismiss = {}, rateLine = { slot -> Line(notice, "author_rate_line", slot) })
        }

    /** A refusal arriving while the dialog is open (no wait known at opening): [live] is set after the tap. */
    private val live = androidx.compose.runtime.mutableStateOf<RateLimitNotice?>(null)
    private val noWaits = SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
        user = SessionUser(7, "Viewer", listOf("member"), 1, false))

    @androidx.compose.runtime.Composable
    private fun LiveEdit() {
        val notice = live.value
        val waits = if (notice == null) noWaits else session
        MessageAuthorChangeDialog(AuthorDialogPresentation(AuthorChangeKind.EDIT, "Proposed private edit", "Original private body",
            null, checked = false, pendingMessageId = null), targetCurrent = true, available = true, busy = false,
            onChange = {}, onConfirm = {}, onDismiss = {}, rateLine = { slot -> Line(notice, "author_rate_line", slot, waits) })
    }

    /** 5: the edit dialog after a refused Save; 7: an edit dialog opened during a wait a reaction started (no notice yet). */
    @Test fun editDialogs() {
        for (dark in listOf(false, true)) for ((name, scale) in scales) {
            val label = if (dark) "dark" else "light"
            for ((scene, notice) in listOf("edit" to RateLimitNotice(RateBudget.ROOM_MESSAGE_MUTATION, true), "edit-opened" to null)) {
                block = {
                    capture("rate-mutation-$scene-$label-$name")
                    assertLine("author_rate_line")
                    // PL: the line (below the body field, on the refusal line) is read before Cancel and Save.
                    io.github.thiesi.chitchat.testing.assertLineBeforeEveryAction(full, "edit dialog ($scene, $label, $name)")
                    assertActionsEndAligned("$scene, $label, $name")
                    assertLineInView("$scene, $label, $name")
                }
                show(scale, dark, edit(AuthorChangeKind.EDIT, notice))
            }
        }
    }

    /** PL re-J point 2: Cancel and Save stay end-aligned as on main (the row's end inset is 16dp). */
    private fun assertActionsEndAligned(case: String) {
        val density = context.resources.displayMetrics.density
        val dialog = compose.onNodeWithTag("author_change_dialog").fetchSemanticsNode().boundsInWindow
        val save = compose.onNodeWithTag("author_change_confirm").fetchSemanticsNode().boundsInWindow
        val inset = dialog.right - save.right
        check(inset >= 16 * density - 2 && inset <= 20 * density) { "Save isn't end-aligned ($case): inset ${inset / density}dp" }
    }

    /**
     * TL after the re-J on a942d9a: the line is brought into view when it appears. Unclipped and in the tree, with at
     * least 48dp of the field visible (window-clipped bounds, so the part below the scroller's fold doesn't count).
     */
    private fun assertLineInView(case: String) {
        val density = context.resources.displayMetrics.density
        val line = compose.onNodeWithTag("author_rate_line", useUnmergedTree = true).fetchSemanticsNode()
        check(line.size.height > 1 && line.boundsInWindow.height >= line.size.height - 1f) {
            "The line isn't fully in view ($case): ${line.boundsInWindow}, ${line.size}" }
        val field = compose.onNodeWithTag("author_edit_body").fetchSemanticsNode()
        check(field.boundsInWindow.height >= 48 * density - 1) { "Less than 48dp of the field is visible ($case): ${field.boundsInWindow}" }
    }

    private fun launchAt200(landscape: Boolean, block: (current: () -> androidx.activity.ComponentActivity) -> Unit) {
        FontScaleTestActivity.requestedFontScale = 2f
        ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
            if (landscape) {
                scenario.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
                compose.waitUntil(5_000) {
                    var orientation = 0
                    scenario.onActivity { orientation = it.resources.configuration.orientation }
                    orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                }
            }
            scenario.onActivity { host ->
                host.showContent { CompositionLocalProvider(LocalMonotonicClock provides { now }, androidx.compose.ui.platform.LocalCursorBlinkEnabled provides false) { ChitChatTheme(dark = false) { LiveEdit() } } }
            }
            compose.waitForIdle()
            try { block { scenario.current() } } finally { androidx.test.espresso.Espresso.closeSoftKeyboard() }
        }
    }

    /** Save fully visible and above the keyboard's top (M5b2's own-window geometry). */
    private fun assertSaveAboveTheKeyboard(activity: androidx.activity.ComponentActivity, case: String) {
        val save = compose.onNodeWithTag("author_change_confirm").fetchSemanticsNode()
        check(save.boundsInWindow.height >= save.size.height - 1f) { "Save is clipped ($case): ${save.boundsInWindow}, ${save.size}" }
        val geometry = compose.nativeAuthorSaveGeometry(activity, compose.nativeAuthorImeBottom())
        check(geometry.keyboardTop != null && geometry.pointY < checkNotNull(geometry.keyboardTop)) {
            "Save not above the keyboard ($case): ${geometry.details}" }
    }

    /**
     * 200% portrait with the keyboard up: a refused Save's line appears directly after the field and is brought into view
     * (no focus or caret change); the field keeps 48dp visible and Save stays above the keyboard.
     */
    @Test fun portraitWithTheKeyboardUp() = launchAt200(landscape = false) { current ->
        compose.onNodeWithTag("author_edit_body").performScrollTo()
        compose.tapNativeInput("author_edit_body", { compose.nativeAuthorImeBottom() })
        compose.caretToEnd("author_edit_body") // #350 (PL): not where the tap landed.
        assertSaveAboveTheKeyboard(current(), "portrait, before the refusal")
        compose.runOnIdle { live.value = RateLimitNotice(RateBudget.ROOM_MESSAGE_MUTATION, true) } // A refused Save.
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("author_rate_line", useUnmergedTree = true).fetchSemanticsNodes()
            .singleOrNull()?.config?.getOrNull(SemanticsProperties.ContentDescription)?.singleOrNull() == full }
        compose.waitForIdle()
        capture("rate-mutation-edit-light-font200-ime")
        check(compose.nativeAuthorImeBottom() > 0) { "Portrait keeps the keyboard up" }
        check(compose.onNodeWithTag("author_edit_body").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) == true) {
            "The field kept its focus" }
        assertLineInView("portrait with the keyboard up")
        val line = compose.onNodeWithTag("author_rate_line", useUnmergedTree = true).fetchSemanticsNode().boundsInWindow
        val keyboardTop = current().window.decorView.height - compose.nativeAuthorImeBottom()
        check(line.bottom <= keyboardTop + 1) { "The line is under the keyboard: $line, keyboard top $keyboardTop" }
        assertSaveAboveTheKeyboard(current(), "portrait, after the refusal")
        io.github.thiesi.chitchat.testing.assertLineBeforeEveryAction(full, "portrait with the keyboard up")
    }

    /**
     * Compact (200% landscape, the keyboard up after one native tap): Save is above the keyboard as on main; a refused
     * Save hides the keyboard (a plain hide, focus kept) and the line shows beside the field, in view.
     */
    @Test fun compactEditWithTheKeyboardUp() = launchAt200(landscape = true) { current ->
        compose.onNodeWithTag("author_edit_body").performScrollTo()
        compose.tapNativeInput("author_edit_body", { compose.nativeAuthorImeBottom() })
        compose.caretToEnd("author_edit_body") // #350 (PL): not where the tap landed.
        assertSaveAboveTheKeyboard(current(), "compact, before the refusal")
        compose.runOnIdle { live.value = RateLimitNotice(RateBudget.ROOM_MESSAGE_MUTATION, true) } // A refused Save.
        compose.waitUntil(5_000) { compose.nativeAuthorImeBottom() == 0 }
        compose.waitForIdle()
        capture("rate-mutation-edit-light-font200-landscape-ime")
        check(compose.onNodeWithTag("author_edit_body").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) == true) {
            "The hide kept the field's focus" }
        assertLineInView("compact after the refusal")
        io.github.thiesi.chitchat.testing.assertLineBeforeEveryAction(full, "compact after the refusal")
    }

    /**
     * PL re-J on 56cc3ab: 200% portrait without the keyboard, a refused Save while open (the field already scrolled into
     * view, the line appearing below it): the line is brought into view; final state after idle.
     */
    @Test fun portraitRefusalWithoutTheKeyboard() = launchAt200(landscape = false) {
        compose.onNodeWithTag("author_edit_body").performScrollTo()
        compose.runOnIdle { live.value = RateLimitNotice(RateBudget.ROOM_MESSAGE_MUTATION, true) } // A refused Save.
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("author_rate_line", useUnmergedTree = true).fetchSemanticsNodes()
            .singleOrNull()?.config?.getOrNull(SemanticsProperties.ContentDescription)?.singleOrNull() == full }
        compose.waitForIdle()
        assertLineInView("portrait refusal without the keyboard")
        io.github.thiesi.chitchat.testing.assertLineBeforeEveryAction(full, "portrait refusal without the keyboard")
    }

    /** The PL's landscape pair without the keyboard: a wait known at opening, and the same scene with none. */
    @Test fun landscapeWithoutTheKeyboard() {
        launchAt200(landscape = true) { capture("rate-mutation-edit-light-font200-landscape-nowait") }
        launchAt200(landscape = true) {
            compose.runOnIdle { live.value = RateLimitNotice(RateBudget.ROOM_MESSAGE_MUTATION, true) }
            compose.waitForIdle()
            capture("rate-mutation-edit-light-font200-landscape")
            assertLineInView("landscape without the keyboard")
        }
    }

    /** 6: the delete dialog with the line (default light). */
    @Test fun deleteDialog() {
        block = { capture("rate-mutation-delete-light-default"); assertLine("author_rate_line")
            io.github.thiesi.chitchat.testing.assertLineBeforeEveryAction(full, "delete dialog") }
        show(1f, false, edit(AuthorChangeKind.DELETE, RateLimitNotice(RateBudget.ROOM_MESSAGE_MUTATION, true)))
    }

    /** 8: the reaction picker with the line above the emoji rows. */
    @Test fun reactionPicker() {
        for (dark in listOf(false, true)) for ((name, scale) in scales) {
            val label = if (dark) "dark" else "light"
            block = { capture("rate-mutation-reactions-$label-$name"); assertLine("reaction_rate_line")
                io.github.thiesi.chitchat.testing.assertLineBeforeEveryAction(full, "reaction picker ($label, $name)", sheet = true) }
            show(scale, dark) {
                MessageReactionPicker(Any(), 101, emptyList(), deleted = false, viewer = 7, busy = false, checked = false,
                    changed = false, unknownMessageId = null, dialogTag = "reactions_dialog", choicesTag = "reaction_choices",
                    canCheck = false, canReview = false, error = null, canChoose = { _, _ -> true }, onChoose = { _, _ -> },
                    onCheck = {}, onReview = {}, onDismiss = {},
                    rateLine = { slot -> Line(RateLimitNotice(RateBudget.ROOM_MESSAGE_MUTATION, true), "reaction_rate_line", slot) })
            }
        }
    }

    /** The persistent carrier (PL): the full line as its description, polite live region, and the visible text. */
    private fun assertLine(tag: String) {
        // No scrolling (PL J, TL): the line sits in the dialog's fixed area, visible and in the tree as the dialog shows.
        val node = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(full, node.config.getOrNull(SemanticsProperties.ContentDescription)?.single())
        assertEquals(LiveRegionMode.Polite, node.config.getOrNull(SemanticsProperties.LiveRegion))
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(context.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-rate-mutation-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        try { java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) } }
        finally { bitmap.recycle() }
    }
}
