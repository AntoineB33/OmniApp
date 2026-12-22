package org.example.project.scheduler.platform

import org.example.project.scheduler.domain.MdDomain

/**
 * User rule 2026-11-21: the md elements' "Ask Claude Code" action. Whether this device opens Claude Code: a capability of
 * the build's source set (`docs/PLATFORMS.md`).
 */
expect fun claudeCodeOpensHere(): Boolean

/**
 * Writes [files] (`name → content`, [MdDomain.folderFiles]) into the account's md folder ([openMdFolder]: the open one,
 * what was changed there read back first) and opens Claude Code in a terminal there, off the caller's thread, told that the
 * user asks from the files [from] (user 2026-12-09, *"with the text 'From [md file path]:'"*: the CLI prefills no prompt,
 * so it is said to Claude Code, and the user types the question). [onDone] is told the folder, or what went wrong. It opens
 * a window: only ever the user's own press.
 */
expect fun openClaudeCodeOn(files: Map<String, String>, from: List<String>, onDone: (folder: String?, error: String?) -> Unit)

/**
 * User rule 2026-12-09, *"All md texts of an account must be stored in one single folder on the device"*: **the account's
 * md folder, kept in step with the app both ways.** [write] makes the folder say what the app holds — after reading back
 * what was changed there outside the app since the app last wrote or read it, which it hands to the `onExternal` of
 * [openMdFolder] instead of writing over it. A change made there is found on the system's event, as the Claude Code logs
 * are (`watchClaudeLogs`): no timer, no poll.
 */
interface MdFolderHandle : AutoCloseable {
    /** The folder's path on the device. */
    val path: String

    /** Writes [files] (`name → content`): the `.md` files the app wrote and [files] no longer holds are taken out. */
    fun write(files: Map<String, String>)
}

/**
 * Opens [account]'s md folder (the device's state directory's `md/<account>`), or null where the device keeps none
 * (`docs/PLATFORMS.md`: the web alone; a phone's is the app's own, which nothing else can write in, so it is only
 * written). [onExternal] is told, off the caller's thread, every batch of changes made there outside the app.
 * The last one opened is the one "Ask Claude Code" opens in ([openClaudeCodeOn]).
 */
expect fun openMdFolder(account: String, onExternal: (List<MdDomain.FolderChange>) -> Unit): MdFolderHandle?
