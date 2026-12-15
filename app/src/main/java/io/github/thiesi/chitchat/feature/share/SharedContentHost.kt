package io.github.thiesi.chitchat.feature.share

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.thiesi.chitchat.core.media.AttachmentPickSource
import io.github.thiesi.chitchat.core.share.PendingShare
import io.github.thiesi.chitchat.core.share.ShareTarget
import io.github.thiesi.chitchat.core.ui.AttachmentControls
import io.github.thiesi.chitchat.core.ui.PickedFile

internal val LocalPendingShare = staticCompositionLocalOf<PendingShare?> { null }

/**
 * Puts what was shared into the chosen conversation's message field (docs/milestones/share-in.md), through the same calls as typing and
 * picking: [addText] is the draft's own guarded update and the file becomes a picked file, which the pane admits once.
 * The share keeps both until they're in, so turning the phone meanwhile loses nothing.
 * [draftState]: anything whose change may make a refused text acceptable. [entered]: the conversation has loaded or failed
 * to; before that nobody can say whether files are possible here.
 */
@Composable
internal fun <D : Any> SharedContentHost(target: ShareTarget, controls: AttachmentControls<D>, draftState: Any?, entered: Boolean,
    addText: (String) -> Boolean) {
    val shares = LocalPendingShare.current ?: return
    val placement = shares.placement.collectAsStateWithLifecycle().value?.takeIf { it.target == target }
    val text = placement?.text
    LaunchedEffect(text, if (text == null) null else draftState) { if (text != null && addText(text)) shares.textPlaced(text) }
    val file = placement?.file
    val free = entered && controls.picked == null
    LaunchedEffect(file, free) {
        if (file != null && free)
            controls.picked = PickedFile(file.open(), AttachmentPickSource.FILE, original = null) { shares.filePlaced(file) }
    }
}
