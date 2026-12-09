package org.example.project.scheduler.platform

import org.example.project.scheduler.domain.MdDomain

/** Claude Code runs in a desktop terminal: this device opens none. */
actual fun claudeCodeOpensHere(): Boolean = false

actual fun openClaudeCodeOn(files: Map<String, String>, from: List<String>, onDone: (folder: String?, error: String?) -> Unit) =
    onDone(null, "This device does not open Claude Code: use the desktop app.")

/** The md folder is the desktop's (`docs/PLATFORMS.md`): this device keeps none. */
actual fun openMdFolder(account: String, onExternal: (List<MdDomain.FolderChange>) -> Unit): MdFolderHandle? = null
