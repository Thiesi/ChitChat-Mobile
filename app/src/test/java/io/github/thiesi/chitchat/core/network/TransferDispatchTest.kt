package io.github.thiesi.chitchat.core.network

import io.github.thiesi.chitchat.core.media.AttachmentUpload
import io.github.thiesi.chitchat.core.media.PreparedAttachmentPayload
import io.github.thiesi.chitchat.core.network.SessionHttp.Lane
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.ByteString.Companion.encodeUtf8
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * #434: picture loads and file transfers have their own dispatchers, so they never take the event stream's and API calls'
 * slots. Real OkHttp against a held server: every held request waits in the server until the test ends.
 */
class TransferDispatchTest {
    private lateinit var server: MockWebServer
    private lateinit var api: SessionHttp
    private val release = CountDownLatch(1)
    private val arrived = CopyOnWriteArrayList<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val csrf = "a".repeat(64)

    @Before fun start() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply {
            useHttps(tls.sslSocketFactory())
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.url.encodedPath
                    arrived += path
                    // Sends answer at once; everything else is held until the test ends.
                    if (path.endsWith("/rooms/send.php")) return error()
                    release.await(30, TimeUnit.SECONDS)
                    return error()
                }
                override fun close() { release.countDown() }
            }
            start()
        }
        val client = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
        api = SessionHttp((ServerAddress.parse(server.url("/").toString()) as AddressResult.Valid).address, client)
    }

    @After fun stop() {
        scope.cancel()
        release.countDown()
        api.close()
        server.close()
    }

    private fun error() = MockResponse.Builder().code(500).addHeader("Content-Type", "application/json")
        .body("""{"error":{"code":"fixture","message":"x"}}""").build()
    private fun count(fragment: String) = arrived.count { fragment in it }
    private fun awaitArrived(fragment: String, n: Int = 1) = runBlocking {
        withTimeout(5_000) { while (count(fragment) < n) kotlinx.coroutines.delay(10) }
    }
    /** Every launched transfer's own failure, kept here: none may reach the global handler and a later test (gate d93d134). */
    private val failures = CopyOnWriteArrayList<Throwable>()
    private fun held(block: suspend () -> Unit): Job = scope.launch {
        try { block() } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Throwable) { failures += failure }
    }
    private fun picture(id: Int): Job = held { api.download("/api/v1/attachments/preview.php?id=$id", 10) { _, _ -> } }
    private fun save(id: Int): Job = held { api.download("/api/v1/attachments/download.php?id=$id", 10, streamed = true) { _, _ -> } }
    private fun stream(): Job = held { api.events(0).collect { } }
    /** Each dispatcher's running and queued paths. */
    private fun lanes() = Lane.entries.associateWith { lane ->
        (api.runningCalls(lane) + api.queuedCalls(lane)).map { it.request().url.encodedPath }
    }
    /**
     * OkHttp removes a call from its dispatcher only in `Dispatcher.finished()`, after the call's own callback has run, so
     * a cancelled call can still be listed once its failure is recorded (#463 run 48497293120). Wait up to 5 s for the
     * lists to drain to [expected]; if they don't, fail with what they still hold. Never retries a failed assertion.
     */
    private fun awaitLanes(expected: Map<Lane, List<String>>) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        var seen = lanes()
        while (seen != expected && System.nanoTime() < deadline) { Thread.sleep(10); seen = lanes() }
        assertEquals("The dispatchers drained", expected, seen)
    }
    private suspend fun upload() = AttachmentUpload(PreparedAttachmentPayload.create("fixture.bin", null, "prepared".encodeUtf8()), "")

    @Test fun aSendReachesTheServerWhileTheStreamAndFourPictureLoadsAreHeld() = runBlocking {
        stream(); awaitArrived("events/stream.php")
        repeat(4) { picture(it) }
        awaitArrived("preview.php", 3)
        val started = System.nanoTime()
        val send = scope.async { runCatching { api.sendRoomMessage(42, "hello", csrf, 7) } }
        awaitArrived("send.php")
        assertTrue("The POST reached the server within a second",
            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 1_000)
        assertTrue(send.await().exceptionOrNull() is ApiFailure)
        // At most three picture loads at once: the fourth waits on its own dispatcher, never on the API's.
        Thread.sleep(200)
        assertEquals(3, count("preview.php"))
        assertEquals(3, api.runningCalls(Lane.IMAGES).size)
    }

    @Test fun theEventStreamRunsOnTheApiDispatcherOnly() = runBlocking {
        stream(); awaitArrived("events/stream.php")
        assertTrue(api.runningCalls(Lane.API).any { it.request().url.encodedPath.endsWith("events/stream.php") })
        assertTrue(api.runningCalls(Lane.IMAGES).isEmpty())
        assertTrue(api.runningCalls(Lane.FILES).isEmpty())
    }

    @Test fun uploadsAndSavesNeverWaitBehindPictures() = runBlocking {
        repeat(4) { picture(it) }
        awaitArrived("preview.php", 3)
        val item = upload()
        held { api.uploadRoomAttachment(42, item, csrf, 7) }
        save(9)
        awaitArrived("attachments/upload.php")
        awaitArrived("download.php")
        assertEquals(2, api.runningCalls(Lane.FILES).size)
        assertEquals(3, api.runningCalls(Lane.IMAGES).size)
    }

    @Test fun retirementCancelsEveryTransferAndSparesOnlyTheDeletion() = runBlocking {
        stream(); awaitArrived("events/stream.php")
        val pictures = (1..4).map(::picture)
        awaitArrived("preview.php", 3)
        val item = upload()
        val sending = held { api.uploadRoomAttachment(42, item, csrf, 7) }
        val saving = save(9)
        val deletion = scope.async { runCatching { api.closeAccount(csrf) } }
        awaitArrived("attachments/upload.php"); awaitArrived("download.php"); awaitArrived("account/close.php")

        api.retireExcept()
        withTimeout(5_000) { (pictures + sending + saving).forEach { it.join() } }
        // Each cancelled transfer ended with its own typed failure: 4 pictures, the Save and the upload (the stream too).
        withTimeout(5_000) { while (failures.size < 7) kotlinx.coroutines.delay(10) }
        assertTrue(failures.all { it is ApiFailure })
        awaitLanes(mapOf(Lane.API to listOf("/api/v1/account/close.php"), Lane.IMAGES to emptyList(), Lane.FILES to emptyList()))
        assertTrue(api.runningCalls(Lane.IMAGES).isEmpty())
        assertTrue(api.runningCalls(Lane.FILES).isEmpty())
        val running = api.runningCalls(Lane.API)
        assertEquals("Only the deletion is spared", listOf("/api/v1/account/close.php"), running.map { it.request().url.encodedPath })
        assertFalse(deletion.isCompleted)

        // A retired runtime starts nothing new on any dispatcher.
        val before = arrived.size
        assertTrue(runCatching { api.download("/api/v1/attachments/preview.php?id=8", 10) { _, _ -> } }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching { api.download("/api/v1/attachments/download.php?id=8", 10, streamed = true) { _, _ -> } }
            .exceptionOrNull() is CancellationException)
        Thread.sleep(200)
        assertEquals(before, arrived.size)
    }

    @Test fun aClosedRuntimesTransferDispatchersNeverRunANewCall() = runBlocking {
        api.close()
        val before = arrived.size
        assertTrue(runCatching { api.download("/api/v1/attachments/preview.php?id=8", 10) { _, _ -> } }.exceptionOrNull() is ApiFailure)
        assertTrue(runCatching { api.download("/api/v1/attachments/download.php?id=8", 10, streamed = true) { _, _ -> } }
            .exceptionOrNull() is ApiFailure)
        assertTrue(runCatching { api.uploadRoomAttachment(42, upload(), csrf, 7) }.exceptionOrNull() is ApiFailure)
        Thread.sleep(200)
        assertEquals(before, arrived.size)
    }

    @Test fun uploadsAreBoundedByProgressAndEachTransferUsesItsDispatcher() {
        val upload = api.uploadTransport()
        assertEquals(30_000, upload.writeTimeoutMillis)
        assertEquals(60 * 60_000, upload.callTimeoutMillis)
        assertEquals(10_000, upload.connectTimeoutMillis)
        assertEquals(20_000, upload.readTimeoutMillis)
        val saves = api.downloadTransport(streamed = true)
        val pictures = api.downloadTransport(streamed = false)
        assertEquals(60 * 60_000, saves.callTimeoutMillis)
        assertEquals(10 * 60_000, pictures.callTimeoutMillis)
        assertEquals(30_000, pictures.readTimeoutMillis)
        assertSame(upload.dispatcher, saves.dispatcher)
        assertNotSame(upload.dispatcher, pictures.dispatcher)
        assertEquals(3, pictures.dispatcher.maxRequestsPerHost)
        assertEquals(3, pictures.dispatcher.maxRequests)
        // Transfers share the runtime's pool and jar.
        assertSame(upload.connectionPool, pictures.connectionPool)
        assertSame(upload.cookieJar, pictures.cookieJar)
    }
}
