package com.luogen.weavechat

import android.app.Application
import android.content.Intent
import android.os.Build
import com.luogen.weavechat.call.CallCenter
import com.luogen.weavechat.service.LinkService
import com.luogen.weavechat.ui4.Theme
import org.jivesoftware.smack.android.AndroidSmackInitializer

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Theme.load(this)
        registerActivityLifecycleCallbacks(com.luogen.weavechat.ui4.AutoBrightness)
        CallCenter.install(this)
        com.luogen.weavechat.util.Perf.watchMain()
        // XMPP 库的初始化放到后台线程：以前放在启动主线程上，冷启动要白等它跑完。
        Thread({
            try {
                AndroidSmackInitializer().initialize()
            } catch (_: Throwable) {
            } finally {
                smackReady.countDown()
            }
        }, "smack-init").apply { isDaemon = true }.start()
        try {
            // 只看磁盘上有没有账号记录，不去解密：解密要进系统密钥库，不能放在启动主线程上。
            if (coreHasAccount()) {
                val i = Intent(this, LinkService::class.java)
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            }
        } catch (_: Exception) {
        }
    }

    private fun coreHasAccount(): Boolean = try {
        val raw = getSharedPreferences("weavechat", MODE_PRIVATE).getString("accounts", "[]") ?: "[]"
        raw.length > 4
    } catch (_: Exception) {
        true
    }

    companion object {
        /** XMPP 库初始化完成（或失败）后才建立连接，最多等 3 秒。 */
        @JvmField val smackReady = java.util.concurrent.CountDownLatch(1)
    }
}
