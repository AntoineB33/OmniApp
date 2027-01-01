package org.example.project

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import org.example.project.scheduler.platform.AndroidAudioHost
import org.example.project.scheduler.platform.AudioPlayer
import org.example.project.scheduler.platform.Diagnostics

/**
 * Keeps what plays playing with the app off the screen and the phone locked, and shows it there with its buttons. It lives
 * from the press of Play to the end of the playlist, its pauses included: Android starts no service of this kind for an app
 * that is not on the screen, so one stopped at each pause could not come back.
 */
class PlaylistService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = this
        asked = false
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            PAUSE -> AudioPlayer.current.pause()
            PLAY -> AudioPlayer.current.resume()
            NEXT -> AudioPlayer.current.skip()
            STOP -> AudioPlayer.current.stop()
        }
        // Owed to Android for each start, even one whose playlist was stopped before it came.
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            else startForeground(NOTIFICATION_ID, notification())
        }.onFailure { Diagnostics.log("playlist service not in the foreground: ${it.message}") }
        if (shown == null) end()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (running === this) running = null
        super.onDestroy()
    }

    private fun end() {
        running = null
        stopSelf()
    }

    private fun notification(): Notification {
        val now = shown
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Playlists", NotificationManager.IMPORTANCE_LOW).apply { description = "What is playing, and its buttons" },
                )
            }
            Notification.Builder(this, CHANNEL_ID)
        } else @Suppress("DEPRECATION") Notification.Builder(this)
        builder.setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(now?.title ?: "OmniApp")
            .setContentText(now?.playlist)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(now?.playing == true)
        if (now != null) {
            builder.addAction(if (now.playing) button("Pause", PAUSE, android.R.drawable.ic_media_pause) else button("Play", PLAY, android.R.drawable.ic_media_play))
                .addAction(button("Next", NEXT, android.R.drawable.ic_media_next))
                .addAction(button("Stop", STOP, android.R.drawable.ic_menu_close_clear_cancel))
                .setStyle(Notification.MediaStyle().setMediaSession(now.session).setShowActionsInCompactView(0, 1, 2))
        }
        return builder.build()
    }

    private fun button(label: String, action: String, icon: Int): Notification.Action =
        Notification.Action.Builder(
            Icon.createWithResource(this, icon), label,
            PendingIntent.getService(this, 0, Intent(this, PlaylistService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE),
        ).build()

    companion object {
        private const val CHANNEL_ID = "omniapp_playlists"
        private const val NOTIFICATION_ID = 1003
        private const val PAUSE = "org.example.project.PLAYLIST_PAUSE"
        private const val PLAY = "org.example.project.PLAYLIST_PLAY"
        private const val NEXT = "org.example.project.PLAYLIST_NEXT"
        private const val STOP = "org.example.project.PLAYLIST_STOP"

        private var shown: AndroidAudioHost.Shown? = null
        private var running: PlaylistService? = null
        private var asked = false

        /** On the main thread, as the service itself: [next] is shown, and the service with it; null ends it. */
        fun show(context: Context, next: AndroidAudioHost.Shown?) {
            shown = next
            val service = running
            when {
                service != null && next == null -> service.end()
                service != null -> (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, service.notification())
                // Asked for and not there yet: it reads what is shown when it comes.
                next == null || asked -> Unit
                else -> runCatching {
                    val intent = Intent(context, PlaylistService::class.java)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent) else context.startService(intent)
                    asked = true
                }.onFailure { Diagnostics.log("playlist service not started: ${it.message}") }
            }
        }
    }
}
