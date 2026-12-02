package io.github.thiesi.chitchat.core.ui

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import io.github.thiesi.chitchat.core.account.VerificationMethods
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.feature.auth.StepUpDialog
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.ProofRecording
import io.github.thiesi.chitchat.testing.tapNativeInput
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * DIAGNOSTIC (never merged), #415: StepUp at 200%, set up as FormDialogGeometryTest's StepUp cases (scroll to the field,
 * one native tap, type), recorded through the keyboard's arrival and then its hide, with SlideProbe's per-frame raw and
 * target. The same file runs on the proof head and on the base (d12ed1a).
 */
class StepUpSlideProofTest {
    @get:Rule val compose = createEmptyComposeRule()
    @After fun reset() { FontScaleTestActivity.requestedFontScale = 1f }

    private fun case(name: String, landscape: Boolean, animations: Boolean) {
        FontScaleTestActivity.requestedFontScale = 2f
        ActivityScenario.launch(FontScaleTestActivity::class.java).use { scenario ->
            try {
                if (landscape) {
                    scenario.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
                    compose.waitUntil(5_000) {
                        var orientation = 0
                        scenario.onActivity { orientation = it.resources.configuration.orientation }
                        orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                    }
                }
                var orientation = 0; var actualScale = 0f
                scenario.onActivity { orientation = it.resources.configuration.orientation; actualScale = it.resources.configuration.fontScale }
                val expected = if (landscape) android.content.res.Configuration.ORIENTATION_LANDSCAPE
                    else android.content.res.Configuration.ORIENTATION_PORTRAIT
                assertTrue("Actual orientation $orientation, expected $expected", orientation == expected)
                assertTrue("Actual font scale $actualScale, expected 2", kotlin.math.abs(actualScale - 2f) < 0.01f)
                scenario.onActivity { it.setContent { ChitChatTheme(dark = false) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        StepUpDialog("Confirm it's you", VerificationMethods(false, true, 0), busy = false, errorMessage = null,
                            onVerify = { _, _ -> }, onCancel = {})
                    }
                } } }
                compose.waitForIdle()
                ProofRecording.run(name, animations) {
                    compose.onNodeWithTag("step_up_secret").performScrollTo()
                    compose.waitForIdle()
                    ProofRecording.hold(compose, 500)
                    ProofRecording.flash()
                    android.util.Log.i("CCMSlideProbe", "${android.os.SystemClock.uptimeMillis()} STEP arrival tap $name")
                    compose.tapNativeInput("step_up_secret",
                        imeBottom = { focusedWindowIme().let { if (it.visible) maxOf(1, it.imeBottom) else 0 } })
                    ProofRecording.hold(compose, 1_500)
                    compose.onNodeWithTag("step_up_secret").performTextInput("fixture-password")
                    compose.waitForIdle()
                    ProofRecording.hold(compose, 500)
                    ProofRecording.capture("arrival-end")
                    ProofRecording.hideImeNow()
                    ProofRecording.hold(compose, 1_500)
                    compose.waitUntil(5_000) { !focusedWindowIme().visible }
                    compose.waitForIdle()
                    ProofRecording.capture("hide-end")
                }
            } finally {
                if (landscape) scenario.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
            }
        }
    }

    @Test fun proofLandscapeOn() = case("ccm-p415-land-on", landscape = true, animations = true)
    @Test fun proofLandscapeOff() = case("ccm-p415-land-off", landscape = true, animations = false)
    @Test fun proofPortraitOn() = case("ccm-p415-port-on", landscape = false, animations = true)
}
