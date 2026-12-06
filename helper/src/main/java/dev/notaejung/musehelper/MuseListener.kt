package dev.notaejung.musehelper

import android.app.Notification
import android.os.Build
import android.os.Parcelable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * 알림 읽기 서비스.
 * 폰에 알림이 올라올 때마다 '답장' 버튼(글 입력 칸이 있는 버튼)이 있는지 보고,
 * Muse로 지정한 앱의 알림이면 그 답장 통로와 알림 글을 기억함.
 */
class MuseListener : NotificationListenerService() {

    // 서비스가 연결되면: 이미 알림창에 있는 알림들도 한 번 훑어봄
    override fun onListenerConnected() {
        ReplyStore.listenerConnected = true
        try {
            activeNotifications?.sortedBy { it.postTime }?.forEach { handle(it, fromScan = true) }
        } catch (_: Exception) { }
        ReplyStore.changed()
    }

    override fun onListenerDisconnected() {
        ReplyStore.listenerConnected = false
        ReplyStore.changed()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        handle(sbn, fromScan = false)
    }

    // 알림이 지워져도 통로는 버리지 않고 '지워짐' 표시만 함 (지워진 뒤에도 되는지 실험하려고)
    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        val target = ReplyStore.targetPackage(this) ?: return
        if (sbn.packageName == target) {
            ReplyStore.replyTarget?.notificationRemoved = true
            ReplyStore.changed()
        }
    }

    private fun handle(sbn: StatusBarNotification, fromScan: Boolean) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification ?: return
        val action = findReplyAction(n) ?: return

        // 답장 버튼이 있는 알림을 보낸 앱은 후보 목록에 올림
        val label = appLabel(sbn.packageName)
        ReplyStore.candidates[sbn.packageName] = label

        // 아직 Muse 앱을 안 정했고 이름에 muse가 들어가면 자동으로 지정
        var target = ReplyStore.targetPackage(this)
        if (target == null && (sbn.packageName.contains("muse", true) || label.contains("muse", true))) {
            ReplyStore.setTargetPackage(this, sbn.packageName)
            target = sbn.packageName
        }

        if (sbn.packageName == target) {
            // 가장 최근 알림의 통로를 기억 (스캔 중에는 더 새 것이 있으면 덮어쓰지 않음)
            val old = ReplyStore.replyTarget
            if (old == null || sbn.postTime >= old.receivedAt || !fromScan) {
                ReplyStore.replyTarget = ReplyStore.ReplyTarget(
                    action.actionIntent, action.remoteInputs, sbn.postTime
                )
            }
            if (!fromScan) {
                messageText(n)?.let {
                    // 새로 기록된 Muse 답이면 시계 앱으로도 보냄 (같은 알림 재표시는 제외)
                    if (ReplyStore.addLog(this, false, it)) WatchBridge.sendMuseReply(this, it)
                }
            }
        }
        ReplyStore.changed()
    }

    // 알림의 버튼 중 '글을 써서 보내는' 답장 버튼 찾기
    private fun findReplyAction(n: Notification): Notification.Action? =
        n.actions?.firstOrNull { a ->
            a.actionIntent != null && a.remoteInputs?.any { it.allowFreeFormInput } == true
        }

    // 알림에서 Muse가 보낸 글 꺼내기: 채팅형 알림이면 마지막 메시지, 아니면 본문
    private fun messageText(n: Notification): String? {
        val ex = n.extras ?: return null
        val msgs: Array<Parcelable>? = if (Build.VERSION.SDK_INT >= 33)
            ex.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java)
        else
            @Suppress("DEPRECATION") ex.getParcelableArray(Notification.EXTRA_MESSAGES)
        val last = msgs?.lastOrNull() as? android.os.Bundle
        val fromMessages = last?.getCharSequence("text")?.toString()
        val big = ex.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val body = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        return (fromMessages ?: big ?: body)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun appLabel(pkg: String): String = try {
        val pm = packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { pkg }
}
