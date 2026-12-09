package org.example.project.scheduler.platform

import java.io.File
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileSystems
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds.ENTRY_CREATE
import java.nio.file.StandardWatchEventKinds.ENTRY_DELETE
import java.nio.file.StandardWatchEventKinds.ENTRY_MODIFY
import java.nio.file.StandardWatchEventKinds.OVERFLOW
import java.nio.file.WatchService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import org.example.project.scheduler.domain.MdDomain
import org.example.project.scheduler.persistence.stateDirectory

private fun onWindows(): Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows")

/** On Windows, where a terminal is opened by `start` (the build's other desktops: not yet). */
actual fun claudeCodeOpensHere(): Boolean = onWindows()

/**
 * The folder an account's md elements are in: the state directory's own, so a dev or test build (its own
 * `omniapp.stateDir`) never writes into the release app's; one per account, so a switch never mixes two accounts' notes.
 */
internal fun mdFolderOf(account: String): File =
    File(File(stateDirectory(), "md"), account.ifBlank { "unclaimed" }.replace(Regex("""[^A-Za-z0-9._-]"""), "_"))

/** The folder "Ask Claude Code" opens in: the last one opened, while it is open. */
@Volatile private var activeMdFolder: JvmMdFolder? = null

actual fun openMdFolder(account: String, onExternal: (List<MdDomain.FolderChange>) -> Unit): MdFolderHandle? =
    JvmMdFolder(mdFolderOf(account), onExternal).also { activeMdFolder = it }

/**
 * [MdFolderHandle] on a desktop. ONE worker thread reads and writes the folder, so a write never overwrites a change it
 * has not read back. What the app last wrote or read in each file (its hash, size and time) is kept in [seen], and in the
 * folder's [MANIFEST] across restarts, so a file edited while the app was closed is read back at the first write: a file
 * that differs from it was changed outside the app.
 */
internal class JvmMdFolder(
    private val dir: File,
    private val onExternal: (List<MdDomain.FolderChange>) -> Unit,
    watch: Boolean = true,
) : MdFolderHandle {
    override val path: String get() = dir.path

    private data class Seen(val hash: Long, val size: Long, val modified: Long)

    private val seen = HashMap<String, Seen>()
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "md-folder").apply { isDaemon = true } }
    private val readPending = AtomicBoolean(false)
    @Volatile private var watchService: WatchService? = null
    @Volatile private var closed = false

    init {
        worker.execute {
            dir.mkdirs()
            loadManifest()
            if (watch) startWatch()
        }
    }

    override fun write(files: Map<String, String>) = writeThen(files) {}

    /** [write], then [then] on the worker once the folder says it. */
    fun writeThen(files: Map<String, String>, then: () -> Unit) {
        if (closed) return
        worker.execute {
            runCatching { if (!readBack()) writeNow(files) }
            then()
        }
    }

    /** Waits until what was asked of the worker is done (tests). */
    fun settle() {
        val done = java.util.concurrent.CountDownLatch(1)
        worker.execute { done.countDown() }
        done.await(10, TimeUnit.SECONDS)
    }

    override fun close() {
        closed = true
        if (activeMdFolder === this) activeMdFolder = null
        runCatching { watchService?.close() }
        worker.shutdown()
    }

    /** Hands what was changed outside the app since it last wrote or read to [onExternal]: true when there was any. */
    private fun readBack(): Boolean {
        if (!dir.isDirectory) return false
        val changes = ArrayList<MdDomain.FolderChange>()
        val present = HashSet<String>()
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".md", ignoreCase = true) }.orEmpty()
        for (f in files) {
            val key = f.name.lowercase()
            present += key
            if (key == GUIDE) continue
            val was = seen[key]
            val size = f.length()
            val modified = f.lastModified()
            if (was != null && was.size == size && was.modified == modified) continue
            val bytes = runCatching { f.readBytes() }.getOrNull() ?: continue
            val hash = hash(bytes)
            seen[key] = Seen(hash, size, modified)
            if (was != null && was.hash == hash) continue
            changes += MdDomain.FolderChange(f.name, String(bytes, Charsets.UTF_8))
        }
        for (key in seen.keys.toList()) {
            if (key in present || key == GUIDE) continue
            seen.remove(key)
            changes += MdDomain.FolderChange(key, null)
        }
        saveManifest()
        if (changes.isEmpty()) return false
        runCatching { onExternal(changes) }
        return true
    }

    private fun writeNow(files: Map<String, String>) {
        dir.mkdirs()
        val wanted = files.keys.mapTo(HashSet()) { it.lowercase() }
        val onDisk = dir.listFiles { f -> f.isFile && f.name.endsWith(".md", ignoreCase = true) }.orEmpty().associateBy { it.name.lowercase() }
        // Only what the app wrote or read is taken out: a file it never saw is read back first, never deleted unread.
        for (key in seen.keys.toList()) {
            if (key in wanted) continue
            onDisk[key]?.delete()
            seen.remove(key)
        }
        for ((name, content) in files) {
            val key = name.lowercase()
            val bytes = content.toByteArray(Charsets.UTF_8)
            val hash = hash(bytes)
            val was = seen[key]
            val file = onDisk[key] ?: File(dir, name)
            if (was != null && was.hash == hash && file.isFile && file.length() == was.size && file.lastModified() == was.modified) continue
            file.writeBytes(bytes)
            seen[key] = Seen(hash, file.length(), file.lastModified())
        }
        saveManifest()
    }

    private fun startWatch() {
        val service = runCatching { FileSystems.getDefault().newWatchService() }.getOrNull() ?: return
        if (runCatching { dir.toPath().register(service, ENTRY_CREATE, ENTRY_MODIFY, ENTRY_DELETE) }.isFailure) {
            runCatching { service.close() }
            return
        }
        watchService = service
        // Blocked in `take` until the system has something to say: no timer, no poll.
        thread(isDaemon = true, name = "md-folder-watch") {
            try {
                while (true) {
                    val key = service.take()
                    val md = key.pollEvents().any { event ->
                        event.kind() == OVERFLOW || (event.context() as? Path)?.toString()?.endsWith(".md", ignoreCase = true) == true
                    }
                    key.reset()
                    // A burst is folded: one read-back waits on the worker at a time.
                    if (md && !closed && readPending.compareAndSet(false, true)) {
                        runCatching {
                            worker.execute {
                                readPending.set(false)
                                runCatching { readBack() }
                            }
                        }
                    }
                }
            } catch (_: ClosedWatchServiceException) {
                // Closed: nothing to watch any more.
            } catch (_: InterruptedException) {
                // The app is going away.
            }
        }
    }

    private fun loadManifest() {
        val file = File(dir, MANIFEST)
        if (!file.isFile) return
        runCatching {
            file.readLines(Charsets.UTF_8).forEach { line ->
                val parts = line.split('\t', limit = 4)
                if (parts.size == 4) seen[parts[3]] = Seen(parts[0].toLong(), parts[1].toLong(), parts[2].toLong())
            }
        }
    }

    private fun saveManifest() {
        runCatching {
            File(dir, MANIFEST).writeText(seen.entries.joinToString("") { (name, s) -> "${s.hash}\t${s.size}\t${s.modified}\t$name\n" }, Charsets.UTF_8)
        }
    }

    companion object {
        /** What the app last wrote or read in each file: never a `.md`, so never read back. */
        const val MANIFEST: String = ".omniapp-md-state"
        private val GUIDE = MdDomain.CLAUDE_GUIDE_FILE.lowercase()

        /** FNV-1a, 64 bits. */
        fun hash(bytes: ByteArray): Long {
            var h = -0x340d631b7bdddcdbL
            for (b in bytes) {
                h = h xor (b.toLong() and 0xff)
                h *= 0x100000001b3L
            }
            return h
        }
    }
}

actual fun openClaudeCodeOn(files: Map<String, String>, from: List<String>, onDone: (folder: String?, error: String?) -> Unit) {
    if (!onWindows()) return onDone(null, "This device does not open Claude Code yet: Windows only.")
    val folder = activeMdFolder ?: return onDone(null, "The md folder is not open yet.")
    folder.writeThen(files) {
        val result = runCatching {
            val where = ProcessBuilder("cmd", "/c", "where", "claude").redirectErrorStream(true).start()
            if (!where.waitFor(10, TimeUnit.SECONDS) || where.exitValue() != 0) {
                where.destroyForcibly()
                error("The md files are in ${folder.path}, but Claude Code (claude) is not on this device's PATH.")
            }
            val command = mutableListOf("cmd", "/c", "start", "Claude Code", "/D", folder.path, "cmd", "/k", "claude")
            // The file names are letters, digits and `-` ([MdDomain.fileNames]): nothing the command line reads otherwise.
            if (from.isNotEmpty()) command += listOf("--append-system-prompt", "The user is asking from " + from.joinToString(", ") + ".")
            // A terminal of its own in the folder, Claude Code in it: `start` returns at once and the terminal stays.
            ProcessBuilder(command).directory(File(folder.path)).redirectErrorStream(true).start()
            folder.path
        }
        result.fold({ onDone(it, null) }, { onDone(null, it.message ?: "Claude Code could not be opened.") })
    }
}
