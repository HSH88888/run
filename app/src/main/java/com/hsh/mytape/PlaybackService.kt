package com.hsh.mytape

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/** 알림창·잠금화면·이어폰 버튼이 앱에 보내는 명령 ("play" | "pause" | "stop") */
object MediaControls {
    @Volatile
    var onCommand: ((String) -> Unit)? = null
}

/**
 * 화면이 꺼지거나 앱이 뒤로 가도 카세트가 계속 돌게 한다.
 * 알림창과 잠금화면에 지금 곡과 재생/일시정지를 띄운다.
 */
class PlaybackService : Service() {

    private var session: MediaSession? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var playing = false
    private var inForeground = false
    private var title = ""
    private var artist = ""

    override fun onCreate() {
        super.onCreate()
        running = true
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "카세트 재생", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                setSound(null, null)
            }
        )
        session = MediaSession(this, "MyTape").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = MediaControls.onCommand?.invoke("play") ?: Unit
                override fun onPause() = MediaControls.onCommand?.invoke("pause") ?: Unit
                override fun onStop() {
                    MediaControls.onCommand?.invoke("pause")
                    stopSelf()
                }
            })
            isActive = true
        }
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MyTape:play").apply { setReferenceCounted(false) }
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        wifiLock = wm?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "MyTape:play")?.apply { setReferenceCounted(false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CLOSE -> {
                MediaControls.onCommand?.invoke("pause")
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE -> {
                if (playing) MediaControls.onCommand?.invoke("pause") else MediaControls.onCommand?.invoke("play")
            }
            else -> {
                intent?.getStringExtra(EXTRA_TITLE)?.let { if (it.isNotBlank()) title = it }
                intent?.getStringExtra(EXTRA_ARTIST)?.let { artist = it }
                playing = intent?.getBooleanExtra(EXTRA_PLAYING, playing) ?: playing
            }
        }
        show()
        updateLocks()
        return START_NOT_STICKY
    }

    private fun updateLocks() {
        try {
            if (playing) {
                if (wakeLock?.isHeld == false) wakeLock?.acquire(6 * 60 * 60 * 1000L)
                if (wifiLock?.isHeld == false) wifiLock?.acquire()
            } else {
                if (wakeLock?.isHeld == true) wakeLock?.release()
                if (wifiLock?.isHeld == true) wifiLock?.release()
            }
        } catch (e: Exception) {
        }
    }

    private fun show() {
        val s = session ?: return
        s.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP
                )
                .setState(
                    if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f,
                )
                .build()
        )
        val shown = title.ifBlank { "MyTape" }
        s.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, shown)
                .putString(
                    MediaMetadata.METADATA_KEY_ARTIST,
                    (if (artist.isBlank()) "MYTAPE" else artist) + if (playing) " · 재생 중" else " · 멈춤",
                )
                .build()
        )
        val imm = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val content = PendingIntent.getActivity(this, 0, open, imm)
        val toggle = PendingIntent.getService(
            this, 1, Intent(this, PlaybackService::class.java).setAction(ACTION_TOGGLE), imm,
        )
        val close = PendingIntent.getService(
            this, 2, Intent(this, PlaybackService::class.java).setAction(ACTION_CLOSE), imm,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_tape)
            .setContentTitle(shown)
            .setContentText(if (playing) "▶ 재생 중" else "❚❚ 멈춤")
            .setContentIntent(content)
            .setDeleteIntent(close)
            .setOngoing(playing)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, if (playing) R.drawable.ic_pause_notif else R.drawable.ic_play_notif),
                    if (playing) "일시정지" else "재생", toggle,
                ).build()
            )
            .addAction(
                Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_close_notif), "닫기", close).build()
            )
            .setStyle(Notification.MediaStyle().setMediaSession(s.getSessionToken()).setShowActionsInCompactView(0, 1))
            .build()
        if (inForeground) {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, n)
            return
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIF_ID, n)
            }
            inForeground = true
        } catch (e: Exception) {
            stopSelf()
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 최근 앱에서 지워도: 백그라운드 재생이 켜져 있으면 계속, 꺼져 있으면 멈춘다
        if (!keepOnExit) {
            MediaControls.onCommand?.invoke("pause")
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        running = false
        playing = false
        updateLocks()
        session?.release()
        session = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_TOGGLE = "com.hsh.mytape.TOGGLE"
        const val ACTION_CLOSE = "com.hsh.mytape.CLOSE"
        const val EXTRA_TITLE = "title"
        const val EXTRA_ARTIST = "artist"
        const val EXTRA_PLAYING = "playing"
        private const val CHANNEL = "cassette"
        private const val NOTIF_ID = 45

        @Volatile
        var running = false
            private set

        /** BACKGROUND 건반 — 켜져 있으면 앱을 닫아도 재생을 이어 간다 */
        @Volatile
        var keepOnExit = true

        fun send(context: Context, title: String, artist: String, playing: Boolean) {
            val i = Intent(context, PlaybackService::class.java)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_ARTIST, artist)
                .putExtra(EXTRA_PLAYING, playing)
            try {
                if (running) context.startService(i) else context.startForegroundService(i)
            } catch (e: Exception) {
                // 알림을 못 띄워도 재생 자체는 계속된다
            }
        }
    }
}
