package org.example.project.scheduler.platform

/** What a device plays: a part of a saved file, and the names the system shows for it. */
data class Track(
    val videoId: String,
    val startMillis: Long = 0L,
    /** Null: the file's end. */
    val endMillis: Long? = null,
    /** On the earbuds and nowhere else. */
    val onEarbuds: Boolean = false,
    val title: String = "",
    val playlist: String = "",
)

/** How the track being played ended. */
sealed interface TrackEnd {
    data object Finished : TrackEnd

    /** The earbuds it was played on are gone. */
    data object EarbudsGone : TrackEnd

    /** This one cannot be played: the next might be. */
    data class Failed(val why: String) : TrackEnd

    /** Nothing can be played here now. */
    data class Refused(val why: String) : TrackEnd
}

/** What reaches the player from outside the app, on any thread. */
interface PlaybackEvents {
    /** The earbuds' own pause and play: what they send when taken out of the ears, and put back. */
    fun onTakenOut()
    fun onPutBack()

    /** Something else has the sound for a while (a call, a voice that guides), then gives it back. */
    fun onInterrupted()
    fun onGivenBack()

    /** The buttons the system shows for what plays, and the one button of a headset: pressed by the user. */
    fun onPause()
    fun onPlay()
    fun onPlayPause()
    fun onNext()
    fun onStop()
}

/** Something to press on this device: [run] does it and answers what there is to say of it, null where it just worked. */
class AudioRemedy(val label: String, val note: String, val run: (onDone: (said: String?) -> Unit) -> Unit)

/**
 * The audio files and the one player of a device. Every call is answered off the caller's thread; a file is named by its
 * video's id ([org.example.project.scheduler.domain.AudioDomain.videoIdOf]), so two audios of one video share it.
 */
interface AudioPlatform {
    /** Why this device plays none, null where it can. */
    val unavailable: String?

    /** Every video saved here. */
    fun saved(): Set<String>

    /**
     * Saves the sound of [videoId]: [onDone] with its title (null where unknown), or with what went wrong. Never called
     * before the one before has answered.
     */
    fun save(videoId: String, onDone: (title: String?, error: String?) -> Unit)

    /** What is to be pressed for this device to save and play what it cannot; [failed]: a save just failed. Null: nothing. */
    fun remedy(failed: Boolean): AudioRemedy? = null

    fun earbudsConnected(): Boolean

    /**
     * What was playing stops: [track] comes next, once it is saved. A system that stops what it does not see at work is told
     * of it now, while the app is still on the screen.
     */
    fun waitFor(track: Track) = stop()

    /** Plays [track] in place of what was playing. [onEnd] is called once, unless [stop] or another [play] came first. */
    fun play(track: Track, onEnd: (TrackEnd) -> Unit)

    fun pause()

    fun resume()

    /** Nothing plays any more, and nothing will before the next [waitFor] or [play]. */
    fun stop()

    /** [AppVolume] changed: what plays follows it. */
    fun volumeChanged() = Unit

    /** [events] told of what the system and the earbuds ask for while something plays or is paused. */
    fun listen(events: PlaybackEvents)

    /** What this device does at bedtime beside closing the app, said under the setting. */
    val bedtimeNote: String

    /** Does it for a few seconds and undoes it: null where there is nothing to try. */
    val bedtimeTry: AudioRemedy? get() = null
}

/** A device that saves and plays nothing, for the reason [unavailable]. */
class NoAudioPlatform(override val unavailable: String, override val bedtimeNote: String) : AudioPlatform {
    override fun saved(): Set<String> = emptySet()
    override fun save(videoId: String, onDone: (title: String?, error: String?) -> Unit) = onDone(null, unavailable)
    override fun earbudsConnected(): Boolean = false
    override fun play(track: Track, onEnd: (TrackEnd) -> Unit) = onEnd(TrackEnd.Refused(unavailable))
    override fun pause() = Unit
    override fun resume() = Unit
    override fun stop() = Unit
    override fun listen(events: PlaybackEvents) = Unit
}

expect fun createAudioPlatform(): AudioPlatform

/** Closes the app on this device until [reopenAtMillis] or until it is opened, with what it can stop beside itself. */
expect fun closeAppForSleep(reopenAtMillis: Long)
