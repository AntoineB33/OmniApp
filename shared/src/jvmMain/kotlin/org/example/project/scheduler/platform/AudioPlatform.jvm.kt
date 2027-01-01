package org.example.project.scheduler.platform

import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.Mixer
import javax.sound.sampled.SourceDataLine
import kotlin.concurrent.thread
import org.example.project.scheduler.domain.AudioDomain
import org.example.project.scheduler.persistence.stateDirectory

actual fun createAudioPlatform(): AudioPlatform = JvmAudioPlatform(File(stateDirectory(), "audio"))

/** The app's own close, as its window's button does it: set by `desktopApp`'s `main`. Its alarms ring again once it is opened. */
object DesktopAppClose {
    @Volatile
    var close: () -> Unit = {}
}

/** The radios of a computer are left on: what else runs on it in the night may need them. */
actual fun closeAppForSleep(wakeAtMillis: Long) {
    Diagnostics.log("sleep time: closing the app")
    DesktopAppClose.close()
}

/**
 * The computer's: `yt-dlp` saves the sound of a video as it is, `ffmpeg` decodes the part played, and a Java sound line plays
 * it — on the earbuds' own output, whatever the default one is. Windows tells no application that earbuds were taken out of
 * the ears, only that they are gone: [listen] is never answered.
 */
internal class JvmAudioPlatform(private val dir: File) : AudioPlatform {
    override val unavailable: String? = null

    override val bedtimeNote: String =
        "On this computer only the app closes: Wi-Fi and Bluetooth stay on. Its alarms ring again once it is opened."

    private val saver = Executors.newSingleThreadExecutor { r -> Thread(r, "audio-save").apply { isDaemon = true } }

    private fun fileOf(videoId: String): File? =
        dir.listFiles { f -> f.nameWithoutExtension == videoId && f.extension !in UNFINISHED && f.length() > 0 }?.firstOrNull()

    override fun isSaved(videoId: String): Boolean = fileOf(videoId) != null

    override fun save(videoId: String, onDone: (title: String?, error: String?) -> Unit) {
        if (TestAudio.refuses("save", videoId)) return onDone(null, "a test saves nothing")
        saver.execute {
            val (title, error) = runCatching { fetch(videoId) }.getOrElse { null to (it.message ?: "could not be saved") }
            onDone(title, error)
        }
    }

    private fun fetch(videoId: String): Pair<String?, String?> {
        val tool = toolNamed("yt-dlp")
            ?: return null to "yt-dlp is not installed on this computer: run \"winget install yt-dlp.yt-dlp\" in a terminal, then save again."
        dir.mkdirs()
        val process = ProcessBuilder(
            tool.path, "--ignore-config", "--no-playlist", "--force-overwrites", "--encoding", "utf-8",
            "-f", "bestaudio[ext=m4a]/bestaudio", "--no-simulate", "--print", "title",
            "-o", File(dir, "$videoId.%(ext)s").path, "--", AudioDomain.watchUrl(videoId),
        ).start()
        process.outputStream.close()
        val errors = StringBuilder()
        val reader = thread(isDaemon = true, name = "audio-save-errors") { process.errorStream.bufferedReader().forEachLine { errors.appendLine(it) } }
        // Ended by this, its output ends too, so the read below cannot wait for ever.
        val limit = thread(isDaemon = true, name = "audio-save-limit") {
            runCatching { if (!process.waitFor(SAVE_MINUTES, TimeUnit.MINUTES)) process.destroyForcibly() }
        }
        val title = process.inputStream.bufferedReader(Charsets.UTF_8).readLines().firstOrNull { it.isNotBlank() }?.trim()
        val exit = process.waitFor()
        limit.interrupt()
        reader.join(1_000)
        return if (exit == 0 && isSaved(videoId)) title to null
        else null to (errors.lines().lastOrNull { it.startsWith("ERROR") }?.removePrefix("ERROR:")?.trim() ?: "yt-dlp failed ($exit).")
    }

    override fun earbudsConnected(): Boolean = earbuds() != null

    private fun earbuds(): Mixer.Info? =
        AudioSystem.getMixerInfo().firstOrNull { info ->
            isEarbuds(info.name) && runCatching { AudioSystem.getMixer(info).isLineSupported(DataLine.Info(SourceDataLine::class.java, FORMAT)) }.getOrDefault(false)
        }

    private class Playing(val onEnd: (TrackEnd) -> Unit) {
        @Volatile var stopped = false
        @Volatile var paused = false
        @Volatile var decoder: Process? = null
        @Volatile var line: SourceDataLine? = null
    }

    @Volatile private var playing: Playing? = null

    override fun play(videoId: String, startMillis: Long, endMillis: Long?, onEarbuds: Boolean, onEnd: (TrackEnd) -> Unit) {
        stop()
        if (TestAudio.refuses("audio", videoId)) return
        val mine = Playing(onEnd).also { playing = it }
        thread(isDaemon = true, name = "audio-play") {
            val end = runCatching { sound(mine, videoId, startMillis, endMillis, onEarbuds) }
                .getOrElse { TrackEnd.Failed(it.message ?: "could not be played") }
            mine.decoder?.destroyForcibly()
            runCatching { mine.line?.close() }
            if (!mine.stopped) onEnd(end)
        }
    }

    private fun sound(mine: Playing, videoId: String, startMillis: Long, endMillis: Long?, onEarbuds: Boolean): TrackEnd {
        val file = fileOf(videoId) ?: return TrackEnd.Failed("not saved on this computer")
        val ffmpeg = toolNamed("ffmpeg")
            ?: return TrackEnd.Failed("ffmpeg is not installed on this computer: run \"winget install Gyan.FFmpeg\" in a terminal.")
        val output = if (onEarbuds) earbuds() ?: return TrackEnd.EarbudsGone else null
        val command = buildList {
            addAll(listOf(ffmpeg.path, "-nostdin", "-v", "error", "-ss", seconds(startMillis)))
            if (endMillis != null) addAll(listOf("-t", seconds(endMillis - startMillis)))
            addAll(listOf("-i", file.path, "-vn", "-f", "s16le", "-ar", RATE.toString(), "-ac", "2", "-"))
        }
        val decoder = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start().also { mine.decoder = it }
        val info = DataLine.Info(SourceDataLine::class.java, FORMAT)
        val line = (if (output != null) AudioSystem.getMixer(output).getLine(info) else AudioSystem.getLine(info)) as SourceDataLine
        mine.line = line
        line.open(FORMAT)
        line.start()
        val buffer = ByteArray(RATE * FRAME_BYTES / 10)
        var heard = false
        var untilLook = LOOK_EVERY_CHUNKS
        decoder.inputStream.use { pcm ->
            while (!mine.stopped) {
                if (mine.paused) {
                    line.stop()
                    while (mine.paused && !mine.stopped) Thread.sleep(50)
                    line.start()
                }
                val read = pcm.readNBytes(buffer, 0, buffer.size).let { it - it % FRAME_BYTES }
                if (read <= 0) break
                heard = true
                val level = if (AppVolume.muted) 0f else AppVolume.level
                line.write(AppVolume.scaledPcm16Le(buffer, read, level), 0, read)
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
        playing?.paused = true
        playing?.line?.stop()
    }

    override fun resume() {
        playing?.line?.start()
        playing?.paused = false
    }

    override fun stop() {
        val mine = playing ?: return
        playing = null
        mine.stopped = true
        mine.decoder?.destroyForcibly()
        runCatching { mine.line?.stop() }
        runCatching { mine.line?.flush() }
    }

    override fun listen(events: EarbudEvents) = Unit

    companion object {
        private const val RATE = 48_000
        private const val FRAME_BYTES = 4
        private const val LOOK_EVERY_CHUNKS = 20
        private const val SAVE_MINUTES = 15L
        private val UNFINISHED = setOf("part", "ytdl", "temp")
        private val FORMAT = AudioFormat(RATE.toFloat(), 16, 2, true, false)
        private val EARBUD_NAMES = Regex("headphone|headset|casque|couteur|earbud|airpods|buds|\\bW[FH]-", RegexOption.IGNORE_CASE)
        private val VIRTUAL = Regex("voicemeeter|vb-audio|nvidia|virtual", RegexOption.IGNORE_CASE)

        /** Whether the sound output [name] is worn on the ears, by the name the system gives it (Windows': "Casque (WF-1000XM6)"). */
        internal fun isEarbuds(name: String): Boolean = EARBUD_NAMES.containsMatchIn(name) && !VIRTUAL.containsMatchIn(name)

        private fun seconds(millis: Long): String = "${millis / 1000}.${(millis % 1000).toString().padStart(3, '0')}"

        /** On the PATH, or where winget links what it installs: an app started before the install has an older PATH. */
        internal fun toolNamed(name: String): File? {
            val windows = System.getProperty("os.name").orEmpty().startsWith("Windows")
            val dirs = System.getenv("PATH").orEmpty().split(File.pathSeparator).filter { it.isNotBlank() } +
                listOfNotNull(System.getenv("LOCALAPPDATA")?.let { "$it/Microsoft/WinGet/Links" })
            return dirs.map { File(it, if (windows) "$name.exe" else name) }.firstOrNull { it.isFile }
        }
    }
}
