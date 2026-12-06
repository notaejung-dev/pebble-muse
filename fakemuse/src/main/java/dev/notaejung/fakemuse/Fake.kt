package dev.notaejung.fakemuse

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log

// 공통: 답장 버튼이 달린 알림을 띄움 (진짜 채팅 앱 알림과 같은 방식)
object FakeNotify {
    const val CHANNEL = "fake"
    const val ID = 7

    fun post(ctx: Context, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Fake", NotificationManager.IMPORTANCE_DEFAULT))
        val remote = RemoteInput.Builder("reply_text").setLabel("답장").build()
        // 답장 글을 넣어야 하므로 FLAG_MUTABLE
        val pi = PendingIntent.getBroadcast(
            ctx, 1, Intent(ctx, ReplyReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        val action = Notification.Action.Builder(null, "답장", pi).addRemoteInput(remote).build()
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle("Muse")
            .setContentText(text)
            .addAction(action)
            .build()
        nm.notify(ID, n)
    }
}

// 빌드 컴퓨터가 adb로 부르는 화면: 명령을 처리하고 바로 닫힘
class FakeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        run(intent); finish()
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); run(intent); finish() }

    private fun run(i: Intent?) {
        when (i?.getStringExtra("cmd")) {
            "post" -> FakeNotify.post(this, i.getStringExtra("text") ?: "안녕하세요, Muse예요")
            "cancel" -> getSystemService(NotificationManager::class.java).cancel(FakeNotify.ID)
        }
    }
}

// 답장을 받으면 로그에 남기고, Muse처럼 다시 답 알림을 띄움
class ReplyReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence("reply_text")?.toString()
        Log.i("FAKEMUSE", "FAKEMUSE_GOT: $text")
        FakeNotify.post(ctx, "받았어요: $text")
    }
}
