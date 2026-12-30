package com.luogen.weavechat.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            // 没有可自动连接的账号就不要在开机时拉起前台服务。
            if (!com.luogen.weavechat.core.Core.get(context).accounts.accounts().any { it.autoConnect }) return
            val i = Intent(context, LinkService::class.java)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
        } catch (_: Exception) {
        }
    }
}
