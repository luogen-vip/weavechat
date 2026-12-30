package com.luogen.weavechat

import android.app.Application
import android.content.Intent
import android.os.Build
import com.luogen.weavechat.service.LinkService
import com.luogen.weavechat.ui4.Theme
import org.jivesoftware.smack.android.AndroidSmackInitializer

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Theme.load(this)
        try {
            AndroidSmackInitializer().initialize()
        } catch (_: Throwable) {
        }
        try {
            val has = com.luogen.weavechat.core.Core.get(this).accounts.accounts().any { it.autoConnect }
            if (has) {
                val i = Intent(this, LinkService::class.java)
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            }
        } catch (_: Exception) {
        }
    }
}
