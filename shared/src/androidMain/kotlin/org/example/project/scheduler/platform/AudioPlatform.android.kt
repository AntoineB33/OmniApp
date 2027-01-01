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
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.KeyEvent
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

    /** What the system is to show of what plays, and [session] its buttons: null once nothing plays. On the main thread. */
    class Shown(val title: String, val playlist: String, val playing: Boolean, val session: MediaSession.Token)

    @Volatile
    var show: (Shown?) -> Unit = {}

    @Volatile
    var closeForSleep: ((reopenAtMillis: Long) -> Unit)? = null

    /** Whether the helper that turns Wi-Fi and Bluetooth off is installed. */
    @Volatile
    var turnsRadiosOff: () -> Boolean = { false }

    /** Turns them off for a few seconds, then back on, and says how it went. */
    @Volatile
    var tryRadios: (onDone: (said: String?) -> Unit) -> Unit = { it(null) }
}

actual fun closeAppForSleep(reopenAtMillis: Long) {
    AndroidAudioHost.closeForSleep?.invoke(reopenAtMillis)
}

/**
 * The phone's. Everything about the player runs on the main thread, where `MediaPlayer` and the media session answer.
 *
 * **The earbuds tell they were taken out by the pause they send** (a WF-1000XM6 does, by its wear detection), and that they
 * were put back by the play they send: Android tells an app nothing more of it. Both come to the media session as keys; what
 * is pressed on the screen comes there as orders.
 */
internal class AndroidAudioPlatform(private val context: Context) : AudioPlatform {
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val dir = File(context.filesDir, "audio")
    private var events: PlaybackEvents? = null

    override val unavailable: String? get() = if (AndroidAudioHost.save == null) "This build of the app cannot save audios from YouTube." else null

    override val bedtimeNote: String
        get() = if (AndroidAudioHost.turnsRadiosOff()) "On this phone, Wi-Fi and Bluetooth go off too, and back on when the sleep ends. Alarms still ring."
        else "On this phone, Wi-Fi and Bluetooth stay on: the \"OmniApp radios\" helper is not installed. Alarms still ring."

    override val bedtimeTry: AudioRemedy?
        get() = if (!AndroidAudioHost.turnsRadiosOff()) null else AudioRemedy(
            "Try Wi-Fi and Bluetooth off",
            "Off for a few seconds, then on again. A phone that asks whether the helper may is answered now, not at bedtime.",
        ) { onDone -> AndroidAudioHost.tryRadios(onDone) }

    private fun files(): List<File> = dir.listFiles { f -> f.extension !in UNFINISHED && f.length() > 0 }.orEmpty().toList()

    private fun filesOf(videoId: String): List<File> = files().filter { it.nameWithoutExtension == videoId }

    override fun saved(): Set<String> = files().mapTo(HashSet()) { it.nameWithoutExtension }

    override fun save(videoId: String, onDone: (title: String?, error: String?) -> Unit) {
        val save = AndroidAudioHost.save ?: return onDone(null, unavailable)
        Thread({
            val result = runCatching {
                dir.mkdirs()
                val before = filesOf(videoId)
                // Saved again as another type, it is the new one that is played.
                save(videoId, dir).also { if (filesOf(videoId).size > before.size) before.forEach { it.delete() } }
            }
            val error = result.exceptionOrNull()?.let { it.message ?: "could not be saved" }
            onDone(result.getOrNull(), error ?: if (videoId in saved()) null else "could not be saved")
        }, "audio-save").start()
    }

    override fun earbudsConnected(): Boolean = earbuds() != null

    private fun earbuds(): AudioDeviceInfo? = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { device ->
        when (device.type) {
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> true
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> !isSpeaker(device.productName?.toString().orEmpty())
            else -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && device.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && device.type == AudioDeviceInfo.TYPE_HEARING_AID ||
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

    private var track: Track? = null
    private var player: MediaPlayer? = null
    private var onEnd: ((TrackEnd) -> Unit)? = null
    private var prepared = false
    private var wanted = false

    private val attributes =
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

    override fun listen(events: PlaybackEvents) {
        this.events = events
    }

    // ----- The sound, shared with the other apps ------------------------------------------------------------------

    private var focused = false

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                focused = true
                events?.onGivenBack()
            }
            // Lost to another player, it is not given back: the user's own press takes it again.
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                focused = false
                events?.onInterrupted()
            }
        }
    }
    private val focusRequest: AudioFocusRequest? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes)
                // In a call it is given once the call is over.
                .setAcceptsDelayedFocusGain(true).setOnAudioFocusChangeListener(focusListener, main).build()
        } else null

    private fun askFocus(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) audio.requestAudioFocus(focusRequest!!)
        else @Suppress("DEPRECATION") audio.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)

    private fun leaveFocus() {
        focused = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) audio.abandonAudioFocusRequest(focusRequest!!)
        else @Suppress("DEPRECATION") audio.abandonAudioFocus(focusListener)
    }

    // ----- What the system shows, and the keys it hands over ------------------------------------------------------

    private val session: MediaSession by lazy {
        MediaSession(context, "OmniApp playlist").apply {
            // Before Android 8, a session is handed the keys only where it says it takes them.
            @Suppress("DEPRECATION")
            setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
            setCallback(object : MediaSession.Callback() {
                override fun onMediaButtonEvent(intent: Intent): Boolean {
                    @Suppress("DEPRECATION")
                    val key = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return super.onMediaButtonEvent(intent)
                    val told: (PlaybackEvents) -> Unit = when (key.keyCode) {
                        KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> PlaybackEvents::onTakenOut
                        KeyEvent.KEYCODE_MEDIA_PLAY -> PlaybackEvents::onPutBack
                        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> PlaybackEvents::onPlayPause
                        KeyEvent.KEYCODE_MEDIA_NEXT -> PlaybackEvents::onNext
                        else -> return super.onMediaButtonEvent(intent)
                    }
                    if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) events?.let(told)
                    return true
                }

                override fun onPause() { events?.onPause() }
                override fun onPlay() { events?.onPlay() }
                override fun onSkipToNext() { events?.onNext() }
                override fun onStop() { events?.onStop() }
            }, main)
        }
    }

    private fun tell(state: Int) {
        val now = track ?: return
        val title = now.title.ifBlank { "Audio" }
        session.setMetadata(
            MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, now.playlist.ifBlank { "OmniApp" }).build(),
        )
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_STOP,
                )
                .setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (state == PlaybackState.STATE_PLAYING) 1f else 0f)
                .build(),
        )
        session.isActive = true
        AndroidAudioHost.show(AndroidAudioHost.Shown(title, now.playlist, state != PlaybackState.STATE_PAUSED, session.sessionToken))
    }

    // ----- Playing ------------------------------------------------------------------------------------------------

    private val gone = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) {
            if (track?.onEarbuds == true && earbuds() == null) ended(TrackEnd.EarbudsGone)
        }
    }
    private val noisy = object : BroadcastReceiver() {
        // Said before the sound would move to the phone's own speaker, where nothing that was on earbuds is to go on.
        override fun onReceive(context: Context?, intent: Intent?) {
            if (player != null) ended(TrackEnd.EarbudsGone)
        }
    }
    private var watching = false

    override fun waitFor(track: Track) {
        main.post {
            release()
            this.track = track
            tell(PlaybackState.STATE_BUFFERING)
        }
    }

    override fun play(track: Track, onEnd: (TrackEnd) -> Unit) {
        main.post {
            release()
            this.track = track
            this.onEnd = onEnd
            wanted = true
            val file = filesOf(track.videoId).firstOrNull()
            val output = if (track.onEarbuds) earbuds() else null
            when {
                file == null -> return@post ended(TrackEnd.Failed("not saved on this phone"))
                track.onEarbuds && output == null -> return@post ended(TrackEnd.EarbudsGone)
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
                    if (track.startMillis >= next.duration && next.duration > 0) return@setOnPreparedListener ended(TrackEnd.Failed("it is shorter than its start"))
                    next.setOnSeekCompleteListener {
                        prepared = true
                        if (wanted) begin()
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) next.seekTo(track.startMillis, MediaPlayer.SEEK_CLOSEST)
                    else next.seekTo(track.startMillis.toInt())
                }
                next.prepareAsync()
            }.onFailure { ended(TrackEnd.Failed(it.message ?: "could not be played")) }
        }
    }

    private fun begin() {
        val now = player ?: return
        if (!focused) when (askFocus()) {
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> focused = true
            // Given later, as at the end of a call: paused until then.
            AUDIOFOCUS_REQUEST_DELAYED -> {
                events?.onInterrupted()
                return
            }
            else -> return ended(TrackEnd.Refused("Another app keeps the sound: play it again once it is over."))
        }
        setVolume()
        now.start()
        tell(PlaybackState.STATE_PLAYING)
        watchEnd()
    }

    private fun setVolume() {
        val level = if (AppVolume.muted) 0f else AppVolume.level
        runCatching { player?.setVolume(level, level) }
    }

    override fun volumeChanged() {
        main.post(::setVolume)
    }

    private val atEnd = Runnable { watchEnd() }

    /** Ends the track where it is cut: looked at again when it should be there, since playing can lag behind the clock. */
    private fun watchEnd() {
        main.removeCallbacks(atEnd)
        val now = player ?: return
        val end = track?.endMillis ?: return
        if (!prepared || !now.isPlaying) return
        val left = end - now.currentPosition
        if (left <= 0) ended(TrackEnd.Finished) else main.postDelayed(atEnd, left)
    }

    override fun pause() {
        main.post {
            wanted = false
            main.removeCallbacks(atEnd)
            if (prepared) runCatching { player?.pause() }
            tell(PlaybackState.STATE_PAUSED)
        }
    }

    override fun resume() {
        main.post {
            wanted = true
            if (track?.onEarbuds == true && earbuds() == null) return@post ended(TrackEnd.EarbudsGone)
            if (prepared) begin()
        }
    }

    override fun stop() {
        main.post {
            release()
            if (track == null) return@post
            track = null
            unwatch()
            leaveFocus()
            session.isActive = false
            AndroidAudioHost.show(null)
        }
    }

    /** Only the sound is let go: the next track, or the end, is the player's to decide ([stop]). */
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
    }

    private fun watch() {
        if (watching) return
        watching = true
        audio.registerAudioDeviceCallback(gone, main)
        context.registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
    }

    private fun unwatch() {
        if (!watching) return
        watching = false
        runCatching { audio.unregisterAudioDeviceCallback(gone) }
        runCatching { context.unregisterReceiver(noisy) }
    }

    private companion object {
        val UNFINISHED = setOf("part", "ytdl", "temp")

        /** [AudioManager.AUDIOFOCUS_REQUEST_DELAYED], which Android names from its version 8 on. */
        const val AUDIOFOCUS_REQUEST_DELAYED = 2
    }
}
