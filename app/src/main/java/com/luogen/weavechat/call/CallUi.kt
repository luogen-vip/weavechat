package com.luogen.weavechat.call

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/** 通话模块自己的轻提示，避免依赖聊天页的 Activity。 */
object CallUi {
    fun toast(ctx: Context, msg: String) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(ctx.applicationContext, msg, Toast.LENGTH_LONG).show()
        }
    }
}
