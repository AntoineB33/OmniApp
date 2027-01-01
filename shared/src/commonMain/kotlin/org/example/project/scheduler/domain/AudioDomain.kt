package org.example.project.scheduler.domain

import kotlin.random.Random

/**
 * User 2027-01-01: *"The user must be able to save audios from Youtube, remove the start and ending, and add to a playlist
 * that plays only if the earbuds are on my ears and I hit the play button in the action section of an element."*
 *
 * **An audio** — the page it is from ([url]) and the part of it that is played: from [startMillis] to [endMillis] (null: its
 * end). The cut is these two marks, never a rewrite of the file, so it can be undone and moved. The file itself is each
 * device's own ([org.example.project.scheduler.platform.AudioPlatform]): it can be fetched again, so it is neither persisted
 * in the state nor synced.
 */
data class AudioElement(
    val id: String,
    val title: String = "",
    val url: String = "",
    val startMillis: Long = 0L,
    val endMillis: Long? = null,
)

/** **A playlist**: its audios in the order they were put there, played in a [random] order, [onlyWithEarbuds], by default. */
data class PlaylistElement(
    val id: String,
    val title: String = "",
    val audioIds: List<String> = emptyList(),
    val random: Boolean = true,
    val onlyWithEarbuds: Boolean = true,
)

object AudioDomain {
    fun mintAudioId(used: Collection<String>): String = mint("audio-", used)

    fun mintPlaylistId(used: Collection<String>): String = mint("playlist-", used)

    private fun mint(prefix: String, used: Collection<String>): String {
        val taken = used.toHashSet()
        var n = 1
        while (prefix + n in taken) n++
        return prefix + n
    }

    private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")

    /**
     * The id of the YouTube video [url] names, or null where it names none. What a device fetches is rebuilt from this id
     * alone ([watchUrl]) and the file is named by it: no other text of a (synced) link reaches a command or a path.
     */
    fun videoIdOf(url: String): String? {
        val rest = url.trim().removePrefix("https://").removePrefix("http://")
        val host = rest.substringBefore('/').substringBefore('?').lowercase()
        val path = rest.substringAfter('/', "").substringBefore('#')
        val id = when (host) {
            "youtu.be", "www.youtu.be" -> path.substringBefore('?').substringBefore('/')
            "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com" -> {
                val page = path.substringBefore('?')
                if (page.trimEnd('/') == "watch") {
                    path.substringAfter('?', "").split('&').firstOrNull { it.startsWith("v=") }?.removePrefix("v=")
                } else {
                    page.split('/').takeIf { it.size >= 2 && it[0] in setOf("shorts", "live", "embed") }?.get(1)
                }
            }
            else -> null
        }
        return id?.takeIf(VIDEO_ID::matches)
    }

    fun watchUrl(videoId: String, startMillis: Long = 0): String =
        "https://www.youtube.com/watch?v=$videoId" + if (startMillis >= 1000) "&t=${startMillis / 1000}s" else ""

    /** `83_500` as `1:23.5`, `3_600_000` as `1:00:00`. */
    fun formatPosition(millis: Long): String {
        val seconds = millis / 1000
        val h = seconds / 3600
        val m = seconds % 3600 / 60
        val two = { n: Long -> n.toString().padStart(2, '0') }
        val fraction = (millis % 1000).let { if (it == 0L) "" else "." + it.toString().padStart(3, '0').trimEnd('0') }
        return (if (h > 0) "$h:${two(m)}:" else "$m:") + two(seconds % 60) + fraction
    }

    /** `1:23`, `83`, `1:02:03.5` as milliseconds; null where it is no position. */
    fun parsePosition(text: String): Long? {
        val parts = text.trim().replace(',', '.').split(':')
        if (parts.size !in 1..3) return null
        val whole = parts.dropLast(1).map { p -> p.takeIf { it.isNotEmpty() && it.length <= 4 && it.all { c -> c in '0'..'9' } }?.toLong() ?: return null }
        val last = parts.last()
        if (!Regex("[0-9]{1,6}(\\.[0-9]{1,3})?").matches(last)) return null
        val millis = last.substringBefore('.').toLong() * 1000 + last.substringAfter('.', "").padEnd(3, '0').toLong()
        return whole.fold(0L) { total, n -> total * 60 + n } * 60_000L + millis
    }

    /** [entry] with a part that can be played: an end at or before its start is no end. */
    fun healed(entry: AudioElement): AudioElement {
        val start = entry.startMillis.coerceAtLeast(0L)
        return entry.copy(startMillis = start, endMillis = entry.endMillis?.takeIf { it > start })
    }

    fun detail(audio: AudioElement): String {
        if (videoIdOf(audio.url) == null) return if (audio.url.isBlank()) "no link" else "not a YouTube link"
        return if (audio.startMillis == 0L && audio.endMillis == null) "whole"
        else formatPosition(audio.startMillis) + " → " + (audio.endMillis?.let(::formatPosition) ?: "the end")
    }

    fun detail(playlist: PlaylistElement): String =
        "${playlist.audioIds.size} " + (if (playlist.audioIds.size == 1) "audio" else "audios") + if (playlist.random) " · random" else ""

    /**
     * One round of [tracks]: in their order, or shuffled — then never starting with [last], the one just heard, where there
     * is another to start with.
     */
    fun <T> round(tracks: List<T>, shuffled: Boolean, last: T?, random: Random): List<T> {
        if (!shuffled) return tracks
        val order = tracks.shuffled(random)
        return if (order.size > 1 && order.first() == last) order.drop(1) + order.first() else order
    }
}
