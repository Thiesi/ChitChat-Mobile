package io.github.thiesi.chitchat.feature.profile

import androidx.activity.ComponentActivity
import io.github.thiesi.chitchat.testing.openTab
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.app.SettingsViewModel
import io.github.thiesi.chitchat.core.profile.*
import io.github.thiesi.chitchat.core.conversation.ChatPolicy
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.server.*
import io.github.thiesi.chitchat.core.session.*
import io.github.thiesi.chitchat.core.settings.*
import io.github.thiesi.chitchat.feature.account.TestChitChatApp
import io.github.thiesi.chitchat.feature.auth.*
import io.github.thiesi.chitchat.feature.conversation.ConversationViewModel
import io.github.thiesi.chitchat.feature.direct.*
import io.github.thiesi.chitchat.feature.notifications.NotificationCenterViewModel
import io.github.thiesi.chitchat.feature.targets.MessageTargetViewModel
import io.github.thiesi.chitchat.testing.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.*
import org.junit.Assert.*
import java.util.concurrent.CopyOnWriteArrayList

/** Real root navigation/modal/system input with synthetic facts, not live account/device acceptance. */
class ProfileJourneyTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    private val sessions=TestSessions()
    private val api=NativeChatFixtures(sessions)
    private val profiles=Profiles()
    private lateinit var model: ProfileViewModel
    private lateinit var room: ConversationViewModel
    private lateinit var thread: DirectThreadViewModel
    private lateinit var notices: NotificationCenterViewModel
    private lateinit var targets: MessageTargetViewModel
    /** R3: the app-scoped report state, as MainActivity provides it; its POSTs only counted. */
    private val reportSends=CopyOnWriteArrayList<io.github.thiesi.chitchat.core.reports.ReportTarget>()
    private val reports=io.github.thiesi.chitchat.feature.reports.ReportViewModel(object: io.github.thiesi.chitchat.core.reports.ReportOperations {
        override val session=sessions.state
        override suspend fun send(expected: SessionState, target: io.github.thiesi.chitchat.core.reports.ReportTarget,
            category: io.github.thiesi.chitchat.core.reports.ReportCategory, details: String?): io.github.thiesi.chitchat.core.reports.ReportResult {
            reportSends+=target; return io.github.thiesi.chitchat.core.reports.ReportResult.Sent(1)
        }
        override suspend fun personFacts(expected: SessionState, target: io.github.thiesi.chitchat.core.reports.ReportTarget.Person)=null
    })
    @Volatile private var ime=0
    private val settingsStore=object: SettingsStore {
        override val settings=MutableStateFlow(AppSettings(server=(ServerAddress.parse("chat.example.test") as AddressResult.Valid).address))
        override suspend fun saveServer(server: ServerAddress?) { settings.value=settings.value.copy(server=server) }
        override suspend fun savePureBlack(enabled: Boolean) = Unit
        override suspend fun saveTheme(theme: ThemePreference) { settings.value=settings.value.copy(theme=theme) }
    }
    @Before fun bind() { compose.activityRule.scenario.onActivity(::install) }
    private fun install(activity: ComponentActivity) {
        val args=InstrumentationRegistry.getArguments(); val config=activity.resources.configuration
        args.getString("expectedOrientation")?.let { assertEquals(it.toInt(),config.orientation) }
        args.getString("expectedFontScale")?.let { assertEquals(it.toFloat(),config.fontScale,0.01f) }
        activity.enableEdgeToEdge()
        model=ViewModelProvider(activity,ProfileViewModel.factory(profiles))[ProfileViewModel::class.java]
        room=ViewModelProvider(activity,ConversationViewModel.factory(api.rooms))[ConversationViewModel::class.java]
        thread=ViewModelProvider(activity,DirectThreadViewModel.factory(api.directs))[DirectThreadViewModel::class.java]
        val inbox=ViewModelProvider(activity,DirectInboxViewModel.factory(api.directs))[DirectInboxViewModel::class.java]
        notices=ViewModelProvider(activity,NotificationCenterViewModel.factory(api.notices))[NotificationCenterViewModel::class.java]
        targets=ViewModelProvider(activity,MessageTargetViewModel.factory(api.lookups))[MessageTargetViewModel::class.java]
        val settings=ViewModelProvider(activity,SettingsViewModel.factory(settingsStore))[SettingsViewModel::class.java]
        val auth=ViewModelProvider(activity,AuthViewModel.factory(sessions))[AuthViewModel::class.java]
        activity.setContent {
            val bottom=WindowInsets.ime.getBottom(LocalDensity.current); SideEffect { ime=bottom }
            Box(Modifier.fillMaxSize()) { androidx.compose.runtime.CompositionLocalProvider(io.github.thiesi.chitchat.feature.reports.LocalReports provides reports) {
                TestChitChatApp(settings,auth,conversationModel=room,directInbox=inbox,directThread=thread,
                notifications=notices,messageTargets=targets,profiles=model,
                directCommands=ViewModelProvider(activity,DirectCommandViewModel.factory(api.directs))[DirectCommandViewModel::class.java]) } }
        }
    }
    private fun text(id: Int)=InstrumentationRegistry.getInstrumentation().targetContext.getString(id)
    private fun enter(roomTarget: Boolean=false, ignored: Boolean=false, blocked: Boolean=false) {
        compose.waitUntil(5_000) { sessions.state.value.phase==SessionPhase.ANONYMOUS }
        compose.runOnIdle {
            runBlocking { sessions.signIn("Viewer","fixture-password") }
            val policy=if (ignored) ChatPolicy(setOf(8),null,api.policy.display) else api.policy
            sessions.state.value=sessions.state.value.copy(chatPolicy=policy,privacy=api.privacy)
            if (blocked) runBlocking { api.directs.setBlocked(8,true) }
            runBlocking { api.directs.send(8,"Profile direct fixture",null) }
        }
        compose.onNodeWithTag("bar_title").assertIsDisplayed().performNativeTap()
        compose.openTab("activity").performNativeTap()
        compose.waitUntil(5_000) { notices.state.value.loaded && !notices.state.value.busy }
        val notice=if (roomTarget) 60 else 55
        compose.onNodeWithTag("notification_list").performScrollToNode(hasTestTag("notification_view:$notice"))
        compose.onNodeWithTag("notification_view:$notice").performNativeTap()
        if (roomTarget) {
            compose.waitUntil(5_000) { room.state.value.let { it.roomId==43L && it.loaded && !it.busy } && targets.state.value.request==null }
            compose.onNodeWithContentDescription(text(R.string.conversation_details)).assertIsDisplayed().performNativeTap()
            compose.onNode(hasText(text(R.string.conversation_latest)) and hasAnyAncestor(isDialog())).performScrollTo().performNativeTap()
            compose.waitUntil(5_000) { room.state.value.let { it.latestWindow && !it.busy && !it.reading && !it.stale } }
            compose.runOnIdle { room.updateDraft("Kept room draft") }
        } else {
            compose.waitUntil(5_000) { thread.state.value.let { it.peerId==8L && it.loaded && !it.busy && !it.stale } }
            compose.runOnIdle { thread.updateDraft("Kept direct draft") }
        }
    }
    private fun openRoom() {
        compose.onNodeWithTag("conversation_timeline").performScrollToNode(hasTestTag("room_profile:100"))
        compose.onNodeWithTag("room_profile:100").assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp).performNativeTap()
        compose.onNodeWithTag("profile_dialog").assertIsDisplayed()
    }
    /** P-82: the pebble sits on a run's last message, so the others open the same card from their actions. */
    @Test fun aMessageInsideARunOpensTheProfileFromItsActions() {
        enter(roomTarget=true)
        compose.onNodeWithTag("conversation_timeline").performScrollToNode(hasTestTag("message:99"))
        compose.onNodeWithTag("room_profile:99").assertDoesNotExist()
        compose.onNodeWithText("Room 43 message 99").performNativeTap()
        compose.onNodeWithTag("message_profile_action").performScrollTo().assertIsEnabled().assertHeightIsAtLeast(48.dp).performNativeTap()
        compose.onNodeWithTag("profile_dialog").assertIsDisplayed(); loaded()
        compose.onNodeWithTag("message_actions").assertDoesNotExist()
        compose.runOnIdle { assertEquals("Kept room draft",room.state.value.draft) }
        close()
    }
    private fun inThread(body: String) {
        compose.waitUntil(5_000) { thread.state.value.let { it.peerId==8L && it.loaded && !it.busy && !it.stale } }
        compose.runOnIdle { assertEquals(body,thread.state.value.draft); assertEquals("Opening it sends nothing",1,api.directs.sends) }
    }
    /** The way from someone in a room to writing to them directly. Their own card in their conversation doesn't offer it. */
    @Test fun messageOpensThatPersonsConversationAndSendsNothing() {
        enter(roomTarget=true); openRoom(); loaded()
        compose.onNodeWithTag("profile_message").performScrollTo().assertHeightIsAtLeast(48.dp)
            .assertTextContains(InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.profile_message,"Profile peer")).performNativeTap()
        compose.onNodeWithTag("profile_dialog").assertDoesNotExist(); inThread("")
        compose.runOnIdle { assertEquals("Kept room draft",room.state.value.draft) }
        openDirect(); loaded(); compose.onNodeWithTag("profile_message").assertDoesNotExist(); close()
    }
    /** room-commands.md through the real app: the list, the help, a shrug, and a direct message that waits to be sent. */
    @Test fun commandsWorkFromTheRoomAndADirectOneWaitsInItsConversation() {
        enter(roomTarget=true)
        fun send() { compose.onNodeWithTag("conversation_send").assertIsEnabled().performNativeTap() }
        compose.runOnIdle { room.updateDraft("/") }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("command_choices").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("command:topic").assertDoesNotExist() // A member, not who looks after the room.
        compose.onNodeWithTag("command:shrug").performScrollTo().assertHeightIsAtLeast(48.dp).performNativeTap()
        compose.runOnIdle { assertEquals("/shrug ",room.state.value.draft) }
        compose.onNodeWithTag("command_choices").assertDoesNotExist(); send()
        compose.waitUntil(5_000) { api.rooms.sends==1 && !room.state.value.busy }
        assertEquals("\u00AF\\_(\u30C4)_/\u00AF",api.rooms.sent.single().second)
        compose.runOnIdle { room.updateDraft("/help") }; send()
        compose.onNodeWithTag("command_help").assertIsDisplayed(); compose.onNodeWithTag("sheet_close").performNativeTap()
        compose.onNodeWithTag("command_help").assertDoesNotExist()
        compose.runOnIdle { assertEquals("",room.state.value.draft); room.updateDraft("/dm Nobody hi") }; send()
        val nobody=InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.command_direct_nobody,"Nobody")
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(nobody)).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { api.directs.found=listOf(io.github.thiesi.chitchat.core.conversation.MessagePerson(8,"Peer"))
            room.updateDraft("/dm peer Just for you") }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(nobody)).fetchSemanticsNodes().isEmpty() }
        send(); inThread("Just for you")
        compose.runOnIdle { assertEquals("",room.state.value.draft); assertEquals("Only the shrug went to the room",1,api.rooms.sends) }
    }
    private fun openDirect() {
        compose.onNodeWithContentDescription(text(R.string.dm_details)).assertIsDisplayed().performNativeTap()
        compose.onNodeWithTag("dm_profile").performScrollTo().assertIsEnabled().assertHeightIsAtLeast(48.dp).performNativeTap()
        compose.onNodeWithTag("profile_dialog").assertIsDisplayed()
    }
    private fun loaded() { compose.waitUntil(5_000) { model.state.value.snapshot!=null && !model.state.value.loading } }
    private fun close() { compose.onNodeWithTag("profile_close").performNativeTap(); compose.onNodeWithTag("profile_dialog").assertDoesNotExist() }
    @After fun cleanup() {
        profiles.gate?.complete(Unit); compose.waitForIdle()
        if (ime>0 || nativeInputWindow().imeVisible!=false) Espresso.closeSoftKeyboard()
        compose.waitUntil(5_000) { ime==0 }; assertEquals(false,nativeInputWindow().imeVisible)
    }

    /**
     * R3 (P-165, TL): Report {name}… on a room card closes the card and opens the form in that room, frozen with the card's
     * own room context; nothing is sent until Send report. Without facts the card shows neither the entry nor the caption.
     */
    @Test fun roomCardReportOpensTheFormInThatRoomWithTheCardsRoomAndClosesTheCard() {
        profiles.facts=io.github.thiesi.chitchat.core.reports.ReportFacts(canReport=true,reportedByMe=false)
        enter(roomTarget=true); openRoom(); loaded()
        compose.onNodeWithTag("profile_report").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("report_dialog").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("profile_dialog").assertDoesNotExist()
        compose.runOnIdle {
            val state=reports.state.value!!
            assertEquals(io.github.thiesi.chitchat.core.reports.ReportTarget.Person(8,43),state.target)
            assertEquals(io.github.thiesi.chitchat.feature.reports.ReportOrigin.Room(43),state.origin)
            assertEquals("Profile peer",state.name)
            assertTrue("Nothing sent by the tap",reportSends.isEmpty())
            assertEquals("Kept room draft",room.state.value.draft)
        }
        compose.onNodeWithTag("report_cancel").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("report_dialog").fetchSemanticsNodes().isEmpty() }
        // R3c (PL): Cancel goes back to the conversation with no card; so does Back on a reopened form.
        compose.onNodeWithTag("profile_dialog").assertDoesNotExist()
        openRoom(); loaded()
        compose.onNodeWithTag("profile_report").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("report_dialog").fetchSemanticsNodes().isNotEmpty() }
        Espresso.pressBack()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("report_dialog").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("profile_dialog").assertDoesNotExist()
    }

    /** R3c (PL): after a 201 the next card open shows the caption, from the server's reported_by_me alone (no local mark). */
    @Test fun afterA201TheNextCardShowsTheCaptionFromTheServer() {
        profiles.facts=io.github.thiesi.chitchat.core.reports.ReportFacts(canReport=true,reportedByMe=false)
        enter(roomTarget=true); openRoom(); loaded()
        compose.onNodeWithTag("profile_report").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("report_dialog").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("report_category:offensive_username").performScrollTo().performClick()
        compose.onNodeWithTag("report_send").performScrollTo().performClick()
        compose.waitUntil(5_000) { reportSends.isNotEmpty() && compose.onAllNodesWithTag("report_dialog").fetchSemanticsNodes().isEmpty() }
        compose.runOnIdle { reports.consume(); reports.dismissSheet() }
        compose.waitForIdle()
        // The fake still says not reported: the card offers Report again, since nothing local marks the person.
        openRoom(); loaded()
        compose.onNodeWithTag("profile_report").assertExists(); compose.onNodeWithTag("profile_reported").assertDoesNotExist()
        close()
        profiles.facts=io.github.thiesi.chitchat.core.reports.ReportFacts(canReport=true,reportedByMe=true)
        openRoom(); loaded()
        compose.onNodeWithTag("profile_reported").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("profile_report").assertDoesNotExist()
        close()
        // can_report false: neither.
        profiles.facts=io.github.thiesi.chitchat.core.reports.ReportFacts(canReport=false,reportedByMe=false)
        openRoom(); loaded()
        compose.onNodeWithTag("profile_report").assertDoesNotExist(); compose.onNodeWithTag("profile_reported").assertDoesNotExist()
        close()
    }

    @Test fun dmCardReportIsGlobalAndAReportedPersonShowsOnlyTheCaption() {
        profiles.facts=io.github.thiesi.chitchat.core.reports.ReportFacts(canReport=true,reportedByMe=false)
        enter(); openDirect(); loaded()
        compose.onNodeWithTag("profile_report").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("report_dialog").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle {
            assertEquals("A DM card is global",io.github.thiesi.chitchat.core.reports.ReportTarget.Person(8,null),reports.state.value!!.target)
            assertEquals(io.github.thiesi.chitchat.feature.reports.ReportOrigin.Direct(8),reports.state.value!!.origin)
        }
        compose.onNodeWithTag("report_cancel").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("report_dialog").fetchSemanticsNodes().isEmpty() }
        // The caption comes only from the server's reported_by_me, on the next fresh card GET.
        profiles.facts=io.github.thiesi.chitchat.core.reports.ReportFacts(canReport=true,reportedByMe=true)
        openDirect(); loaded()
        compose.onNodeWithTag("profile_reported").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("profile_report").assertDoesNotExist()
        close()
        profiles.facts=null
        openDirect(); loaded()
        compose.onNodeWithTag("profile_report").assertDoesNotExist(); compose.onNodeWithTag("profile_reported").assertDoesNotExist()
        close()
    }

    @Test fun collapsedIgnoredRoomAuthorCanOpenExactProfileWithoutRevealingBodyOrReading() {
        enter(roomTarget=true,ignored=true); openRoom(); loaded()
        compose.onNodeWithTag("profile_username").assertTextEquals("Profile peer")
        compose.onNodeWithTag("profile_badge").assertTextEquals("Fixture badge")
        compose.onNodeWithText("Room 43 message 100").assertDoesNotExist()
        compose.waitUntil(5_000) { !room.state.value.atLatest }
        compose.runOnIdle {
            assertEquals(8L,profiles.calls.single().second.userId); assertEquals(43L,profiles.calls.single().second.roomId)
            assertEquals(7L,profiles.calls.single().first.user?.id); assertEquals("Kept room draft",room.state.value.draft)
            assertTrue(room.state.value.revealed.isEmpty()); assertEquals(0,api.rooms.sends); assertEquals(0,api.notices.posts)
        }
        close(); compose.runOnIdle { assertEquals("Kept room draft",room.state.value.draft) }
    }
    @Test fun blockedDirectPeerShowsGuestVisitFactsAndUnicodePlaceholderWithoutAccountActions() {
        profiles.guest=true; profiles.name="\uD83D\uDE42 Visitor"; enter(blocked=true); openDirect(); loaded()
        compose.onNodeWithTag("profile_username").assertTextEquals("\uD83D\uDE42 Visitor")
        compose.onNodeWithTag("profile_initial").assertExists() // Decoration: the name beside it is what's read.
        compose.onNode(hasText("Guest visit started",substring=true)).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText("Member since",substring=true)).assertDoesNotExist()
        compose.runOnIdle {
            assertNull(profiles.calls.single().second.roomId); assertEquals(8L,profiles.calls.single().second.userId)
            assertTrue(thread.state.value.context!!.relationship.blockedByMe)
            assertEquals("Kept direct draft",thread.state.value.draft); assertEquals(1,api.directs.sends)
        }
        compose.onNodeWithTag("author_confirm").assertDoesNotExist(); close()
    }
    @Test fun explicitRefreshDropsOldFactsOnDenialAndRecoversOnlyWithNewChoice() {
        enter(); openDirect(); loaded(); val original=checkNotNull(model.state.value.selection)
        compose.runOnIdle { profiles.failure=ApiFailure(FailureKind.HTTP,404,"user_not_found") }
        compose.onNodeWithTag("profile_refresh").performNativeTap()
        compose.waitUntil(5_000) { model.state.value.error?.status==404 && !model.state.value.loading }
        compose.onNodeWithTag("profile_username").assertDoesNotExist()
        compose.onNodeWithText(text(R.string.profile_unavailable)).assertIsDisplayed()
        compose.runOnIdle { assertEquals(2,profiles.calls.size); model.close(original); profiles.failure=null }
        compose.onNodeWithTag("profile_refresh").performNativeTap(); loaded()
        compose.runOnIdle { assertEquals(3,profiles.calls.size) }; close()
    }
    @Test fun configurationRetainsOneOriginalProfileGetAndTheChatDraft() {
        enter(); compose.runOnIdle { profiles.gate=CompletableDeferred() }; openDirect()
        compose.waitUntil(5_000) { profiles.calls.size==1 && model.state.value.loading }
        val choice=checkNotNull(model.state.value.selection)
        compose.activityRule.scenario.recreate(); compose.activityRule.scenario.onActivity(::install)
        compose.onNodeWithTag("profile_dialog").assertIsDisplayed()
        compose.runOnIdle { assertSame(choice,model.state.value.selection); assertEquals(1,profiles.calls.size); profiles.gate!!.complete(Unit) }
        loaded(); close(); compose.runOnIdle { assertEquals("Kept direct draft",thread.state.value.draft); assertEquals(1,profiles.calls.size) }
    }
    @Test fun genuineBackgroundRetiresPrivateSelectionAndNeverReplaysOnResume() {
        enter(); compose.runOnIdle { profiles.gate=CompletableDeferred(); profiles.ignoreCancellation=true }; openDirect()
        compose.waitUntil(5_000) { profiles.calls.size==1 }
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertNull(model.state.value.selection)
        profiles.gate!!.complete(Unit)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.onNodeWithTag("profile_dialog").assertDoesNotExist()
        compose.runOnIdle { assertNull(model.state.value.snapshot); assertEquals(1,profiles.calls.size) }
    }
    @Test fun replacingOwnerCannotPublishLateProfileFactsIntoTheNewSession() {
        enter(); compose.runOnIdle { profiles.gate=CompletableDeferred(); profiles.ignoreCancellation=true }; openDirect()
        compose.waitUntil(5_000) { profiles.calls.size==1 }
        compose.runOnIdle { sessions.state.value=sessions.state.value.copy(generation=sessions.state.value.generation+1) }
        compose.onNodeWithTag("profile_dialog").assertDoesNotExist()
        compose.runOnIdle { profiles.gate!!.complete(Unit) }
        compose.runOnIdle { assertNull(model.state.value.snapshot); assertEquals(1,profiles.calls.size) }
    }
    @Test fun closeProfileThenOnePhysicalComposerTapAcquiresImeAndSendsCompleteDraft() {
        enter(); openDirect(); loaded(); close()
        compose.runOnIdle { assertEquals("Kept direct draft",thread.state.value.draft) }
        val body="Profile draft\nsecond line"
        compose.tapNativeInput("dm_composer",{ ime }).performTextReplacement(body)
        assertEquals(body,compose.onNodeWithTag("dm_composer").fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        compose.onNodeWithTag("dm_send").assertIsDisplayed().assertIsEnabled().performNativeTap()
        compose.waitUntil(5_000) { thread.state.value.messages.any { it.body==body } && thread.state.value.draft.isEmpty() }
        compose.runOnIdle { assertEquals(2,api.directs.sends); assertEquals(1,profiles.calls.size); assertFalse(thread.state.value.uncertainSend) }
    }

    private inner class Profiles: ProfileOperations {
        override val session=sessions.state
        val calls=CopyOnWriteArrayList<Pair<SessionState,ProfileRequest>>()
        var gate: CompletableDeferred<Unit>?=null; var failure: ApiFailure?=null
        var ignoreCancellation=false; var guest=false; var name="Profile peer"
        @Volatile var facts: io.github.thiesi.chitchat.core.reports.ReportFacts?=null
        override suspend fun load(expected: SessionState, request: ProfileRequest): ProfileSnapshot {
            calls+=expected to request
            gate?.let { if (ignoreCancellation) withContext(NonCancellable) { it.await() } else it.await() }
            failure?.let { throw it }
            return ProfileSnapshot(BasicProfile(request.userId,name,"2026-01-02T12:00:00Z","Fixture badge",guest,true,0,true),request.roomId,true,facts)
        }
    }
}
