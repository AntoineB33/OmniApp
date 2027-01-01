package org.example.project.scheduler.platform

import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.example.project.scheduler.domain.AudioDomain
import org.example.project.scheduler.domain.AudioElement
import org.example.project.scheduler.domain.PlaylistElement

/**
 * **The one player of this device**: a playlist's audios one after the other, round after round, until it is stopped — or one
 * audio alone, to hear where it is cut.
 *
 * A playlist starts at a press of its Play and at nothing else. With [PlaylistElement.onlyWithEarbuds] it needs the earbuds
 * connected, plays on them alone, and pauses when they are taken out or disconnected; put back in, they go on with what they
 * paused, never with what the user paused or stopped.
 *
 * Presses, the platform's answers and the earbuds come from several threads: each is one step on [scope], which runs one at a
 * time.
 */
class AudioPlayer(
    private val platform: AudioPlatform,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1)),
    private val random: Random = Random.Default,
) {
    enum class Status { Saving, Playing, Paused, Stopped }

    /** [owner]: the playlist or the audio played. [message]: why it stopped or paused, where the user did not. */
    data class Now(val owner: String? = null, val audioId: String? = null, val status: Status = Status.Stopped, val message: String? = null)

    private val _now = MutableStateFlow(Now())
    val now: StateFlow<Now> = _now.asStateFlow()

    private val _saving = MutableStateFlow<Set<String>>(emptySet())

    /** The videos being saved. */
    val saving: StateFlow<Set<String>> = _saving.asStateFlow()

    private val _saved = MutableStateFlow<Set<String>>(emptySet())

    /** The videos this run of the app found or made saved: what makes a row that asks [isSaved] ask again. */
    val saved: StateFlow<Set<String>> = _saved.asStateFlow()

    private val _errors = MutableStateFlow<Map<String, String>>(emptyMap())

    /** What went wrong the last time each video was saved. */
    val errors: StateFlow<Map<String, String>> = _errors.asStateFlow()

    val unavailable: String? get() = platform.unavailable
    val bedtimeNote: String get() = platform.bedtimeNote

    private var tracks: List<AudioElement> = emptyList()
    private var queue: List<AudioElement> = emptyList()
    private var shuffled = false
    private var onEarbuds = false
    private var repeats = false
    private var failures = 0
    private var last: AudioElement? = null
    private var pausedByEarbuds = false

    /** What is played now; an answer about an earlier track is no longer about anything. */
    private var turn = 0

    init {
        platform.listen(object : EarbudEvents {
            override fun onTakenOut() = step {
                if (_now.value.status != Status.Playing) return@step
                platform.pause()
                pausedByEarbuds = true
                _now.update { it.copy(status = Status.Paused, message = "Paused by the earbuds.") }
            }

            override fun onPutBack() = step {
                if (_now.value.status == Status.Paused && pausedByEarbuds) resumeNow()
            }
        })
    }

    private fun step(block: () -> Unit) {
        scope.launch { block() }
    }

    fun isSaved(videoId: String): Boolean = platform.isSaved(videoId)

    fun save(videoId: String, onTitle: (String) -> Unit = {}) = step { saveNow(videoId) { title, _ -> title?.let(onTitle) } }

    private val waiting = HashMap<String, MutableList<(String?, String?) -> Unit>>()

    private fun saveNow(videoId: String, onDone: (String?, String?) -> Unit) {
        val asked = waiting[videoId]
        if (asked != null) {
            asked += onDone
            return
        }
        waiting[videoId] = mutableListOf(onDone)
        _saving.update { it + videoId }
        _errors.update { it - videoId }
        platform.save(videoId) { title, error ->
            step {
                _saving.update { it - videoId }
                if (error != null) _errors.update { it + (videoId to error) } else _saved.update { it + videoId }
                waiting.remove(videoId).orEmpty().forEach { it(title, error) }
            }
        }
    }

    fun play(playlist: PlaylistElement, audios: List<AudioElement>) = step {
        val byId = audios.associateBy { it.id }
        start(
            owner = playlist.id,
            of = playlist.audioIds.mapNotNull(byId::get).filter { AudioDomain.videoIdOf(it.url) != null },
            shuffled = playlist.random, onEarbuds = playlist.onlyWithEarbuds, repeats = true,
        )
    }

    /** One audio, once, on whatever the device plays on. */
    fun listen(audio: AudioElement) = step {
        start(audio.id, listOf(audio).filter { AudioDomain.videoIdOf(it.url) != null }, shuffled = false, onEarbuds = false, repeats = false)
    }

    private fun start(owner: String, of: List<AudioElement>, shuffled: Boolean, onEarbuds: Boolean, repeats: Boolean) {
        halt()
        tracks = of
        queue = emptyList()
        this.shuffled = shuffled
        this.onEarbuds = onEarbuds
        this.repeats = repeats
        failures = 0
        last = null
        _now.value = Now(owner)
        when {
            platform.unavailable != null -> stopped(platform.unavailable)
            of.isEmpty() -> stopped("Nothing to play: no audio with a YouTube link.")
            onEarbuds && !platform.earbudsConnected() -> stopped(CONNECT_EARBUDS)
            else -> next()
        }
    }

    private fun next() {
        if (queue.isEmpty()) {
            if (last != null && !repeats) return stopped(null)
            queue = AudioDomain.round(tracks, shuffled, last, random)
        }
        val audio = queue.first()
        queue = queue.drop(1)
        last = audio
        val videoId = AudioDomain.videoIdOf(audio.url) ?: return failed("no link")
        val mine = ++turn
        if (platform.isSaved(videoId)) return sound(audio, videoId, mine)
        _now.update { it.copy(audioId = audio.id, status = Status.Saving, message = null) }
        saveNow(videoId) { _, error ->
            if (mine != turn) return@saveNow
            if (error != null) failed(error) else sound(audio, videoId, mine)
        }
    }

    private fun sound(audio: AudioElement, videoId: String, mine: Int) {
        // Asked again: saving it took a while.
        if (onEarbuds && !platform.earbudsConnected()) return stopped(CONNECT_EARBUDS)
        pausedByEarbuds = false
        _now.update { it.copy(audioId = audio.id, status = Status.Playing, message = null) }
        platform.play(videoId, audio.startMillis, audio.endMillis, onEarbuds) { end ->
            step {
                if (mine != turn) return@step
                when (end) {
                    TrackEnd.Finished -> {
                        failures = 0
                        next()
                    }
                    TrackEnd.EarbudsGone -> stopped("Stopped: the earbuds disconnected.")
                    is TrackEnd.Failed -> failed(end.why)
                }
            }
        }
    }

    /** One that fails does not stop the others; all of them in a row do. */
    private fun failed(why: String) {
        failures++
        if (failures >= tracks.size) stopped(why) else next()
    }

    private fun stopped(message: String?) {
        halt()
        _now.update { Now(it.owner, null, Status.Stopped, message) }
    }

    private fun halt() {
        turn++
        pausedByEarbuds = false
        platform.stop()
    }

    fun pause() = step {
        if (_now.value.status != Status.Playing) return@step
        platform.pause()
        pausedByEarbuds = false
        _now.update { it.copy(status = Status.Paused, message = null) }
    }

    fun resume() = step { if (_now.value.status == Status.Paused) resumeNow() }

    private fun resumeNow() {
        if (onEarbuds && !platform.earbudsConnected()) return stopped(CONNECT_EARBUDS)
        pausedByEarbuds = false
        platform.resume()
        _now.update { it.copy(status = Status.Playing, message = null) }
    }

    fun skip() = step { if (_now.value.status != Status.Stopped) { halt(); next() } }

    fun stop() = step { stopped(null) }

    companion object {
        const val CONNECT_EARBUDS: String = "Connect your earbuds, then press Play."

        /** This device's. */
        val current: AudioPlayer by lazy { AudioPlayer(createAudioPlatform()) }
    }
}
