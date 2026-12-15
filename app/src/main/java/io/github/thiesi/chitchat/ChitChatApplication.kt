package io.github.thiesi.chitchat

import android.app.Application
import io.github.thiesi.chitchat.core.settings.SettingsRepository
import io.github.thiesi.chitchat.core.session.KeystoreSessionVault
import io.github.thiesi.chitchat.core.session.SessionController
import io.github.thiesi.chitchat.core.session.SessionRepository
import io.github.thiesi.chitchat.core.account.AccountOperations
import io.github.thiesi.chitchat.core.account.SessionAccountRepository
import io.github.thiesi.chitchat.core.account.TypingPreferenceOperations
import io.github.thiesi.chitchat.core.account.SessionTypingPreferences
import io.github.thiesi.chitchat.core.account.IgnoreOperations
import io.github.thiesi.chitchat.core.account.SessionIgnoreRepository
import io.github.thiesi.chitchat.core.rooms.RoomOperations
import io.github.thiesi.chitchat.core.rooms.SessionRoomRepository
import io.github.thiesi.chitchat.core.conversation.ConversationOperations
import io.github.thiesi.chitchat.core.conversation.SessionConversationRepository
import io.github.thiesi.chitchat.core.direct.DirectOperations
import io.github.thiesi.chitchat.core.direct.SessionDirectRepository
import io.github.thiesi.chitchat.core.targets.MessageTargetOperations
import io.github.thiesi.chitchat.core.targets.SessionMessageTargetRepository
import io.github.thiesi.chitchat.core.notifications.NotificationOperations
import io.github.thiesi.chitchat.core.notifications.SessionNotificationRepository
import io.github.thiesi.chitchat.core.search.MessageSearchOperations
import io.github.thiesi.chitchat.core.search.SessionMessageSearchRepository
import io.github.thiesi.chitchat.core.profile.ProfileOperations
import io.github.thiesi.chitchat.core.profile.SessionProfileRepository
import io.github.thiesi.chitchat.core.mentions.RoomMentionOperations
import io.github.thiesi.chitchat.core.mentions.SessionRoomMentionRepository
import io.github.thiesi.chitchat.core.mutations.SessionMessageMutationRepository
import io.github.thiesi.chitchat.core.reactions.SessionMessageReactionRepository
import io.github.thiesi.chitchat.core.typing.TypingController
import io.github.thiesi.chitchat.core.typing.TypingCoordinator
import io.github.thiesi.chitchat.core.typing.SessionTypingRepository
import androidx.lifecycle.ProcessLifecycleOwner
import io.github.thiesi.chitchat.core.realtime.AndroidRealtimeRuntime
import io.github.thiesi.chitchat.core.realtime.RealtimeController
import io.github.thiesi.chitchat.core.realtime.RealtimeCoordinator
import io.github.thiesi.chitchat.core.realtime.SessionRealtimeRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ChitChatApplication : Application() {
    /** Server prefill P1: the link LinkEntryActivity received, waiting for onboarding (memory only, taken once). */
    val serverLinks = io.github.thiesi.chitchat.core.server.PendingServerLink()
    /** What another app shared, until it's in a message field (docs/milestones/share-in.md). */
    internal val shares = io.github.thiesi.chitchat.core.share.PendingShare()
    /** What a browser sign-in brought back, waiting for the app (memory only, taken once). */
    val browserReturns = io.github.thiesi.chitchat.core.session.PendingBrowserReturn()
    /** Server prefill P2: the one bounded Play referrer read of this process, offered into [serverLinks]. */
    val referrerPrefill by lazy {
        io.github.thiesi.chitchat.core.server.ReferrerPrefill(io.github.thiesi.chitchat.core.server.PlayInstallReferrer(this),
            settingsRepository, serverLinks, processScope)
    }
    // Numeric accounting survives retired sessions/workers; private payloads remain in draft owners.
    internal val attachmentMemory by lazy {
        io.github.thiesi.chitchat.core.media.AttachmentMemoryBudget(
            (Runtime.getRuntime().maxMemory() / 8).coerceIn(1L, 96L * 1024 * 1024))
    }
    val settingsRepository: SettingsRepository by lazy { SettingsRepository(this) }
    private val pushVault by lazy { io.github.thiesi.chitchat.core.push.KeystorePushVault(this) }
    internal val pushKeys by lazy { io.github.thiesi.chitchat.core.push.VaultKeyManager(pushVault) }
    private val pushConnector by lazy { io.github.thiesi.chitchat.core.push.UnifiedPushConnector(this, pushKeys) }
    private val pushLocal by lazy {
        io.github.thiesi.chitchat.core.push.PushLocal(pushVault, pushConnector,
            resume = io.github.thiesi.chitchat.core.push.FilePushResumeStore(java.io.File(noBackupFilesDir, "push-resume.v1.json")),
            distributor = { pushDistributors.current() }) {
            getSystemService(android.app.NotificationManager::class.java)?.cancelAll()
        }
    }
    /** Share and Open copies (F5): deleted with their account's session, at expiry, and on cancel before handoff. */
    internal val shareCopies by lazy {
        io.github.thiesi.chitchat.core.media.ShareCopies(io.github.thiesi.chitchat.core.media.ShareProvider.root(this),
            revoke = { io.github.thiesi.chitchat.core.media.ShareProvider.revoke(this, it) })
    }
    /**
     * Passkeys through Android's own Credential Manager, from Android 14. On older versions the library would need Google
     * Play services, which this app doesn't ship; a code works there as before.
     */
    internal val passkeys by lazy {
        io.github.thiesi.chitchat.core.account.PasskeyPrompts(supported =
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CREDENTIALS))
    }
    private val sessionRepository by lazy {
        SessionRepository(KeystoreSessionVault(this), push = io.github.thiesi.chitchat.core.media.ShareCopyTeardown(pushLocal, shareCopies),
            passkeys = passkeys,
            elapsed = android.os.SystemClock::elapsedRealtime) // #323: counts deep sleep, so a rate gate never outlasts the server's.
    }
    internal val pushRegistrar by lazy {
        io.github.thiesi.chitchat.core.push.PushRegistrar(pushLocal, pushConnector, sessionRepository, processScope,
            distributors = pushDistributors,
            allowed = { androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled() },
            poster = io.github.thiesi.chitchat.core.push.AndroidPushPoster(this) { foreground })
    }
    internal val pushDistributors by lazy { io.github.thiesi.chitchat.core.push.UnifiedPushDistributors(this) }
    val sessions: SessionController get() = sessionRepository
    /** Received-file downloads on the shared memory budget (F1); the transcript's loader reads through it (F3). */
    internal val attachmentDownloads by lazy { io.github.thiesi.chitchat.core.media.AttachmentDownloads(sessionRepository, attachmentMemory) }
    /** Profile pictures beside names, and changing your own; both live with the app's screens. */
    internal val pictureModels get() = io.github.thiesi.chitchat.core.media.ProfilePicturesViewModel.factory(this, sessionRepository)
    internal val ownPicture: io.github.thiesi.chitchat.feature.picture.OwnPictureOperations by lazy {
        io.github.thiesi.chitchat.feature.picture.SessionOwnPicture(sessionRepository)
    }
    internal val policyReads: io.github.thiesi.chitchat.core.policies.PolicyReads get() = sessionRepository
    internal val usernameOperations: io.github.thiesi.chitchat.core.account.UsernameOperations get() = sessionRepository
    internal val rulesOperations: io.github.thiesi.chitchat.core.policies.RulesOperations get() = sessionRepository
    val accounts: AccountOperations by lazy { SessionAccountRepository(sessionRepository) }
    val typingPreferences: TypingPreferenceOperations by lazy { SessionTypingPreferences(sessionRepository) }
    val displayPreferences: io.github.thiesi.chitchat.core.account.DisplayPreferenceOperations by lazy {
        io.github.thiesi.chitchat.core.account.SessionDisplayPreferences(sessionRepository) }
    val ignores: IgnoreOperations by lazy { SessionIgnoreRepository(sessionRepository) }
    private val roomRepository by lazy { SessionRoomRepository(sessionRepository) }
    val rooms: RoomOperations get() = roomRepository
    val roomOwnership: io.github.thiesi.chitchat.core.rooms.RoomOwnershipOperations get() = roomRepository
    val roomManagement: io.github.thiesi.chitchat.core.rooms.RoomManagementOperations get() = roomRepository
    val conversations: ConversationOperations by lazy { SessionConversationRepository(sessionRepository) }
    internal val attachmentUploads by lazy { io.github.thiesi.chitchat.core.media.SessionAttachmentRepository(sessionRepository) }
    internal val messageMutations by lazy { SessionMessageMutationRepository(sessionRepository) }
    internal val messageReactions by lazy { SessionMessageReactionRepository(sessionRepository) }
    val directMessages: DirectOperations by lazy { SessionDirectRepository(sessionRepository) }
    val messageTargets: MessageTargetOperations by lazy { SessionMessageTargetRepository(sessionRepository) }
    val notifications: NotificationOperations by lazy { SessionNotificationRepository(sessionRepository) }
    val push: io.github.thiesi.chitchat.core.push.PushOperations by lazy { io.github.thiesi.chitchat.core.push.SessionPushRepository(sessionRepository) }
    val messageSearch: MessageSearchOperations by lazy { SessionMessageSearchRepository(sessionRepository) }
    val profiles: ProfileOperations by lazy { SessionProfileRepository(sessionRepository) }
    val moderation: io.github.thiesi.chitchat.core.moderation.ModerationOperations by lazy {
        io.github.thiesi.chitchat.core.moderation.SessionModerationRepository(sessionRepository) }
    val administration: io.github.thiesi.chitchat.core.admin.AdminOperations by lazy {
        io.github.thiesi.chitchat.core.admin.SessionAdminRepository(sessionRepository) }
    val reportCases: io.github.thiesi.chitchat.core.moderation.ReportCaseOperations by lazy {
        io.github.thiesi.chitchat.core.moderation.SessionReportCaseRepository(sessionRepository) }
    val reports: io.github.thiesi.chitchat.core.reports.ReportOperations by lazy {
        io.github.thiesi.chitchat.core.reports.SessionReportRepository(sessionRepository)
    }
    val roomMentions: RoomMentionOperations by lazy { SessionRoomMentionRepository(sessionRepository) }
    private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val realtimeCoordinator by lazy {
        RealtimeCoordinator(SessionRealtimeRepository(sessionRepository), sessions, processScope)
    }
    val realtime: RealtimeController get() = realtimeCoordinator
    private val typingCoordinator by lazy { TypingCoordinator(SessionTypingRepository(sessionRepository), realtime,
        processScope) }
    val typing: TypingController get() = typingCoordinator
    /** #448: a configuration recreation skips the foreground refresh; a genuine background (below) disarms it. */
    val configurationReturn = io.github.thiesi.chitchat.feature.auth.ConfigurationReturn()
    /** #430: the phone reconnecting while the app is in the foreground, from the runtime's own callback (edges only). */
    val networkReturns = io.github.thiesi.chitchat.feature.auth.NetworkReturns()
    private lateinit var realtimeRuntime: AndroidRealtimeRuntime
    /** While the app is in the foreground, pushes post silently so nobody is interrupted twice. */
    @Volatile private var foreground = false

    override fun onCreate() {
        super.onCreate()
        // F5: expired share copies, and any other account's, go at start (the stored identity, no network).
        processScope.launch(Dispatchers.IO) {
            val stored = sessionRepository.storedAccount()
            runCatching { shareCopies.startupSweep(stored?.let { io.github.thiesi.chitchat.core.media.ShareCopies.accountKey(it.first, it.second) }) }
        }
        realtimeRuntime = AndroidRealtimeRuntime(this, ProcessLifecycleOwner.get().lifecycle,
            { foreground -> this.foreground = foreground
                if (!foreground) { configurationReturn.backgrounded(); networkReturns.stopped() }
                realtimeCoordinator.setForeground(foreground); typingCoordinator.setForeground(foreground) },
            { available -> realtimeCoordinator.setNetworkAvailable(available); networkReturns.available(available) },
            { realtimeCoordinator.networkChanged() })
    }
}
