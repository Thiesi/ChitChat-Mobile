package io.github.thiesi.chitchat.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.thiesi.chitchat.core.media.ProfilePictures

/** The app's profile pictures; absent in previews and component tests, where everyone shows their initial. */
val LocalProfilePictures = staticCompositionLocalOf<ProfilePictures?> { null }

/** [userId]'s picture once it's here, else null. Being composed is what asks for it. */
@Composable
internal fun profilePicture(userId: Long): ImageBitmap? {
    val pictures = LocalProfilePictures.current ?: return null
    val flow = remember(pictures, userId) { pictures.picture(userId) }
    DisposableEffect(pictures, userId) {
        pictures.shown(userId)
        onDispose { pictures.hidden(userId) }
    }
    val picture by flow.collectAsStateWithLifecycle()
    return picture
}
