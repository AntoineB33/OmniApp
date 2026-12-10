package org.example.project.spec

import kotlin.test.Test
import kotlin.test.assertEquals
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.SchedulerDomain

/**
 * `docs/scheduler/scheduler_requirements.md` R121–R124, the four elements at the chip, read with
 * `default_scheduler_rules.md`'s `Locked` and its first rule (`… ↔ "no screen"`):
 * - "no computer unlocked" iff no computer of the account is unlocked; "no phone unlocked" the same for phones;
 * - "not on computer" iff every unlocked computer is in mode "the user left", or a 20s break is at the chip; the same
 *   for phones.
 *
 * The app holds them as the chip's mode ([SchedulerDomain.tpMode]): 1 at a screen, 2 Locked, 3 "no screen" without
 * Locked. Its inputs, as the engine makes them: *any device unlocked* is read from every device's open sessions, and a
 * device whose user pressed "I'm away" has its session finalized (`SchedulerEngine.setUserAway`: "count this device as
 * locked when asking whether anybody is at a screen"), so it is any device unlocked and not left; *away declared* is
 * the account's flag, true when any device declared it (`publishAway`), and a lock clears a device's flag
 * (`noteScreenSignal`), so a device left is always unlocked. Every combination of two computers and two phones, each
 * locked, unlocked in use or unlocked and left, with and without a 20s break at the chip.
 */
class ElementsAtTheChipTest {
    private enum class Device { LOCKED, IN_USE, LEFT }

    @Test
    fun the_mode_at_the_chip_is_the_four_elements_of_every_device() {
        val states = Device.entries
        var cases = 0
        for (c1 in states) for (c2 in states + listOf(null)) for (p1 in states + listOf(null)) for (p2 in states + listOf(null)) {
            if (p1 == null && p2 != null) continue
            val computers = listOfNotNull(c1, c2)
            val phones = listOfNotNull(p1, p2)
            for (break20 in listOf(false, true)) {
                // The requirements.
                val noComputerUnlocked = computers.none { it != Device.LOCKED }
                val noPhoneUnlocked = phones.none { it != Device.LOCKED }
                val notOnComputer = computers.filter { it != Device.LOCKED }.all { it == Device.LEFT } || break20
                val notOnPhone = phones.filter { it != Device.LOCKED }.all { it == Device.LEFT } || break20
                val noScreen = (noComputerUnlocked || notOnComputer) && (noPhoneUnlocked || notOnPhone)
                val locked = noComputerUnlocked && noPhoneUnlocked
                // The app.
                val all = computers + phones
                val mode =
                    SchedulerDomain.tpMode(
                        anyDeviceUnlocked = all.any { it == Device.IN_USE },
                        awayDeclared = all.any { it == Device.LEFT },
                        lookAwayHold = break20,
                    )
                val expected =
                    when {
                        !noScreen -> DynamicPeriods.MODE_AT_SCREEN
                        locked -> DynamicPeriods.MODE_AWAY
                        else -> DynamicPeriods.MODE_ON_BREAK
                    }
                // (A 20s break at a chip where every device is locked: the requirements give "no screen" and Locked; the app's
                // mode 2 holds both, its look-away hold applying only where a device is unlocked.)
                assertEquals(expected, mode, "computers $computers, phones $phones, 20s break at the chip: $break20")
                cases++
            }
        }
        println("$cases combinations of devices at the chip")
    }
}
