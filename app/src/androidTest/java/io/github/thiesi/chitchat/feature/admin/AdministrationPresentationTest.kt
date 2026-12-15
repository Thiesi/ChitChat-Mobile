package io.github.thiesi.chitchat.feature.admin

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.account.AccountAccess
import io.github.thiesi.chitchat.core.account.AccountOperations
import io.github.thiesi.chitchat.core.admin.AdminOperations
import io.github.thiesi.chitchat.core.admin.BackupHealth
import io.github.thiesi.chitchat.core.admin.DirectoryBan
import io.github.thiesi.chitchat.core.admin.DirectoryMute
import io.github.thiesi.chitchat.core.admin.DirectoryPerson
import io.github.thiesi.chitchat.core.admin.Lockdown
import io.github.thiesi.chitchat.core.admin.PeopleFilter
import io.github.thiesi.chitchat.core.admin.PeoplePage
import io.github.thiesi.chitchat.core.admin.PeopleQuery
import io.github.thiesi.chitchat.core.admin.PushHealth
import io.github.thiesi.chitchat.core.admin.ServerStatus
import io.github.thiesi.chitchat.core.moderation.PersonModeration
import io.github.thiesi.chitchat.core.moderation.ServerPowers
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.profile.BasicProfile
import io.github.thiesi.chitchat.core.profile.ProfileOperations
import io.github.thiesi.chitchat.core.profile.ProfileRequest
import io.github.thiesi.chitchat.core.profile.ProfileSnapshot
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.feature.moderation.OpenReports
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.showContent
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Looking after a server, light and dark at a real font scale of 1 and 2: only the rows a role can use, what applies to
 * someone at a glance, and a lockdown that says what it does before it does it. Captures go to `find-people-presentation`.
 */
class AdministrationPresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<FontScaleTestActivity>? = null
    @After fun reset() { scenario?.close(); FontScaleTestActivity.requestedFontScale = 1f }

    private fun text(id: Int, vararg args: Any) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    @Test fun light() = presentation(dark = false)
    @Test fun dark() = presentation(dark = true)

    private fun presentation(dark: Boolean) {
        for ((scaleName, scale) in listOf("default" to 1f, "font200" to 2f)) {
            val prefix = "admin-${if (dark) "dark" else "light"}-$scaleName"
            val server = Server()
            entries(prefix, scale, dark, server)
            people(prefix, scale, dark, server)
            person(prefix, scale, dark, server)
            status(prefix, scale, dark, server)
            lockdown(prefix, scale, dark, server)
        }
    }

    private fun entries(prefix: String, scale: Float, dark: Boolean, server: Server) {
        var opened = ""
        val to = StewardRoutes({ opened += "r" }, { opened += "p" }, { opened += "s" }, { opened += "l" })
        fun shown(role: String, open: OpenReports?) {
            val session = server.session.value.let { it.copy(user = it.user!!.copy(roles = listOf(role))) }
            scrolling(scale, dark) { LookingAfter(open, session, to) }
        }
        shown("member", null); compose.onNodeWithTag("you_looking_after").assertDoesNotExist()
        shown("global_moderator", OpenReports(2, false))
        node("you_reports"); for (tag in listOf("you_people", "you_lockdown", "you_admin_website")) compose.onNodeWithTag(tag).assertDoesNotExist()
        shown("admin", OpenReports(2, false)); node("you_people"); compose.onNodeWithTag("you_lockdown").assertDoesNotExist()
        shown("super_admin", OpenReports(2, false))
        captureScreen("$prefix-you")
        for (tag in listOf("you_reports", "you_people", "you_server_status", "you_lockdown")) node(tag).assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals("rpsl", opened) }
        // Nothing opens a browser without saying where it goes.
        node("you_admin_website").performClick(); compose.onNodeWithTag("you_admin_website_dialog").assertExists()
    }

    private fun people(prefix: String, scale: Float, dark: Boolean, server: Server) {
        val model = PeopleViewModel(server, server); val session = server.session.value
        var opened = 0L
        show(scale, dark) { PeopleScreen(model, session) { opened = it } }
        compose.waitUntil(5_000) { model.state.value.people != null }
        compose.waitForIdle()
        compose.onNodeWithTag("people_filter:EVERYONE").assertIsSelected().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("people_search").assertDoesNotExist()
        captureScreen("$prefix-people")
        // TalkBack hears the whole line: the name, then what matters about them.
        compose.onNodeWithTag("people").performScrollToNode(hasTestTag("person:14"))
        compose.onNodeWithTag("person:14").assertContentDescriptionEquals(listOf("Nadia", text(R.string.role_admin), text(R.string.people_never)).joinToString(", "))
        compose.onNodeWithTag("people").performScrollToNode(hasTestTag("person:12"))
        compose.onNodeWithTag("person:12").assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(12L, opened) }
    }

    private fun person(prefix: String, scale: Float, dark: Boolean, server: Server) {
        val model = PeopleViewModel(server, server); val session = server.session.value
        var moderated = 0L; var reports = 0L
        scrolling(scale, dark) { PersonScreen(model, session, 12, false, { moderated = it.profile.id }) { id, _ -> reports = id } }
        compose.waitUntil(5_000) { model.state.value.open?.loading == false }
        compose.waitForIdle()
        captureScreen("$prefix-person")
        node("person_ban"); compose.onNodeWithTag("person_mute").assertDoesNotExist()
        node("person_moderate").assertHeightIsAtLeast(48.dp).performClick(); node("person_reports").assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(12L, moderated); assertEquals(12L, reports) }
        node("person_website").assertHeightIsAtLeast(48.dp)
    }

    private fun status(prefix: String, scale: Float, dark: Boolean, server: Server) {
        val model = ServerStatusViewModel(server); val session = server.session.value
        scrolling(scale, dark) { ServerStatusScreen(model, session) }
        compose.waitUntil(5_000) { model.state.value.status != null && !model.state.value.loading }
        compose.waitForIdle()
        captureScreen("$prefix-status")
        node("status_cleanup_notice"); compose.onNodeWithTag("status_push_notice").assertDoesNotExist(); compose.onNodeWithTag("status_backup_notice").assertDoesNotExist()
        node("status_refresh").assertHeightIsAtLeast(48.dp)
    }

    private fun lockdown(prefix: String, scale: Float, dark: Boolean, server: Server) {
        val model = LockdownViewModel(server, server.accounts); val session = server.session.value
        scrolling(scale, dark) { LockdownScreen(model, session) }
        compose.waitUntil(5_000) { model.state.value.lockdown != null && !model.state.value.loading }
        node("lockdown_state").assertTextEquals(text(R.string.lockdown_off))
        node("lockdown_turn_on").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("lockdown_dialog").assertExists()
        node("lockdown_sign_out").assertIsOff().assertHeightIsAtLeast(48.dp).performClick().assertIsOn()
        captureScreen("$prefix-lockdown-form")
        compose.onNodeWithTag("lockdown_confirm").assertHeightIsAtLeast(48.dp).performClick()
        compose.waitUntil(5_000) { model.state.value.outcome?.result == LockdownResult.DONE }
        compose.onNodeWithTag("lockdown_dialog").assertDoesNotExist()
        node("lockdown_state").assertTextEquals(text(R.string.lockdown_on))
        captureScreen("$prefix-lockdown")
        node("lockdown_turn_off").performClick()
        compose.onNodeWithTag("lockdown_off_confirm").assertHeightIsAtLeast(48.dp).performClick()
        compose.waitUntil(5_000) { model.state.value.lockdown?.on == false }
        node("lockdown_outcome").assertTextEquals(text(R.string.lockdown_done_off))
        compose.runOnIdle { assertEquals(listOf("true true", "false false"), server.sent); assertTrue(model.state.value.canChange) }
    }

    private fun node(tag: String): SemanticsNodeInteraction {
        val node = compose.onNodeWithTag(tag)
        val scrolls = compose.onAllNodes(hasTestTag(node.fetchSemanticsNode().config[SemanticsProperties.TestTag]) and
            hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()
        return if (scrolls) node.performScrollTo() else node
    }

    private fun scrolling(scale: Float, dark: Boolean, content: @Composable () -> Unit) =
        show(scale, dark) { Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { content() } }

    private fun show(scale: Float, dark: Boolean, content: @Composable () -> Unit) {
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

    private class Server : AdminOperations, ProfileOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            server = (ServerAddress.parse("https://chat.example.org/") as AddressResult.Valid).address,
            user = SessionUser(7, "Viewer", listOf("super_admin"), 1, false), installationName = "The Common Room"))
        val sent = mutableListOf<String>()
        private var lockdown = Lockdown(false, "We’re doing some maintenance. Please come back later.", null, null)

        private fun person(id: Long, name: String, role: String = "member", signedIn: Instant? = AT, ban: DirectoryBan? = null, mute: DirectoryMute? = null, closes: Instant? = null) =
            DirectoryPerson(id, name, listOf(role), JOINED, signedIn, ban, mute, closes)
        private val everyone = listOf(person(7, "Viewer", "super_admin"), person(12, "Otis", ban = DirectoryBan("Posted the same advert in every room.", AT, null, "Mara")),
            person(13, "Ruben", mute = DirectoryMute("Evening reading", AT.plusSeconds(86_400), 2)), person(14, "Nadia", "admin", signedIn = null), person(15, "Pia", closes = AT.plusSeconds(1_209_600)))
        override suspend fun people(expected: SessionState, query: PeopleQuery, after: String?) =
            PeoplePage(everyone.filter { it.username.startsWith(query.search, ignoreCase = true) }, PeopleFilter.entries.zip(listOf(1_248, 4, 1, 1, 1)).toMap(), null)
        override suspend fun status(expected: SessionState) = ServerStatus("3.10.0", "production", 48_300_000, 0.4, 1_204, 3_900_000_000, 21_500_000_000, 80_000_000_000,
            14, 11, 6, 3, AT, true, PushHealth.OK, BackupHealth.OK, AT)
        override suspend fun lockdown(expected: SessionState) = lockdown
        override suspend fun setLockdown(expected: SessionState, on: Boolean, message: String?, signOutOthers: Boolean): Lockdown {
            sent += "$on $signOutOthers"
            lockdown = Lockdown(on, lockdown.message, message, AT.takeIf { on }, if (signOutOthers) 11 else 0)
            return lockdown
        }
        override suspend fun load(expected: SessionState, request: ProfileRequest) = ProfileSnapshot(BasicProfile(request.userId, everyone.first { it.id == request.userId }.username,
            "2026-02-03 10:00:00+00", null, false, false, null, false), null, true, null, PersonModeration(null, ServerPowers(true, true, true, true, false, null, null), null))
        val accounts = object : AccountOperations {
            override val session = this@Server.session
            override suspend fun open(): AccountAccess = error("Nobody is asked to confirm here")
        }
    }
    private companion object {
        val AT: Instant = Instant.parse("2026-10-19T10:00:00Z")
        val JOINED: Instant = Instant.parse("2026-02-03T10:00:00Z")
    }
}
