package org.example.project.scheduler.platform

/** How the track being played ended. */
sealed interface TrackEnd {
    data object Finished : TrackEnd

    /** The earbuds it was played on are gone. */
    data object EarbudsGone : TrackEnd

    data class Failed(val why: String) : TrackEnd
}

/** What the earbuds ask for: taken out of the ears, and put back. */
interface EarbudEvents {
    fun onTakenOut()
    fun onPutBack()
}

/**
 * The audio files and the one player of a device. Every call is answered off the caller's thread; a file is named by its
 * video's id ([org.example.project.scheduler.domain.AudioDomain.videoIdOf]), so two audios of one video share it.
 */
interface AudioPlatform {
    /** Why this device plays none, null where it can. */
    val unavailable: String?

    fun isSaved(videoId: String): Boolean

    /** Saves the sound of [videoId]: [onDone] with its title (null where unknown), or with what went wrong. */
    fun save(videoId: String, onDone: (title: String?, error: String?) -> Unit)

    fun earbudsConnected(): Boolean

    /**
     * Plays the saved file of [videoId] from [startMillis] to [endMillis] (null: its end), in place of what was playing —
     * [onEarbuds]: on the earbuds and nowhere else. [onEnd] is called once, unless [stop] or another [play] came first.
     */
    fun play(videoId: String, startMillis: Long, endMillis: Long?, onEarbuds: Boolean, onEnd: (TrackEnd) -> Unit)

    fun pause()

    fun resume()

    fun stop()

    /** [events] told of the earbuds while something plays or is paused; on a device that hears nothing of them, never. */
    fun listen(events: EarbudEvents)

    /** What this device can stop at bedtime beside the app, said under the setting. */
    val bedtimeNote: String
}

/** A device that saves and plays nothing, for the reason [unavailable]. */
class NoAudioPlatform(override val unavailable: String, override val bedtimeNote: String) : AudioPlatform {
    override fun isSaved(videoId: String): Boolean = false
    override fun save(videoId: String, onDone: (title: String?, error: String?) -> Unit) = onDone(null, unavailable)
    override fun earbudsConnected(): Boolean = false
    override fun play(videoId: String, startMillis: Long, endMillis: Long?, onEarbuds: Boolean, onEnd: (TrackEnd) -> Unit) =
        onEnd(TrackEnd.Failed(unavailable))
    override fun pause() = Unit
    override fun resume() = Unit
    override fun stop() = Unit
    override fun listen(events: EarbudEvents) = Unit
}

expect fun createAudioPlatform(): AudioPlatform

/** Closes the app on this device until [wakeAtMillis] or until it is opened, with what it can stop beside itself. */
expect fun closeAppForSleep(wakeAtMillis: Long)
