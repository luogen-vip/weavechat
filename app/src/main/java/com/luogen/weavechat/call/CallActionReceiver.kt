package com.luogen.weavechat.call

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.luogen.weavechat.core.Core

/** 通知栏的挂断/拒绝按钮。不打开界面也能真正结束信令，避免只是把通知划掉。 */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val call = CallCenter.current ?: return
        if (call.callId != intent.getStringExtra("callId")) return
        when (intent.action) {
            ACTION_DECLINE -> CallCenter.decline(ctx, call)
            ACTION_HANGUP -> {
                val me = Core.get(ctx).accounts.get(call.accountId)?.userId.orEmpty()
                val host = call.hostParty == me + ":" + call.callId || !call.incoming
                // 群通话里普通成员点“挂断”只能退出自己，不能把整场通话结束掉。
                if (call.group && !host) CallCenter.leaveGroup(call) else CallCenter.hangup(ctx, call)
            }
            else -> return
        }
        CallCenter.listener?.onEnded(if (intent.action == ACTION_DECLINE) "已拒绝通话" else "通话已结束")
        CallService.stop(ctx)
        try { Core.get(ctx).refreshSessions() } catch (_: Exception) {}
    }

    companion object {
        const val ACTION_DECLINE = "com.luogen.weavechat.call.DECLINE"
        const val ACTION_HANGUP = "com.luogen.weavechat.call.HANGUP"
    }
}
