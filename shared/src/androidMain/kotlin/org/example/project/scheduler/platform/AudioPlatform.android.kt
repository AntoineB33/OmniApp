package org.example.project.scheduler.platform

import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import java.io.File
import org.example.project.scheduler.persistence.AndroidSchedulerStoreHolder

actual fun createAudioPlatform(): AudioPlatform {
    val context = AndroidSchedulerStoreHolder.context
        ?: return NoAudioPlatform("The app is not ready yet.", "")
    return AndroidAudioPlatform(context.applicationContext)
}

/** What only the Android app itself can do, handed over by it (`SchedulerHolder`). */
object AndroidAudioHost {
    /** Saves the sound of a video in a folder, as `<video id>.<its type>`: called on a thread of its own, returns its title or throws. */
    @Volatile
    var save: ((videoId: String, into: File) -> String?)? = null

    @Volatile
    var closeForSleep: ((wakeAtMillis: Long) -> Unit)? = null

    /** Whether the helper that turns Wi-Fi and Bluetooth off is installed. */
    @Volatile
    var turnsRadiosOff: () -> Boolean = { false }
}

actual fun closeAppForSleep(wakeAtMillis: Long) {
    AndroidAudioHost.closeForSleep?.invoke(wakeAtMillis)
}

/**
 * The phone's. Everything about the player runs on the main thread, where `MediaPlayer` and the media session answer.
 *
 * **The earbuds tell they were taken out by the pause they send** (a WF-1000XM6 does, by its wear detection), and that they
 * were put back by the play they send: Android tells an app nothing more of it. Both come to the media session.
 */
internal class AndroidAudioPlatform(private val context: Context) : AudioPlatform {
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val dir = File(context.filesDir, "audio")
    private var events: EarbudEvents? = null

    override val unavailable: String? get() = if (AndroidAudioHost.save == null) "This build of the app cannot save audios from YouTube." else null

    override val bedtimeNote: String
        get() = if (AndroidAudioHost.turnsRadiosOff()) "On this phone, Wi-Fi and Bluetooth go off too, and back on when the sleep ends. Alarms still ring."
        else "On this phone, Wi-Fi and Bluetooth stay on: the \"OmniApp radios\" helper is not installed. Alarms still ring."

    private fun fileOf(videoId: String): File? =
        dir.listFiles { f -> f.nameWithoutExtension == videoId && f.extension !in setOf("part", "ytdl", "temp") && f.length() > 0 }?.firstOrNull()

    override fun isSaved(videoId: String): Boolean = fileOf(videoId) != null

    override fun save(videoId: String, onDone: (title: String?, error: String?) -> Unit) {
        val save = AndroidAudioHost.save ?: return onDone(null, unavailable)
        Thread({
            val result = runCatching {
                dir.mkdirs()
                save(videoId, dir)
            }
            val error = result.exceptionOrNull()?.let { it.message?.lines()?.lastOrNull { l -> l.isNotBlank() } ?: "could not be saved" }
            onDone(result.getOrNull(), error ?: if (isSaved(videoId)) null else "could not be saved")
        }, "audio-save").start()
    }

    override fun earbudsConnected(): Boolean = earbuds() != null

    private fun earbuds(): AudioDeviceInfo? = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { device ->
        when (device.type) {
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> true
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> !isSpeaker(device.productName?.toString().orEmpty())
            else -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && device.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && device.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }
    }

    /** Whether the paired device [name] says it is a speaker or a car; false where the phone may not ask (Nearby devices refused). */
    @Suppress("MissingPermission")
    private fun isSpeaker(name: String): Boolean = runCatching {
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        adapter?.bondedDevices.orEmpty().firstOrNull { it.name == name }?.bluetoothClass?.deviceClass in setOf(
            BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER, BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO,
            BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO, BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO,
        )
    }.getOrDefault(false)

    private var player: MediaPlayer? = null
    private var onEnd: ((TrackEnd) -> Unit)? = null
    private var onEarbuds = false
    private var endMillis: Long? = null
    private var prepared = false
    private var wanted = false

    private val attributes =
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        // A call, another player: paused as if the earbuds had asked, and played again by them or by the user.
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) events?.onTakenOut()
    }
    private val focusRequest: AudioFocusRequest? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes).setOnAudioFocusChangeListener(focusListener, main).build()
        } else null

    private val session: MediaSession by lazy {
        MediaSession(context, "OmniApp playlist").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPause() { events?.onTakenOut() }
                override fun onStop() { events?.onTakenOut() }
                override fun onPlay() { events?.onPutBack() }
            }, main)
        }
    }

    private val gone = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) {
            if (onEarbuds && earbuds() == null) ended(TrackEnd.EarbudsGone)
        }
    }
    private val noisy = object : BroadcastReceiver() {
        // Said before the sound would move to the phone's own speaker.
        override fun onReceive(context: Context?, intent: Intent?) {
            if (onEarbuds) ended(TrackEnd.EarbudsGone)
        }
    }
    private var watching = false

    override fun listen(events: EarbudEvents) {
        this.events = events
    }

    override fun play(videoId: String, startMillis: Long, endMillis: Long?, onEarbuds: Boolean, onEnd: (TrackEnd) -> Unit) {
        main.post {
            release()
            this.onEnd = onEnd
            this.onEarbuds = onEarbuds
            this.endMillis = endMillis
            wanted = true
            val file = fileOf(videoId)
            val output = if (onEarbuds) earbuds() else null
            when {
                file == null -> return@post ended(TrackEnd.Failed("not saved on this phone"))
                onEarbuds && output == null -> return@post ended(TrackEnd.EarbudsGone)
            }
            watch()
            val next = MediaPlayer()
            player = next
            runCatching {
                next.setAudioAttributes(attributes)
                // The phone is locked, its screen off, while it plays.
                next.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK)
                next.setDataSource(file!!.path)
                if (output != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) next.preferredDevice = output
                next.setOnCompletionListener { ended(TrackEnd.Finished) }
                next.setOnErrorListener { _, what, extra -> ended(TrackEnd.Failed("the phone cannot play it ($what, $extra)")); true }
                next.setOnPreparedListener {
                    if (startMillis >= next.duration && next.duration > 0) return@setOnPreparedListener ended(TrackEnd.Failed("it is shorter than its start"))
                    next.setOnSeekCompleteListener {
                        prepared = true
                        if (wanted) begin()
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) next.seekTo(startMillis, MediaPlayer.SEEK_CLOSEST) else next.seekTo(startMillis.toInt())
                }
                next.prepareAsync()
            }.onFailure { ended(TrackEnd.Failed(it.message ?: "could not be played")) }
        }
    }

    private fun begin() {
        val now = player ?: return
        val level = if (AppVolume.muted) 0f else AppVolume.level
        now.setVolume(level, level)
        now.start()
        tell(playing = true)
        watchEnd()
    }

    private val atEnd = Runnable { watchEnd() }

    /** Ends the track where it is cut: looked at again when it should be there, since playing can lag behind the clock. */
    private fun watchEnd() {
        main.removeCallbacks(atEnd)
        val now = player ?: return
        val end = endMillis ?: return
        if (!prepared || !now.isPlaying) return
        val left = end - now.currentPosition
        if (left <= 0) ended(TrackEnd.Finished) else main.postDelayed(atEnd, left)
    }

    override fun pause() {
        main.post {
            wanted = false
            main.removeCallbacks(atEnd)
            if (prepared) runCatching { player?.pause() }
            tell(playing = false)
        }
    }

    override fun resume() {
        main.post {
            wanted = true
            if (onEarbuds && earbuds() == null) return@post ended(TrackEnd.EarbudsGone)
            if (prepared) begin()
        }
    }

    override fun stop() {
        main.post { release() }
    }

    private fun ended(how: TrackEnd) {
        val tell = onEnd
        release()
        tell?.invoke(how)
    }

    private fun release() {
        main.removeCallbacks(atEnd)
        onEnd = null
        prepared = false
        wanted = false
        player?.let { old -> runCatching { old.release() } }
        player = null
        unwatch()
    }

    private fun watch() {
        if (watching) return
        watching = true
        audio.registerAudioDeviceCallback(gone, main)
        context.registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) focusRequest?.let(audio::requestAudioFocus)
        else @Suppress("DEPRECATION") audio.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        session.isActive = true
    }

    private fun unwatch() {
        if (!watching) return
        watching = false
        runCatching { audio.unregisterAudioDeviceCallback(gone) }
        runCatching { context.unregisterReceiver(noisy) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) focusRequest?.let(audio::abandonAudioFocusRequest)
        else @Suppress("DEPRECATION") audio.abandonAudioFocus(focusListener)
        session.isActive = false
    }

    private fun tell(playing: Boolean) {
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP)
                .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, player?.takeIf { prepared }?.currentPosition?.toLong() ?: 0L, if (playing) 1f else 0f)
                .build(),
        )
    }
}
