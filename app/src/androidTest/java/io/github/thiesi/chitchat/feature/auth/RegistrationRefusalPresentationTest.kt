package io.github.thiesi.chitchat.feature.auth

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.app.SettingsViewModel
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.policies.PolicyDiscovery
import io.github.thiesi.chitchat.core.policies.PolicyLink
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.settings.AppSettings
import io.github.thiesi.chitchat.core.settings.SettingsStore
import io.github.thiesi.chitchat.core.settings.ThemePreference
import io.github.thiesi.chitchat.feature.account.TestChitChatApp
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import io.github.thiesi.chitchat.testing.showContent

/**
 * #426 B for J (PL), at a real Configuration font scale: a refused username under its field (light and dark, default
 * and 200%) and the block's refusal line first above the consent line (light, default and 200%). Each after a real
 * Create tap, with the keyboard hidden and nothing focused. No network.
 * #445 (PL): register()'s own 429 first in the block, with a known wait of a few minutes and with the unknown form (light
 * and dark, default and 200%), and the moment the wait has ended: the fresh check preparing, no line (light, both scales).
 */
class RegistrationRefusalPresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    @After fun reset() { FontScaleTestActivity.requestedFontScale = 1f }
    @Volatile private var imeBottom = 0
    @Volatile private var imeTarget = 0
    private val rules = PolicyDiscovery(PolicyLink("https://chat.example.test/rules", 4, "2026-11-08T12:00:00+00:00"), null, null)

    @Test fun refusedUsername() {
        for (dark in listOf(false, true)) for ((name, scale) in listOf("default" to 1f, "font200" to 2f))
            refused(dark, name, scale, ApiFailure(FailureKind.HTTP, 409, "username_taken"), "username")
    }

    @Test fun refusedBlock() {
        for ((name, scale) in listOf("default" to 1f, "font200" to 2f))
            refused(false, name, scale, ApiFailure(FailureKind.HTTP, 400, "registration_too_fast"), "block")
    }

    @Test fun rateLimitedKnownAndUnknown() {
        for (dark in listOf(false, true)) for ((name, scale) in listOf("default" to 1f, "font200" to 2f)) {
            refused(dark, name, scale, ApiFailure(FailureKind.HTTP, 429, "rate_limited", retryAfterSeconds = 300), "block",
                captureName = "register-429-known")
            refused(dark, name, scale, ApiFailure(FailureKind.HTTP, 429, "rate_limited"), "block", captureName = "register-429-unknown")
        }
    }

    /** PL J4: the wait (1 s here) has ended and the fresh check is preparing: no line, Create not enabled. */
    @Test fun rateLimitedEnded() {
        for ((name, scale) in listOf("default" to 1f, "font200" to 2f))
            refused(false, name, scale, ApiFailure(FailureKind.HTTP, 429, "rate_limited", retryAfterSeconds = 1), "block",
                captureName = "register-429-ended", ended = true)
    }

    /** TL, PL: the same fit rule for Password and Birth date at 200% (asserted only; no capture). */
    @Test fun refusedPasswordAndBirthDateAtFont200() {
        refused(false, "font200", 2f, ApiFailure(FailureKind.HTTP, 400, "weak_password"), "password", capture = false)
        refused(false, "font200", 2f, ApiFailure(FailureKind.HTTP, 400, "invalid_birth_date"), "birth_date", capture = false)
    }

    private fun refused(dark: Boolean, name: String, fontScale: Float, failure: ApiFailure, kind: String, capture: Boolean = true,
        captureName: String? = null, ended: Boolean = false) {
        val label = if (dark) "dark" else "light"
        FontScaleTestActivity.requestedFontScale = fontScale
        val sessions = TestSessions().apply {
            registrationEnabled = true
            nextConnect = { it.copy(installationName = "The Common Room", public = it.public!!.copy(policies = rules)) }
        }
        val auth = AuthViewModel(sessions)
        val settings = SettingsViewModel(object : SettingsStore {
            override val settings = MutableStateFlow(AppSettings(server = (ServerAddress.parse("chat.example.test") as AddressResult.Valid).address,
                theme = if (dark) ThemePreference.DARK else ThemePreference.LIGHT))
            override suspend fun saveServer(server: ServerAddress?) { settings.value = settings.value.copy(server = server) }
            override suspend fun savePureBlack(enabled: Boolean) = Unit
            override suspend fun saveTheme(theme: ThemePreference) = Unit
        })
        ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertEquals("A real Configuration font scale", fontScale, activity.resources.configuration.fontScale)
                activity.showContent {
                    val bottom = WindowInsets.ime.getBottom(LocalDensity.current)
                    val target = imeTargetBottom()
                    SideEffect { imeBottom = bottom; imeTarget = target }
                    Box(Modifier.fillMaxSize().testTag("auth_host")) { TestChitChatApp(settings, auth) }
                }
            }
            compose.waitUntil(5_000) { !settings.state.value.loading }
            compose.onNodeWithTag("onboarding_create").performScrollTo().performClick()
            compose.onNodeWithTag("registration_username").performScrollTo().performTextInput("Alice")
            compose.onNodeWithTag("registration_password").performScrollTo().performTextInput("fixture-password")
            compose.onNodeWithTag("registration_confirmation").performScrollTo().performTextInput("fixture-password")
            compose.onNodeWithTag("registration_confirmation").performImeAction()
            sessions.nextRegistrationFailure = failure
            val hold = if (ended) kotlinx.coroutines.CompletableDeferred<Unit>().also { sessions.prepareHold = it } else null
            compose.onNodeWithTag("registration_submit").performClick()
            compose.waitUntil(5_000) { sessions.state.value.registrationAttempt == 1L && !sessions.state.value.busy }
            compose.waitUntil(5_000) { imeBottom == 0 && imeTarget == 0 }
            compose.waitForIdle()
            val step = "$label-$name-${captureName ?: kind}"
            if (hold != null) {
                // #445: the wait ends; the form's one fresh check is preparing (held), and the refusal is gone with it.
                compose.waitUntil(5_000) { sessions.state.value.registration == io.github.thiesi.chitchat.core.session.RegistrationPreparation.PREPARING }
                compose.waitForIdle()
                try {
                    assertTrue("$step: nothing focused", compose.onAllNodes(isFocused()).fetchSemanticsNodes().isEmpty())
                    compose.onNodeWithTag("registration_submit").assertIsNotEnabled()
                    val silent = compose.onNodeWithTag("registration_block_refusal", useUnmergedTree = true).fetchSemanticsNode()
                    assertTrue("$step: no line", silent.size.height <= 1 && SemanticsProperties.ContentDescription !in silent.config)
                    compose.onNodeWithText(InstrumentationRegistry.getInstrumentation().targetContext
                        .getString(io.github.thiesi.chitchat.R.string.preparing_registration)).assertExists()
                    assertEquals("$step: one fresh check, no second register", 1, sessions.registrations)
                    if (capture) capture("auth-$label-$name-$captureName")
                } finally { hold.complete(Unit) }
                return@use
            }
            assertTrue("$step: nothing focused", compose.onAllNodes(isFocused()).fetchSemanticsNodes().isEmpty())
            // #445: during register()'s own 429 wait there is no check, so Create isn't enabled.
            if (failure.status == 429) compose.onNodeWithTag("registration_submit").assertIsNotEnabled()
            else compose.onNodeWithTag("registration_submit").assertIsEnabled()
            val line = compose.onNodeWithTag("registration_${kind}_refusal", useUnmergedTree = true).fetchSemanticsNode()
            assertTrue("$step: the line is drawn", line.size.height > 0)
            if (kind != "block") {
                // Criterion 1 as amended (PL), unclipped (positionInRoot + size): boundsInRoot is clipped to the scroller,
                // so a field scrolled partly out of view would still look inside it (the AuthPinnedPresentationTest rule).
                // The field's Column runs from the field's top to its line's bottom. If it fits the viewport (which ends
                // above the pinned block), the field and its line are whole in view; otherwise the line is whole with its
                // bottom at the viewport's bottom.
                val viewport = unclipped(compose.onNodeWithTag("screen_viewport", useUnmergedTree = true).fetchSemanticsNode())
                val fieldNode = when (kind) {
                    "username" -> compose.onNodeWithTag("registration_username")
                    "password" -> compose.onNodeWithTag("registration_password")
                    else -> compose.onNodeWithText(InstrumentationRegistry.getInstrumentation().targetContext
                        .getString(io.github.thiesi.chitchat.R.string.add_birth_date))
                }
                if (kind != "birth_date") fieldNode.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
                val field = unclipped(fieldNode.fetchSemanticsNode())
                val drawn = unclipped(line)
                val facts = "viewport=$viewport field=$field line=$drawn"
                if (drawn.bottom - field.top <= viewport.height + 1f) assertTrue("$step: fits, field and line whole ($facts)",
                    field.top >= viewport.top - 1f && drawn.bottom <= viewport.bottom + 1f)
                else assertTrue("$step: taller than the viewport, the line whole at its bottom ($facts)",
                    drawn.top >= viewport.top - 1f && kotlin.math.abs(drawn.bottom - viewport.bottom) <= 1f)
            } else {
                val consent = unclipped(compose.onNodeWithTag("registration_rules_consent").fetchSemanticsNode())
                val root = unclipped(compose.onNodeWithTag("auth_host").fetchSemanticsNode())
                val drawn = unclipped(line)
                val facts = "line=$drawn consent=$consent root=$root"
                assertTrue("$step: first, above the consent line ($facts)", drawn.bottom <= consent.top + 1f)
                assertTrue("$step: whole on screen ($facts)", drawn.top >= root.top - 1f && drawn.bottom <= root.bottom + 1f)
                val viewport = unclipped(compose.onNodeWithTag("screen_viewport", useUnmergedTree = true).fetchSemanticsNode())
                // Pinned (outside the scroller) or in flow at 200% (PL: either is fine, nothing clipped).
                val pinned = compose.onAllNodes(androidx.compose.ui.test.hasTestTag("pinned_action")).fetchSemanticsNodes().isNotEmpty()
                if (!pinned) assertTrue("$step: in flow, the line inside the viewport ($facts viewport=$viewport)",
                    drawn.top >= viewport.top - 1f && drawn.bottom <= viewport.bottom + 1f)
            }
            if (capture) capture("auth-$label-$name-${captureName ?: "create-refused-$kind"}")
        }
    }

    private fun unclipped(node: androidx.compose.ui.semantics.SemanticsNode) =
        androidx.compose.ui.geometry.Rect(node.positionInRoot, node.size.toSize())

    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    @androidx.compose.runtime.Composable
    private fun imeTargetBottom(): Int = WindowInsets.imeAnimationTarget.getBottom(LocalDensity.current)

    private fun capture(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-auth-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = compose.onNodeWithTag("auth_host").captureToImage().asAndroidBitmap()
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }
}
