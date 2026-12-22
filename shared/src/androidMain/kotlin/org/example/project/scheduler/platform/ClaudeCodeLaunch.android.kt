package org.example.project.scheduler.platform

import java.io.File
import java.util.concurrent.Executors
import org.example.project.scheduler.domain.MdDomain
import org.example.project.scheduler.persistence.AndroidSchedulerStoreHolder

/** Claude Code runs in a desktop terminal: this device opens none. */
actual fun claudeCodeOpensHere(): Boolean = false

actual fun openClaudeCodeOn(files: Map<String, String>, from: List<String>, onDone: (folder: String?, error: String?) -> Unit) =
    onDone(null, "This device does not open Claude Code: use the desktop app.")

/** `md/<account>` in the app's own files (`docs/general/md files.md`): nothing else can write there, so nothing is read back. */
actual fun openMdFolder(account: String, onExternal: (List<MdDomain.FolderChange>) -> Unit): MdFolderHandle? {
    val root = AndroidSchedulerStoreHolder.context?.filesDir ?: return null
    return AndroidMdFolder(File(File(root, "md"), account.ifBlank { "unclaimed" }.replace(Regex("""[^A-Za-z0-9._-]"""), "_")))
}

private class AndroidMdFolder(private val dir: File) : MdFolderHandle {
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "md-folder").apply { isDaemon = true } }

    override val path: String get() = dir.path

    override fun write(files: Map<String, String>) {
        runCatching {
            worker.execute {
                runCatching {
                    dir.mkdirs()
                    dir.listFiles { f -> f.name.endsWith(".md") && f.name !in files }.orEmpty().forEach { it.delete() }
                    for ((name, content) in files) {
                        val file = File(dir, name)
                        val bytes = content.toByteArray(Charsets.UTF_8)
                        if (file.length() != bytes.size.toLong() || !file.readBytes().contentEquals(bytes)) file.writeBytes(bytes)
                    }
                }
            }
        }
    }

    override fun close() = worker.shutdown()
}
