package io.github.thiesi.chitchat.feature.moderation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.moderation.ModerationAction
import io.github.thiesi.chitchat.core.moderation.ModerationKind
import io.github.thiesi.chitchat.core.moderation.ModerationOperations
import io.github.thiesi.chitchat.core.moderation.PersonModeration
import io.github.thiesi.chitchat.core.moderation.Restriction
import io.github.thiesi.chitchat.core.moderation.RoomPowers
import io.github.thiesi.chitchat.core.moderation.ServerPowers
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.profile.BasicProfile
import io.github.thiesi.chitchat.core.profile.ProfileOperations
import io.github.thiesi.chitchat.core.profile.ProfileRequest
import io.github.thiesi.chitchat.core.profile.ProfileSnapshot
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.showContent
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * Moderating in place, light and dark at a real font scale of 1 and 2: every choice is reachable, each one says what it does
 * and who is told before anything is sent, and a lost answer offers only Check. Captures go to `find-people-presentation`.
 */
class ModerationPresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<FontScaleTestActivity>? = null
    @After fun reset() { scenario?.close(); FontScaleTestActivity.requestedFontScale = 1f }

    private fun text(id: Int, vararg args: Any) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    @Test fun light() = presentation(dark = false)
    @Test fun dark() = presentation(dark = true)

    private fun presentation(dark: Boolean) {
        for ((scaleName, scale) in listOf("default" to 1f, "font200" to 2f)) {
            val prefix = "moderate-person-${if (dark) "dark" else "light"}-$scaleName"
            val person = Person(); val model = ModerationViewModel(person, person)
            show(scale, dark, model)
            compose.runOnIdle { check(model.open(person.session.value, person.snapshot(), "room")) }
            captureScreen("$prefix-sheet")
            for (kind in model.state.value.snapshot!!.kinds()) row(kind).assertHeightIsAtLeast(48.dp).assertIsEnabled()
            mute(prefix, person, model)
            ban(prefix, person, model)
        }
    }

    private fun mute(prefix: String, person: Person, model: ModerationViewModel) {
        row(ModerationKind.MUTE_IN_ROOM).performClick()
        node("moderation_confirm").assertIsNotEnabled()
        tellLine().assertTextEquals(text(R.string.moderation_tell_choose))
        node("moderation_tell").assertIsOff().assertHeightIsAtLeast(48.dp)
        node("moderation_span:DAY").assertHeightIsAtLeast(48.dp).performClick().assertIsSelected()
        // Said before it's sent: who reads the reason, and the line the room gets.
        node("moderation_reason_seen").assertTextEquals(text(R.string.moderation_reason_seen, "Otis"))
        node("moderation_tell").performClick().assertIsOn()
        tellLine().assertTextEquals(text(R.string.moderation_tell_line, "Otis was muted in this room for 1 day."))
        node("moderation_span:DAY")
        captureScreen("$prefix-mute")
        node("moderation_confirm").assertHeightIsAtLeast(48.dp).assertIsEnabled().performClick()
        compose.waitUntil(5_000) { model.state.value.outcome?.result == ModerationResult.DONE && !model.state.value.loading }
        node("moderation_outcome").assertTextEquals(text(R.string.moderation_done_muted_room, "Otis"))
        row(ModerationKind.UNMUTE_IN_ROOM).assertIsEnabled()
        compose.runOnIdle { assertEquals(listOf("MUTE_IN_ROOM DAY true"), person.sent) }
    }

    private fun ban(prefix: String, person: Person, model: ModerationViewModel) {
        row(ModerationKind.BAN).performClick()
        node("moderation_span:OPEN").performClick()
        node("moderation_reason_seen").assertTextEquals(text(R.string.moderation_reason_private, "Otis"))
        node("moderation_span:OPEN")
        captureScreen("$prefix-ban")
        person.lost = true
        node("moderation_confirm").performClick()
        compose.waitUntil(5_000) { model.state.value.outcome?.result == ModerationResult.UNSURE && !model.state.value.loading }
        node("moderation_check").assertIsDisplayed()
        captureScreen("$prefix-unsure")
        row(ModerationKind.SIGN_OUT).assertIsNotEnabled()
        person.lost = false
        node("moderation_check").performClick()
        compose.waitUntil(5_000) { model.state.value.outcome?.result == ModerationResult.NOT_THERE }
        compose.onNodeWithTag("moderation_unsure").assertDoesNotExist()
        compose.runOnIdle { assertEquals("Never sent twice", listOf("MUTE_IN_ROOM DAY true", "BAN OPEN false"), person.sent) }
    }

    private fun node(tag: String) = compose.onNodeWithTag(tag).performScrollToIfPossible()
    /** Part of the switch's own row, which TalkBack reads as one. */
    private fun tellLine() = compose.onNodeWithTag("moderation_tell_line", useUnmergedTree = true).performScrollTo()
    private fun row(kind: ModerationKind) = node("moderation:${kind.name}")
    /** A dialog's buttons are pinned outside its scrolling body where there's room for that. */
    private fun SemanticsNodeInteraction.performScrollToIfPossible(): SemanticsNodeInteraction {
        val scrolls = compose.onAllNodes(hasTestTag(fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.TestTag]) and
            hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()
        return if (scrolls) performScrollTo() else this
    }

    private fun show(scale: Float, dark: Boolean, model: ModerationViewModel) {
        scenario?.close()
        FontScaleTestActivity.requestedFontScale = scale
        scenario = ActivityScenario.launch(FontScaleTestActivity::class.java).also {
            it.onActivity { activity ->
                assertEquals("A real Configuration font scale", scale, activity.resources.configuration.fontScale)
                activity.showContent { ChitChatTheme(dark = dark) { Surface(color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize()) {
                        val state = model.state.collectAsStateWithLifecycle().value
                        if (state.open) ModerationSheet(state, model.session.collectAsStateWithLifecycle().value, model)
                    }
                } } }
            }
        }
        compose.waitForIdle()
    }

    /** Sheets and dialogs are windows of their own, so the whole screen is taken. */
    private fun captureScreen(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-find-people-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }

    private class Person : ModerationOperations, ProfileOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Viewer", listOf("global_moderator"), 1, false), installationName = "The Common Room"))
        val sent = mutableListOf<String>()
        /** No answer arrives, and the person can't be read either. */
        @Volatile var lost = false
        private var mute: Restriction? = null
        fun snapshot() = ProfileSnapshot(BasicProfile(9, "Otis", "2026-10-19 10:00:00+00", null, false, true, 1, true), 43, true, null,
            PersonModeration(RoomPowers(43, "Evening reading", "member", true, true, true, mute), ServerPowers(true, true, true, true, false, null, null), null))
        override suspend fun act(expected: SessionState, action: ModerationAction) {
            sent += "${action.kind} ${action.span} ${action.announce}"
            if (lost) throw ApiFailure(FailureKind.NETWORK)
            if (action.kind == ModerationKind.MUTE_IN_ROOM) mute = Restriction(5, "Off topic", null)
        }
        override suspend fun load(expected: SessionState, request: ProfileRequest): ProfileSnapshot {
            if (lost) throw ApiFailure(FailureKind.NETWORK)
            return snapshot()
        }
    }
}
