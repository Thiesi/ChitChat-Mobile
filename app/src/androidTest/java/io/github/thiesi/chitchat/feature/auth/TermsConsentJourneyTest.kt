package io.github.thiesi.chitchat.feature.auth

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.app.SettingsViewModel
import io.github.thiesi.chitchat.core.policies.PolicyDiscovery
import io.github.thiesi.chitchat.core.policies.PolicyDocument
import io.github.thiesi.chitchat.core.policies.PolicyDocumentName
import io.github.thiesi.chitchat.core.policies.PolicyLink
import io.github.thiesi.chitchat.core.policies.PolicyReads
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.settings.AppSettings
import io.github.thiesi.chitchat.core.settings.SettingsStore
import io.github.thiesi.chitchat.core.settings.ThemePreference
import io.github.thiesi.chitchat.feature.account.TestChitChatApp
import io.github.thiesi.chitchat.feature.policies.PolicyDocumentViewModel
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import io.github.thiesi.chitchat.testing.showContent

/**
 * #429's terms in the Create form's consent line (PL rulings 1a–1e, owner-approved wording; TL conditions 2–4): the six
 * sentences and the two cases without a line, link ranges from argument positions, each link opening its own document,
 * the line with terms but no rules following #275 and #390 unchanged, and a change of terms alone resetting the review
 * mark. Captures `auth-*-create-termsprivacy-block`, `auth-light-font200-create-all-block` and the two
 * `auth-light-font200-consent-*-before-first-tap` for the PL's J (taken before asserts). No network.
 */
class TermsConsentJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()
    @After fun reset() { FontScaleTestActivity.requestedFontScale = 1f }
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val density = context.resources.displayMetrics.density

    private val rules = PolicyLink("https://chat.example.test/rules", 4, "2026-11-08T12:00:00+00:00")
    private val privacy = PolicyLink("https://chat.example.test/privacy", null, "2026-11-08T12:00:00+00:00")
    private val terms = PolicyLink("https://chat.example.test/terms.php", null, "2026-11-30T12:00:00+00:00")
    private val termsPrivacy = PolicyDiscovery(null, privacy, null, terms)
    private val all = PolicyDiscovery(rules, privacy, null, terms)

    private val asked = mutableListOf<PolicyDocumentName>()
    private val documents = PolicyDocumentViewModel(object : PolicyReads {
        override suspend fun policyDocument(name: PolicyDocumentName, expected: SessionState): PolicyDocument {
            synchronized(asked) { asked += name }
            return PolicyDocument.NotPublished
        }
    })
    // Fresh for every launch (the presentation loop launches several times), as in the other presentation tests.
    private var sessions = TestSessions()
    private var auth = AuthViewModel(sessions)
    private fun settings(dark: Boolean = false) = SettingsViewModel(object : SettingsStore {
        override val settings = MutableStateFlow(AppSettings(server = (ServerAddress.parse("chat.example.test") as AddressResult.Valid).address,
            theme = if (dark) ThemePreference.DARK else ThemePreference.LIGHT))
        override suspend fun saveServer(server: ServerAddress?) { settings.value = settings.value.copy(server = server) }
        override suspend fun savePureBlack(enabled: Boolean) = Unit
        override suspend fun saveTheme(theme: ThemePreference) = Unit
    })

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun pinned() = exists("pinned_action")

    /** Opens Create on the given host size (null: full screen) with [policies] published, at [fontScale]. */
    private fun launch(policies: PolicyDiscovery, fontScale: Float, dark: Boolean = false, width: Int? = null, height: Int? = null,
        body: (ActivityScenario<FontScaleTestActivity>) -> Unit) {
        sessions = TestSessions().apply {
            registrationEnabled = true
            nextConnect = { it.copy(installationName = "The Common Room", public = it.public!!.copy(policies = policies)) }
        }
        auth = AuthViewModel(sessions)
        FontScaleTestActivity.requestedFontScale = fontScale
        val settings = settings(dark)
        val auth = auth
        ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertEquals("A real Configuration font scale", fontScale, activity.resources.configuration.fontScale)
                activity.showContent {
                    val size = if (width != null && height != null) Modifier.size(width.dp, height.dp) else Modifier.fillMaxSize()
                    // The production root always supplies the document dialog, so the linked words are real links here.
                    Box(size.testTag("consent_host")) { TestChitChatApp(settings, auth, policies = documents) }
                }
            }
            compose.waitUntil(5_000) { !settings.state.value.loading }
            compose.onNodeWithTag("onboarding_create").performScrollTo().performClick()
            compose.waitUntil(5_000) { exists("registration_username") }
            body(scenario)
        }
    }

    /** The consent line's text and its links as (tag, linked words), in sentence order. */
    private fun line(): Pair<String, List<Pair<String, String>>> {
        compose.waitForIdle()
        val text = compose.onNodeWithTag("registration_rules_consent", useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsProperties.Text].single()
        val links = text.getLinkAnnotations(0, text.length).sortedBy { it.start }
            .map { (it.item as LinkAnnotation.Clickable).tag to text.text.substring(it.start, it.end) }
        return text.text to links
    }

    private fun scrollToBlock() { if (!pinned()) compose.onNodeWithTag("registration_rules_consent").performScrollTo() }

    @Test fun presentationLight() = presentation(dark = false)
    @Test fun presentationDark() = presentation(dark = true)

    private fun presentation(dark: Boolean) {
        val label = if (dark) "dark" else "light"
        for ((name, fontScale) in listOf("default" to 1f, "font200" to 2f)) {
            val fixtures = listOf("termsprivacy" to termsPrivacy) + if (!dark && fontScale == 2f) listOf("all" to all) else emptyList()
            for ((fixture, policies) in fixtures) launch(policies, fontScale, dark) {
                // In flow (a tall line at 200%), the block is brought into view by its button; pinned, it's already there.
                if (!pinned()) compose.onNodeWithTag("registration_submit").performScrollTo()
                compose.onNodeWithTag("registration_rules_consent").assertExists()
                capture("auth-$label-$name-create-$fixture-block")
                val (_, links) = line()
                val expected = if (fixture == "all") listOf("registration_rules_link", "registration_terms_link", "registration_privacy_link")
                    else listOf("registration_terms_link", "registration_privacy_link")
                assertEquals("$label $name $fixture: links in sentence order", expected, links.map { it.first })
            }
        }
    }

    /**
     * PL 1a's six sentences, exactly as the owner approved them, and no line for privacy alone or nothing (the 8 cases).
     * PL 1d: each link covers its own words, found by argument position; their names carry "terms of service" and
     * "privacy policy".
     */
    @Test fun everyCombinationShowsItsSentenceWithLinksOnItsOwnWords() = launch(PolicyDiscovery(rules, null, null), 1f) {
        val x = "The Common Room"
        val cases = listOf(
            PolicyDiscovery(rules, null, null, null) to ("By creating an account, you agree to $x's rules." to
                listOf("registration_rules_link" to "$x's rules")),
            PolicyDiscovery(rules, privacy, null, null) to ("By creating an account, you agree to $x's rules and acknowledge its privacy policy." to
                listOf("registration_rules_link" to "$x's rules", "registration_privacy_link" to "privacy policy")),
            PolicyDiscovery(rules, null, null, terms) to ("By creating an account, you agree to $x's rules and terms of service." to
                listOf("registration_rules_link" to "$x's rules", "registration_terms_link" to "terms of service")),
            all to ("By creating an account, you agree to $x's rules and terms of service, and acknowledge its privacy policy." to
                listOf("registration_rules_link" to "$x's rules", "registration_terms_link" to "terms of service",
                    "registration_privacy_link" to "privacy policy")),
            PolicyDiscovery(null, null, null, terms) to ("By creating an account, you agree to $x's terms of service." to
                listOf("registration_terms_link" to "$x's terms of service")),
            termsPrivacy to ("By creating an account, you agree to $x's terms of service and acknowledge its privacy policy." to
                listOf("registration_terms_link" to "$x's terms of service", "registration_privacy_link" to "privacy policy")),
            PolicyDiscovery(null, privacy, null, null) to null,
            PolicyDiscovery(null, null, null, null) to null,
        )
        for ((policies, expected) in cases) {
            val current = sessions.state.value
            sessions.state.value = current.copy(public = current.public!!.copy(policies = policies))
            compose.waitForIdle()
            if (expected == null) {
                assertTrue("$policies: no line", !exists("registration_rules_consent"))
                continue
            }
            scrollToBlock()
            val (text, links) = line()
            assertEquals("$policies: the sentence", expected.first, text)
            assertEquals("$policies: each link on its own words", expected.second, links)
            links.forEach { (tag, words) ->
                when (tag) {
                    "registration_terms_link" -> assertTrue(words, words.contains("terms of service"))
                    "registration_privacy_link" -> assertTrue(words, words.contains("privacy policy"))
                }
            }
        }
        // A name containing the linked words can't move a link (PL 1d, the latent indexOf bug).
        val current = sessions.state.value
        sessions.state.value = current.copy(installationName = "Terms of service", public = current.public!!.copy(policies = all))
        compose.waitForIdle()
        scrollToBlock()
        val (text, links) = line()
        assertEquals("By creating an account, you agree to Terms of service's rules and terms of service, and acknowledge its privacy policy.", text)
        assertEquals(listOf("registration_rules_link" to "Terms of service's rules", "registration_terms_link" to "terms of service",
            "registration_privacy_link" to "privacy policy"), links)
    }

    /** Each link opens its own document over the form; terms show the bar title "Terms of service" (PL 1e). */
    @Test fun eachLinkOpensItsOwnDocument() = launch(all, 1f) {
        for ((tag, document, bar) in listOf(
            Triple("registration_terms_link", PolicyDocumentName.TERMS, R.string.policy_terms_bar),
            Triple("registration_privacy_link", PolicyDocumentName.PRIVACY, R.string.policy_privacy_bar),
            Triple("registration_rules_link", PolicyDocumentName.RULES, R.string.policy_rules_bar))) {
            scrollToBlock()
            synchronized(asked) { asked.clear() }
            compose.onNodeWithTag("registration_rules_consent").performFirstLinkClick { range -> (range.item as? LinkAnnotation.Clickable)?.tag == tag }
            compose.waitUntil(5_000) { exists("policy_not_published") }
            compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, context.getString(bar))).assertExists()
            assertEquals("$tag reads its own document", listOf(document), synchronized(asked) { asked.toList() })
            compose.onNodeWithTag("policy_document_dialog_back").performClick()
            compose.waitUntil(5_000) { !exists("policy_document_dialog") }
        }
    }

    // #390 at 200% in a 320×260 dp window (ConsentLineReviewJourneyTest's geometry): the line is taller than the viewport
    // can show with Create.

    private fun fill() {
        compose.onNodeWithTag("registration_username").performScrollTo().performTextInput("Alice")
        compose.onNodeWithTag("registration_password").performScrollTo().performTextInput("fixture-password")
        compose.onNodeWithTag("registration_confirmation").performScrollTo().performTextInput("fixture-password")
        compose.onNodeWithTag("registration_confirmation").performImeAction()
        compose.waitUntil(5_000) { exists("registration_submit") }
        assertTrue("The block is in flow on this window", !pinned())
    }

    private fun tapCreate() {
        compose.onNodeWithTag("registration_submit").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    /** The line's top, bottom and the viewport height, from screen_viewport's layout coordinates (#372, as in #390's test). */
    private fun place(): Triple<Float, Float, Float> {
        compose.waitForIdle()
        val viewport = compose.onNodeWithTag("screen_viewport", useUnmergedTree = true).fetchSemanticsNode()
        val range = viewport.config[SemanticsProperties.VerticalScrollAxisRange]
        val content = viewport.layoutInfo.coordinates
        val pad = 24f * density
        val line = compose.onNodeWithTag("registration_rules_consent", useUnmergedTree = true).fetchSemanticsNode().layoutInfo.coordinates
        val top = pad + content.localPositionOf(line, Offset.Zero).y - range.value()
        return Triple(top, top + line.size.height, content.size.height + 2 * pad - range.maxValue())
    }

    private fun assertBroughtTop(why: String, announced: Int) {
        val (top, bottom, viewport) = place()
        assertTrue("$why: can't fit (line ${bottom - top} + 60dp > viewport $viewport)", bottom - top + 60f * density > viewport)
        assertEquals("$why: the line's top 8dp under the viewport's top (line $top..$bottom, viewport $viewport)", 8f * density, top, 1f)
        assertEquals("$why: not submitted", 0, sessions.registrations)
        assertEquals("$why: announced", announced, compose.onAllNodesWithTag("registration_review_announcement").fetchSemanticsNodes().size)
    }

    @Test fun termsAndPrivacyWithoutRulesFollowTheReviewRuleThenSubmit() =
        launch(termsPrivacy, 2f, width = 320, height = 260) {
            fill()
            capture("auth-light-font200-consent-termsprivacy-before-first-tap")
            tapCreate()
            assertBroughtTop("First tap", announced = 1)
            compose.onNodeWithTag("registration_submit").performScrollTo()
            tapCreate()
            compose.waitUntil(5_000) { sessions.registrations == 1 }
            assertEquals("A later tap submits, once", 1, sessions.registrations)
        }

    @Test fun allThreeDocumentsFollowTheReviewRule() = launch(all, 2f, width = 320, height = 260) {
        fill()
        capture("auth-light-font200-consent-all-before-first-tap")
        tapCreate()
        assertBroughtTop("First tap", announced = 1)
    }

    /** Terms alone (no rules, no privacy) still give the line, and #390's rule applies to it. */
    @Test fun termsAloneShowTheLineAndFollowTheReviewRule() = launch(PolicyDiscovery(null, null, null, terms), 2f, width = 320, height = 260) {
        fill()
        compose.onNodeWithTag("registration_rules_consent").assertExists()
        // Longer than the rules-only line, which #390's test already measures as too tall for this window.
        tapCreate()
        assertBroughtTop("First tap", announced = 1)
        compose.onNodeWithTag("registration_submit").performScrollTo()
        tapCreate()
        compose.waitUntil(5_000) { sessions.registrations == 1 }
    }

    /** TL condition 3: a change of the published terms alone (same sentence) resets the review mark. */
    @Test fun aChangeOfTermsAloneResetsTheReview() = launch(termsPrivacy, 2f, width = 320, height = 260) {
        fill()
        tapCreate()
        assertBroughtTop("First tap", announced = 1)
        val current = sessions.state.value
        sessions.state.value = current.copy(public = current.public!!.copy(policies =
            termsPrivacy.copy(terms = terms.copy(updatedAt = "2026-12-01T09:00:00+00:00"))))
        compose.waitForIdle()
        tapCreate()
        assertBroughtTop("After the terms changed, the next tap brings again", announced = 1)
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(context.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-auth-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = compose.onNodeWithTag("consent_host").captureToImage().asAndroidBitmap()
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }
}
