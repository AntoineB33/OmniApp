package org.example.project.scheduler.platform

// Browser builds are not a phone/desktop install, and there is no app-wide OS activity signal to observe.
actual fun currentDeviceKind(): DeviceKind = DeviceKind.Other

actual fun isScreenActive(): Boolean = false

actual val tellsScreenActive: Boolean = false

actual fun installPlatformActivityListener(onChanged: () -> Unit) {}

actual fun deviceCpuCores(): Int =
    (js("(typeof navigator !== 'undefined' && navigator.hardwareConcurrency) ? navigator.hardwareConcurrency : 4") as Number).toInt().coerceAtLeast(1)
