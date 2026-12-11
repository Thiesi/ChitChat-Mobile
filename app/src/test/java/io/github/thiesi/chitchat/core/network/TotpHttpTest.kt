package io.github.thiesi.chitchat.core.network

import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * #436 T1: the authenticator's step-up transport and its status discovery (totp.md at b2791a0). HTTP/1.1 fixtures, as both
 * servers speak it; each POST is one request, never resent.
 */
class TotpHttpTest {
    private lateinit var server: MockWebServer
    private lateinit var api: SessionHttp
    private val token = "a".repeat(64)

    @Before fun start() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply {
            protocols = listOf(Protocol.HTTP_1_1); useHttps(serverTls.sslSocketFactory()); start()
        }
        val client = OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        api = SessionHttp((ServerAddress.parse(server.url("/").toString()) as AddressResult.Valid).address, client)
    }
    @After fun stop() { api.close(); server.close() }
    private fun response(body: String, code: Int = 200): MockResponse =
        MockResponse.Builder().code(code).body(body).addHeader("Content-Type", "application/json").build()
    private fun stepStatus(method: String) =
        """{"active":true,"method":"$method","verified_at":"2026-12-11T00:00:00+00:00","expires_at":"2026-12-11T00:10:00+00:00","max_age_seconds":600}"""

    private suspend fun methods(mfa: String): io.github.thiesi.chitchat.core.account.VerificationMethods {
        server.enqueue(response("""{"mfa":$mfa}"""))
        server.enqueue(response("""{"has_password":true,"providers":[],"identities":[]}"""))
        return api.verificationMethods().also { server.takeRequest(); server.takeRequest() }
    }

    @Test fun theAuthenticatorIsUsableForStepUpOnlyWhenEnabledAndAvailableAreBothTrue() = runTest {
        val base = """"enabled":true,"recovery_codes_remaining":0,"usable_methods":["totp"]"""
        assertTrue(methods("""{$base,"totp":{"enabled":true,"available":true,"created_at":null,"last_used_at":null}}""").totpUsable)
        for (totp in listOf("", ""","totp":null""", ""","totp":{"enabled":true,"available":false}""",
            ""","totp":{"enabled":false,"available":true}""", ""","totp":{"enabled":"true","available":"true"}""",
            ""","totp":{"enabled":1,"available":1}""", ""","totp":{"available":true}""", ""","totp":[true]""")) {
            val found = methods("""{$base$totp}""")
            assertFalse("Missing or malformed is not usable: $totp", found.totpUsable)
            assertEquals("Never fails the read", 0, found.recoveryCodesRemaining)
        }
        assertFalse("Only with MFA on", methods(
            """{"enabled":false,"recovery_codes_remaining":0,"totp":{"enabled":true,"available":true}}""").totpUsable)
    }

    @Test fun stepUpByAuthenticatorIsOnePostAndOnlyAnActiveTotpStepUpCounts() = runTest {
        server.enqueue(response("""{"security":{"privileged_step_up":${stepStatus("totp")}}}"""))
        api.verifyTotp("012345", token)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/v1/mfa/step-up-totp.php", request.url.encodedPath)
        assertEquals(token, request.headers["X-CSRF-Token"])
        assertEquals("""{"code":"012345"}""", request.body!!.utf8())
        for (method in listOf("recovery_code", "password", "passkey")) {
            server.enqueue(response("""{"security":{"privileged_step_up":${stepStatus(method)}}}"""))
            val failure = try { api.verifyTotp("012345", token); error("Expected rejection") } catch (failure: ApiFailure) { failure }
            assertEquals(method, FailureKind.INCOMPATIBLE, failure.kind)
        }
        assertEquals(4, server.requestCount)
    }

    @Test fun stepUpRefusalsStayTypedWithoutTheServersMessage() = runTest {
        for ((code, status) in listOf("invalid_totp" to 403, "totp_unavailable" to 503, "rate_limited" to 429)) {
            server.enqueue(response("""{"error":{"code":"$code","message":"private server text"}}""", status))
            val failure = try { api.verifyTotp("012345", token); error("Expected refusal") } catch (failure: ApiFailure) { failure }
            assertEquals(status, failure.status); assertEquals(code, failure.code)
            assertFalse(failure.toString().contains("private server text"))
        }
    }

    @Test fun theCodeHasNoStringRepresentation() {
        val request = TotpRequest("012345")
        assertFalse(request.toString().contains("012345"))
        assertEquals("TotpRequest(redacted)", request.toString())
        assertEquals("""{"code":"012345"}""", apiJson.encodeToString(request))
    }

    @Test fun onlyExactly503TotpUnavailableIsTheAuthenticatorsDefiniteRefusal() {
        assertTrue(ApiFailure(FailureKind.HTTP, 503, "totp_unavailable").isTotpUnavailable())
        assertFalse(ApiFailure(FailureKind.HTTP, 503, null).isTotpUnavailable())
        assertFalse(ApiFailure(FailureKind.HTTP, 503, "maintenance_lockdown").isTotpUnavailable())
        assertFalse(ApiFailure(FailureKind.HTTP, 500, "totp_unavailable").isTotpUnavailable())
        assertFalse(ApiFailure(FailureKind.NETWORK).isTotpUnavailable())
    }
}
