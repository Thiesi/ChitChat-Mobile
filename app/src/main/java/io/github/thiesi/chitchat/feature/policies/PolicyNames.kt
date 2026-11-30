package io.github.thiesi.chitchat.feature.policies

import androidx.annotation.StringRes
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.policies.PolicyDocumentName

/** The document's bar title: "Rules", "Privacy policy" or "Terms of service" (PL 1e). */
@StringRes
internal fun policyBarTitle(name: PolicyDocumentName): Int = when (name) {
    PolicyDocumentName.RULES -> R.string.policy_rules_bar
    PolicyDocumentName.PRIVACY -> R.string.policy_privacy_bar
    PolicyDocumentName.TERMS -> R.string.policy_terms_bar
}

/** The document's title with the installation: "{X}'s rules", "{X}'s privacy policy", "{X}'s terms of service". */
@StringRes
internal fun policyTitle(name: PolicyDocumentName): Int = when (name) {
    PolicyDocumentName.RULES -> R.string.policy_rules_title
    PolicyDocumentName.PRIVACY -> R.string.policy_privacy_title
    PolicyDocumentName.TERMS -> R.string.policy_terms_title
}
