package org.example.project

import java.time.LocalDateTime
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.example.project.scheduler.platform.DesktopReopen
import org.example.project.scheduler.platform.SoundOutput
import org.example.project.scheduler.platform.WornOutputs

/** User 2027-01-01: *"If the user hit play in a device and earbuds are connected in this device it must work."* — on a computer. */
class DesktopAudioTest {
    @Test
    fun earbuds_are_known_by_what_windows_says_they_are() {
        val speakers = SoundOutput("Haut-parleurs", "Realtek(R) Audio", 1, "HDAUDIO")
        val call = SoundOutput("Casque", "WF-1000XM6", 5, "BTHHFENUM")
        // Its name says nothing of earbuds: Windows' form does.
        val music = SoundOutput("Sortie", "Technologie Intel(R) Smart Sound pour audio Bluetooth(R)", 3, "INTELAUDIO")
        val mixer = SoundOutput("Headphones", "VB-Audio Voicemeeter VAIO", 3, "ROOT")
        assertEquals(listOf(music, call), WornOutputs.worn(listOf(speakers, call, mixer, music)), "the better sound first")
        assertEquals(emptyList(), WornOutputs.worn(listOf(speakers, mixer)))
        // Java's name for an output, where Windows has known several of the same.
        assertEquals(WornOutputs.plain("Casque (WF-1000XM6)"), WornOutputs.plain("Casque (2- WF-1000XM6)"))
        assertFalse(WornOutputs.plain("Casque (WF-1000XM6)") == WornOutputs.plain("Casque (WF-1000XM5)"))
        // Elsewhere, the name is all there is.
        assertTrue(WornOutputs.isNamedWorn("WF-1000XM6") && WornOutputs.isNamedWorn("AirPods Pro"))
        assertFalse(WornOutputs.isNamedWorn("MacBook Pro Speakers") || WornOutputs.isNamedWorn("Headphones (VB-Audio Virtual Cable)"))
    }

    @Test
    fun the_app_is_opened_again_on_the_same_state_once() {
        val xml = DesktopReopen.task("C:\\Program Files\\Omni & App\\app.exe", "C:\\Users\\a b\\.omniapp-release\\", offline = true, LocalDateTime.of(2027, 1, 2, 7, 0, 30, 5))
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.replace("UTF-16", "UTF-8").byteInputStream()).documentElement
        fun text(name: String) = root.getElementsByTagName(name).item(0).textContent
        assertEquals("C:\\Program Files\\Omni & App\\app.exe", text("Command"))
        assertEquals("\"--state-dir=C:\\Users\\a b\\.omniapp-release\" --offline --after-sleep", text("Arguments"))
        assertEquals("2027-01-02T07:00:30" to "2027-01-03T07:00:30", text("StartBoundary") to text("EndBoundary"))
        assertEquals("true", text("StartWhenAvailable"), "a computer asleep then opens it when it wakes")
        assertEquals("PT0S", text("DeleteExpiredTaskAfter"))
        // What it is started with is read back, and a start by hand is left as it is.
        val kept = listOf("omniapp.stateDir", "omniapp.startOffline").associateWith(System::getProperty)
        try {
            assertTrue(DesktopReopen.begin(emptyArray()))
            assertEquals(kept["omniapp.stateDir"], System.getProperty("omniapp.stateDir"))
            assertTrue(DesktopReopen.begin(arrayOf("--state-dir=C:\\elsewhere", "--offline")))
            assertEquals("C:\\elsewhere" to "true", System.getProperty("omniapp.stateDir") to System.getProperty("omniapp.startOffline"))
        } finally {
            kept.forEach { (name, value) -> if (value == null) System.clearProperty(name) else System.setProperty(name, value) }
        }
        assertFalse(DesktopReopen.possible, "a run that is not installed leaves no task")
    }
}
