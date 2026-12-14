package io.github.thiesi.chitchat.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.media.NetworkConditions
import io.github.thiesi.chitchat.core.media.NetworkState
import io.github.thiesi.chitchat.core.media.PictureReply
import io.github.thiesi.chitchat.core.media.ProfilePicturesViewModel
import io.github.thiesi.chitchat.core.network.ApiFailure
import io.github.thiesi.chitchat.core.network.FailureKind
import io.github.thiesi.chitchat.core.network.SessionUser
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.ui.LocalProfilePictures
import io.github.thiesi.chitchat.feature.picture.AndroidPictureCodec
import io.github.thiesi.chitchat.feature.picture.OwnPicture
import io.github.thiesi.chitchat.feature.picture.OwnPictureOperations
import io.github.thiesi.chitchat.feature.picture.PictureCodec
import io.github.thiesi.chitchat.feature.picture.PictureContent
import io.github.thiesi.chitchat.feature.picture.PictureCrop
import io.github.thiesi.chitchat.feature.picture.PictureNotice
import io.github.thiesi.chitchat.feature.picture.PictureUnknown
import io.github.thiesi.chitchat.feature.picture.PictureViewModel
import io.github.thiesi.chitchat.feature.picture.PickedPicture
import io.github.thiesi.chitchat.testing.FontScaleTestActivity
import io.github.thiesi.chitchat.testing.showContent
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Your profile picture, light and dark at a real font scale of 1 and 2, with the real decoder: choosing sends nothing, the
 * crop works without gestures, what's sent is the square alone, and a lost answer offers only Check. Captures go to
 * `you-presentation`.
 */
class PicturePresentationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<FontScaleTestActivity>? = null
    @After fun reset() { scenario?.close(); FontScaleTestActivity.requestedFontScale = 1f }

    private fun text(id: Int, vararg args: Any) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    /** A wide photo: blue on the left, orange in the middle with a white dot, green on the right. */
    private fun photo(): ByteArray {
        val bitmap = Bitmap.createBitmap(1600, 900, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.rgb(240, 120, 60))
            drawRect(0f, 0f, 400f, 900f, Paint().apply { color = Color.rgb(40, 90, 200) })
            drawRect(1200f, 0f, 1600f, 900f, Paint().apply { color = Color.rgb(40, 160, 90) })
            drawCircle(800f, 450f, 150f, Paint().apply { color = Color.WHITE })
        }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it); bitmap.recycle() }.toByteArray()
    }

    /** What the server makes of an upload: 256 x 256. The app refuses anything far larger. */
    private fun stored(jpeg: ByteArray): ByteArray {
        val small = Bitmap.createScaledBitmap(checkNotNull(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)), 256, 256, true)
        return ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.PNG, 100, it); small.recycle() }.toByteArray()
    }

    private class Server : OwnPictureOperations {
        override val session = MutableStateFlow(SessionState(generation = 1, phase = SessionPhase.AUTHENTICATED,
            user = SessionUser(7, "Viewer", listOf("member"), 1, false), installationName = "The Common Room"))
        var own = OwnPicture(true, null)
        var lose = false
        val uploads = mutableListOf<ByteArray>()
        var removals = 0
        override suspend fun read(expected: SessionState) = own
        override suspend fun upload(expected: SessionState, jpeg: ByteArray): Long {
            uploads += jpeg
            if (lose) throw ApiFailure(FailureKind.TIMEOUT)
            own = OwnPicture(true, uploads.size.toLong()); return uploads.size.toLong()
        }
        override suspend fun remove(expected: SessionState) { removals++; own = OwnPicture(true, null) }
    }

    private class Codec(resolver: android.content.ContentResolver) : PictureCodec<ByteArray> {
        private val real = AndroidPictureCodec(resolver)
        override suspend fun open(source: ByteArray) = AndroidPictureCodec.decode(source)
        override suspend fun render(picture: PickedPicture, crop: PictureCrop) = real.render(picture, crop)
    }

    @Test fun light() = presentation(dark = false)
    @Test fun dark() = presentation(dark = true)

    private fun presentation(dark: Boolean) {
        for ((scaleName, scale) in listOf("default" to 1f, "font200" to 2f)) {
            val prefix = "picture-${if (dark) "dark" else "light"}-$scaleName"
            val server = Server()
            val pictures = ProfilePicturesViewModel(server.session, object : NetworkConditions {
                override val state = MutableStateFlow(NetworkState(online = true, metered = false))
            }) { _, _, _ -> server.uploads.lastOrNull()?.let { PictureReply.Found(stored(it), null) } ?: PictureReply.None }
            val model = PictureViewModel(server, Codec(InstrumentationRegistry.getInstrumentation().targetContext.contentResolver), pictures.pictures)
            var chosen = 0
            show(scale, dark, model, pictures) { chosen++ }

            compose.waitUntil(5_000) { exists("picture_choose") }
            compose.onNodeWithText(text(R.string.picture_lead_none)).assertExists()
            compose.onNodeWithTag("picture_remove").assertDoesNotExist()
            capture("$prefix-none", top = "picture_screen")
            compose.onNodeWithTag("picture_choose").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
            compose.runOnIdle { assertEquals(1, chosen); model.picked(photo()) }
            compose.waitUntil(5_000) { exists("picture_crop") }
            crop(prefix, model)
            compose.onNodeWithTag("picture_use").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
            compose.waitUntil(5_000) { model.state.value.notice == PictureNotice.SAVED }
            sent(server.uploads.single())
            compose.waitUntil(5_000) { pictures.pictures.picture(7).value != null }
            compose.onNodeWithTag("picture_notice").assertTextEquals(text(R.string.picture_saved))
            capture("$prefix-saved", top = "picture_screen")

            compose.onNodeWithTag("picture_remove").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
            compose.onNodeWithTag("picture_remove_cancel").assertIsDisplayed().performClick()
            compose.runOnIdle { assertEquals("Cancel sends nothing", 0, server.removals) }

            server.lose = true
            compose.runOnIdle { model.picked(photo()) }
            compose.waitUntil(5_000) { exists("picture_use") }
            compose.onNodeWithTag("picture_use").performScrollTo().performClick()
            compose.waitUntil(5_000) { model.state.value.unknown == PictureUnknown.SAVE }
            compose.onNodeWithTag("picture_choose").assertDoesNotExist()
            compose.onNodeWithTag("picture_remove").assertDoesNotExist()
            capture("$prefix-unknown", top = "picture_unknown")
            compose.onNodeWithTag("picture_check").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
            compose.waitUntil(5_000) { model.state.value.notice == PictureNotice.NOT_SAVED }
            compose.runOnIdle { assertEquals("Never sent twice", 2, server.uploads.size) }

            compose.onNodeWithTag("picture_remove").performScrollTo().performClick()
            compose.onNodeWithTag("picture_remove_confirm").assertIsDisplayed().performClick()
            compose.waitUntil(5_000) { model.state.value.notice == PictureNotice.REMOVED }
            compose.runOnIdle { assertEquals(1, server.removals); assertNull(pictures.pictures.picture(7).value) }
        }
    }

    private fun crop(prefix: String, model: PictureViewModel<ByteArray>) {
        val area = compose.onNodeWithTag("picture_crop_area").performScrollTo()
        area.assertContentDescriptionEquals(text(R.string.picture_crop_area))
        compose.onNodeWithTag("picture_zoom_out").assertIsNotEnabled()
        compose.onNodeWithTag("picture_zoom_in").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertTrue(model.state.value.crop!!.zoom > 1f) }
        // TalkBack moves the photo with its own actions.
        val before = model.state.value.crop!!
        val actions = compose.onNodeWithTag("picture_crop_area").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf(R.string.picture_crop_left, R.string.picture_crop_right, R.string.picture_crop_up, R.string.picture_crop_down).map { text(it) },
            actions.map { it.label })
        compose.runOnIdle { assertTrue(actions.first().action()) }
        compose.runOnIdle { assertTrue("Moving the photo left shows more of its right", model.state.value.crop!!.left > before.left) }
        capture("$prefix-crop", top = "picture_crop_area")
        compose.onNodeWithTag("picture_zoom_reset").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(PictureCrop(1600, 900), model.state.value.crop) }
        area.performTouchInput { swipeLeft() }
        compose.runOnIdle { assertTrue("A finger moves it too", model.state.value.crop!!.left > 350f) }
        compose.onNodeWithTag("picture_zoom_reset").performScrollTo().performClick()
    }

    /** The middle square and nothing else: the dot in the center, orange beside it, blue and green at the edges. */
    private fun sent(jpeg: ByteArray) {
        val picture = checkNotNull(AndroidPictureCodec.decode(jpeg)?.bitmap)
        assertEquals(900, picture.width); assertEquals(900, picture.height)
        fun near(x: Int, red: Int, green: Int, blue: Int) = picture.getPixel(x, 450).let {
            assertTrue("at $x", kotlin.math.abs(Color.red(it) - red) < 24 && kotlin.math.abs(Color.green(it) - green) < 24 && kotlin.math.abs(Color.blue(it) - blue) < 24)
        }
        near(450, 255, 255, 255); near(150, 240, 120, 60); near(20, 40, 90, 200); near(880, 40, 160, 90)
        val exif = androidx.exifinterface.media.ExifInterface(java.io.ByteArrayInputStream(jpeg))
        assertNull(exif.latLong); assertNull(exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_MODEL))
    }

    /**
     * #496: Choose only on the server's yes. The server's no says why and keeps Remove for a picture the account has; not
     * read yet (null) shows neither Choose nor the line.
     */
    @Test fun withoutUploadPermissionChooseIsReplacedAndRemoveStays() {
        for (value in listOf(false, null)) {
            val server = Server().apply { own = OwnPicture(true, 3); session.value = session.value.copy(uploadsAllowed = value) }
            val pictures = ProfilePicturesViewModel(server.session, object : NetworkConditions {
                override val state = MutableStateFlow(NetworkState(online = true, metered = false))
            }) { _, _, _ -> PictureReply.None }
            val model = PictureViewModel(server, Codec(InstrumentationRegistry.getInstrumentation().targetContext.contentResolver), pictures.pictures)
            var chosen = 0
            show(1f, dark = false, model, pictures) { chosen++ }
            compose.waitUntil(5_000) { exists("picture_remove") }
            compose.onNodeWithTag("picture_choose").assertDoesNotExist()
            if (value == false) compose.onNodeWithTag("picture_not_allowed").performScrollTo()
                .assertTextEquals(text(R.string.picture_not_allowed))
            else compose.onNodeWithTag("picture_not_allowed").assertDoesNotExist()
            compose.onNodeWithTag("picture_remove").performScrollTo().assertIsEnabled()
            compose.runOnIdle { assertEquals(0, chosen); assertEquals(0, server.uploads.size) }
        }
    }

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun show(scale: Float, dark: Boolean, model: PictureViewModel<ByteArray>, pictures: ProfilePicturesViewModel, onChoose: () -> Unit) {
        scenario?.close()
        FontScaleTestActivity.requestedFontScale = scale
        scenario = ActivityScenario.launch(FontScaleTestActivity::class.java).also {
            it.onActivity { activity ->
                assertEquals("A real Configuration font scale", scale, activity.resources.configuration.fontScale)
                val session = model.session.value
                activity.showContent { ChitChatTheme(dark = dark) { CompositionLocalProvider(LocalProfilePictures provides pictures.pictures) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("picture_host")
                            .verticalScroll(rememberScrollState()).padding(16.dp)) {
                            PictureContent(model, session, "The Common Room", onChoose = onChoose)
                        }
                    }
                } } }
            }
        }
        compose.waitForIdle()
    }

    private fun capture(name: String, top: String) {
        compose.onNodeWithTag(top).performScrollTo()
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }
            ?: checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val folder = java.io.File(output, "ccm-you-presentation")
        check(folder.isDirectory || folder.mkdirs())
        val bitmap = compose.onNodeWithTag("picture_host").captureToImage().asAndroidBitmap()
        try {
            java.io.File(folder, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }
}
