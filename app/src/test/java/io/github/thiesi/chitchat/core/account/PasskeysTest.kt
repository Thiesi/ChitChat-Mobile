package io.github.thiesi.chitchat.core.account

import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.exceptions.domerrors.InvalidStateError
import androidx.credentials.exceptions.domerrors.NotAllowedError
import androidx.credentials.exceptions.publickeycredential.CreatePublicKeyCredentialDomException
import androidx.credentials.exceptions.publickeycredential.GetPublicKeyCredentialDomException
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.feature.auth.passkeyCode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** Passkeys (docs/milestones/passkeys.md): which questions reach the phone, and what its answers mean. */
@OptIn(ExperimentalCoroutinesApi::class)
class PasskeysTest {
    private fun failure(block: () -> Unit) = runCatching(block).exceptionOrNull() as ApiFailure
    private fun asked(site: String) = """{"public_key":{"challenge":"abc","rpId":"$site","allowCredentials":[{"type":"public-key","id":"x"}],"timeout":300000}}"""

    @Test fun theOptionsReachThePhoneUnchanged() {
        assertEquals("""{"challenge":"abc","rpId":"chat.example.org","allowCredentials":[{"type":"public-key","id":"x"}],"timeout":300000}""",
            passkeyOptions(asked("chat.example.org"), PasskeyStep.SIGN_IN, "chat.example.org") { false })
        val adding = """{"challenge":"abc","rp":{"id":"example.org","name":"Chat"},"user":{"id":"u"}}"""
        assertEquals(adding, passkeyOptions("""{"public_key":$adding}""", PasskeyStep.ADD, "chat.example.org") { it == "example.org" })
        for (broken in listOf("[]", "{}", "not json", """{"public_key":[]}""", """{"public_key":{"rpId":"chat.example.org"}}""",
            """{"public_key":{"challenge":"abc"}}""", """{"public_key":{"challenge":1,"rpId":"chat.example.org"}}"""))
            assertEquals(broken, FailureKind.INCOMPATIBLE, failure { passkeyOptions(broken, PasskeyStep.SIGN_IN, "chat.example.org") { true } }.kind)
    }

    /** Every server sees the same app, so one server must never get an answer that's meant for another. */
    @Test fun anotherServersPasskeyIsNeverAskedFor() {
        fun matches(site: String) = passkeySiteMatches(site, "chat.example.org") { it in setOf("example.org", "ample.org", "other.example") }
        assertTrue(matches("chat.example.org")); assertTrue(matches("Chat.Example.org")); assertTrue(matches("example.org"))
        for (site in listOf("org", "other.example", "ample.org", "hat.example.org", "evil.chat.example.org", "", ".", "example.org."))
            assertFalse(site, matches(site))
        val refused = failure { passkeyOptions(asked("bank.example"), PasskeyStep.CONFIRM, "chat.example.org") { true } }
        assertEquals(PasskeyProblem.UNAVAILABLE, refused.passkeyProblem())
        assertNull("No server said this", refused.status)
    }

    @Test fun oneQuestionAtATimeAndAnAbandonedOneIsTakenAway() = runTest {
        val prompts = PasskeyPrompts(supported = true)
        val first = async { prompts.use("{}") }
        runCurrent()
        val shown = prompts.request.value!!
        assertFalse(shown.creating); assertFalse("Not printed", PasskeyRequest("secret", false).toString().contains("secret"))
        assertEquals(PasskeyProblem.CANCELLED, (runCatching { prompts.create("{}") }.exceptionOrNull() as ApiFailure).passkeyProblem())
        assertSame("The first one stays", shown, prompts.request.value)
        shown.answer.complete("answer")
        assertEquals("answer", first.await()); assertNull(prompts.request.value)
        val second = async { prompts.create("{}") }
        runCurrent()
        assertTrue(prompts.request.value!!.creating)
        second.cancelAndJoin()
        assertNull("The phone's window closes with it", prompts.request.value)
        assertNotNull(runCatching { PasskeyPrompts(supported = false).use("{}") }.exceptionOrNull())
    }

    @Test fun thePhonesReasonsAreTold() {
        assertEquals(PASSKEY_NONE_HERE, passkeyCode(NoCredentialException()))
        assertEquals(PASSKEY_CANCELLED, passkeyCode(GetCredentialCancellationException()))
        assertEquals(PASSKEY_CANCELLED, passkeyCode(GetPublicKeyCredentialDomException(NotAllowedError())))
        assertEquals(PASSKEY_FAILED, passkeyCode(GetPublicKeyCredentialDomException(InvalidStateError())))
        assertEquals(PASSKEY_FAILED, passkeyCode(GetCredentialUnknownException()))
        assertEquals(PASSKEY_CANCELLED, passkeyCode(CreateCredentialCancellationException()))
        assertEquals(PASSKEY_CANCELLED, passkeyCode(CreatePublicKeyCredentialDomException(NotAllowedError())))
        assertEquals(PASSKEY_EXISTS_HERE, passkeyCode(CreatePublicKeyCredentialDomException(InvalidStateError())))
        assertEquals(PASSKEY_FAILED, passkeyCode(CreateCredentialUnknownException()))
    }

    @Test fun onlyWhatIsAboutAPasskeyIsAPasskeyProblem() {
        fun problem(code: String?) = ApiFailure(FailureKind.HTTP, 403, code).passkeyProblem()
        assertEquals(PasskeyProblem.NOT_SET_UP, problem("passkey_not_configured"))
        assertEquals(PasskeyProblem.UNAVAILABLE, problem("webauthn_origin_mismatch"))
        assertEquals(PasskeyProblem.OTHER_ACCOUNT, problem("unknown_passkey"))
        assertEquals(PasskeyProblem.EXISTS, problem("passkey_already_registered"))
        assertEquals(PasskeyProblem.FAILED, problem("invalid_passkey_assertion"))
        for (other in listOf("passkey_step_up_required", "passkey_not_found", "last_passkey", "step_up_required", "rate_limited", null))
            assertNull(other, problem(other))
        assertEquals(setOf(PasskeyProblem.NOT_SET_UP, PasskeyProblem.UNAVAILABLE), PasskeyProblem.entries.filter { it.lasting }.toSet())
    }

    @Test fun aPasskeyProvesItOnlyForAnAccountThatHasOneAndKeepsTheDialogOpen() {
        val usable = VerificationMethods(true, false, 0, passkeyUsable = true)
        assertTrue(StepUpProof.PASSKEY.allowedBy(usable)); assertFalse(StepUpProof.PASSKEY.holdsDialog)
        assertFalse(StepUpProof.PASSKEY.allowedBy(usable.copy(passkeyUsable = false)))
        assertFalse(StepUpProof.PASSKEY.allowedBy(usable.copy(mfaEnabled = false)))
        assertTrue(passkeyRefusal(PASSKEY_CANCELLED).refusesProof(StepUpProof.PASSKEY))
        assertFalse(passkeyRefusal(PASSKEY_CANCELLED).refusesProof(StepUpProof.PASSWORD))
        assertFalse(ApiFailure(FailureKind.TIMEOUT).refusesProof(StepUpProof.PASSKEY))
    }
}
