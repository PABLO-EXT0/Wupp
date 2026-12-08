package com.wa.beastclient.core.links

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

/** What another app shared into Wupp: files, text, or both. */
internal data class IncomingShare(
    val uris: List<Uri>,
    val text: String?,
    val mimeType: String?
) {
    val isEmpty: Boolean get() = uris.isEmpty() && text.isNullOrBlank()
}

/**
 * Reads a share from another app. Apps send files in different ways: the usual stream extra,
 * a list of them, a content link sent as text, only the clip data, or the intent's own data.
 * All of them are read here so no share is dropped without a word.
 *
 * Only content links are taken. A raw file path, or a link to Wupp's own files ([ownPackage]),
 * could make Wupp read its private data, so those are never sent.
 *
 * Returns null when [intent] is not a share at all.
 */
internal fun readIncomingShare(intent: Intent?, ownPackage: String? = null): IncomingShare? {
    if (intent == null) return null
    val action = intent.action
    if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return null

    // A sender can put its own classes in the extras. Reading them then throws on older
    // Android, so each read is guarded and the clip data still gets a chance.
    val readable = { uri: Uri -> uri.isReadableShareUri(ownPackage) }
    val fromExtras = runCatching { streamExtraUris(intent) }.getOrDefault(emptyList()).filter(readable)
    val fromClip = runCatching { clipUris(intent) }.getOrDefault(emptyList()).filter(readable)
    val fromData = listOfNotNull(intent.data).filter(readable)
    val uris = fromExtras.ifEmpty { fromClip }.ifEmpty { fromData }.distinct()

    val text = runCatching { intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() }.getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?: runCatching { clipText(intent) }.getOrNull()

    return IncomingShare(uris = uris, text = text, mimeType = intent.type)
}

private fun streamExtraUris(intent: Intent): List<Uri> {
    runCatching {
        IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ?.mapNotNull { anyToShareUri(it) }
    }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
    runCatching {
        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
    }.getOrNull()?.let { return listOf(it) }
    // Some apps put the link in as text instead of a Uri.
    @Suppress("DEPRECATION")
    return when (val raw = runCatching { intent.extras?.get(Intent.EXTRA_STREAM) }.getOrNull()) {
        is List<*> -> raw.mapNotNull(::anyToShareUri)
        else -> listOfNotNull(anyToShareUri(raw))
    }
}

/** A list read from the extras can hold strings even when typed as Uri, so check each item. */
private fun anyToShareUri(item: Any?): Uri? = when (item) {
    is Uri -> item
    is String -> item.toShareUri()
    else -> null
}

private fun clipUris(intent: Intent): List<Uri> {
    val clip = intent.clipData ?: return emptyList()
    return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it)?.uri }
}

private fun clipText(intent: Intent): String? {
    val clip = intent.clipData ?: return null
    return (0 until clip.itemCount)
        .mapNotNull { clip.getItemAt(it)?.text?.toString()?.takeIf(String::isNotBlank) }
        .firstOrNull()
}

private fun String.toShareUri(): Uri? {
    val value = trim()
    if (value.isEmpty()) return null
    return if (value.startsWith("content://", ignoreCase = true)) Uri.parse(value) else null
}

private fun Uri.isReadableShareUri(ownPackage: String?): Boolean {
    if (!scheme.equals("content", ignoreCase = true)) return false
    val host = authority.orEmpty()
    if (host.isEmpty()) return false
    return ownPackage.isNullOrEmpty() || !(host == ownPackage || host.startsWith("$ownPackage."))
}
