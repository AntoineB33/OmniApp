package org.example.project.scheduler.platform

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg.HKEY_LOCAL_MACHINE
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.Mixer

/** A sound output: the name its system gives it, and whether it is worn on the ears, the better ones first. */
internal data class SoundOutput(val name: String, val device: String, val form: Int, val bus: String)

/** The sound outputs worn on the ears that are connected now. */
internal object WornOutputs {
    private const val RENDER = "SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\MMDevices\\Audio\\Render"
    private const val ACTIVE = 1
    private const val NAME = "{a45c254e-df1c-4efd-8020-67d146a850e0},2"
    private const val DEVICE = "{b3f8fa53-0004-438e-9003-51a46e139bfc},6"
    private const val FORM = "{1da5d803-d492-4edd-8c23-e0c0ffee7f0e},0"
    private const val BUS = "{a45c254e-df1c-4efd-8020-67d146a850e0},24"

    /** Windows' forms of an output: headphones, then headset, the narrower sound of a call. */
    private val WORN = listOf(3, 5)

    /** The outputs connected now, by Windows' own record of them; null where it is not read. */
    private fun active(): List<SoundOutput>? = runCatching {
        Advapi32Util.registryGetKeys(HKEY_LOCAL_MACHINE, RENDER).mapNotNull { id ->
            val key = "$RENDER\\$id"
            if (Advapi32Util.registryGetIntValue(HKEY_LOCAL_MACHINE, key, "DeviceState") and 0xF != ACTIVE) return@mapNotNull null
            fun text(name: String) = runCatching { Advapi32Util.registryGetStringValue(HKEY_LOCAL_MACHINE, "$key\\Properties", name) }.getOrNull().orEmpty()
            val form = runCatching { Advapi32Util.registryGetIntValue(HKEY_LOCAL_MACHINE, "$key\\Properties", FORM) }.getOrDefault(-1)
            SoundOutput(text(NAME), text(DEVICE), form, text(BUS))
        }
    }.getOrNull()

    /** A program's own output ("ROOT", as a mixer's) is worn by nobody, whatever it says it is. */
    internal fun worn(outputs: List<SoundOutput>): List<SoundOutput> =
        outputs.filter { it.form in WORN && it.bus != "ROOT" }.sortedBy { WORN.indexOf(it.form) }

    private val COUNTED = Regex("\\(\\d+- ")

    /** Java names an output "name (device)", and Windows numbers the device there where it has known several: "(2- device)". */
    internal fun plain(name: String): String = name.replace(COUNTED, "(").filter(Char::isLetterOrDigit).lowercase()

    private val EARBUD_NAMES = Regex("headphone|headset|casque|couteur|earbud|earphone|airpods|buds|\\bW[FH]-", RegexOption.IGNORE_CASE)
    private val VIRTUAL = Regex("voicemeeter|vb-audio|nvidia|virtual", RegexOption.IGNORE_CASE)

    /** By its name, where the system says no more of it. */
    internal fun isNamedWorn(name: String): Boolean = EARBUD_NAMES.containsMatchIn(name) && !VIRTUAL.containsMatchIn(name)

    private fun mixers(line: DataLine.Info): List<Mixer.Info> =
        AudioSystem.getMixerInfo().filter { info -> runCatching { AudioSystem.getMixer(info).isLineSupported(line) }.getOrDefault(false) }

    fun connected(line: DataLine.Info): Boolean {
        val outputs = if (onWindows) active() else null
        return if (outputs != null) worn(outputs).isNotEmpty() else mixers(line).any { isNamedWorn(it.name) }
    }

    /** What plays a [line] on them. */
    fun mixer(line: DataLine.Info): Mixer.Info? {
        val mixers = mixers(line)
        val outputs = (if (onWindows) active() else null) ?: return mixers.firstOrNull { isNamedWorn(it.name) }
        val worn = worn(outputs)
        return worn.firstNotNullOfOrNull { output ->
            val name = plain("${output.name} (${output.device})")
            mixers.firstOrNull { plain(it.name) == name }
            // Connected, and named otherwise by Java: what sounds like them is better than nothing.
        } ?: if (worn.isEmpty()) null else mixers.firstOrNull { isNamedWorn(it.name) }
    }
}
