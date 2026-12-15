package io.github.thiesi.chitchat

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import android.content.Intent
import android.os.Bundle
import android.os.Build
import android.app.UiModeManager
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.ViewModelProvider
import io.github.thiesi.chitchat.core.push.PushTap
import io.github.thiesi.chitchat.core.theme.BackgroundNightModeSync
import io.github.thiesi.chitchat.feature.push.PushTapViewModel
import io.github.thiesi.chitchat.app.ChitChatApp
import io.github.thiesi.chitchat.app.SettingsViewModel
import io.github.thiesi.chitchat.feature.auth.AuthViewModel
import io.github.thiesi.chitchat.feature.account.AccountViewModel
import io.github.thiesi.chitchat.feature.account.TypingPreferenceViewModel
import io.github.thiesi.chitchat.feature.account.IgnorePersonViewModel
import io.github.thiesi.chitchat.feature.rooms.RoomsViewModel
import io.github.thiesi.chitchat.feature.conversation.ConversationViewModel
import io.github.thiesi.chitchat.feature.direct.DirectInboxViewModel
import io.github.thiesi.chitchat.feature.direct.DirectThreadViewModel
import io.github.thiesi.chitchat.feature.targets.MessageTargetViewModel
import io.github.thiesi.chitchat.feature.notifications.NotificationCenterViewModel
import io.github.thiesi.chitchat.feature.search.MessageSearchViewModel
import io.github.thiesi.chitchat.feature.profile.ProfileViewModel
import io.github.thiesi.chitchat.feature.completion.CompletionViewModel

class MainActivity : ComponentActivity() {
    private lateinit var settingsModel: SettingsViewModel
    private lateinit var pushTaps: PushTapViewModel
    private val nightModeSync=BackgroundNightModeSync()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        settingsModel=ViewModelProvider(this,SettingsViewModel.factory(
            (application as ChitChatApplication).settingsRepository,
            (application as ChitChatApplication).settingsRepository))[SettingsViewModel::class.java]
        pushTaps=ViewModelProvider(this)[PushTapViewModel::class.java]
        // Only a fresh launch carries a tap. A restored activity's intent is old and never replays.
        if (savedInstanceState==null) pushTaps.taps.offer(PushTap.from(intent))
        setContent {
            val model=settingsModel
            val auth: AuthViewModel = viewModel(factory = AuthViewModel.factory((application as ChitChatApplication).sessions,
                (application as ChitChatApplication).configurationReturn, (application as ChitChatApplication).networkReturns.returns))
            val account: AccountViewModel = viewModel(factory = AccountViewModel.factory((application as ChitChatApplication).accounts))
            val reports: io.github.thiesi.chitchat.feature.reports.ReportViewModel = viewModel(
                factory = io.github.thiesi.chitchat.feature.reports.ReportViewModel.factory((application as ChitChatApplication).reports))
            val recoveryKeys: io.github.thiesi.chitchat.feature.account.RecoveryKeyViewModel = viewModel(
                factory = io.github.thiesi.chitchat.feature.account.RecoveryKeyViewModel.factory((application as ChitChatApplication).accounts))
            val passwords: io.github.thiesi.chitchat.feature.account.PasswordViewModel = viewModel(
                factory = io.github.thiesi.chitchat.feature.account.PasswordViewModel.factory((application as ChitChatApplication).accounts))
            val twoStep: io.github.thiesi.chitchat.feature.account.TwoStepViewModel = viewModel(
                factory = io.github.thiesi.chitchat.feature.account.TwoStepViewModel.factory((application as ChitChatApplication).accounts))
            val usernames: io.github.thiesi.chitchat.feature.account.UsernameViewModel = viewModel(
                factory = io.github.thiesi.chitchat.feature.account.UsernameViewModel.factory((application as ChitChatApplication).usernameOperations))
            val signInPlaces: io.github.thiesi.chitchat.feature.account.SignInPlacesViewModel = viewModel(
                factory = io.github.thiesi.chitchat.feature.account.SignInPlacesViewModel.factory((application as ChitChatApplication).accounts))
            val signInMethods: io.github.thiesi.chitchat.feature.account.SignInMethodsViewModel = viewModel(
                factory = io.github.thiesi.chitchat.feature.account.SignInMethodsViewModel.factory((application as ChitChatApplication).accounts))
            val receivedImages: io.github.thiesi.chitchat.core.media.AttachmentImagesViewModel = viewModel(
                factory = io.github.thiesi.chitchat.core.media.AttachmentImagesViewModel.factory(application,
                    (application as ChitChatApplication).sessions.state, (application as ChitChatApplication).attachmentDownloads,
                    (application as ChitChatApplication).attachmentMemory))
            val pictures: io.github.thiesi.chitchat.core.media.ProfilePicturesViewModel = viewModel(
                factory = (application as ChitChatApplication).pictureModels)
            val ownPicture: io.github.thiesi.chitchat.feature.picture.PictureViewModel<android.net.Uri> = viewModel(
                factory = io.github.thiesi.chitchat.feature.picture.PictureViewModel.factory((application as ChitChatApplication).ownPicture,
                    io.github.thiesi.chitchat.feature.picture.AndroidPictureCodec(application.contentResolver), pictures.pictures))
            // F5: Save, Share and Open, app-scoped like the images; the host below needs this Activity.
            val fileTransfers: io.github.thiesi.chitchat.core.media.FileTransfersViewModel = viewModel(
                factory = io.github.thiesi.chitchat.core.media.FileTransfersViewModel.factory(application,
                    (application as ChitChatApplication).sessions.state, (application as ChitChatApplication).attachmentDownloads,
                    (application as ChitChatApplication).shareCopies))
            val settingsRepository = (application as ChitChatApplication).settingsRepository
            // Activity-scoped, so the open first-use note and the picker's pending Save survive a recreation (#318 review).
            val transfersUi: io.github.thiesi.chitchat.core.ui.FileTransfersUi = viewModel(factory = object : androidx.lifecycle.ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
                    io.github.thiesi.chitchat.core.ui.FileTransfersUi(fileTransfers.transfers, settingsRepository.shareNoteSeen,
                        settingsRepository::markShareNoteSeen) as T
            })
            val accountDeletion: io.github.thiesi.chitchat.feature.account.AccountDeletionViewModel = viewModel(
                factory = io.github.thiesi.chitchat.feature.account.AccountDeletionViewModel.factory((application as ChitChatApplication).accounts))
            val typing: TypingPreferenceViewModel = viewModel(factory = TypingPreferenceViewModel.factory(
                (application as ChitChatApplication).typingPreferences))
            val dateFormat: io.github.thiesi.chitchat.feature.account.DateFormatViewModel = viewModel(
                factory = io.github.thiesi.chitchat.feature.account.DateFormatViewModel.factory((application as ChitChatApplication).displayPreferences))
            val ignores: IgnorePersonViewModel = viewModel(factory = IgnorePersonViewModel.factory(
                (application as ChitChatApplication).ignores))
            val rooms: RoomsViewModel = viewModel(factory = RoomsViewModel.factory((application as ChitChatApplication).rooms,
                (application as ChitChatApplication).realtime, (application as ChitChatApplication).roomOwnership,
                (application as ChitChatApplication).accounts))
            val manageRoom: io.github.thiesi.chitchat.feature.rooms.ManageRoomViewModel = viewModel(
                factory = io.github.thiesi.chitchat.feature.rooms.ManageRoomViewModel.factory((application as ChitChatApplication).roomManagement))
            val reportQueue: io.github.thiesi.chitchat.feature.moderation.ReportQueueViewModel = viewModel(
                factory = io.github.thiesi.chitchat.feature.moderation.ReportQueueViewModel.factory((application as ChitChatApplication).reportCases))
            val reportCase: io.github.thiesi.chitchat.feature.moderation.ReportCaseViewModel = viewModel(
                factory = io.github.thiesi.chitchat.feature.moderation.ReportCaseViewModel.factory((application as ChitChatApplication).reportCases,
                    (application as ChitChatApplication).profiles))
            val people: io.github.thiesi.chitchat.feature.admin.PeopleViewModel = viewModel(factory = io.github.thiesi.chitchat.feature.admin.PeopleViewModel.factory(
                (application as ChitChatApplication).administration, (application as ChitChatApplication).profiles))
            val serverStatus: io.github.thiesi.chitchat.feature.admin.ServerStatusViewModel = viewModel(
                factory = io.github.thiesi.chitchat.feature.admin.ServerStatusViewModel.factory((application as ChitChatApplication).administration))
            val lockdown: io.github.thiesi.chitchat.feature.admin.LockdownViewModel = viewModel(factory = io.github.thiesi.chitchat.feature.admin.LockdownViewModel.factory(
                (application as ChitChatApplication).administration, (application as ChitChatApplication).accounts))
            val conversations: ConversationViewModel = viewModel(factory = ConversationViewModel.factory((application as ChitChatApplication).conversations,
                (application as ChitChatApplication).realtime, (application as ChitChatApplication).typing,
                (application as ChitChatApplication).messageMutations, (application as ChitChatApplication).messageReactions,
                (application as ChitChatApplication).attachmentMemory, (application as ChitChatApplication).attachmentUploads,
                revalidate = { (application as ChitChatApplication).sessions.refresh() }))
            val directInbox: DirectInboxViewModel = viewModel(factory = DirectInboxViewModel.factory(
                (application as ChitChatApplication).directMessages, (application as ChitChatApplication).realtime))
            val directThread: DirectThreadViewModel = viewModel(factory = DirectThreadViewModel.factory(
                (application as ChitChatApplication).directMessages, (application as ChitChatApplication).realtime,
                (application as ChitChatApplication).typing, (application as ChitChatApplication).messageMutations,
                (application as ChitChatApplication).messageReactions, (application as ChitChatApplication).attachmentMemory,
                (application as ChitChatApplication).attachmentUploads,
                revalidate = { (application as ChitChatApplication).sessions.refresh() }))
            val targets: MessageTargetViewModel = viewModel(factory = MessageTargetViewModel.factory(
                (application as ChitChatApplication).messageTargets))
            val notifications: NotificationCenterViewModel = viewModel(factory = NotificationCenterViewModel.factory(
                (application as ChitChatApplication).notifications))
            val search: MessageSearchViewModel = viewModel(factory = MessageSearchViewModel.factory(
                (application as ChitChatApplication).messageSearch))
            val profiles: ProfileViewModel = viewModel(factory = ProfileViewModel.factory(
                (application as ChitChatApplication).profiles))
            val moderation: io.github.thiesi.chitchat.feature.moderation.ModerationViewModel = viewModel(
                factory = io.github.thiesi.chitchat.feature.moderation.ModerationViewModel.factory(
                    (application as ChitChatApplication).moderation, (application as ChitChatApplication).profiles))
            val completion: CompletionViewModel = viewModel(factory = CompletionViewModel.factory(
                (application as ChitChatApplication).roomMentions))
            val directCommands: io.github.thiesi.chitchat.feature.direct.DirectCommandViewModel = viewModel(
                factory = io.github.thiesi.chitchat.feature.direct.DirectCommandViewModel.factory((application as ChitChatApplication).directMessages))
            val pushSettings: io.github.thiesi.chitchat.feature.push.NotificationSettingsViewModel = viewModel(
                factory = io.github.thiesi.chitchat.feature.push.NotificationSettingsViewModel.factory((application as ChitChatApplication).push))
            val pushPhone: io.github.thiesi.chitchat.feature.push.PushPhoneViewModel = viewModel(
                factory = io.github.thiesi.chitchat.feature.push.PushPhoneViewModel.factory((application as ChitChatApplication).pushRegistrar,
                    (application as ChitChatApplication).pushDistributors) { direct ->
                    io.github.thiesi.chitchat.core.push.PushChannels.create(applicationContext, direct)
                })
            val guidelines: io.github.thiesi.chitchat.feature.policies.GuidelinesViewModel = viewModel(
                factory = io.github.thiesi.chitchat.feature.policies.GuidelinesViewModel.factory(
                    (application as ChitChatApplication).rulesOperations, (application as ChitChatApplication).settingsRepository))
            val rulesUpdate: io.github.thiesi.chitchat.feature.policies.RulesUpdateViewModel = viewModel(
                factory = io.github.thiesi.chitchat.feature.policies.RulesUpdateViewModel.factory(
                    (application as ChitChatApplication).rulesOperations, (application as ChitChatApplication).policyReads))
            val policies: io.github.thiesi.chitchat.feature.policies.PolicyDocumentViewModel = viewModel(
                factory = io.github.thiesi.chitchat.feature.policies.PolicyDocumentViewModel.factory((application as ChitChatApplication).policyReads))
            io.github.thiesi.chitchat.core.ui.FileTransfersHost(transfersUi) {
            io.github.thiesi.chitchat.feature.reports.ReportsHost(reports) {
            ChitChatApp(model, auth, account, rooms, conversations, directInbox = directInbox, directThread = directThread, messageTargets = targets,
                realtime = (application as ChitChatApplication).realtime, typingPreferences = typing, dateFormat = dateFormat, ignores = ignores,
                notifications = notifications, search = search, profiles = profiles, moderation = moderation, completion = completion, pushSettings = pushSettings, pushPhone = pushPhone,
                pushTaps = pushTaps.taps, policies = policies, guidelines = guidelines, recoveryKeys = recoveryKeys, passwords = passwords, signInPlaces = signInPlaces, signInMethods = signInMethods, twoStep = twoStep, usernames = usernames, receivedImages = receivedImages, rulesUpdate = rulesUpdate,
                accountDeletion = accountDeletion, manageRoom = manageRoom, directCommands = directCommands,
                reportQueue = reportQueue, reportCase = reportCase,
                people = people, serverStatus = serverStatus, lockdown = lockdown,
                // Server prefill P1: the process's pending link (from LinkEntryActivity) and its UI state.
                serverLinks = (application as ChitChatApplication).serverLinks,
                browserReturns = (application as ChitChatApplication).browserReturns,
                // Server prefill P2: the Play referrer, read once on first launch, into the same pending link.
                referrer = (application as ChitChatApplication).referrerPrefill,
                linkUi = viewModel<io.github.thiesi.chitchat.app.ServerLinkViewModel>(),
                pictures = pictures.pictures, ownPicture = ownPicture, passkeys = (application as ChitChatApplication).passkeys,
                shares = (application as ChitChatApplication).shares,
                onThemeChanged = { dark ->
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                )
            })
            }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pushTaps.taps.offer(PushTap.from(intent))
    }

    override fun onStop() {
        super.onStop()
        if (Build.VERSION.SDK_INT>=31 && ::settingsModel.isInitialized) {
            val manager=getSystemService(UiModeManager::class.java) ?: return
            val state=settingsModel.state.value
            nightModeSync.onStopped(isChangingConfigurations,state.settings.theme.takeIf { state.hasLoadedSettings },
                manager::setApplicationNightMode)
        }
    }
}
