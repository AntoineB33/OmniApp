package org.example.project.scheduler.platform

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal val onWindows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows")

/** The programs of this computer that save and decode the audios: `yt-dlp`, `ffmpeg`, and what runs YouTube's script for the first. */
internal object DesktopTools {
    class Result(val exit: Int, val out: String, val err: String) {
        fun lastLine(): String? = (out + "\n" + err).lines().map { it.substringAfterLast('\r').trim() }.lastOrNull { line -> line.any(Char::isLetter) }
    }

    /**
     * Where programs are: the PATH this process was started with, the one a program started now gets — what was installed
     * since is in it alone —, and where each system's installer puts them, which an app started from an icon is not told.
     */
    private fun folders(): List<String> {
        val now = if (!onWindows) emptyList() else listOf(
            registry(WinReg.HKEY_CURRENT_USER, "Environment"),
            registry(WinReg.HKEY_LOCAL_MACHINE, "SYSTEM\\CurrentControlSet\\Control\\Session Manager\\Environment"),
        )
        val known = if (onWindows) listOf(System.getenv("LOCALAPPDATA").orEmpty() + "\\Microsoft\\WinGet\\Links")
        else listOf("/opt/homebrew/bin", "/usr/local/bin", "/usr/bin", System.getProperty("user.home") + "/.local/bin")
        return (listOf(System.getenv("PATH").orEmpty()) + now).flatMap { it.split(File.pathSeparator) }.filter { it.isNotBlank() }.plus(known).distinct()
    }

    private val VARIABLE = Regex("%([^%;]+)%")

    private fun registry(root: WinReg.HKEY, key: String): String =
        runCatching { Advapi32Util.registryGetStringValue(root, key, "Path") }.getOrNull().orEmpty()
            .replace(VARIABLE) { System.getenv(it.groupValues[1]) ?: it.value }

    fun find(name: String): File? = folders().map { File(it, if (onWindows) "$name.exe" else name) }.firstOrNull { it.isFile }

    /** Runs [command] to its end, or to the end of its [minutes]. */
    fun run(command: List<String>, minutes: Long): Result {
        val builder = ProcessBuilder(command)
        // What it starts itself is looked for there too. Windows names it "Path": the name that is there is the one written.
        builder.environment().let { env -> env[env.keys.firstOrNull { it.equals("PATH", ignoreCase = true) } ?: "PATH"] = folders().joinToString(File.pathSeparator) }
        val process = builder.start()
        process.outputStream.close()
        var errors = ""
        val reader = thread(isDaemon = true, name = "tool-errors") { errors = process.errorStream.bufferedReader(Charsets.UTF_8).readText() }
        // Ended by this, with what it started, its output ends too: the read below cannot wait for ever.
        val limit = thread(isDaemon = true, name = "tool-limit") {
            runCatching {
                if (!process.waitFor(minutes, TimeUnit.MINUTES)) {
                    process.descendants().forEach { it.destroyForcibly() }
                    process.destroyForcibly()
                }
            }
        }
        val out = process.inputStream.bufferedReader(Charsets.UTF_8).readText()
        val exit = process.waitFor()
        limit.interrupt()
        reader.join(1_000)
        return Result(exit, out, errors)
    }

    // ----- What is missing ---------------------------------------------------------------------------------------

    const val NO_YT_DLP: String = "yt-dlp, which saves from YouTube, is not on this computer."
    const val NO_FFMPEG: String = "FFmpeg, which reads the audios, is not on this computer."
    private const val INSTALL_MINUTES = 20L

    /** What `winget` answers where there is nothing newer. */
    private const val NOTHING_NEWER = -1978335189

    fun remedy(failed: Boolean): AudioRemedy? {
        val saver = find("yt-dlp")
        return when {
            saver == null -> install("yt-dlp", "yt-dlp.yt-dlp", "$NO_YT_DLP Its installer, Windows' own (winget), brings FFmpeg and Deno too, which it needs.", NO_YT_DLP)
            find("ffmpeg") == null -> install("ffmpeg", "yt-dlp.FFmpeg", "$NO_FFMPEG It is installed by Windows' own installer (winget).", NO_FFMPEG)
            failed -> AudioRemedy("Update yt-dlp", "YouTube changes often, and an older yt-dlp no longer reads it.") { onDone -> inBackground(onDone) { update(saver) } }
            else -> null
        }
    }

    /** Elsewhere than on Windows, the user's own package manager has them, and its name is all there is to say. */
    private fun install(tool: String, id: String, note: String, missing: String): AudioRemedy? =
        if (!onWindows) null else AudioRemedy("Install $tool", note) { onDone ->
            inBackground(onDone) {
                val done = run(listOf("winget", "install") + package_(id), INSTALL_MINUTES)
                if (find(tool) != null) null else "$missing ${done.lastLine() ?: "winget failed (${done.exit})."}"
            }
        }

    private fun update(saver: File): String? {
        val byWinget = onWindows && "\\WinGet\\" in saver.path
        val done = if (byWinget) run(listOf("winget", "upgrade") + package_("yt-dlp.yt-dlp"), INSTALL_MINUTES) else run(listOf(saver.path, "-U"), INSTALL_MINUTES)
        return when {
            byWinget && done.exit == NOTHING_NEWER || "is up to date" in done.out -> "yt-dlp is already the newest."
            done.exit == 0 -> null
            else -> done.lastLine() ?: "Not updated (${done.exit})."
        }
    }

    private fun package_(id: String) = listOf("--id", id, "--exact", "--source", "winget", "--disable-interactivity")

    private fun inBackground(onDone: (String?) -> Unit, work: () -> String?) {
        thread(isDaemon = true, name = "tool-install") {
            onDone(runCatching(work).getOrElse { "It could not be started: ${it.message}" })
        }
    }
}
