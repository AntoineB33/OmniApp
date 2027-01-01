package org.example.project

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.PendingIntent
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.platform.Diagnostics

/**
 * User 2027-01-01, the phone's sleep time: an exact OS alarm two minutes before the "sleep" block ([BedtimeReceiver]), so it
 * is said whether or not the process is alive; then the app closes, and a second alarm opens it at the end of the sleep
 * ([WakeReceiver]). The user's own alarms are OS alarms too: they ring while the app is closed.
 */
object BedtimeScheduler {
    private const val BEDTIME_REQUEST = 4212
    private const val WAKE_REQUEST = 4213
    private const val AGAIN_REQUEST = 4214
    private const val KEPT = "omniapp_bedtime"
    private const val WAKE_AT = "wake_at"
    const val EXTRA_WAKE = "org.example.project.BEDTIME_WAKE"
    private const val RADIOS = "org.example.project.radios"
    private const val PERMISSION = "org.example.project.permission.RADIOS"

    /** How long the helper is waited for before the process ends without its answer. */
    private const val RADIOS_ANSWER_MILLIS = 2_500L

    /** How long the radios stay off when they are tried: the time to answer a phone that asks whether the helper may. */
    private const val TRY_MILLIS = 8_000L

    /** How long a call puts sleep time off, each time it is found going on. */
    private const val CALL_MILLIS = 2 * 60_000L

    private fun pending(context: Context, receiver: Class<out BroadcastReceiver>, request: Int, wakeMillis: Long): PendingIntent =
        PendingIntent.getBroadcast(
            context, request, Intent(context, receiver).putExtra(EXTRA_WAKE, wakeMillis),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun arm(context: Context, atMillis: Long, intent: PendingIntent) {
        val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, intent)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, intent)
        }
    }

    fun apply(context: Context, next: SchedulerEngine.BedtimeArm?) {
        val intent = pending(context, BedtimeReceiver::class.java, BEDTIME_REQUEST, next?.wakeMillis ?: 0L)
        if (next == null) {
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(intent)
            return
        }
        Diagnostics.log("sleep time OS-armed for ${Diagnostics.formatInstant(next.atMillis)}")
        arm(context, next.atMillis, intent)
    }

    fun radiosHelperInstalled(context: Context): Boolean =
        runCatching { context.packageManager.getPackageInfo(RADIOS, 0) }.isSuccess

    private fun radios(context: Context, action: String, then: () -> Unit) {
        if (!radiosHelperInstalled(context)) return then()
        var answered = false
        fun once() {
            if (!answered) {
                answered = true
                then()
            }
        }
        val main = Handler(Looper.getMainLooper())
        val intent = Intent("$RADIOS.$action").setClassName(RADIOS, "$RADIOS.RadiosReceiver")
            .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND)
        val answer = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                Diagnostics.log("radios ${resultData ?: "$action: no answer"}")
                once()
            }
        }
        context.sendOrderedBroadcast(intent, PERMISSION, answer, main, 0, null, null)
        main.postDelayed(::once, RADIOS_ANSWER_MILLIS)
    }

    /** Off, then on again: what a phone asks of it is asked by day, and what it does not let be done is known. */
    fun tryRadios(context: Context, onDone: (said: String?) -> Unit) {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val bluetooth = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        fun on() = listOf("Wi-Fi" to (wifi?.isWifiEnabled == true), "Bluetooth" to (bluetooth?.isEnabled == true))
        val before = on()
        radios(context, "OFF") {
            Handler(Looper.getMainLooper()).postDelayed({
                val after = on()
                radios(context, "ON") {
                    onDone(before.zip(after).joinToString(" ") { (was, now) ->
                        was.first + if (!was.second) " was off already." else if (now.second) " stayed on: the phone did not let it be turned off." else " went off."
                    })
                }
            }, TRY_MILLIS)
        }
    }

    /**
     * Whether sleep time is put off: the user is in a call, which Wi-Fi or Bluetooth going off would cut. It is said two minutes
     * later, or later still if the call goes on.
     */
    fun putOffByCall(context: Context, wakeMillis: Long): Boolean {
        val mode = (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode
        if (mode == AudioManager.MODE_NORMAL) return false
        Diagnostics.log("sleep time put off: in a call (mode $mode)")
        arm(context, System.currentTimeMillis() + CALL_MILLIS, pending(context, BedtimeReceiver::class.java, AGAIN_REQUEST, wakeMillis))
        return true
    }

    /** Called once the state is written: nothing of the process is needed after it. */
    fun close(context: Context, wakeMillis: Long) {
        context.getSharedPreferences(KEPT, Context.MODE_PRIVATE).edit().putLong(WAKE_AT, wakeMillis).commit()
        arm(context, wakeMillis, pending(context, WakeReceiver::class.java, WAKE_REQUEST, wakeMillis))
        Diagnostics.log("sleep time: closing the app until ${Diagnostics.formatInstant(wakeMillis)}")
        radios(context, "OFF") {
            // Stopped first: a sticky service whose process dies is started again.
            context.stopService(Intent(context, SchedulerService::class.java))
            context.stopService(Intent(context, PlaylistService::class.java))
            (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).appTasks.forEach { it.finishAndRemoveTask() }
            Handler(Looper.getMainLooper()).postDelayed({ Process.killProcess(Process.myPid()) }, 500)
        }
    }

    /** The sleep is over: the radios as they were, and the app running again. */
    fun wake(context: Context, then: () -> Unit = {}) {
        context.getSharedPreferences(KEPT, Context.MODE_PRIVATE).edit().remove(WAKE_AT).commit()
        runCatching { SchedulerService.start(context) }.onFailure { Diagnostics.log("not started after the sleep: ${it.message}") }
        radios(context, "ON", then)
    }

    /**
     * A phone restarted in the night has lost its alarms, and so has an app forced to stop: the end of the sleep is armed
     * again, or answered if it is past.
     */
    fun restore(context: Context) {
        val wakeMillis = context.getSharedPreferences(KEPT, Context.MODE_PRIVATE).getLong(WAKE_AT, 0L)
        when {
            wakeMillis == 0L -> Unit
            wakeMillis <= System.currentTimeMillis() -> wake(context)
            else -> arm(context, wakeMillis, pending(context, WakeReceiver::class.java, WAKE_REQUEST, wakeMillis))
        }
    }
}

class BedtimeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val wakeMillis = intent.getLongExtra(BedtimeScheduler.EXTRA_WAKE, 0L)
        // Given so late that the sleep is over: it is no time to sleep any more.
        if (wakeMillis <= System.currentTimeMillis() || BedtimeScheduler.putOffByCall(context, wakeMillis)) return
        val engine = SchedulerHolder.ensure(context.applicationContext).engine
        val done = goAsync()
        CoroutineScope(Dispatchers.Main).launch {
            try {
                engine.onBedtime(wakeMillis)
            } finally {
                done.finish()
            }
        }
    }
}

class WakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val done = goAsync()
        BedtimeScheduler.wake(context.applicationContext) { done.finish() }
    }
}
