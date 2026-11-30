package io.github.thiesi.chitchat.feature.auth

import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.policies.PolicyDiscovery
import io.github.thiesi.chitchat.core.policies.PolicyDocumentName
import io.github.thiesi.chitchat.core.policies.PolicyLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Create form's consent line (O3b2, #429; PL rulings 1a–1d, TL condition 3). */
class ConsentLineTest {
    private val rules = PolicyLink("https://chat.example/rules.php", 4, "2026-11-08T12:00:00+00:00")
    private val privacy = PolicyLink("https://chat.example/privacy.php", null, "2026-11-08T12:00:00+00:00")
    private val terms = PolicyLink("https://chat.example/terms.php", null, "2026-11-30T12:00:00+00:00")
    private fun policies(rules: Boolean, privacy: Boolean, terms: Boolean) =
        PolicyDiscovery(this.rules.takeIf { rules }, this.privacy.takeIf { privacy }, null, this.terms.takeIf { terms })

    @Test fun oneSentencePerCombinationAndNoLineWithoutRulesOrTerms() {
        val cases = mapOf(
            Triple(true, false, false) to ConsentCase.RULES,
            Triple(true, true, false) to ConsentCase.RULES_PRIVACY,
            Triple(true, false, true) to ConsentCase.RULES_TERMS,
            Triple(true, true, true) to ConsentCase.RULES_TERMS_PRIVACY,
            Triple(false, false, true) to ConsentCase.TERMS,
            Triple(false, true, true) to ConsentCase.TERMS_PRIVACY,
            Triple(false, true, false) to null, // Privacy alone: no line, as before #429.
            Triple(false, false, false) to null,
        )
        for ((published, expected) in cases) {
            val (r, p, t) = published
            assertEquals("rules=$r privacy=$p terms=$t", expected, consentCase(policies(r, p, t)))
        }
        assertNull("Unknown policies: no line", consentCase(null))
        // Today's two sentences keep their resources (byte identity without terms).
        assertEquals(R.string.registration_rules_consent, ConsentCase.RULES.sentence)
        assertEquals(R.string.registration_rules_privacy_consent, ConsentCase.RULES_PRIVACY.sentence)
        // The links follow the sentence order rules · terms · privacy.
        assertEquals(listOf(PolicyDocumentName.RULES, PolicyDocumentName.TERMS, PolicyDocumentName.PRIVACY),
            ConsentCase.RULES_TERMS_PRIVACY.links)
    }

    @Test fun linkRangesComeFromArgumentPositionsNotFromTheWords() {
        val template = "By creating an account, you agree to %1\$s and %2\$s, and acknowledge its %3\$s."
        val phrases = listOf(PolicyDocumentName.RULES to "Terms of service's rules", PolicyDocumentName.TERMS to "terms of service",
            PolicyDocumentName.PRIVACY to "privacy policy")
        val sentence = consentSentence(template, phrases)
        assertEquals(String.format(template, *phrases.map { it.second }.toTypedArray()), sentence.text)
        // The installation's name contains the terms' words; indexOf would have linked them inside the rules phrase.
        val words = sentence.links.map { it.name to sentence.text.substring(it.start, it.end) }
        assertEquals(phrases, words)
        assertEquals(sentence.text.lastIndexOf("terms of service"), sentence.links[1].start)
    }

    @Test fun argumentsCanAppearInAnyOrderInTheTemplate() {
        val sentence = consentSentence("%2\$s before %1\$s", listOf(PolicyDocumentName.RULES to "rules", PolicyDocumentName.PRIVACY to "privacy"))
        assertEquals("privacy before rules", sentence.text)
        assertEquals(listOf(PolicyDocumentName.PRIVACY, PolicyDocumentName.RULES), sentence.links.map { it.name })
        assertEquals("rules", sentence.text.substring(sentence.links[1].start, sentence.links[1].end))
    }

    @Test fun aChangeOfTermsAloneResetsTheReviewMark() {
        // TL condition 3: the same sentence, rules and privacy; only the published terms differ.
        val before = policies(rules = true, privacy = true, terms = true)
        val sentence = "By creating an account, you agree to X's rules and terms of service, and acknowledge its privacy policy."
        val key = consentReviewKey(sentence, ConsentCase.RULES_TERMS_PRIVACY, before)
        assertEquals(key, consentReviewKey(sentence, ConsentCase.RULES_TERMS_PRIVACY, before.copy()))
        val newer = before.copy(terms = terms.copy(updatedAt = "2026-12-01T09:00:00+00:00"))
        assertNotEquals("Updated terms reset the mark", key, consentReviewKey(sentence, ConsentCase.RULES_TERMS_PRIVACY, newer))
        val moved = before.copy(terms = terms.copy(url = "https://example.org/terms"))
        assertNotEquals("Other terms reset the mark", key, consentReviewKey(sentence, ConsentCase.RULES_TERMS_PRIVACY, moved))
    }

    @Test fun withoutTermsTheReviewKeyKeepsItsEarlierFacts() {
        val key = consentReviewKey("s", ConsentCase.RULES_PRIVACY, policies(rules = true, privacy = true, terms = false))
        assertEquals(ConsentReviewKey("s", rules.url, 4, privacyShown = true, termsUrl = null, termsUpdatedAt = null), key)
        assertEquals(false, consentReviewKey("s", ConsentCase.RULES, policies(true, false, false)).privacyShown)
    }
}
