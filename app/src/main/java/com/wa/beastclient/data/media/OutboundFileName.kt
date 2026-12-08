package com.wa.beastclient.data.media

private const val MAX_OUTBOUND_NAME = 120
private val BAD_NAME_CHARS = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')

/**
 * The file name a shared or picked document goes out with. WhatsApp shows the sender's real
 * name ("Invoice.pdf"), so Wupp keeps [displayName] and only cleans it up: no folders, no
 * characters a file system refuses, a sensible length, and an extension when it has none.
 * [extFromMime] is the extension the file's type suggests ("pdf"), used only as a fallback.
 */
internal fun outboundDocumentName(displayName: String?, extFromMime: String?, fallbackBase: String): String {
    val cleaned = displayName.orEmpty()
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .filter { it >= ' ' && it !in BAD_NAME_CHARS }
        .trim()
        .trim('.', ' ')
    val base = cleaned.ifEmpty { fallbackBase }
    val ownExt = base.substringAfterLast('.', "").takeIf { base.contains('.') && it.isNotEmpty() && it.length <= 10 && !it.contains(' ') }
    val ext = ownExt ?: extFromMime?.trim()?.trimStart('.')?.takeIf { it.isNotEmpty() && it != "bin" }
    val stem = if (ownExt != null) base.dropLast(ownExt.length + 1) else base
    val maxStem = MAX_OUTBOUND_NAME - (ext?.length?.plus(1) ?: 0)
    val shortStem = stem.take(maxStem).trimEnd('.', ' ').ifEmpty { fallbackBase }
    return if (ext != null) "$shortStem.$ext" else shortStem
}

/** File extension of a display name like "Report.docx" (lowercase), or null. */
internal fun extensionOfName(name: String?): String? {
    val n = name?.trim().orEmpty()
    if (!n.contains('.')) return null
    return n.substringAfterLast('.').lowercase().takeIf { it.isNotEmpty() && it.length <= 10 && !it.contains(' ') }
}
