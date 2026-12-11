package io.github.thiesi.chitchat.theme

import android.content.res.Configuration
import io.github.thiesi.chitchat.testing.openTab
import android.os.Build
import android.view.ContextThemeWrapper
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks // THEME_ONLY
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.app.SettingsViewModel
import io.github.thiesi.chitchat.app.ChitChatApp
import io.github.thiesi.chitchat.core.direct.*
import io.github.thiesi.chitchat.core.rooms.*
import io.github.thiesi.chitchat.core.search.*
import io.github.thiesi.chitchat.core.server.*
import io.github.thiesi.chitchat.core.session.*
import io.github.thiesi.chitchat.core.settings.*
import io.github.thiesi.chitchat.feature.account.AccountViewModel
import io.github.thiesi.chitchat.feature.account.TestAccounts
import io.github.thiesi.chitchat.feature.auth.*
import io.github.thiesi.chitchat.feature.conversation.ConversationViewModel
import io.github.thiesi.chitchat.feature.direct.*
import io.github.thiesi.chitchat.feature.notifications.NotificationCenterViewModel
import io.github.thiesi.chitchat.feature.rooms.RoomsViewModel
import io.github.thiesi.chitchat.feature.search.MessageSearchViewModel
import io.github.thiesi.chitchat.feature.targets.MessageTargetViewModel
import io.github.thiesi.chitchat.testing.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import java.io.File
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import io.github.thiesi.chitchat.core.media.*
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.ui.AttachmentPickerOverride
import io.github.thiesi.chitchat.core.ui.LocalAttachmentPickerOverride
import io.github.thiesi.chitchat.feature.conversation.RoomAttachmentPhase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Synthetic owned-window captures; no input or live mutations. */
@OptIn(ExperimentalTestApi::class)
class ThemePresentationJourneyTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    private val sessions=TestSessions()
    private val api=NativeChatFixtures(sessions)
    private val store=object: SettingsStore {
        override val settings=MutableStateFlow(AppSettings())
        override suspend fun saveServer(server: ServerAddress?) { settings.value=settings.value.copy(server=server) }
        override suspend fun saveTheme(theme: ThemePreference) { settings.value=settings.value.copy(theme=theme) }
        override suspend fun savePureBlack(enabled: Boolean) { settings.value=settings.value.copy(pureBlack=enabled) } // THEME_ONLY
    }
    private lateinit var settings: SettingsViewModel
    private lateinit var room: ConversationViewModel
    private lateinit var directory: RoomsViewModel
    private lateinit var inbox: DirectInboxViewModel
    private lateinit var thread: DirectThreadViewModel
    private lateinit var notices: NotificationCenterViewModel
    private lateinit var search: MessageSearchViewModel
    private var observedFontScale=0f
    // Synthetic attach states: a one-shot picker and a transport that holds the READY bytes.
    private val budget=AttachmentMemoryBudget(12L*1024*1024)
    private val wire=CaptureUploads()
    private var nextPick: () -> PickedAttachmentRead={ error("No pick scheduled") }
    private val picker=AttachmentPickerOverride { _,_,deliver -> deliver(nextPick()) }
    private var observedWidth=0f
    private var observedHeight=0f
    private fun text(id: Int)=InstrumentationRegistry.getInstrumentation().targetContext.getString(id)
    private fun back() { compose.onNodeWithContentDescription(text(R.string.back)).assertIsDisplayed().performNativeTap() }
    /** From a tab root, which has no Back button (P-76). */
    private fun rootBack() { androidx.test.espresso.Espresso.pressBack() }
    private fun SemanticsNodeInteraction.reveal(): SemanticsNodeInteraction {
        var parent=fetchSemanticsNode().parent
        while(parent!=null) {
            if(parent.config.contains(SemanticsActions.ScrollBy)) { performScrollTo();break }
            parent=parent.parent
        }
        return assertIsDisplayed()
    }

    private fun install(mode: Int,large: Boolean) {
        if(Build.VERSION.SDK_INT>=34) compose.enableAccessibilityChecks() // THEME_ONLY
        runBlocking {
            store.saveTheme(if(mode==0) ThemePreference.LIGHT else ThemePreference.DARK)
            store.savePureBlack(mode==2) // THEME_ONLY
        }
        compose.activityRule.scenario.onActivity { activity ->
            activity.enableEdgeToEdge()
            settings=ViewModelProvider(activity,SettingsViewModel.factory(store))[SettingsViewModel::class.java]
            val auth=ViewModelProvider(activity,AuthViewModel.factory(sessions))[AuthViewModel::class.java]
            val account=ViewModelProvider(activity,AccountViewModel.factory(TestAccounts(auth.state)))[AccountViewModel::class.java]
            val rooms=object: RoomOperations {
                override val session=sessions.state
                private val rows=listOf(RoomInfo(43,"studio","Room 43","A shared room","private",0,0,8,"member",false,"none",12,88,
                        activeCount=4,lastActivityAt="2025-10-12T09:30:00Z",unreadMentionCount=1), // An earlier year: the same text on every run.
                    RoomInfo(42,"lounge","Lounge","Conversation and questions","public",0,0,8,"member",false,"none",3,97))
                override suspend fun list()=rows
                override suspend fun detail(roomId: Long)=rows.single { it.id==roomId }
                override suspend fun join(roomId: Long): RoomInfo=error("No membership mutation in a capture")
                override suspend fun leave(roomId: Long) { error("No membership mutation in a capture") }
                override suspend fun create(input: CreateRoom): RoomInfo=error("No room creation in a capture")
            }
            directory=ViewModelProvider(activity,RoomsViewModel.factory(rooms))[RoomsViewModel::class.java]
            room=ViewModelProvider(activity,ConversationViewModel.factory(api.rooms,attachmentBudget=budget,uploads=wire))[ConversationViewModel::class.java]
            val directs=object: DirectOperations by api.directs {
                // #447: `by` forwards the fresh overload to api.directs too, so it must be overridden here or this inbox is bypassed.
                override suspend fun inbox(fresh: Boolean)=inbox()
                override suspend fun inbox(): DirectInbox {
                    val last=api.directs.history(8,null,1).messages.single()
                    return DirectInbox(listOf(DirectConversation(last.sender,
                        DirectPreview(last.id,last.body,last.createdAt,last.outgoing,last.deleted,last.editedAt,last.attachment),100)),
                        api.privacy,api.policy.display)
                }
            }
            inbox=ViewModelProvider(activity,DirectInboxViewModel.factory(directs))[DirectInboxViewModel::class.java]
            thread=ViewModelProvider(activity,DirectThreadViewModel.factory(api.directs))[DirectThreadViewModel::class.java]
            notices=ViewModelProvider(activity,NotificationCenterViewModel.factory(api.notices))[NotificationCenterViewModel::class.java]
            val targets=ViewModelProvider(activity,MessageTargetViewModel.factory(api.lookups))[MessageTargetViewModel::class.java]
            val searches=object: MessageSearchOperations {
                override val session=sessions.state
                override suspend fun search(expected: SessionState,request: MessageSearchRequest): MessageSearchPage=
                    error("No search POST in a capture")
            }
            search=ViewModelProvider(activity,MessageSearchViewModel.factory(searches))[MessageSearchViewModel::class.java]
            val context=ContextThemeWrapper(activity,activity.theme)
            context.applyOverrideConfiguration(Configuration(activity.resources.configuration).apply { if(large) fontScale=2f })
            activity.setContentView(ComposeView(context).apply { setContent {
                val density=LocalDensity.current
                BoxWithConstraints(Modifier.fillMaxSize().testTag("theme_capture_root")) {
                    val width=maxWidth.value;val height=maxHeight.value
                    SideEffect { observedFontScale=density.fontScale;observedWidth=width;observedHeight=height }
                    CompositionLocalProvider(LocalAttachmentPickerOverride provides picker) {
                    ChitChatApp(settings,auth,account,directory,room,directInbox=inbox,directThread=thread,
                        notifications=notices,messageTargets=targets,search=search,onThemeChanged={ dark ->
                            activity.enableEdgeToEdge(
                                statusBarStyle=SystemBarStyle.auto(android.graphics.Color.TRANSPARENT,android.graphics.Color.TRANSPARENT) { dark },
                                navigationBarStyle=SystemBarStyle.auto(android.graphics.Color.TRANSPARENT,android.graphics.Color.TRANSPARENT) { dark })
                        })
                    }
                }
            } })
        }
        compose.waitUntil(5_000) { sessions.state.value.phase==SessionPhase.NO_SERVER }
        compose.waitUntil(5_000) { settings.state.value.let { it.hasLoadedSettings && it.settings==store.settings.value } }
        compose.waitForIdle()
        assertEquals(if(large) 2f else compose.activity.resources.configuration.fontScale,observedFontScale,0.01f)
        // Comparison asserts 360dp; ordinary CI records its actual size.
        val args=InstrumentationRegistry.getArguments()
        args.getString("expectedCaptureWidthDp")?.toFloat()?.let { assertEquals(it,observedWidth,0.5f) }
        args.getString("expectedCaptureHeightDp")?.toFloat()?.let { assertEquals(it,observedHeight,0.5f) }
    }

    private fun captures(mode: Int,large: Boolean) {
        install(mode,large)
        val label=(when(mode) { 0 -> "light";1 -> "dark";else -> "black" })+if(large) "-font200" else "-default"
        capture(label,"server")
        compose.runOnIdle { runBlocking { store.saveServer((ServerAddress.parse("chat.example.test") as AddressResult.Valid).address) } }
        compose.waitUntil(5_000) { sessions.state.value.phase==SessionPhase.ANONYMOUS }
        capture(label,"auth")
        compose.runOnIdle {
            runBlocking { sessions.signIn("Viewer","fixture-password") }
            sessions.state.value=sessions.state.value.copy(chatPolicy=api.policy,privacy=api.privacy)
        }
        compose.openTab("activity").assertExists()
        // The signed-in hub is the You tab (navigation shell); its capture keeps the "home" name.
        compose.openTab("you").performNativeTap();capture(label,"home")
        compose.onNodeWithTag("you_appearance").reveal().performNativeTap()
        compose.onNodeWithText(text(R.string.appearance)).assertExists();capture(label,"settings");back()
        compose.openTab("rooms").performNativeTap()
        compose.waitUntil(5_000) { directory.state.value.loaded && !directory.state.value.busy }
        capture(label,"rooms")
        compose.onNodeWithText("Room 43").assertIsDisplayed().performNativeTap()
        compose.waitUntil(5_000) { room.state.value.let { it.loaded && !it.busy && it.roomId==43L } }
        compose.onNodeWithTag("conversation_composer").assertHeightIsAtLeast(48.dp).assertIsDisplayed()
        capture(label,"room")
        attachCaptures(label)
        markerCaptures(label)
        back()
        compose.openTab("direct").performNativeTap()
        compose.waitUntil(5_000) { inbox.state.value.let { it.inbox!=null && !it.busy } }
        compose.onNodeWithTag("dm_inbox").performScrollToNode(hasTestTag("dm_conversation:8"))
        capture(label,"direct")
        compose.onNodeWithTag("dm_conversation:8").assertIsDisplayed().performNativeTap()
        compose.waitUntil(5_000) { thread.state.value.let { it.loaded && !it.busy && it.peerId==8L } }
        compose.onNodeWithTag("dm_composer").assertHeightIsAtLeast(48.dp).assertIsDisplayed()
        capture(label,"thread");back();rootBack()
        compose.openTab("activity").performNativeTap()
        compose.waitUntil(5_000) { notices.state.value.loaded && !notices.state.value.busy }
        capture(label,"activity");rootBack()
        compose.openTab("you").performNativeTap();compose.onNodeWithTag("you_account").reveal().performNativeTap()
        capture(label,"account");back()
        compose.openTab("rooms").performNativeTap();compose.onNodeWithTag("message_search_open").performNativeTap()
        compose.waitUntil(5_000) { search.state.value.entry!=null }
        capture(label,"search")
        compose.runOnIdle { assertEquals(1,api.rooms.sends);assertEquals(0,api.notices.posts) }
    }

    private fun attachCaptures(label: String) {
        val original=sessions.state.value.attachmentPolicy
        fun policy(value: AttachmentPolicy) { compose.runOnIdle { sessions.state.value=sessions.state.value.copy(attachmentPolicy=value) } }
        fun settledPhase() { compose.waitUntil(5_000) { room.drafts.value[43]?.attachment?.phase.let { it!=null && it!=RoomAttachmentPhase.PREPARING } } }
        fun pick(read: PickedAttachmentRead,photo: Boolean) {
            nextPick={ read }
            compose.onNodeWithTag("conversation_attach").reveal().assertIsEnabled().performNativeTap()
            compose.onNodeWithTag(if(photo) "attach_photo" else "attach_file").performNativeTap()
            settledPhase()
        }
        fun remove() {
            compose.onNodeWithTag("attachment_card_remove").performNativeTap()
            compose.waitUntil(5_000) { room.drafts.value[43]?.attachment==null }
        }
        // Photo cleaned of location metadata.
        pick(PickedAttachmentRead("photo.jpg","image/jpeg") { ByteArrayInputStream(captureJpeg()) },photo=true)
        capture(label,"room-attach-photo");remove()
        // An image type the app recognizes but can't clean: explicit choice.
        pick(PickedAttachmentRead("IMG_0001.heic","image/heic") { ByteArrayInputStream(HEIF_HEADER) },photo=true)
        capture(label,"room-attach-privacy");remove()
        // Sending, then not sure it arrived, then the explicit no-match dialog.
        pick(PickedAttachmentRead("notes.txt","text/plain") { ByteArrayInputStream("Synthetic capture notes".toByteArray()) },photo=false)
        compose.onNodeWithTag("conversation_send").assertIsEnabled().performNativeTap()
        compose.waitUntil(5_000) { wire.calls==1 }
        capture(label,"room-attach-sending")
        compose.runOnIdle { wire.unknown() }
        compose.waitUntil(5_000) { room.drafts.value[43]?.attachment?.phase==RoomAttachmentPhase.UNKNOWN && !room.state.value.busy }
        capture(label,"room-attach-unknown")
        compose.onNodeWithTag("attachment_card_check_history").reveal().performNativeTap()
        compose.waitUntil(5_000) { room.state.value.attachmentReview?.phase==io.github.thiesi.chitchat.feature.conversation.RoomAttachmentReviewPhase.DUPLICATE_RISK }
        compose.onNodeWithTag("attach_review_accept").performNativeTap()
        compose.waitUntil(5_000) { room.drafts.value[43]?.attachment?.phase==RoomAttachmentPhase.READY }
        remove()
        // Server limit pre-check with the real figures; no POST.
        policy(AttachmentPolicy.Known(10,setOf("text/plain"),emptySet(),UploadRateLimits(UploadRateLimit(10,3_600),UploadRateLimit(10,3_600))))
        pick(PickedAttachmentRead("report.txt","text/plain") { ByteArrayInputStream("Twenty bytes of text".toByteArray()) },photo=false)
        capture(label,"room-attach-too-large");remove()
        // Unreadable file settings: explanation instead of a picker.
        policy(AttachmentPolicy.Invalid)
        compose.onNodeWithTag("conversation_attach").reveal().performNativeTap()
        compose.onNodeWithTag("attach_unavailable").assertExists()
        capture(label,"room-attach-settings")
        policy(original)
        compose.runOnIdle { assertEquals(1,wire.calls);assertEquals(0,api.rooms.sends) }
    }

    /** The Details marker's failed then uncertain shapes (gap-audit F3), from fixture send outcomes only. */
    private fun markerCaptures(label: String) {
        fun send(body: String,failure: ApiFailure?) {
            compose.runOnIdle { api.rooms.sendFailure=failure;assertTrue(room.updateDraft(sessions.state.value,43,body)) }
            compose.onNodeWithTag("conversation_send").reveal().assertIsEnabled().performNativeTap()
            compose.waitUntil(5_000) { !room.state.value.busy && !room.state.value.sending }
        }
        // A local validation failure (no POST): the failed octagon. Editing the draft clears it.
        send("/ping",null)
        compose.waitUntil(5_000) { room.state.value.validation!=null }
        compose.onNodeWithTag("attention_badge:failed",useUnmergedTree=true).assertExists()
        capture(label,"room-marker-failed")
        // Then an unknown outcome: uncertain takes precedence over the earlier error.
        send("Synthetic unconfirmed send",ApiFailure(FailureKind.TIMEOUT))
        compose.waitUntil(5_000) { room.state.value.uncertainSend }
        compose.onNodeWithTag("attention_badge:uncertain",useUnmergedTree=true).assertExists()
        capture(label,"room-marker-uncertain")
        compose.runOnIdle { api.rooms.sendFailure=null }
    }

    private fun capture(label: String,scene: String) {
        compose.waitForIdle()
        if(Build.VERSION.SDK_INT>=34) try { compose.onRoot().tryPerformAccessibilityChecks() } catch(failure: Throwable) { failure.addSuppressed(LayoutEvidence(layoutEvidence(failure.message.orEmpty()))); throw failure } // THEME_ONLY
        if(Build.VERSION.SDK_INT<28) return
        val args=InstrumentationRegistry.getArguments()
        val output=args.getString("additionalTestOutputDir")?.let(::File)
            ?: checkNotNull(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null))
        val folder=File(output,"ccm-theme-presentation");check(folder.isDirectory || folder.mkdirs())
        val node=compose.onNodeWithTag("theme_capture_root")
        var ancestor: androidx.compose.ui.semantics.SemanticsNode?=node.fetchSemanticsNode()
        while(ancestor!=null) { check(!ancestor.config.contains(SemanticsProperties.IsPopup));ancestor=ancestor.parent }
        val image=node.captureToImage().asAndroidBitmap()
        try { File(folder,"theme-$label-$scene.png").outputStream().use { check(image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)) } }
        finally { image.recycle() }
        // Configuration only; no account/message content.
        File(folder,"theme-$label-configuration.json").writeText("{\"fontScale\":$observedFontScale,\"widthDp\":$observedWidth,\"heightDp\":$observedHeight}")
    }

    /**
     * Failure-only, content-free evidence for an ATF result: for each reported "View with bounds"
     * rectangle, the matching semantics nodes and their ancestor chains (role, test tag, screen
     * bounds, click action and merge flag; never text), plus the transcript, attachment card and
     * composer bounds. It is attached as a suppressed exception; the ATF failure itself is
     * rethrown unchanged, and passing checks never reach this.
     */
    private class LayoutEvidence(evidence: String) : Throwable(evidence, null, false, false)

    private fun layoutEvidence(message: String): String {
        val lines=mutableListOf<String>()
        fun describe(node: androidx.compose.ui.semantics.SemanticsNode): String {
            val c=node.config
            val b=node.boundsInRoot.let { r -> val o=node.positionOnScreen-node.positionInRoot
                "[${(r.left+o.x).toInt()},${(r.top+o.y).toInt()}][${(r.right+o.x).toInt()},${(r.bottom+o.y).toInt()}]" }
            return "id=${node.id} role=${c.getOrElseNullable(SemanticsProperties.Role) { null }} tag=${c.getOrElseNullable(SemanticsProperties.TestTag) { null }} " +
                "bounds=$b click=${c.contains(androidx.compose.ui.semantics.SemanticsActions.OnClick)} merged=${c.isMergingSemanticsOfDescendants}"
        }
        val root=compose.onRoot(useUnmergedTree=true).fetchSemanticsNode()
        val all=generateSequence(listOf(root)) { level -> level.flatMap { it.children }.takeIf { it.isNotEmpty() } }.flatten().take(2_000).toList()
        Regex("""View with bounds: \[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]""").findAll(message).take(4).forEach { m ->
            val (l,t,r,b)=m.destructured.toList().map(String::toInt)
            lines+="flagged [$l,$t][$r,$b]"
            // ATF reports clipped bounds, so rank clickable or merged nodes by their overlap with the rectangle.
            fun screen(n: androidx.compose.ui.semantics.SemanticsNode)=n.boundsInRoot.translate(n.positionOnScreen-n.positionInRoot)
            val flagged=androidx.compose.ui.geometry.Rect(l.toFloat(),t.toFloat(),r.toFloat(),b.toFloat())
            all.filter { n -> n.config.contains(androidx.compose.ui.semantics.SemanticsActions.OnClick) || n.config.isMergingSemanticsOfDescendants }
                .map { n -> n to screen(n).intersect(flagged).let { if (it.isEmpty) 0f else it.width*it.height } }
                .filter { it.second>0f }.sortedByDescending { it.second }.map { it.first }
                .take(3).forEach { hit ->
                generateSequence(hit) { it.parent }.take(12).forEachIndexed { depth,n -> lines+="  ${"  ".repeat(depth)}${describe(n)}" }
            }
        }
        listOf("bounded_header","header_more","conversation_timeline","attachment_card","conversation_composer","conversation_send").forEach { tag ->
            lines+="$tag: "+(all.firstOrNull { it.config.getOrElseNullable(SemanticsProperties.TestTag) { null }==tag }?.let(::describe) ?: "absent")
        }
        return lines.take(80).joinToString(" | ")
    }

    @Test fun capturesLightDefault()=captures(0,false)
    @Test fun capturesDarkDefault()=captures(1,false)
    @Test fun capturesPureBlackDefault()=captures(2,false) // THEME_ONLY
    @Test fun capturesLightFont200()=captures(0,true)
    @Test fun capturesDarkFont200()=captures(1,true)
    @Test fun capturesPureBlackFont200()=captures(2,true) // THEME_ONLY

    // Nested, not top-level: the comparison helper copies this fixture under another class name,
    // and file-private top-level classes would then clash in the same package.
    /** A small real JPEG without location data; the cleaner keeps its pixels and orientation. */
    private fun captureJpeg(): ByteArray {
        val bitmap=android.graphics.Bitmap.createBitmap(16,12,android.graphics.Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.rgb(240,106,59))
        return try { ByteArrayOutputStream().also { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG,90,it)) }.toByteArray() }
        finally { bitmap.recycle() }
    }

    /** An ISO-BMFF header with a HEIC brand: recognized as an image the app can't clean. */
    private val HEIF_HEADER=byteArrayOf(0,0,0,24,0x66,0x74,0x79,0x70,0x68,0x65,0x69,0x63,0,0,0,0,
        0x6d,0x69,0x66,0x31,0x68,0x65,0x69,0x63,0,0,0,0)

    /** Holds the READY allocation like the real transport; unknown() reports a full body then a lost connection. */
    private class CaptureUploads : AttachmentUploadOperations {
        @Volatile var calls=0
        private val stop=CompletableDeferred<Unit>()
        private val result=CompletableDeferred<RoomUploadReceipt>()
        private val facts=kotlinx.coroutines.flow.MutableStateFlow(UploadTransferFacts(23,fileBytesBuffered=9,multipartSizeBytes=200,
            multipartAttemptedUpperBound=80,writerStarted=true,writerRunning=true))
        fun unknown() {
            facts.value=facts.value.copy(fileBytesBuffered=23,multipartAttemptedUpperBound=200,requestBodyEndObserved=true,requestBodyEndBytes=200)
            stop.complete(Unit);result.completeExceptionally(ApiFailure(FailureKind.NETWORK))
        }
        override suspend fun room(expected: SessionState,roomId: Long,retained: RetainedAttachmentPreparation,
            ready: AttachmentPreparation.Ready,caption: String,replyId: Long?,
            onTransfer: (kotlinx.coroutines.flow.StateFlow<UploadTransferFacts>) -> Unit): RoomUploadReceipt {
            val hold=checkNotNull(retained.holdUpload(ready));calls++
            try { onTransfer(facts);return result.await() }
            finally {
                withContext(NonCancellable) { stop.await() }
                facts.value=facts.value.copy(writerRunning=false,callbackFinished=true,stopped=true)
                hold.close()
            }
        }
        override suspend fun direct(expected: SessionState,peerId: Long,retained: RetainedAttachmentPreparation,
            ready: AttachmentPreparation.Ready,caption: String,replyId: Long?,
            onTransfer: (kotlinx.coroutines.flow.StateFlow<UploadTransferFacts>) -> Unit): DirectUploadReceipt=error("Room captures only")
    }
}
