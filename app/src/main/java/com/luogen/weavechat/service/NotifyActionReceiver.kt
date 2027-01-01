package com.luogen.weavechat.service

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.luogen.weavechat.core.Core

/** 通知栏快捷回复 / 标记已读 / 挂断等动作的统一入口。 */
class NotifyActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val core = Core.get(context)
        val accountId = intent.getStringExtra("account").orEmpty()
        val peer = intent.getStringExtra("peer").orEmpty()
        if (accountId.isEmpty() || peer.isEmpty()) return
        val acc = core.accounts.get(accountId) ?: return
        val s = core.db.session(accountId, peer) ?: return
        when (intent.action) {
            ACTION_REPLY -> {
                val text = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence("reply_text")?.toString()?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    try {
                        core.sendText(acc, s, text)
                    } catch (_: Exception) {
                    }
                }
                core.db.clearUnread(accountId, peer)
                core.cancelMessageNotification(accountId, peer)
                core.refreshSessions()
                core.updateBadge()
            }
            ACTION_READ -> {
                core.db.clearUnread(accountId, peer)
                val last = core.db.lastMessage(accountId, peer)
                try { core.backend(accountId)?.markRead(s, last?.msgId) } catch (_: Exception) {}
                core.cancelMessageNotification(accountId, peer)
                core.refreshSessions()
                core.updateBadge()
            }
        }
    }

    companion object {
        const val ACTION_REPLY = "com.luogen.weavechat.NOTIFY_REPLY"
        const val ACTION_READ = "com.luogen.weavechat.NOTIFY_READ"
    }
}
