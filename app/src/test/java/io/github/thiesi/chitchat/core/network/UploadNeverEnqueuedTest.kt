package io.github.thiesi.chitchat.core.network

import io.github.thiesi.chitchat.core.media.AttachmentUpload
import io.github.thiesi.chitchat.core.media.PreparedAttachmentPayload
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.ByteString.Companion.encodeUtf8
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * #466: an upload whose call fails before it is enqueued gets no OkHttp callback. The exchange finishes locally, so the
 * transport-stopped wait (NonCancellable) returns and nothing is sent. Before the fix these calls never returned.
 */
class UploadNeverEnqueuedTest {
    private lateinit var server: MockWebServer
    private lateinit var api: SessionHttp
    private val csrf = "a".repeat(64)

    @Before fun start() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply { useHttps(tls.sslSocketFactory()); start() }
        val client = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
        api = SessionHttp((ServerAddress.parse(server.url("/").toString()) as AddressResult.Valid).address, client)
    }

    @After fun stop() { api.close(); server.close() }

    private suspend fun upload() = AttachmentUpload(PreparedAttachmentPayload.create("fixture.bin", null, "prepared".encodeUtf8()), "")

    /** Real time, off the test thread: a hang fails here instead of blocking the suite. */
    private fun <T> bounded(block: suspend () -> T): T = runBlocking { withContext(Dispatchers.Default) { withTimeout(5_000) { block() } } }

    @Test fun anUploadOnARuntimeRetiredExceptTheDeletionReturnsAtOnceAndSendsNothing() {
        api.retireExcept()
        val item = bounded { upload() }
        // Nothing between bindCall and execute reads `retiring`, so a retirement before the upload starts and one that
        // lands after bindCall take the same path: execute refuses before enqueueing.
        val failure = bounded { runCatching { api.uploadRoomAttachment(42, item, csrf, 7) }.exceptionOrNull() }
        assertTrue(failure is CancellationException)
        val facts = item.transferFacts.value
        assertTrue(facts.neverEnqueued); assertTrue(facts.stopped)
        assertFalse(facts.writerStarted); assertFalse(facts.callbackFinished)
        assertEquals(0L, facts.multipartAttemptedUpperBound)
        assertEquals(0, server.requestCount)
    }

    @Test fun anyFailureBeforeTheCallIsEnqueuedFinishesTheExchange() {
        // execute's own scope read runs after its retirement check and before transmit enqueues: any throw there is the
        // same before-enqueue window, independent of where `retiring` is checked.
        api.requestScope = { throw IllegalStateException("fixture") }
        val item = bounded { upload() }
        val failure = bounded { runCatching { api.uploadDirectAttachment(8, item, csrf, 7) }.exceptionOrNull() }
        assertTrue(failure is IllegalStateException)
        assertTrue(item.transferFacts.value.neverEnqueued)
        assertTrue(item.transferFacts.value.stopped)
        assertEquals(0, server.requestCount)
    }

    @Test fun aClosedRuntimesRejectedUploadStillFinishesThroughOkHttpsCallback() {
        // close() doesn't set `retiring`: the call is enqueued and the shut-down executor rejects it, so OkHttp's own
        // onFailure finishes the exchange. The local finish never runs for an enqueued call.
        api.close()
        val item = bounded { upload() }
        val failure = bounded { runCatching { api.uploadRoomAttachment(42, item, csrf, 7) }.exceptionOrNull() }
        assertTrue(failure is ApiFailure)
        val facts = item.transferFacts.value
        assertTrue(facts.callbackFinished); assertFalse(facts.neverEnqueued); assertTrue(facts.stopped)
        assertEquals(0, server.requestCount)
    }
}
