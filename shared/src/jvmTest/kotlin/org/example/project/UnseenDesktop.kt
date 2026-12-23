package org.example.project

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.system.exitProcess
import kotlin.time.Duration

/**
 * **A Windows desktop of its own, never the one shown**: a JVM started there opens real windows — the menus' and the pop-ups' own, with
 * the screen's scale and AWT's focus — and nothing of it is on the user's screen, nor takes their mouse or keyboard. For what
 * a scene cannot show: a window's bounds, its edges dragged, which window owns which.
 *
 * Windows has one desktop shown at a time in a window station; a program started on another one stays on it. What such a
 * desktop has not: a pointer (`GetCursorPos` says 0, 0) and a window in front (`GetForegroundWindow` says none) — the
 * check gives both.
 */
internal object UnseenDesktop {
    val possible: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    private const val NAME = "omniapp-unseen"
    private const val GENERIC_ALL = 0x10000000
    private const val CREATE_NO_WINDOW = 0x08000000
    private const val UOI_NAME = 2

    /**
     * Runs [mainClass] with [args] in a JVM of its own on that desktop, on this one's classpath; its output. Fails where there
     * is no such desktop — the JVM is then not started at all, never on the desktop shown.
     */
    fun run(mainClass: String, args: List<String>, timeout: Duration): String {
        val name = "$NAME-${ProcessHandle.current().pid()}"
        val desktop = USER32.CreateDesktopW(WString(name), null, null, 0, GENERIC_ALL, null)
            ?: error("no desktop of its own (error ${Native.getLastError()}): nothing was started")
        val said = File.createTempFile("unseen", ".txt")
        val options = File.createTempFile("unseen", ".args")
        try {
            fun quoted(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
            options.writeText(
                (
                    listOf(
                        "-Xmx768m", "-Djava.awt.headless=false", "-Dskiko.renderApi=SOFTWARE", "-Dfile.encoding=UTF-8",
                        "-Domniapp.silentAudio=" + (System.getProperty("omniapp.silentAudio") ?: File.createTempFile("silent", ".log").path),
                        "-D$ON=$name", "-cp", System.getProperty("java.class.path"), mainClass, said.path,
                    ) + args
                    ).joinToString("\n", transform = ::quoted),
            )
            val java = File(System.getProperty("java.home"), "bin/java.exe").path
            val startup = StartupInfo().apply { lpDesktop = WString("WinSta0\\$name") }
            val process = ProcessInformation()
            val command = Memory(4L * 2048).apply { setWideString(0, "\"$java\" \"@${options.path}\"") }
            check(KERNEL32.CreateProcessW(null, command, null, null, false, CREATE_NO_WINDOW, null, null, startup, process)) { "not started (error ${Native.getLastError()})" }
            val started = ProcessHandle.of(process.dwProcessId.toLong()).orElse(null)
            process.hThread?.let(KERNEL32::CloseHandle)
            process.hProcess?.let(KERNEL32::CloseHandle)
            try {
                started?.onExit()?.get(timeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                started?.destroyForcibly()
                return said.lines() + "\nstill running after $timeout: stopped"
            }
            return said.lines()
        } finally {
            USER32.CloseDesktop(desktop)
            said.delete()
            options.delete()
        }
    }

    private fun File.lines(): String = readText().replace("\r\n", "\n")

    private const val ON = "omniapp.unseenDesktop"

    /** The child's first act, before any window: it is on the desktop made for it, which is not the one shown — or it goes no further. */
    fun mustBeUnseen() {
        val mine = nameOf(USER32.GetThreadDesktop(KERNEL32.GetCurrentThreadId()))
        val shown = USER32.OpenInputDesktop(0, false, 1)?.let { input -> nameOf(input).also { USER32.CloseDesktop(input) } }
        if (mine == null || mine != System.getProperty(ON) || mine == shown) {
            System.err.println("on the desktop $mine, the one shown being $shown: no window is opened")
            exitProcess(3)
        }
    }

    private fun nameOf(desktop: Pointer?): String? {
        val name = Memory(512)
        return if (desktop != null && USER32.GetUserObjectInformationW(desktop, UOI_NAME, name, 512, IntByReference())) name.getWideString(0) else null
    }

    @Suppress("FunctionName")
    private interface User32 : StdCallLibrary {
        fun CreateDesktopW(name: WString, device: Pointer?, mode: Pointer?, flags: Int, access: Int, security: Pointer?): Pointer?
        fun CloseDesktop(desktop: Pointer): Boolean
        fun GetThreadDesktop(thread: Int): Pointer?
        fun OpenInputDesktop(flags: Int, inherit: Boolean, access: Int): Pointer?
        fun GetUserObjectInformationW(handle: Pointer, index: Int, info: Pointer, length: Int, needed: IntByReference): Boolean
    }

    @Suppress("FunctionName", "LongParameterList")
    private interface Kernel32 : StdCallLibrary {
        fun GetCurrentThreadId(): Int
        fun CloseHandle(handle: Pointer): Boolean
        fun CreateProcessW(
            application: WString?, command: Pointer, processAttributes: Pointer?, threadAttributes: Pointer?, inherit: Boolean, flags: Int,
            environment: Pointer?, directory: WString?, startup: StartupInfo, process: ProcessInformation,
        ): Boolean
    }

    @Suppress("unused")
    @Structure.FieldOrder(
        "cb", "lpReserved", "lpDesktop", "lpTitle", "dwX", "dwY", "dwXSize", "dwYSize", "dwXCountChars", "dwYCountChars", "dwFillAttribute",
        "dwFlags", "wShowWindow", "cbReserved2", "lpReserved2", "hStdInput", "hStdOutput", "hStdError",
    )
    class StartupInfo : Structure() {
        @JvmField var cb: Int = 0
        @JvmField var lpReserved: Pointer? = null
        @JvmField var lpDesktop: WString? = null
        @JvmField var lpTitle: WString? = null
        @JvmField var dwX: Int = 0
        @JvmField var dwY: Int = 0
        @JvmField var dwXSize: Int = 0
        @JvmField var dwYSize: Int = 0
        @JvmField var dwXCountChars: Int = 0
        @JvmField var dwYCountChars: Int = 0
        @JvmField var dwFillAttribute: Int = 0
        @JvmField var dwFlags: Int = 0
        @JvmField var wShowWindow: Short = 0
        @JvmField var cbReserved2: Short = 0
        @JvmField var lpReserved2: Pointer? = null
        @JvmField var hStdInput: Pointer? = null
        @JvmField var hStdOutput: Pointer? = null
        @JvmField var hStdError: Pointer? = null

        init {
            cb = size()
        }
    }

    @Structure.FieldOrder("hProcess", "hThread", "dwProcessId", "dwThreadId")
    class ProcessInformation : Structure() {
        @JvmField var hProcess: Pointer? = null
        @JvmField var hThread: Pointer? = null
        @JvmField var dwProcessId: Int = 0
        @JvmField var dwThreadId: Int = 0
    }

    private val USER32: User32 by lazy { Native.load("user32", User32::class.java, mapOf<String, Any>()) }
    private val KERNEL32: Kernel32 by lazy { Native.load("kernel32", Kernel32::class.java, mapOf<String, Any>()) }
}
