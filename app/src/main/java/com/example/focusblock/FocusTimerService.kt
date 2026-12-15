package com.example.focusblock

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.os.Build
import android.os.IBinder
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class FocusTimerService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var timerJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_ALARM -> {
                stopAlarmAndService()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                stopTimerAndService()
                return START_NOT_STICKY
            }
        }

        val prefs = getSharedPreferences(FocusBlockAccessibilityService.PREFS_NAME, MODE_PRIVATE)
        val isFocusing = prefs.getBoolean(FocusBlockAccessibilityService.KEY_IS_FOCUSING, false)
        val isAlarming = prefs.getBoolean(KEY_IS_ALARMING, false)
        val focusEndTime = prefs.getLong(FocusBlockAccessibilityService.KEY_FOCUS_END_TIME, 0L)
        val isHardcore = prefs.getBoolean(FocusBlockAccessibilityService.KEY_IS_HARDCORE_MODE, false)

        // กรณี Service ถูกปลุกขึ้นมาใหม่ขณะยังอยู่ในโหมดสั่นแจ้งเตือนหมดเวลา
        if (!isFocusing && isAlarming) {
            enterAlarmMode()
            return START_STICKY
        }

        val remainingMs = focusEndTime - System.currentTimeMillis()

        // หากเริ่มรอบโฟกัสใหม่ ให้หยุดการสั่นเดิม (ถ้ามี) และเข้าโหมด foreground ทันที
        stopVibration()
        if (isAlarming) {
            prefs.edit { putBoolean(KEY_IS_ALARMING, false) }
        }
        getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID_ALARM)

        val initialRemainingSec = ((remainingMs.coerceAtLeast(0L) + 999L) / 1000L).toInt()
        val initialNotification = buildTimerNotification(initialRemainingSec, isHardcore)
        startForegroundCompat(NOTIFICATION_ID_TIMER, initialNotification)

        if (!isFocusing || focusEndTime <= 0L) {
            stopTimerAndService()
            return START_NOT_STICKY
        }

        if (remainingMs <= 0L) {
            enterAlarmMode()
            return START_STICKY
        }

        startCountdownLoop(focusEndTime, isHardcore)
        return START_STICKY
    }

    private fun startCountdownLoop(targetEndTime: Long, isHardcore: Boolean) {
        timerJob?.cancel()
        val notificationManager = getSystemService(NotificationManager::class.java)
        val prefs = getSharedPreferences(FocusBlockAccessibilityService.PREFS_NAME, MODE_PRIVATE)

        timerJob = serviceScope.launch {
            var lastShownSec = -1
            while (isActive) {
                val now = System.currentTimeMillis()
                val remainingMs = targetEndTime - now

                if (remainingMs <= 0L) {
                    enterAlarmMode()
                    break
                }

                // ถ้าผู้ใช้กดหยุดหรือรีเซ็ตเองก่อนหมดเวลา ให้หยุด service โดยไม่เข้าสู่โหมดสั่นแจ้งเตือน
                val stillFocusing = prefs.getBoolean(
                    FocusBlockAccessibilityService.KEY_IS_FOCUSING,
                    false
                )
                if (!stillFocusing) {
                    stopTimerAndService()
                    break
                }

                val remainingSec = ((remainingMs + 999L) / 1000L).toInt()
                if (remainingSec != lastShownSec) {
                    lastShownSec = remainingSec
                    notificationManager?.notify(
                        NOTIFICATION_ID_TIMER,
                        buildTimerNotification(remainingSec, isHardcore)
                    )
                }

                delay(minOf(500L, remainingMs))
            }
        }
    }

    private fun enterAlarmMode() {
        timerJob?.cancel()

        // ปลดล็อกแอปทันที แต่คง Service ไว้ในโหมดแจ้งเตือนสั่นต่อเนื่องจนกว่าผู้ใช้จะกดปิด
        val prefs = getSharedPreferences(FocusBlockAccessibilityService.PREFS_NAME, MODE_PRIVATE)
        prefs.edit {
            putBoolean(FocusBlockAccessibilityService.KEY_IS_FOCUSING, false)
            putLong(FocusBlockAccessibilityService.KEY_FOCUS_END_TIME, 0L)
            putBoolean(KEY_IS_ALARMING, true)
        }

        startAlarmVibration()

        val alarmNotification = buildAlarmNotification()
        startForegroundCompat(NOTIFICATION_ID_ALARM, alarmNotification)
        getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID_TIMER)
    }

    private fun stopAlarmAndService() {
        timerJob?.cancel()
        stopVibration()
        val prefs = getSharedPreferences(FocusBlockAccessibilityService.PREFS_NAME, MODE_PRIVATE)
        prefs.edit {
            putBoolean(KEY_IS_ALARMING, false)
        }
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager?.cancel(NOTIFICATION_ID_ALARM)
        notificationManager?.cancel(NOTIFICATION_ID_TIMER)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopTimerAndService() {
        timerJob?.cancel()
        stopVibration()
        val prefs = getSharedPreferences(FocusBlockAccessibilityService.PREFS_NAME, MODE_PRIVATE)
        prefs.edit {
            putBoolean(KEY_IS_ALARMING, false)
        }
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager?.cancel(NOTIFICATION_ID_ALARM)
        notificationManager?.cancel(NOTIFICATION_ID_TIMER)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startForegroundCompat(notificationId: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(notificationId, notification)
        }
    }

    private fun getVibrator(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private fun startAlarmVibration() {
        val vibrator = getVibrator() ?: return
        if (!vibrator.hasVibrator()) return

        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                val effect = VibrationEffect.createWaveform(ALARM_VIBRATION_PATTERN, 0)
                val attributes = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_ALARM)
                    .build()
                vibrator.vibrate(effect, attributes)
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> {
                val effect = VibrationEffect.createWaveform(ALARM_VIBRATION_PATTERN, 0)
                val audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                @Suppress("DEPRECATION")
                vibrator.vibrate(effect, audioAttributes)
            }
            else -> {
                val audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                @Suppress("DEPRECATION")
                vibrator.vibrate(ALARM_VIBRATION_PATTERN, 0, audioAttributes)
            }
        }
    }

    private fun stopVibration() {
        getVibrator()?.cancel()
    }

    private fun buildTimerNotification(remainingSeconds: Int, isHardcore: Boolean): Notification {
        val timeText = formatFocusDuration(remainingSeconds)

        val title = if (isHardcore) {
            "🔥 FocusBlock (Hardcore Mode)"
        } else {
            "🎯 FocusBlock กำลังโฟกัส"
        }
        val content = "เหลือเวลาอีก $timeText • ระบบบล็อกแอปกำลังทำงาน"

        return NotificationCompat.Builder(this, CHANNEL_ID_TIMER)
            .setSmallIcon(R.drawable.ic_focus_notification)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(createOpenAppPendingIntent())
            .build()
    }

    private fun buildAlarmNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID_DONE)
            .setSmallIcon(R.drawable.ic_focus_notification)
            .setContentTitle("🎉 โฟกัสครบเวลาแล้ว!")
            .setContentText("เยี่ยมมาก! ระบบปลดล็อกแอปให้แล้ว กดปุ่มเพื่อหยุดการสั่น")
            .setOngoing(true)
            .setAutoCancel(false)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(createOpenAppPendingIntent())
            .addAction(
                R.drawable.ic_focus_notification,
                "🔕 หยุดสั่น",
                createStopAlarmPendingIntent()
            )
            .build()
    }

    private fun createOpenAppPendingIntent(): PendingIntent {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            REQUEST_CODE_OPEN_APP,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createStopAlarmPendingIntent(): PendingIntent {
        val stopIntent = Intent(this, FocusTimerService::class.java).apply {
            action = ACTION_STOP_ALARM
        }
        return PendingIntent.getService(
            this,
            REQUEST_CODE_STOP_ALARM,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return

        val timerChannel = NotificationChannel(
            CHANNEL_ID_TIMER,
            "ตัวจับเวลาโฟกัส",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "แสดงเวลาโฟกัสที่เหลือแบบเรียลไทม์บนแถบสถานะ"
            setShowBadge(false)
        }

        val doneChannel = NotificationChannel(
            CHANNEL_ID_DONE,
            "แจ้งเตือนเมื่อโฟกัสครบเวลา",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "แจ้งเตือนและควบคุมการสั่นเมื่อครบเวลาโฟกัสที่ตั้งไว้"
            enableVibration(false)
        }

        manager.createNotificationChannel(timerChannel)
        manager.createNotificationChannel(doneChannel)
    }

    override fun onDestroy() {
        timerJob?.cancel()
        stopVibration()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val KEY_IS_ALARMING = "is_alarming"
        const val ACTION_STOP_ALARM = "com.example.focusblock.action.STOP_ALARM"

        private const val CHANNEL_ID_TIMER = "focus_timer_channel"
        private const val CHANNEL_ID_DONE = "focus_done_channel"
        private const val NOTIFICATION_ID_TIMER = 1001
        private const val NOTIFICATION_ID_ALARM = 1002
        private const val REQUEST_CODE_OPEN_APP = 0
        private const val REQUEST_CODE_STOP_ALARM = 1
        private const val ACTION_START = "com.example.focusblock.action.START_TIMER"
        private const val ACTION_STOP = "com.example.focusblock.action.STOP_TIMER"
        private val ALARM_VIBRATION_PATTERN = longArrayOf(0L, 500L, 400L, 500L, 800L)

        fun formatFocusDuration(totalSeconds: Int): String {
            val safeSeconds = totalSeconds.coerceAtLeast(0)
            val hours = safeSeconds / 3600
            val minutes = (safeSeconds % 3600) / 60
            val seconds = safeSeconds % 60
            return if (safeSeconds >= 3600) {
                "%02d:%02d:%02d".format(hours, minutes, seconds)
            } else {
                "%02d:%02d".format(minutes, seconds)
            }
        }

        fun start(context: Context) {
            val intent = Intent(context, FocusTimerService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FocusTimerService::class.java))
        }

        fun stopAlarm(context: Context) {
            val prefs = context.getSharedPreferences(
                FocusBlockAccessibilityService.PREFS_NAME,
                MODE_PRIVATE
            )
            prefs.edit { putBoolean(KEY_IS_ALARMING, false) }

            val intent = Intent(context, FocusTimerService::class.java).apply {
                action = ACTION_STOP_ALARM
            }
            runCatching {
                context.startService(intent)
            }.onFailure {
                context.stopService(Intent(context, FocusTimerService::class.java))
            }
        }
    }
}
