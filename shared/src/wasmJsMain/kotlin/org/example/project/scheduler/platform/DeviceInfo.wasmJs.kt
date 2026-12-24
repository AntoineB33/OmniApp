package org.example.project.scheduler.platform

// Browser builds are not a phone/desktop install, and there is no app-wide OS activity signal to observe.
actual fun currentDeviceKind(): DeviceKind = DeviceKind.Other

actual fun isScreenActive(): Boolean = false

actual val tellsScreenActive: Boolean = false

actual fun installPlatformActivityListener(onChanged: () -> Unit) {}

// The browser's count is not read here: the web build plans little, and 4 is the count the old fixed default was sized on.
actual fun deviceCpuCores(): Int = 4
