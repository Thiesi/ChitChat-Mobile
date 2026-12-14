package io.github.thiesi.chitchat.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.account.AccountAccess
import io.github.thiesi.chitchat.core.account.AccountOperations
import io.github.thiesi.chitchat.core.account.ConnectedService
import io.github.thiesi.chitchat.core.account.CreatedRecoveryKey
import io.github.thiesi.chitchat.core.account.PasswordChange
import io.github.thiesi.chitchat.core.account.PersonalExport
import io.github.thiesi.chitchat.core.account.SignInMethods
import io.github.thiesi.chitchat.core.account.VerificationMethods
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.Lockdown
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.network.SignInProvider
import io.github.thiesi.chitchat.core.session.BrowserPage
import io.github.thiesi.chitchat.core.session.BrowserPurpose
import io.github.thiesi.chitchat.core.session.BrowserSignIn
import io.github.thiesi.chitchat.core.session.PublicSession
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.feature.account.PasswordScreen
import io.github.thiesi.chitchat.feature.account.PasswordViewModel
import io.github.thiesi.chitchat.feature.account.SignInMethodsScreen
import io.github.thiesi.chitchat.feature.account.SignInMethodsViewModel
import io.github.thiesi.chitchat.feature.auth.LocalBrowserConfirmation
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.showContent
import java.time.OffsetDateTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * Sign-in methods, light and dark at a real font scale of 1 and 2: the list, the only way in, confirming in the browser
 * instead of with a password, and the first password. Captures go to `recovery-presentation`.
 */
class SignInMethodsPresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<FontScaleTestActivity>? = null
    @After fun reset() { scenario?.close(); FontScaleTestActivity.requestedFontScale = 1f }

    private fun text(id: Int, vararg args: Any) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)
    private val google = SignInProvider("google", "Google")
    private val network = SignInProvider("networkxxiii", "NETWORK XXIII")
    private val page = BrowserPage("https://chat.example.test/native-auth.php?entry=fixture")

    private inner class Accounts : AccountOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Viewer", listOf("member"), 1, false), installationName = "The Common Room",
            public = PublicSession(true, listOf(google, network), Lockdown(false), browserSignIn = true)))
        var password = false
        var proven = false
        var browser: CompletableDeferred<Unit>? = null
        var connected = listOf(ConnectedService(google, OffsetDateTime.parse("2026-11-02T10:00:00+00:00"), OffsetDateTime.parse("2026-12-09T10:00:00+00:00")))
        private fun needsProof() { if (!proven) throw ApiFailure(FailureKind.HTTP, 403, "step_up_required") }
        private suspend fun inBrowser(provider: String, purpose: BrowserPurpose) {
            session.value = session.value.copy(browser = BrowserSignIn(session.value.public!!.providers.first { it.id == provider }, purpose, page))
            try { CompletableDeferred<Unit>().also { browser = it }.await() } finally { session.value = session.value.copy(browser = null) }
        }
        override suspend fun open() = object : AccountAccess {
            override fun ensureCurrent() {}
            override suspend fun export(): PersonalExport = error("unused")
            override suspend fun verificationMethods() = VerificationMethods(false, password, 0, providers = connected.map { it.provider })
            override suspend fun verifyPassword(password: String) = error("unused")
            override suspend fun verifyRecovery(code: String): Int = error("unused")
            override suspend fun createRecoveryKey(): CreatedRecoveryKey = error("unused")
            override suspend fun confirmInBrowser(provider: String) { inBrowser(provider, BrowserPurpose.CONFIRM); proven = true }
            override suspend fun connect(provider: String) {
                needsProof(); inBrowser(provider, BrowserPurpose.CONNECT)
                connected = connected + ConnectedService(network, OffsetDateTime.parse("2026-12-11T10:00:00+00:00"), null)
            }
            override suspend fun disconnect(provider: String) { needsProof(); connected = connected.filterNot { it.provider.id == provider } }
            override suspend fun signInMethods() = SignInMethods(connected, password)
            override suspend fun setPassword(next: String): PasswordChange { needsProof(); return PasswordChange.Changed }
        }
    }

    @Test fun light() = presentation(dark = false)
    @Test fun dark() = presentation(dark = true)

    private fun presentation(dark: Boolean) {
        for ((scaleName, scale) in listOf("default" to 1f, "font200" to 2f)) {
            val prefix = "methods-${if (dark) "dark" else "light"}-$scaleName"
            methods(prefix, scale, dark)
            firstPassword(prefix, scale, dark)
        }
    }

    private fun methods(prefix: String, scale: Float, dark: Boolean) {
        val accounts = Accounts()
        val model = SignInMethodsViewModel(accounts)
        var setting = 0
        show(scale, dark, accounts) { session -> SignInMethodsScreen(model, session, onPassword = {}, onSetPassword = { setting++ }) }
        compose.waitUntil(5_000) { model.state.value.methods != null }
        compose.onNodeWithTag("method_connect:google").assertDoesNotExist()
        for (tag in listOf("method_password_action", "method_connect:networkxxiii", "method_disconnect:google"))
            compose.onNodeWithTag(tag).performScrollTo().assertHeightIsAtLeast(48.dp).assertIsEnabled()
        capture("$prefix-list", top = "methods_screen")

        // The only way in: the question offers a password instead, and nothing is sent.
        compose.onNodeWithTag("method_disconnect:google").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.methods_last_title, "Google")).assertExists()
        dialog("$prefix-last")
        compose.onNodeWithTag("two_step_dialog_confirm").performClick()
        compose.runOnIdle { assertEquals(1, setting); assertEquals(1, accounts.connected.size) }

        // Connecting asks who they are; with no password, that's in the browser too.
        compose.onNodeWithTag("method_connect:networkxxiii").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.stepUp.value != null }
        compose.onNodeWithTag("step_up_secret").assertDoesNotExist()
        compose.onNodeWithTag("provider_google").performScrollTo().assertIsEnabled()
        dialog("$prefix-confirm")
        compose.onNodeWithTag("provider_google").performClick()
        compose.waitUntil(5_000) { accounts.session.value.browser?.purpose == BrowserPurpose.CONFIRM }
        compose.onNodeWithTag("browser_open_again").performScrollTo().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText(text(R.string.cancel)).assertIsDisplayed().assertIsEnabled()
        dialog("$prefix-confirm-waiting")
        compose.runOnIdle { accounts.browser!!.complete(Unit) }
        compose.waitUntil(5_000) { accounts.session.value.browser?.purpose == BrowserPurpose.CONNECT }
        compose.onNodeWithTag("browser_waiting").assertExists()
        compose.onNodeWithTag("method_password").assertDoesNotExist()
        compose.runOnIdle { accounts.browser!!.complete(Unit) }
        compose.waitUntil(5_000) { model.state.value.methods?.connected?.size == 2 && !model.state.value.loading }
        compose.onNodeWithTag("methods_outcome").assertTextEquals(text(R.string.methods_connected, "NETWORK XXIII"))
        capture("$prefix-connected", top = "methods_screen")

        // Two ways in now, so the first one can go.
        compose.onNodeWithTag("method_disconnect:google").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.methods_disconnect_title, "Google")).assertExists()
        compose.onNodeWithTag("two_step_dialog_confirm").performClick()
        compose.waitUntil(5_000) { model.state.value.let { it.methods?.connected?.size == 1 && !it.loading && it.working == null } }
        compose.onNodeWithTag("method:google").assertDoesNotExist()
    }

    private fun firstPassword(prefix: String, scale: Float, dark: Boolean) {
        val accounts = Accounts()
        val model = PasswordViewModel(accounts)
        show(scale, dark, accounts) { session -> PasswordScreen(model, session, {}, pushOn = false, unsentDrafts = false, first = true) }
        compose.onNodeWithTag("password_current").assertDoesNotExist()
        compose.onNodeWithTag("password_submit").performScrollTo().assertIsNotEnabled()
        capture("$prefix-set-password", top = "password_screen")
    }

    private fun show(scale: Float, dark: Boolean, accounts: Accounts, content: @Composable (SessionState) -> Unit) {
        scenario?.close()
        FontScaleTestActivity.requestedFontScale = scale
        scenario = ActivityScenario.launch(FontScaleTestActivity::class.java).also {
            it.onActivity { activity ->
                assertEquals("A real Configuration font scale", scale, activity.resources.configuration.fontScale)
                activity.showContent { ChitChatTheme(dark = dark) { Surface(color = MaterialTheme.colorScheme.background) {
                    val session by accounts.session.collectAsState()
                    // As the app's root provides it; nothing here opens a real browser.
                    CompositionLocalProvider(LocalBrowserConfirmation provides session.browser?.takeIf { waiting -> waiting.purpose == BrowserPurpose.CONFIRM }) {
                        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("methods_host")
                            .verticalScroll(rememberScrollState()).padding(16.dp)) { Box { content(session) } }
                    }
                } } }
            }
        }
        compose.waitForIdle()
    }

    private fun dialog(name: String) { compose.waitForIdle(); save(name, compose.onNode(isDialog())) }
    private fun capture(name: String, top: String) {
        compose.onNodeWithTag(top).performScrollTo()
        compose.waitForIdle()
        save(name, compose.onNodeWithTag("methods_host"))
    }

    private fun save(name: String, node: SemanticsNodeInteraction) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-recovery-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = node.captureToImage().asAndroidBitmap()
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }
}
