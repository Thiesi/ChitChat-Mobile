package io.github.thiesi.chitchat.core.network

import io.github.thiesi.chitchat.core.admin.PeopleFilter
import io.github.thiesi.chitchat.core.admin.PeopleQuery
import io.github.thiesi.chitchat.core.admin.PeopleSort
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The lookups that carry a typed name (ChitChat docs/api/lookups.md, v3.26.0), over fixture TLS. */
class LookupHttpTest {
    private lateinit var server: MockWebServer
    private lateinit var api: SessionHttp
    private val csrf = "a".repeat(64)

    @Before fun start() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply { useHttps(tls.sslSocketFactory()); start() }
        val address = (ServerAddress.parse(server.url("/").toString()) as AddressResult.Valid).address
        api = SessionHttp(address, OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build())
    }
    @After fun stop() { api.close(); server.close() }
    private fun json(body: String) = MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(body).build()
    private fun take() = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
    private fun session(capabilities: String) =
        """{"csrf_token":"$csrf","user":null,"application":{"version":"3.26.0"},"capabilities":{"schema_version":1$capabilities},"registration_enabled":false,"sign_in_providers":[],"lockdown":{"enabled":false}}"""
    private suspend fun discovered(capabilities: String) { server.enqueue(json(session(capabilities))); api.bootstrap(); take() }

    private val people = """{"users":[{"id":8,"username":"Anna"}]}"""
    private val directory = """{"users":[],"counts":{"all":12,"staff":3,"banned":1,"muted":2,"closing":0},"next_cursor":null}"""
    private val query = PeopleQuery("Pe_r", PeopleFilter.MUTED, PeopleSort.RECENT)

    /** Every lookup once, in a fixed order. */
    private suspend fun lookUpEverything() {
        repeat(3) { server.enqueue(json(people)) }; repeat(2) { server.enqueue(json(directory)) }
        assertEquals("Anna", api.directUsers(" Ann_ ", 20, 7, csrf).single().username)
        assertEquals("Anna", api.roomMentionUsers(42, "", 7, csrf).single().username)
        assertEquals("Anna", api.roomCandidates(42, "ann", csrf).single().username)
        assertNull(api.directory(query, "abc_-1", csrf).next)
        assertNull(api.directory(PeopleQuery(), null, csrf).next)
    }

    @Test fun aServerThatOffersItGetsEveryTypedNameInTheBody() = runTest {
        discovered(",\"lookups_by_post\":true"); lookUpEverything()
        for ((path, body) in listOf(
            "direct-messages/users.php" to """{"search":"Ann_","limit":20}""",
            "rooms/mentionable-users.php" to """{"room_id":42,"search":"","limit":8}""",
            "admin/rooms/search-users.php" to """{"room_id":42,"search":"ann","limit":20}""",
            "admin/users.php" to """{"limit":50,"sort":"last_sign_in","search":"Pe_r","filter":"muted","cursor":"abc_-1"}""",
            "admin/users.php" to """{"limit":50,"sort":"id"}""")) {
            val request = take()
            assertEquals("POST", request.method); assertEquals("Nothing in the address", "/api/v1/$path", request.target)
            assertEquals(body, request.body!!.utf8()); assertEquals(csrf, request.headers["X-CSRF-Token"])
            assertTrue(request.headers["Content-Type"]!!.startsWith("application/json"))
        }
    }

    @Test fun anyOtherServerGetsTheFormItAlwaysHad() = runTest {
        // Missing on servers before v3.26.0; anything but an actual true is no offer.
        for (capabilities in listOf("", ",\"lookups_by_post\":false", ",\"lookups_by_post\":\"true\"", ",\"lookups_by_post\":null")) {
            discovered(capabilities); lookUpEverything()
            for (target in listOf("direct-messages/users.php?search=Ann_&limit=20",
                "rooms/mentionable-users.php?room_id=42&search=&limit=8",
                "admin/rooms/search-users.php?room_id=42&search=ann&limit=20",
                "admin/users.php?limit=50&sort=last_sign_in&search=Pe_r&filter=muted&cursor=abc_-1",
                "admin/users.php?limit=50&sort=id")) {
                val request = take()
                assertEquals("GET", request.method); assertEquals("/api/v1/$target", request.target)
                assertNull(request.headers["X-CSRF-Token"])
            }
        }
    }

    /** A server that was updated, or rolled back, while the app is open: the latest session answer decides. */
    @Test fun theLatestSessionAnswerDecides() = runTest {
        for (offered in listOf(true, false, true)) {
            discovered(",\"lookups_by_post\":$offered"); server.enqueue(json(people)); api.roomCandidates(42, "ann", csrf)
            assertEquals(if (offered) "POST" else "GET", take().method)
        }
    }

    @Test fun onlyAnActualTrueIsAnOfferAndNoBodyPrintsTheName() {
        assertTrue(lookupsByPostOffered("""{"capabilities":{"lookups_by_post":true}}"""))
        for (body in listOf("", "[]", "{}", """{"capabilities":null}""", """{"capabilities":{"lookups_by_post":1}}""", """{"lookups_by_post":true}"""))
            assertFalse(body, lookupsByPostOffered(body))
        for (body in listOf(PeopleLookup("Private", 20), RoomPeopleLookup(42, "Private", 8), DirectoryLookup(50, "id", "Private")))
            assertFalse(body.toString().contains("Private"))
    }
}
