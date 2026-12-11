package org.example.project

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.win32.StdCallLibrary

/**
 * **Run this test JVM as Windows runs an app the user is looking at** — for `:shared:scriptsProbe`'s timings only.
 *
 * A JVM Gradle forks is a background process to Windows 11: on a hybrid CPU (this machine: 6 performance and 10
 * efficiency cores) it is given EcoQoS — efficiency cores, low clocks — and the same 20 ms fill measured anywhere
 * from 15 to 1,200 ms (2026-12-11). The app's window in focus is not throttled. This opts the process out of
 * `PROCESS_POWER_THROTTLING_EXECUTION_SPEED` (`SetProcessInformation`, `ProcessPowerThrottling`), which is what a
 * foreground app has; it touches nothing but this process, and only on Windows.
 */
internal object ProbeForeground {
    @Suppress("FunctionName")
    private interface Kernel32Ext : StdCallLibrary {
        fun SetProcessInformation(process: Pointer, infoClass: Int, info: Pointer, size: Int): Boolean
    }

    @Structure.FieldOrder("Version", "ControlMask", "StateMask")
    class PowerThrottlingState : Structure() {
        @JvmField var Version: Int = 1
        @JvmField var ControlMask: Int = 0
        @JvmField var StateMask: Int = 0
    }

    /** Returns whether Windows accepted it (false elsewhere). */
    fun apply(): Boolean {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return false
        return runCatching {
            val k = Native.load("kernel32", Kernel32Ext::class.java)
            val state = PowerThrottlingState().apply {
                ControlMask = 1 // PROCESS_POWER_THROTTLING_EXECUTION_SPEED: this process decides it…
                StateMask = 0 // …and it is off.
                write()
            }
            k.SetProcessInformation(Kernel32.INSTANCE.GetCurrentProcess().pointer, 4 /* ProcessPowerThrottling */, state.pointer, state.size())
        }.getOrDefault(false)
    }
}
