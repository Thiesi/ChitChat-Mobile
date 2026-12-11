package io.github.thiesi.chitchat.core.push

import io.github.thiesi.chitchat.core.network.SessionHttp
import io.github.thiesi.chitchat.core.network.apiJson
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.SavedSession
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionRepository
import io.github.thiesi.chitchat.core.session.SessionVault
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class PushRegistrarTest {
    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient
    private lateinit var sessions: SessionRepository
    private val apis = mutableListOf<SessionHttp>()
    private val vault = MemoryPushVault()
    private val connector = RecordingConnector()
    private val local = PushLocal(vault, connector) {}
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)
    private val user = """{"id":7,"username":"Alice","roles":["member"],"session_version":2,"guest":false}"""
    private val vapid = PushRecord.create("https://vapid.example", 1, 0).publicKey

    @Before fun setUp() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory()); start() }
        client = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
        sessions = repository()
    }
    private val savedSessions = MemorySessionVault()
    private fun repository() = SessionRepository(savedSessions, push = local) { SessionHttp(it, client).also(apis::add) }
    @After fun tearDown() { apis.forEach(SessionHttp::close); server.close() }

    private fun origin() = address().value
    private fun address() = (ServerAddress.parse(server.url("/").toString()) as AddressResult.Valid).address
    private fun json(body: String, status: Int = 200) = MockResponse.Builder().code(status).body(body)
        .addHeader("Content-Type", "application/json").addHeader("Set-Cookie", "SITE=x; Secure; HttpOnly; Path=/").build()
    private fun bootstrap(person: String, extra: String = "") =
        """{"csrf_token":"$b","user":$person,"application":{"version":"3.10.0"},"capabilities":{"schema_version":1},"registration_enabled":true,"sign_in_providers":[],"lockdown":{"enabled":false}$extra}"""

    private suspend fun login() {
        server.enqueue(json(bootstrap("null").replace(b, a)))
        sessions.connect(address())
        server.enqueue(json("""{"csrf_token":"$b","user":$user,"mfa_required":false}"""))
        sessions.signIn("Alice", "fixture-password")
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        repeat(2) { server.takeRequest(5, TimeUnit.SECONDS) }
    }

    private val posted = java.util.concurrent.CopyOnWriteArrayList<PushAlert>()
    private fun TestScope.registrar(): PushRegistrar = PushRegistrar(local, connector, sessions, backgroundScope, Dispatchers.IO) { posted += it }

    /** Waits in real time off the test thread, so the registrar's continuations can still run. */
    private suspend fun awaitReal(condition: () -> Boolean) = kotlinx.coroutines.withContext(Dispatchers.Default) {
        kotlinx.coroutines.withTimeout(5_000) { while (!condition()) kotlinx.coroutines.delay(10) }
    }

    private class Apps(var here: List<String>, var playServices: Boolean = false) : PushDistributors {
        val chosen = java.util.concurrent.CopyOnWriteArrayList<String>()
        override fun installed() = here.map { PushDistributor(it, it) }
        override fun google() = if (playServices) PushDistributor("app.itself", "Google") else null
        override fun current(): String? = null
        @Volatile var whenChosen: () -> Unit = {}
        override fun choose(packageName: String) { whenChosen(); chosen += packageName }
    }
    private class Note(@Volatile var note: PushResume?) : PushResumeStore {
        override fun read() = note
        override fun save(note: PushResume) { this.note = note }
        override fun clear() { note = null }
    }
    private fun offered(person: String) = bootstrap(person, ""","web_push":{"enabled":true,"vapid_public_key":"$vapid"}""")

    /** Signs in to a server that offers push, with a note left by an earlier sign-in. */
    private suspend fun TestScope.returning(note: Note, apps: Apps, allowed: Boolean = true) {
        val local = PushLocal(vault, connector, note) {}
        sessions = SessionRepository(savedSessions, push = local) { SessionHttp(it, client).also(apis::add) }
        login()
        PushRegistrar(local, connector, sessions, backgroundScope, Dispatchers.IO, apps, { allowed }) {}
        server.enqueue(json(offered(user))); sessions.refresh()
    }

    /** #437 */
    @Test fun theSamePersonsNextSignInSetsNotificationsUpAgainOnce() = runTest {
        val note = Note(PushResume(origin(), 7, "org.delivery")); val apps = Apps(listOf("org.other", "org.delivery"))
        var noteLeft: Boolean? = null; apps.whenChosen = { noteLeft = note.note != null }
        returning(note, apps)
        awaitReal { connector.registered.isNotEmpty() }
        assertEquals(listOf("org.delivery"), apps.chosen)
        assertEquals(listOf(vault.record!!.instance to vapid), connector.registered)
        assertNull(note.note); assertEquals("Used up before the first step, so no failure repeats it", false, noteLeft)
        server.enqueue(json(offered(user))); sessions.refresh()
        kotlinx.coroutines.withContext(Dispatchers.Default) { kotlinx.coroutines.delay(300) }
        assertEquals("Once", 1, connector.registered.size)
    }

    /** The choice was one delivery app, with the phone's permission. Nothing else stands in for it. */
    @Test fun notificationsStayOffWhenTheyCantBeAsTheyWere() = runTest {
        for ((app, apps, allowed) in listOf(Triple("org.gone", Apps(listOf("org.other"), playServices = true), true),
            Triple("org.delivery", Apps(listOf("org.delivery")), false))) {
            val note = Note(PushResume(origin(), 7, app))
            returning(note, apps, allowed)
            awaitReal { note.note == null }
            assertTrue(connector.registered.isEmpty()); assertTrue(apps.chosen.isEmpty()); assertNull(vault.record)
            server.enqueue(json("""{"status":"logged_out"}""")); sessions.signOut()
            generateSequence { server.takeRequest(200, TimeUnit.MILLISECONDS) }.toList()
        }
    }

    private fun subscribed(id: Long) = json("""{"subscribed":true,"id":$id,"binding":"bind-$id"}""")

    @Test fun newEndpointSubscribesAndAdoptsTheServersRegistration() = runTest {
        login()
        val registrar = registrar()
        val record = local.prepare(origin(), 7)!!
        server.enqueue(subscribed(12))
        registrar.onNewEndpoint(record.instance, "https://push.example/endpoint", record.publicKey, record.auth)
        registrar.status.first { it == PushPhoneStatus.On }
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/v1/push/subscribe.php", request.url.encodedPath)
        assertEquals(b, request.headers["X-CSRF-Token"])
        val body = apiJson.parseToJsonElement(request.body!!.utf8()).jsonObject
        assertEquals("https://push.example/endpoint", body.getValue("endpoint").jsonPrimitive.content)
        assertEquals(record.publicKey, body.getValue("p256dh").jsonPrimitive.content)
        assertEquals(record.auth, body.getValue("auth").jsonPrimitive.content)
        assertEquals(PUSH_DEVICE_LABEL, body.getValue("device_label").jsonPrimitive.content)
        assertFalse("replaces_id" in body)
        assertEquals(12L, vault.record!!.registrationId)
        assertEquals("bind-12", vault.record!!.binding)
    }

    @Test fun aChangedEndpointReplacesThePreviousRegistration() = runTest {
        login()
        val registrar = registrar()
        val record = local.prepare(origin(), 7)!!
        local.adopt(record.instance, PushRegistration(12, null))
        server.enqueue(subscribed(13))
        registrar.onNewEndpoint(record.instance, "https://push.example/moved", record.publicKey, record.auth)
        awaitReal { vault.record?.registrationId == 13L }
        val body = apiJson.parseToJsonElement(server.takeRequest(5, TimeUnit.SECONDS)!!.body!!.utf8()).jsonObject
        assertEquals("12", body.getValue("replaces_id").jsonPrimitive.content)
    }

    @Test fun aNamedRefusalIsShownAndNothingIsAdopted() = runTest {
        login()
        val registrar = registrar()
        val record = local.prepare(origin(), 7)!!
        server.enqueue(json("""{"error":{"code":"push_subscription_limit","message":"fixture"}}""", 409))
        registrar.onNewEndpoint(record.instance, "https://push.example/endpoint", record.publicKey, record.auth)
        assertEquals(PushPhoneStatus.Refused(PushSubscribeRefusal.LIMIT),
            registrar.status.first { it is PushPhoneStatus.Refused })
        assertNull(vault.record!!.registrationId)
    }

    @Test fun staleInstancesAndForeignKeysNeverReachTheServer() = runTest {
        login()
        val registrar = registrar()
        val record = local.prepare(origin(), 7)!!
        val other = PushRecord.create(origin(), 7, 0)
        // #433: none of these is stored or sent (refused where it arrives), so the first request is the last call's.
        registrar.onNewEndpoint("stale-instance", "https://push.example/stale", record.publicKey, record.auth)
        registrar.onNewEndpoint(record.instance, "https://push.example/endpoint", other.publicKey, record.auth)
        registrar.onNewEndpoint(record.instance, "http://push.example/plain", record.publicKey, record.auth)
        assertEquals(PushPhoneStatus.Refused(PushSubscribeRefusal.DESTINATION),
            registrar.status.first { it is PushPhoneStatus.Refused })
        server.enqueue(subscribed(14))
        registrar.onNewEndpoint(record.instance, "https://push.example/endpoint", record.publicKey, record.auth)
        registrar.status.first { it == PushPhoneStatus.On }
        val body = apiJson.parseToJsonElement(server.takeRequest(5, TimeUnit.SECONDS)!!.body!!.utf8()).jsonObject
        assertEquals("https://push.example/endpoint", body.getValue("endpoint").jsonPrimitive.content)
        assertEquals(1, server.requestCount - 2)
    }

    @Test fun anotherAccountsRecordIsWipedWhenThisAccountSignsIn() = runTest {
        val foreign = PushRecord.create("https://elsewhere.example", 8, 0)
        vault.record = foreign
        registrar()
        login()
        awaitReal { vault.record == null }
        assertEquals(listOf(foreign.instance), connector.unregistered)
    }

    @Test fun startNeedsTheServersPushKeyAndRegistersWithIt() = runTest {
        login()
        val registrar = registrar()
        assertFalse("Discovery is unknown until bootstrap reports it", registrar.start(sessions.state.value))
        server.enqueue(json(bootstrap(user, ""","web_push":{"enabled":true,"vapid_public_key":"$vapid"}""")))
        sessions.refresh()
        assertTrue(sessions.state.value.webPush is WebPushDiscovery.Available)
        assertTrue(registrar.start(sessions.state.value))
        val record = vault.record!!
        assertTrue(record.belongsTo(origin(), 7))
        assertEquals(listOf(record.instance to vapid), connector.registered)
        assertEquals(PushPhoneStatus.Waiting, registrar.status.value)
        assertTrue("A second start keeps the same keys", registrar.start(sessions.state.value))
        assertEquals(record.instance, vault.record!!.instance)
    }

    @Test fun aRestoredSessionKeepsTheRecordAndAReplacedOneDropsIt() = runTest {
        login()
        val record = local.prepare(origin(), 7)!!
        // Process restart: the same saved login session is restored and revalidated.
        sessions = repository()
        server.enqueue(json(bootstrap(user)))
        sessions.connect(address())
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertEquals(record.instance, vault.record!!.instance)
        assertTrue(connector.unregistered.isEmpty())
        // The saved session is gone (expired or unusable) and the server answers anonymously.
        savedSessions.saved = null
        sessions = repository()
        server.enqueue(json(bootstrap("null")))
        sessions.connect(address())
        assertNull(vault.record)
        assertEquals(listOf(record.instance), connector.unregistered)
    }

    @Test fun aSignInWithANewLoginSessionDropsTheOldRecord() = runTest {
        login()
        val record = local.prepare(origin(), 7)!!
        // A fresh sign-in on top of an existing runtime (no sign-out in between) is a new login session.
        sessions = repository()
        savedSessions.saved = null
        login()
        assertNull(vault.record)
        assertEquals(listOf(record.instance), connector.unregistered)
    }

    @Test fun anEndpointArrivingInAColdProcessIsHeldUntilItsSessionIsBack() = runTest {
        login()
        val record = local.prepare(origin(), 7)!!
        sessions = repository() // Cold process: nothing has connected yet.
        val registrar = registrar()
        registrar.onNewEndpoint(record.instance, "https://push.example/rotated", record.publicKey, record.auth)
        awaitReal { vault.record?.pendingEndpoint == "https://push.example/rotated" }
        assertEquals(2, server.requestCount)
        server.enqueue(json(bootstrap(user)))
        server.enqueue(subscribed(21))
        sessions.connect(address())
        awaitReal { vault.record?.registrationId == 21L }
        server.takeRequest(5, TimeUnit.SECONDS) // bootstrap
        val body = apiJson.parseToJsonElement(server.takeRequest(5, TimeUnit.SECONDS)!!.body!!.utf8()).jsonObject
        assertEquals("https://push.example/rotated", body.getValue("endpoint").jsonPrimitive.content)
        assertNull(vault.record!!.pendingEndpoint)
    }

    @Test fun afterADeletionAndARestoreNothingReadsOn() = runTest {
        // TL (C3): the server deletes this account's subscriptions when the deletion is requested, so after a restore
        // nothing is subscribed, on the server or this phone. Push reads Off until the person turns it on again.
        login()
        val registrar = registrar()
        val record = local.prepare(origin(), 7)!!
        server.enqueue(subscribed(12))
        registrar.onNewEndpoint(record.instance, "https://push.example/endpoint", record.publicKey, record.auth)
        registrar.status.first { it == PushPhoneStatus.On }
        server.takeRequest(5, TimeUnit.SECONDS)
        server.enqueue(json("""{"closure":{"state":"closure_pending","requested_at":"2026-11-18T10:00:00+00:00","finalizes_at":"2026-12-02T10:00:00+00:00","cooling_off_days":14,"session_version":3}}"""))
        assertTrue(io.github.thiesi.chitchat.core.account.SessionAccountRepository(sessions).open().closeAccount()
            is io.github.thiesi.chitchat.core.account.ClosureResult.Closed)
        server.takeRequest(5, TimeUnit.SECONDS)
        assertNull("The local record is destroyed", vault.record)
        assertEquals(listOf(record.instance), connector.unregistered)
        assertEquals(PushPhoneStatus.Off, registrar.status.value)
        // Restore (Restore a closed account): a fresh authenticated session for the same account.
        server.enqueue(json(bootstrap("null").replace(b, a)))
        sessions.connect(address()); server.takeRequest(5, TimeUnit.SECONDS)
        server.enqueue(json("""{"csrf_token":"$b","user":$user,"mfa_required":false,"restored":true}"""))
        sessions.signIn("Alice", "fixture-password", restore = true); server.takeRequest(5, TimeUnit.SECONDS)
        assertEquals(SessionPhase.AUTHENTICATED, sessions.state.value.phase)
        assertNull(vault.record)
        assertNotEquals("Never On after a restore", PushPhoneStatus.On, registrar.status.value)
    }

    @Test fun aDroppedHeldRotationNeverStaysOn() = runTest {
        for ((reply, expected) in listOf(
            json("""{"error":{"code":"push_subscription_limit","message":"fixture"}}""", 409) to
                PushPhoneStatus.Refused(PushSubscribeRefusal.LIMIT),
            json("""{"error":{"code":"server_error","message":"fixture"}}""", 500) to PushPhoneStatus.Unconfirmed)) {
            vault.record = null
            savedSessions.saved = null
            sessions = repository()
            login()
            val record = local.prepare(origin(), 7)!!
            local.adopt(record.instance, PushRegistration(12, null))
            assertEquals(PushPhoneStatus.On, local.status.value)
            sessions = repository() // Cold process: the rotation arrives before any session connects.
            val registrar = registrar()
            registrar.onNewEndpoint(record.instance, "https://push.example/rotated", record.publicKey, record.auth)
            awaitReal { vault.record?.pendingEndpoint != null }
            assertEquals("A held rotation is not a confirmed subscription", PushPhoneStatus.Finishing, local.status.value)
            server.enqueue(json(bootstrap(user)))
            server.enqueue(reply)
            sessions.connect(address())
            awaitReal { local.status.value != PushPhoneStatus.Finishing }
            assertEquals(expected, local.status.value)
            assertNull("Dropped, never replayed", vault.record!!.pendingEndpoint)
            assertEquals(PushPhoneStatus.NeedsSetup, PushLocal(vault, connector) {}.also { it.record() }.status.value)
            repeat(server.requestCount) { server.takeRequest(100, TimeUnit.MILLISECONDS) }
        }
    }

    /** Every status the registrar shows, in order (a StateFlow can skip one, never invent one). */
    private fun TestScope.shown(registrar: PushRegistrar) = java.util.concurrent.CopyOnWriteArrayList<PushPhoneStatus>().also {
        list -> backgroundScope.launch { registrar.status.collect { list += it } }
    }
    private fun subscribes() = (0 until server.requestCount).mapNotNull { server.takeRequest(100, TimeUnit.MILLISECONDS) }
        .filter { it.url.encodedPath == "/api/v1/push/subscribe.php" }

    /** #433, the issue's test: a busy session keeps the address held (no request, never Unconfirmed); then one subscribe. */
    @Test fun anAddressArrivingWhileTheSessionIsBusyIsSentOnceWhenItIsReady() = runTest {
        login()
        val registrar = registrar()
        val record = local.prepare(origin(), 7)!!
        val shown = shown(registrar)
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
            .body(bootstrap(user)).bodyDelay(800, TimeUnit.MILLISECONDS).build())
        val running = async { sessions.refresh() }
        assertEquals("/api/v1/session.php", kotlinx.coroutines.withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS)!! }.url.encodedPath)
        assertTrue(sessions.state.value.busy)
        server.enqueue(subscribed(12))
        registrar.onNewEndpoint(record.instance, "https://push.example/endpoint", record.publicKey, record.auth)
        // Sealed before onNewEndpoint returned: nothing has run on the registrar's scope yet (TL condition 3).
        assertEquals("https://push.example/endpoint", vault.record!!.pendingEndpoint)
        assertEquals(PushPhoneStatus.Finishing, registrar.status.value)
        kotlinx.coroutines.withContext(Dispatchers.Default) { kotlinx.coroutines.delay(300) } // The send attempt runs, refused locally.
        assertTrue(sessions.state.value.busy)
        assertEquals("No request while busy", 3, server.requestCount)
        assertEquals("https://push.example/endpoint", vault.record!!.pendingEndpoint)
        running.await()
        registrar.status.first { it == PushPhoneStatus.On }
        val sent = subscribes()
        assertEquals(1, sent.size)
        assertEquals("https://push.example/endpoint",
            apiJson.parseToJsonElement(sent.single().body!!.utf8()).jsonObject.getValue("endpoint").jsonPrimitive.content)
        assertNull(vault.record!!.pendingEndpoint)
        assertTrue(vault.record!!.confirmed)
        assertTrue("Never Unconfirmed or Needs setup: nothing was sent", shown.none {
            it == PushPhoneStatus.Unconfirmed || it == PushPhoneStatus.NeedsSetup })
    }

    /**
     * #433: a session-wide 429 wait and a needed refresh both refuse before any request, so the address stays held; the
     * next ready session (here the ordinary refresh) sends it once. The first address was sent, so its outcome stands.
     */
    @Test fun aWaitOrANeededRefreshKeepsTheAddressHeldUntilTheNextReadySession() = runTest {
        for (refusal in listOf(
            MockResponse.Builder().code(429).body("""{"error":{"code":"rate_limited","message":"fixture"}}""")
                .addHeader("Content-Type", "application/json").addHeader("Retry-After", "1").build(),
            json("""{"error":{"code":"csrf_failed","message":"fixture"}}""", 403))) {
            vault.record = null
            savedSessions.saved = null
            sessions = repository()
            login()
            val registrar = registrar()
            val record = local.prepare(origin(), 7)!!
            server.enqueue(refusal)
            registrar.onNewEndpoint(record.instance, "https://push.example/a", record.publicKey, record.auth)
            awaitReal { local.status.value is PushPhoneStatus.Refused } // Sent and refused (RATE_LIMITED, OTHER).
            assertNull("A was sent: dropped, never replayed", vault.record!!.pendingEndpoint)
            val wait = sessions.state.value.retryAtMillis > System.currentTimeMillis()
            assertTrue(wait || sessions.state.value.refreshRequired)
            val before = server.requestCount
            registrar.onNewEndpoint(record.instance, "https://push.example/b", record.publicKey, record.auth)
            kotlinx.coroutines.withContext(Dispatchers.Default) { kotlinx.coroutines.delay(300) }
            assertEquals("Refused locally: no request", before, server.requestCount)
            assertEquals("https://push.example/b", vault.record!!.pendingEndpoint)
            assertEquals(PushPhoneStatus.Finishing, local.status.value)
            if (wait) kotlinx.coroutines.withContext(Dispatchers.Default) { kotlinx.coroutines.delay(1_100) } // No timer sends it.
            assertEquals(before, server.requestCount)
            server.enqueue(json(bootstrap(user)))
            server.enqueue(subscribed(13))
            sessions.refresh()
            awaitReal { local.status.value == PushPhoneStatus.On }
            val sent = subscribes().map {
                apiJson.parseToJsonElement(it.body!!.utf8()).jsonObject.getValue("endpoint").jsonPrimitive.content }
            assertEquals(listOf("https://push.example/a", "https://push.example/b"), sent)
            assertNull(vault.record!!.pendingEndpoint)
        }
    }

    /** #433 (TL condition 2): B arrives while A's request is in flight; A's answer never reads On while B is held. */
    @Test fun aNewerAddressDuringASendIsSentNextAndAIsNeverOnWhileItIsHeld() = runTest {
        login()
        val registrar = registrar()
        val record = local.prepare(origin(), 7)!!
        val seen = java.util.concurrent.CopyOnWriteArrayList<Pair<PushPhoneStatus, String?>>()
        backgroundScope.launch { registrar.status.collect { seen += it to vault.record?.pendingEndpoint } }
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
            .body("""{"subscribed":true,"id":12,"binding":"bind-12"}""").bodyDelay(600, TimeUnit.MILLISECONDS).build())
        server.enqueue(subscribed(13))
        registrar.onNewEndpoint(record.instance, "https://push.example/a", record.publicKey, record.auth)
        val first = kotlinx.coroutines.withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS)!! }
        registrar.onNewEndpoint(record.instance, "https://push.example/b", record.publicKey, record.auth)
        assertEquals("https://push.example/b", vault.record!!.pendingEndpoint)
        awaitReal { vault.record?.registrationId == 13L }
        // B's own send clears it right after A's answer releases the lock, so the vault's write sequence is checked.
        val adoptedA = vault.saves.first { it.registrationId == 12L }
        assertEquals("After A's answer B is still the held address", "https://push.example/b", adoptedA.pendingEndpoint)
        assertFalse(adoptedA.confirmed)
        assertTrue("Never confirmed while an address is held", vault.saves.none { it.confirmed && it.pendingEndpoint != null })
        assertEquals(PushPhoneStatus.On, registrar.status.first { it == PushPhoneStatus.On })
        val second = kotlinx.coroutines.withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS)!! }
        fun endpoint(r: mockwebserver3.RecordedRequest) =
            apiJson.parseToJsonElement(r.body!!.utf8()).jsonObject.getValue("endpoint").jsonPrimitive.content
        assertEquals("https://push.example/a", endpoint(first))
        assertEquals("https://push.example/b", endpoint(second))
        assertEquals("12", apiJson.parseToJsonElement(second.body!!.utf8()).jsonObject.getValue("replaces_id").jsonPrimitive.content)
        assertEquals("One request per address", 4, server.requestCount)
        assertTrue("Never On while B is held", seen.none { (status, held) -> status == PushPhoneStatus.On && held != null })
        assertTrue(vault.record!!.confirmed)
    }

    @Test fun distributorUnregisterCleansUpLocallyAndRevokesOnce() = runTest {
        login()
        val registrar = registrar()
        val record = local.prepare(origin(), 7)!!
        local.adopt(record.instance, PushRegistration(12, null))
        server.enqueue(json("""{"devices":[]}"""))
        registrar.onUnregistered(record.instance)
        awaitReal { server.requestCount == 3 }
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/v1/push/revoke-device.php", request.url.encodedPath)
        assertEquals("""{"id":12}""", request.body!!.utf8())
        assertNull(vault.record)
        assertEquals(PushPhoneStatus.Off, registrar.status.value)
        assertTrue("No unregister echo back to the distributor", connector.unregistered.isEmpty())
        registrar.onUnregistered(record.instance) // A repeated callback finds nothing and sends nothing.
        kotlinx.coroutines.withContext(Dispatchers.Default) { kotlinx.coroutines.delay(300) }
        assertEquals(3, server.requestCount)
    }

    @Test fun turnOffWipesKeysUnregistersRevokesOnceAndTheSessionCanTurnOnAgain() = runTest {
        login()
        val registrar = registrar()
        val record = local.prepare(origin(), 7)!!
        local.adopt(record.instance, PushRegistration(12, null))
        server.enqueue(json("""{"devices":[]}"""))
        assertTrue(registrar.turnOff(sessions.state.value))
        assertNull(vault.record)
        assertEquals(listOf(record.instance), connector.unregistered)
        assertEquals(PushPhoneStatus.Off, registrar.status.value)
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/v1/push/revoke-device.php", request.url.encodedPath)
        assertEquals("""{"id":12}""", request.body!!.utf8())
        assertEquals(3, server.requestCount)
        val again = local.prepare(origin(), 7)
        assertNotNull("The signed-in session continues after Turn off", again)
        assertNotEquals("Turning on again uses fresh keys", record.instance, again!!.instance)
    }

    @Test fun turnOffIsLocalFirstAndReportsAnUnconfirmedServerRemoval() = runTest {
        login()
        val registrar = registrar()
        assertTrue("Nothing to remove anywhere", registrar.turnOff(sessions.state.value))
        assertEquals(2, server.requestCount)
        val record = local.prepare(origin(), 7)!!
        local.adopt(record.instance, PushRegistration(12, null))
        server.enqueue(json("""{"error":{"code":"internal_error"}}""", 500))
        assertFalse(registrar.turnOff(sessions.state.value))
        assertNull("The keys are gone even though the server didn't confirm", vault.record)
        assertEquals(3, server.requestCount)
        val unsent = local.prepare(origin(), 7)!!
        assertTrue(registrar.turnOff(sessions.state.value)) // Never registered with the server: no request.
        assertEquals(3, server.requestCount)
        assertEquals(listOf(record.instance, unsent.instance), connector.unregistered)
    }

    private fun push(binding: String?, event: String = "evt-1") = ("""{"title":"Rowan mentioned you","body":"Fixture",""" +
        """"kind":"mentioned","event_id":"$event"""" + (binding?.let { ""","binding":"$it"""" } ?: "") + "}").encodeToByteArray()

    @Test fun aColdProcessPushPostsFromTheSealedRecordAloneWithoutTouchingTheSession() = runTest {
        val registrar = registrar()
        val bound = "c3".repeat(32)
        vault.record = PushRecord.create("https://chat.example.org", 7, 100).copy(registrationId = 12, binding = bound, confirmed = true)
        val before = sessions.state.value
        registrar.onMessage(vault.record!!.instance, push(bound), decrypted = true)
        assertEquals(1, posted.size)
        assertEquals(PushKind.MENTION, posted.single().kind)
        assertSame("Receipt publishes nothing", before, sessions.state.value)
        assertEquals("No network work on receipt", 0, server.requestCount)
    }

    @Test fun onlyDecryptedBoundFirstDeliveriesPostAndSignOutForgetsSeenEvents() = runTest {
        login()
        val registrar = registrar()
        val bound = "d4".repeat(32)
        val record = local.prepare(origin(), 7)!!
        local.adopt(record.instance, PushRegistration(12, bound))
        registrar.onMessage(record.instance, push(bound), decrypted = false)
        registrar.onMessage(record.instance, push(null), decrypted = true)
        registrar.onMessage(record.instance, push("e5".repeat(32)), decrypted = true)
        registrar.onMessage("another-instance", push(bound), decrypted = true)
        registrar.onMessage(record.instance, "{".encodeToByteArray(), decrypted = true)
        assertTrue(posted.isEmpty())
        registrar.onMessage(record.instance, push(bound), decrypted = true)
        registrar.onMessage(record.instance, push(bound), decrypted = true) // An at-least-once repeat.
        assertEquals(1, posted.size)
        assertTrue(local.recent.firstTime("probe"))
        local.retire(origin(), 7)
        registrar.onMessage(record.instance, push(bound, "evt-2"), decrypted = true)
        assertEquals("No record after sign-out: nothing posts", 1, posted.size)
        assertTrue("Seen events are cleared with the record", local.recent.firstTime("probe"))
    }

    @Test fun distributorRegistrationFailureIsShownHonestlyAndDropsTheRecord() = runTest {
        login()
        val registrar = registrar()
        val record = local.prepare(origin(), 7)!!
        registrar.onRegistrationFailed("another-instance", org.unifiedpush.android.connector.FailedReason.NETWORK)
        registrar.onRegistrationFailed(record.instance, org.unifiedpush.android.connector.FailedReason.ACTION_REQUIRED)
        assertEquals(PushPhoneStatus.DistributorFailed(DistributorFailure.ACTION_REQUIRED),
            registrar.status.first { it is PushPhoneStatus.DistributorFailed })
        assertNull(vault.record)
        assertEquals(2, server.requestCount)
    }

    @Test fun noKeyMaterialEverReachesTheConnectorStore() = runTest {
        login()
        server.enqueue(json(bootstrap(user, ""","web_push":{"enabled":true,"vapid_public_key":"$vapid"}""")))
        sessions.refresh()
        val registrar = registrar()
        assertTrue(registrar.start(sessions.state.value))
        val record = vault.record!!
        server.enqueue(subscribed(30))
        registrar.onNewEndpoint(record.instance, "https://push.example/endpoint", record.publicKey, record.auth)
        registrar.status.first { it == PushPhoneStatus.On }
        local.retire(origin(), 7)
        // Everything the app hands the connector (whose store is its SQLite database) is an instance name or the
        // server's public VAPID key; the decryption keys stay in the vault, reached only via VaultKeyManager.
        val handed = connector.registered.flatMap { listOf(it.first, it.second) } + connector.unregistered
        for (secret in listOf(record.privateKey, record.auth, record.publicKey)) assertTrue(handed.none { secret in it })
    }

    private class MemorySessionVault : SessionVault {
        @Volatile var saved: SavedSession? = null
        override suspend fun read(): SavedSession? = saved
        override suspend fun save(session: SavedSession) { saved = session }
        override suspend fun clear() { saved = null }
    }

    private class MemoryPushVault : PushVault {
        @Volatile var record: PushRecord? = null
        /** Every sealed write, in order. */
        val saves = java.util.concurrent.CopyOnWriteArrayList<PushRecord>()
        override fun read(): PushRecord? = record
        override fun save(record: PushRecord) { this.record = record; saves += record }
        override fun clear() { record = null }
    }

    private class RecordingConnector : PushConnector {
        val registered = mutableListOf<Pair<String, String>>()
        val unregistered = mutableListOf<String>()
        override fun register(instance: String, vapidKey: String) { registered += instance to vapidKey }
        override fun unregister(instance: String) { unregistered += instance }
        override fun unregisterAll() {}
    }
}
