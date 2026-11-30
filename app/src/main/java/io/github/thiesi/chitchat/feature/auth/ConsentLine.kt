package io.github.thiesi.chitchat.feature.auth

import androidx.annotation.StringRes
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.policies.PolicyDiscovery
import io.github.thiesi.chitchat.core.policies.PolicyDocumentName

/*
 * The Create form's consent line (O3b2, #429's terms; PL ruling 1a, owner-approved wording). Pure parts only: which
 * sentence applies, where its linked words sit and what "the agreement" is for #390's review mark. RegistrationForm
 * composes them.
 */

/**
 * One full sentence per published combination, in the order rules · terms · privacy (PL 1a). The line exists only when
 * rules or terms are published (PL 1b); privacy alone shows none. Each argument of [sentence] is a linked phrase, in the
 * order of [links].
 */
internal enum class ConsentCase(@StringRes val sentence: Int, val links: List<PolicyDocumentName>) {
    RULES(R.string.registration_rules_consent, listOf(PolicyDocumentName.RULES)),
    RULES_PRIVACY(R.string.registration_rules_privacy_consent, listOf(PolicyDocumentName.RULES, PolicyDocumentName.PRIVACY)),
    RULES_TERMS(R.string.registration_rules_terms_consent, listOf(PolicyDocumentName.RULES, PolicyDocumentName.TERMS)),
    RULES_TERMS_PRIVACY(R.string.registration_rules_terms_privacy_consent,
        listOf(PolicyDocumentName.RULES, PolicyDocumentName.TERMS, PolicyDocumentName.PRIVACY)),
    TERMS(R.string.registration_terms_consent, listOf(PolicyDocumentName.TERMS)),
    TERMS_PRIVACY(R.string.registration_terms_privacy_consent, listOf(PolicyDocumentName.TERMS, PolicyDocumentName.PRIVACY)),
}

/** The sentence for what [policies] publishes, or null for no line (nothing known, nothing published, or privacy only). */
internal fun consentCase(policies: PolicyDiscovery?): ConsentCase? {
    val rules = policies?.rules != null
    val terms = policies?.terms != null
    val privacy = policies?.privacy != null
    return when {
        rules && terms -> if (privacy) ConsentCase.RULES_TERMS_PRIVACY else ConsentCase.RULES_TERMS
        rules -> if (privacy) ConsentCase.RULES_PRIVACY else ConsentCase.RULES
        terms -> if (privacy) ConsentCase.TERMS_PRIVACY else ConsentCase.TERMS
        else -> null
    }
}

/** A linked phrase's place in the composed sentence: [start] inclusive, [end] exclusive. */
internal data class ConsentLink(val name: PolicyDocumentName, val start: Int, val end: Int)

internal data class ConsentSentence(val text: String, val links: List<ConsentLink>)

// The regex %(\d+)\$s: the dollar is escaped twice, for the regex and for the Kotlin string (never a template).
private val ARGUMENT = Regex("%(\\d+)\\\$s")

/**
 * Fills [template]'s `%n$s` arguments with [phrases] and records where each one landed (PL 1d), so a link never depends
 * on finding its words in the sentence: the same words appearing twice, or inside the installation's name, can't move it.
 * The text equals `String.format(template, *phrases)` for these templates (only `%n$s`, no `%%`).
 */
internal fun consentSentence(template: String, phrases: List<Pair<PolicyDocumentName, String>>): ConsentSentence {
    val text = StringBuilder()
    val links = mutableListOf<ConsentLink>()
    var from = 0
    ARGUMENT.findAll(template).forEach { match ->
        text.append(template, from, match.range.first)
        val (name, words) = phrases[match.groupValues[1].toInt() - 1]
        links += ConsentLink(name, text.length, text.length + words.length)
        text.append(words)
        from = match.range.last + 1
    }
    text.append(template, from, template.length)
    return ConsentSentence(text.toString(), links)
}

/**
 * #390 (TL and PL ruling, extended for #429 by the TL's condition 3): what "the agreement" is for the review mark: the
 * composed sentence, the published rules document's identity and version, whether a privacy link is shown, and the
 * published terms' identity and update time (terms have no version). Any change resets the mark.
 */
internal data class ConsentReviewKey(val sentence: String, val rulesUrl: String?, val rulesVersion: Int?, val privacyShown: Boolean,
    val termsUrl: String?, val termsUpdatedAt: String?)

internal fun consentReviewKey(sentence: String, case: ConsentCase, policies: PolicyDiscovery?) = ConsentReviewKey(
    sentence = sentence,
    rulesUrl = policies?.rules?.url,
    rulesVersion = policies?.rules?.version,
    privacyShown = PolicyDocumentName.PRIVACY in case.links,
    termsUrl = policies?.terms?.url,
    termsUpdatedAt = policies?.terms?.updatedAt,
)
