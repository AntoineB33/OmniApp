package org.example.project.scheduler.platform

import java.io.File
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import kotlin.concurrent.thread
import org.example.project.scheduler.domain.AudioDomain
import org.example.project.scheduler.domain.YtDlp
import org.example.project.scheduler.persistence.stateDirectory

actual fun createAudioPlatform(): AudioPlatform = JvmAudioPlatform(File(stateDirectory(), "audio"))

/** The app's own close, as its window's button does it: set by `desktopApp`'s `main`. */
object DesktopAppClose {
    @Volatile
    var close: () -> Unit = {}
}

/** The radios of a computer are left on: what else runs on it in the night may need them. */
actual fun closeAppForSleep(reopenAtMillis: Long) {
    Diagnostics.log("sleep time: closing the app")
    thread(name = "sleep-time") {
        DesktopReopen.arm(reopenAtMillis)
        DesktopAppClose.close()
    }
}

/**
 * The computer's: `yt-dlp` saves the sound of a video as it is, `ffmpeg` decodes the part played, and a Java sound line plays
 * it — on the earbuds' own output, whatever the default one is ([WornOutputs]). On Windows the earbuds say they are taken out
 * and put back through its media controls ([WindowsMediaControls]); elsewhere, only that they are gone.
 */
internal class JvmAudioPlatform(private val dir: File) : AudioPlatform {
    override val unavailable: String? = null

    override val bedtimeNote: String
        get() = "On this computer only the app closes: Wi-Fi and Bluetooth stay on. " +
            if (DesktopReopen.possible) "It opens again when the sleep ends, or three minutes before an alarm or a timer rings in the night."
            else "Its alarms ring again once you open it."

    private fun files(): List<File> = dir.listFiles { f -> f.extension !in UNFINISHED && f.length() > 0 }.orEmpty().toList()

    private fun filesOf(videoId: String): List<File> = files().filter { it.nameWithoutExtension == videoId }

    override fun saved(): Set<String> = files().mapTo(HashSet()) { it.nameWithoutExtension }

    override fun save(videoId: String, onDone: (title: String?, error: String?) -> Unit) {
        if (TestAudio.refuses("save", videoId)) return onDone(null, "a test saves nothing")
        thread(isDaemon = true, name = "audio-save") {
            val (title, error) = runCatching { fetch(videoId) }.getOrElse { null to (it.message ?: "could not be saved") }
            onDone(title, error)
        }
    }

    private fun fetch(videoId: String): Pair<String?, String?> {
        val tool = DesktopTools.find("yt-dlp") ?: return null to DesktopTools.NO_YT_DLP
        dir.mkdirs()
        val before = filesOf(videoId)
        // YouTube's own script is run by Deno, or by Node where this computer has it instead.
        val runtime = if (DesktopTools.find("deno") != null) null else DesktopTools.find("node")
        val done = DesktopTools.run(
            listOf(tool.path) + YtDlp.options(dir.path, videoId).flatMap { (name, value) -> listOfNotNull(name, value) } +
                (if (runtime != null) listOf("--js-runtimes", "node:${runtime.path}") else emptyList()) + listOf("--", AudioDomain.watchUrl(videoId)),
            SAVE_MINUTES,
        )
        return when {
            done.exit != 0 -> null to (YtDlp.errorOf(done.err) ?: "yt-dlp failed (${done.exit}).")
            videoId !in saved() -> null to YtDlp.NOTHING_SAVED
            else -> {
                // Saved again as another type, it is the new one that is played.
                if (filesOf(videoId).size > before.size) before.forEach { it.delete() }
                YtDlp.titleOf(done.out) to null
            }
        }
    }

    override fun remedy(failed: Boolean): AudioRemedy? = DesktopTools.remedy(failed)

    override fun earbudsConnected(): Boolean = WornOutputs.connected(LINE)

    private class Playing(val track: Track, val onEnd: (TrackEnd) -> Unit) {
        @Volatile var stopped = false
        @Volatile var paused = false
        @Volatile var decoder: Process? = null
        @Volatile var line: SourceDataLine? = null
    }

    @Volatile private var playing: Playing? = null
    private var controls: WindowsMediaControls? = null
    private var events: PlaybackEvents? = null

    override fun listen(events: PlaybackEvents) {
        this.events = events
    }

    private fun show(status: WindowsMediaControls.Status, track: Track? = playing?.track) {
        if (!onWindows) return
        val shown = controls ?: WindowsMediaControls(::pressed).also { controls = it }
        shown.show(status, track?.title.orEmpty().ifBlank { "OmniApp" }, track?.playlist.orEmpty())
    }

    /** Windows does not say where a press comes from: one that may be the earbuds' is answered as theirs. */
    private fun pressed(button: WindowsMediaControls.Button) {
        val told = events ?: return
        when (button) {
            WindowsMediaControls.Button.Play -> told.onPutBack()
            WindowsMediaControls.Button.Pause, WindowsMediaControls.Button.Stop -> told.onTakenOut()
            WindowsMediaControls.Button.Next -> told.onNext()
        }
    }

    override fun play(track: Track, onEnd: (TrackEnd) -> Unit) {
        silence()
        if (TestAudio.refuses("audio", track.videoId)) return
        val mine = Playing(track, onEnd).also { playing = it }
        show(WindowsMediaControls.Status.Playing)
        thread(isDaemon = true, name = "audio-play") {
            val end = runCatching { sound(mine) }.getOrElse { TrackEnd.Failed(it.message ?: "could not be played") }
            mine.decoder?.destroyForcibly()
            runCatching { mine.line?.close() }
            if (!mine.stopped) onEnd(end)
        }
    }

    private fun sound(mine: Playing): TrackEnd {
        val track = mine.track
        val file = filesOf(track.videoId).firstOrNull() ?: return TrackEnd.Failed("not saved on this computer")
        val ffmpeg = DesktopTools.find("ffmpeg") ?: return TrackEnd.Refused(DesktopTools.NO_FFMPEG)
        val output = if (track.onEarbuds) WornOutputs.mixer(LINE) ?: return TrackEnd.EarbudsGone else null
        val command = buildList {
            addAll(listOf(ffmpeg.path, "-nostdin", "-v", "error", "-ss", seconds(track.startMillis)))
            track.endMillis?.let { addAll(listOf("-t", seconds(it - track.startMillis))) }
            addAll(listOf("-i", file.path, "-vn", "-f", "s16le", "-ar", RATE.toString(), "-ac", "2", "-"))
        }
        val decoder = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start().also { mine.decoder = it }
        val line = (if (output != null) AudioSystem.getMixer(output).getLine(LINE) else AudioSystem.getLine(LINE)) as SourceDataLine
        mine.line = line
        line.open(FORMAT)
        line.start()
        val buffer = ByteArray(RATE * FRAME_BYTES / 10)
        var heard = false
        var untilLook = LOOK_EVERY_CHUNKS
        decoder.inputStream.use { pcm ->
            while (!mine.stopped) {
                val read = pcm.readNBytes(buffer, 0, buffer.size).let { it - it % FRAME_BYTES }
                if (read <= 0) break
                heard = true
                val level = if (AppVolume.muted) 0f else AppVolume.level
                val scaled = AppVolume.scaledPcm16Le(buffer, read, level)
                // A pause cuts a write short: what is left of it is written once it goes on.
                var written = 0
                while (written < read && !mine.stopped) {
                    if (mine.paused) {
                        line.stop()
                        while (mine.paused && !mine.stopped) Thread.sleep(50)
                        line.start()
                    }
                    written += line.write(scaled, written, read - written)
                }
                // A line whose device is gone is written to without an error: every two seconds of sound, it is looked for.
                if (output != null && --untilLook == 0) {
                    untilLook = LOOK_EVERY_CHUNKS
                    if (!earbudsConnected()) return TrackEnd.EarbudsGone
                }
            }
        }
        if (!mine.stopped) line.drain()
        return if (heard) TrackEnd.Finished else TrackEnd.Failed("nothing to hear between its start and its end")
    }

    override fun pause() {
        val mine = playing ?: return
        mine.paused = true
        mine.line?.stop()
        show(WindowsMediaControls.Status.Paused)
    }

    override fun resume() {
        val mine = playing ?: return
        mine.line?.start()
        mine.paused = false
        show(WindowsMediaControls.Status.Playing)
    }

    override fun stop() {
        silence()
        if (controls != null) show(WindowsMediaControls.Status.Closed)
    }

    private fun silence() {
        val mine = playing ?: return
        playing = null
        mine.stopped = true
        mine.decoder?.destroyForcibly()
        runCatching { mine.line?.stop() }
        runCatching { mine.line?.flush() }
    }

    private companion object {
        const val RATE = 48_000
        const val FRAME_BYTES = 4
        const val LOOK_EVERY_CHUNKS = 20
        const val SAVE_MINUTES = 15L
        val UNFINISHED = setOf("part", "ytdl", "temp")
        val FORMAT = AudioFormat(RATE.toFloat(), 16, 2, true, false)
        val LINE = DataLine.Info(SourceDataLine::class.java, FORMAT)

        fun seconds(millis: Long): String = "${millis / 1000}.${(millis % 1000).toString().padStart(3, '0')}"
    }
}
