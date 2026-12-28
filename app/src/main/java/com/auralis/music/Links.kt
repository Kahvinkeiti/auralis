package com.auralis.music

import android.net.Uri

sealed interface Link {
    data class YouTube(val embed: String, val url: String) : Link
    data class Spotify(val url: String) : Link
}

fun parseLink(text: String): Link? {
    val raw = text.trim()
    val uri = Uri.parse(if ("://" in raw) raw else "https://$raw")
    if (uri.scheme !in listOf("http", "https")) return null
    val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
    if (host == "open.spotify.com") {
        val ok = uri.pathSegments.any { it in listOf("track", "album", "artist", "playlist") }
        return if (ok) Link.Spotify(uri.toString()) else null
    }
    val video = when (host) {
        "youtu.be" -> uri.pathSegments.firstOrNull()
        "youtube.com", "m.youtube.com", "music.youtube.com" ->
            if (uri.path == "/watch") uri.getQueryParameter("v") else null
        else -> return null
    }?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{11}")) }
    if (video != null) return Link.YouTube(
        "https://www.youtube.com/embed/$video?playsinline=1", "https://youtu.be/$video")
    val list = uri.getQueryParameter("list")?.takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) } ?: return null
    return Link.YouTube("https://www.youtube.com/embed/videoseries?list=$list",
        "https://www.youtube.com/playlist?list=$list")
}
