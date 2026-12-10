package io.github.thiesi.chitchat.feature.policies

import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.policies.DocumentBlock
import io.github.thiesi.chitchat.core.policies.DocumentLanguage
import io.github.thiesi.chitchat.core.policies.PolicyDocument
import io.github.thiesi.chitchat.core.policies.PolicyDocumentFormatting
import io.github.thiesi.chitchat.core.policies.PolicyDocumentName
import io.github.thiesi.chitchat.core.policies.PolicyReads
import io.github.thiesi.chitchat.core.policies.PolicyTranslation
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.SessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** The document screen's state: memory only, Retry as a fresh read, no stuck Loading (O3a2; review, PR #267). */
@OptIn(ExperimentalCoroutinesApi::class)
class PolicyDocumentViewModelTest {
    private val session = SessionState(server = (ServerAddress.parse("chat.example.test") as AddressResult.Valid).address, generation = 1)
    private val reads = Reads()
    private lateinit var model: PolicyDocumentViewModel

    @Before fun main() { Dispatchers.setMain(UnconfinedTestDispatcher()); model = PolicyDocumentViewModel(reads) }
    @After fun reset() { Dispatchers.resetMain() }

    /**
     * Waits in real time, one bounded wait of up to 5 s, never a retry: a hosted document is parsed on Dispatchers.Default
     * (PolicyDocumentViewModel), a real thread, while runTest's delay() is virtual and would end the wait at once (#407: CI
     * read Loading at :90). Past the cap it fails with the last state it saw.
     */
    private fun settled(): PolicyDocumentStatus {
        var last: PolicyDocumentStatus? = null
        repeat(1_000) {
            last = model.state.value?.status
            last?.let { if (it !is PolicyDocumentStatus.Loading) return it }
            Thread.sleep(5)
        }
        throw AssertionError("Not settled after 5 s; last state: $last")
    }

    @Test fun reopeningTheSameDocumentAndScopeKeepsItAndANewScopeReloads() = runTest {
        model.open(PolicyDocumentName.RULES, session)
        assertTrue(settled() is PolicyDocumentStatus.NotPublished)
        model.open(PolicyDocumentName.RULES, session)
        assertEquals(1, reads.calls)
        model.open(PolicyDocumentName.RULES, session.copy(generation = 2))
        settled()
        assertEquals(2, reads.calls)
    }

    @Test fun closeDropsTheDocumentAndALateResult() = runTest {
        val gate = CompletableDeferred<PolicyDocument>().also { reads.gate = it }
        model.open(PolicyDocumentName.PRIVACY, session)
        assertTrue(model.state.value?.status is PolicyDocumentStatus.Loading)
        model.close()
        gate.complete(PolicyDocument.External("https://example.org/p"))
        assertNull(model.state.value)
    }

    /** A leaving screen's late close (its exit transition) can't wipe the document a newer screen opened (review, PR #267). */
    @Test fun aLateCloseFromALeavingScreenKeepsTheNewerScreensDocument() = runTest {
        val rules = Any(); val privacy = Any(); val rulesAgain = Any()
        model.open(PolicyDocumentName.RULES, session, rules); settled()
        model.open(PolicyDocumentName.PRIVACY, session, privacy) // Back, then the other document, quickly.
        model.close(rules) // The rules screen's dispose arrives after the transition.
        assertEquals(PolicyDocumentName.PRIVACY, model.state.value?.name)
        assertTrue(settled() is PolicyDocumentStatus.NotPublished)
        model.open(PolicyDocumentName.PRIVACY, session, rulesAgain) // The same document reopened by a newer screen.
        model.close(privacy)
        assertNotNull("Still open for the newer screen", model.state.value)
        model.close(rulesAgain)
        assertNull(model.state.value)
    }

    @Test fun retryIsAFreshReadAfterAFailure() = runTest {
        reads.fail = ApiFailure(FailureKind.TIMEOUT)
        model.open(PolicyDocumentName.PRIVACY, session)
        assertTrue(settled() is PolicyDocumentStatus.Failed)
        reads.fail = null
        model.retry()
        assertTrue(settled() is PolicyDocumentStatus.NotPublished)
        assertEquals(2, reads.calls)
    }

    /** Hosted terms (version 0 on the wire, none here) are an ordinary hosted document, never NotPublished or Failed. */
    @Test fun hostedTermsWithoutAVersionShowAsAHostedDocument() = runTest {
        reads.document = PolicyDocument.Hosted("# Terms of service", null, "2026-11-30T12:00:00+00:00", null)
        model.open(PolicyDocumentName.TERMS, session)
        val status = settled()
        assertEquals(PolicyDocumentName.TERMS, model.state.value?.name)
        assertTrue(status is PolicyDocumentStatus.Hosted)
        assertEquals(PolicyDocumentName.TERMS, reads.asked)
    }

    /**
     * #435: the translation is parsed beside the main text, on its own bounds (level-3 headings); a translation that
     * falls back to literal text leaves the main text formatted, and no translation is none.
     */
    @Test fun aTranslationIsFormattedOnItsOwnBoundsBesideTheMainText() = runTest {
        reads.document = PolicyDocument.Hosted("# Nutzungsbedingungen\n\nText", null, null, null,
            DocumentLanguage.DE, PolicyTranslation(DocumentLanguage.EN, "# Terms of service\n\nText"))
        model.open(PolicyDocumentName.TERMS, session)
        val status = settled() as PolicyDocumentStatus.Hosted
        assertEquals(2, (status.formatted.blocks.first() as DocumentBlock.Heading).level)
        assertEquals(3, (status.translation!!.blocks.first() as DocumentBlock.Heading).level)

        model.close()
        val huge = "**x** y\n\n".repeat(PolicyDocumentFormatting.MAX_INPUT_CHARS / 7)
        reads.document = PolicyDocument.Hosted("# Haupttext", null, null, null, DocumentLanguage.DE, PolicyTranslation(DocumentLanguage.EN, huge))
        model.open(PolicyDocumentName.TERMS, session)
        val bounded = settled() as PolicyDocumentStatus.Hosted
        assertTrue(bounded.translation!!.literalFallback)
        assertFalse(bounded.formatted.literalFallback)
        assertTrue(bounded.formatted.blocks.single() is DocumentBlock.Heading)

        model.close()
        reads.document = PolicyDocument.Hosted("# Rules", 1, null, null)
        model.open(PolicyDocumentName.RULES, session)
        assertNull((settled() as PolicyDocumentStatus.Hosted).translation)
    }

    /** A cancellation that isn't this job's own (e.g. thrown by the read) shows Try again, never a dead spinner. */
    @Test fun aStrayCancellationFromTheReadBecomesFailedWithRetry() = runTest {
        reads.cancel = true
        model.open(PolicyDocumentName.RULES, session)
        val status = settled()
        assertTrue(status is PolicyDocumentStatus.Failed)
        assertEquals(FailureKind.EXPIRED, (status as PolicyDocumentStatus.Failed).failure.kind)
        reads.cancel = false
        model.retry()
        assertTrue(settled() is PolicyDocumentStatus.NotPublished)
    }

    private class Reads : PolicyReads {
        var calls = 0
        var gate: CompletableDeferred<PolicyDocument>? = null
        var fail: ApiFailure? = null
        var cancel = false
        var document: PolicyDocument = PolicyDocument.NotPublished
        var asked: PolicyDocumentName? = null
        override suspend fun policyDocument(name: PolicyDocumentName, expected: SessionState): PolicyDocument {
            calls++
            asked = name
            gate?.let { gate = null; return it.await() }
            fail?.let { throw it }
            if (cancel) throw CancellationException("Session changed")
            return document
        }
    }
}
