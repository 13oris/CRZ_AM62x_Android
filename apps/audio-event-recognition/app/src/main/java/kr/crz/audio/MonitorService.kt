package kr.crz.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import android.util.Log

class MonitorService : Service() {
    private var ownsMonitor = false
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            if (ownsMonitor) Monitor.stop(Mode.MIC)
            stopSelf()
            return START_NOT_STICKY
        }
        if (ownsMonitor) return START_NOT_STICKY
        try {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            ownsMonitor = Monitor.start(this, Mode.MIC) {
                main.post {
                    if (ownsMonitor) stopSelf()
                }
            }
            if (!ownsMonitor) stopSelf()
        } catch (failure: RuntimeException) {
            Log.e(LOG_TAG, "Cannot start microphone foreground service", failure)
            Monitor.error("감지 불가 · ${failure.message}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (ownsMonitor) Monitor.stop(Mode.MIC)
        ownsMonitor = false
        super.onDestroy()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "USB 마이크 감지", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, MonitorService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("CRZ Audio Events")
            .setContentText("USB 마이크 감지 서비스 실행 중")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "정지", stop).build())
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val ACTION_STOP = "kr.crz.audio.STOP"
        private const val CHANNEL = "microphone"
        private const val NOTIFICATION_ID = 1
    }
}
