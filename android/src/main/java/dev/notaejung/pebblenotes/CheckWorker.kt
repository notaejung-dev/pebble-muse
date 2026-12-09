package dev.notaejung.pebblenotes

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** 1시간마다(인터넷 될 때) 확인 대기 수를 보고, 늘었으면 폰 알림 */
class CheckWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val c = applicationContext
        if (!Api.isConfigured(c) || !Api.notifyOn(c)) return Result.success()
        return try {
            val pending = Api.callBlocking(c, "status").optInt("pending")
            val before = prefs(c).getInt("lastPending", 0)
            if (pending > before) notify(c, pending)
            remember(c, pending)
            Result.success()
        } catch (e: Exception) {
            Result.success()   // 연결 실패는 다음 시간에 다시
        }
    }

    companion object {
        private const val WORK = "check-pending"
        private const val CHANNEL = "pending"
        private fun prefs(c: Context) = c.getSharedPreferences("check", Context.MODE_PRIVATE)

        /** 지금 본 확인 대기 수를 기억 (앱에서 이미 본 것은 다시 알리지 않음) */
        fun remember(c: Context, pending: Int) = prefs(c).edit().putInt("lastPending", pending).apply()

        /** 알림 설정에 따라 1시간 예약을 켜거나 끔 */
        fun schedule(c: Context) {
            val wm = WorkManager.getInstance(c)
            if (!Api.notifyOn(c)) { wm.cancelUniqueWork(WORK); return }
            val req = PeriodicWorkRequestBuilder<CheckWorker>(1, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        private fun notify(c: Context, pending: Int) {
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "확인할 일정·할 일", NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(c, 0,
                Intent(c, MainActivity::class.java).putExtra("pending", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = Notification.Builder(c, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_agenda)
                .setContentTitle("Pebble 기록")
                .setContentText("캘린더에 넣을지 확인할 일정·할 일이 ${pending}개 있습니다")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            try { nm.notify(1, n) } catch (e: SecurityException) { /* 알림 허락 안 함 */ }
        }
    }
}
