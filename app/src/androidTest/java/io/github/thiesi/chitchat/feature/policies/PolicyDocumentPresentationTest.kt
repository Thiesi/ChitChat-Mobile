package io.github.thiesi.chitchat.feature.policies

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.policies.DocumentLanguage
import io.github.thiesi.chitchat.core.policies.PolicyDocument
import io.github.thiesi.chitchat.core.policies.PolicyDocumentName
import io.github.thiesi.chitchat.core.policies.PolicyReads
import io.github.thiesi.chitchat.core.policies.PolicyTranslation
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.ui.LocalPinnedActions
import io.github.thiesi.chitchat.core.ui.PinnedActionSlot
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import io.github.thiesi.chitchat.testing.showContent

/**
 * The document screen (O3a2) at a real Configuration font scale, light and dark: a hosted document with every element,
 * external and not published at both sizes; the http link's dialog, loading and failure at 200%.
 */
class PolicyDocumentPresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    @After fun reset() { FontScaleTestActivity.requestedFontScale = 1f }

    @Test fun presentationLight() = presentation(dark = false)
    @Test fun presentationDark() = presentation(dark = true)
    @Test fun translationLight() = translation(dark = false)
    @Test fun translationDark() = translation(dark = true)

    /** #435: German main text first, its English translation under "English version" (long enough to reach the top). */
    private val translated = PolicyDocument.Hosted(
        "# Nutzungsbedingungen\n\n" + (1..6).joinToString("\n\n") { n ->
            "## Abschnitt $n\n\nDiese Bedingungen gelten für die Nutzung von **Example Chat**. Bitte lies sie sorgfältig, " +
                "bevor du ein Konto anlegst oder einem Raum beitrittst. Abschnitt $n regelt einen weiteren Teil der Nutzung."
        }, null, "2026-11-30T12:00:00+00:00", null, DocumentLanguage.DE,
        PolicyTranslation(DocumentLanguage.EN, "# Terms of service\n\nThese terms apply to your use of **Example Chat**.\n\n" +
            "- Read them before you create an account.\n- They apply in every room.\n\n" + (1..6).joinToString("\n\n") { n ->
                "## Section $n\n\nSection $n covers another part of using the service. Please read it carefully before you " +
                    "create an account or join a room, and ask the operator if anything is unclear."
            }))

    /**
     * #435 (PL list): top and after the jump link's tap, light and dark x default and 200%, with one metrics line per
     * section capture. The host gives the screen a pinned-action slot like ScreenContent's, so the tap scrolls it.
     */
    private fun translation(dark: Boolean) {
        val label = if (dark) "dark" else "light"
        val session = SessionState(server = (ServerAddress.parse("chat.example.test") as AddressResult.Valid).address, generation = 1)
        for ((name, fontScale) in listOf("default" to 1f, "font200" to 2f)) {
            FontScaleTestActivity.requestedFontScale = fontScale
            val model = PolicyDocumentViewModel(object : PolicyReads {
                override suspend fun policyDocument(name: PolicyDocumentName, expected: SessionState) = translated
            })
            ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
                val slot = PinnedActionSlot()
                scenario.onActivity { activity ->
                    assertEquals("A real Configuration font scale", fontScale, activity.resources.configuration.fontScale)
                    model.open(PolicyDocumentName.TERMS, session)
                    activity.showContent { ChitChatTheme(dark = dark) { Surface {
                        val scroll = rememberScrollState()
                        SideEffect { slot.scrollBy = { distance -> scroll.animateScrollBy(distance) } }
                        CompositionLocalProvider(LocalPinnedActions provides slot) {
                            Box(Modifier.fillMaxSize().testTag("policy_host").onGloballyPositioned { slot.frame = it }
                                .verticalScroll(scroll).padding(16.dp)) {
                                PolicyDocumentScreen(model, PolicyDocumentName.TERMS, "Example Chat")
                            }
                        }
                    } } }
                }
                compose.waitUntil(5_000) { model.state.value?.status is PolicyDocumentStatus.Hosted }
                compose.waitForIdle()
                val jump = compose.onNodeWithTag("policy_translation_jump")
                val heading = compose.onNodeWithTag("policy_translation_heading")
                // The section heading is a heading carrying the translation's language; the link reads the same label.
                heading.assert(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
                assertEquals("English version", wholeLocale(heading, "en"))
                assertEquals("English version", wholeLocale(jump, "en"))
                // Each part carries its own language: the main text German, the translation English.
                assertEquals("Nutzungsbedingungen", wholeLocale(compose.onNode(hasText("Nutzungsbedingungen") and
                    hasAnyAncestor(hasTestTag("policy_body"))), "de"))
                assertEquals("Terms of service", wholeLocale(compose.onNode(hasText("Terms of service") and
                    hasAnyAncestor(hasTestTag("policy_translation_body"))), "en"))
                val linkHeight = jump.getUnclippedBoundsInRoot().let { it.bottom - it.top }.value
                assertTrue("The jump link is at least 48dp ($linkHeight)", linkHeight >= 48f)
                // The binding main text comes first.
                assertTrue("The main text comes before the translation",
                    compose.onNodeWithTag("policy_body").getUnclippedBoundsInRoot().top < heading.getUnclippedBoundsInRoot().top)
                capture("policy-$label-$name-translation-top")

                jump.performClick()
                compose.waitForIdle()
                val viewportTop = compose.onNodeWithTag("policy_host").getUnclippedBoundsInRoot().top.value
                val headingTop = heading.getUnclippedBoundsInRoot().top.value - viewportTop
                val dividerGap = heading.getUnclippedBoundsInRoot().top.value -
                    compose.onNodeWithTag("policy_translation_divider", useUnmergedTree = true).getUnclippedBoundsInRoot().bottom.value
                metrics("$label-$name: link=${"%.1f".format(linkHeight)}dp headingTop=${"%.1f".format(headingTop)}dp " +
                    "dividerGap=${"%.1f".format(dividerGap)}dp")
                assertTrue("The heading is at the viewport's top ($headingTop dp)", headingTop in -0.5f..1f)
                assertEquals("24dp between the divider and the heading", 24f, dividerGap, 0.5f)
                capture("policy-$label-$name-translation-section")
            }
        }
    }

    // Positions use unclipped bounds: a node scrolled out of the viewport has clipped bounds of zero.
    /** [node]'s text, after checking one span marks all of it with [tag] (a LocaleSpan in the accessibility text). */
    private fun wholeLocale(node: androidx.compose.ui.test.SemanticsNodeInteraction, tag: String): String {
        val text = node.fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("") { it.text }
        val styles = node.fetchSemanticsNode().config[SemanticsProperties.Text].flatMap { it.spanStyles }
        assertTrue("$text carries $tag", styles.any { it.item.localeList == LocaleList(tag) && it.start == 0 && it.end == text.length })
        return text
    }

    private fun metrics(line: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-policy-presentation")
        check(folder.isDirectory || folder.mkdirs())
        java.io.File(folder, "policy-translation-metrics.txt").appendText("$line\n")
    }

    private val hosted = PolicyDocument.Hosted("""
        # Community rules

        Welcome to **Example Chat**. These rules keep the place friendly.

        ## Be kind
        - Treat everyone with respect, even when you disagree.
        - No harassment, hate speech or *threats*.
          1. A first warning
          2. Then a timeout

        ### Details
        Use `/me` for actions. <b>Raw HTML</b> stays literal, and ![an image](https://chat.example.test/x.png) is dropped.

        ## Questions
        Ask in the [help desk](https://chat.example.test/help) or write to <mailto:admin@chat.example.test>.

        Older posts live in the [old archive](http://chat.example.test/old).
    """.trimIndent(), 3, "2026-11-08T12:00:00+00:00", null)

    private fun presentation(dark: Boolean) {
        val label = if (dark) "dark" else "light"
        val session = SessionState(server = (ServerAddress.parse("chat.example.test") as AddressResult.Valid).address, generation = 1)
        for ((name, fontScale) in listOf("default" to 1f, "font200" to 2f)) {
            FontScaleTestActivity.requestedFontScale = fontScale
            for ((state, document) in listOf("hosted" to hosted, "external" to PolicyDocument.External("https://example.org/privacy"),
                "unpublished" to PolicyDocument.NotPublished)) {
                val model = PolicyDocumentViewModel(object : PolicyReads {
                    override suspend fun policyDocument(name: PolicyDocumentName, expected: SessionState) = document
                })
                ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
                    scenario.onActivity { activity ->
                        assertEquals("A real Configuration font scale", fontScale, activity.resources.configuration.fontScale)
                        model.open(PolicyDocumentName.RULES, session)
                        activity.showContent { ChitChatTheme(dark = dark) { Surface { Box(Modifier.fillMaxSize().testTag("policy_host")
                            .verticalScroll(rememberScrollState()).padding(16.dp)) {
                            PolicyDocumentScreen(model, PolicyDocumentName.RULES, "Example Chat")
                        } } } }
                    }
                    compose.waitUntil(5_000) { model.state.value?.status !is PolicyDocumentStatus.Loading }
                    capture("policy-$label-$name-$state")
                    if (state == "hosted" && fontScale == 2f) { // The http link's explicit choice: no Open button.
                        compose.onNode(hasText("old archive", substring = true) and hasAnyAncestor(hasTestTag("policy_body")))
                            .performScrollTo().performFirstLinkClick()
                        compose.onNodeWithTag("policy_link_open").assertDoesNotExist()
                        captureNode(compose.onNode(isDialog()), "policy-$label-$name-httpdialog")
                    }
                }
            }
            if (fontScale == 2f) for ((state, reads) in listOf(
                "loading" to object : PolicyReads { override suspend fun policyDocument(name: PolicyDocumentName, expected: SessionState): PolicyDocument = awaitCancellation() },
                "failed" to object : PolicyReads { override suspend fun policyDocument(name: PolicyDocumentName, expected: SessionState): PolicyDocument =
                    throw ApiFailure(FailureKind.TIMEOUT) })) {
                val model = PolicyDocumentViewModel(reads)
                ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
                    scenario.onActivity { activity ->
                        model.open(PolicyDocumentName.PRIVACY, session)
                        activity.showContent { ChitChatTheme(dark = dark) { Surface { Box(Modifier.fillMaxSize().testTag("policy_host").padding(16.dp)) {
                            PolicyDocumentScreen(model, PolicyDocumentName.PRIVACY, "Example Chat")
                        } } } }
                    }
                    if (state == "failed") compose.waitUntil(5_000) { model.state.value?.status is PolicyDocumentStatus.Failed }
                    compose.onNodeWithTag(if (state == "failed") "policy_retry" else "policy_loading").assertIsDisplayed()
                    capture("policy-$label-$name-$state")
                }
            }
        }
    }

    private fun capture(name: String) = captureNode(compose.onNodeWithTag("policy_host"), name)

    private fun captureNode(node: androidx.compose.ui.test.SemanticsNodeInteraction, name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-policy-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = node.captureToImage().asAndroidBitmap()
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }
}
