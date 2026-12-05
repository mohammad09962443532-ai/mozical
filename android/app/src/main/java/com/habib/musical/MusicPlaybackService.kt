package com.habib.musical

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.pm.ServiceInfo
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.io.File

class MusicPlaybackService : Service() {
    private var player: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var title = "Musical"
    private var artist = ""
    private var focusRequest: AudioFocusRequest? = null
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> pausePlayback()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                resumeAfterFocus = true
                pausePlayback()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> player?.setVolume(0.2f, 0.2f)
            AudioManager.AUDIOFOCUS_GAIN -> player?.let {
                it.setVolume(1f, 1f)
                if (resumeAfterFocus) { it.start(); resumeAfterFocus = false; updateState(true) }
            }
        }
    }
    private var resumeAfterFocus = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> startPlayback(intent)
            ACTION_TOGGLE -> togglePlayback()
            ACTION_PAUSE -> pausePlayback()
            ACTION_RESUME -> resumePlayback()
            ACTION_SEEK -> {
                val position = intent.getIntExtra(EXTRA_POSITION, 0)
                try { player?.seekTo(position.coerceAtLeast(0)) } catch (_: Exception) {}
            }
            ACTION_STOP -> {
                releasePlayer()
                stopForegroundCompat()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startPlayback(intent: Intent) {
        val path = intent.getStringExtra(EXTRA_PATH) ?: return stopSelf()
        val file = File(path)
        if (!file.isFile || !file.canRead()) return stopSelf()
        title = intent.getStringExtra(EXTRA_TITLE) ?: "آهنگ"
        artist = intent.getStringExtra(EXTRA_ARTIST) ?: ""
        releasePlayer()
        createChannel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(false),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, notification(false))
        }
        requestFocus()
        try {
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build())
                setWakeMode(this@MusicPlaybackService, android.os.PowerManager.PARTIAL_WAKE_LOCK)
                setDataSource(file.absolutePath)
                setOnPreparedListener {
                    it.start()
                    updateState(true)
                    startProgressUpdates()
                }
                setOnCompletionListener {
                    updateState(false)
                    sendBroadcast(Intent(ACTION_COMPLETED).setPackage(packageName))
                    stopForegroundCompat()
                    releasePlayer()
                }
                setOnErrorListener { _, _, _ ->
                    updateState(false)
                    sendBroadcast(Intent(ACTION_ERROR).setPackage(packageName))
                    stopForegroundCompat()
                    releasePlayer()
                    true
                }
                prepareAsync()
            }
        } catch (_: Exception) {
            releasePlayer()
            stopForegroundCompat()
            stopSelf()
        }
    }

    private fun togglePlayback() {
        val p = player ?: return
        if (p.isPlaying) { resumeAfterFocus = false; pausePlayback() } else resumePlayback()
    }

    private fun pausePlayback() {
        val p = player ?: return
        try {
            if (p.isPlaying) {
                p.pause()
                updateState(false)
            }
        } catch (_: Exception) {}
    }

    private fun resumePlayback() {
        val p = player ?: return
        try {
            if (!p.isPlaying) {
                requestFocus()
                p.start()
                updateState(true)
                startProgressUpdates()
            }
        } catch (_: Exception) {}
    }

    private fun requestFocus() {
        val manager = getSystemService(AUDIO_SERVICE) as AudioManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build())
                .setOnAudioFocusChangeListener(focusListener)
                .build()
            focusRequest = request
            manager.requestAudioFocus(request)
        } else {
            @Suppress("DEPRECATION")
            manager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        }
    }

    private fun abandonFocus() {
        val manager = getSystemService(AUDIO_SERVICE) as AudioManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) focusRequest?.let { manager.abandonAudioFocusRequest(it) }
        else {
            @Suppress("DEPRECATION")
            manager.abandonAudioFocus(focusListener)
        }
        focusRequest = null
    }

    private fun updateState(playing: Boolean) {
        isPlaying = playing
        duration = try { player?.duration ?: 0 } catch (_: Exception) { 0 }
        position = try { player?.currentPosition ?: 0 } catch (_: Exception) { 0 }
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, notification(playing))
        sendBroadcast(Intent(ACTION_STATE).setPackage(packageName)
            .putExtra(EXTRA_PLAYING, playing))
    }

    private fun startProgressUpdates() {
        handler.removeCallbacks(progressRunnable)
        handler.post(progressRunnable)
    }

    private val progressRunnable = object : Runnable {
        override fun run() {
            val p = player ?: return
            if (p.isPlaying) {
                position = try { p.currentPosition } catch (_: Exception) { 0 }
                duration = try { p.duration } catch (_: Exception) { 0 }
                handler.postDelayed(this, 500)
            }
        }
    }

    private fun notification(playing: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this, 10, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggle = PendingIntent.getService(
            this, 11, Intent(this, MusicPlaybackService::class.java).setAction(ACTION_TOGGLE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 12, Intent(this, MusicPlaybackService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(artist.ifBlank { "Musical" })
            .setContentIntent(open)
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "مکث" else "ادامه", toggle)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "توقف", stop)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "پخش موسیقی", NotificationManager.IMPORTANCE_LOW)
            channel.description = "کنترل پخش موسیقی Musical"
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    @Suppress("DEPRECATION")
    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) super.stopForeground(STOP_FOREGROUND_REMOVE)
        else super.stopForeground(true)
    }

    private fun releasePlayer() {
        handler.removeCallbacks(progressRunnable)
        try { player?.setOnCompletionListener(null); player?.release() } catch (_: Exception) {}
        player = null
        isPlaying = false
        position = 0
        duration = 0
        abandonFocus()
    }

    override fun onDestroy() {
        releasePlayer()
        super.onDestroy()
    }

    companion object {
        const val ACTION_PLAY = "com.habib.musical.PLAY"
        const val ACTION_TOGGLE = "com.habib.musical.TOGGLE"
        const val ACTION_PAUSE = "com.habib.musical.PAUSE"
        const val ACTION_RESUME = "com.habib.musical.RESUME"
        const val ACTION_SEEK = "com.habib.musical.SEEK"
        const val ACTION_STOP = "com.habib.musical.STOP"
        const val ACTION_COMPLETED = "com.habib.musical.COMPLETED"
        const val ACTION_ERROR = "com.habib.musical.ERROR"
        const val ACTION_STATE = "com.habib.musical.STATE"
        const val EXTRA_PATH = "path"
        const val EXTRA_TITLE = "title"
        const val EXTRA_ARTIST = "artist"
        const val EXTRA_POSITION = "position"
        const val EXTRA_PLAYING = "playing"
        private const val CHANNEL_ID = "musical_playback"
        private const val NOTIFICATION_ID = 4201
        @Volatile var isPlaying = false
            private set
        @Volatile var position = 0
            private set
        @Volatile var duration = 0
            private set
    }
}
