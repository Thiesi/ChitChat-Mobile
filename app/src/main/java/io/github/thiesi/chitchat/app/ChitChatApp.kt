package io.github.thiesi.chitchat.app

import androidx.compose.foundation.background
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.foundation.layout.isImeVisible

import androidx.compose.ui.draw.drawBehind

import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.ui.collapsedWhile
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.layout.layout

import androidx.compose.ui.layout.onGloballyPositioned

import androidx.compose.ui.layout.onSizeChanged

import io.github.thiesi.chitchat.core.settings.covers
import androidx.compose.material3.Surface

import io.github.thiesi.chitchat.core.theme.LanternOutlinedButton

import android.content.res.Configuration
import io.github.thiesi.chitchat.core.theme.lanternSurfaceBorder

import androidx.activity.compose.LocalActivity
import io.github.thiesi.chitchat.core.theme.deviceIsDark
import io.github.thiesi.chitchat.core.theme.effectiveDark
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import io.github.thiesi.chitchat.core.ui.PrimaryButton
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.navigation
import androidx.activity.compose.BackHandler
import io.github.thiesi.chitchat.feature.moderation.offersModeration
import io.github.thiesi.chitchat.feature.profile.ProfileViewModel
import io.github.thiesi.chitchat.feature.completion.CompletionViewModel
import io.github.thiesi.chitchat.feature.profile.ProfileDialog
import androidx.navigation.NavType
import androidx.navigation.navArgument
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.server.displayHost
import io.github.thiesi.chitchat.core.server.AddressError
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.settings.ThemePreference
import io.github.thiesi.chitchat.feature.auth.AuthViewModel
import io.github.thiesi.chitchat.feature.auth.AuthScreen
import io.github.thiesi.chitchat.feature.account.AccountScreen
import io.github.thiesi.chitchat.feature.account.AccountViewModel
import io.github.thiesi.chitchat.feature.account.TypingPreferenceViewModel
import io.github.thiesi.chitchat.feature.account.IgnorePersonViewModel
import io.github.thiesi.chitchat.feature.account.TypingPreferenceCard
import io.github.thiesi.chitchat.feature.rooms.RoomsScreen
import io.github.thiesi.chitchat.feature.rooms.RoomsViewModel
import io.github.thiesi.chitchat.feature.conversation.ConversationScreen
import io.github.thiesi.chitchat.feature.conversation.ConversationViewModel
import io.github.thiesi.chitchat.feature.conversation.RoomDraftsDialog
import io.github.thiesi.chitchat.feature.conversation.roomDraftAccount
import io.github.thiesi.chitchat.feature.direct.DirectInboxViewModel
import io.github.thiesi.chitchat.feature.direct.DirectThreadViewModel
import io.github.thiesi.chitchat.feature.direct.DirectInboxScreen
import io.github.thiesi.chitchat.feature.direct.DirectThreadScreen
import io.github.thiesi.chitchat.feature.direct.directIdentity
import io.github.thiesi.chitchat.feature.targets.MessageTargetViewModel
import io.github.thiesi.chitchat.feature.targets.ReplyTargetHost
import io.github.thiesi.chitchat.feature.notifications.NotificationCenterViewModel
import io.github.thiesi.chitchat.feature.notifications.NotificationCenterScreen
import io.github.thiesi.chitchat.feature.notifications.NotificationCenterState
import io.github.thiesi.chitchat.feature.notifications.NotificationLifecycle
import io.github.thiesi.chitchat.feature.search.MessageSearchViewModel
import io.github.thiesi.chitchat.feature.search.MessageSearchScreen
import io.github.thiesi.chitchat.feature.notifications.noticeIdentity
import io.github.thiesi.chitchat.core.targets.TargetSnapshot
import io.github.thiesi.chitchat.core.targets.MessageTarget
import io.github.thiesi.chitchat.core.notifications.NotificationDestination
import io.github.thiesi.chitchat.core.notifications.notificationDestination
import io.github.thiesi.chitchat.core.push.pushTapSettled
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.AuthFlow
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.realtime.RealtimeController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.currentStateAsState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChitChatApp(model: SettingsViewModel, auth: AuthViewModel, account: AccountViewModel, rooms: RoomsViewModel,
    conversations: ConversationViewModel, realtime: RealtimeController? = null,
    directInbox: DirectInboxViewModel? = null, directThread: DirectThreadViewModel? = null,
    typingPreferences: TypingPreferenceViewModel? = null, ignores: IgnorePersonViewModel? = null,
    messageTargets: MessageTargetViewModel? = null,
    notifications: NotificationCenterViewModel? = null,
    search: MessageSearchViewModel? = null,
    profiles: ProfileViewModel? = null,
    moderation: io.github.thiesi.chitchat.feature.moderation.ModerationViewModel? = null,
    completion: CompletionViewModel? = null,
    pushSettings: io.github.thiesi.chitchat.feature.push.NotificationSettingsViewModel? = null,
    pushPhone: io.github.thiesi.chitchat.feature.push.PushPhoneViewModel? = null,
    pushTaps: io.github.thiesi.chitchat.core.push.PendingPushTap? = null,
    policies: io.github.thiesi.chitchat.feature.policies.PolicyDocumentViewModel? = null,
    guidelines: io.github.thiesi.chitchat.feature.policies.GuidelinesViewModel? = null,
    recoveryKeys: io.github.thiesi.chitchat.feature.account.RecoveryKeyViewModel? = null,
    passwords: io.github.thiesi.chitchat.feature.account.PasswordViewModel? = null,
    signInPlaces: io.github.thiesi.chitchat.feature.account.SignInPlacesViewModel? = null,
    signInMethods: io.github.thiesi.chitchat.feature.account.SignInMethodsViewModel? = null,
    twoStep: io.github.thiesi.chitchat.feature.account.TwoStepViewModel? = null,
    usernames: io.github.thiesi.chitchat.feature.account.UsernameViewModel? = null,
    receivedImages: io.github.thiesi.chitchat.core.media.AttachmentImagesViewModel? = null,
    rulesUpdate: io.github.thiesi.chitchat.feature.policies.RulesUpdateViewModel? = null,
    accountDeletion: io.github.thiesi.chitchat.feature.account.AccountDeletionViewModel? = null,
    serverLinks: io.github.thiesi.chitchat.core.server.PendingServerLink? = null,
    linkUi: ServerLinkViewModel? = null,
    referrer: io.github.thiesi.chitchat.core.server.ReferrerPrefill? = null,
    browserReturns: io.github.thiesi.chitchat.core.session.PendingBrowserReturn? = null,
    pictures: io.github.thiesi.chitchat.core.media.ProfilePictures? = null,
    ownPicture: io.github.thiesi.chitchat.feature.picture.PictureViewModel<android.net.Uri>? = null,
    passkeys: io.github.thiesi.chitchat.core.account.PasskeyPrompts? = null,
    manageRoom: io.github.thiesi.chitchat.feature.rooms.ManageRoomViewModel? = null,
    directCommands: io.github.thiesi.chitchat.feature.direct.DirectCommandViewModel? = null,
    dateFormat: io.github.thiesi.chitchat.feature.account.DateFormatViewModel? = null,
    reportQueue: io.github.thiesi.chitchat.feature.moderation.ReportQueueViewModel? = null,
    reportCase: io.github.thiesi.chitchat.feature.moderation.ReportCaseViewModel? = null,
    people: io.github.thiesi.chitchat.feature.admin.PeopleViewModel? = null,
    serverStatus: io.github.thiesi.chitchat.feature.admin.ServerStatusViewModel? = null,
    lockdown: io.github.thiesi.chitchat.feature.admin.LockdownViewModel? = null,
    shares: io.github.thiesi.chitchat.core.share.PendingShare? = null,
    onThemeChanged: (Boolean) -> Unit = {}) {
    val state by model.state.collectAsStateWithLifecycle()
    val session = auth.state.collectAsStateWithLifecycle().value
    // Delete account (D2): an outcome that lands after the session ended takes over the signed-out page. While Check's
    // session read runs, the Unknown being checked holds the screen (the read can replace the session state).
    val deletionUi = accountDeletion?.state?.collectAsStateWithLifecycle()?.value
    val closure = session.closure ?: deletionUi?.checking
    val displayedSession = session
    val targetState = messageTargets?.state?.collectAsStateWithLifecycle()?.value
    val searchState = search?.state?.collectAsStateWithLifecycle()?.value
    val profileState = profiles?.state?.collectAsStateWithLifecycle()?.value
    val moderationState = moderation?.state?.collectAsStateWithLifecycle()?.value
    val completionState = completion?.state?.collectAsStateWithLifecycle()?.value
    // What a guest is asked before their visit ends by their own choice; over a conversation it counts as a modal.
    var guestQuestion by rememberSaveable { mutableStateOf<GuestQuestion?>(null) }
    LaunchedEffect(session.phase) { if (session.phase != SessionPhase.GUEST) guestQuestion = null }
    val leavingVisit by auth.leavingVisit.collectAsStateWithLifecycle()
    val visitForm by auth.visitForm.collectAsStateWithLifecycle()
    val targetObscured = targetState?.request?.matches(session) == true || profileState?.selection?.matches(session) == true ||
        guestQuestion != null || moderationState?.open == true
    LaunchedEffect(searchState?.targetBinding, targetState?.request) {
        val binding = searchState?.targetBinding
        if (binding != null && messageTargets?.state?.value?.request !== binding.request) search.cancelTarget(binding)
    }
    val roomDrafts by conversations.drafts.collectAsStateWithLifecycle()
    val roomDraftCount = roomDrafts.values.count { it.matches(displayedSession) }
    val connection = realtime?.state?.collectAsStateWithLifecycle()?.value
    RealtimeConsumers(realtime, session, rooms, conversations, directInbox, directThread, onSessionChanged = auth::refresh)
    LaunchedEffect(state.hasLoadedSettings, state.settings.server) {
        if (state.hasLoadedSettings) auth.selectServer(state.settings.server)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { auth.foreground() }
    // #448: a configuration change's ON_STOP arms one skipped foreground refresh; any other ON_STOP disarms it.
    val stoppingActivity = LocalActivity.current
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { auth.stopped(stoppingActivity?.isChangingConfigurations == true) }
    val windowDark = LocalConfiguration.current.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val dark = effectiveDark(state.settings.theme, deviceIsDark(), state.hasLoadedSettings, windowDark)
    LaunchedEffect(dark) { onThemeChanged(dark) }
    val screenStatus = remember { io.github.thiesi.chitchat.feature.status.ScreenStatusHolder() }
    val conversationBar = remember { io.github.thiesi.chitchat.core.ui.ConversationBarHolder() }
    ChitChatTheme(dark = dark, pureBlack = state.settings.pureBlack) { androidx.compose.runtime.CompositionLocalProvider(
        io.github.thiesi.chitchat.core.ui.LocalConversationBar provides conversationBar,
        io.github.thiesi.chitchat.core.ui.LocalProfilePictures provides pictures,
        io.github.thiesi.chitchat.feature.share.LocalPendingShare provides shares,
        io.github.thiesi.chitchat.core.ui.LocalDisplayPreferences provides session.chatPolicy?.display,
        io.github.thiesi.chitchat.feature.auth.LocalBrowserConfirmation provides
            session.browser?.takeIf { it.purpose == io.github.thiesi.chitchat.core.session.BrowserPurpose.CONFIRM },
        io.github.thiesi.chitchat.feature.status.LocalScreenStatus provides screenStatus) {
        io.github.thiesi.chitchat.feature.auth.OpenBrowserPage(session.browser?.page)
        passkeys?.let { io.github.thiesi.chitchat.feature.auth.PasskeyWindow(it) }
        val nav = rememberNavController()
        val activity = LocalActivity.current
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
            // A paused room operation can outlive its pane while search is visible. Genuine app
            // background still retires it; configuration recreation retains the original operation.
            val route = nav.currentBackStackEntry?.destination?.route
            if (activity?.isChangingConfigurations != true &&
                route?.startsWith("conversation/") != true && route != NOTIFICATION_ROOM_ROUTE)
                conversations.background()
            // A paused thread upload also survives the inbox/other routes. Genuine background
            // must still cancel it there; an invalid scoped thread has no screen lifecycle owner.
            if (activity?.isChangingConfigurations != true) {
                val actual = nav.currentBackStackEntry
                val args = actual?.arguments
                val current = directThread?.session?.value
                val peer = args?.getLong("peerId", -1) ?: -1
                val thread = route == DIRECT_THREAD_ROUTE && args != null && current != null &&
                    peer > 0 && peer != current.user?.id && matchesDirectScope(current, args.getLong("generation", -1),
                        args.getLong("viewer", -1), args.getInt("version", -1), args.getString("server"))
                if (!thread) directThread?.background()
            }
        }
        val entry = nav.currentBackStackEntryAsState().value
        val entryStarted = entry?.lifecycle?.currentStateAsState()?.value?.isAtLeast(Lifecycle.State.STARTED) == true
        LifecycleEventEffect(Lifecycle.Event.ON_START) { profiles?.foreground(); completion?.foreground() }
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
            if (activity?.isChangingConfigurations != true) { profiles?.background(); completion?.background(); pushSettings?.retire(); pushPhone?.retire() }
        }
        // Push facts live only while Notifications is the current entry; leaving it (including
        // sign-out, which navigates away) clears them. Configuration change keeps the entry.
        val pushRoute = entry?.destination?.route
        LaunchedEffect(pushSettings, pushPhone, pushRoute) { if (pushRoute != null && pushRoute != "notification_settings") { pushSettings?.retire(); pushPhone?.retire() } }
        LaunchedEffect(completion, entry, entryStarted, completionState?.entryId) {
            val actual=entry
            if (actual!=null && entryStarted && nav.currentBackStackEntry===actual) completion?.navigate(actual.id)
        }
        LaunchedEffect(entry, entryStarted, profileState?.selection) {
            // NavHost must first restore an actual STARTED entry; transient null is not navigation.
            val choice = profileState?.selection
            if (choice != null && entryStarted && entry.id != choice.sourceEntryId)
                profiles.close(choice)
        }
        // Moderating belongs to the screen the card was on, too. What was sent still finishes.
        LaunchedEffect(entry, entryStarted, moderationState?.origin) { if (entry != null && entryStarted) moderation?.leave(entry.id) }
        fun profileOpener(source: NavBackStackEntry, roomId: Long? = null): ((Long) -> Boolean)? = profiles?.let { coordinator ->
            { userId ->
                if (nav.currentBackStackEntry === source && source.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                    coordinator.state.value.selection == null && moderation?.state?.value?.open != true && messageTargets?.state?.value?.request == null &&
                    !conversations.state.value.draftsOpen)
                    coordinator.open(displayedSession, userId, roomId, source.id) != null
                else false
            }
        }
        val notificationState = notifications?.state?.collectAsStateWithLifecycle()?.value
            ?.takeIf { notifications.belongsTo(displayedSession) } ?: NotificationCenterState()
        val noticeArgs = entry?.arguments
        val noticeScope = noticeArgs != null && matchesNotificationScope(session, noticeArgs.getLong("generation", -1),
            noticeArgs.getLong("viewer", -1), noticeArgs.getInt("version", -1), noticeArgs.getString("server"))
        val inNotifications = entry?.destination?.route == NOTIFICATIONS_ROUTE && noticeScope
        notifications?.let { NotificationLifecycle(it, displayedSession, inNotifications, entry) }
        val focus = LocalFocusManager.current
        val openDirect: (Long?) -> Unit = { peer ->
            val actual = auth.state.value
            if (actual.directIdentity() == displayedSession.directIdentity()) directRoute(actual, peer)?.let { route ->
                focus.clearFocus()
                nav.navigate(route) { launchSingleTop = true }
            }
        }
        // /dm (room-commands.md): the text waits in that person's own message field; what's already there is never replaced.
        val startDirect: ((io.github.thiesi.chitchat.core.conversation.MessagePerson, String) -> Boolean)? =
            directThread?.takeIf { displayedSession.user?.guest == false }?.let { thread -> { person, text ->
                if (text.isEmpty() || thread.startDraft(displayedSession, person.id, person.username, text)) { openDirect(person.id); true } else false
            } }
        val openRoom: (Long) -> Unit = { id ->
            val actual = auth.state.value
            if (displayedSession.roomDraftAccount() != null && actual.roomDraftAccount() == displayedSession.roomDraftAccount() && id > 0) {
                focus.clearFocus()
                conversations.open(id, interacted = true, expected = displayedSession)
                nav.navigate("conversation/$id") { launchSingleTop = true }
            }
        }
        /** Search in one room, from its Details; null where this account can't search. */
        val searchRoom: (Long) -> (() -> Unit)? = { id ->
            val route = if (search == null) null else searchRoute(displayedSession, id)
            val source = entry
            if (route == null || source == null) null else { {
                if (nav.currentBackStackEntry === source && searchRoute(auth.state.value, id) == route) {
                    focus.clearFocus(); nav.navigate(route) { launchSingleTop = true }
                }
            } }
        }
        // Navigation shell (navigation-shell.md). Departure rules stay in the root effect below: a tab switch
        // changes the current entry exactly like leaving a route did, so the same cancellations apply.
        // Only public NavController API: a tab root is a tab route with no visible entry below it (previousBackStackEntry
        // skips graph entries; a pushed screen always has its tab root below it). The current tab is kept in saved
        // state, set by every tab change and confirmed whenever a tab root is current.
        var currentTab by rememberSaveable { mutableStateOf(ShellTab.ROOMS.name) }
        // getBackStackEntry throws IllegalArgumentException when the graph isn't on the back stack (onboarding,
        // after leaving): that means "not in the shell". Nothing else is swallowed.
        fun inShell() = try { nav.getBackStackEntry(SHELL_GRAPH); true } catch (_: IllegalArgumentException) { false }
        fun liveTab(): ShellTab? = if (inShell()) ShellTab.valueOf(currentTab) else null
        val entryTab = tabOf(entry?.destination?.route)
        val tabRoot = entryTab != null && nav.previousBackStackEntry == null
        val tab = if (entry != null && inShell()) (if (tabRoot) entryTab else ShellTab.valueOf(currentTab)) else null
        SideEffect { if (tabRoot && entryTab != null && entryTab.name != currentTab) currentTab = entryTab.name }
        // "TAB=scope key" per saved tab stack (a read-only, bundle-safe list).
        var tabScopes by rememberSaveable { mutableStateOf(listOf<String>()) }
        // Onboarding (O2a): Welcome passed; a server saved during this onboarding (so a failed bootstrap returns to
        // step 2 with the address kept); a flow chosen on Server found (Back from a form returns to the chooser).
        var welcomed by rememberSaveable { mutableStateOf(false) }
        var savedInOnboarding by rememberSaveable { mutableStateOf(false) }
        var chosen by rememberSaveable { mutableStateOf(false) }
        // "Look around as a guest" was chosen on Server found, until the visit starts.
        var visiting by rememberSaveable { mutableStateOf(false) }
        // Only a form that really was selected opens after a visit: one that couldn't be ended stops at the signed-out page.
        LaunchedEffect(visitForm) { if (visitForm) { chosen = true; auth.visitFormShown() } }
        LaunchedEffect(session.guestStart) { if (session.guestStart == io.github.thiesi.chitchat.core.session.GuestStart.NOT_OFFERED) visiting = false }
        // A browser sign-in lives on the form's page, wherever it was started. What it brings back waits until this server's
        // session has been read, since starting the app cancels what was running before.
        LaunchedEffect(session.browser != null, session.pendingSignUp != null, session.browserInterrupted) {
            if (session.browser?.purpose?.signedIn == false || session.pendingSignUp != null || session.browserInterrupted) { chosen = true; visiting = false }
        }
        val browserReturn = browserReturns?.state?.collectAsStateWithLifecycle()?.value
        val sessionRead = session.phase != SessionPhase.NO_SERVER && session.phase != SessionPhase.CONNECTING
        LaunchedEffect(browserReturn, sessionRead) {
            if (browserReturn != null && sessionRead && browserReturns.take(browserReturn)) auth.browserReturned(browserReturn)
        }
        // New-account steps (onboarding.md 5): the submitted flow is Create, so the account that arrives is new (the
        // session itself can't tell register from sign-in). The shell entry reads and clears this in one step; any phase
        // other than ANONYMOUS or AUTHENTICATED (sign-out, an ended session) clears it, so a returning user never sees it.
        var newAccountPending by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(session.phase, session.authFlow, chosen) {
            when (session.phase) {
                SessionPhase.ANONYMOUS -> newAccountPending = chosen && session.authFlow == AuthFlow.REGISTER
                SessionPhase.AUTHENTICATED -> Unit // Consumed at the shell entry below.
                else -> newAccountPending = false
            }
        }
        // The onboarding attempt ends at sign-in (or restore) and when the server is forgotten: later failures and
        // sign-outs use the ordinary screens and Server found's chooser, never step 2 or a remembered form.
        LaunchedEffect(session.signedIn, state.hasLoadedSettings && state.settings.server == null) {
            if (session.signedIn || state.hasLoadedSettings && state.settings.server == null) {
                savedInOnboarding = false; chosen = false; visiting = false
            }
        }
        // Server prefill P1 (PL rulings A to G, TL): a chitchat://connect link only prefills; it's taken once, here.
        // Server prefill P2 (TL): the Play referrer, considered once settings have loaded. It reads only while no server
        // is saved and nobody is signed in (re-checked when the answer arrives), off the UI; a usable address arrives as
        // a pending link below. A saved server or a sign-in settles it for good.
        val referrerEligible by androidx.compose.runtime.rememberUpdatedState(state.settings.server == null &&
            session.user == null && session.phase != SessionPhase.AUTHENTICATED)
        LaunchedEffect(referrer, state.hasLoadedSettings, referrerEligible) {
            if (referrer != null && state.hasLoadedSettings) referrer.consider { referrerEligible }
        }
        val pendingLink = serverLinks?.state?.collectAsStateWithLifecycle()?.value
        LaunchedEffect(pendingLink, session.phase, session.user?.id, state.hasLoadedSettings, state.settings.server, chosen, savedInOnboarding) {
            val link = pendingLink ?: return@LaunchedEffect
            if (serverLinks == null || linkUi == null || !state.hasLoadedSettings) return@LaunchedEffect
            val saved = state.settings.server
            when {
                // F: signed in. Nothing switches and nothing is requested; a different host gets the dialog, never stacked.
                session.phase == SessionPhase.AUTHENTICATED || session.user != null -> if (serverLinks.take(link) &&
                    link.address != null && link.address != saved && linkUi.signedInDialog.value == null) linkUi.signedInDialog.value = link
                // No server yet (A, B, G): step 2 applies it when it's on screen (after Welcome).
                saved == null -> if (serverLinks.take(link)) linkUi.editorPrefill.value = link
                // Step 2 in place after a failed bootstrap (its field holds the address: C).
                savedInOnboarding && session.user == null && session.phase == SessionPhase.INVALIDATED && session.error != null ->
                    if (serverLinks.take(link)) linkUi.editorPrefill.value = link
                // A bootstrap is running: wait until it settles.
                session.phase == SessionPhase.CONNECTING || session.phase == SessionPhase.NO_SERVER -> Unit
                // D: Server found. The same host does nothing; otherwise "Use a different server", filled (saved server kept).
                session.phase == SessionPhase.ANONYMOUS && !chosen -> if (serverLinks.take(link) && link.address != saved) {
                    linkUi.editorPrefill.value = link
                    nav.navigate(SERVER_NEW_ROUTE) { launchSingleTop = true }
                }
                // E: a sign-in or create form is open. No navigation; an offer at the top of the form (invalid: silent).
                session.phase == SessionPhase.ANONYMOUS -> if (serverLinks.take(link) && link.address != null && link.address != saved)
                    linkUi.formOffer.value = link
                // Anything else (an update notice, a deletion outcome): taken, ignored.
                else -> serverLinks.take(link)
            }
        }
        // E's offer belongs to the open form: leaving it (Back, Use this address, a session change) drops the offer, so a
        // stale one never reappears on a later visit. A configuration change keeps it (chosen is saved).
        LaunchedEffect(chosen, session.phase) {
            if (!chosen || session.phase != SessionPhase.ANONYMOUS) linkUi?.formOffer?.value = null
        }
        // Reselect at a tab root scrolls that root to the top (navigation-shell.md); one count per tab.
        var reselects by rememberSaveable { mutableStateOf(listOf(0, 0, 0, 0)) }
        fun savedScope(of: ShellTab) = tabScopes.firstOrNull { it.startsWith("${of.name}=") }?.substringAfter('=')
        fun withScope(of: ShellTab, key: String?) = tabScopes.filterNot { it.startsWith("${of.name}=") } +
            listOfNotNull(key?.let { "${of.name}=$it" })
        fun clearTabs() { ShellTab.entries.forEach { nav.clearBackStack(it.pattern) }; tabScopes = emptyList() }
        fun leaveShell() { clearTabs(); currentTab = ShellTab.ROOMS.name; nav.navigate(HOME_ROUTE) { popUpTo(SHELL_GRAPH) { inclusive = true } } }
        fun roomsRoot() {
            nav.clearBackStack(ROOMS_ROUTE); tabScopes = withScope(ShellTab.ROOMS, null)
            currentTab = ShellTab.ROOMS.name
            nav.navigate(ROOMS_ROUTE) { popUpTo(SHELL_GRAPH); launchSingleTop = true }
        }
        /** Replaces "pop to home": outside the shell, onboarding; signed out, leave it; a stale scope, the Rooms root. */
        fun resetToRoot() {
            val current = liveTab()
            if (current == null) nav.popBackStack(HOME_ROUTE, false)
            else if (!auth.state.value.signedIn) leaveShell()
            else { clearTabs(); if (current == ShellTab.ROOMS) nav.popBackStack(ROOMS_ROUTE, false) else roomsRoot() }
        }
        fun selectTab(target: ShellTab, restore: Boolean = true) {
            val actual = auth.state.value
            val current = liveTab() ?: return
            if (!actual.signedIn) return
            focus.clearFocus()
            if (current == target) {
                if (nav.currentBackStackEntry?.destination?.route == target.pattern && nav.previousBackStackEntry == null)
                    reselects = reselects.toMutableList().also { it[target.ordinal]++ }
                else nav.popBackStack(target.pattern, false)
                return
            }
            val route = target.route(actual) ?: return
            val key = scopeKey(actual)
            val keep = restore && savedScope(target) == key
            if (!keep) nav.clearBackStack(target.pattern)
            tabScopes = withScope(current, key); tabScopes = withScope(target, null)
            currentTab = target.name
            nav.navigate(route) { popUpTo(SHELL_GRAPH) { saveState = true }; launchSingleTop = true; restoreState = keep }
        }
        /**
         * One router for a notice link, from a center row or a tapped push. The [source] entry must be the
         * current Activity entry: targets load against its ID and the guarded flow re-checks access.
         * Nothing is marked read. Unsupported destinations stay on Activity.
         */
        fun openNoticeLink(source: NavBackStackEntry, link: NotificationDestination) {
            val targets = messageTargets ?: return
            when (link) {
                is NotificationDestination.Room -> {
                    val target = link.messageId?.let { MessageTarget.RoomMessage(link.roomId, it) }
                        ?: link.pingId?.let { MessageTarget.RoomPing(link.roomId, it) }
                    if (target != null) targets.load(displayedSession, target, source.id)
                    else notificationRoomRoute(displayedSession, link.roomId)?.let { route ->
                        focus.clearFocus(); conversations.open(link.roomId, interacted = true, expected = displayedSession)
                        nav.navigate(route) { launchSingleTop = true }
                    }
                }
                is NotificationDestination.Direct -> if (link.messageId != null)
                    targets.load(displayedSession, MessageTarget.DirectMessage(link.peerId, link.messageId), source.id)
                    else openDirect(link.peerId)
                NotificationDestination.DirectInbox -> openDirect(null)
                NotificationDestination.Account -> notificationAccountRoute(displayedSession)?.let { route ->
                    focus.clearFocus(); nav.navigate(route) { launchSingleTop = true }
                }
                NotificationDestination.ChooseUsername -> usernames?.open() ?: Unit
                // A guest's welcome notice. It only asks; the visit ends once the person agrees.
                NotificationDestination.Registration -> if (displayedSession.phase == SessionPhase.GUEST) guestQuestion = GuestQuestion.JOIN
            }
        }
        // A tapped push lands on Activity for the signed-in account it was posted for; that entry then
        // routes its link (below). Sign-in first, another account or server, or no server drops it, and
        // it is never replayed after a later sign-in.
        val pendingTap = pushTaps?.state?.collectAsStateWithLifecycle()?.value
        LaunchedEffect(pendingTap, session, state.hasLoadedSettings, state.settings.server, entry, entryStarted, inNotifications) {
            val tap = pendingTap ?: return@LaunchedEffect
            if (tap.matches(session)) {
                if (!inNotifications && entryStarted && nav.currentBackStackEntry === entry) selectTab(ShellTab.ACTIVITY, restore = false)
            } else if (pushTapSettled(session, state.hasLoadedSettings, state.settings.server != null)) pushTaps.take(tap)
        }
        // What another app shared (docs/milestones/share-in.md): the choice of a conversation opens over whatever is on
        // screen, like any navigation. It waits while nobody is signed in and ends when that choice is left without one.
        val offeredShare = shares?.state?.collectAsStateWithLifecycle()?.value
        var shownShare by remember { mutableStateOf<io.github.thiesi.chitchat.core.share.SharedContent?>(null) }
        LaunchedEffect(offeredShare, session.signedIn, session.updateRequired, entry, entryStarted) {
            if (shares == null || entry == null || !entryStarted || nav.currentBackStackEntry !== entry) return@LaunchedEffect
            val choosing = entry.destination.route == SHARE_ROUTE
            when {
                // Nothing to choose a place for: the process was replaced since.
                offeredShare == null -> { shownShare = null; if (choosing) nav.popBackStack() }
                choosing -> shownShare = offeredShare
                shownShare === offeredShare -> { shownShare = null; shares.drop(offeredShare) }
                session.signedIn && !session.updateRequired && inShell() -> { focus.clearFocus(); nav.navigate(SHARE_ROUTE) { launchSingleTop = true } }
            }
        }
        val sharePlacement = shares?.placement?.collectAsStateWithLifecycle()?.value
        LaunchedEffect(sharePlacement, entry, entryStarted) {
            if (sharePlacement == null || entry == null || !entryStarted || nav.currentBackStackEntry !== entry) return@LaunchedEffect
            if (shareTargetOf(entry.destination.route, entry.arguments?.getLong("roomId", -1), entry.arguments?.getLong("peerId", -1)) != sharePlacement.target)
                shares.abandon(sharePlacement)
        }
        // A password change gave this phone a fresh sign-in: every open screen belonged to the old one, so it starts on
        // Rooms, where the notice is. Once per sign-in (saved), never again on rotation or after the person moved on.
        var freshSignInLanded by rememberSaveable { mutableStateOf(-1L) }
        LaunchedEffect(session.passwordChanged, session.generation, entry) {
            // Generations start over with the process, so an answered notice also forgets where the last one landed.
            if (session.passwordChanged == null) { freshSignInLanded = -1L; return@LaunchedEffect }
            if (session.phase != SessionPhase.AUTHENTICATED || freshSignInLanded == session.generation || !inShell()) return@LaunchedEffect
            freshSignInLanded = session.generation
            resetToRoot()
        }
        val atHome = entry?.destination?.route.let { it == null || it == HOME_ROUTE }
        LaunchedEffect(entry, session.phase, session.server, session.generation,
            session.user?.id, session.user?.sessionVersion) {
            if (nav.currentBackStackEntry !== entry) return@LaunchedEffect
            // Two graphs: signed in, the shell (Rooms root first); otherwise onboarding, with every cleanup below.
            if (session.signedIn && entry?.destination?.route == HOME_ROUTE) {
                currentTab = ShellTab.ROOMS.name
                val step = if (newAccountPending) firstNewAccountStep() else null
                newAccountPending = false
                nav.navigate(SHELL_GRAPH) { popUpTo(HOME_ROUTE) { inclusive = true } }
                step?.let { nav.navigate(it) }
                return@LaunchedEffect
            }
            val searchArgs = entry?.arguments
            val atSearch = entry?.destination?.route == SEARCH_ROUTE
            if (atSearch && (search == null || searchArgs == null || !matchesSearchScope(session,
                searchArgs.getLong("generation", -1), searchArgs.getLong("viewer", -1),
                searchArgs.getInt("version", -1), searchArgs.getString("server"))))
                resetToRoot()
            else if (entry?.destination?.route != null && !atSearch) search?.state?.value?.entry?.let(search::close)
            if (entry?.destination?.route in setOf(NOTIFICATIONS_ROUTE, NOTIFICATION_ROOM_ROUTE, NOTIFICATION_ACCOUNT_ROUTE) &&
                (!noticeScope || notifications == null))
                resetToRoot()
            val accountRoute = entry?.destination?.route in setOf("account", NOTIFICATION_ACCOUNT_ROUTE)
            if (accountRoute && session.phase != SessionPhase.AUTHENTICATED) {
                resetToRoot()
                account.cancel()
                typingPreferences?.cancel()
            } else if (entry?.destination?.route != null && !accountRoute) {
                account.cancel(); typingPreferences?.cancel()
            }
            if (entry?.destination?.route == "rooms" && !session.signedIn) {
                resetToRoot()
                rooms.cancel()
            } else if (entry?.destination?.route != null && entry?.destination?.route != "rooms") rooms.cancel()
            // The room being managed stays in memory while any of its screens is on top, and no longer.
            if (entry?.destination?.route.let { it != null && !it.startsWith("rooms/") }) manageRoom?.leave()
            // The same for reports: the list stays while one of them is open, and evidence only while its own screen is.
            if (entry?.destination?.route.let { it != null && it != REPORTS_ROUTE && it != REPORT_ROUTE }) reportQueue?.leave()
            if (entry?.destination?.route.let { it != null && it != REPORT_ROUTE }) reportCase?.leave()
            // The list of people also stays below the reports about one of them.
            if (entry?.destination?.route.let { it != null && it != PEOPLE_ROUTE && it != PERSON_ROUTE && it != REPORTS_ROUTE && it != REPORT_ROUTE }) people?.leave()
            if (entry?.destination?.route.let { it != null && it != SERVER_STATUS_ROUTE }) serverStatus?.leave()
            if (entry?.destination?.route.let { it != null && it != LOCKDOWN_ROUTE }) lockdown?.leave()
            val conversation = entry?.destination?.route?.startsWith("conversation/") == true || entry?.destination?.route == NOTIFICATION_ROOM_ROUTE
            if (entry?.destination?.route != null && (!conversation || !session.signedIn))
                ignores?.cancel()
            if (conversation && !session.signedIn) {
                resetToRoot()
                conversations.cancel()
            } else if (entry?.destination?.route != null && !conversation) conversations.leavePane()
            val direct = entry?.destination?.route?.startsWith("direct") == true
            val args = entry?.arguments
            val sameScope = args != null && matchesDirectScope(session, args.getLong("generation", -1),
                args.getLong("viewer", -1), args.getInt("version", -1), args.getString("server"))
            val peer = args?.getLong("peerId", -1) ?: -1
            val validPeer = entry?.destination?.route?.startsWith("direct/") != true || peer > 0 && peer != session.user?.id
            if (direct && (!sameScope || !validPeer || directInbox == null || directThread == null)) {
                resetToRoot()
                directInbox?.background(); directThread?.leavePane()
            } else if (entry?.destination?.route != null && !direct) {
                directInbox?.background(); directThread?.leavePane()
            }
            if (!session.signedIn && inShell()) leaveShell()
        }
        val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        // A key from Replace or Create (O4a2b) shows over the composed shell; meanwhile the shell is out of TalkBack's reach.
        val recoveryUi = recoveryKeys?.state?.collectAsStateWithLifecycle()?.value
        val keyOverlay = recoveryUi?.shown?.takeIf { session.phase == SessionPhase.AUTHENTICATED && !session.updateRequired &&
            session.registrationRecoveryKey == null }
        // New sign-in recovery codes show the same way.
        val twoStepUi = twoStep?.state?.collectAsStateWithLifecycle()?.value
        val codesOverlay = twoStepUi?.codes?.takeIf { keyOverlay == null && session.phase == SessionPhase.AUTHENTICATED && !session.updateRequired &&
            session.registrationRecoveryKey == null }
        BoxWithConstraints(Modifier.fillMaxSize().imePadding()
            .then(if (keyOverlay != null || codesOverlay != null) Modifier.clearAndSetSemantics {} else Modifier)) {
        // A toolbar can consume the entire keyboard-visible landscape viewport. Keep editing
        // controls usable; system Back dismisses the IME and restores the ordinary navigation bar.
        val conversationRoute = entry?.destination?.route?.let { it.startsWith("direct") || it.startsWith("conversation/") ||
            it == NOTIFICATION_ROOM_ROUTE || it == SEARCH_ROUTE } == true
        val compactConversation = conversationRoute && maxHeight < 400.dp
        val compactKeyboard = imeVisible && maxHeight < 240.dp
        // Community guidelines (P-170): once per account on this device, between sign-in and the shell. Until the local
        // record is read, a plain surface rather than a flash of either screen.
        val acceptedGuidelines = guidelines?.accepted?.collectAsStateWithLifecycle()?.value
        val signedInUser = session.user.takeIf { session.phase == SessionPhase.AUTHENTICATED }
        val guidelinesGate = guidelines != null && signedInUser != null && session.server != null && !session.updateRequired
        if (session.signedIn && session.updateRequired)
            ServerUpdateScreen(session, state.settings.server?.value, onCheckAgain = auth::refresh, onSignOut = auth::signOut)
        // The registration key is shown once, before the guidelines screen and the shell (recovery-key.md, O4a2a).
        // The order is: update screen, key display, guidelines, then the shell or Find your people.
        else if (session.phase == SessionPhase.AUTHENTICATED && session.registrationRecoveryKey != null) {
            val server = state.settings.server?.value
            val host = server?.let { runCatching { java.net.URI(it).host }.getOrNull() }.orEmpty()
            // After a reset: "Your new recovery key" with "Your old key no longer works, and your other devices were signed
            // out." (recovery-key.md, O4b). After registration: "Save your recovery key".
            val afterReset = session.recoveryKeyOrigin == io.github.thiesi.chitchat.core.account.KeyOrigin.RESET
            RecoveryKeyDisplay(RecoveryKeyView(session.registrationRecoveryKey,
                if (afterReset) R.string.recovery_key_title_new else R.string.recovery_key_title_save,
                note = if (afterReset) R.string.recovery_key_reset_note else null,
                createdAt = (session.recoveryKey as? io.github.thiesi.chitchat.core.account.RecoveryKeyStatus.Known)?.createdAt),
                installation = session.installationName ?: breakableHost(host), host = host, username = session.user?.username.orEmpty(),
                onSaved = { auth.recoveryKeySaved(session) })
        }
        else if (guidelinesGate && acceptedGuidelines == null)
            Surface(Modifier.fillMaxSize().testTag("guidelines_loading"), color = MaterialTheme.colorScheme.background) {}
        else if (guidelinesGate && guidelines != null && signedInUser != null && session.server != null &&
            !acceptedGuidelines!!.covers(session.server.value, signedInUser.id))
            GuidelinesScreen(session, session.server.value, guidelines, policies, onSignOut = auth::signOut)
        else Scaffold(
            topBar = {
                // #459: ShellTopBar keeps Back and the actions on the title's first line when it wraps. That relies on
                // Material 1.4.0 measuring the title before it places the slots (onBarFirstLine); TopBarContractTest guards it.
                if (!compactKeyboard) ShellTopBar(entry?.destination?.route, tabRoot,
                    search = if (tabRoot && (tab == ShellTab.ROOMS || tab == ShellTab.DIRECT) && search != null &&
                        searchRoute(displayedSession) != null) { {
                        val source = entry
                        if (source != null && nav.currentBackStackEntry === source && matchesSearchScope(auth.state.value,
                            displayedSession.generation, displayedSession.user?.id ?: -1,
                            displayedSession.user?.sessionVersion ?: -1, displayedSession.server?.value))
                            searchRoute(displayedSession)?.let { route -> focus.clearFocus(); nav.navigate(route) { launchSingleTop = true } }
                    } } else null,
                    settings = if (atHome && state.hasLoadedSettings &&
                        closure !is io.github.thiesi.chitchat.core.account.ClosureState.Waiting) { {
                        nav.navigate("settings") { launchSingleTop = true }
                    } } else null,
                    conversation = conversationBar.current?.takeIf { it.entryId == entry?.id },
                    onBack = { nav.popBackStack() })
            },
            bottomBar = {
                // Only on a tab root, and out of layout and semantics while the IME shows (navigation-shell.md).
                if (session.signedIn && tab != null && tabRoot && !imeVisible) {
                    val tabs = ShellTab.entries.filter { when (it) {
                        ShellTab.DIRECT -> directInbox != null && directThread != null && directRoute(displayedSession) != null
                        ShellTab.ACTIVITY -> notifications != null && displayedSession.noticeIdentity() != null
                        else -> true
                    } }
                    val countText = if (session.noticeIdentity() == null || notifications == null) null
                        else notificationState.unreadCount?.let { count -> pluralStringResource(
                            if (notificationState.countStale) R.plurals.notifications_last_count else R.plurals.notifications_count, count, count)
                        } ?: stringResource(R.string.notifications_count_unknown)
                    ShellBar(tabs, tab, notificationState.unreadCount, notificationState.countStale, countText, ::selectTab)
                }
            },
        ) { insets ->
            Column(
                Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // The slot reports its level so the rules strip yields to a level-2 notice (O3b3a J1).
                var slotLevel by remember { mutableStateOf<io.github.thiesi.chitchat.core.status.StatusLevel?>(null) }
                if (!compactConversation && session.signedIn && realtime != null && connection?.generation == session.generation) {
                    io.github.thiesi.chitchat.feature.status.StatusSlot(session, connection, realtime::retry, auth::refresh, auth::refresh,
                        syncing = screenStatus.current.syncing || session.busy, stale = screenStatus.current.stale,
                        onShownLevel = { slotLevel = it })
                    io.github.thiesi.chitchat.feature.realtime.AnnouncementCard(connection, realtime::dismissBroadcast,
                        roomId = entry?.arguments?.getLong("roomId")?.takeIf { it > 0 })
                } else if (!compactConversation && session.signedIn) {
                    // No current connection snapshot: the session rows still show, so Refresh session stays reachable (PR223 review).
                    io.github.thiesi.chitchat.feature.status.StatusSlot(session, null, {}, auth::refresh, auth::refresh,
                        syncing = screenStatus.current.syncing || session.busy, stale = screenStatus.current.stale, connection = false,
                        onShownLevel = { slotLevel = it })
                } else androidx.compose.runtime.SideEffect { slotLevel = null }
                // Rules re-acceptance (O3b3a). The banner stacks directly under the status slot in room and DM conversations
                // (hidden at compact heights, like the slot); the dialog sits over the composed shell.
                if (rulesUpdate != null) {
                    val rulesUi by rulesUpdate.state.collectAsStateWithLifecycle()
                    val rulesRequired = io.github.thiesi.chitchat.feature.policies.rulesUpdateScope(session)
                    val inConversation = entry?.destination?.route.let { it?.startsWith("conversation/") == true ||
                        it == NOTIFICATION_ROOM_ROUTE || it == DIRECT_THREAD_ROUTE }
                    // It yields while the slot shows a level-2 notice (PL J1 on PR #276) and returns when that clears; a 403
                    // still reopens the dialog, so nothing is lost. Level-1 slot lines stack with it.
                    if (rulesRequired != null && inConversation && !compactConversation &&
                        slotLevel != io.github.thiesi.chitchat.core.status.StatusLevel.BLOCK)
                        RulesBanner(session, state.settings.server?.value, onReview = rulesUpdate::review)
                    if (rulesRequired != null && rulesRequired != rulesUi.dismissed)
                        RulesUpdatedDialog(session, state.settings.server?.value, rulesUpdate, policies)
                }
                // A required new username (play-readiness.md), after the rules: the same banner place and the same kind of dialog.
                if (usernames != null) {
                    val usernameUi by usernames.state.collectAsStateWithLifecycle()
                    val required = io.github.thiesi.chitchat.feature.account.usernameScope(session)
                    val inConversation = entry?.destination?.route.let { it?.startsWith("conversation/") == true ||
                        it == NOTIFICATION_ROOM_ROUTE || it == DIRECT_THREAD_ROUTE }
                    if (required != null && inConversation && !compactConversation &&
                        slotLevel != io.github.thiesi.chitchat.core.status.StatusLevel.BLOCK) UsernameBanner(usernames::open)
                    usernameUi.notice?.takeIf { session.phase == SessionPhase.AUTHENTICATED }?.let {
                        UsernameNoticeStrip(it, onDone = usernames::dismissNotice)
                    }
                    if (required != null && required != usernameUi.dismissed)
                        ChooseUsernameDialog(session, state.settings.server?.value, usernames)
                }
                // A guest's welcome on Rooms, and the one line before the visit ends, wherever they are.
                if (session.phase == SessionPhase.GUEST) GuestVisitStrip(session, welcome = entry?.destination?.route == ROOMS_ROUTE,
                    visible = !compactConversation && !session.updateRequired)
                // Server prefill P1, F (PL, TL): a link for another server while signed in. A dialog over whatever is on screen:
                // no navigation, no request, no departure (its own window suppresses read and typing proof), never stacked.
                linkUi?.signedInDialog?.collectAsStateWithLifecycle()?.value?.address?.let { linkAddress ->
                    SignedInLinkDialog(linkAddress.displayHost(), state.settings.server?.displayHost().orEmpty()) {
                        linkUi.signedInDialog.value = null
                    }
                }
                // "Didn't reach this phone" (O4a2b): on the Rooms root under the status slot, yielding to a level-2 slot
                // notice like the rules strip. It lasts for this runtime and ends on Go there, Not now or a changed status.
                if (recoveryKeys != null && entry?.destination?.route == ROOMS_ROUTE && session.phase == SessionPhase.AUTHENTICATED &&
                    session.recoveryKeyUndelivered != null && (session.recoveryKey as? io.github.thiesi.chitchat.core.account.RecoveryKeyStatus.Known)?.exists == true &&
                    !session.updateRequired && !compactConversation && slotLevel != io.github.thiesi.chitchat.core.status.StatusLevel.BLOCK)
                    io.github.thiesi.chitchat.feature.account.RecoveryKeyNotice(session.recoveryKeyUndelivered,
                        onGoThere = { recoveryKeys.dismissNotice(session); nav.navigate(RECOVERY_KEY_ROUTE) { launchSingleTop = true } },
                        onNotNow = { recoveryKeys.dismissNotice(session) })
                // The fresh sign-in a password change gave lands here: say what it did, until OK or the person leaves for
                // the notification settings.
                val changedPassword = session.passwordChanged
                if (passwords != null && changedPassword != null && entry?.destination?.route == ROOMS_ROUTE &&
                    session.phase == SessionPhase.AUTHENTICATED && !compactConversation)
                    io.github.thiesi.chitchat.feature.account.PasswordChangedStrip(changedPassword,
                        onNotifications = if (pushSettings == null) null else { {
                            passwords.dismissChanged(session); nav.navigate("notification_settings") { launchSingleTop = true }
                        } },
                        onDone = { passwords.dismissChanged(session) })
                if (state.loading) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.loading_settings), Modifier.padding(top = 16.dp))
                } else {
                    if (state.storageError) {
                        Text(
                            stringResource(R.string.settings_error),
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            color = MaterialTheme.colorScheme.error,
                        )
                        LanternTextButton(onClick = model::reload) { Text(stringResource(R.string.retry)) }
                    }
                    if (state.settings.serverError != null) Text(stringResource(R.string.saved_server_invalid),
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                    if (state.hasLoadedSettings) NavHost(navController = nav, startDestination = "home", modifier = Modifier.weight(1f).fillMaxWidth()) {
                        composable(HOME_ROUTE) {
                            // A successful save/forget replaces the page, not just its body:
                            // never retain the editor's scrolled offset on the confirmation.
                            key(state.settings.server?.value, session.generation) {
                                ScreenContent {
                                    val connecting = session.phase == SessionPhase.CONNECTING || session.phase == SessionPhase.NO_SERVER
                                    val outcome = closure
                                    if (accountDeletion != null && outcome != null &&
                                        io.github.thiesi.chitchat.feature.account.closureTakesOver(session, outcome)) {
                                        // The full-screen deletion outcomes (PL, D2). Done, and Back except while Waiting, go to
                                        // step 3 for this server; the outcome leaves memory (TL C4).
                                        io.github.thiesi.chitchat.feature.account.ClosureOutcomeScreen(outcome,
                                            installationLabel(session, state.settings.server?.value),
                                            checking = deletionUi?.checking != null, checkFailed = deletionUi?.checkFailed == true,
                                            onCheck = accountDeletion::check, onDone = {
                                                accountDeletion.dismiss(); chosen = false
                                                if (session.phase != SessionPhase.ANONYMOUS) auth.reconnect()
                                            })
                                    } else if (state.settings.server == null) {
                                        if (session.error?.kind == FailureKind.STORAGE || session.storageWarning) AuthScreen(session, auth)
                                        else if (!welcomed) WelcomeScreen { welcomed = true }
                                        else {
                                            androidx.activity.compose.BackHandler { welcomed = false }
                                            ServerEditor(state, model, onSaved = {}, onSubmitted = { savedInOnboarding = true; chosen = false }, linkUi = linkUi)
                                        }
                                    } else if (session.signedIn) {
                                        // Entering the shell; the signed-in hub is the You tab.
                                    } else if (leavingVisit || visitForm) {
                                        GuestLeaving()
                                    } else if (session.phase == SessionPhase.INVALIDATED && session.endedVisit != null) {
                                        GuestVisitEnded(session, session.endedVisit.name, onContinue = auth::reconnect,
                                            onOtherServer = { nav.navigate(SERVER_NEW_ROUTE) })
                                    } else if (savedInOnboarding && session.user == null &&
                                        (connecting || session.phase == SessionPhase.INVALIDATED && session.error != null)) {
                                        // Step 2 in place: connecting, or a failed bootstrap with the address kept and one notice.
                                        // An outdated server is a successful bootstrap and goes to Server found (O1).
                                        ServerEditor(state, model, onSaved = {}, onSubmitted = { savedInOnboarding = true; chosen = false },
                                            connecting = connecting, failure = session.error.takeIf { session.phase == SessionPhase.INVALIDATED },
                                            onRetry = auth::reconnect, linkUi = linkUi)
                                    } else if (session.phase == SessionPhase.ANONYMOUS && visiting && guidelines != null) {
                                        val origin = session.server?.value
                                        var guestDocument by rememberSaveable { mutableStateOf<io.github.thiesi.chitchat.core.policies.PolicyDocumentName?>(null) }
                                        GuestVisitStart(session, agreed = origin != null && acceptedGuidelines?.covers(origin,
                                            io.github.thiesi.chitchat.core.settings.GUESTS_ACCOUNT) == true,
                                            onAgree = { if (origin != null) guidelines.agreeAsGuest(origin, auth::startVisit) },
                                            onStart = auth::startVisit, onCheck = auth::refresh, onBack = { visiting = false },
                                            onPolicy = policies?.let { { name -> guestDocument = name } })
                                        val open = guestDocument
                                        if (open != null && policies != null)
                                            PolicyDocumentDialog(policies, open, session, state.settings.server?.value) { guestDocument = null }
                                    } else if (session.phase == SessionPhase.ANONYMOUS && !chosen) {
                                        ServerFound(session, state.settings.server?.value, onChoose = { flow -> auth.selectForm(flow); chosen = true },
                                            onOtherServer = { nav.navigate(SERVER_NEW_ROUTE) },
                                            onProvider = { provider -> auth.continueWith(provider); chosen = true },
                                            onGuest = if (guidelines == null) null else { { visiting = true } },
                                            onPolicy = policies?.let { { name -> nav.navigate(policyRoute(name, shell = false)) { launchSingleTop = true } } })
                                    } else if (session.phase == SessionPhase.ANONYMOUS) {
                                        // Like the visible Back: no leaving the form while its POST is in flight (its outcome shows there).
                                        // While the browser is waited for, Back stops waiting and returns to the form.
                                        val leaveForm = {
                                            if (session.browser != null) auth.cancelBrowser()
                                            else { if (session.pendingSignUp != null) auth.cancelSignUp(); chosen = false }
                                        }
                                        androidx.activity.compose.BackHandler(enabled = !session.busy, onBack = leaveForm)
                                        // The consent line's documents open over the form, so it stays composed and keeps what
                                        // was typed (the password never enters saved state; PR #273 review).
                                        var formDocument by rememberSaveable { mutableStateOf<io.github.thiesi.chitchat.core.policies.PolicyDocumentName?>(null) }
                                        val offer = linkUi?.formOffer?.collectAsStateWithLifecycle()?.value
                                        AuthScreen(session, auth, onBack = leaveForm,
                                            onPolicy = policies?.let { { name -> formDocument = name } },
                                            top = offer?.address?.let { address -> {
                                                LinkOfferLine(address.displayHost(), onUse = {
                                                    // Only this tap leaves the form (its typed text goes), to step 2 filled (PL, E).
                                                    linkUi.formOffer.value = null
                                                    linkUi.editorPrefill.value = offer
                                                    chosen = false
                                                    nav.navigate(SERVER_NEW_ROUTE) { launchSingleTop = true }
                                                }, onDismiss = { linkUi.formOffer.value = null })
                                            } })
                                        val open = formDocument
                                        if (open != null && policies != null)
                                            PolicyDocumentDialog(policies, open, session, state.settings.server?.value) { formDocument = null }
                                    } else {
                                        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                                            Text(stringResource(R.string.saved_server), style = MaterialTheme.typography.headlineLarge)
                                            Text(state.settings.server!!.value, style = MaterialTheme.typography.titleMedium)
                                            if (session.updateRequired && session.phase in setOf(SessionPhase.ANONYMOUS, SessionPhase.GUEST))
                                                ServerUpdateNotice(session, state.settings.server?.value) { nav.navigate(SERVER_NEW_ROUTE) }
                                            else {
                                                AuthScreen(session, auth)
                                                LanternOutlinedButton(onClick = { nav.navigate("server") }, enabled = session.canChangeServer) {
                                                    Text(stringResource(R.string.change_server))
                                                }
                                                if (!session.canChangeServer) Text(stringResource(R.string.sign_out_to_change_server))
                                            }
                                            PrivacyCard()
                                        }
                                    }
                                }
                            }
                        }
                        for (name in io.github.thiesi.chitchat.core.policies.PolicyDocumentName.entries) composable(policyRoute(name, shell = false)) {
                            if (!session.signedIn && policies != null) ScreenContent {
                                PolicyRoute(policies, name, session, state.settings.server?.value)
                            }
                        }
                        composable("server") {
                            ScreenContent {
                                if (session.canChangeServer) ServerEditor(state, model, onSaved = { nav.popBackStack() },
                                    onSubmitted = { savedInOnboarding = true; chosen = false })
                                else Text(stringResource(R.string.sign_out_to_change_server))
                            }
                        }
                        composable(SERVER_NEW_ROUTE) { // "Use a different server": step 2 with the field empty.
                            ScreenContent {
                                if (session.canChangeServer) ServerEditor(state, model, onSaved = { nav.popBackStack() }, startEmpty = true,
                                    onSubmitted = { savedInOnboarding = true; chosen = false }, linkUi = linkUi)
                                else Text(stringResource(R.string.sign_out_to_change_server))
                            }
                        }
                        composable("settings") {
                            ScreenContent { SettingsScreen(state, model, session.canChangeServer, dateFormat?.let { { io.github.thiesi.chitchat.feature.account.DateFormatSection(it, session) } }) }
                        }
                        navigation(route = SHELL_GRAPH, startDestination = ROOMS_ROUTE) {
                        composable(YOU_ROUTE) {
                            if (session.phase == SessionPhase.AUTHENTICATED) TabRoot(reselects[ShellTab.YOU.ordinal]) { ScreenContent {
                                // Only someone who may have reports to look after asks for them; the server's answer decides.
                                val known = rooms.state.collectAsStateWithLifecycle().value.rooms
                                val reviews = reportQueue != null && !session.updateRequired &&
                                    io.github.thiesi.chitchat.core.moderation.mayReviewReports(session.user, known)
                                val started = it.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.STARTED)
                                LaunchedEffect(reviews, started) { if (reviews && started) reportQueue.count() }
                                YouScreen(session, auth, state.settings.server?.value, pushSettings != null,
                                    openReports = reportQueue?.state?.collectAsStateWithLifecycle()?.value?.open?.takeIf { _ -> reviews },
                                    steward = io.github.thiesi.chitchat.feature.admin.StewardRoutes(
                                        reports = { nav.navigate(REPORTS_ROUTE) { launchSingleTop = true } },
                                        people = { nav.navigate(PEOPLE_ROUTE) { launchSingleTop = true } },
                                        status = { nav.navigate(SERVER_STATUS_ROUTE) { launchSingleTop = true } },
                                        lockdown = { nav.navigate(LOCKDOWN_ROUTE) { launchSingleTop = true } }),
                                    onNotifications = { nav.navigate("notification_settings") { launchSingleTop = true } },
                                    onAppearance = { nav.navigate("settings") { launchSingleTop = true } },
                                    onAccount = { nav.navigate("account") { launchSingleTop = true } },
                                    onChangeServer = { nav.navigate("server") },
                                    onLicences = { nav.navigate(LICENCES_ROUTE) { launchSingleTop = true } },
                                    onPolicy = policies?.let { { name -> nav.navigate(policyRoute(name, shell = true)) { launchSingleTop = true } } },
                                    onChooseUsername = usernames?.let { it::open },
                                    onPicture = ownPicture?.let { { nav.navigate(PICTURE_ROUTE) { launchSingleTop = true } } },
                                    onInvite = { nav.navigate(INVITE_ROUTE) { launchSingleTop = true } })
                            } }
                            else if (session.phase == SessionPhase.GUEST) TabRoot(reselects[ShellTab.YOU.ordinal]) { ScreenContent {
                                GuestYouScreen(session, state.settings.server?.value, onJoin = { guestQuestion = GuestQuestion.JOIN },
                                    onLeave = { guestQuestion = GuestQuestion.LEAVE },
                                    onAppearance = { nav.navigate("settings") { launchSingleTop = true } },
                                    onLicences = { nav.navigate(LICENCES_ROUTE) { launchSingleTop = true } },
                                    onPolicy = policies?.let { { name -> nav.navigate(policyRoute(name, shell = true)) { launchSingleTop = true } } })
                            } }
                        }
                        composable(INVITE_ROUTE) {
                            val server = state.settings.server
                            if (session.phase == SessionPhase.AUTHENTICATED && server != null) ScreenContent {
                                io.github.thiesi.chitchat.feature.invite.InviteScreen(session, server)
                            }
                        }
                        composable(PICTURE_ROUTE) {
                            if (session.phase == SessionPhase.AUTHENTICATED && ownPicture != null) ScreenContent {
                                io.github.thiesi.chitchat.feature.picture.PictureScreen(ownPicture, session,
                                    installationLabel(session, state.settings.server?.value))
                            }
                        }
                        composable(FIND_PEOPLE_ROUTE) {
                            if (session.phase == SessionPhase.AUTHENTICATED) {
                                val startChatting = { nav.popBackStack(ROOMS_ROUTE, false); Unit }
                                androidx.activity.compose.BackHandler(onBack = startChatting)
                                val host = state.settings.server?.value?.let { runCatching { java.net.URI(it).host }.getOrNull() }.orEmpty()
                                io.github.thiesi.chitchat.feature.rooms.FindPeopleScreen(rooms, session.user?.username.orEmpty(),
                                    session.installationName ?: breakableHost(host), startChatting)
                            }
                        }
                        composable("account") { destination ->
                            // Export my data first (PL, D2): back here with Export personal data brought into view.
                            val focusExport = destination.savedStateHandle.getStateFlow(FOCUS_EXPORT_KEY, false).collectAsStateWithLifecycle().value
                            if (session.phase == SessionPhase.AUTHENTICATED) ScreenContent {
                                AccountScreen(account, session, auth::refresh, installation = installationLabel(session, state.settings.server?.value),
                                    onRecoveryKey = recoveryKeys?.let { { nav.navigate(RECOVERY_KEY_ROUTE) { launchSingleTop = true } } },
                                    onPassword = passwords?.let { { nav.navigate(PASSWORD_ROUTE) { launchSingleTop = true } } },
                                    twoStep = twoStep, onTwoStep = { nav.navigate(TWO_STEP_ROUTE) { launchSingleTop = true } },
                                    onPlaces = signInPlaces?.let { { nav.navigate(SIGN_IN_PLACES_ROUTE) { launchSingleTop = true } } },
                                    onMethods = signInMethods?.let { { nav.navigate(SIGN_IN_METHODS_ROUTE) { launchSingleTop = true } } },
                                    focusExport = focusExport, onExportFocused = { destination.savedStateHandle[FOCUS_EXPORT_KEY] = false })
                                typingPreferences?.let { Spacer(Modifier.height(24.dp)); TypingPreferenceCard(it, session, auth::refresh) }
                                // Last in Privacy and security (PL, D2); nothing new starts under the update state.
                                if (accountDeletion != null && !session.updateRequired)
                                    io.github.thiesi.chitchat.feature.account.DeleteAccountRow { nav.navigate(DELETE_ACCOUNT_ROUTE) { launchSingleTop = true } }
                            }
                        }
                        composable(DELETE_ACCOUNT_ROUTE) {
                            if (session.phase == SessionPhase.AUTHENTICATED && accountDeletion != null) ScreenContent {
                                io.github.thiesi.chitchat.feature.account.DeleteAccountScreen(accountDeletion, session,
                                    installationLabel(session, state.settings.server?.value),
                                    onExportFirst = {
                                        nav.previousBackStackEntry?.takeIf { it.destination.route == "account" }?.savedStateHandle?.set(FOCUS_EXPORT_KEY, true)
                                        nav.popBackStack()
                                    },
                                    onCancel = { nav.popBackStack() })
                            }
                        }
                        for (name in io.github.thiesi.chitchat.core.policies.PolicyDocumentName.entries) composable(policyRoute(name, shell = true)) {
                            if (session.signedIn && policies != null) ScreenContent {
                                PolicyRoute(policies, name, session, state.settings.server?.value)
                            }
                        }
                        composable(PASSWORD_ROUTE) {
                            if (session.phase == SessionPhase.AUTHENTICATED && passwords != null) ScreenContent {
                                // A new sign-in starts without this phone's unsent drafts, so the screen says so first.
                                val directDrafts = directThread?.drafts?.collectAsStateWithLifecycle()?.value.orEmpty()
                                io.github.thiesi.chitchat.feature.account.PasswordScreen(passwords, session, auth::refresh,
                                    pushOn = pushPhone?.status?.collectAsStateWithLifecycle()?.value?.comesBack == true,
                                    unsentDrafts = roomDraftCount > 0 || directDrafts.isNotEmpty())
                            }
                        }
                        composable(TWO_STEP_ROUTE) {
                            if (session.phase == SessionPhase.AUTHENTICATED && twoStep != null) ScreenContent {
                                // Turning it off starts a new sign-in here, as a password change does.
                                val directDrafts = directThread?.drafts?.collectAsStateWithLifecycle()?.value.orEmpty()
                                io.github.thiesi.chitchat.feature.account.TwoStepScreen(twoStep, session,
                                    installationLabel(session, state.settings.server?.value),
                                    pushOn = pushPhone?.status?.collectAsStateWithLifecycle()?.value?.comesBack == true,
                                    unsentDrafts = roomDraftCount > 0 || directDrafts.isNotEmpty(),
                                    onSetup = { nav.navigate(AUTHENTICATOR_ROUTE) { launchSingleTop = true } })
                            }
                        }
                        composable(AUTHENTICATOR_ROUTE) {
                            if (session.phase == SessionPhase.AUTHENTICATED && twoStep != null) ScreenContent {
                                val context = androidx.compose.ui.platform.LocalContext.current
                                io.github.thiesi.chitchat.feature.account.AuthenticatorSetupScreen(twoStep, session,
                                    installationLabel(session, state.settings.server?.value), copy = { copySecret(context, it) },
                                    onDone = { nav.popBackStack(AUTHENTICATOR_ROUTE, true) })
                            }
                        }
                        composable(SIGN_IN_PLACES_ROUTE) {
                            if (session.phase == SessionPhase.AUTHENTICATED && signInPlaces != null) ScreenContent {
                                io.github.thiesi.chitchat.feature.account.SignInPlacesScreen(signInPlaces, session)
                            }
                        }
                        composable(SIGN_IN_METHODS_ROUTE) {
                            if (session.phase == SessionPhase.AUTHENTICATED && signInMethods != null) ScreenContent {
                                io.github.thiesi.chitchat.feature.account.SignInMethodsScreen(signInMethods, session,
                                    onPassword = { nav.navigate(PASSWORD_ROUTE) { launchSingleTop = true } },
                                    onSetPassword = { nav.navigate(SET_PASSWORD_ROUTE) { launchSingleTop = true } })
                            }
                        }
                        composable(SET_PASSWORD_ROUTE) {
                            if (session.phase == SessionPhase.AUTHENTICATED && passwords != null) ScreenContent {
                                val directDrafts = directThread?.drafts?.collectAsStateWithLifecycle()?.value.orEmpty()
                                io.github.thiesi.chitchat.feature.account.PasswordScreen(passwords, session, auth::refresh,
                                    pushOn = pushPhone?.status?.collectAsStateWithLifecycle()?.value?.comesBack == true,
                                    unsentDrafts = roomDraftCount > 0 || directDrafts.isNotEmpty(), first = true)
                            }
                        }
                        composable(RECOVERY_KEY_ROUTE) {
                            if (session.phase == SessionPhase.AUTHENTICATED && recoveryKeys != null) ScreenContent {
                                io.github.thiesi.chitchat.feature.account.RecoveryKeyScreen(recoveryKeys, session,
                                    installationLabel(session, state.settings.server?.value))
                            }
                        }
                        composable(LICENCES_ROUTE) {
                            ScreenContent { io.github.thiesi.chitchat.feature.licences.LicencesScreen { index ->
                                nav.navigate("licences/$index") { launchSingleTop = true }
                            } }
                        }
                        composable(LICENCE_ROUTE, arguments = listOf(navArgument("index") { type = NavType.IntType })) { destination ->
                            ScreenContent { io.github.thiesi.chitchat.feature.licences.LicenceScreen(destination.arguments?.getInt("index") ?: -1) }
                        }
                        composable("notification_settings") {
                            if (session.phase == SessionPhase.AUTHENTICATED && pushSettings != null) ScreenContent {
                                io.github.thiesi.chitchat.feature.push.NotificationSettingsScreen(pushSettings, session, pushPhone)
                            }
                        }
                        composable(NOTIFICATION_ACCOUNT_ROUTE, arguments = notificationArguments()) { destination ->
                            val args = destination.arguments
                            if (args != null && matchesNotificationScope(session, args.getLong("generation", -1),
                                args.getLong("viewer", -1), args.getInt("version", -1), args.getString("server"))) ScreenContent {
                                AccountScreen(account, session, auth::refresh)
                                typingPreferences?.let { Spacer(Modifier.height(24.dp)); TypingPreferenceCard(it, session, auth::refresh) }
                            }
                        }
                        composable("rooms") { destination ->
                            if (session.signedIn) Column(Modifier.fillMaxSize()) {
                                if (roomDraftCount > 0) LanternTextButton(onClick = { conversations.showDrafts(displayedSession) },
                                    modifier = Modifier.fillMaxWidth().testTag("room_directory_drafts")) {
                                    Text(stringResource(R.string.room_drafts_count, roomDraftCount))
                                }
                                Box(Modifier.weight(1f)) { TabRoot(reselects[ShellTab.ROOMS.ordinal]) {
                                    RoomsScreen(rooms, auth::refresh, openRoom, onManageRoom = manageRoom?.let { { id ->
                                        nav.navigate("rooms/$id/manage") { launchSingleTop = true } } }) { nav.currentBackStackEntry === destination }
                                } }
                            }
                        }
                        composable(MANAGE_ROOM_ROUTE, arguments = roomArguments()) { destination ->
                            val id = destination.arguments?.getLong("roomId") ?: 0
                            if (session.phase == SessionPhase.AUTHENTICATED && manageRoom != null)
                                io.github.thiesi.chitchat.feature.rooms.ManageRoomScreen(manageRoom, session, id,
                                    onSettings = { nav.navigate("rooms/$id/settings") { launchSingleTop = true } },
                                    onInvite = { nav.navigate("rooms/$id/invite") { launchSingleTop = true } })
                        }
                        composable(ROOM_SETTINGS_ROUTE, arguments = roomArguments()) { destination ->
                            if (session.phase == SessionPhase.AUTHENTICATED && manageRoom != null) ScreenContent {
                                io.github.thiesi.chitchat.feature.rooms.RoomSettingsScreen(manageRoom, session, destination.arguments?.getLong("roomId") ?: 0)
                            }
                        }
                        composable(ROOM_INVITE_ROUTE, arguments = roomArguments()) { destination ->
                            if (session.phase == SessionPhase.AUTHENTICATED && manageRoom != null)
                                io.github.thiesi.chitchat.feature.rooms.InviteToRoomScreen(manageRoom, session, destination.arguments?.getLong("roomId") ?: 0)
                        }
                        composable(REPORTS_ROUTE) {
                            if (session.phase == SessionPhase.AUTHENTICATED && reportQueue != null)
                                io.github.thiesi.chitchat.feature.moderation.ReportQueueScreen(reportQueue, session) { id -> nav.navigate("reports/$id") { launchSingleTop = true } }
                        }
                        composable(REPORT_ROUTE, arguments = listOf(navArgument("caseId") { type = NavType.LongType })) { destination ->
                            if (session.phase == SessionPhase.AUTHENTICATED && reportCase != null) ScreenContent {
                                io.github.thiesi.chitchat.feature.moderation.ReportCaseScreen(reportCase, session, destination.arguments?.getLong("caseId") ?: 0,
                                    onModerate = { person -> nav.currentBackStackEntry === destination && moderation?.open(displayedSession, person, destination.id) == true },
                                    onHistory = { person -> if (nav.currentBackStackEntry === destination) {
                                        reportQueue?.about(person); nav.popBackStack(REPORTS_ROUTE, inclusive = false) } })
                            }
                        }
                        composable(PEOPLE_ROUTE) {
                            if (session.phase == SessionPhase.AUTHENTICATED && people != null)
                                io.github.thiesi.chitchat.feature.admin.PeopleScreen(people, session) { id -> nav.navigate("people/$id") { launchSingleTop = true } }
                        }
                        composable(PERSON_ROUTE, arguments = listOf(navArgument("userId") { type = NavType.LongType })) { destination ->
                            if (session.phase == SessionPhase.AUTHENTICATED && people != null) ScreenContent {
                                io.github.thiesi.chitchat.feature.admin.PersonScreen(people, session, destination.arguments?.getLong("userId") ?: 0,
                                    sheetOpen = moderationState?.open == true && moderationState.origin == destination.id,
                                    onModerate = { person -> if (nav.currentBackStackEntry === destination) moderation?.open(displayedSession, person, destination.id) },
                                    onReports = reportQueue?.takeIf { _ -> io.github.thiesi.chitchat.core.moderation.looksAfterEveryRoom(session.user) }?.let { queue -> { id: Long, name: String ->
                                        if (nav.currentBackStackEntry === destination) {
                                            queue.about(io.github.thiesi.chitchat.core.moderation.CasePerson(id, name)); nav.navigate(REPORTS_ROUTE) { launchSingleTop = true } } } })
                            }
                        }
                        composable(SERVER_STATUS_ROUTE) {
                            if (session.phase == SessionPhase.AUTHENTICATED && serverStatus != null) ScreenContent {
                                io.github.thiesi.chitchat.feature.admin.ServerStatusScreen(serverStatus, session)
                            }
                        }
                        composable(LOCKDOWN_ROUTE) {
                            if (session.phase == SessionPhase.AUTHENTICATED && lockdown != null) ScreenContent {
                                io.github.thiesi.chitchat.feature.admin.LockdownScreen(lockdown, session)
                            }
                        }
                        composable(NOTIFICATIONS_ROUTE, arguments = notificationArguments()) { destination ->
                            val args = destination.arguments
                            if (notifications != null && args != null && matchesNotificationScope(session,
                                args.getLong("generation", -1), args.getLong("viewer", -1), args.getInt("version", -1), args.getString("server"))) {
                                key(session.noticeIdentity()) {
                                    val started = destination.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.STARTED)
                                    LaunchedEffect(pendingTap, started) {
                                        val tap = pendingTap ?: return@LaunchedEffect
                                        val current = auth.state.value
                                        if (started && nav.currentBackStackEntry === destination && tap.matches(current) &&
                                            notifications.belongsTo(displayedSession) && displayedSession.noticeIdentity() == current.noticeIdentity() &&
                                            pushTaps.take(tap)) {
                                            val server = displayedSession.server ?: return@LaunchedEffect
                                            notificationDestination(server, tap.link)?.let { openNoticeLink(destination, it) }
                                        }
                                    }
                                    TabRoot(reselects[ShellTab.ACTIVITY.ordinal]) { NotificationCenterScreen(notifications, displayedSession, auth::refresh,
                                        onOpen = if (messageTargets == null) null else { item, link ->
                                            val current = auth.state.value
                                            if (nav.currentBackStackEntry === destination && notifications.belongsTo(displayedSession) &&
                                                displayedSession.noticeIdentity() == current.noticeIdentity() &&
                                                notifications.state.value.notifications.any { it === item }) openNoticeLink(destination, link)
                                        }) {
                                        nav.currentBackStackEntry === destination && destination.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                                    } }
                                }
                            }
                        }
                        composable(SEARCH_ROUTE, arguments = notificationArguments() +
                            navArgument("room") { type = NavType.LongType; defaultValue = -1L }) { destination ->
                            val args = destination.arguments
                            if (search != null && args != null && matchesSearchScope(displayedSession,
                                args.getLong("generation", -1), args.getLong("viewer", -1), args.getInt("version", -1), args.getString("server"))) {
                                MessageSearchScreen(search, displayedSession, destination.id, auth::refresh,
                                    roomId = args.getLong("room", -1).takeIf { it > 0 },
                                    roomName = { id -> rooms.state.value.rooms.firstOrNull { it.id == id }?.name },
                                    onOpen = if (messageTargets == null) null else { source, results, hit ->
                                        val actual = nav.currentBackStackEntry
                                        if (actual === destination && destination.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                                            source.navigationEntryId == destination.id && source.matches(auth.state.value) &&
                                            matchesSearchScope(auth.state.value, args.getLong("generation", -1),
                                                args.getLong("viewer", -1), args.getInt("version", -1), args.getString("server"))) {
                                            val choice = search.select(source, results, hit)
                                            if (choice != null) {
                                                val request = messageTargets.load(source.original, choice.target, source.navigationEntryId)
                                                if (request == null) search.cancelSelection(choice)
                                                else if (search.bindTarget(choice, request, messageTargets::cancel) == null) {
                                                    messageTargets.cancel(request); search.cancelSelection(choice)
                                                }
                                            }
                                        }
                                    }) {
                                    nav.currentBackStackEntry === destination && destination.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                                }
                            }
                        }
                        composable(SHARE_ROUTE) { destination ->
                            // Still drawn while the screen leaves, after its share was used.
                            val drawn = remember { arrayOfNulls<io.github.thiesi.chitchat.core.share.SharedContent>(1) }
                            val content = offeredShare?.also { drawn[0] = it } ?: drawn[0]
                            if (session.signedIn && content != null && shares != null) {
                                fun here() = nav.currentBackStackEntry === destination && displayedSession.roomDraftAccount() != null &&
                                    auth.state.value.roomDraftAccount() == displayedSession.roomDraftAccount()
                                val withFile = displayedSession.user?.guest == false
                                /** Back to the conversation the share was started over, or a new one in place of this choice. */
                                fun show(target: io.github.thiesi.chitchat.core.share.ShareTarget, route: String) {
                                    val below = nav.previousBackStackEntry
                                    focus.clearFocus()
                                    if (shareTargetOf(below?.destination?.route, below?.arguments?.getLong("roomId", -1), below?.arguments?.getLong("peerId", -1)) == target)
                                        nav.popBackStack()
                                    else nav.navigate(route) { popUpTo(SHARE_ROUTE) { inclusive = true } }
                                }
                                io.github.thiesi.chitchat.feature.share.ShareScreen(content, session, rooms,
                                    directInbox.takeIf { directThread != null }, isCurrentEntry = { nav.currentBackStackEntry === destination },
                                    onRoom = { id ->
                                        val target = io.github.thiesi.chitchat.core.share.ShareTarget.Room(id)
                                        if (here() && id > 0 && shares.place(content, target, withFile)) {
                                            conversations.open(id, interacted = true, expected = displayedSession)
                                            show(target, "conversation/$id")
                                        }
                                    },
                                    onPerson = { id ->
                                        val route = directRoute(auth.state.value, id)
                                        val target = io.github.thiesi.chitchat.core.share.ShareTarget.Person(id)
                                        if (here() && route != null && shares.place(content, target, withFile)) show(target, route)
                                    })
                            }
                        }
                        composable("conversation/{roomId}", arguments = listOf(navArgument("roomId") { type = NavType.LongType })) { destination ->
                            val id = destination.arguments?.getLong("roomId") ?: 0L
                            if (session.signedIn && id > 0)
                                ConversationScreen(conversations, id, auth::refresh, ignores, messageTargets, targetObscured,
                                    onProfile = profileOpener(destination, id), completion = completion, completionEntryId = destination.id, images = receivedImages,
                                    isEntryCurrent = { nav.currentBackStackEntry === destination }, onJoin = { guestQuestion = GuestQuestion.JOIN },
                                    onManage = manageRoom?.let { { nav.navigate("rooms/$id/manage") { launchSingleTop = true } } },
                                    onTopic = manageRoom?.let { manage -> { text -> manage.suggestInfo(id, text)
                                        nav.navigate("rooms/$id/settings") { launchSingleTop = true } } },
                                    directCommands = directCommands, onDirect = startDirect, onSearch = searchRoom(id),
                                    onStopped = { owner -> if (nav.currentBackStackEntry === destination) conversations.background()
                                        else conversations.leavePane(owner) }) {
                                    nav.currentBackStackEntry === destination && destination.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
                        }
                        composable(NOTIFICATION_ROOM_ROUTE, arguments = notificationArguments() +
                            navArgument("roomId") { type = NavType.LongType; defaultValue = -1L }) { destination ->
                            val args = destination.arguments
                            val id = args?.getLong("roomId", -1) ?: -1
                            if (id > 0 && args != null && matchesNotificationScope(session, args.getLong("generation", -1),
                                args.getLong("viewer", -1), args.getInt("version", -1), args.getString("server")))
                                ConversationScreen(conversations, id, auth::refresh, ignores, messageTargets, targetObscured,
                                    onProfile = profileOpener(destination, id), completion = completion, completionEntryId = destination.id, images = receivedImages,
                                    isEntryCurrent = { nav.currentBackStackEntry === destination }, onJoin = { guestQuestion = GuestQuestion.JOIN },
                                    onManage = manageRoom?.let { { nav.navigate("rooms/$id/manage") { launchSingleTop = true } } },
                                    onTopic = manageRoom?.let { manage -> { text -> manage.suggestInfo(id, text)
                                        nav.navigate("rooms/$id/settings") { launchSingleTop = true } } },
                                    directCommands = directCommands, onDirect = startDirect, onSearch = searchRoom(id),
                                    onStopped = { owner -> if (nav.currentBackStackEntry === destination) conversations.background()
                                        else conversations.leavePane(owner) }) {
                                    nav.currentBackStackEntry === destination && destination.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
                        }
                        composable(DIRECT_INBOX_ROUTE, arguments = directArguments()) { destination ->
                            val args = destination.arguments
                            if (directInbox != null && directThread != null && args != null && matchesDirectScope(session,
                                args.getLong("generation", -1), args.getLong("viewer", -1), args.getInt("version", -1), args.getString("server")))
                                TabRoot(reselects[ShellTab.DIRECT.ordinal]) { DirectInboxScreen(directInbox, directThread, auth::refresh, isCurrentEntry = {
                                    nav.currentBackStackEntry === destination && destination.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                                }) { openDirect(it) } }
                        }
                        composable(DIRECT_THREAD_ROUTE, arguments = directArguments(thread = true)) { destination ->
                            val args = destination.arguments
                            val peer = args?.getLong("peerId", -1) ?: -1
                            if (directThread != null && args != null && peer > 0 && peer != session.user?.id && matchesDirectScope(session,
                                args.getLong("generation", -1), args.getLong("viewer", -1), args.getInt("version", -1), args.getString("server")))
                                DirectThreadScreen(directThread, peer, auth::refresh, messageTargets, targetObscured,
                                    onProfile = profileOpener(destination), completion = completion, completionEntryId = destination.id, images = receivedImages,
                                    isEntryCurrent = { nav.currentBackStackEntry === destination },
                                    onStopped = { owner -> if (nav.currentBackStackEntry === destination) directThread.background()
                                        else directThread.leavePane(owner) }) {
                                    nav.currentBackStackEntry === destination && destination.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
                        }
                        }
                    }
                }
            }
        }
        }
        // Back at a Direct, Activity or You root goes to the Rooms root; at the Rooms root the system leaves the app.
        BackHandler(enabled = session.signedIn && !session.updateRequired && tabRoot && tab != null &&
            tab != ShellTab.ROOMS) { roomsRoot() }
        RoomDraftsDialog(conversations, session, openRoom)
        val question = guestQuestion
        if (question != null && session.phase == SessionPhase.GUEST && !session.updateRequired) GuestQuestionDialog(question, session,
            onDismiss = { guestQuestion = null }, onConfirm = {
                guestQuestion = null
                // The form opens as soon as the visit is over, like a choice on Server found.
                val next = if (question == GuestQuestion.JOIN) guestAccountFlow(session) else null
                auth.leaveVisit(next)
            })
        val profileChoice = profileState?.selection
        if (profiles != null && profileChoice != null && profileChoice.matches(displayedSession) &&
            !displayedSession.storageWarning && entryStarted && entry?.id == profileChoice.sourceEntryId) {
            val origin = entry
            fun current() = nav.currentBackStackEntry === origin &&
                origin.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                profileChoice.matches(auth.state.value) && profiles.state.value.selection === profileChoice
            // R3 (P-165): Report {name}… from the card's own rendered facts, never your own card. The report belongs to the
            // conversation the card is over (a room or a DM thread; anything else offers no entry), whose ReportHost shows
            // the form, outcome and follow-up; the card closes as the form opens, in the same frame, so the modal
            // suppression of read proof and typing never lapses in between (TL). Never gated by rules acceptance (P-167).
            val reportModel = io.github.thiesi.chitchat.feature.reports.LocalReports.current
            val route = origin?.destination?.route
            val reportOrigin = io.github.thiesi.chitchat.feature.reports.profileReportOrigin(
                room = route == "conversation/{roomId}" || route == NOTIFICATION_ROOM_ROUTE, direct = route == DIRECT_THREAD_ROUTE,
                roomId = origin?.arguments?.getLong("roomId", -1), peerId = origin?.arguments?.getLong("peerId", -1))
            val rendered = profileState.snapshot?.takeIf { !profileState.loading && profileState.error == null }
            val own = rendered?.profile?.id == displayedSession.user?.id
            // The card's outcomes so far when it opened: one that settles under the card is seen before a new form replaces it.
            val cardOpenedAt = androidx.compose.runtime.saveable.rememberSaveable(profileChoice) { reportModel?.settled ?: 0L }
            val onReport = rendered?.takeIf { reportModel != null && reportOrigin != null &&
                io.github.thiesi.chitchat.core.reports.offersPersonReport(it.report, own) }?.let { snapshot -> {
                    // Frozen at the tap from the profile this card rendered; a Refresh that replaced it fails closed.
                    if (current() && profiles.state.value.snapshot === snapshot && reportModel != null && reportOrigin != null) {
                        val person = io.github.thiesi.chitchat.feature.reports.personReport(snapshot)
                        val opened = reportModel.requestPerson(person.target, reportOrigin, person.pictureAvailable, person.name, cardOpenedAt)
                        if (opened != io.github.thiesi.chitchat.feature.reports.ReportOpen.UNAVAILABLE) profiles.close(profileChoice)
                    }
                } }
            // Moderate {name}…: the sheet takes over from the card in the same frame, with the profile this card rendered.
            val onModerate = rendered?.takeIf { moderation != null && !own && it.offersModeration() }?.let { snapshot -> {
                if (current() && profiles.state.value.snapshot === snapshot && moderation?.open(displayedSession, snapshot, profileChoice.sourceEntryId) == true)
                    profiles.close(profileChoice)
            } }
            // Message {name}: from a room only (in a direct conversation it would lead where one already is), never to a guest.
            val onMessage = rendered?.takeIf { directThread != null && !own && !it.profile.guest && displayedSession.user?.guest == false &&
                (route == "conversation/{roomId}" || route == NOTIFICATION_ROOM_ROUTE) }?.let { snapshot -> {
                    if (current() && profiles.state.value.snapshot === snapshot) { profiles.close(profileChoice); openDirect(snapshot.profile.id) }
                } }
            ProfileDialog(profileState, !displayedSession.busy && !displayedSession.refreshRequired &&
                !displayedSession.storageWarning,
                onRefresh = { if (current()) profiles.refresh(profileChoice) },
                onClose = { if (current()) profiles.close(profileChoice) },
                onReport = onReport,
                reported = io.github.thiesi.chitchat.core.reports.showsReportedCaption(rendered?.report, own), onModerate = onModerate, onMessage = onMessage)
        }
        if (moderation != null && moderationState?.open == true && entryStarted && entry?.id == moderationState.origin)
            io.github.thiesi.chitchat.feature.moderation.ModerationSheet(moderationState, displayedSession, moderation)
        if (messageTargets != null && targetState != null) {
            val route = entry?.destination?.route
            val args = entry?.arguments
            val roomId = args?.getLong("roomId")?.takeIf { (route == "conversation/{roomId}" || route == NOTIFICATION_ROOM_ROUTE && noticeScope) && it > 0 }
            val peerId = args?.getLong("peerId")?.takeIf { route == DIRECT_THREAD_ROUTE && it > 0 &&
                matchesDirectScope(session, args.getLong("generation", -1), args.getLong("viewer", -1),
                    args.getInt("version", -1), args.getString("server")) }
            val prepareDestination: (TargetSnapshot) -> Boolean = { snapshot -> when (snapshot) {
                is TargetSnapshot.RoomMessage -> notificationRoomRoute(snapshot.request.original, snapshot.context.room.id)?.let { next ->
                    if (conversations.prepareTarget(snapshot)) { focus.clearFocus(); nav.navigate(next); true } else false
                } == true
                is TargetSnapshot.RoomPing -> notificationRoomRoute(snapshot.request.original, snapshot.context.room.id)?.let { next ->
                    if (conversations.prepareTarget(snapshot)) { focus.clearFocus(); nav.navigate(next); true } else false
                } == true
                is TargetSnapshot.DirectMessage -> directRoute(snapshot.request.original, snapshot.context.peer.id)?.let { next ->
                    if (directThread?.prepareTarget(snapshot) == true) { focus.clearFocus(); nav.navigate(next); true } else false
                } == true
            } }
            ReplyTargetHost(messageTargets, targetState, session, conversations, directThread, entryStarted, roomId, peerId,
                onAccept = { snapshot ->
                    // Effects may outlive their rendered entry. Check the REAL current back-stack entry too.
                    val actual = nav.currentBackStackEntry
                    val actualArgs = actual?.arguments
                    val source = targetState.sourceEntryId
                    if (!snapshot.matches(auth.state.value) || messageTargets.state.value.request !== snapshot.request ||
                        actual?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != true) false
                    else if (source != null) {
                        if (actual !== entry || actual.id != source || actualArgs == null) false
                        else when (actual.destination.route) {
                            NOTIFICATIONS_ROUTE -> matchesNotificationScope(auth.state.value, actualArgs.getLong("generation", -1),
                                actualArgs.getLong("viewer", -1), actualArgs.getInt("version", -1), actualArgs.getString("server")) &&
                                prepareDestination(snapshot)
                            SEARCH_ROUTE -> {
                                val binding = search?.state?.value?.targetBinding
                                if (search == null || binding == null || binding.selection.results.attempt.entry.navigationEntryId != source ||
                                    !matchesSearchScope(auth.state.value, actualArgs.getLong("generation", -1),
                                        actualArgs.getLong("viewer", -1), actualArgs.getInt("version", -1), actualArgs.getString("server"))) false
                                else search.adoptTarget(binding, snapshot.request) { prepareDestination(snapshot) }
                            }
                            else -> false
                        }
                    } else when (snapshot) {
                        is TargetSnapshot.RoomMessage -> (actual.destination.route == "conversation/{roomId}" ||
                            actual.destination.route == NOTIFICATION_ROOM_ROUTE && actualArgs != null &&
                                matchesNotificationScope(auth.state.value, actualArgs.getLong("generation", -1), actualArgs.getLong("viewer", -1),
                                    actualArgs.getInt("version", -1), actualArgs.getString("server"))) &&
                            actualArgs?.getLong("roomId") == snapshot.context.room.id && conversations.adoptTarget(snapshot)
                        is TargetSnapshot.DirectMessage -> actual.destination.route == DIRECT_THREAD_ROUTE && actualArgs != null &&
                            actualArgs.getLong("peerId") == snapshot.context.peer.id && matchesDirectScope(auth.state.value,
                                actualArgs.getLong("generation", -1), actualArgs.getLong("viewer", -1),
                                actualArgs.getInt("version", -1), actualArgs.getString("server")) && directThread?.adoptTarget(snapshot) == true
                        else -> false
                    }
                }, onDenied = { request, failure ->
                    val binding = search?.state?.value?.targetBinding
                    if (binding?.request === request) search.targetDenied(binding, request, failure)
                    conversations.targetDenied(request, failure)
                    directThread?.targetDenied(request, failure)
                }, refreshSession = auth::refresh, entryId = entry?.id, actualEntryId = { nav.currentBackStackEntry?.id })
        }
        // Composed last, so its Back handler wins over the shell's; the same window, so FLAG_SECURE applies (O4a2b).
        if (keyOverlay != null && recoveryKeys != null) Box(Modifier.fillMaxSize()) {
            val server = state.settings.server?.value
            RecoveryKeyDisplay(RecoveryKeyView(keyOverlay.key,
                if (keyOverlay.replaced) R.string.recovery_key_title_new else R.string.recovery_key_title_save,
                note = if (keyOverlay.replaced) R.string.recovery_key_replaced_note else null, createdAt = keyOverlay.createdAt),
                installation = installationLabel(session, server), host = server?.let { runCatching { java.net.URI(it).host }.getOrNull() }.orEmpty(),
                username = session.user?.username.orEmpty(), onSaved = recoveryKeys::saved)
        }
        if (codesOverlay != null && twoStep != null && twoStepUi != null) Box(Modifier.fillMaxSize()) {
            val server = state.settings.server?.value
            RecoveryCodesDisplay(codesOverlay, twoStepUi.codesReplaced, installationLabel(session, server),
                host = server?.let { runCatching { java.net.URI(it).host }.getOrNull() }.orEmpty(),
                username = session.user?.username.orEmpty(), onSaved = twoStep::codesSaved)
        }
    } }
}

private fun installationLabel(session: io.github.thiesi.chitchat.core.session.SessionState, server: String?): String = session.installationName
    ?: breakableHost(server?.let { runCatching { java.net.URI(it).host }.getOrNull() }.orEmpty())

private const val LICENCES_ROUTE = "licences"
private const val PICTURE_ROUTE = "profile-picture"
private const val INVITE_ROUTE = "invite"
private const val SHARE_ROUTE = "share"

/** The conversation a destination shows, for a share that still has something to put into it. */
internal fun shareTargetOf(route: String?, roomId: Long?, peerId: Long?): io.github.thiesi.chitchat.core.share.ShareTarget? = when (route) {
    "conversation/{roomId}", NOTIFICATION_ROOM_ROUTE -> roomId?.let { io.github.thiesi.chitchat.core.share.ShareTarget.Room(it) }
    DIRECT_THREAD_ROUTE -> peerId?.let { io.github.thiesi.chitchat.core.share.ShareTarget.Person(it) }
    else -> null
}
private const val RECOVERY_KEY_ROUTE = "recovery-key"
private const val DELETE_ACCOUNT_ROUTE = "delete-account"
private const val FOCUS_EXPORT_KEY = "focus_export"
private const val SERVER_NEW_ROUTE = "server_new"
private const val PASSWORD_ROUTE = "password"
private const val TWO_STEP_ROUTE = "two_step"
private const val AUTHENTICATOR_ROUTE = "two_step/authenticator"
private const val SIGN_IN_PLACES_ROUTE = "sign_in_places"
private const val SIGN_IN_METHODS_ROUTE = "sign_in_methods"
private const val SET_PASSWORD_ROUTE = "sign_in_methods/password"
private const val FIND_PEOPLE_ROUTE = "find_people"
private const val MANAGE_ROOM_ROUTE = "rooms/{roomId}/manage"
private const val ROOM_SETTINGS_ROUTE = "rooms/{roomId}/settings"
private const val ROOM_INVITE_ROUTE = "rooms/{roomId}/invite"
private const val REPORTS_ROUTE = "reports"
private const val REPORT_ROUTE = "reports/{caseId}"
private const val PEOPLE_ROUTE = "people"
private const val PERSON_ROUTE = "people/{userId}"
private const val SERVER_STATUS_ROUTE = "server_status"
private const val LOCKDOWN_ROUTE = "lockdown"
private fun roomArguments() = listOf(navArgument("roomId") { type = NavType.LongType })
// Server documents (O3a2): signed out from Server found, signed in from You (inside the shell).
private const val POLICY_RULES_ROUTE = "policy/rules"
private const val POLICY_PRIVACY_ROUTE = "policy/privacy"
private const val SHELL_POLICY_RULES_ROUTE = "you/policy/rules"
private const val SHELL_POLICY_PRIVACY_ROUTE = "you/policy/privacy"
private const val POLICY_TERMS_ROUTE = "policy/terms"
private const val SHELL_POLICY_TERMS_ROUTE = "you/policy/terms"

private fun policyRoute(name: io.github.thiesi.chitchat.core.policies.PolicyDocumentName, shell: Boolean) = when (name) {
    io.github.thiesi.chitchat.core.policies.PolicyDocumentName.RULES -> if (shell) SHELL_POLICY_RULES_ROUTE else POLICY_RULES_ROUTE
    io.github.thiesi.chitchat.core.policies.PolicyDocumentName.PRIVACY -> if (shell) SHELL_POLICY_PRIVACY_ROUTE else POLICY_PRIVACY_ROUTE
    io.github.thiesi.chitchat.core.policies.PolicyDocumentName.TERMS -> if (shell) SHELL_POLICY_TERMS_ROUTE else POLICY_TERMS_ROUTE
}

/**
 * The shell bar's title for [route] (#459, P-222). Tab roots use their tab's name ("Rooms", "Direct", "Activity",
 * "You"); a pushed Direct or Activity screen keeps "Direct messages" or "Notifications". Every title is a string
 * resource, so TopBarContractTest can render each one: [BAR_ROUTES] lists every destination it covers.
 */
internal fun barTitleFor(route: String?, tabRoot: Boolean): Int = when {
    route == NOTIFICATIONS_ROUTE -> if (tabRoot) R.string.nav_activity else R.string.notifications_title
    route == SEARCH_ROUTE -> R.string.message_search_title
    route == DIRECT_INBOX_ROUTE && tabRoot -> R.string.nav_direct
    route?.startsWith("direct") == true -> R.string.dm_title
    route?.startsWith("conversation/") == true || route == NOTIFICATION_ROOM_ROUTE -> R.string.rooms_conversation
    else -> when (route) {
        "settings" -> R.string.settings
        "account", NOTIFICATION_ACCOUNT_ROUTE -> R.string.you_privacy_security
        PICTURE_ROUTE -> R.string.picture_title
        INVITE_ROUTE -> R.string.invite_title
        SHARE_ROUTE -> R.string.share_title
        RECOVERY_KEY_ROUTE -> R.string.recovery_key_row
        PASSWORD_ROUTE -> R.string.password_change
        TWO_STEP_ROUTE -> R.string.two_step_title
        AUTHENTICATOR_ROUTE -> R.string.authenticator_title
        SIGN_IN_PLACES_ROUTE -> R.string.places_title
        SIGN_IN_METHODS_ROUTE -> R.string.methods_title
        SET_PASSWORD_ROUTE -> R.string.password_set
        DELETE_ACCOUNT_ROUTE -> R.string.delete_account_row
        "notification_settings" -> R.string.notification_settings_title
        FIND_PEOPLE_ROUTE -> R.string.find_people_title
        LICENCES_ROUTE, LICENCE_ROUTE -> R.string.oss_licences_title
        POLICY_RULES_ROUTE, SHELL_POLICY_RULES_ROUTE -> R.string.policy_rules_bar
        POLICY_PRIVACY_ROUTE, SHELL_POLICY_PRIVACY_ROUTE -> R.string.policy_privacy_bar
        POLICY_TERMS_ROUTE, SHELL_POLICY_TERMS_ROUTE -> R.string.policy_terms_bar
        ROOMS_ROUTE -> R.string.rooms_title
        MANAGE_ROOM_ROUTE -> R.string.room_manage
        ROOM_SETTINGS_ROUTE -> R.string.room_settings
        ROOM_INVITE_ROUTE -> R.string.room_invite
        REPORTS_ROUTE -> R.string.cases_title
        REPORT_ROUTE -> R.string.case_title
        PEOPLE_ROUTE -> R.string.people_title
        PERSON_ROUTE -> R.string.person_title
        SERVER_STATUS_ROUTE -> R.string.server_status_title
        LOCKDOWN_ROUTE -> R.string.lockdown_title
        YOU_ROUTE -> R.string.nav_you
        else -> R.string.app_name
    }
}

/** Whether the shell bar shows its icon Back on [route] (P-76; Find your people is the O2b exception). */
internal fun barHasBack(route: String?, tabRoot: Boolean) =
    !(route == null || route == HOME_ROUTE) && !tabRoot && route != FIND_PEOPLE_ROUTE

/** Every destination of the nav graph, in order; BarRoutesTest checks it against the graph's composable() calls. */
internal val BAR_ROUTES: List<String> = listOf(HOME_ROUTE) +
    io.github.thiesi.chitchat.core.policies.PolicyDocumentName.entries.map { policyRoute(it, shell = false) } +
    listOf("server", SERVER_NEW_ROUTE, "settings", YOU_ROUTE, INVITE_ROUTE, PICTURE_ROUTE, FIND_PEOPLE_ROUTE, "account", DELETE_ACCOUNT_ROUTE) +
    io.github.thiesi.chitchat.core.policies.PolicyDocumentName.entries.map { policyRoute(it, shell = true) } +
    listOf(PASSWORD_ROUTE, TWO_STEP_ROUTE, AUTHENTICATOR_ROUTE, SIGN_IN_PLACES_ROUTE, SIGN_IN_METHODS_ROUTE, SET_PASSWORD_ROUTE, RECOVERY_KEY_ROUTE, LICENCES_ROUTE, LICENCE_ROUTE, "notification_settings", NOTIFICATION_ACCOUNT_ROUTE, ROOMS_ROUTE,
        MANAGE_ROOM_ROUTE, ROOM_SETTINGS_ROUTE, ROOM_INVITE_ROUTE, REPORTS_ROUTE, REPORT_ROUTE,
        PEOPLE_ROUTE, PERSON_ROUTE, SERVER_STATUS_ROUTE, LOCKDOWN_ROUTE,
        NOTIFICATIONS_ROUTE, SEARCH_ROUTE, SHARE_ROUTE, "conversation/{roomId}", NOTIFICATION_ROOM_ROUTE, DIRECT_INBOX_ROUTE, DIRECT_THREAD_ROUTE)

/**
 * One document screen: opened for the rendered session (server and generation), and dropped when the screen genuinely
 * leaves; a configuration change keeps it (memory only, play-readiness.md §1).
 */
@Composable
internal fun PolicyRoute(model: io.github.thiesi.chitchat.feature.policies.PolicyDocumentViewModel,
    name: io.github.thiesi.chitchat.core.policies.PolicyDocumentName, session: io.github.thiesi.chitchat.core.session.SessionState, server: String?) {
    val activity = androidx.activity.compose.LocalActivity.current
    // This screen instance owns what it opens; its late dispose (exit transition) can't close a newer screen's document.
    val owner = remember { Any() }
    LaunchedEffect(name, session.server, session.generation) { model.open(name, session, owner) }
    androidx.compose.runtime.DisposableEffect(model) { onDispose { if (activity?.isChangingConfigurations != true) model.close(owner) } }
    val host = server?.let { runCatching { java.net.URI(it).host }.getOrNull() }.orEmpty()
    io.github.thiesi.chitchat.feature.policies.PolicyDocumentScreen(model, name, session.installationName ?: breakableHost(host))
}

/** The first screen a new account sees after the shell is entered. O4a (recovery key) and O3b (rules) insert before it. */
private fun firstNewAccountStep(): String = FIND_PEOPLE_ROUTE
private const val LICENCE_ROUTE = "licences/{index}"

/** A tab root: its screen sees the tab's reselect count (scroll to top on reselection). */
@Composable
private fun TabRoot(reselect: Int, content: @Composable () -> Unit) =
    androidx.compose.runtime.CompositionLocalProvider(io.github.thiesi.chitchat.core.ui.LocalTabReselect provides reselect, content = content)

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, // LocalBringIntoViewSpec (B)
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class) // isImeVisible
@Composable
private fun ScreenContent(content: @Composable () -> Unit) {
    val scroll = rememberScrollState()
    io.github.thiesi.chitchat.core.ui.OnTabReselect { scroll.animateScrollTo(0) }
    // A form's primary action can pin below the scroller, above the keyboard (#275, PL): the screen's own background,
    // 16dp around the button, and a 1dp line edge only while content is hidden beneath it.
    val slot = remember { io.github.thiesi.chitchat.core.ui.PinnedActionSlot() }
    androidx.compose.runtime.SideEffect { slot.scrollBy = { distance -> scroll.animateScrollBy(distance) } }
    val line = io.github.thiesi.chitchat.core.theme.ChitChatTheme.colors.line
    // B (#351, P-78): the focused text field keeps its label whole while the viewport's height changes (the keyboard's
    // slide), and focus moves land by the same rule (see ScreenKeepInView).
    val view = androidx.compose.ui.platform.LocalView.current
    val keep = remember(view) { io.github.thiesi.chitchat.core.ui.ScreenKeepInView(textEditor = view::onCheckIsTextEditor) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    keep.margin = with(density) { io.github.thiesi.chitchat.core.ui.FormDialogLabelMargin.toPx() }
    keep.labelBand = with(density) { MaterialTheme.typography.bodySmall.lineHeight.toPx() }
    // The first text line from the label's top: minimizedLabelHalfHeight (the label offset's value), then M3's outlined
    // content padding, for bodyLarge's line (see ScreenKeepInView.firstLine and its M3 bytecode note).
    keep.firstLine = with(density) {
        val top = MaterialTheme.typography.bodySmall.lineHeight.toPx() / 2f +
            androidx.compose.material3.OutlinedTextFieldDefaults.contentPadding().calculateTopPadding().toPx()
        top..(top + MaterialTheme.typography.bodyLarge.lineHeight.toPx())
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // After an applied move, a zero-distance mutation takes the scroll mutex, undispatched, so a running bring-into-view
    // is cancelled inline and can't move the field afterwards (the A3 pattern).
    val cancelBringIntoView: () -> Unit = {
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            scroll.scroll(androidx.compose.foundation.MutatePriority.Default) { }
        }
    }
    val fallbackSpec = androidx.compose.foundation.gestures.LocalBringIntoViewSpec.current
    val spec = remember(keep, fallbackSpec) { keep.spec(fallbackSpec) }
    androidx.compose.runtime.CompositionLocalProvider(io.github.thiesi.chitchat.core.ui.LocalPinnedActions provides slot,
        androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides spec) {
        Column(Modifier.fillMaxSize().onSizeChanged { slot.availableHeight = it.height }) {
            Column(
                Modifier.weight(1f).fillMaxWidth().testTag("screen_viewport")
                    .onFocusedBoundsChanged { keep.focused = it; keep.recordContent() }
                    .onGloballyPositioned {
                        slot.frame = it
                        keep.frame = it
                        // The fallback, for a change the placement pass left (the content was re-measured): after the
                        // layout pass. A move here can be drawn one frame late (see ScreenKeepInView).
                        keep.onViewportLaidOut(scroll.value, scroll.maxValue, scroll::dispatchRawDelta, cancelBringIntoView)
                        keep.recordContent()
                    }
                    // B: the height step in the placement pass. Measuring the scroll node sets this pass's maxValue; the
                    // step's delta is applied before the node is placed, and the node reads the value in its own placement,
                    // so the content is placed at the new offset in this pass and the frame drawn has it.
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        layout(placeable.width, placeable.height) {
                            keep.onPlacement(placeable.height, placeable.width, scroll.value, scroll.maxValue,
                                scroll::dispatchRawDelta, cancelBringIntoView)
                            placeable.place(0, 0)
                        }
                    }
                    .verticalScroll(scroll)
                    .onGloballyPositioned { keep.content = it; keep.recordContent() }
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // The screen's spec is for this scroller only: its verticalScroll resolves the local at its own place,
                // above. Inside, the incoming spec is provided again (whatever an outer host set, not a library default),
                // so a text field's own horizontal text scroller and any dialog composed from the content never read it
                // (#351 fix B diag run 45979027651: the text scroller's x-coordinate requests took the vertical rule).
                Column(Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides fallbackSpec, content = content)
                }
            }
            // An action absent while the keyboard shows leaves in the same frame the keyboard's inset starts.
            val imeVisible = androidx.compose.foundation.layout.WindowInsets.isImeVisible
            // With animations off the inset jumps in one frame: imePadding reads it in layout, after this composition
            // ran, so the row also collapses in layout once the inset is above 0 (the same pass), never one frame late
            // (#351 fix B diag run 45974562935: a 27px viewport for one frame with the block still there).
            val imeInset = WindowInsets.ime
            slot.content?.takeUnless { slot.hideWhileImeVisible && imeVisible }?.let { pinned ->
                Box(Modifier.collapsedWhile { slot.hideWhileImeVisible && imeInset.getBottom(this) > 0 }.fillMaxWidth().background(MaterialTheme.colorScheme.background).drawBehind {
                    if (scroll.canScrollForward) drawLine(line, androidx.compose.ui.geometry.Offset(0f, 0.5f),
                        androidx.compose.ui.geometry.Offset(size.width, 0.5f), 1.dp.toPx())
                }.padding(16.dp).testTag("pinned_action"), contentAlignment = Alignment.Center) {
                    Box(Modifier.widthIn(max = 600.dp).fillMaxWidth()) { pinned() }
                }
            }
        }
    }
}

@Composable
private fun ServerEditor(state: SettingsUiState, model: SettingsViewModel, onSaved: () -> Unit, startEmpty: Boolean = false,
    onSubmitted: () -> Unit = {}, connecting: Boolean = false, failure: io.github.thiesi.chitchat.core.network.ApiFailure? = null,
    onRetry: () -> Unit = {}, linkUi: ServerLinkViewModel? = null) {
    var address by rememberSaveable { mutableStateOf(if (startEmpty) "" else state.settings.server?.value.orEmpty()) }
    var submitted by rememberSaveable { mutableStateOf(false) }
    // Server prefill P1 (PL rulings A, B, C, G): applied once per link arrival. Only ASCII hosts are ever shown or filled;
    // an invalid value is never shown, logged or kept (only that the link didn't carry a usable address).
    var linkFilled by rememberSaveable { mutableStateOf(false) }
    var linkInvalid by rememberSaveable { mutableStateOf(false) }
    var offerHost by rememberSaveable { mutableStateOf<String?>(null) }
    val prefill = linkUi?.editorPrefill?.collectAsStateWithLifecycle()?.value
    LaunchedEffect(prefill) {
        val link = prefill ?: return@LaunchedEffect
        if (linkUi.editorPrefill.value !== link) return@LaunchedEffect
        linkUi.editorPrefill.value = null
        val host = link.address?.displayHost()
        if (address.isBlank()) {
            if (host != null) { address = host; linkFilled = true; linkInvalid = false; offerHost = null; model.clearAddressError() }
            else { linkInvalid = true; linkFilled = false }
        } else if (host != null && (ServerAddress.parse(address) as? AddressResult.Valid)?.address != link.address) offerHost = host
    }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val busy = state.saving || connecting
    val host = (ServerAddress.parse(address) as? AddressResult.Valid)?.address?.value?.let { runCatching { java.net.URI(it).host }.getOrNull() }
        ?: address.trim()
    val submitAddress: () -> Unit = {
        submitted = true
        linkFilled = false; linkInvalid = false
        val parsed = ServerAddress.parse(address)
        // Continue after a failure on the same address is a fresh bootstrap of it, never a silent no-op.
        if (failure != null && parsed is AddressResult.Valid && parsed.address == state.settings.server) {
            focus.clearFocus(); keyboard?.hide(); onSubmitted(); onRetry()
        } else if (model.saveServer(address) is AddressResult.Valid) {
            focus.clearFocus()
            keyboard?.hide()
            onSubmitted()
        }
    }
    LaunchedEffect(state.settings.server, state.saving, submitted) {
        val expected = (ServerAddress.parse(address) as? AddressResult.Valid)?.address
        if (submitted && expected != null && !state.saving && !state.storageError && state.settings.server == expected) {
            submitted = false
            onSaved()
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text(stringResource(R.string.onboarding_where_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
        if (failure != null && !busy) io.github.thiesi.chitchat.core.ui.InlineError(stringResource(stepTwoNotice(failure), host))
        OutlinedTextField(
            value = address,
            onValueChange = { address = it; submitted = false; model.clearAddressError(); linkFilled = false; linkInvalid = false },
            modifier = Modifier.fillMaxWidth().testTag("onboarding_server_input"),
            label = { Text(stringResource(R.string.server_address)) },
            supportingText = {
                Text(stringResource(when (state.addressError) {
                    AddressError.INVALID -> R.string.invalid_server
                    AddressError.HTTPS -> R.string.https_required
                    AddressError.ORIGIN_ONLY -> R.string.server_origin_only
                    null -> R.string.server_hint
                }))
            },
            isError = state.addressError != null,
            singleLine = true,
            readOnly = busy,
            enabled = !state.saving,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onGo = { if (!busy) submitAddress() }),
         shape = MaterialTheme.shapes.medium)
        // The link's lines, plain text right after the field (PL): filled, invalid, or an offer beside typed text.
        if (linkFilled) Text(stringResource(R.string.prefill_filled), Modifier.testTag("prefill_filled"),
            color = io.github.thiesi.chitchat.core.theme.ChitChatTheme.colors.textMuted)
        if (linkInvalid) Text(stringResource(R.string.prefill_invalid), Modifier.testTag("prefill_invalid"),
            color = io.github.thiesi.chitchat.core.theme.ChitChatTheme.colors.textMuted)
        offerHost?.let { host ->
            LinkOfferLine(host, onUse = {
                address = host; offerHost = null; linkFilled = true; linkInvalid = false; submitted = false; model.clearAddressError()
            }, onDismiss = { offerHost = null })
        }
        PrimaryButton(
            onClick = submitAddress,
            enabled = !busy && address.isNotBlank(),
            modifier = Modifier.fillMaxWidth().testTag("onboarding_continue"),
        ) { Text(if (busy) stringResource(R.string.onboarding_looking_for, host) else stringResource(R.string.save_server)) }
    }
}

/** Server prefill P1, F (PL copy): signed in, a link for another server. One button; no request, no navigation. */
@Composable
private fun SignedInLinkDialog(linkHost: String, savedHost: String, onClose: () -> Unit) {
    androidx.compose.material3.AlertDialog(onDismissRequest = onClose,
        modifier = Modifier.testTag("prefill_signed_in"),
        title = { Text(stringResource(R.string.prefill_signed_in_title)) },
        text = { io.github.thiesi.chitchat.core.ui.DialogScrollBody { Text(stringResource(R.string.prefill_signed_in_body, linkHost, savedHost)) } },
        confirmButton = { LanternTextButton(onClick = onClose, modifier = Modifier.testTag("prefill_signed_in_ok")) {
            Text(stringResource(R.string.prefill_ok)) } })
}

@Composable
internal fun PrivacyCard() {
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, border = lanternSurfaceBorder()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.privacy_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.privacy_body))
        }
    }
}

@Composable
private fun SettingsScreen(state: SettingsUiState, model: SettingsViewModel, canChangeServer: Boolean, dateFormat: (@Composable () -> Unit)? = null) {
    var confirmForget by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(canChangeServer) { if (!canChangeServer) confirmForget = false }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.appearance), style = MaterialTheme.typography.titleLarge)
        ThemePreference.entries.forEach { choice ->
            val selected = state.settings.theme == choice
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                    selected = selected, enabled = !state.saving, role = Role.RadioButton,
                    onClick = { model.setTheme(choice) },
                ).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selected, onClick = null, enabled = !state.saving)
                Text(stringResource(when (choice) {
                    ThemePreference.SYSTEM -> R.string.theme_system
                    ThemePreference.LIGHT -> R.string.theme_light
                    ThemePreference.DARK -> R.string.theme_dark
                }), Modifier.padding(start = 16.dp))
            }
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("theme_pure_black").toggleable(
            value = state.settings.pureBlack, enabled = !state.saving, role = Role.Switch,
            onValueChange = model::setPureBlack,
        ).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.theme_pure_black))
                Text(stringResource(R.string.theme_pure_black_support), style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = state.settings.pureBlack, onCheckedChange = null, enabled = !state.saving)
        }
        dateFormat?.invoke()
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.push_title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.push_body))
        if (state.settings.server != null) {
            Text(stringResource(R.string.saved_server), style = MaterialTheme.typography.titleLarge)
            Text(state.settings.server.value)
            LanternOutlinedButton(onClick = { confirmForget = true }, enabled = !state.saving && canChangeServer) {
                Text(stringResource(R.string.forget_server))
            }
            if (!canChangeServer) Text(stringResource(R.string.sign_out_to_change_server))
        }
    }
    if (confirmForget && canChangeServer) ForgetServerDialog(onForget = { confirmForget = false; model.forgetServer() },
        onCancel = { confirmForget = false })
}
