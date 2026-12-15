package io.github.thiesi.chitchat.feature.moderation

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.moderation.CaseFilter
import io.github.thiesi.chitchat.core.moderation.CaseOutcome
import io.github.thiesi.chitchat.core.moderation.CasePage
import io.github.thiesi.chitchat.core.moderation.CasePerson
import io.github.thiesi.chitchat.core.moderation.CaseReport
import io.github.thiesi.chitchat.core.moderation.CaseRoom
import io.github.thiesi.chitchat.core.moderation.CaseStatus
import io.github.thiesi.chitchat.core.moderation.CaseSubject
import io.github.thiesi.chitchat.core.moderation.ReportCase
import io.github.thiesi.chitchat.core.moderation.ReportCaseDetail
import io.github.thiesi.chitchat.core.moderation.ReportCaseOperations
import io.github.thiesi.chitchat.core.moderation.ReportedFile
import io.github.thiesi.chitchat.core.moderation.ReportedMessage
import io.github.thiesi.chitchat.core.moderation.ReportedMessageState
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.profile.ProfileOperations
import io.github.thiesi.chitchat.core.profile.ProfileRequest
import io.github.thiesi.chitchat.core.profile.ProfileSnapshot
import io.github.thiesi.chitchat.core.reports.ReportCategory
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.showContent
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The reports and one of them, light and dark at a real font scale of 1 and 2: what a report is about is clear from its row,
 * a direct message says what stays private, and closing one says what it doesn't do. Captures go to `find-people-presentation`.
 */
class ReportQueuePresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<FontScaleTestActivity>? = null
    @After fun reset() { scenario?.close(); FontScaleTestActivity.requestedFontScale = 1f }

    private fun text(id: Int, vararg args: Any) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    @Test fun light() = presentation(dark = false)
    @Test fun dark() = presentation(dark = true)

    private fun presentation(dark: Boolean) {
        for ((scaleName, scale) in listOf("default" to 1f, "font200" to 2f)) {
            val prefix = "reports-${if (dark) "dark" else "light"}-$scaleName"
            val server = Server()
            queue(prefix, scale, dark, server)
            message(prefix, scale, dark, server)
            direct(prefix, scale, dark, server)
            person(scale, dark, server)
        }
    }

    private fun queue(prefix: String, scale: Float, dark: Boolean, server: Server) {
        val model = ReportQueueViewModel(server)
        val session = server.session.value
        var opened = 0L
        show(scale, dark) { ReportQueueScreen(model, session) { opened = it } }
        compose.waitUntil(5_000) { model.state.value.cases != null }
        compose.waitForIdle()
        node("queue_status:OPEN").assertIsSelected().assertHeightIsAtLeast(48.dp)
        captureScreen("$prefix-list")
        compose.onNodeWithTag("report_queue").performScrollToNode(hasTestTag("report_case:8"))
        compose.onNodeWithTag("report_case:8").assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(8L, opened) }
        // Someone else claims a report while the list stays open: only Refresh shows it, and it reads once.
        val reads = server.reads
        server.claimElsewhere(9)
        compose.runOnIdle { assertEquals(CaseStatus.OPEN, model.state.value.cases?.first { it.id == 9L }?.status) }
        node("queue_refresh").assertHeightIsAtLeast(48.dp).performClick()
        compose.waitUntil(5_000) { !model.state.value.loading }
        compose.runOnIdle {
            assertEquals(reads + 1, server.reads)
            assertEquals(CaseStatus.IN_REVIEW, model.state.value.cases?.first { it.id == 9L }?.status)
        }
        server.forget(9)
    }

    private fun message(prefix: String, scale: Float, dark: Boolean, server: Server) {
        val model = case(9, scale, dark, server)
        captureScreen("$prefix-message")
        compose.onNodeWithTag("case_private").assertDoesNotExist()
        compose.onAllNodesWithTag("case_message").assertCountEquals(2)
        node("case_claim").assertHeightIsAtLeast(48.dp).performClick()
        compose.waitUntil(5_000) { model.state.value.outcome?.result == StepResult.DONE }
        node("case_outcome").assertTextEquals(text(R.string.case_done_claimed))
        node("case_status").assertTextEquals(text(R.string.cases_claimed_by_you))
        node("case_release").assertHeightIsAtLeast(48.dp)
        node("case_remove_message").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("case_remove_confirm").assertHeightIsAtLeast(48.dp).performClick()
        compose.waitUntil(5_000) { model.state.value.message == ReportedMessageState.GONE && model.state.value.working == null }
        node("case_message_now").assertTextEquals(text(R.string.case_message_gone))
        compose.onNodeWithTag("case_remove_message").assertDoesNotExist()
        node("case_close").performClick()
        node("case_close_confirm").assertIsNotEnabled()
        compose.onNodeWithTag("case_outcome:PICTURE_REMOVED").assertDoesNotExist()
        node("case_outcome:OTHER").assertHeightIsAtLeast(48.dp).performClick().assertIsSelected()
        node("case_close_confirm").assertIsNotEnabled()
        node("case_outcome:CONTENT_REMOVED").performClick()
        captureScreen("$prefix-close")
        node("case_close_confirm").assertIsEnabled().performClick()
        compose.waitUntil(5_000) { model.state.value.detail?.case?.status == CaseStatus.RESOLVED && model.state.value.working == null }
        node("case_status").assertTextEquals(text(R.string.case_closed, text(R.string.cases_status_resolved), text(R.string.case_outcome_content)))
        compose.onNodeWithTag("case_close").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("claim 9 true", "remove 9", "close 9 CONTENT_REMOVED"), server.sent) }
    }

    private fun direct(prefix: String, scale: Float, dark: Boolean, server: Server) {
        val model = case(8, scale, dark, server)
        node("case_private").assertTextEquals(text(R.string.case_message_private))
        captureScreen("$prefix-direct")
        server.lost = true
        node("case_claim").performClick()
        compose.waitUntil(5_000) { model.state.value.outcome?.result == StepResult.UNSURE && !model.state.value.loading }
        node("case_claim").assertIsNotEnabled(); node("case_close").assertIsNotEnabled()
        server.lost = false
        node("case_check").assertHeightIsAtLeast(48.dp).performClick()
        compose.waitUntil(5_000) { model.state.value.outcome?.result == StepResult.NOT_THERE }
        node("case_claim").assertIsEnabled()
    }

    private fun person(scale: Float, dark: Boolean, server: Server) {
        case(7, scale, dark, server)
        node("case_name_then").assertTextEquals(text(R.string.case_name_then, "FreeCoins"))
        node("case_name_now").assertTextEquals(text(R.string.case_name_now, "Otis"))
        node("case_picture_changed"); node("case_history")
    }

    private fun case(id: Long, scale: Float, dark: Boolean, server: Server): ReportCaseViewModel {
        val model = ReportCaseViewModel(server, server); val session = server.session.value
        show(scale, dark) { Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { ReportCaseScreen(model, session, id, onModerate = { false }, onHistory = {}) } }
        compose.waitUntil(5_000) { model.state.value.detail != null && model.state.value.history != null &&
            (id != 9L || model.state.value.message != null) }
        compose.waitForIdle()
        return model
    }

    private fun node(tag: String): SemanticsNodeInteraction {
        val node = compose.onNodeWithTag(tag)
        val scrolls = compose.onAllNodes(hasTestTag(node.fetchSemanticsNode().config[SemanticsProperties.TestTag]) and
            hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()
        return if (scrolls) node.performScrollTo() else node
    }

    private fun show(scale: Float, dark: Boolean, content: @androidx.compose.runtime.Composable () -> Unit) {
        scenario?.close()
        FontScaleTestActivity.requestedFontScale = scale
        scenario = ActivityScenario.launch(FontScaleTestActivity::class.java).also {
            it.onActivity { activity ->
                assertEquals("A real Configuration font scale", scale, activity.resources.configuration.fontScale)
                activity.showContent { ChitChatTheme(dark = dark) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() } } }
            }
        }
        compose.waitForIdle()
    }

    /** The form is a window of its own, so the whole screen is taken. */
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

    private class Server : ReportCaseOperations, ProfileOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Viewer", listOf("global_moderator"), 1, false), installationName = "The Common Room"))
        val sent = mutableListOf<String>()
        /** No answer arrives, and the report can't be read either. */
        @Volatile var lost = false
        private val changed = mutableMapOf<Long, ReportCase>()
        private var message = ReportedMessageState.REMOVABLE

        private fun fixture(id: Long): ReportCase = changed[id] ?: when (id) {
            9L -> ReportCase(9, CaseSubject.ROOM_MESSAGE, 148, CaseRoom(43, "Evening reading", true), CasePerson(12, "Otis"), CaseStatus.OPEN, null, null, 2, AT, AT, null)
            8L -> ReportCase(8, CaseSubject.DIRECT_MESSAGE, 77, null, CasePerson(13, "Ruben"), CaseStatus.OPEN, null, null, 1, AT, AT, null)
            else -> ReportCase(id, CaseSubject.PERSON, null, null, CasePerson(12, "Otis"), CaseStatus.OPEN, null, null, 1, AT, AT, null)
        }
        private fun detail(id: Long): ReportCaseDetail {
            val case = fixture(id)
            fun said(report: Long, who: String, category: ReportCategory, details: String?, message: ReportedMessage?) =
                CaseReport(report, CasePerson(20 + report, who), category, details, message, AT)
            val reports = when (case.about) {
                CaseSubject.ROOM_MESSAGE -> listOf(
                    said(1, "Mara", ReportCategory.SPAM, "Posted in three rooms tonight.", ReportedMessage("Free coins at [coins](https://coins.example)", AT, false, null)),
                    said(2, "Pia", ReportCategory.SPAM, null, ReportedMessage("Free coins, last chance!", AT, true, ReportedFile("coins.pdf", "application/pdf", 48_213))))
                CaseSubject.DIRECT_MESSAGE -> listOf(said(3, "Pia", ReportCategory.HARASSMENT, "This is the fourth one today.",
                    ReportedMessage("Answer me, or everyone will hear about it.", AT, false, null)))
                CaseSubject.PERSON -> listOf(said(4, "Mara", ReportCategory.OTHER, "Pretends to be someone from the team.", null))
            }
            return ReportCaseDetail(case, reports, "FreeCoins".takeIf { case.about == CaseSubject.PERSON }, false, case.about == CaseSubject.PERSON, null,
                CasePerson(7, "Viewer").takeIf { case.status.closed })
        }
        @Volatile var reads = 0
        fun claimElsewhere(id: Long) = change(id, CaseStatus.IN_REVIEW, CasePerson(21, "Mara"), null)
        fun forget(id: Long) { changed.remove(id) }
        override suspend fun cases(expected: SessionState, filter: CaseFilter, before: Long?, limit: Int): CasePage { reads++
            return CasePage(listOf(9L, 8L, 7L).map(::fixture), null,
                filter.personId?.let { mapOf(CaseStatus.OPEN to 2, CaseStatus.IN_REVIEW to 0, CaseStatus.RESOLVED to 1, CaseStatus.DISMISSED to 3) }) }
        override suspend fun case(expected: SessionState, id: Long): ReportCaseDetail { if (lost) throw ApiFailure(FailureKind.NETWORK); return detail(id) }
        override suspend fun message(expected: SessionState, case: ReportCase) = message
        override suspend fun removeMessage(expected: SessionState, case: ReportCase) { sent += "remove ${case.id}"; message = ReportedMessageState.GONE }
        override suspend fun picture(expected: SessionState, id: Long): ByteArray? = null
        override suspend fun claim(expected: SessionState, id: Long, claim: Boolean): ReportCaseDetail {
            sent += "claim $id $claim"
            if (lost) throw ApiFailure(FailureKind.NETWORK)
            change(id, CaseStatus.IN_REVIEW, CasePerson(7, "Viewer"), null)
            return detail(id)
        }
        override suspend fun close(expected: SessionState, id: Long, outcome: CaseOutcome, note: String): ReportCaseDetail {
            sent += "close $id $outcome"
            change(id, outcome.status, CasePerson(7, "Viewer"), outcome)
            return detail(id)
        }
        private fun change(id: Long, status: CaseStatus, holder: CasePerson, outcome: CaseOutcome?) {
            val old = fixture(id)
            changed[id] = ReportCase(id, old.about, old.messageId, old.room, old.person, status, holder, outcome, old.reports, AT, AT, AT.takeIf { status.closed })
        }
        override suspend fun load(expected: SessionState, request: ProfileRequest): ProfileSnapshot = throw ApiFailure(FailureKind.NETWORK)
    }
    private companion object { val AT: Instant = Instant.parse("2026-10-19T10:00:00Z") }
}
