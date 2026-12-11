package io.github.thiesi.chitchat.core.push

import android.content.Context
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.session.PushTeardown
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.RateBudget
import io.github.thiesi.chitchat.core.session.SessionRepository
import io.github.thiesi.chitchat.core.session.SessionState
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.connector.keys.KeyManager

/** The connector's IPC, behind an interface so JVM tests never reach a distributor. */
interface PushConnector {
    fun register(instance: String, vapidKey: String)
    /** Fire-and-forget: a broadcast to the distributor plus the connector's local bookkeeping. */
    fun unregister(instance: String)
    /** When the instance is unknown (unreadable record): drops every registration and the saved distributor. */
    fun unregisterAll()
}

class UnifiedPushConnector(private val context: Context, private val keys: KeyManager) : PushConnector {
    override fun register(instance: String, vapidKey: String) =
        UnifiedPush.register(context, instance, PUSH_DEVICE_LABEL, vapidKey, keys)
    override fun unregister(instance: String) = UnifiedPush.unregister(context, instance, keys)
    override fun unregisterAll() = UnifiedPush.removeDistributor(context, keys)
}

/** What this phone's push registration is doing. Copy never claims more than these facts. */
sealed interface PushPhoneStatus {
    data object Off : PushPhoneStatus
    /** Registered with the distributor; no address from it yet. */
    data object Waiting : PushPhoneStatus
    /**
     * #433: the distributor's address is sealed in this phone's record and waits for a ready session, which sends it
     * once. Only from that record state (an address held, unconfirmed, no recorded failure); the line stays while the
     * one request is in flight.
     */
    data object Finishing : PushPhoneStatus
    /** The server confirmed this phone's current endpoint. */
    data object On : PushPhoneStatus
    /** No confirmed current subscription (a dropped rotation, or a failure before a restart): Turn on again. */
    data object NeedsSetup : PushPhoneStatus
    data class Refused(val reason: PushSubscribeRefusal) : PushPhoneStatus
    /** The subscribe request may or may not have reached the server. */
    data object Unconfirmed : PushPhoneStatus
    data class DistributorFailed(val reason: DistributorFailure) : PushPhoneStatus

    /** Set up, or being set up: the same account's next sign-in sets it up again by itself (#437). */
    val comesBack: Boolean get() = this == On || this == Waiting || this == Finishing
}

enum class DistributorFailure { NETWORK, ACTION_REQUIRED, OTHER }

/**
 * Local push state: the sealed record and the connector registration. Every method is synchronous
 * and local, so session teardown can run it under the session lock without waiting on a network.
 */
class PushLocal(
    private val vault: PushVault,
    private val connector: PushConnector,
    private val resume: PushResumeStore = PushResumeStore.NONE,
    /** The delivery app in use, which a later sign-in would use again. */
    private val distributor: () -> String? = { null },
    private val cancelNotifications: () -> Unit,
) : PushTeardown {
    private val mutableStatus = MutableStateFlow<PushPhoneStatus>(PushPhoneStatus.Off)
    val status: StateFlow<PushPhoneStatus> = mutableStatus.asStateFlow()
    @Volatile private var loaded = false
    /** Event IDs already shown or dropped as duplicates; cleared with the record. */
    val recent = RecentPushEvents()

    @Synchronized fun record(): PushRecord? {
        val record = try { vault.read() } catch (_: IOException) { null }
        if (!loaded) {
            loaded = true
            mutableStatus.value = record?.status() ?: PushPhoneStatus.Off
        }
        return record
    }

    /** The login session last published by the session repository; null when none is signed in. */
    private var session: Triple<String, Long, Long>? = null

    /**
     * The current login session's record, or a fresh one. Null when [origin]/[userId] isn't the
     * published session. Any other session's record is retired first.
     */
    @Synchronized fun prepare(origin: String, userId: Long): PushRecord? {
        val (sessionOrigin, sessionUser, signedInAt) = session ?: return null
        if (sessionOrigin != origin || sessionUser != userId) return null
        val existing = record()
        if (existing?.ownedBy(origin, userId, signedInAt) == true) return existing
        if (existing != null) wipe(null, null) else clearQuietly() // Also drops an unreadable leftover file.
        resume.clear() // Set up now, whoever asked for it.
        session = Triple(origin, userId, signedInAt) // wipe() forgets the session; this one continues.
        return PushRecord.create(origin, userId, signedInAt).also { vault.save(it) }
    }

    override fun stopsForGood() = record()?.let { it.needsSetup || distributor() == null } ?: false

    /**
     * Under the session lock: a restored session keeps its record, any other session drops it. If it's the same account
     * without its sign-in, or with a new one, the choice to have notifications stays (#437); anyone else's doesn't.
     */
    @Synchronized override fun sessionChanged(origin: String, userId: Long?, signedInAt: Long?) {
        val next = if (userId != null && signedInAt != null) Triple(origin, userId, signedInAt) else null
        if (next != null && next == session) return
        val record = record()
        if (record != null && (next == null || !record.ownedBy(next.first, next.second, next.third))) {
            if (record.origin == origin && (next == null || record.userId == next.second)) remember(record)
            wipe(null, null)
        }
        if (next != null && resume.read()?.belongsTo(next.first, next.second) == false) resume.clear()
        session = next
    }

    /**
     * #433: addresses the distributor gave this process (stored or refused), counted where each arrives. A request's
     * answer carries the count at its send ([sending]); once a newer address has arrived, that answer never overrides it.
     * Memory only: a request in flight doesn't survive the process either.
     */
    private var arrivals = 0L

    /**
     * Saves the server's answer only into the record it was requested for. [sentAt] (#433) is the request's [sending]
     * count: after a newer address arrived, the answer keeps only the registration (the next request replaces it) and
     * leaves that address's state as it is, never On.
     */
    @Synchronized fun adopt(instance: String, registration: PushRegistration, sentAt: Long? = null): Boolean {
        val current = record()?.takeIf { it.instance == instance } ?: return false
        if (sentAt != null && sentAt != arrivals) {
            vault.save(current.copy(registration.id, registration.binding, confirmed = false))
            if (current.pendingEndpoint != null) mutableStatus.value = PushPhoneStatus.Finishing
            return true
        }
        vault.save(current.copy(registration.id, registration.binding, pendingEndpoint = null, confirmed = true, needsSetup = false))
        mutableStatus.value = PushPhoneStatus.On
        return true
    }

    /**
     * #433: a new address from the distributor, sealed in the record before anything is sent (the old subscription is no
     * longer confirmed current). It waits there for a ready session. False when it wasn't stored: a different instance,
     * or the sealed write failed, which reads Needs setup (pushes may have stopped until Turn on runs again).
     */
    @Synchronized fun endpointHeld(instance: String, endpoint: String): Boolean {
        val current = record()?.takeIf { it.instance == instance } ?: return false
        val next = current.copy(pendingEndpoint = endpoint, confirmed = false, needsSetup = false)
        if (!saveOrNeedsSetup(next)) return false
        arrivals++
        mutableStatus.value = next.status()
        return true
    }

    /** #433: a new address whose keys aren't this record's: refused where it arrives, never stored or sent. */
    @Synchronized fun endpointRefused(instance: String) {
        val current = record()?.takeIf { it.instance == instance } ?: return
        arrivals++
        vault.save(current.copy(pendingEndpoint = null, confirmed = false, needsSetup = true))
        mutableStatus.value = PushPhoneStatus.Refused(PushSubscribeRefusal.DESTINATION)
    }

    /**
     * #433: the held [endpoint] is about to be sent, the only point after which it may have reached the server. Clears it
     * only while it is still the held one (a newer address keeps its place) and marks the record so a restart before the
     * answer reads Needs setup and never sends it again. Returns the arrival count for the answer ([adopt], [endpointFailed]),
     * or null (nothing may be sent) when it was replaced or the write failed.
     */
    @Synchronized fun sending(instance: String, endpoint: String): Long? {
        val current = record()?.takeIf { it.instance == instance && it.pendingEndpoint == endpoint } ?: return null
        return if (saveOrNeedsSetup(current.copy(pendingEndpoint = null, confirmed = false, needsSetup = true))) arrivals else null
    }

    /**
     * The endpoint was refused, invalid or its outcome unknown. Never left showing On. [sentAt] (#433): the failed
     * request's [sending] count; after a newer address arrived, that address's state stays as it is.
     */
    @Synchronized fun endpointFailed(instance: String, status: PushPhoneStatus, sentAt: Long? = null) {
        val current = record()?.takeIf { it.instance == instance } ?: return
        if (sentAt != null && sentAt != arrivals) return
        vault.save(current.copy(pendingEndpoint = null, confirmed = false, needsSetup = true))
        mutableStatus.value = status
    }

    private fun saveOrNeedsSetup(record: PushRecord): Boolean = try { vault.save(record); true }
        catch (_: IOException) { mutableStatus.value = PushPhoneStatus.NeedsSetup; false }

    /** Turn on again: clears a recorded failure; the status follows what is confirmed. */
    @Synchronized fun restart(instance: String) {
        val current = record()?.takeIf { it.instance == instance } ?: return
        val next = current.copy(needsSetup = false)
        if (current.needsSetup) vault.save(next)
        mutableStatus.value = next.status()
    }

    /** Local-only forget of [instance] after the distributor dropped it. Returns what it was. */
    @Synchronized fun forget(instance: String, status: PushPhoneStatus): PushRecord? {
        val record = record()?.takeIf { it.instance == instance } ?: return null
        clearQuietly()
        mutableStatus.value = status
        return record
    }

    /** Signed out, turned off or closed: nothing of it stays, not even the choice. */
    @Synchronized override fun retire(origin: String?, userId: Long?): Long? {
        resume.clear()
        return wipe(origin, userId)
    }

    /** The sign-in ended by itself: the keys go as ever, the choice stays for this account's next sign-in. */
    @Synchronized override fun expired(origin: String, userId: Long?) {
        record()?.takeIf { userId != null && it.belongsTo(origin, userId) }?.let(::remember)
        wipe(origin, userId)
    }

    /** This account's note, while there's no record. */
    @Synchronized fun resumable(origin: String, userId: Long): PushResume? =
        resume.read()?.takeIf { it.belongsTo(origin, userId) && record() == null }

    @Synchronized fun forgetResume() = resume.clear()

    /** A registration that had already failed isn't worth repeating by itself. */
    private fun remember(record: PushRecord) {
        val app = if (record.needsSetup) null else try { distributor() } catch (_: Exception) { null }
        if (app != null) resume.save(PushResume(record.origin, record.userId, app))
    }

    private fun wipe(origin: String?, userId: Long?): Long? {
        val record = record()
        try { cancelNotifications() } catch (_: Exception) { /* Nothing shown, or the system refused; continue. */ }
        recent.clear()
        clearQuietly()
        try { if (record != null) connector.unregister(record.instance) else connector.unregisterAll() }
        catch (_: Exception) { /* The keys are gone, so anything still delivered can't be decrypted. */ }
        mutableStatus.value = PushPhoneStatus.Off
        session = null
        return record?.takeIf { origin != null && userId != null && it.belongsTo(origin, userId) }?.registrationId
    }

    /** Turn off on this phone: like [retire], but the signed-in session continues and may turn push on again. */
    @Synchronized fun turnOff(): PushRecord? {
        val record = record()
        val current = session
        retire(null, null)
        session = current
        return record
    }

    private fun clearQuietly() { try { vault.clear() } catch (_: IOException) { /* Key deletion is attempted first. */ } }
}

/** Turns push on for this phone and answers the distributor's callbacks. One operation at a time. */
class PushRegistrar(
    private val local: PushLocal,
    private val connector: PushConnector,
    private val sessions: SessionRepository,
    private val scope: CoroutineScope,
    private val io: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    private val distributors: PushDistributors? = null,
    /** Whether the phone still lets this app show notifications. */
    private val allowed: () -> Boolean = { false },
    private val poster: PushPoster = PushPoster { },
) : PushPhone {
    override val status: StateFlow<PushPhoneStatus> = local.status
    private val lock = Mutex()

    init {
        // A held endpoint goes out when its own account's session is signed in again.
        scope.launch {
            sessions.state.collect { state ->
                if (state.phase != SessionPhase.AUTHENTICATED || state.busy) return@collect
                val origin = state.server?.value ?: return@collect
                val userId = state.user?.takeIf { !it.guest }?.id ?: return@collect
                resume(state, origin, userId)
                val held = withContext(io) { local.record() }
                    ?.takeIf { it.pendingEndpoint != null && it.belongsTo(origin, userId) } ?: return@collect
                lock.withLock { sendHeld(held.instance) }
            }
        }
    }

    /**
     * #437: the same person is back after their sign-in ended by itself, or with a new one after a password change. Sets
     * notifications up as they were, once: the same delivery app, if it's still there and the phone and the server still
     * allow them. Otherwise they stay off, as the settings say. No step of it is repeated.
     */
    private suspend fun resume(state: SessionState, origin: String, userId: Long) {
        val apps = distributors ?: return
        if (state.webPush is WebPushDiscovery.Unknown) return
        val note = withContext(io) { local.resumable(origin, userId) } ?: return
        val possible = withContext(io) {
            state.webPush is WebPushDiscovery.Available && allowed() &&
                (apps.installed() + listOfNotNull(apps.google())).any { it.packageName == note.distributor }
        }
        if (!possible) { withContext(io) { local.forgetResume() }; return }
        // Used up before anything is tried, so a start that can't happen now isn't tried again at the next session change.
        withContext(io) { local.forgetResume(); apps.choose(note.distributor) }
        start(state)
    }

    /** Registers with the distributor the person already chose. False when this session can't turn push on. */
    override suspend fun start(expected: SessionState): Boolean = lock.withLock {
        val origin = expected.server?.value ?: return@withLock false
        val user = expected.user?.takeIf { !it.guest && expected.phase == SessionPhase.AUTHENTICATED } ?: return@withLock false
        val vapid = (expected.webPush as? WebPushDiscovery.Available)?.vapidKey ?: return@withLock false
        val current = sessions.state.value
        if (current.generation != expected.generation || current.user?.id != user.id) return@withLock false
        withContext(io) {
            val record = local.prepare(origin, user.id) ?: return@withContext false
            local.restart(record.instance)
            connector.register(record.instance, vapid)
            true
        }
    }

    /**
     * Turn off, asked for by the person: wipes this phone's keys and distributor registration at once,
     * then one revoke for the registration of the signed-in account that turned it on. Never retried.
     */
    override suspend fun turnOff(expected: SessionState): Boolean {
        val record = lock.withLock { withContext(io) { local.turnOff() } } ?: return true
        val id = record.registrationId ?: return true
        val current = sessions.state.value
        if (current.phase != SessionPhase.AUTHENTICATED || current.generation != expected.generation ||
            !record.belongsTo(current.server?.value.orEmpty(), current.user?.id ?: -1)) return false
        return try {
            val access = sessions.openAccess(current)
            sessions.authorized(access, RateBudget.PUSH_SUBSCRIPTION_MANAGEMENT) { revokePushDevice(id, access.csrf) }
            true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: ApiFailure) { false }
    }

    override suspend fun turnOffLocally() { lock.withLock { withContext(io) { local.turnOff() } } }

    /**
     * #433: runs on the receiver's executor inside its goAsync(), so the address is sealed in the record before this
     * returns and the broadcast finishes; it is sent afterwards, once its session is ready. An address whose keys aren't
     * this record's is refused there and then, never stored or sent.
     */
    fun onNewEndpoint(instance: String, endpoint: String, p256dh: String?, auth: String?) {
        val record = local.record()?.takeIf { it.instance == instance } ?: return
        val keys = if (p256dh == null || auth == null) null else validEndpointKeys(endpoint, p256dh, auth)
        if (keys == null || keys.p256dh != record.publicKey || keys.auth != record.auth) {
            local.endpointRefused(instance)
            return
        }
        if (!local.endpointHeld(instance, endpoint)) return
        scope.launch { lock.withLock { sendHeld(instance) } }
    }

    /** Sends [instance]'s held address once, when its own account's session is ready; otherwise it stays held. */
    private suspend fun sendHeld(instance: String) {
        val record = withContext(io) { local.record() }?.takeIf { it.instance == instance } ?: return
        val endpoint = record.pendingEndpoint ?: return
        val state = sessions.state.value
        // Only the account that turned push on may register it. A cold process (a distributor callback
        // with no signed-in session yet) keeps the endpoint sealed until that session is back.
        if (state.phase != SessionPhase.AUTHENTICATED || !record.belongsTo(state.server?.value.orEmpty(), state.user?.id ?: -1)) return
        val keys = validEndpointKeys(endpoint, record.publicKey, record.auth) ?: run {
            withContext(io) { local.endpointFailed(instance, PushPhoneStatus.Refused(PushSubscribeRefusal.DESTINATION)) }
            return
        }
        val body = pushSubscribeBody(keys, record.registrationId)
        var sentAt: Long? = null
        try {
            val access = sessions.openAccess(state)
            val registration = sessions.authorized(access) {
                // #433: the only point after which it may have been sent. Every refusal before it (busy, a flag, a 429
                // wait, a needed refresh) leaves it held and unchanged for the next ready session. From here it is sent
                // once: a refusal or unknown outcome drops it, never replayed, and a restart in flight reads Needs setup.
                sentAt = withContext(io) { local.sending(instance, endpoint) } ?: return@authorized null
                subscribePush(body, access.csrf)
            } ?: return
            withContext(io) { local.adopt(instance, registration, sentAt) }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: ApiFailure) {
            val at = sentAt ?: return // Refused here before any request: still held, nothing changed.
            val status = failure.subscribeRefusal()?.let { PushPhoneStatus.Refused(it) } ?: PushPhoneStatus.Unconfirmed
            withContext(io) { local.endpointFailed(instance, status, at) }
        }
    }

    fun onUnregistered(instance: String) {
        scope.launch {
            val forgotten = lock.withLock { withContext(io) { local.forget(instance, PushPhoneStatus.Off) } } ?: return@launch
            val id = forgotten.registrationId ?: return@launch
            val state = sessions.state.value
            if (state.phase != SessionPhase.AUTHENTICATED || !forgotten.belongsTo(state.server?.value.orEmpty(), state.user?.id ?: -1)) return@launch
            try {
                val access = sessions.openAccess(state)
                sessions.authorized(access, RateBudget.PUSH_SUBSCRIPTION_MANAGEMENT) { revokePushDevice(id, access.csrf) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: ApiFailure) { /* The device list still shows it; the person can remove it there. */ }
        }
    }

    fun onRegistrationFailed(instance: String, reason: FailedReason) {
        val failure = when (reason) {
            FailedReason.NETWORK -> DistributorFailure.NETWORK
            FailedReason.ACTION_REQUIRED -> DistributorFailure.ACTION_REQUIRED
            else -> DistributorFailure.OTHER
        }
        scope.launch { lock.withLock { withContext(io) { local.forget(instance, PushPhoneStatus.DistributorFailed(failure)) } } }
    }

    /**
     * On the receiver's own thread. The sealed record is the only local proof needed: it exists only while
     * its login session hasn't ended here, and only its keys open the payload. Nothing is published to the
     * session, bootstrapped or fetched; every drop is silent.
     */
    fun onMessage(instance: String, content: ByteArray, decrypted: Boolean) {
        if (!decrypted) return // Plain text means our keys didn't open it: never trust or show it.
        val alert = pushAlert(local.record(), instance, PushPayload.parse(content)) ?: return
        // A repeat of a known event never stacks or comes back after the person dismissed it.
        if (alert.tag != null && !local.recent.firstTime(alert.tag)) return
        poster.post(alert)
    }
}
