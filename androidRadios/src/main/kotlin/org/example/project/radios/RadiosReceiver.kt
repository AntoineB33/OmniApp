@file:Suppress("DEPRECATION", "MissingPermission")

package org.example.project.radios

import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager

/**
 * Turns Wi-Fi and Bluetooth off for the night, and back on in the morning: only what it turned off itself, so a radio the
 * user had off stays off. Its result says what was done, for OmniApp's own log.
 */
class RadiosReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val wifi = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val bluetooth = (app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        val kept = app.getSharedPreferences("radios", Context.MODE_PRIVATE)
        val done = when (intent.action) {
            "org.example.project.radios.OFF" -> {
                val wifiOff = wifi?.isWifiEnabled == true && runCatching { wifi.setWifiEnabled(false) }.getOrDefault(false)
                val bluetoothOff = bluetooth?.isEnabled == true && runCatching { bluetooth.disable() }.getOrDefault(false)
                // A second "off" of the same night finds them off: it must not forget what the first one did.
                kept.edit()
                    .putBoolean("wifi", wifiOff || kept.getBoolean("wifi", false))
                    .putBoolean("bluetooth", bluetoothOff || kept.getBoolean("bluetooth", false))
                    .commit()
                "off: wifi=$wifiOff bluetooth=$bluetoothOff"
            }
            "org.example.project.radios.ON" -> {
                val wifiOn = kept.getBoolean("wifi", false) && runCatching { wifi?.setWifiEnabled(true) }.getOrNull() == true
                val bluetoothOn = kept.getBoolean("bluetooth", false) && runCatching { bluetooth?.enable() }.getOrNull() == true
                kept.edit().clear().commit()
                "on: wifi=$wifiOn bluetooth=$bluetoothOn"
            }
            else -> return
        }
        if (isOrderedBroadcast) resultData = done
    }
}
