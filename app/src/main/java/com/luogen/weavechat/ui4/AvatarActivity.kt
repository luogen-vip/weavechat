package com.luogen.weavechat.ui4

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.luogen.weavechat.util.ImageCache

/** 完整头像查看：从资料卡再点头像进入，可缩放；没有头像时显示首字母。 */
class AvatarActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        Theme.window(this)
        val name = intent.getStringExtra("name").orEmpty()
        val url = intent.getStringExtra("avatar").orEmpty()
        val account = intent.getStringExtra("account").orEmpty()
        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF07080A.toInt())
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(Ui.dp(this, 10f), Ui.dp(this, 18f), Ui.dp(this, 10f), Ui.dp(this, 16f))
        val top = Ui.row(this)
        top.gravity = Gravity.CENTER_VERTICAL
        val back = Ui.title(this, "←", 26f, 0xFFFFFFFF.toInt())
        back.setPadding(Ui.dp(this, 4f), 0, Ui.dp(this, 8f), 0)
        back.setOnClickListener { finish() }
        top.addView(back)
        val title = Ui.title(this, if (name.isEmpty()) "头像" else name, 17f, 0xFFF2F4F8.toInt())
        top.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(top)
        val stage = FrameLayout(this)
        val z = ZoomImageView(this)
        z.scaleType = ImageView.ScaleType.FIT_CENTER
        stage.addView(z, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val initial = TextView(this)
        initial.text = name.trim().take(1).ifEmpty { "#" }
        initial.textSize = 54f
        initial.gravity = Gravity.CENTER
        initial.setTextColor(0xFFF2F4F8.toInt())
        initial.background = Theme.round(Theme.alpha(Theme.ACCENT, 0.25f), this, 80f)
        val ilp = FrameLayout.LayoutParams(Ui.dp(this, 160f), Ui.dp(this, 160f), Gravity.CENTER)
        stage.addView(initial, ilp)
        col.addView(stage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val hint = Ui.text(this, "双指缩放、拖动查看；这张图只在本机显示。", 11f, 0xFF9AA1AE.toInt())
        hint.gravity = Gravity.CENTER
        col.addView(hint)
        root.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        if (url.isEmpty()) return
        ImageCache.get(this).load(account, url, retry = true) { bmp ->
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (bmp != null) {
                    initial.visibility = View.GONE
                    z.setImageBitmap(bmp)
                    z.scaleType = ImageView.ScaleType.FIT_CENTER
                }
            }
        }
    }
}
