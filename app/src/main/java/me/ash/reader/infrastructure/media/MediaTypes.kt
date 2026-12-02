package me.ash.reader.infrastructure.media

import java.util.Locale

/** Helpers for deciding whether a URL / MIME type is something the built-in player can play. */
object MediaTypes {

    private val audioExtensions =
        setOf("mp3", "m4a", "m4b", "aac", "ogg", "oga", "opus", "flac", "wav", "weba")
    private val videoExtensions = setOf("mp4", "m4v", "webm", "mov", "mkv", "3gp", "m3u8", "mpd")
    private val imageExtensions = setOf("jpg", "jpeg", "png", "gif", "webp", "avif", "bmp", "svg")

    private fun extensionOf(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val path = url.substringBefore('#').substringBefore('?').substringAfterLast('/')
        if (!path.contains('.')) return null
        return path.substringAfterLast('.').lowercase(Locale.ROOT)
    }

    fun isAudio(type: String?, url: String?): Boolean {
        val t = type?.lowercase(Locale.ROOT)
        if (t != null && t.startsWith("audio/")) return true
        if (t != null && t.startsWith("video/")) return false
        return extensionOf(url) in audioExtensions
    }

    fun isVideo(type: String?, url: String?): Boolean {
        val t = type?.lowercase(Locale.ROOT)
        if (t != null && t.startsWith("video/")) return true
        if (t != null && (t.contains("mpegurl") || t.contains("dash+xml"))) return true
        if (t != null && t.startsWith("audio/")) return false
        return extensionOf(url) in videoExtensions
    }

    fun isPlayable(type: String?, url: String?): Boolean = isAudio(type, url) || isVideo(type, url)

    fun isImage(type: String?, url: String?): Boolean {
        val t = type?.lowercase(Locale.ROOT)
        if (t != null && t.startsWith("image/")) return true
        if (t != null && t.isNotBlank()) return false
        // No type given: anything that is not obviously media is treated as an image, which
        // matches the previous behaviour of using the first enclosure as the thumbnail.
        return !isPlayable(null, url) || extensionOf(url) in imageExtensions
    }

    /** A readable fallback title for a media URL, e.g. "episode-42.mp3". */
    fun fileNameOf(url: String): String =
        url.substringBefore('#').substringBefore('?').trimEnd('/').substringAfterLast('/').ifBlank {
            url
        }
}
