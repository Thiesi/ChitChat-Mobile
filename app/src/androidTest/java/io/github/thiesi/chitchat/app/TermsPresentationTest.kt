package io.github.thiesi.chitchat.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.network.Lockdown
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.policies.PolicyDiscovery
import io.github.thiesi.chitchat.core.policies.PolicyDocument
import io.github.thiesi.chitchat.core.policies.PolicyDocumentName
import io.github.thiesi.chitchat.core.policies.PolicyLink
import io.github.thiesi.chitchat.core.policies.PolicyReads
import io.github.thiesi.chitchat.core.policies.RulesAcceptResult
import io.github.thiesi.chitchat.core.policies.RulesOperations
import io.github.thiesi.chitchat.core.policies.RulesStatus
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.PublicSession
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.settings.AppSettings
import io.github.thiesi.chitchat.core.settings.GuidelinesAcceptance
import io.github.thiesi.chitchat.core.settings.GuidelinesAcceptanceStore
import io.github.thiesi.chitchat.core.settings.SettingsStore
import io.github.thiesi.chitchat.core.settings.ThemePreference
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.ui.noBreakDate
import io.github.thiesi.chitchat.feature.account.TestChitChatApp
import io.github.thiesi.chitchat.feature.auth.AuthViewModel
import io.github.thiesi.chitchat.feature.auth.TestSessions
import io.github.thiesi.chitchat.feature.policies.GuidelinesViewModel
import io.github.thiesi.chitchat.feature.policies.PolicyDocumentStatus
import io.github.thiesi.chitchat.feature.policies.PolicyDocumentViewModel
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.OffsetDateTime
import io.github.thiesi.chitchat.testing.showContent

/**
 * #429's terms outside the Create form (PL rulings 1e and 2; TL condition 4): the terms row on Server found and in You →
 * About (privacy, rules, terms, then the legal notice), each a separate 48dp target with the 24dp corner cap; none on
 * "Before you chat"; the hosted terms document (version 0 on the wire) with its bar, title and "Updated {date}" caption
 * only. Captures `onboarding-*-found-{termsprivacy,all}`, `you-*-about-{termsprivacy,all}` and
 * `policy-light-*-terms-hosted` for the PL's J (taken before asserts). No network.
 */
class TermsPresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    @After fun reset() { FontScaleTestActivity.requestedFontScale = 1f }
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private val server = (ServerAddress.parse("chat.example.test") as AddressResult.Valid).address
    private val rules = PolicyLink("https://chat.example.test/rules", 4, "2026-11-08T12:00:00+00:00")
    private val privacy = PolicyLink("https://chat.example.test/privacy", null, "2026-11-08T12:00:00+00:00")
    private val terms = PolicyLink("https://chat.example.test/terms.php", null, "2026-11-30T12:00:00+00:00")
    private val legal = PolicyLink("https://chat.example.test/legal-notice.php", null, null)
    // Neither known server publishes rules (PL): terms and privacy first, then all three.
    private val fixtures = mapOf("termsprivacy" to PolicyDiscovery(null, privacy, legal, terms), "all" to PolicyDiscovery(rules, privacy, legal, terms))
    private val scales = listOf("default" to 1f, "font200" to 2f)

    private val termsMarkdown = """
        # Terms of service

        By using **The Common Room** you accept these terms.

        ## Your account
        - Keep your password to yourself.
        - One account per person.

        Questions go to the [help desk](https://chat.example.test/help).
    """.trimIndent()

    /** #435: the translation, long enough that its heading can scroll to the dialog's top at both sizes. */
    private val translationMarkdown = "# Terms of service\n\nThese terms apply when you use **The Common Room**.\n\n" +
        (1..6).joinToString("\n\n") { n ->
            "## Section $n\n\nSection $n covers another part of using the service. Please read it carefully before you " +
                "create an account or join a room, and ask the operator if anything is unclear."
        }

    /**
     * The hosted terms as the merged show.php sends them (policies.md at ChitChat 596169b): version 0, `lang` and a
     * non-null `translation`, decoded by the production `policyDocumentReply`, so the captures render a real version-0
     * decode (TL ruling on the PL's finding). #435: the main text is marked German and the translation follows it under
     * "English version", reached by the jump link under the caption.
     */
    private val hostedTerms = io.github.thiesi.chitchat.core.network.policyDocumentReply("""{"document":{"source":"hosted",
        "url":"https://chat.example.test/terms.php","html":"<h2>Terms of service</h2>\n",
        "markdown":${kotlinx.serialization.json.JsonPrimitive(termsMarkdown)},"lang":"de",
        "translation":{"lang":"en","html":"<h3>Terms of service</h3>\n","markdown":${kotlinx.serialization.json.JsonPrimitive(translationMarkdown)}},
        "version":0,"updated_at":"2026-11-30T12:00:00+00:00","change_summary":null}}""")

    private val asked = mutableListOf<PolicyDocumentName>()
    private fun documents(document: PolicyDocument = PolicyDocument.NotPublished) = PolicyDocumentViewModel(object : PolicyReads {
        override suspend fun policyDocument(name: PolicyDocumentName, expected: SessionState): PolicyDocument {
            synchronized(asked) { asked += name }
            return document
        }
    })

    private fun launch(fontScale: Float, content: @androidx.compose.runtime.Composable () -> Unit): ActivityScenario<FontScaleTestActivity> {
        FontScaleTestActivity.requestedFontScale = fontScale
        val scenario = ActivityScenario.launch(FontScaleTestActivity::class.java)
        scenario.onActivity { activity ->
            assertEquals("A real Configuration font scale", fontScale, activity.resources.configuration.fontScale)
            activity.showContent { content() }
        }
        return scenario
    }

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    /** The rows in [tags] are in this order top to bottom, never overlap, and each is a 48dp target or more (PL's J point). */
    private fun assertSeparateRows(tags: List<String>, why: String) {
        val min = 48f * context.resources.displayMetrics.density - 0.5f
        tags.forEach { tag ->
            val touch = compose.onNodeWithTag(tag).fetchSemanticsNode().touchBoundsInRoot
            assertTrue("$why: $tag is a 48dp target (${touch.width}x${touch.height}px)", touch.width >= min && touch.height >= min)
        }
        tags.zipWithNext().forEach { (upper, lower) ->
            assertTrue("$why: $upper above $lower, not overlapping (${bounds(upper)}, ${bounds(lower)})", bounds(upper).bottom <= bounds(lower).top + 0.5f)
        }
    }

    /** Server found: privacy, rules, terms (PL 2), through the real onboarding flow; the terms row opens the terms route. */
    @Test fun serverFoundShowsTheTermsRowAfterPrivacyAndRules() {
        for (dark in listOf(false, true)) for ((name, fontScale) in scales) for ((fixture, policies) in fixtures) {
            if (fixture == "all" && (dark || fontScale == 1f)) continue
            val label = if (dark) "dark" else "light"
            val sessions = TestSessions().apply {
                registrationEnabled = true
                nextConnect = { it.copy(installationName = "The Common Room", public = it.public!!.copy(policies = policies)) }
            }
            val settings = SettingsViewModel(object : SettingsStore {
                override val settings = MutableStateFlow(AppSettings(theme = if (dark) ThemePreference.DARK else ThemePreference.LIGHT))
                override suspend fun saveServer(server: ServerAddress?) { settings.value = settings.value.copy(server = server) }
                override suspend fun savePureBlack(enabled: Boolean) = Unit
                override suspend fun saveTheme(theme: ThemePreference) = Unit
            })
            val auth = AuthViewModel(sessions)
            val documents = documents()
            launch(fontScale) { Box(Modifier.fillMaxSize().testTag("onboarding_host")) { TestChitChatApp(settings, auth, policies = documents) } }.use {
                compose.waitUntil(5_000) { !settings.state.value.loading }
                compose.onNodeWithTag("onboarding_welcome_start").performScrollTo().performClick()
                compose.onNodeWithTag("onboarding_server_input").performTextReplacement("chat.example.test")
                Espresso.closeSoftKeyboard()
                compose.onNodeWithTag("onboarding_continue").performScrollTo().performClick()
                compose.onNodeWithTag("onboarding_terms").performScrollTo().assertIsDisplayed()
                capture("ccm-onboarding-presentation", "onboarding-$label-$name-found-$fixture", "onboarding_host")
                val rows = if (fixture == "all") listOf("onboarding_privacy_policy", "onboarding_rules", "onboarding_terms")
                    else listOf("onboarding_privacy_policy", "onboarding_terms")
                assertTrue("$fixture: no rules row without rules", fixture == "all" || !exists("onboarding_rules"))
                assertSeparateRows(rows, "Server found $label $name $fixture")
                assertEquals(context.getString(R.string.policy_terms_title, "The Common Room"), text("onboarding_terms"))
                if (!dark && fontScale == 1f) {
                    synchronized(asked) { asked.clear() }
                    compose.onNodeWithTag("onboarding_terms").performClick()
                    compose.waitUntil(5_000) { exists("policy_not_published") }
                    assertEquals("The terms row reads the terms", listOf(PolicyDocumentName.TERMS), synchronized(asked) { asked.toList() })
                    compose.onNode(hasText(context.getString(R.string.policy_terms_title, "The Common Room"))).assertExists()
                }
            }
        }
    }

    private val store = object : GuidelinesAcceptanceStore {
        override val accepted = MutableStateFlow<Set<GuidelinesAcceptance>>(emptySet())
        override suspend fun record(acceptance: GuidelinesAcceptance) = Unit
        override suspend fun forgetServer(origin: String) = Unit
    }
    private fun rulesOperations(state: SessionState) = object : RulesOperations {
        override val state = MutableStateFlow(state)
        override suspend fun acceptRules(version: Int, expected: SessionState) = RulesAcceptResult.Outdated
        override suspend fun refresh() = Unit
    }
    private fun signedIn(policies: PolicyDiscovery) = SessionState(server = server, generation = 1, phase = SessionPhase.AUTHENTICATED,
        user = SessionUser(7, "Viewer", listOf("member"), 1, false), installationName = "The Common Room",
        public = PublicSession(true, emptyList(), Lockdown(false), policies = policies),
        rules = if (policies.rules != null) RulesStatus(1, null, true) else null)

    /** You → About: privacy, rules, terms, then the legal notice (PL 2). */
    @Test fun aboutShowsTheTermsRowBeforeTheLegalNotice() {
        for (dark in listOf(false, true)) for ((name, fontScale) in scales) for ((fixture, policies) in fixtures) {
            if (fixture == "all" && (dark || fontScale == 1f)) continue
            val label = if (dark) "dark" else "light"
            val current = signedIn(policies)
            val auth = AuthViewModel(TestSessions()) // Outside composition (lint).
            val opened = mutableListOf<PolicyDocumentName>()
            launch(fontScale) {
                ChitChatTheme(dark = dark) { androidx.compose.material3.Surface(Modifier.fillMaxSize(),
                    color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
                        YouScreen(current, auth, server.value, pushAvailable = false, onNotifications = {},
                            onAppearance = {}, onAccount = {}, onChangeServer = {}, onLicences = {}, onPolicy = { opened += it })
                    }
                } }
            }.use {
                compose.onNodeWithTag("you_about").performScrollTo()
                compose.onNodeWithTag("you_legal_notice").performScrollTo()
                capture("ccm-you-presentation", "you-$label-$name-about-$fixture", "you_about")
                val rows = (if (fixture == "all") listOf("you_privacy_policy", "you_rules", "you_terms") else listOf("you_privacy_policy", "you_terms")) +
                    "you_legal_notice"
                assertSeparateRows(rows, "About $label $name $fixture")
                if (!dark && fontScale == 1f) {
                    compose.onNodeWithTag("you_terms").performClick()
                    compose.runOnIdle { assertEquals(listOf(PolicyDocumentName.TERMS), opened.toList()) }
                }
            }
        }
    }

    /** "Before you chat" stays as it is with terms published: no terms row, no terms text (PL 2). */
    @Test fun beforeYouChatShowsNoTerms() {
        val current = signedIn(fixtures.getValue("all"))
        val model = GuidelinesViewModel(rulesOperations(current), store)
        launch(1f) { ChitChatTheme(dark = false) { Box(Modifier.fillMaxSize()) { GuidelinesScreen(current, server.value, model, documents = null, onSignOut = {}) } } }.use {
            compose.onNodeWithTag("guidelines_rules_row").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("guidelines_privacy_row").assertExists()
            assertTrue("No terms row", compose.onAllNodes(hasText("terms of service", substring = true, ignoreCase = true))
                .fetchSemanticsNodes().isEmpty())
        }
    }

    /**
     * The hosted terms document over a form (PL 1e): bar "Terms of service", title "{X}'s terms of service" and the caption
     * "Updated {date}" only. The read had version 0 on the wire, which decodes to none: still Hosted, never NotPublished.
     */
    @Test fun hostedTermsShowTheirBarTitleAndTheUpdatedCaptionOnly() {
        val signedOut = SessionState(server = server, generation = 1, phase = SessionPhase.ANONYMOUS, installationName = "The Common Room",
            public = PublicSession(true, emptyList(), Lockdown(false), policies = fixtures.getValue("termsprivacy")))
        // The fixture is the version-0 decode: Hosted, with no version, its language and its translation (#435).
        assertEquals(PolicyDocument.Hosted(termsMarkdown, null, "2026-11-30T12:00:00+00:00", null,
            io.github.thiesi.chitchat.core.policies.DocumentLanguage.DE,
            io.github.thiesi.chitchat.core.policies.PolicyTranslation(io.github.thiesi.chitchat.core.policies.DocumentLanguage.EN,
                translationMarkdown)), hostedTerms)
        for ((name, fontScale) in scales) {
            val documents = documents(hostedTerms)
            launch(fontScale) { ChitChatTheme(dark = false) {
                PolicyDocumentDialog(documents, PolicyDocumentName.TERMS, signedOut, server.value) {}
            } }.use {
                compose.waitUntil(5_000) { documents.state.value?.status is PolicyDocumentStatus.Hosted }
                compose.onNodeWithTag("policy_caption").assertIsDisplayed()
                captureNode(compose.onNode(isDialog()), "ccm-policy-presentation", "policy-light-$name-terms-hosted")
                compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, context.getString(R.string.policy_terms_bar))).assertExists()
                compose.onNode(hasText(context.getString(R.string.policy_terms_title, "The Common Room"))).assertExists()
                // The caption shows the date whole, with no-break spaces (#400).
                val date = noBreakDate(OffsetDateTime.parse("2026-11-30T12:00:00+00:00"))
                assertEquals("Updated only, no version", context.getString(R.string.policy_updated, date), text("policy_caption"))
                assertTrue("Not NotPublished", !exists("policy_not_published"))
                compose.onNodeWithTag("policy_body").assertExists()
                // #435 (TL): on the consent path the translation shows after the main text: the divider, the section heading
                // (a heading in English) and the translation's text, the main text marked German.
                val heading = compose.onNodeWithTag("policy_translation_heading")
                heading.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
                assertEquals("English version", localeText(heading, "en"))
                localeText(compose.onNode(hasText("Terms of service") and hasAnyAncestor(hasTestTag("policy_translation_body"))), "en")
                val mainBody = compose.onNodeWithTag("policy_body").getUnclippedBoundsInRoot()
                val divider = compose.onNodeWithTag("policy_translation_divider", useUnmergedTree = true).getUnclippedBoundsInRoot()
                assertTrue("The main text, then the divider, then the heading", mainBody.bottom <= divider.top &&
                    divider.bottom <= heading.getUnclippedBoundsInRoot().top)
                assertTrue("The translation's text follows its heading",
                    heading.getUnclippedBoundsInRoot().bottom <= compose.onNodeWithTag("policy_translation_body").getUnclippedBoundsInRoot().top)
                compose.onAllNodes(hasAnyAncestor(hasTestTag("policy_body")) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
                    .fetchSemanticsNodes().forEach { node ->
                        val all = node.config[SemanticsProperties.Text].joinToString("") { it.text }
                        assertTrue("$all is marked German", node.config[SemanticsProperties.Text].flatMap { it.spanStyles }.any {
                            it.item.localeList == androidx.compose.ui.text.intl.LocaleList("de") && it.start == 0 && it.end == all.length })
                    }
                // In the dialog's own scroller too, the jump link scrolls the translation's heading to the top (PL list).
                val linkHeight = compose.onNodeWithTag("policy_translation_jump").getUnclippedBoundsInRoot().let { it.bottom - it.top }.value
                compose.onNodeWithTag("policy_translation_jump").performClick()
                compose.waitForIdle()
                val headingTop = heading.getUnclippedBoundsInRoot().top.value -
                    compose.onNodeWithTag("policy_document_pane_scroller").getUnclippedBoundsInRoot().top.value
                val dividerGap = heading.getUnclippedBoundsInRoot().top.value -
                    compose.onNodeWithTag("policy_translation_divider", useUnmergedTree = true).getUnclippedBoundsInRoot().bottom.value
                translationMetrics("terms-light-$name: link=${"%.1f".format(linkHeight)}dp headingTop=${"%.1f".format(headingTop)}dp " +
                    "dividerGap=${"%.1f".format(dividerGap)}dp")
                assertTrue("The jump link is at least 48dp ($linkHeight)", linkHeight >= 48f)
                assertTrue("The heading is at the scroller's top ($headingTop dp)", headingTop in -0.5f..1f)
                assertEquals("24dp between the divider and the heading", 24f, dividerGap, 0.5f)
                heading.assertIsDisplayed()
                captureNode(compose.onNode(isDialog()), "ccm-policy-presentation", "policy-light-$name-terms-translation-section")
            }
        }
    }

    /** [node]'s text, after checking one span marks all of it with [tag] (a LocaleSpan in the accessibility text). */
    private fun localeText(node: SemanticsNodeInteraction, tag: String): String {
        val texts = node.fetchSemanticsNode().config[SemanticsProperties.Text]
        val all = texts.joinToString("") { it.text }
        assertTrue("$all carries $tag", texts.flatMap { it.spanStyles }.any {
            it.item.localeList == androidx.compose.ui.text.intl.LocaleList(tag) && it.start == 0 && it.end == all.length })
        return all
    }

    /** #435: the dialog's section captures' metrics, beside PolicyDocumentPresentationTest's in the same file. */
    private fun translationMetrics(line: String) {
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(context.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-policy-presentation")
        check(folder.isDirectory || folder.mkdirs())
        java.io.File(folder, "policy-translation-metrics.txt").appendText("$line\n")
    }

    private fun text(tag: String) =
        compose.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }

    private fun capture(folder: String, name: String, tag: String) = captureNode(compose.onNodeWithTag(tag), folder, name)

    private fun captureNode(node: SemanticsNodeInteraction, folderName: String, name: String) {
        compose.waitForIdle()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(context.getExternalFilesDir(null))
        val folder = java.io.File(output, folderName)
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = node.captureToImage().asAndroidBitmap()
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }
}
