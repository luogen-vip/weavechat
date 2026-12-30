package com.luogen.weavechat.ui4

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.proto.MatrixBackend

/** 网页注册 / 登录容器：服务器自己的页面在这里打开，抓到令牌就换成本机登录态。 */
class WebActivity : Activity() {

    private lateinit var web: WebView
    private lateinit var bar: EditText
    private lateinit var tip: TextView
    private lateinit var backHome: TextView
    private var server = ""
    private var home = ""
    private var handled = false
    private var auth = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        Theme.window(this)
        server = intent.getStringExtra("server") ?: ""
        val url = intent.getStringExtra("url")
        home = url ?: ""
        val register = intent.getBooleanExtra("register", true)
        // 只有从登录/注册流程打开的网页才是“服务器页面”。
        // 从聊天里点链接打开的网页，地址栏随便输入都不该出现“已离开服务器页面”。
        auth = intent.getBooleanExtra("auth", server.isNotEmpty())

        val root = Ui.col(this)
        root.setBackgroundColor(Theme.BG)

        val top = Ui.row(this)
        top.setPadding(Ui.dp(this, 6f), Ui.dp(this, 4f), Ui.dp(this, 10f), Ui.dp(this, 6f))
        root.addView(top)
        top.addView(Ui.iconButton(this, Glyph.BACK) { finish() })

        val barBox = Ui.row(this)
        barBox.background = Theme.panel(this, Theme.SURF, Theme.LINE, 12f, 1.5f, 3f)
        barBox.setPadding(Ui.dp(this, 12f), 0, Ui.dp(this, 4f), 0)
        val blp = LinearLayout.LayoutParams(0, Ui.dp(this, 40f), 1f)
        top.addView(barBox, blp)
        bar = EditText(this)
        bar.setText(url)
        bar.setTextSize(11.5f)
        bar.isSingleLine = true
        bar.setSelectAllOnFocus(true)
        bar.setTextColor(Theme.SUB)
        bar.background = null
        bar.imeOptions = EditorInfo.IME_ACTION_GO
        bar.inputType = InputType.TYPE_TEXT_VARIATION_URI
        bar.setPadding(Ui.dp(this, 4f), 0, Ui.dp(this, 6f), 0)
        bar.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_GO ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER)
            ) {
                go()
                true
            } else {
                false
            }
        }
        barBox.addView(bar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        val open = Ui.pill(this, "打开", true, Runnable { go() })
        open.setTextSize(11.5f)
        open.setPadding(Ui.dp(this, 12f), 0, Ui.dp(this, 12f), 0)
        val olp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Ui.dp(this, 30f)
        )
        olp.gravity = Gravity.CENTER_VERTICAL
        olp.leftMargin = Ui.dp(this, 4f)
        barBox.addView(open, olp)

        val tipRow = Ui.row(this)
        tipRow.gravity = Gravity.CENTER_VERTICAL
        tipRow.setPadding(Ui.dp(this, 18f), Ui.dp(this, 2f), Ui.dp(this, 12f), Ui.dp(this, 6f))
        root.addView(tipRow)
        tipRow.visibility = if (auth) View.VISIBLE else View.GONE
        tip = Ui.text(
            this,
            if (register) "这是服务器自己的注册页，注册完会自动接回客户端" else "这是服务器自己的登录页，登录后令牌会自动回传",
            10.5f, Theme.SUB
        )
        tipRow.addView(tip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        backHome = Ui.pill(this, "回服务器页", false) {
            if (home.isNotEmpty()) web.loadUrl(home)
        }
        backHome.visibility = View.GONE
        tipRow.addView(backHome)

        val box = FrameLayout(this)
        root.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        web = WebView(this)
        web.setBackgroundColor(Theme.BG)
        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = true
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        box.addView(
            web,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        pb.isIndeterminate = true
        val plp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            Ui.dp(this, 2f)
        )
        plp.gravity = Gravity.TOP
        box.addView(pb, plp)

        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(v: WebView?, u: String?, f: Bitmap?) {
                bar.setText(u)
                pb.visibility = View.VISIBLE
            }

            override fun onPageFinished(v: WebView?, u: String?) {
                pb.visibility = View.GONE
                if (!bar.hasFocus()) bar.setText(u)
                if (u != null) updateWhere(u)
            }

            override fun shouldOverrideUrlLoading(v: WebView?, u: String?): Boolean {
                if (catchToken(u)) return true
                if (u != null && u.startsWith("http")) return false
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
                } catch (_: Exception) {
                }
                return true
            }
        }
        web.loadUrl(url ?: "about:blank")
        Ui.insets(root)
        setContentView(root)
    }

    override fun onDestroy() {
        if (::web.isInitialized) {
            try {
                web.stopLoading()
                web.loadUrl("about:blank")
                web.clearHistory()
                web.removeAllViews()
                web.destroy()
            } catch (_: Exception) {
            }
        }
        super.onDestroy()
    }

    /** 地址栏回车 / 点箭头：输入什么就去哪，别让地址栏变成摆设 */
    private fun go() {
        val u = normalize(bar.text.toString())
        if (u.isEmpty() || u == "https://") return
        bar.clearFocus()
        val im = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        im?.hideSoftInputFromWindow(bar.windowToken, 0)
        web.loadUrl(u)
    }

    private fun updateWhere(u: String) {
        if (!auth) return
        try {
            val a = Uri.parse(home).host
            val b = Uri.parse(u).host
            val away = a != null && b != null && a != b
            backHome.visibility = if (away) View.VISIBLE else View.GONE
            if (away) {
                tip.text = "已离开服务器页面（" + b + "），点右边可回去"
                tip.setTextColor(Theme.DANGER)
            } else {
                tip.setTextColor(Theme.SUB)
            }
        } catch (_: Exception) {
        }
    }

    private fun normalize(u: String?): String {
        val s = (u ?: "").trim()
        if (s.isEmpty()) return ""
        if (s.startsWith("http")) return s
        val domain = s.contains(".") && !s.contains(" ")
        if (!domain) return "https://www.bing.com/search?q=" + Uri.encode(s)
        return "https://$s"
    }

    private fun catchToken(u: String?): Boolean {
        if (!auth || handled || TextUtils.isEmpty(u)) return false
        val uri = Uri.parse(u)
        // 只认当前登录服务器（或它自己的首页）发来的令牌。
        // 否则随便打开一个带 ?token= 的第三方网页都会被当成登录回调。
        val host = uri.host?.lowercase() ?: return false
        val allowed = HashSet<String>()
        fun addHost(v: String) {
            if (v.isEmpty()) return
            try {
                val h = Uri.parse(if (v.contains("://")) v else "https://" + v).host
                if (!h.isNullOrEmpty()) allowed.add(h.lowercase())
            } catch (_: Exception) {
            }
        }
        addHost(server)
        addHost(home)
        if (!allowed.contains(host)) return false
        var token = uri.getQueryParameter("loginToken")
        if (token == null) token = uri.getQueryParameter("login_token")
        if (token == null) token = uri.getQueryParameter("token")
        if (token == null && uri.fragment != null) {
            val f = uri.fragment!!
            val i = f.indexOf("loginToken=")
            if (i >= 0) {
                token = f.substring(i + "loginToken=".length)
                val amp = token?.indexOf('&') ?: -1
                if (amp > 0) token = token!!.substring(0, amp)
            }
        }
        if (TextUtils.isEmpty(token)) return false
        handled = true
        val tk = token!!
        tip.text = "拿到登录令牌，正在完成登录…"
        Thread {
            try {
                val a: Account = MatrixBackend.loginWithToken(server, tk)
                val core = Core.get(this)
                core.accounts.save(a)
                core.accounts.setCurrent(a.id)
                runOnUiThread {
                    val data = Intent()
                    data.putExtra("account_id", a.id)
                    setResult(RESULT_OK, data)
                    finish()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    handled = false
                    tip.text = "令牌登录没成功：" + e.message
                }
            }
        }.start()
        return true
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (Sheet.closeTop(this)) return
        if (::web.isInitialized && web.canGoBack()) web.goBack()
        else super.onBackPressed()
    }
}
