package io.github.thiesi.chitchat.app

import android.view.WindowManager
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.account.AccountAccess
import io.github.thiesi.chitchat.core.account.AccountOperations
import io.github.thiesi.chitchat.core.account.Authenticator
import io.github.thiesi.chitchat.core.account.AuthenticatorSetup
import io.github.thiesi.chitchat.core.account.CreatedRecoveryKey
import io.github.thiesi.chitchat.core.account.Passkey
import io.github.thiesi.chitchat.core.account.PersonalExport
import io.github.thiesi.chitchat.core.account.RecoveryCodes
import io.github.thiesi.chitchat.core.account.TwoStepStatus
import io.github.thiesi.chitchat.core.account.VerificationMethods
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.Lockdown
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.session.PublicSession
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.feature.account.AuthenticatorSetupScreen
import io.github.thiesi.chitchat.feature.account.SetupProblem
import io.github.thiesi.chitchat.feature.account.TwoStepScreen
import io.github.thiesi.chitchat.feature.account.TwoStepViewModel
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.showContent
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Two-step sign-in, light and dark at a real font scale of 1 and 2: the status, setting up an authenticator app, and the
 * recovery codes. Captures go to `recovery-presentation`; every key and code is a fixture.
 */
class TwoStepPresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<FontScaleTestActivity>? = null
    @After fun reset() { scenario?.close(); FontScaleTestActivity.requestedFontScale = 1f }

    private val codes = List(10) { "0123-4567-89AB-CDEF-0123-000$it" }

    private inner class Accounts(var status: TwoStepStatus) : AccountOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Viewer", listOf("member"), 1, false), installationName = "The Common Room", authenticatorOffered = true))
        val calls = mutableListOf<String>()
        var confirmFailure: ApiFailure? = null
        override suspend fun open() = object : AccountAccess {
            override fun ensureCurrent() {}
            override suspend fun export(): PersonalExport = error("unused")
            override suspend fun verificationMethods() = VerificationMethods(false, true, 0)
            override suspend fun verifyPassword(password: String) = error("unused")
            override suspend fun verifyRecovery(code: String): Int = error("unused")
            override suspend fun createRecoveryKey(): CreatedRecoveryKey = error("unused")
            override suspend fun twoStepStatus() = status
            override suspend fun beginAuthenticator(): AuthenticatorSetup { calls += "begin"; return AuthenticatorSetup("fixture-setup-0001",
                "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP", "otpauth://totp/The%20Common%20Room:Viewer?secret=JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP&issuer=The%20Common%20Room&algorithm=SHA1&digits=6&period=30") }
            override suspend fun confirmAuthenticator(setup: AuthenticatorSetup, code: String): RecoveryCodes {
                calls += "confirm"; confirmFailure?.let { throw it }; status = app(); return RecoveryCodes(codes)
            }
            override suspend fun cancelAuthenticator(setup: AuthenticatorSetup) { calls += "cancel" }
            override suspend fun createPasskey(): String { calls += "create"; return "{}" }
            override suspend fun addPasskey(label: String, credential: String): RecoveryCodes {
                calls += "add $label"
                status = TwoStepStatus(true, false, true, 10, null, listOf(Passkey(5, label, true, "2026-12-11T10:00:00+00:00", null)))
                return RecoveryCodes(codes)
            }
            override suspend fun removePasskey(id: Long) { calls += "passkey $id"; status = app() }
        }
    }
    private fun app(left: Int = 10) = TwoStepStatus(true, false, true, left,
        Authenticator(true, "2026-12-01T10:00:00+00:00", "2026-12-10T10:00:00+00:00"), emptyList())

    @Test fun light() = presentation(dark = false)
    @Test fun dark() = presentation(dark = true)

    private fun presentation(dark: Boolean) {
        for ((scaleName, scale) in listOf("default" to 1f, "font200" to 2f)) {
            val prefix = "twostep-${if (dark) "dark" else "light"}-$scaleName"
            setup(prefix, scale, dark)
            managed(prefix, scale, dark)
            display(prefix, scale, dark)
            passkeys(prefix, scale, dark)
        }
    }

    private fun setup(prefix: String, scale: Float, dark: Boolean) {
        val accounts = Accounts(TwoStepStatus(false, false, true, 0, null, emptyList()))
        val model = TwoStepViewModel(accounts)
        var opened = 0
        val session = accounts.session.value
        show(scale, dark) { TwoStepScreen(model, session, "The Common Room", pushOn = true, unsentDrafts = false) { opened++ } }
        compose.waitUntil(5_000) { model.state.value.status != null && !model.state.value.loading }
        compose.onNodeWithTag("two_step_turn_off").assertDoesNotExist()
        capture("$prefix-off", top = "two_step_screen")
        compose.onNodeWithTag("authenticator_set_up").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.waitUntil(5_000) { opened == 1 }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("Opened once", 1, opened); assertTrue(model.state.value.setup!!.opened) }

        val copied = mutableListOf<String>()
        show(scale, dark) { AuthenticatorSetupScreen(model, session, "The Common Room", copy = { copied += it; true }, onDone = {}) }
        scenario!!.onActivity { assertTrue("Out of screenshots", it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0) }
        compose.onNodeWithTag("authenticator_qr").performScrollTo().assertIsDisplayed().assertWidthIsAtLeast(200.dp).assertHeightIsAtLeast(200.dp)
        capture("$prefix-setup", top = "authenticator_setup")
        compose.onNodeWithTag("authenticator_key").assertDoesNotExist()
        compose.onNodeWithTag("authenticator_key_toggle").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("authenticator_key_copy").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(listOf("JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP"), copied) }
        capture("$prefix-setup-key", top = "authenticator_key_panel")
        compose.onNodeWithTag("authenticator_turn_on").performScrollTo().assertIsNotEnabled()
        accounts.confirmFailure = ApiFailure(FailureKind.HTTP, 403, "invalid_totp")
        // The button leaves while the keyboard is up (#275), so the keyboard's Done submits.
        compose.onNodeWithTag("authenticator_code").performScrollTo().performTextReplacement("123 456")
        compose.onNodeWithTag("authenticator_code").performImeAction()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("authenticator_code_wrong", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        capture("$prefix-setup-wrong", top = "authenticator_code")

        // Fetching the next code from an app on the same phone keeps everything here.
        scenario!!.moveToState(Lifecycle.State.CREATED); scenario!!.moveToState(Lifecycle.State.RESUMED)
        compose.onNodeWithTag("authenticator_qr").assertExists()
        compose.runOnIdle { assertNotNull(model.state.value.setup); assertEquals(0, accounts.calls.count { it == "cancel" }) }
        // Any other refusal keeps the code, and the button is back to send it again.
        accounts.confirmFailure = ApiFailure(FailureKind.HTTP, 429, "rate_limited")
        compose.onNodeWithTag("authenticator_code").performScrollTo().performTextReplacement("654321")
        compose.onNodeWithTag("authenticator_code").performImeAction()
        compose.waitUntil(5_000) { model.state.value.setup?.problem is SetupProblem.Failed }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("authenticator_turn_on").fetchSemanticsNodes().isNotEmpty() }
        accounts.confirmFailure = null
        compose.onNodeWithTag("authenticator_turn_on").performScrollTo().assertIsEnabled().performClick()
        compose.waitUntil(5_000) { model.state.value.codes != null }
        compose.runOnIdle { assertNull(model.state.value.setup); assertEquals(codes, model.state.value.codes!!.values); assertEquals(0, accounts.calls.count { it == "cancel" }) }
    }

    private fun managed(prefix: String, scale: Float, dark: Boolean) {
        val accounts = Accounts(TwoStepStatus(true, false, true, 2, Authenticator(true, "2026-12-01T10:00:00+00:00", null),
            listOf(Passkey(4, "Laptop key", true, "2026-11-02T10:00:00+00:00", null))))
        val model = TwoStepViewModel(accounts)
        val session = accounts.session.value
        show(scale, dark) { TwoStepScreen(model, session, "The Common Room", pushOn = true, unsentDrafts = true) {} }
        compose.waitUntil(5_000) { model.state.value.status != null && !model.state.value.loading }
        capture("$prefix-on", top = "two_step_screen")
        compose.onNodeWithTag("two_step_codes_few").assertExists()
        compose.onNodeWithTag("two_step_turn_off").performScrollTo()
        capture("$prefix-on-more")
        for (tag in listOf("authenticator_new_phone", "authenticator_remove", "passkey_rename:4", "passkey_remove:4", "two_step_new_codes", "two_step_turn_off"))
            compose.onNodeWithTag(tag).performScrollTo().assertHeightIsAtLeast(48.dp).assertIsEnabled()
        compose.onNodeWithTag("two_step_turn_off").performClick()
        compose.onNodeWithTag("two_step_dialog_confirm").assertIsDisplayed()
        compose.onNodeWithTag("two_step_dialog_cancel").assertIsDisplayed().performClick()
        compose.onNodeWithTag("passkey_remove:4").performScrollTo().performClick()
        compose.onNodeWithText(InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.passkey_remove_title, "Laptop key")).assertIsDisplayed()
        compose.onNodeWithTag("two_step_dialog_confirm").assertIsDisplayed().performClick()
        compose.waitUntil(5_000) { model.state.value.let { !it.working && !it.loading && it.status?.passkeys?.isEmpty() == true } }
        compose.runOnIdle { assertEquals(listOf("passkey 4"), accounts.calls) }
        compose.onNodeWithTag("authenticator_remove").assertDoesNotExist()
        compose.onNodeWithTag("two_step_outcome").assertExists()
    }

    /** The first passkey from the phone: its section, its name, and the recovery codes that come with it. */
    private fun passkeys(prefix: String, scale: Float, dark: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val accounts = Accounts(TwoStepStatus(false, false, true, 0, null, emptyList()))
        val model = TwoStepViewModel(accounts)
        val session = accounts.session.value.copy(public = PublicSession(false, emptyList(), Lockdown(false), passkeys = true))
        show(scale, dark) { TwoStepScreen(model, session, "The Common Room", pushOn = true, unsentDrafts = false) {} }
        compose.waitUntil(5_000) { model.state.value.status != null && !model.state.value.loading }
        compose.onNodeWithText(context.getString(R.string.passkeys_add_on_website, "The Common Room")).assertDoesNotExist()
        capture("$prefix-passkey-add", top = "passkeys_section")
        compose.onNodeWithTag("passkey_add").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("passkey_name").assertTextContains(android.os.Build.MODEL)
        compose.onNodeWithTag("passkey_name").performTextReplacement("My phone")
        Espresso.closeSoftKeyboard()
        capture("$prefix-passkey-name", node = compose.onNode(isDialog()))
        compose.onNodeWithTag("passkey_name_save").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.state.value.let { it.codes != null && !it.working && !it.loading } }
        compose.runOnIdle { assertEquals(listOf("create", "add My phone"), accounts.calls) }
        compose.onNodeWithTag("two_step_outcome").assertExists()
        compose.onNodeWithTag("passkey:5").performScrollTo().assertIsDisplayed()
    }

    private fun display(prefix: String, scale: Float, dark: Boolean) {
        var saved = 0
        show(scale, dark, scroll = false) { RecoveryCodesDisplay(RecoveryCodes(codes), replaced = true, installation = "The Common Room",
            host = "chat.example.test", username = "Viewer", onSaved = { saved++ }) }
        scenario!!.onActivity { assertTrue("Out of screenshots", it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0) }
        compose.onNodeWithTag("recovery_codes_card").performScrollTo()
        for (index in 1..10) compose.onNodeWithTag("recovery_code_$index").assertExists()
        capture("$prefix-codes")
        compose.onNodeWithTag("recovery_codes_continue").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("recovery_codes_go_back").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("Going back keeps them", 0, saved) }
        compose.onNodeWithTag("recovery_codes_continue").performScrollTo().performClick()
        compose.onNodeWithTag("recovery_codes_saved").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, saved) }
    }

    private fun show(scale: Float, dark: Boolean, scroll: Boolean = true, content: @Composable () -> Unit) {
        scenario?.close()
        FontScaleTestActivity.requestedFontScale = scale
        scenario = ActivityScenario.launch(FontScaleTestActivity::class.java).also {
            it.onActivity { activity ->
                assertEquals("A real Configuration font scale", scale, activity.resources.configuration.fontScale)
                activity.showContent { ChitChatTheme(dark = dark) { Surface(color = MaterialTheme.colorScheme.background) {
                    val base = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("two_step_host")
                    // The app's ScreenContent scrolls inside the Scaffold; so does this host. The display scrolls itself.
                    if (scroll) Column(base.verticalScroll(rememberScrollState()).padding(16.dp)) { Box { content() } } else Box(base) { content() }
                } } }
            }
        }
        compose.waitForIdle()
    }

    private fun capture(name: String, top: String? = null, node: SemanticsNodeInteraction = compose.onNodeWithTag("two_step_host")) {
        top?.let { compose.onNodeWithTag(it).performScrollTo() }
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-recovery-presentation")
        check(folder.isDirectory || folder.mkdirs())
        // A fixture secret under FLAG_SECURE: only this test's own draw of the host can see it.
        val bitmap = node.captureToImage().asAndroidBitmap()
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }
}
