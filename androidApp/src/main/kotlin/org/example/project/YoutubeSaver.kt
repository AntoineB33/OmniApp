package org.example.project

import android.content.Context
import android.os.PowerManager
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.io.IOException
import org.example.project.scheduler.domain.AudioDomain
import org.example.project.scheduler.domain.YtDlp
import org.example.project.scheduler.platform.Diagnostics

/**
 * Saves the sound of a YouTube video on the phone: `yt-dlp`, which the youtubedl-android library runs on the Python and the
 * JavaScript engine it brings. Called on a thread of its own, one save at a time (`AudioPlayer`).
 *
 * YouTube changes, and an older yt-dlp no longer reads it: the newest is fetched from its authors before the first save, and
 * when a save fails — never by itself. The library's FFmpeg is left out: its version 0.18.1 cannot start
 * (youtubedl-android issue 369), and nothing here needs one, the sound being kept as YouTube has it.
 */
internal object YoutubeSaver {
    private const val SAVE_MILLIS = 15 * 60_000L
    private const val UPDATE_MILLIS = 90_000L
    private const val NEWEST_FOR_MILLIS = 3_600_000L
    private const val PROCESS = "save"

    private val tool get() = YoutubeDL.getInstance()
    private var ready = false

    /** When it was last found to be the newest. */
    private var newestAt = 0L

    fun save(context: Context, videoId: String, into: File): String? {
        val lock = (context.getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OmniApp:save")
        lock.acquire(2 * SAVE_MILLIS)
        try {
            if (!ready) {
                tool.init(context)
                ready = true
            }
            // The one the app was built with is as old as the app.
            val tried = tool.version(context) == null
            if (tried) update(context)
            return try {
                fetch(videoId, into)
            } catch (failure: IOException) {
                if (tried || !update(context)) throw failure
                fetch(videoId, into)
            }
        } finally {
            if (lock.isHeld) lock.release()
        }
    }

    private fun fetch(videoId: String, into: File): String? {
        val request = YoutubeDLRequest(AudioDomain.watchUrl(videoId))
        for ((name, value) in YtDlp.options(into.path, videoId)) if (value == null) request.addOption(name) else request.addOption(name, value)
        val limit = after(SAVE_MILLIS) { tool.destroyProcessById(PROCESS) }
        val done = try {
            tool.execute(request, PROCESS, false, null)
        } catch (failure: YoutubeDLException) {
            Diagnostics.log("yt-dlp: ${failure.message?.trim()?.takeLast(400)}")
            throw IOException(YtDlp.errorOf(failure.message.orEmpty()) ?: "yt-dlp failed.")
        } catch (_: YoutubeDL.CanceledException) {
            throw IOException("It took too long.")
        } finally {
            limit.interrupt()
        }
        if (into.listFiles().orEmpty().none { it.nameWithoutExtension == videoId }) throw IOException(YtDlp.NOTHING_SAVED)
        return YtDlp.titleOf(done.out)
    }

    /**
     * True where a newer yt-dlp is in place. One that does not start here — the Python the library brings has an age too — is
     * put aside for the one before it. The library reads its authors' answer with no limit of time: it is given one here.
     */
    private fun update(context: Context): Boolean {
        if (System.currentTimeMillis() - newestAt < NEWEST_FOR_MILLIS) return false
        val binary = File(File(File(context.noBackupFilesDir, YoutubeDL.baseName), YoutubeDL.ytdlpDirName), YoutubeDL.ytdlpBin)
        val before = File(context.cacheDir, "yt-dlp.before")
        var status: YoutubeDL.UpdateStatus? = null
        val work = Thread({
            runCatching { status = tool.updateYoutubeDL(context, YoutubeDL.UpdateChannel.STABLE) }
                .onFailure { Diagnostics.log("yt-dlp not updated: ${it.message}") }
        }, "yt-dlp-update")
        binary.copyTo(before, overwrite = true)
        work.start()
        work.join(UPDATE_MILLIS)
        if (status != null) newestAt = System.currentTimeMillis()
        if (status != YoutubeDL.UpdateStatus.DONE) return false
        val version = runCatching { tool.execute(YoutubeDLRequest(emptyList<String>()).addOption("--version"), null, false, null).out.trim() }
        Diagnostics.log("yt-dlp ${version.getOrElse { "updated, and does not start: ${it.message?.trim()?.takeLast(200)}" }}")
        if (version.isSuccess) return true
        before.copyTo(binary, overwrite = true)
        return false
    }

    private fun after(millis: Long, work: () -> Unit): Thread =
        Thread({
            val over = runCatching { Thread.sleep(millis) }.isSuccess
            if (over) work()
        }, "save-limit").apply {
            isDaemon = true
            start()
        }
}
