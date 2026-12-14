package io.github.thiesi.chitchat.feature.auth

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.app.SettingsViewModel
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.server.AddressResult
import io.github.thiesi.chitchat.core.server.ServerAddress
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.settings.AppSettings
import io.github.thiesi.chitchat.core.settings.SettingsStore
import io.github.thiesi.chitchat.core.settings.ThemePreference
import io.github.thiesi.chitchat.feature.account.TestChitChatApp
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.showContent
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * #436 T2 for J, at a real Configuration font scale, through the real root (keyboard down): the pending sign-in's
 * authenticator view (light and dark, default and 200%), and in light switched to a recovery code, after a wrong code and
 * after the authenticator answered unavailable (default and 200%). Collected into `auth-presentation`. No network.
 */
class AuthMfaPresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    @After fun reset() { FontScaleTestActivity.requestedFontScale = 1f }
    private lateinit var sessions: TestSessions
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun authenticatorLight() = authenticator(dark = false)
    @Test fun authenticatorDark() = authenticator(dark = true)

    private fun authenticator(dark: Boolean) {
        val label = if (dark) "dark" else "light"
        for ((name, fontScale) in listOf("default" to 1f, "font200" to 2f)) scene(dark, fontScale) {
            compose.onNodeWithText(context.getString(R.string.mfa_totp_explanation)).assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.authenticator_code)).assertExists()
            // PL, TL: at 200% scrolled to the switch, so the field, Continue and the switch's label are in the frame (J1).
            if (name == "font200") compose.onNodeWithTag("mfa_switch_recovery").performScrollTo().assertIsDisplayed()
            capture("auth-$label-$name-mfa-totp")
        }
    }

    @Test fun switchedToARecoveryCode() {
        for ((name, fontScale) in listOf("default" to 1f, "font200" to 2f)) scene(false, fontScale) {
            compose.onNodeWithTag("mfa_switch_recovery").performScrollTo().performClick()
            compose.waitUntil(5_000) { exists("mfa_switch_authenticator") }
            compose.onNodeWithText(context.getString(R.string.mfa_recovery_explanation)).performScrollTo().assertIsDisplayed()
            if (name == "font200") // PL, TL: J1 at 200%; default stays as it is.
                compose.onNodeWithTag("mfa_switch_authenticator").performScrollTo().assertIsDisplayed()
            capture("auth-light-$name-mfa-totp-switched")
        }
    }

    @Test fun aWrongCode() {
        for ((name, fontScale) in listOf("default" to 1f, "font200" to 2f)) scene(false, fontScale) {
            sessions.nextTotp = { it.copy(error = ApiFailure(FailureKind.HTTP, 403, "invalid_totp")) }
            submitCode()
            compose.onNodeWithText(context.getString(R.string.invalid_totp)).performScrollTo().assertIsDisplayed()
            assertEquals("The field cleared", "", fieldText())
            capture("auth-light-$name-mfa-totp-invalid")
        }
    }

    @Test fun theAuthenticatorUnavailable() {
        for ((name, fontScale) in listOf("default" to 1f, "font200" to 2f)) scene(false, fontScale) {
            sessions.nextTotp = { it.copy(error = ApiFailure(FailureKind.HTTP, 503, "totp_unavailable"),
                pendingMfa = it.pendingMfa?.copy(totpUnavailable = true)) }
            submitCode()
            compose.onNodeWithText(context.getString(R.string.totp_unavailable_use_recovery, installationOf(sessions.state.value)))
                .performScrollTo().assertIsDisplayed()
            // The recovery view, with no way back to the authenticator in this pending sign-in.
            compose.onNodeWithTag("mfa_switch_authenticator").assertDoesNotExist()
            compose.onNodeWithText(context.getString(R.string.mfa_recovery_explanation)).assertExists()
            capture("auth-light-$name-mfa-totp-unavailable")
        }
    }

    /** Passkeys (docs/milestones/passkeys.md): first without an authenticator, beside the code with one. */
    @Test fun passkeyLight() = passkey(dark = false)
    @Test fun passkeyDark() = passkey(dark = true)

    private fun passkey(dark: Boolean) {
        val label = if (dark) "dark" else "light"
        for ((name, fontScale) in listOf("default" to 1f, "font200" to 2f)) scene(dark, fontScale, setOf("recovery_code"), "mfa_passkey") {
            compose.onNodeWithText(context.getString(R.string.mfa_passkey_explanation)).assertExists()
            compose.onNodeWithTag("mfa_code").assertDoesNotExist()
            compose.onNodeWithTag("mfa_passkey").performScrollTo().assertIsDisplayed()
            capture("auth-$label-$name-mfa-passkey")
            sessions.nextPasskey = { it.copy(error = ApiFailure(FailureKind.HTTP, code = "passkey_cancelled")) }
            compose.onNodeWithTag("mfa_passkey").performClick()
            compose.waitUntil(5_000) { sessions.passkeys == 1 && sessions.state.value.error != null }
            compose.onNodeWithText(context.getString(R.string.passkey_cancelled)).performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("mfa_switch_recovery").performScrollTo().performClick()
            compose.waitUntil(5_000) { exists("mfa_code") }
            compose.onNodeWithText(context.getString(R.string.mfa_recovery_only_explanation)).assertExists()
            // The account has none after all: it isn't offered again, and the codes stay.
            sessions.nextPasskey = { it.copy(error = ApiFailure(FailureKind.HTTP, 409, "passkey_not_configured"),
                pendingMfa = it.pendingMfa?.copy(passkeyOffered = false)) }
            compose.onNodeWithTag("passkey_instead").performScrollTo().performClick()
            compose.waitUntil(5_000) { !exists("passkey_instead") }
            compose.onNodeWithTag("mfa_code").assertExists()
            assertEquals(2, sessions.passkeys)
        }
        scene(dark, 1f, passkeys = true) {
            compose.onNodeWithTag("mfa_switch_recovery").assertExists()
            compose.onNodeWithTag("passkey_instead").performScrollTo().performClick()
            compose.waitUntil(5_000) { sessions.state.value.phase == SessionPhase.AUTHENTICATED }
        }
    }

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun fieldText(): String = compose.onNodeWithTag("mfa_code").fetchSemanticsNode().config
        .getOrNull(androidx.compose.ui.semantics.SemanticsProperties.EditableText)?.text.orEmpty()

    /** Enters a fixture code by semantics (no keyboard in a capture fixture, #294) and taps Continue once. */
    private fun submitCode() {
        compose.onNodeWithTag("mfa_code").performScrollTo().performTextReplacement("012345")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("mfa_submit").performScrollTo().performClick()
        compose.waitUntil(5_000) { sessions.totps == 1 && !sessions.state.value.busy }
        compose.waitForIdle()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private val noKeyboard = PlatformTextInputInterceptor { _, _ -> awaitCancellation() }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dark: Boolean, fontScale: Float, methods: Set<String> = setOf("recovery_code", "totp"), ready: String = "mfa_code",
        passkeys: Boolean = ready == "mfa_passkey", drive: () -> Unit) {
        FontScaleTestActivity.requestedFontScale = fontScale
        sessions = TestSessions().apply {
            requireMfa = true
            mfaMethods = methods; passkeyOffered = passkeys
            nextConnect = { it.copy(installationName = "The Common Room") }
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
                // Setting text can bring a keyboard up at any later moment, and the page then scrolls for it and stays there.
                // No input session ever starts, so nothing asks for one (a window flag alone didn't on API36). Nothing here is
                // about the keyboard; text is set through semantics, which needs no session.
                activity.showContent { InterceptPlatformTextInput(noKeyboard) {
                    Box(Modifier.fillMaxSize().testTag("auth_host")) { TestChitChatApp(settings, auth) } } }
            }
            compose.waitUntil(5_000) { !settings.state.value.loading && exists("onboarding_sign_in") }
            compose.onNodeWithTag("onboarding_sign_in").performScrollTo().performClick()
            compose.waitUntil(5_000) { exists("sign_in_username") }
            compose.onNodeWithTag("sign_in_username").performScrollTo().performTextReplacement("Viewer")
            compose.onNodeWithTag("sign_in_password").performScrollTo().performTextReplacement("fixture-password")
            Espresso.closeSoftKeyboard()
            compose.onNodeWithTag("sign_in_submit").performClick()
            compose.waitUntil(5_000) { sessions.state.value.phase == SessionPhase.PENDING_MFA && exists(ready) }
            compose.waitForIdle()
            drive()
        }
    }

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
