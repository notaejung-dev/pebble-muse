package dev.notaejung.musehelper

import io.rebble.pebblekit2.client.BasePebbleListenerService
import io.rebble.pebblekit2.common.model.PebbleDictionary
import io.rebble.pebblekit2.common.model.PebbleDictionaryItem
import io.rebble.pebblekit2.common.model.ReceiveResult
import io.rebble.pebblekit2.common.model.WatchIdentifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * 시계 Muse 앱에서 오는 메시지를 받는 서비스.
 * Pebble 앱이 시계 앱이 열려 있는 동안 이 서비스에 연결해 둠.
 */
class MusePebbleService : BasePebbleListenerService() {

    override suspend fun onMessageReceived(
        watchappUUID: UUID,
        data: PebbleDictionary,
        watch: WatchIdentifier,
    ): ReceiveResult {
        if (watchappUUID != WatchBridge.APP_UUID) return ReceiveResult.Nack
        WatchBridge.watchAppOpen = true
        val cmd = intOf(data[1u])
        when (cmd) {
            1 -> {   // 시계에서 말한 글 → Muse에게 보내기
                val text = (data[2u] as? PebbleDictionaryItem.Text)?.value?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    val r = withContext(Dispatchers.Main) { ReplyStore.send(applicationContext, text) }
                    if (r.ok) WatchBridge.sendStatus(applicationContext, WatchBridge.ST_SENT)
                    else WatchBridge.sendStatus(applicationContext, WatchBridge.ST_ERROR, r.short)
                }
            }
            2 -> WatchBridge.sendHistory(applicationContext)   // 시계 앱을 막 열었음
        }
        return ReceiveResult.Ack
    }

    /**
     * 시계가 보낸 숫자 꺼내기. PebbleKit 2는 시계에서 온 숫자를 크기와 상관없이
     * UInt32·Int32로 바꿔 주므로(UInt 는 Number 가 아님) 종류마다 따로 꺼냄.
     */
    private fun intOf(item: PebbleDictionaryItem?): Int? = when (item) {
        is PebbleDictionaryItem.UInt32 -> item.value.toInt()
        is PebbleDictionaryItem.Int32 -> item.value
        is PebbleDictionaryItem.UInt16 -> item.value.toInt()
        is PebbleDictionaryItem.Int16 -> item.value.toInt()
        is PebbleDictionaryItem.UInt8 -> item.value.toInt()
        is PebbleDictionaryItem.Int8 -> item.value.toInt()
        else -> null
    }

    override fun onAppOpened(watchappUUID: UUID, watch: WatchIdentifier) {
        if (watchappUUID == WatchBridge.APP_UUID) WatchBridge.watchAppOpen = true
    }

    override fun onAppClosed(watchappUUID: UUID, watch: WatchIdentifier) {
        if (watchappUUID == WatchBridge.APP_UUID) WatchBridge.watchAppOpen = false
    }
}
