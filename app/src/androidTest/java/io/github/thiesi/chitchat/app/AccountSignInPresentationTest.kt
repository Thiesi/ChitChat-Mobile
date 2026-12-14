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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.account.AccountAccess
import io.github.thiesi.chitchat.core.account.AccountOperations
import io.github.thiesi.chitchat.core.account.CreatedRecoveryKey
import io.github.thiesi.chitchat.core.account.PasswordChange
import io.github.thiesi.chitchat.core.account.PasswordChangedNotice
import io.github.thiesi.chitchat.core.account.PersonalExport
import io.github.thiesi.chitchat.core.account.SignInPlace
import io.github.thiesi.chitchat.core.account.SignInPlaces
import io.github.thiesi.chitchat.core.account.VerificationMethods
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.feature.account.PasswordChangedStrip
import io.github.thiesi.chitchat.feature.account.PasswordScreen
import io.github.thiesi.chitchat.feature.account.PasswordViewModel
import io.github.thiesi.chitchat.feature.account.SignInPlacesScreen
import io.github.thiesi.chitchat.feature.account.SignInPlacesViewModel
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.showContent
import java.time.OffsetDateTime
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Change password and Where you're signed in, light and dark at a real font scale of 1 and 2: what each screen says, that
 * a sign-out asks first, and that a lost answer offers only Check. Captures go to `recovery-presentation`.
 */
class AccountSignInPresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<FontScaleTestActivity>? = null
    @After fun reset() { scenario?.close(); FontScaleTestActivity.requestedFontScale = 1f }

    private fun text(id: Int, vararg args: Any) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)
    private val phone = place("a", true, "ChitChat app on Android", null)
    private val laptop = place("b", false, "Firefox on Windows", null)
    private val tablet = place("c", false, "ChitChat app on Android", "Kitchen tablet")
    private fun place(id: String, current: Boolean, hint: String, label: String?) = SignInPlace(id, current,
        OffsetDateTime.parse("2026-11-02T10:00:00+00:00"), OffsetDateTime.parse("2026-11-20T10:00:00+00:00"), hint, label)

    private inner class Accounts(var places: List<SignInPlace> = listOf(phone, laptop, tablet)) : AccountOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Viewer", listOf("member"), 1, false), installationName = "The Common Room", signInPlacesOffered = true))
        var changes = 0
        val signedOut = mutableListOf<String>()
        override suspend fun open() = object : AccountAccess {
            override fun ensureCurrent() {}
            override suspend fun export(): PersonalExport = error("unused")
            override suspend fun verificationMethods() = VerificationMethods(false, true, 0)
            override suspend fun verifyPassword(password: String) = error("unused")
            override suspend fun verifyRecovery(code: String): Int = error("unused")
            override suspend fun createRecoveryKey(): CreatedRecoveryKey = error("unused")
            override suspend fun changePassword(current: String, next: String): PasswordChange {
                changes++
                session.value = session.value.copy(passwordUnconfirmed = true)
                return PasswordChange.Unknown
            }
            override suspend fun signInPlaces() = SignInPlaces(places, 50)
            override suspend fun signOutPlace(id: String) { signedOut += id; places = places.filterNot { it.id == id } }
        }
    }

    @Test fun light() = presentation(dark = false)
    @Test fun dark() = presentation(dark = true)

    private fun presentation(dark: Boolean) {
        for ((scaleName, scale) in listOf("default" to 1f, "font200" to 2f)) {
            val prefix = "account-${if (dark) "dark" else "light"}-$scaleName"
            password(prefix, scale, dark)
            places(prefix, scale, dark)
            show(scale, dark) { PasswordChangedStrip(PasswordChangedNotice(pushStopped = true), onNotifications = {}, onDone = {}) }
            compose.onNodeWithTag("password_changed_notifications").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            compose.onNodeWithTag("password_changed_ok").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            capture("$prefix-changed")
        }
    }

    private fun password(prefix: String, scale: Float, dark: Boolean) {
        val accounts = Accounts()
        val model = PasswordViewModel(accounts)
        var checks = 0
        val session = accounts.session.value
        show(scale, dark) { PasswordScreen(model, session, { checks++ }, pushOn = true, unsentDrafts = true) }
        compose.onNodeWithTag("password_change_also").assertTextContains(text(R.string.password_change_push), substring = true)
            .assertTextContains(text(R.string.password_change_drafts), substring = true)
        compose.onNodeWithTag("password_submit").performScrollTo().assertIsNotEnabled()
        capture("$prefix-password", top = "password_change_also")
        enter("password_current", "old-fixture-value"); enter("password_new", "new-fixture-value"); enter("password_confirm", "different-value")
        compose.onNodeWithTag("password_submit").performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.password_mismatch)).assertExists()
        assertEquals("A mismatch sends nothing", 0, accounts.changes)
        enter("password_confirm", "new-fixture-value")
        compose.onNodeWithTag("password_submit").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.state.value.outcome == PasswordChange.Unknown }
        compose.onNodeWithTag("password_submit").assertDoesNotExist()
        compose.onNodeWithTag("password_check").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(1, checks); assertEquals("Never sent twice", 1, accounts.changes) }
        capture("$prefix-unconfirmed", top = "password_unknown")
    }

    private fun enter(tag: String, value: String) = compose.onNodeWithTag(tag).performScrollTo().performTextReplacement(value)

    private fun places(prefix: String, scale: Float, dark: Boolean) {
        val accounts = Accounts()
        val model = SignInPlacesViewModel(accounts)
        val session = accounts.session.value
        show(scale, dark) { SignInPlacesScreen(model, session) }
        compose.waitUntil(5_000) { model.state.value.places != null }
        compose.onNodeWithTag("place_this_phone").assert(hasAnyDescendant(hasText(text(R.string.places_this_phone))) or
            hasText(text(R.string.places_this_phone)))
        compose.onNodeWithTag("place_sign_out:a").assertDoesNotExist()
        compose.onNodeWithText("Kitchen tablet", useUnmergedTree = true).assertExists()
        capture("$prefix-places", top = "places_screen")
        for (id in listOf("b", "c")) {
            compose.onNodeWithTag("place_sign_out:$id").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
            compose.onNodeWithTag("places_dialog_cancel").assertIsDisplayed()
            compose.onNodeWithTag("places_dialog_confirm").assertIsDisplayed().performClick()
            compose.waitUntil(5_000) { accounts.signedOut.lastOrNull() == id && model.state.value.let { it.working == null && !it.loading } }
        }
        assertEquals(listOf("b", "c"), accounts.signedOut)
        compose.onNodeWithTag("places_only_here").assertExists()
        compose.onNodeWithTag("places_sign_out_others").assertDoesNotExist()
        capture("$prefix-places-empty", top = "places_outcome")
        assertTrue(model.state.value.places!!.others.isEmpty())
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private val noKeyboard = PlatformTextInputInterceptor { _, _ -> awaitCancellation() }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun show(scale: Float, dark: Boolean, content: @Composable () -> Unit) {
        scenario?.close()
        FontScaleTestActivity.requestedFontScale = scale
        scenario = ActivityScenario.launch(FontScaleTestActivity::class.java).also {
            it.onActivity { activity ->
                assertEquals("A real Configuration font scale", scale, activity.resources.configuration.fontScale)
                // No keyboard here: setting text can bring one up at any later moment, and the button is away while it shows (#275,
                // with its own tests). No input session ever starts, so nothing asks for one (a window flag alone didn't on API36).
                // Nothing here is about the keyboard; text is set through semantics, which needs no session.
                activity.showContent { InterceptPlatformTextInput(noKeyboard) {
                    ChitChatTheme(dark = dark) { Surface(color = MaterialTheme.colorScheme.background) {
                    // The app's ScreenContent scrolls inside the Scaffold; so does this host.
                    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("account_host")
                        .verticalScroll(rememberScrollState()).padding(16.dp)) { Box { content() } }
                } } } }
            }
        }
        compose.waitForIdle()
    }

    private fun capture(name: String, top: String? = null) {
        top?.let { compose.onNodeWithTag(it).performScrollTo() }
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-recovery-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = compose.onNodeWithTag("account_host").captureToImage().asAndroidBitmap()
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }
}
