package org.example.project.scheduler.platform

import kotlinx.cinterop.ExperimentalForeignApi
import org.example.project.scheduler.domain.MdDomain
import platform.Foundation.NSFileManager
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.writeToFile

/** Claude Code runs in a desktop terminal: this device opens none. */
actual fun claudeCodeOpensHere(): Boolean = false

actual fun openClaudeCodeOn(files: Map<String, String>, from: List<String>, onDone: (folder: String?, error: String?) -> Unit) =
    onDone(null, "This device does not open Claude Code: use the desktop app.")

/** `md/<account>` in the app's own files (`docs/general/md files.md`): nothing else can write there, so nothing is read back. */
actual fun openMdFolder(account: String, onExternal: (List<MdDomain.FolderChange>) -> Unit): MdFolderHandle? =
    IosMdFolder(NSHomeDirectory() + "/Library/Application Support/md/" + account.ifBlank { "unclaimed" }.replace(Regex("""[^A-Za-z0-9._-]"""), "_"))

@OptIn(ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
private class IosMdFolder(override val path: String) : MdFolderHandle {
    /** What this run wrote: only what differs is written again. */
    private val written = HashMap<String, String>()

    override fun write(files: Map<String, String>) {
        val manager = NSFileManager.defaultManager
        manager.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
        for (name in manager.contentsOfDirectoryAtPath(path, error = null).orEmpty().filterIsInstance<String>()) {
            if (name.endsWith(".md") && name !in files) manager.removeItemAtPath("$path/$name", error = null)
        }
        for ((name, content) in files) {
            if (written[name] == content) continue
            if (NSString.create(string = content).writeToFile("$path/$name", atomically = true, encoding = NSUTF8StringEncoding, error = null)) written[name] = content
        }
        written.keys.retainAll(files.keys)
    }

    override fun close() = Unit
}
