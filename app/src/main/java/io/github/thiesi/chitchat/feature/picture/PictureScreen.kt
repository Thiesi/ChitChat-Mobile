package io.github.thiesi.chitchat.feature.picture

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.thiesi.chitchat.R
import io.github.thiesi.chitchat.core.policies.isRulesRefusal
import io.github.thiesi.chitchat.core.session.SessionPhase
import io.github.thiesi.chitchat.core.session.SessionState
import io.github.thiesi.chitchat.core.theme.ChitChatTheme
import io.github.thiesi.chitchat.core.theme.Lantern
import io.github.thiesi.chitchat.core.theme.LanternOutlinedButton
import io.github.thiesi.chitchat.core.theme.LanternTextButton
import io.github.thiesi.chitchat.core.theme.lanternDialogEdge
import io.github.thiesi.chitchat.core.ui.DialogScrollBody
import io.github.thiesi.chitchat.core.ui.InlineError
import io.github.thiesi.chitchat.core.ui.Pebble
import io.github.thiesi.chitchat.core.ui.PrimaryButton
import io.github.thiesi.chitchat.core.ui.WarningNotice
import io.github.thiesi.chitchat.feature.account.accountError
import kotlin.math.roundToInt

/** Your profile picture: what people see now, a photo to crop, or Remove. The photo picker needs no storage permission. */
@Composable
fun PictureScreen(model: PictureViewModel<Uri>, session: SessionState, installation: String) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(model::picked) }
    var pickerMissing by remember { mutableStateOf(false) }
    PictureContent(model, session, installation, pickerMissing) {
        pickerMissing = try { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)); false }
            catch (_: android.content.ActivityNotFoundException) { true }
    }
}

@Composable
internal fun <S> PictureContent(model: PictureViewModel<S>, session: SessionState, installation: String, pickerMissing: Boolean = false,
    onChoose: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    DisposableEffect(model) { onDispose { if (activity?.isChangingConfigurations != true) model.leave() } }
    val ready = session.phase == SessionPhase.AUTHENTICATED && !session.busy && !session.refreshRequired && !session.storageWarning &&
        !session.updateRequired
    // On entry, and again once the session has settled after a return to the app.
    LaunchedEffect(model, ready) { if (ready) model.load() }
    val user = session.user ?: return
    val photo = state.picked
    val crop = state.crop
    if (photo != null && crop != null) {
        BackHandler(enabled = state.work == null, onBack = model::cancelCrop)
        CropStep(photo, crop, state, ready, onChange = model::crop, onCancel = model::cancelCrop, onUse = model::save)
        return
    }
    var removing by rememberSaveable { mutableStateOf(false) }
    val own = state.own
    val idle = ready && state.work == null && state.unknown == null
    Column(Modifier.fillMaxWidth().testTag("picture_screen"), verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Pebble(user.username, user.id, size = 128.dp)
        Text(stringResource(if (own?.version == null) R.string.picture_lead_none else R.string.picture_lead), Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center)
        state.notice?.let { Notice(it) }
        state.unknown?.let { WarningNotice(stringResource(if (it == PictureUnknown.SAVE) R.string.picture_unknown_save else R.string.picture_unknown_remove),
            stringResource(R.string.picture_unknown_body), Modifier.testTag("picture_unknown")) }
        Failure(state)
        if (pickerMissing) InlineError(stringResource(R.string.picture_no_picker))
        Working(state.work)
        when {
            state.unknown != null -> PrimaryButton(onClick = model::check, enabled = ready && state.work == null,
                modifier = Modifier.fillMaxWidth().testTag("picture_check")) { Text(stringResource(R.string.picture_check)) }
            own == null -> if (state.error != null) LanternOutlinedButton(onClick = model::load, enabled = idle,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("picture_retry")) { Text(stringResource(R.string.retry)) }
            !own.supported -> Text(stringResource(R.string.picture_unsupported, installation), Modifier.testTag("picture_unsupported"),
                color = ChitChatTheme.colors.textMuted, textAlign = TextAlign.Center)
            // #496: Choose only on the server's yes. Its no says why; not read yet (null) shows nothing. A picture the
            // account already has can still be removed below.
            session.uploadsAllowed != true -> if (session.uploadsAllowed == false) Text(stringResource(R.string.picture_not_allowed),
                Modifier.testTag("picture_not_allowed"), color = ChitChatTheme.colors.textMuted, textAlign = TextAlign.Center)
            else -> {
                PrimaryButton(onClick = onChoose, enabled = idle, modifier = Modifier.fillMaxWidth().testTag("picture_choose")) {
                    Text(stringResource(if (own.version == null) R.string.picture_choose else R.string.picture_choose_other))
                }
                Text(stringResource(R.string.picture_privacy), style = MaterialTheme.typography.bodySmall, color = ChitChatTheme.colors.textMuted,
                    textAlign = TextAlign.Center)
            }
        }
        if (own?.version != null && state.unknown == null) LanternTextButton(onClick = { removing = true }, enabled = idle,
            modifier = Modifier.heightIn(min = 48.dp).testTag("picture_remove")) {
            Text(stringResource(R.string.picture_remove), color = if (idle) MaterialTheme.colorScheme.error else ChitChatTheme.colors.textMuted)
        }
    }
    if (removing) AlertDialog(onDismissRequest = { removing = false }, modifier = Modifier.testTag("picture_remove_dialog").lanternDialogEdge(),
        title = { Text(stringResource(R.string.picture_remove_title)) },
        text = { DialogScrollBody { Text(stringResource(R.string.picture_remove_body)) } },
        dismissButton = { TextButton(onClick = { removing = false }, Modifier.testTag("picture_remove_cancel")) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { TextButton(onClick = { removing = false; model.remove() }, Modifier.testTag("picture_remove_confirm")) {
            Text(stringResource(R.string.picture_remove_confirm), color = MaterialTheme.colorScheme.error)
        } })
}

@Composable
private fun Notice(notice: PictureNotice) {
    val text = stringResource(when (notice) {
        PictureNotice.SAVED -> R.string.picture_saved
        PictureNotice.REMOVED -> R.string.picture_removed
        PictureNotice.NOT_SAVED -> R.string.picture_not_saved
        PictureNotice.NOT_REMOVED -> R.string.picture_not_removed
        PictureNotice.UNREADABLE -> R.string.picture_unreadable
        PictureNotice.REFUSED -> R.string.picture_refused
    })
    if (notice == PictureNotice.SAVED || notice == PictureNotice.REMOVED) Text(text, Modifier.testTag("picture_notice")
        .semantics { liveRegion = LiveRegionMode.Polite }, textAlign = TextAlign.Center)
    else Box(Modifier.testTag("picture_notice")) { InlineError(text) }
}

/** The server's community rules have their own dialog (O3b3a); everything else is said here. */
@Composable
private fun Failure(state: PictureUiState) {
    state.error?.takeUnless { it.isRulesRefusal() }?.let { Box(Modifier.testTag("picture_error")) { InlineError(accountError(it, refreshShown = false)) } }
}

@Composable
private fun Working(work: PictureWork?) {
    val text = when (work) {
        PictureWork.OPENING -> R.string.picture_opening
        PictureWork.SAVING -> R.string.picture_saving
        PictureWork.REMOVING -> R.string.picture_removing
        PictureWork.CHECKING, PictureWork.READING -> R.string.picture_checking
        null -> return
    }
    Row(Modifier.testTag("picture_working").semantics { liveRegion = LiveRegionMode.Polite }, horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        Text(stringResource(text))
    }
}

/** The photo under a round window: what's inside the circle is what people see. Fingers, buttons and TalkBack actions all work. */
@Composable
private fun CropStep(photo: PickedPicture, crop: PictureCrop, state: PictureUiState, ready: Boolean, onChange: ((PictureCrop) -> PictureCrop) -> Unit,
    onCancel: () -> Unit, onUse: () -> Unit) {
    val idle = state.work == null
    val change by rememberUpdatedState(onChange)
    val image = remember(photo) { photo.bitmap?.asImageBitmap() }
    val label = stringResource(R.string.picture_crop_area)
    val zoomed = stringResource(R.string.picture_crop_zoom, (crop.zoom * 100).roundToInt())
    val left = stringResource(R.string.picture_crop_left); val right = stringResource(R.string.picture_crop_right)
    val up = stringResource(R.string.picture_crop_up); val down = stringResource(R.string.picture_crop_down)
    fun nudge(x: Float, y: Float): Boolean { if (idle) change { it.moved(x * PictureCrop.NUDGE, y * PictureCrop.NUDGE) }; return idle }
    Column(Modifier.fillMaxWidth().testTag("picture_crop"), verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.picture_crop_lead), Modifier.fillMaxWidth())
        val outside = ChitChatTheme.colors.ground.copy(alpha = 0.72f)
        // Held sideways, the whole square still fits beside the buttons' scroll.
        val widest = with(LocalDensity.current) { (LocalWindowInfo.current.containerSize.height * 0.55f).toDp() }.coerceAtMost(360.dp)
        Canvas(Modifier.widthIn(max = widest).fillMaxWidth().aspectRatio(1f).clipToBounds().testTag("picture_crop_area")
            .semantics {
                contentDescription = label; stateDescription = zoomed
                customActions = listOf(CustomAccessibilityAction(left) { nudge(-1f, 0f) }, CustomAccessibilityAction(right) { nudge(1f, 0f) },
                    CustomAccessibilityAction(up) { nudge(0f, -1f) }, CustomAccessibilityAction(down) { nudge(0f, 1f) })
            }
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val width = size.width.toFloat()
                    change { it.zoomed(zoom, centroid.x / width - 0.5f, centroid.y / width - 0.5f).moved(pan.x / width, pan.y / width) }
                }
            }) {
            val scale = size.width / crop.side
            if (image != null) drawImage(image, dstOffset = IntOffset((-crop.left * scale).roundToInt(), (-crop.top * scale).roundToInt()),
                dstSize = IntSize((image.width * scale).roundToInt(), (image.height * scale).roundToInt()), filterQuality = FilterQuality.Medium)
            drawPath(Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(0f, 0f, size.width, size.height)); addOval(Rect(0f, 0f, size.width, size.height))
            }, outside)
        }
        Row(Modifier.testTag("picture_crop_tools"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tool(R.drawable.ic_zoom_out, R.string.viewer_zoom_out, idle && crop.zoom > 1f, "picture_zoom_out") { onChange { it.zoomed(1 / PictureCrop.STEP) } }
            Tool(R.drawable.ic_zoom_in, R.string.viewer_zoom_in, idle && crop.zoom < crop.maxZoom, "picture_zoom_in") { onChange { it.zoomed(PictureCrop.STEP) } }
            Tool(R.drawable.ic_zoom_reset, R.string.picture_crop_reset, idle && crop.changed, "picture_zoom_reset") { onChange { PictureCrop(it.width, it.height) } }
        }
        Failure(state)
        Working(state.work)
        PrimaryButton(onClick = onUse, enabled = ready && idle, modifier = Modifier.fillMaxWidth().testTag("picture_use")) {
            Text(stringResource(R.string.picture_use))
        }
        LanternTextButton(onClick = onCancel, enabled = idle, modifier = Modifier.heightIn(min = 48.dp).testTag("picture_crop_cancel")) {
            Text(stringResource(R.string.cancel))
        }
    }
}

@Composable
private fun Tool(icon: Int, label: Int, enabled: Boolean, tag: String, onClick: () -> Unit) =
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(Lantern.target).testTag(tag)) {
        Icon(painterResource(icon), contentDescription = stringResource(label))
    }
