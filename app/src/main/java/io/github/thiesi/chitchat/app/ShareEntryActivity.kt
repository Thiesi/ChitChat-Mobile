package io.github.thiesi.chitchat.app

import android.app.Activity
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.content.IntentCompat
import io.github.thiesi.chitchat.ChitChatApplication
import io.github.thiesi.chitchat.core.media.pickedAttachmentRead
import io.github.thiesi.chitchat.core.share.MAX_SHARED_TEXT
import io.github.thiesi.chitchat.core.share.SharedContent
import io.github.thiesi.chitchat.core.share.SharedFile
import io.github.thiesi.chitchat.core.share.sharedAddressAllowed
import io.github.thiesi.chitchat.core.share.sharedText

/**
 * Where another app's share sheet arrives (docs/milestones/share-in.md): no UI, no history, not in recents. Like a
 * server link it hands over what came and starts MainActivity in the app's own task. The right to read the file goes
 * with that intent, because it ends with the screen that holds it.
 */
class ShareEntryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val address = sharedAddress(intent, packageName)
        if (savedInstanceState == null) (application as ChitChatApplication).shares.offer(
            sharedContentFrom(intent, address, applicationContext.contentResolver))
        openMain(address)
    }
}

/** The one file of a share, or null. */
internal fun sharedAddress(intent: Intent?, ownPackage: String): Uri? = intent?.takeIf { it.action == Intent.ACTION_SEND }
    ?.let { runCatching { IntentCompat.getParcelableExtra(it, Intent.EXTRA_STREAM, Uri::class.java) }.getOrNull() }
    ?.takeIf { sharedAddressAllowed(it.scheme, it.authority, ownPackage) }

internal fun sharedContentFrom(intent: Intent?, address: Uri?, resolver: ContentResolver): SharedContent? {
    if (intent?.action != Intent.ACTION_SEND) return null
    val text = runCatching { sharedText(intent.getCharSequenceExtra(Intent.EXTRA_TEXT), intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)
        .takeIf { address == null }) }.getOrNull()
    val file = address?.let { uri -> SharedFile { pickedAttachmentRead(resolver, uri) } }
    return when {
        text != null && text.length > MAX_SHARED_TEXT -> SharedContent(null, null, SharedContent.Problem.TOO_LONG)
        text == null && file == null -> SharedContent(null, null, SharedContent.Problem.UNREADABLE)
        else -> SharedContent(text, file)
    }
}
