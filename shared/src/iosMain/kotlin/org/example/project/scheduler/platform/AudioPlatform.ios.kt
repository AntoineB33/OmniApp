package org.example.project.scheduler.platform

actual fun createAudioPlatform(): AudioPlatform =
    NoAudioPlatform("Not on iOS yet: use the desktop app or the Android app.", "iOS lets no app close itself.")

actual fun closeAppForSleep(reopenAtMillis: Long) = Unit
