package io.github.thiesi.chitchat.feature.auth

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.unit.height
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.account.VerificationMethods
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import io.github.thiesi.chitchat.testing.showContent

/**
 * Synthetic step-up dialogs for the presentation lead's J review: each caller's own title (export, Replace key, Create
 * key, room transfer) with the password explanation, and the recovery-code warning, at default and 200%, light and dark.
 * #436 T2: the authenticator view (last, so the earlier scenes are unchanged), and the authenticator unavailable with no
 * recovery codes left (light, default and 200%). No network; the real dialog. Which caller passes which title is pinned by StepUpTitleContractTest and the journeys.
 */
class StepUpPresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    @After fun reset() { FontScaleTestActivity.requestedFontScale = 1f }

    private val titles = mapOf("export" to R.string.step_up_title_export,
        "replace" to R.string.step_up_title_replace_recovery_key, "create" to R.string.step_up_title_create_recovery_key,
        "transfer" to R.string.rooms_transfer_step_up_title, "recovery" to R.string.step_up_title_export,
        "totp" to R.string.step_up_title_export)
    private val password = VerificationMethods(false, true, 0)
    private val codes = VerificationMethods(true, false, 6)
    private val authenticator = VerificationMethods(true, false, 6, totpUsable = true)

    @Test fun presentationLight() = presentation(dark = false)
    @Test fun presentationDark() = presentation(dark = true)

    /**
     * The form-dialog scaffold at 200% landscape (TL, PL): too short for the pinned layout, so title, body and buttons
     * scroll as one column. The top, then the end with Verify and continue and Cancel in view. The portrait captures
     * above are the unchanged control.
     */
    @Test fun landscapeAt200Percent() {
        FontScaleTestActivity.requestedFontScale = 2f
        ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
            scenario.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            compose.waitUntil(5_000) {
                var orientation = 0
                scenario.onActivity { orientation = it.resources.configuration.orientation }
                orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            }
            scenario.onActivity { it.showContent { ChitChatTheme(dark = false) { Scene("export") } } }
            compose.waitForIdle()
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            assertTrue("200% landscape is one column", compose.onAllNodesWithTag("form_dialog_column", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty())
            capture("stepup-light-font200-landscape-top")
            // The buttons stack (primary on top), so the column's end is Cancel: scrolling to it shows both (run 44850760989
            // scrolled to Verify, leaving Cancel just below the fold).
            compose.onNode(hasText(context.getString(R.string.cancel)) and hasAnyAncestor(isDialog())).performScrollTo().assertIsDisplayed()
            compose.onNode(hasText(context.getString(R.string.verify_and_continue)) and hasAnyAncestor(isDialog())).assertIsDisplayed()
            capture("stepup-light-font200-landscape-end")
        }
    }

    /**
     * #436 T2 (PL g): `503 totp_unavailable` with no recovery codes left. The authenticator is hidden for the rest of the
     * dialog (totpUsable false), there's nothing to enter, and the line ends with "Try again later."
     */
    @Test fun authenticatorUnavailableWithNoCodesLeft() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for ((name, fontScale) in listOf("default" to 1f, "font200" to 2f)) {
            FontScaleTestActivity.requestedFontScale = fontScale
            ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.showContent { ChitChatTheme(dark = false) {
                    StepUpDialog(stringResource(R.string.step_up_title_export), VerificationMethods(true, false, 0), busy = false,
                        errorMessage = "not shown", onVerify = { _, _ -> }, onCancel = {},
                        failure = io.github.thiesi.chitchat.core.network.ApiFailure(
                            io.github.thiesi.chitchat.core.network.FailureKind.HTTP, 503, "totp_unavailable"),
                        installation = "Example Chat")
                } } }
                compose.waitForIdle()
                compose.onNode(hasText(context.getString(R.string.totp_unavailable_try_later, "Example Chat")) and
                    hasAnyAncestor(isDialog())).performScrollTo().assertIsDisplayed()
                assertTrue("No field to enter", compose.onAllNodesWithTag("step_up_secret").fetchSemanticsNodes().isEmpty())
                capture("stepup-light-$name-totp-unavailable-nocodes")
            }
        }
    }

    /** A passkey confirms it (docs/milestones/passkeys.md): the main action without an authenticator, beside the code with one. */
    @Test fun passkey() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for ((name, fontScale) in listOf("default" to 1f, "font200" to 2f)) {
            FontScaleTestActivity.requestedFontScale = fontScale
            ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
                var methods by mutableStateOf(VerificationMethods(true, false, 6, passkeyUsable = true))
                val proofs = mutableListOf<io.github.thiesi.chitchat.core.account.StepUpProof>()
                scenario.onActivity { it.showContent { ChitChatTheme(dark = false) {
                    StepUpDialog(stringResource(R.string.step_up_title_export), methods, busy = false, errorMessage = null,
                        onVerify = { _, proof -> proofs += proof }, onCancel = {})
                } } }
                compose.waitForIdle()
                assertTrue("Nothing to type", compose.onAllNodesWithTag("step_up_secret").fetchSemanticsNodes().isEmpty())
                compose.onNode(hasText(context.getString(R.string.step_up_passkey_explanation)) and hasAnyAncestor(isDialog()))
                    .performScrollTo().assertIsDisplayed()
                capture("stepup-light-$name-passkey")
                compose.onNodeWithTag("step_up_passkey").performScrollTo().assertIsDisplayed().performClick()
                compose.runOnIdle { methods = methods.copy(totpUsable = true) }
                compose.onNodeWithTag("passkey_instead").performScrollTo().assertIsDisplayed().performClick()
                compose.runOnIdle { assertEquals(List(2) { io.github.thiesi.chitchat.core.account.StepUpProof.PASSKEY }, proofs) }
            }
        }
    }

    private fun presentation(dark: Boolean) {
        val label = if (dark) "dark" else "light"
        val heights = mutableMapOf<String, Float>()
        for ((name, fontScale) in listOf("default" to 1f, "font200" to 2f)) {
            FontScaleTestActivity.requestedFontScale = fontScale
            ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
                var scene by mutableStateOf(titles.keys.first())
                scenario.onActivity { activity ->
                    assertEquals("A real Configuration font scale", fontScale, activity.resources.configuration.fontScale)
                    assertEquals("The platform density is untouched",
                        InstrumentationRegistry.getInstrumentation().targetContext.resources.configuration.densityDpi,
                        activity.resources.configuration.densityDpi)
                    activity.showContent { ChitChatTheme(dark = dark) { Scene(scene) } }
                }
                for (each in titles.keys) {
                    scene = each; compose.waitForIdle()
                    val context = InstrumentationRegistry.getInstrumentation().targetContext
                    if (each == "recovery") compose.onNode(hasText(context.getString(R.string.choose_emergency_recovery)) and
                        hasAnyAncestor(isDialog())).performScrollTo().performClick() // At 200% it sits below the fold.
                    val title = compose.onNode(hasText(context.getString(titles.getValue(each))) and hasAnyAncestor(isDialog()))
                    val height = title.getUnclippedBoundsInRoot().height.value
                    if (fontScale == 1f) heights[each] = height
                    else assertTrue("$label/$name/$each: the 2.0 font scale reached the dialog " +
                        "(default ${heights.getValue(each)}dp, now ${height}dp)", height > heights.getValue(each))
                    // The recovery scene is the chosen state, captured with its field in view (TL, #297).
                    if (each == "recovery") compose.onNode(hasText(context.getString(R.string.recovery_code)) and
                        hasAnyAncestor(isDialog())).performScrollTo().assertIsDisplayed()
                    // #436 T2 (PL, TL): at 200% the authenticator view is scrolled to its switch, so the field and the
                    // switch's label are in the frame (J1); the default-size frame stays at the top.
                    if (each == "totp" && name == "font200")
                        compose.onNodeWithTag("mfa_switch_recovery").performScrollTo().assertIsDisplayed()
                    capture("stepup-$label-$name-$each") // The top; for recovery, scrolled to its field; totp, its switch.
                    // After the capture: the body's last line (the field) scrolls into view, and both buttons stay shown.
                    val last = context.getString(when (each) {
                        "recovery" -> R.string.recovery_code
                        "totp" -> R.string.authenticator_code
                        else -> R.string.current_password
                    })
                    try {
                        compose.onNode(hasText(last) and hasAnyAncestor(isDialog())).performScrollTo().assertIsDisplayed()
                        for (button in listOf(R.string.verify_and_continue, R.string.cancel))
                            compose.onNode(hasText(context.getString(button)) and hasAnyAncestor(isDialog())).assertIsDisplayed()
                    } catch (failure: AssertionError) { throw AssertionError("$label/$name/$each: field or buttons not reachable", failure) }
                }
            }
        }
    }

    @Composable
    private fun Scene(scene: String) {
        // A fresh dialog per scene, so the recovery choice never carries over.
        androidx.compose.runtime.key(scene) {
            StepUpDialog(stringResource(titles.getValue(scene)), when (scene) {
                "recovery" -> codes
                "totp" -> authenticator
                else -> password
            }, busy = false, errorMessage = null, onVerify = { _, _ -> }, onCancel = {})
        }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-step-up-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }
}
