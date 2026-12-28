package ru.nighttimer.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.CountDownTimer
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat

class TimerService : Service() {

    companion object {
        const val ACTION_START = "ru.nighttimer.app.START"
        const val ACTION_PAUSE = "ru.nighttimer.app.PAUSE"
        const val ACTION_STOP = "ru.nighttimer.app.STOP"
        const val ACTION_STATE = "ru.nighttimer.app.STATE"

        const val EXTRA_DURATION = "duration"
        const val EXTRA_REMAINING = "remaining"
        const val EXTRA_STATE = "state"

        const val STATE_IDLE = "IDLE"
        const val STATE_RUNNING = "RUNNING"
        const val STATE_PAUSED = "PAUSED"

        private const val CHANNEL_ID = "night_timer_channel"
        private const val NOTIF_ID = 101
    }

    private var timer: CountDownTimer? = null
    private var state = STATE_IDLE
    private var totalDurationMs = 0L
    private var remainingMs = 0L
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeRingtone: Ringtone? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (state == STATE_PAUSED && remainingMs > 0L) {
                    startCountdown(remainingMs)
                } else {
                    val dur = intent.getLongExtra(EXTRA_DURATION, 0L)
                    if (dur > 0L) {
                        totalDurationMs = dur
                        startCountdown(totalDurationMs)
                    }
                }
            }
            ACTION_PAUSE -> pauseCountdown()
            ACTION_STOP -> stopCountdown()
        }
        return START_NOT_STICKY
    }

    private fun startCountdown(duration: Long) {
        timer?.cancel()
        state = STATE_RUNNING
        remainingMs = duration
        startForeground(NOTIF_ID, buildNotification(remainingMs))
        broadcastState()

        timer = object : CountDownTimer(duration, 250L) {
            override fun onTick(millisUntilFinished: Long) {
                remainingMs = millisUntilFinished
                updateNotification(remainingMs)
                broadcastState()
            }

            override fun onFinish() {
                remainingMs = 0L
                broadcastState()
                triggerAlert()
                // Автоматический повтор цикла
                if (state == STATE_RUNNING && totalDurationMs > 0L) {
                    startCountdown(totalDurationMs)
                }
            }
        }.start()
    }

    private fun pauseCountdown() {
        timer?.cancel()
        state = STATE_PAUSED
        updateNotification(remainingMs)
        broadcastState()
    }

    private fun stopCountdown() {
        timer?.cancel()
        stopRingtone()
        state = STATE_IDLE
        remainingMs = 0L
        broadcastState()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun triggerAlert() {
        // Сигнал на 2 секунды
        try {
            stopRingtone()
            val prefs = getSharedPreferences("timer", Context.MODE_PRIVATE)
            val uriStr = prefs.getString("ringtone", null)
            val uri = if (uriStr != null) Uri.parse(uriStr)
            else RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

            val ring = RingtoneManager.getRingtone(applicationContext, uri)
            if (ring != null) {
                ring.audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                ring.play()
                activeRingtone = ring
                mainHandler.postDelayed({ stopRingtone() }, 2000L)
            }
        } catch (_: Exception) { }

        // Плавающее окно поверх экрана на 2 секунды (если разрешено)
        if (Settings.canDrawOverlays(this)) {
            mainHandler.post { showOverlayBanner() }
        }
    }

    private fun stopRingtone() {
        try {
            activeRingtone?.stop()
            activeRingtone = null
        } catch (_: Exception) { }
    }

    private fun showOverlayBanner() {
        try {
            val wm = getSystemService(WINDOW_SERVICE) as WindowManager
            val banner = TextView(this).apply {
                text = "Цикл завершён! Новый отсчёт..."
                textSize = 18f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#E60F172A"))
                setPadding(48, 32, 48, 32)
                gravity = Gravity.CENTER
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                else
                    @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = 140
            }
            wm.addView(banner, params)
            mainHandler.postDelayed({
                try { wm.removeView(banner) } catch (_: Exception) { }
            }, 2500L)
        } catch (_: Exception) { }
    }

    private fun broadcastState() {
        val intent = Intent(ACTION_STATE).apply {
            setPackage(packageName)
            putExtra(EXTRA_REMAINING, remainingMs)
            putExtra(EXTRA_STATE, state)
        }
        sendBroadcast(intent)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Таймер тренировки",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(ms: Long): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val text = if (state == STATE_PAUSED) "Пауза: ${formatMs(ms)}" else "Осталось: ${formatMs(ms)}"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Рекуррентный таймер")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(ms: Long) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(ms))
    }

    override fun onDestroy() {
        timer?.cancel()
        stopRingtone()
        super.onDestroy()
    }
}
