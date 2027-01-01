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

/** Told the title of each video saved. */
private typealias OnTitle = (videoId: String, title: String) -> Unit

/**
 * **The one player of this device**: a playlist's audios one after the other, round after round, until it is stopped — or one
 * audio alone, to hear where it is cut.
 *
 * A playlist starts at a press of its Play and at nothing else. With [PlaylistElement.onlyWithEarbuds] it needs the earbuds
 * connected, plays on them alone, and pauses when they are taken out; put back in, they go on with what they paused, never
 * with what the user paused or stopped. A call pauses it too, and it goes on after the call, unless the earbuds were taken
 * out meanwhile.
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

    /** What holds it paused: it goes on by itself once none is left, and nothing but a press lifts the user's own. */
    private enum class Cause(val message: String?) {
        User(null),
        Earbuds("Paused by the earbuds, or by a media key."),
        Interruption("Paused: something else has the sound."),
    }

    /** The [AudioRemedy] pressed: running, then what there is to say of it. */
    data class Fix(val label: String, val running: Boolean, val said: String? = null)

    private val _now = MutableStateFlow(Now())
    val now: StateFlow<Now> = _now.asStateFlow()

    private val _saving = MutableStateFlow<Set<String>>(emptySet())

    /** The video being saved, and those waiting for it. */
    val saving: StateFlow<Set<String>> = _saving.asStateFlow()

    private val _saved = MutableStateFlow<Set<String>>(emptySet())

    /** The videos saved on this device. */
    val saved: StateFlow<Set<String>> = _saved.asStateFlow()

    private val _errors = MutableStateFlow<Map<String, String>>(emptyMap())

    /** What went wrong the last time each video was saved. */
    val errors: StateFlow<Map<String, String>> = _errors.asStateFlow()

    private val _remedy = MutableStateFlow<AudioRemedy?>(null)

    /** What is to be pressed for this device to save and play what it cannot. */
    val remedy: StateFlow<AudioRemedy?> = _remedy.asStateFlow()

    private val _fix = MutableStateFlow<Fix?>(null)
    val fix: StateFlow<Fix?> = _fix.asStateFlow()

    val unavailable: String? get() = platform.unavailable
    val bedtimeNote: String get() = platform.bedtimeNote
    val bedtimeTry: AudioRemedy? get() = platform.bedtimeTry

    init {
        platform.listen(object : PlaybackEvents {
            override fun onTakenOut() = step { pausedFor(Cause.Earbuds) }
            override fun onPutBack() = step { overFor(Cause.Earbuds) }
            override fun onInterrupted() = step { pausedFor(Cause.Interruption) }
            override fun onGivenBack() = step { overFor(Cause.Interruption) }
            override fun onPause() = pause()
            override fun onPlay() = resume()
            override fun onPlayPause() = step { if (pausedBy.isEmpty()) pausedFor(Cause.User) else resumeNow() }
            override fun onNext() = skip()
            override fun onStop() = stop()
        })
        step {
            _saved.value = platform.saved()
            _remedy.value = platform.remedy(failed = false)
        }
    }

    private fun step(block: () -> Unit) {
        scope.launch { block() }
    }

    // ----- Saving ----------------------------------------------------------------------------------------------

    /** What waits for each video asked for, and the order they are saved in: one at a time. */
    private val asked = HashMap<String, MutableList<(title: String?, error: String?) -> Unit>>()
    private val line = ArrayDeque<String>()
    private var busy: String? = null

    /** Saves [videoIds] in their order, a saved one again. */
    fun save(videoIds: List<String>, onTitle: OnTitle) = step {
        for (id in videoIds.distinct()) ask(id, first = false) { title, _ -> title?.let { onTitle(id, it) } }
    }

    private fun ask(videoId: String, first: Boolean, onDone: (title: String?, error: String?) -> Unit) {
        asked.getOrPut(videoId) { ArrayList() } += onDone
        if (videoId != busy) {
            if (first) {
                line.remove(videoId)
                line.addFirst(videoId)
            } else if (videoId !in line) {
                line.addLast(videoId)
            }
        }
        _saving.update { it + videoId }
        _errors.update { it - videoId }
        saveNext()
    }

    private fun saveNext() {
        if (busy != null) return
        val videoId = line.removeFirstOrNull() ?: return
        busy = videoId
        platform.save(videoId) { title, error ->
            step {
                busy = null
                _saving.update { it - videoId }
                if (error != null) _errors.update { it + (videoId to error) } else _saved.update { it + videoId }
                _remedy.value = platform.remedy(failed = error != null)
                asked.remove(videoId).orEmpty().forEach { it(title, error) }
                saveNext()
            }
        }
    }

    fun fix(remedy: AudioRemedy) = step {
        if (_fix.value?.running == true) return@step
        _fix.value = Fix(remedy.label, running = true)
        remedy.run { said ->
            step {
                _fix.value = Fix(remedy.label, running = false, said)
                if (said != null) return@step
                _errors.value = emptyMap()
                _remedy.value = platform.remedy(failed = false)
            }
        }
    }

    // ----- Playing ---------------------------------------------------------------------------------------------

    private var tracks: List<AudioElement> = emptyList()

    /** What comes next, its first one first: never empty while a playlist plays, so the next one can be saved meanwhile. */
    private var queue: List<AudioElement> = emptyList()
    private var shuffled = false
    private var onEarbuds = false
    private var repeats = false
    private var title = ""
    private var onTitle: OnTitle = { _, _ -> }
    private var failures = 0
    private val pausedBy = LinkedHashSet<Cause>()

    /** What could not be saved since Play was pressed: passed over until the next press, not asked for again at each round. */
    private val refused = HashMap<String, String>()

    /** What is played now; an answer about an earlier track is no longer about anything. */
    private var turn = 0

    /** [audios]: the account's, among which the playlist names its own. [onTitle]: of those this saves. */
    fun play(playlist: PlaylistElement, audios: List<AudioElement>, onTitle: OnTitle) = step {
        val byId = audios.associateBy { it.id }
        shuffled = playlist.random
        onEarbuds = playlist.onlyWithEarbuds
        repeats = true
        title = playlist.title
        start(playlist.id, playlist.audioIds.mapNotNull(byId::get), onTitle)
    }

    /** One audio, once, on whatever the device plays on. */
    fun listen(audio: AudioElement, onTitle: OnTitle) = step {
        shuffled = false
        onEarbuds = false
        repeats = false
        title = ""
        start(audio.id, listOf(audio), onTitle)
    }

    private fun start(owner: String, of: List<AudioElement>, onTitle: OnTitle) {
        halt()
        this.onTitle = onTitle
        tracks = of.filter { AudioDomain.videoIdOf(it.url) != null }
        queue = AudioDomain.round(tracks, shuffled, null, random)
        failures = 0
        refused.clear()
        _now.value = Now(owner)
        when {
            platform.unavailable != null -> stopped(platform.unavailable)
            tracks.isEmpty() -> stopped("Nothing to play: no audio with a YouTube link.")
            onEarbuds && !platform.earbudsConnected() -> stopped(CONNECT_EARBUDS)
            else -> next()
        }
    }

    private fun next() {
        val audio = queue.firstOrNull() ?: return stopped(null)
        queue = queue.drop(1)
        if (queue.isEmpty() && repeats) queue = AudioDomain.round(tracks, shuffled, audio, random)
        val videoId = AudioDomain.videoIdOf(audio.url) ?: return failed("no link")
        val track = Track(videoId, audio.startMillis, audio.endMillis, onEarbuds, audio.title, title)
        val mine = ++turn
        if (videoId in platform.saved()) return sound(audio, track, mine)
        refused[videoId]?.let { return failed(it) }
        _now.update { it.copy(audioId = audio.id, status = Status.Saving, message = null) }
        platform.waitFor(track)
        fetch(videoId) { named, error ->
            if (mine != turn) return@fetch
            if (error != null) failed(error) else sound(audio, track.copy(title = track.title.ifBlank { named.orEmpty() }), mine)
        }
    }

    /** Saved before what merely waits to be. */
    private fun fetch(videoId: String, onDone: (named: String?, error: String?) -> Unit) {
        val told = onTitle
        ask(videoId, first = true) { named, error ->
            named?.let { told(videoId, it) }
            error?.let { refused[videoId] = it }
            onDone(named, error)
        }
    }

    private fun sound(audio: AudioElement, track: Track, mine: Int) {
        // Asked again: saving it took a while.
        if (onEarbuds && !platform.earbudsConnected()) return stopped(CONNECT_EARBUDS)
        _now.update { it.copy(audioId = audio.id, status = Status.Playing, message = null) }
        platform.play(track) { end ->
            step {
                if (mine != turn) return@step
                when (end) {
                    TrackEnd.Finished -> {
                        failures = 0
                        next()
                    }
                    TrackEnd.EarbudsGone -> stopped("Stopped: the earbuds disconnected.")
                    is TrackEnd.Failed -> failed(end.why)
                    is TrackEnd.Refused -> stopped(end.why)
                }
            }
        }
        // Taken out of the ears while it was being saved: ready, and silent.
        if (pausedBy.isNotEmpty()) {
            platform.pause()
            tellPaused()
        }
        // Saved while this one is heard, the next one starts at once.
        val upcoming = queue.firstOrNull()?.let { AudioDomain.videoIdOf(it.url) } ?: return
        if (upcoming !in refused && upcoming !in platform.saved()) fetch(upcoming) { _, _ -> }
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
        pausedBy.clear()
        platform.stop()
    }

    private fun pausedFor(cause: Cause) {
        val status = _now.value.status
        if (status == Status.Stopped || !pausedBy.add(cause)) return
        if (status == Status.Playing) platform.pause()
        if (status != Status.Saving) tellPaused()
    }

    private fun tellPaused() =
        _now.update { it.copy(status = Status.Paused, message = if (Cause.User in pausedBy) null else pausedBy.first().message) }

    private fun overFor(cause: Cause) {
        if (!pausedBy.remove(cause) || _now.value.status != Status.Paused) return
        if (pausedBy.isEmpty()) goOn() else tellPaused()
    }

    fun pause() = step { pausedFor(Cause.User) }

    fun resume() = step { resumeNow() }

    private fun resumeNow() {
        pausedBy.clear()
        if (_now.value.status == Status.Paused) goOn()
    }

    private fun goOn() {
        if (onEarbuds && !platform.earbudsConnected()) return stopped(CONNECT_EARBUDS)
        _now.update { it.copy(status = Status.Playing, message = null) }
        platform.resume()
    }

    fun skip() = step {
        if (_now.value.status == Status.Stopped) return@step
        failures = 0
        pausedBy.clear()
        next()
    }

    fun stop() = step { if (_now.value.status != Status.Stopped) stopped(null) }

    companion object {
        const val CONNECT_EARBUDS: String = "Connect your earbuds, then press Play."

        private val made = lazy { AudioPlayer(createAudioPlatform()) }

        /** This device's. */
        val current: AudioPlayer by made

        /** [AppVolume] changed. */
        fun volumeChanged() {
            if (made.isInitialized()) current.platform.volumeChanged()
        }
    }
}
