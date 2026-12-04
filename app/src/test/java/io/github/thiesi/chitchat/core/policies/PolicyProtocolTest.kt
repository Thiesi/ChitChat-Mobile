package io.github.thiesi.chitchat.core.policies

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionHttp
import io.github.thiesi.chitchat.core.network.policyDocumentReply
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * Released ChitChat v3.10.0 docs/api/policies.md: discovery and `policies/show.php`. Terms: ChitChat#429 at 596169b
 * (released in ChitChat v3.17.0 (tag fedd055); presence-gated, so the minimum backend stays v3.10.0).
 */
class PolicyProtocolTest {
    private lateinit var server: MockWebServer
    private lateinit var api: SessionHttp

    @Before fun start() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory()); start() }
        val client = OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        api = SessionHttp((ServerAddress.parse(server.url("/").toString()) as AddressResult.Valid).address, client)
    }
    @After fun stop() { api.close(); server.close() }
    private fun json(body: String, code: Int = 200) =
        MockResponse.Builder().code(code).body(body).addHeader("Content-Type", "application/json").build()
    private fun discovery(text: String) = policyDiscovery(Json.parseToJsonElement(text))

    @Test fun discoveryDistinguishesUnknownFromNoneAndKeepsEachEntry() {
        assertNull(policyDiscovery(null)) // The key is missing: an older server, unknown.
        val none = discovery("""{"rules":null,"privacy":null,"legal_notice":null}""")!!
        assertEquals(PolicyDiscovery(null, null, null), none)
        val all = discovery("""{"rules":{"url":"https://chat.example/rules.php","version":3,"updated_at":"2026-11-08T12:00:00+00:00"},
            "privacy":{"url":"https://chat.example/privacy.php","updated_at":"2026-11-08T12:00:00+00:00"},
            "legal_notice":{"url":"https://example.org/imprint"}}""")!!
        assertEquals(PolicyLink("https://chat.example/rules.php", 3, "2026-11-08T12:00:00+00:00"), all.rules)
        assertEquals(PolicyLink("https://chat.example/privacy.php", null, "2026-11-08T12:00:00+00:00"), all.privacy)
        assertEquals("https://example.org/imprint", all.legalNotice?.url)
    }

    @Test fun malformedEntriesAreNoneNeverAGuess() {
        val odd = discovery("""{"rules":{"url":"https://x.example/r","version":"3"},"privacy":{"url":42},"legal_notice":{"url":"https://a b"}}""")!!
        assertNull("A quoted version isn't a version", odd.rules?.version)
        assertNull(odd.privacy); assertNull(odd.legalNotice)
        assertNull(discovery("""[]"""))
        assertNull(discovery(""""policies""""))
    }

    @Test fun hostedDocumentsCarryMarkdownAndNeverTheServerHtml() = runTest {
        server.enqueue(json("""{"document":{"source":"hosted","url":"https://chat.example/rules.php","html":"<h2>Rules</h2><script>x()</script>",
            "markdown":"# Community rules","version":1,"updated_at":"2026-11-08T12:00:00+00:00","change_summary":"Be kind."}}"""))
        val document = api.policyDocument(PolicyDocumentName.RULES)
        assertEquals(PolicyDocument.Hosted("# Community rules", 1, "2026-11-08T12:00:00+00:00", "Be kind."), document)
        assertEquals("/api/v1/policies/show.php?document=rules", server.takeRequest().target)
    }

    @Test fun externalDocumentsCarryOnlyTheirUrl() = runTest {
        server.enqueue(json("""{"document":{"source":"external","url":"https://example.org/privacy","html":null,"markdown":null}}"""))
        assertEquals(PolicyDocument.External("https://example.org/privacy"), api.policyDocument(PolicyDocumentName.PRIVACY))
        assertEquals("/api/v1/policies/show.php?document=privacy", server.takeRequest().target)
    }

    @Test fun notFoundIsNotPublishedNotAnError() = runTest {
        server.enqueue(json("""{"error":{"code":"policy_document_not_found","message":"Not found"}}""", 404))
        assertEquals(PolicyDocument.NotPublished, api.policyDocument(PolicyDocumentName.PRIVACY))
    }

    @Test fun otherRefusalsStayTyped() = runTest {
        server.enqueue(json("""{"error":{"code":"validation_error","message":"Bad"}}""", 400))
        val failure = runCatching { api.policyDocument(PolicyDocumentName.RULES) }.exceptionOrNull() as ApiFailure
        assertEquals(400, failure.status); assertEquals("validation_error", failure.code)
        server.enqueue(json("""{"error":{"code":"not_found","message":"Other"}}""", 404))
        val other = runCatching { api.policyDocument(PolicyDocumentName.RULES) }.exceptionOrNull() as ApiFailure
        assertEquals("A different 404 isn't NotPublished", 404, other.status)
    }

    @Test fun termsDecodeLikeTheOtherEntriesWithoutAVersion() {
        val terms = discovery("""{"rules":null,"privacy":null,"legal_notice":null,
            "terms":{"url":"https://chat.example/terms.php","updated_at":"2026-11-30T12:00:00+00:00"}}""")!!
        assertEquals(PolicyLink("https://chat.example/terms.php", null, "2026-11-30T12:00:00+00:00"), terms.terms)
        assertEquals(terms.terms, terms.link(PolicyDocumentName.TERMS))
        assertNull("Terms never read the privacy entry", terms.link(PolicyDocumentName.PRIVACY))
        // Missing (a server before #429) and null (None) both give no terms; the policies object itself stays known.
        assertEquals(PolicyDiscovery(null, null, null, null), discovery("""{"rules":null,"privacy":null,"legal_notice":null}"""))
        assertEquals(PolicyDiscovery(null, null, null, null),
            discovery("""{"rules":null,"privacy":null,"legal_notice":null,"terms":null}"""))
        // Malformed is None, never a guess; a stray version 0 (the server's unversioned value) is no version.
        for (odd in listOf("""{"url":"https://a b"}""", """{"url":42}""", """{"updated_at":"2026-11-30T12:00:00+00:00"}""", """"x"""", "[]"))
            assertNull(odd, discovery("""{"terms":$odd}""")!!.terms)
        assertEquals(PolicyLink("https://chat.example/terms.php", null, null),
            discovery("""{"terms":{"url":"https://chat.example/terms.php","version":0,"updated_at":""}}""")!!.terms)
    }

    @Test fun hostedTermsWithLanguageAndATranslationDecodeBothTextsAndBothLanguages() = runTest {
        // policies.md (v3.17.0, #429): hosted terms carry version 0, `lang` and an optional `translation`. The version
        // reads as none, so the caption is "Updated {date}". #435: the main text and its translation are both kept, each
        // with its language; the translation's HTML is never read.
        server.enqueue(json("""{"document":{"source":"hosted","url":"https://chat.example/terms.php","html":"<h2>Nutzungsbedingungen</h2>\n",
            "markdown":"# Nutzungsbedingungen","lang":"de","translation":{"lang":"en","html":"<h3>Terms of service</h3>\n",
            "markdown":"# Terms of service"},"version":0,"updated_at":"2026-11-30T12:00:00+00:00","change_summary":null}}"""))
        val document = api.policyDocument(PolicyDocumentName.TERMS)
        assertEquals(PolicyDocument.Hosted("# Nutzungsbedingungen", null, "2026-11-30T12:00:00+00:00", null,
            DocumentLanguage.DE, PolicyTranslation(DocumentLanguage.EN, "# Terms of service")), document)
        assertFalse(document.toString().contains("<h"))
        assertEquals("/api/v1/policies/show.php?document=terms", server.takeRequest().target)
    }

    @Test fun externalAndUnpublishedTermsReadLikeTheOtherDocuments() = runTest {
        server.enqueue(json("""{"document":{"source":"external","url":"https://example.org/terms","html":null,"markdown":null,
            "lang":"en","translation":null,"version":0,"updated_at":"2026-11-30T12:00:00+00:00","change_summary":null}}"""))
        assertEquals(PolicyDocument.External("https://example.org/terms"), api.policyDocument(PolicyDocumentName.TERMS))
        server.enqueue(json("""{"error":{"code":"policy_document_not_found","message":"Not found"}}""", 404))
        assertEquals(PolicyDocument.NotPublished, api.policyDocument(PolicyDocumentName.TERMS))
    }

    /** #435: the shape of the live TalkSquare reply, as the issue reports it (German main text, English translation). */
    @Test fun theLiveShapeKeepsTheGermanMainTextFirstAndItsEnglishTranslation() {
        val document = policyDocumentReply("""{"document":{"source":"hosted","url":"https://talksquare.example/privacy.php",
            "html":"<h2>Datenschutz</h2>\n<p>Text</p>\n","markdown":"# Datenschutz\n\nText","lang":"de",
            "translation":{"lang":"en","html":"<h3>Privacy</h3>\n<p>Text</p>\n","markdown":"# Privacy\n\nText"},
            "version":0,"updated_at":"2026-12-01T09:00:00+00:00","change_summary":null}}""") as PolicyDocument.Hosted
        assertEquals("# Datenschutz\n\nText", document.markdown)
        assertEquals(DocumentLanguage.DE, document.lang)
        assertEquals(PolicyTranslation(DocumentLanguage.EN, "# Privacy\n\nText"), document.translation)
    }

    /** #435: a pre-3.17 server sends neither key (presence-gated above the 3.10.0 minimum): today's document exactly. */
    @Test fun aServerWithoutLanguagesGivesNoLanguageAndNoTranslation() {
        val document = policyDocumentReply("""{"document":{"source":"hosted","url":"https://chat.example/rules.php",
            "html":"<h2>Rules</h2>","markdown":"# Rules","version":2,"updated_at":"2026-11-08T12:00:00+00:00","change_summary":null}}""")
        assertEquals(PolicyDocument.Hosted("# Rules", 2, "2026-11-08T12:00:00+00:00", null, null, null), document)
    }

    /** #435 (TL): `lang` and `translation` are additive; a malformed one drops only itself, never the binding main text. */
    @Test fun aMalformedLanguageOrTranslationDropsOnlyItself() {
        fun hosted(extra: String) = policyDocumentReply("""{"document":{"source":"hosted","url":"https://chat.example/terms.php",
            "html":"<h2>T</h2>","markdown":"# Haupttext"$extra,"version":0,"updated_at":null,"change_summary":null}}""") as PolicyDocument.Hosted
        for (lang in listOf("\"fr\"", "\"DE\"", "\"\"", "1", "true", "null", "{}", "[]"))
            assertNull(lang, hosted(""","lang":$lang""").lang)
        val translations = listOf(
            "null", "\"x\"", "[]", "{}",
            """{"lang":"de","markdown":"# Same language"}""", // the main text's own language
            """{"lang":"fr","markdown":"# Other"}""", """{"markdown":"# No language"}""", """{"lang":null,"markdown":"# Null"}""",
            """{"lang":"en"}""", """{"lang":"en","markdown":null}""", """{"lang":"en","markdown":42}""",
            """{"lang":"en","markdown":"  \n "}""", // blank
            """{"lang":"en","markdown":"# Haupttext"}""", // identical to the main text
            """{"lang":"en","html":"<h3>Only HTML</h3>"}""")
        for (translation in translations) {
            val document = hosted(""","lang":"de","translation":$translation""")
            assertEquals(translation, "# Haupttext", document.markdown)
            assertEquals(translation, DocumentLanguage.DE, document.lang)
            assertNull(translation, document.translation)
        }
        // A translation with a known language is kept even when the main language is unreadable (it can't be the same).
        assertEquals(PolicyTranslation(DocumentLanguage.EN, "# Main"),
            hosted(""","lang":"xx","translation":{"lang":"en","markdown":"# Main"}""").translation)
    }

    /** #435: external documents have no text, so a stray language or translation is never read. */
    @Test fun anExternalDocumentIgnoresLanguagesAndTranslations() {
        assertEquals(PolicyDocument.External("https://example.org/terms"), policyDocumentReply("""{"document":{"source":"external",
            "url":"https://example.org/terms","html":null,"markdown":null,"lang":"de","translation":{"lang":"en","markdown":"# T"}}}"""))
    }

    @Test fun anythingOutsideTheDocumentedShapeIsIncompatible() {
        for (body in listOf("""{"document":{"source":"hosted","markdown":null}}""", """{"document":{"source":"external"}}""",
            """{"document":{"source":"inline","markdown":"x"}}""", """{"doc":{}}""", "not json")) {
            val failure = runCatching { policyDocumentReply(body) }.exceptionOrNull() as? ApiFailure
            assertEquals(body, FailureKind.INCOMPATIBLE, failure?.kind)
        }
    }
}
