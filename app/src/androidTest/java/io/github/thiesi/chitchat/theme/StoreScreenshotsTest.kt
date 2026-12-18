package io.github.thiesi.chitchat.theme

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.app.ChitChatApp
import io.github.thiesi.chitchat.app.SettingsViewModel
import io.github.thiesi.chitchat.core.conversation.*
import io.github.thiesi.chitchat.core.direct.*
import io.github.thiesi.chitchat.core.media.*
import io.github.thiesi.chitchat.core.mutations.AuthorMessageActions
import io.github.thiesi.chitchat.core.notifications.*
import io.github.thiesi.chitchat.core.reports.*
import io.github.thiesi.chitchat.core.rooms.*
import io.github.thiesi.chitchat.core.search.*
import io.github.thiesi.chitchat.core.server.*
import io.github.thiesi.chitchat.core.session.*
import io.github.thiesi.chitchat.core.settings.*
import io.github.thiesi.chitchat.core.ui.AttachmentPickerOverride
import io.github.thiesi.chitchat.core.ui.FixedNetwork
import io.github.thiesi.chitchat.core.ui.LocalAttachmentPickerOverride
import io.github.thiesi.chitchat.core.ui.ReceivedSource
import io.github.thiesi.chitchat.feature.account.AccountViewModel
import io.github.thiesi.chitchat.feature.account.TestAccounts
import io.github.thiesi.chitchat.feature.auth.AuthViewModel
import io.github.thiesi.chitchat.feature.auth.TestSessions
import io.github.thiesi.chitchat.feature.conversation.ConversationViewModel
import io.github.thiesi.chitchat.feature.conversation.RoomAttachmentPhase
import io.github.thiesi.chitchat.feature.direct.DirectInboxViewModel
import io.github.thiesi.chitchat.feature.direct.DirectThreadViewModel
import io.github.thiesi.chitchat.feature.notifications.NotificationCenterViewModel
import io.github.thiesi.chitchat.feature.reports.LocalReports
import io.github.thiesi.chitchat.feature.reports.ReportViewModel
import io.github.thiesi.chitchat.feature.rooms.RoomsViewModel
import io.github.thiesi.chitchat.feature.search.MessageSearchViewModel
import io.github.thiesi.chitchat.testing.NativeChatFixtures
import io.github.thiesi.chitchat.testing.openTab
import java.io.ByteArrayInputStream
import java.io.File
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

/** Play listing screenshots: the real app with invented people and messages. Run on its own branch only, never in CI's suite. */
@OptIn(ExperimentalTestApi::class)
class StoreScreenshotsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val now = Instant.now()
    private fun ago(minutes: Long) = now.minus(Duration.ofMinutes(minutes)).toString()
    /** Both photos are CC0 (StockSnap AEZFIY52F7, cropped, and CJTVRG2IOX). */
    private val pickedBytes by lazy { instrumentation.context.assets.open("store_tomatoes.jpg").readBytes() }
    private val photoBytes by lazy { instrumentation.context.assets.open("store_photo.jpg").readBytes() }
    private val sessions = TestSessions()
    private val fixtures = NativeChatFixtures(sessions)
    private val privacy = MessagePrivacy(DirectPrivacy(false, false, "admin", "for up to 30 days", 30),
        RevisionPrivacy(false, "super_admin", true, true, false))
    private val store = object : SettingsStore {
        override val settings = MutableStateFlow(AppSettings())
        override suspend fun saveServer(server: ServerAddress?) { settings.value = settings.value.copy(server = server) }
        override suspend fun saveTheme(theme: ThemePreference) { settings.value = settings.value.copy(theme = theme) }
        override suspend fun savePureBlack(enabled: Boolean) { settings.value = settings.value.copy(pureBlack = enabled) }
    }

    private val mara = MessagePerson(11, "Mara"); private val jonas = MessagePerson(12, "Jonas")
    private val ines = MessagePerson(13, "Ines"); private val theo = MessagePerson(14, "Theo")
    private val priya = MessagePerson(15, "Priya"); private val nora = MessagePerson(7, "Nora")

    private fun photo(id: Long, direct: Boolean = false) = MessageAttachment(id, "lake.jpg", "image/jpeg", 2_300_000, "0".repeat(64), true, 4000, 3000,
        AttachmentPreview((if (direct) "/api/v1/direct-messages/attachments/download.php" else "/api/v1/attachments/download.php") + "?id=$id&variant=preview",
            1024, 768, "image/webp", 120_000, "0".repeat(64)))

    private fun message(room: Long, id: Long, who: MessagePerson, minutes: Long, body: String?, attachment: MessageAttachment? = null,
        reply: RoomMessage? = null, reactions: List<MessageReaction> = emptyList(), mentions: List<MessageMention> = emptyList()) =
        RoomMessage(id, room, who.id, who.username, "text", body, false, ago(minutes), attachment,
            reply?.let { MessageReply("room", it.id, true, ReplyMessage(it.id, MessagePerson(it.senderId!!, it.username), "text", it.body, false)) },
            mentions, reactions, authorActions = AuthorMessageActions(who.id == 7L, who.id == 7L))
    private fun reaction(emoji: String, vararg users: MessagePerson) = MessageReaction(emoji, users.toList(), users.any { it.id == 7L })

    private val sailing: List<RoomMessage> = run {
        val plan = message(1, 101, mara, 46, "The boat’s back in the water! Who’s in for Saturday?", reactions = listOf(reaction("\uD83C\uDF89", jonas, ines, theo, nora)))
        val ask = message(1, 102, jonas, 41, "Me! I’ll bring coffee and the big thermos.")
        listOf(plan, ask,
            message(1, 103, nora, 38, "Count me in. Same time as last week?", reply = plan),
            message(1, 104, mara, 36, "Ten at the pier."),
            message(1, 105, ines, 21, "Last night from the hill. Not even a filter!", attachment = photo(70), reactions = listOf(reaction("\u2764\uFE0F", mara, theo, nora), reaction("\uD83D\uDE2E", jonas))),
            message(1, 106, theo, 9, "@Nora could you bring the spare life jackets?", mentions = listOf(MessageMention(7, "Nora", false))),
            message(1, 107, nora, 7, "Already in the car \uD83D\uDC4D"))
    }
    private val garden: List<RoomMessage> = listOf(
        message(2, 201, priya, 95, "Seed swap on Sunday, tables are up from two."),
        message(2, 202, theo, 88, "I have far too many tomato plants again.", reactions = listOf(reaction("\uD83D\uDE02", priya, mara, nora))),
        message(2, 203, nora, 84, "I’ll take two. Actually, make it three."),
        message(2, 204, theo, 83, "Deal. They’re looking for a good home."),
        message(2, 205, priya, 34, "We still need someone for the watering rota next week. Any takers?"),
        message(2, 206, jonas, 30, "Tuesday and Thursday work for me."),
        message(2, 207, nora, 28, "Then I’ll take the weekend.", reactions = listOf(reaction("\u2764\uFE0F", priya))),
        message(2, 208, priya, 26, "You two are the best. Cake’s on me."))
    private val spam: List<RoomMessage> = garden.take(4) + message(2, 209, MessagePerson(31, "best_deals_4u"), 2, "Cheap followers, click my link now!!! Limited offer!!!")
    @Volatile private var gardenRows = garden

    private fun room(id: Long, key: String, name: String, info: String, visibility: String, unread: Int, active: Int, last: Long, mentions: Int = 0, read: Long? = null) =
        RoomInfo(id, key, name, info, visibility, 0, 0, 11, "member", false, "none", unread, read, activeCount = active, lastActivityAt = ago(last), unreadMentionCount = mentions)
    private val rooms = listOf(
        room(1, "sailing", "Sailing crew", "Trips, weather and who brings coffee", "public", 2, 5, 7, 1, 107),
        room(2, "garden", "Community garden", "Seeds, tools and spare tomatoes", "public", 0, 3, 26, 0, 208),
        room(3, "filmnight", "Film night", "Fridays at eight. Vote for the next one!", "public", 4, 2, 51),
        room(4, "repair", "Repair café", "Bring it broken, take it home fixed", "public", 0, 1, 130),
        room(5, "boardgames", "Board games", "Who’s free on Wednesday?", "private", 0, 0, 260),
        room(6, "books", "Book club", "This month: something short", "private", 1, 0, 345))

    private val roomOperations = object : RoomOperations {
        override val session = sessions.state
        override suspend fun list() = rooms
        override suspend fun detail(roomId: Long) = rooms.single { it.id == roomId }
        override suspend fun join(roomId: Long): RoomInfo = error("No join in a screenshot")
        override suspend fun leave(roomId: Long) { error("No leave in a screenshot") }
        override suspend fun create(input: CreateRoom): RoomInfo = error("No room creation in a screenshot")
    }
    private val conversations = object : ConversationOperations {
        override val session: StateFlow<SessionState> = sessions.state
        private fun rows(id: Long) = if (id == 1L) sailing else gardenRows
        override suspend fun context(roomId: Long) = ConversationContext(rooms.single { it.id == roomId }, fixtures.policy)
        override suspend fun history(roomId: Long, beforeId: Long?, limit: Int): MessagePage {
            val rows = rows(roomId).filter { beforeId == null || it.id < beforeId }.takeLast(limit)
            return MessagePage(rows, rows.firstOrNull()?.id, false)
        }
        override suspend fun pings(roomId: Long) = emptyList<RoomPing>()
        override suspend fun send(roomId: Long, body: String, replyId: Long?): SendResult = error("No sends in a screenshot")
        override suspend fun read(roomId: Long, messageId: Long) = messageId
    }
    private fun direct(id: Long, peer: MessagePerson, out: Boolean, minutes: Long, body: String?, attachment: MessageAttachment? = null, reactions: List<MessageReaction> = emptyList()) =
        DirectMessage(id, if (out) nora else peer, if (out) peer else nora, body, ago(minutes - 1), ago(minutes), out, false, null, out, out, null, emptyList(), reactions, attachment)
    private val thread = listOf(
        direct(301, ines, false, 64, "Did you find the old chart of the lake?"),
        direct(302, ines, true, 61, "Yes! It was behind the bookshelf the whole time."),
        direct(303, ines, false, 60, "Of course it was \uD83D\uDE04"),
        direct(304, ines, true, 58, "Want to borrow it before Saturday?"),
        direct(305, ines, false, 15, "Yes please. I’ll trade you for this one:", photo(71, true), listOf(reaction("\u2764\uFE0F", nora))),
        direct(306, ines, true, 12, "Wow. That’s going on the wall."))
    private fun conversation(peer: MessagePerson, id: Long, minutes: Long, out: Boolean, body: String?, unread: Int, attachment: MessageAttachment? = null) =
        DirectConversation(peer, DirectPreview(id, body, ago(minutes), out, false, null, attachment), unread)
    private val directs = object : DirectOperations {
        override val session: StateFlow<SessionState> = sessions.state
        override suspend fun inbox() = DirectInbox(listOf(
            conversation(theo, 401, 4, false, "Found them! Two big, one small.", 2),
            conversation(ines, 306, 12, true, "Wow. That’s going on the wall.", 0),
            conversation(mara, 402, 73, false, "Can you take the first shift at the pier?", 1),
            conversation(priya, 403, 190, true, "Thank you for the basil!", 0),
            conversation(jonas, 404, 305, false, "Coffee tomorrow?", 0)), privacy, DisplayPreferences())
        override suspend fun context(peerId: Long) = DirectContext(ines, DirectRelationship(false, true), privacy, DisplayPreferences(), null)
        override suspend fun search(prefix: String, limit: Int) = emptyList<MessagePerson>()
        override suspend fun history(peerId: Long, beforeId: Long?, limit: Int) =
            DirectPage(thread.filter { beforeId == null || it.id < beforeId }.takeLast(limit), thread.first().id, false)
        override suspend fun send(peerId: Long, body: String, replyId: Long?): Long = error("No sends in a screenshot")
        override suspend fun read(peerId: Long) = 0
        override suspend fun setBlocked(peerId: Long, blocked: Boolean) = DirectRelationship(blocked, !blocked)
    }
    private val notices = object : NotificationOperations {
        override val session: StateFlow<SessionState> = sessions.state
        private val rows = listOf(AccountNotification(1, "mentioned", "Theo mentioned you", "Theo mentioned you in Sailing crew.", emptyList(), "/?room_id=1&message_id=106", false, null, ago(9)))
        override suspend fun page(expected: SessionState, beforeId: Long?, limit: Int) =
            NotificationPage(if (beforeId == null) rows else emptyList(), 1, rows.last().id, false)
        override suspend fun markRead(expected: SessionState, ids: List<Long>): NotificationReadResult = error("No notification writes in a screenshot")
        override suspend fun markAllRead(expected: SessionState): NotificationReadResult = error("No notification writes in a screenshot")
    }
    private val reportOperations = object : ReportOperations {
        override val session: StateFlow<SessionState> = sessions.state
        override suspend fun send(expected: SessionState, target: ReportTarget, category: ReportCategory, details: String?): ReportResult = error("No report in a screenshot")
        override suspend fun personFacts(expected: SessionState, target: ReportTarget.Person): ReportFacts? = null
    }
    private val uploads = object : AttachmentUploadOperations {
        override suspend fun room(expected: SessionState, roomId: Long, retained: RetainedAttachmentPreparation, ready: AttachmentPreparation.Ready,
            caption: String, replyId: Long?, onTransfer: (StateFlow<UploadTransferFacts>) -> Unit): RoomUploadReceipt = error("No upload in a screenshot")
        override suspend fun direct(expected: SessionState, peerId: Long, retained: RetainedAttachmentPreparation, ready: AttachmentPreparation.Ready,
            caption: String, replyId: Long?, onTransfer: (StateFlow<UploadTransferFacts>) -> Unit): DirectUploadReceipt = error("No upload in a screenshot")
    }

    private lateinit var settings: SettingsViewModel
    private lateinit var conversation: ConversationViewModel
    private lateinit var inbox: DirectInboxViewModel
    private lateinit var directThread: DirectThreadViewModel
    private lateinit var directory: RoomsViewModel
    private lateinit var images: AttachmentImagesViewModel

    private fun install(black: Boolean) {
        runBlocking { store.saveTheme(if (black) ThemePreference.DARK else ThemePreference.LIGHT); store.savePureBlack(black) }
        compose.activityRule.scenario.onActivity { activity ->
            activity.enableEdgeToEdge()
            fun <T : androidx.lifecycle.ViewModel> model(type: Class<T>, factory: ViewModelProvider.Factory) = ViewModelProvider(activity, factory)[type]
            settings = model(SettingsViewModel::class.java, SettingsViewModel.factory(store))
            val auth = model(AuthViewModel::class.java, AuthViewModel.factory(sessions))
            val account = model(AccountViewModel::class.java, AccountViewModel.factory(TestAccounts(auth.state)))
            val budget = AttachmentMemoryBudget(64L * 1024 * 1024)
            directory = model(RoomsViewModel::class.java, RoomsViewModel.factory(roomOperations))
            conversation = model(ConversationViewModel::class.java, ConversationViewModel.factory(conversations, attachmentBudget = budget, uploads = uploads))
            inbox = model(DirectInboxViewModel::class.java, DirectInboxViewModel.factory(directs))
            directThread = model(DirectThreadViewModel::class.java, DirectThreadViewModel.factory(directs))
            val center = model(NotificationCenterViewModel::class.java, NotificationCenterViewModel.factory(notices))
            val search = model(MessageSearchViewModel::class.java, MessageSearchViewModel.factory(object : MessageSearchOperations {
                override val session: StateFlow<SessionState> = sessions.state
                override suspend fun search(expected: SessionState, request: MessageSearchRequest): MessageSearchPage = error("No search in a screenshot")
            }))
            val reports = model(ReportViewModel::class.java, ReportViewModel.factory(reportOperations))
            val source = ReceivedSource(budget).apply { bytes = { photoBytes } }
            images = AttachmentImagesViewModel(sessions.state, FixedNetwork(), source, 32L * 1024 * 1024)
            val picker = AttachmentPickerOverride { _, _, deliver -> deliver(PickedAttachmentRead("tomatoes.jpg", "image/jpeg") { ByteArrayInputStream(pickedBytes) }) }
            activity.setContent {
                CompositionLocalProvider(LocalAttachmentPickerOverride provides picker, LocalReports provides reports) {
                    ChitChatApp(settings, auth, account, directory, conversation, directInbox = inbox, directThread = directThread,
                        notifications = center, search = search, receivedImages = images, onThemeChanged = { dark ->
                            activity.enableEdgeToEdge(
                                SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark },
                                SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark })
                        })
                }
            }
        }
        compose.waitUntil(10_000) { sessions.state.value.phase == SessionPhase.NO_SERVER && settings.state.value.hasLoadedSettings }
    }

    private fun signIn() {
        compose.runOnIdle { runBlocking { store.saveServer((ServerAddress.parse("chat.lakeside.example") as AddressResult.Valid).address) } }
        compose.waitUntil(10_000) { sessions.state.value.phase == SessionPhase.ANONYMOUS }
        compose.runOnIdle {
            runBlocking { sessions.signIn("Nora", "fixture-password") }
            sessions.state.value = sessions.state.value.copy(chatPolicy = fixtures.policy, privacy = privacy, installationName = "Lakeside")
        }
        compose.openTab("rooms").performClick()
        compose.waitUntil(10_000) { directory.state.value.loaded && !directory.state.value.busy }
    }

    private fun open(name: String, id: Long) {
        compose.onNodeWithText(name).performClick()
        compose.waitUntil(10_000) { conversation.state.value.let { it.loaded && !it.busy && it.roomId == id } }
    }
    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun photosShown() = compose.waitUntil(10_000) {
        images.images.states.value.values.let { all -> all.isNotEmpty() && all.all { it.javaClass.simpleName == "Loaded" } } }
    private fun back() { androidx.test.espresso.Espresso.pressBack(); compose.waitForIdle() }

    /** The whole screen with its real status bar. */
    private fun shot(name: String) {
        compose.waitForIdle(); Thread.sleep(1_200); compose.waitForIdle()
        val folder = File(checkNotNull(instrumentation.targetContext.getExternalFilesDir(null)), "store"); check(folder.isDirectory || folder.mkdirs())
        val image = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(folder, "$name.png").outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        image.recycle()
    }

    @Test fun light() {
        checkNotNull(BitmapFactory.decodeByteArray(photoBytes, 0, photoBytes.size)).recycle()
        install(black = false)
        shot("welcome")
        signIn()
        shot("rooms")
        open("Sailing crew", 1); photosShown(); shot("room")
        back()
        open("Community garden", 2)
        compose.onNodeWithTag("conversation_attach").performClick()
        compose.onNodeWithTag("attach_photo").performClick()
        compose.waitUntil(10_000) { conversation.drafts.value[2]?.attachment?.phase == RoomAttachmentPhase.READY }
        shot("photo")
        compose.onNodeWithTag("attachment_card_remove").performClick()
        compose.waitUntil(10_000) { conversation.drafts.value[2]?.attachment == null }
        back()
        compose.openTab("direct").performClick()
        compose.waitUntil(10_000) { inbox.state.value.let { it.inbox != null && !it.busy } }
        shot("direct")
        compose.onNodeWithTag("dm_conversation:13").performClick()
        compose.waitUntil(10_000) { directThread.state.value.let { it.loaded && !it.busy && it.peerId == 13L } }
        photosShown(); shot("thread"); back()
        gardenRows = spam
        compose.openTab("rooms").performClick()
        open("Community garden", 2)
        compose.waitUntil(10_000) { present("message:209") }
        val label = instrumentation.targetContext.getString(R.string.message_actions)
        compose.onNode(SemanticsMatcher("actions") { it.config.getOrNull(SemanticsActions.OnClick)?.label == label } and
            hasAnyAncestor(hasTestTag("message:209"))).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(10_000) { present("message_report_action") }
        compose.onNodeWithTag("message_report_action").performScrollTo().performClick()
        compose.waitUntil(10_000) { present("report_dialog") }
        compose.onNodeWithTag("report_category:${ReportCategory.SPAM.wire}").performClick()
        shot("report")
    }

    @Test fun pureBlack() {
        install(black = true); signIn()
        open("Community garden", 2); shot("black"); back()
        open("Sailing crew", 1); photosShown(); shot("black-photo")
    }
}
