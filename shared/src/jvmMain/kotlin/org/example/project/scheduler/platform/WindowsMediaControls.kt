package org.example.project.scheduler.platform

import com.sun.jna.Function
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Guid.GUID
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HINSTANCE
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.LPARAM
import com.sun.jna.platform.win32.WinDef.WPARAM
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.platform.win32.WinUser.MSG
import com.sun.jna.platform.win32.WinUser.WNDCLASSEX
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary.StdCallCallback
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * What Windows shows of what plays and sends to it (`SystemMediaTransportControls`): its panel beside the volume, the
 * keyboard's media keys, and the earbuds' own pause and play, which a program is told by this alone.
 *
 * Every call is made on one thread, which also answers the messages of the hidden window Windows ties the controls to. A
 * Windows that refuses any of it leaves the sound as it is, without the controls.
 */
internal class WindowsMediaControls(private val onButton: (Button) -> Unit) {
    enum class Button(val code: Int) { Play(0), Pause(1), Stop(2), Next(6) }

    enum class Status(val code: Int) { Closed(0), Playing(3), Paused(4) }

    private val asked = ConcurrentLinkedQueue<() -> Unit>()

    @Volatile private var window: HWND? = null
    private var controls: Pointer? = null

    /** What is referred to from Windows' side alone, which the garbage collector does not see. */
    private val kept = ArrayList<Any>()

    init {
        Thread({
            runCatching { live() }.onFailure { Diagnostics.log("media controls unavailable: $it") }
            controls = null
        }, "media-controls").apply { isDaemon = true }.start()
    }

    fun show(status: Status, title: String = "", artist: String = "") = ask {
        val to = controls ?: return@ask
        to.call(PUT_IS_ENABLED, (if (status == Status.Closed) 0 else 1).toByte())
        if (status == Status.Playing) {
            val display = to.answer(GET_DISPLAY_UPDATER)
            display.call(PUT_TYPE, MUSIC)
            val music = display.answer(GET_MUSIC_PROPERTIES)
            string(title) { music.call(PUT_TITLE, it) }
            string(artist) { music.call(PUT_ARTIST, it) }
            display.call(UPDATE)
            music.call(RELEASE)
            display.call(RELEASE)
        }
        to.call(PUT_PLAYBACK_STATUS, status.code)
    }

    private fun ask(work: () -> Unit) {
        asked += { runCatching(work).onFailure { Diagnostics.log("media controls: $it") } }
        window?.let { User32.INSTANCE.PostMessage(it, WinUser.WM_USER, WPARAM(0), LPARAM(0)) }
    }

    private fun answerAll() {
        while (true) (asked.poll() ?: return)()
    }

    private fun live() {
        val user32 = User32.INSTANCE
        val instance = HINSTANCE().apply { pointer = Kernel32.INSTANCE.GetModuleHandle(null).pointer }
        val name = "OmniAppMediaControls"
        val procedure = WinUser.WindowProc { hwnd, message, w, l ->
            if (message == WinUser.WM_USER) answerAll()
            user32.DefWindowProc(hwnd, message, w, l)
        }
        kept.add(procedure)
        user32.RegisterClassEx(WNDCLASSEX().apply {
            hInstance = instance
            lpfnWndProc = procedure
            lpszClassName = name
        })
        // Never shown.
        val made = user32.CreateWindowEx(0, name, "OmniApp", 0, 0, 0, 0, 0, null, null, instance, null) ?: error("no window")
        connect(made)
        window = made
        // Asked before there was a window to wake.
        answerAll()
        val message = MSG()
        while (user32.GetMessage(message, null, 0, 0) > 0) {
            user32.TranslateMessage(message)
            user32.DispatchMessage(message)
        }
    }

    private fun connect(hwnd: HWND) {
        succeeded(Combase.INSTANCE.RoInitialize(MULTITHREADED))
        val factory = PointerByReference()
        string("Windows.Media.SystemMediaTransportControls") {
            succeeded(Combase.INSTANCE.RoGetActivationFactory(it, INTEROP.inMemory(), factory))
        }
        val out = PointerByReference()
        factory.value.call(GET_FOR_WINDOW, hwnd, CONTROLS.inMemory(), out)
        factory.value.call(RELEASE)
        val made = out.value
        for (button in listOf(PUT_IS_PLAY_ENABLED, PUT_IS_PAUSE_ENABLED, PUT_IS_STOP_ENABLED, PUT_IS_NEXT_ENABLED)) made.call(button, 1.toByte())
        made.call(ADD_BUTTON_PRESSED, handler(), LongByReference())
        made.call(PUT_IS_ENABLED, 0.toByte())
        controls = made
    }

    /** The object Windows calls at each button: a table of four functions, and a pointer to it. It lives as long as the app. */
    private fun handler(): Pointer {
        val own = Memory(Native.POINTER_SIZE.toLong())
        val answersTo = listOf(UNKNOWN, AGILE, HANDLER).map { it.toBytes() }
        val query = object : Query {
            override fun callback(self: Pointer, iid: Pointer, out: Pointer): Int {
                val known = answersTo.any { it.contentEquals(iid.getByteArray(0, 16)) }
                out.setPointer(0, if (known) self else null)
                return if (known) 0 else NO_INTERFACE
            }
        }
        val count = object : Count {
            override fun callback(self: Pointer): Int = 1
        }
        val pressed = object : Pressed {
            override fun callback(self: Pointer, sender: Pointer?, arguments: Pointer): Int {
                runCatching {
                    val code = IntByReference()
                    arguments.call(GET_BUTTON, code)
                    Button.entries.firstOrNull { it.code == code.value }?.let(onButton)
                }.onFailure { Diagnostics.log("media button: $it") }
                return 0
            }
        }
        val table = Memory(4L * Native.POINTER_SIZE)
        listOf(query, count, count, pressed).forEachIndexed { at, function ->
            table.setPointer(at.toLong() * Native.POINTER_SIZE, com.sun.jna.CallbackReference.getFunctionPointer(function))
        }
        own.setPointer(0, table)
        kept.addAll(listOf(own, table, query, count, pressed))
        return own
    }

    private interface Query : StdCallCallback { fun callback(self: Pointer, iid: Pointer, out: Pointer): Int }
    private interface Count : StdCallCallback { fun callback(self: Pointer): Int }
    private interface Pressed : StdCallCallback { fun callback(self: Pointer, sender: Pointer?, arguments: Pointer): Int }

    @Suppress("FunctionName")
    private interface Combase : Library {
        fun RoInitialize(type: Int): Int
        fun WindowsCreateString(text: WString, length: Int, out: PointerByReference): Int
        fun WindowsDeleteString(text: Pointer?): Int
        fun RoGetActivationFactory(name: Pointer?, iid: Pointer, out: PointerByReference): Int

        companion object {
            val INSTANCE: Combase by lazy { Native.load("combase", Combase::class.java) }
        }
    }

    private companion object {
        const val MULTITHREADED = 1
        const val MUSIC = 1
        const val NO_INTERFACE = 0x80004002.toInt()

        // The place of each function in the table of its interface, as the Windows SDK's headers order them.
        const val RELEASE = 2
        const val GET_FOR_WINDOW = 6
        const val PUT_PLAYBACK_STATUS = 7
        const val GET_DISPLAY_UPDATER = 8
        const val PUT_IS_ENABLED = 11
        const val PUT_IS_PLAY_ENABLED = 13
        const val PUT_IS_STOP_ENABLED = 15
        const val PUT_IS_PAUSE_ENABLED = 17
        const val PUT_IS_NEXT_ENABLED = 27
        const val ADD_BUTTON_PRESSED = 32
        const val GET_BUTTON = 6
        const val PUT_TYPE = 7
        const val GET_MUSIC_PROPERTIES = 12
        const val UPDATE = 17
        const val PUT_TITLE = 7
        const val PUT_ARTIST = 11

        val UNKNOWN = GUID("{00000000-0000-0000-C000-000000000046}")
        val AGILE = GUID("{94EA2B94-E9CC-49E0-C0FF-EE64CA8F5B90}")
        val INTEROP = GUID("{DDB0472D-C911-4A1F-86D9-DC3D71A95F5A}")
        val CONTROLS = GUID("{99FA3FF4-1742-42A6-902E-087D41F965EC}")
        val HANDLER = GUID("{0557E996-7B23-5BAE-AA81-EA0D671143A4}")

        fun GUID.toBytes(): ByteArray = inMemory().getByteArray(0, 16)

        fun GUID.inMemory(): Pointer {
            write()
            return pointer
        }

        fun succeeded(result: Int) {
            if (result < 0) error("0x" + Integer.toHexString(result))
        }

        fun Pointer.call(method: Int, vararg arguments: Any?) {
            val function = getPointer(0).getPointer(method.toLong() * Native.POINTER_SIZE)
            val result = Function.getFunction(function, Function.ALT_CONVENTION).invokeInt(arrayOf(this, *arguments))
            // What "Release" answers is a count.
            if (method != RELEASE) succeeded(result)
        }

        fun Pointer.answer(method: Int): Pointer = PointerByReference().also { call(method, it) }.value

        fun string(text: String, use: (Pointer?) -> Unit) {
            val made = PointerByReference()
            succeeded(Combase.INSTANCE.WindowsCreateString(WString(text), text.length, made))
            try {
                use(made.value)
            } finally {
                Combase.INSTANCE.WindowsDeleteString(made.value)
            }
        }
    }
}
