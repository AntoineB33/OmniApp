package org.example.project.scheduler.domain

/** What `yt-dlp` is asked, and how its answer is read: the same on the computer and on the phone. */
object YtDlp {
    /** An option and its argument, if it has one; the address of the video comes after them all. */
    fun options(folder: String, videoId: String): List<Pair<String, String?>> = listOf(
        "--ignore-config" to null,
        "--no-playlist" to null,
        "--force-overwrites" to null,
        "--encoding" to "utf-8",
        // The sound alone, as YouTube holds it: nothing is converted, so nothing is lost and no other tool is needed. WebM
        // first: its MP4 comes in fragments, which yt-dlp warns that not every player reads.
        "--format" to "bestaudio[ext=webm]/bestaudio",
        // One that is live would be saved for as long as it lasts.
        "--match-filters" to "!is_live",
        "--no-simulate" to null,
        "--print" to "title",
        "--output" to folder.replace("%", "%%") + "/$videoId.%(ext)s",
    )

    fun titleOf(output: String): String? = output.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }

    const val NOTHING_SAVED: String = "Nothing to save: a live video is saved once it is over."

    private val NO_NETWORK = Regex("urlopen error|getaddrinfo|resolve|No address associated|Network is unreachable|timed out", RegexOption.IGNORE_CASE)
    private val ABOUT = Regex("^(ERROR: *)?(\\[[\\w:+-]+\\] *)?([A-Za-z0-9_-]{11}: *)?")

    /** What went wrong, for the user: the last error said, without what is meant for the tool's own authors. */
    fun errorOf(errors: String): String? {
        val said = errors.lineSequence().map { it.trim() }.lastOrNull { it.startsWith("ERROR") } ?: return null
        if (NO_NETWORK.containsMatchIn(said)) return "YouTube could not be reached."
        return said.replace(ABOUT, "").substringBefore("; please report this issue").substringBefore(". Use --cookies").trim().ifEmpty { null }
    }
}
