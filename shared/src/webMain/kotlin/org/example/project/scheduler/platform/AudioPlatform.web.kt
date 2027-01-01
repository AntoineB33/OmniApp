package org.example.project.scheduler.platform

/** YouTube answers no other site's page, and a page is told nothing of the earbuds. */
actual fun createAudioPlatform(): AudioPlatform =
    NoAudioPlatform("A browser cannot save audios from YouTube: use the desktop app or the Android app.", "A browser tab is not closed.")

actual fun closeAppForSleep(reopenAtMillis: Long) = Unit
