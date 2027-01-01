package com.luogen.weavechat.ui4

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.luogen.weavechat.R
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.core.Msg
import com.luogen.weavechat.core.Session
import com.luogen.weavechat.service.LiveLocationService
import com.luogen.weavechat.util.Fmt
import com.luogen.weavechat.util.LocationHelper
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * App 内置全球地图。瓦片来自 OpenStreetMap，引擎是打包进 assets 的 Leaflet，
 * 不需要 Google/高德密钥；搜索用 OpenStreetMap Nominatim，反向地理编码同样走它。
 * 外部地图只是可选出口，默认永远留在 App 内。
 */
class MapActivity : Activity() {

    private lateinit var core: Core
    private lateinit var account: Account
    private lateinit var session: Session

    private lateinit var web: WebView
    private lateinit var address: TextView
    private lateinit var meta: TextView
    private lateinit var here: TextView
    private lateinit var live: TextView
    private lateinit var stop: TextView
    private lateinit var strip: LinearLayout
    private lateinit var searchCard: LinearLayout
    private lateinit var searchEdit: EditText
    private lateinit var results: LinearLayout
    private lateinit var searchScroll: ScrollView
    private lateinit var loading: TextView

    private var ready = false
    private var selectedLat = Double.NaN
    private var selectedLon = Double.NaN
    private var selectedLabel = ""
    private var selectedAddress = ""
    private var messageId = ""
    private var focusLat = Double.NaN
    private var focusLon = Double.NaN
    private var pendingShareMinutes = 0
    private var pendingLocate = false
    private var searchSeq = 0
    private var lastQueryAt = 0L
    private var searchGen = 0
    private val main = Handler(Looper.getMainLooper())
    // 搜索是可取消语义（用 searchGen 丢弃旧结果），不能排成单队列让第二次搜索等第一次超时。
    private val searchPool = Executors.newFixedThreadPool(2)
    // 搜索最多等 6 秒；公共地理编码站被限流时不能一直停在“正在搜索…”。
    private val http = OkHttpClient.Builder()
        .connectTimeout(3, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
        .build()
    private val searchCache = HashMap<String, JSONArray>()
    private val searchPrefs by lazy { getSharedPreferences("map-search", MODE_PRIVATE) }
    private val commonPlaces = mapOf(
        "北京" to doubleArrayOf(39.9042, 116.4074),
        "上海" to doubleArrayOf(31.2304, 121.4737),
        "广州" to doubleArrayOf(23.1291, 113.2644),
        "深圳" to doubleArrayOf(22.5431, 114.0579),
        "杭州" to doubleArrayOf(30.2741, 120.1551),
        "成都" to doubleArrayOf(30.5728, 104.0668),
        "重庆" to doubleArrayOf(29.5630, 106.5516),
        "武汉" to doubleArrayOf(30.5928, 114.3055),
        "西安" to doubleArrayOf(34.3416, 108.9398),
        "昆明" to doubleArrayOf(25.0389, 102.7183),
        "保山" to doubleArrayOf(25.1120, 99.1610),
        "香港" to doubleArrayOf(22.3193, 114.1694),
        "台北" to doubleArrayOf(25.0330, 121.5654),
        "东京" to doubleArrayOf(35.6762, 139.6503),
        "伦敦" to doubleArrayOf(51.5072, -0.1276),
        "纽约" to doubleArrayOf(40.7128, -74.0060),
        "苏州" to doubleArrayOf(31.2989, 120.5853),
        "南京" to doubleArrayOf(32.0603, 118.7969),
        "天津" to doubleArrayOf(39.3434, 117.3616),
        "长沙" to doubleArrayOf(28.2282, 112.9388),
        "郑州" to doubleArrayOf(34.7466, 113.6254),
        "青岛" to doubleArrayOf(36.0671, 120.3826),
        "大连" to doubleArrayOf(38.9140, 121.6147),
        "厦门" to doubleArrayOf(24.4798, 118.0894),
        "福州" to doubleArrayOf(26.0745, 119.2965),
        "南宁" to doubleArrayOf(22.8170, 108.3665),
        "贵阳" to doubleArrayOf(26.6470, 106.6302),
        "兰州" to doubleArrayOf(36.0611, 103.8343),
        "乌鲁木齐" to doubleArrayOf(43.8256, 87.6168),
        "拉萨" to doubleArrayOf(29.6520, 91.1721),
        "哈尔滨" to doubleArrayOf(45.8038, 126.5350),
        "沈阳" to doubleArrayOf(41.8057, 123.4315),
        "济南" to doubleArrayOf(36.6512, 117.1201),
        "合肥" to doubleArrayOf(31.8206, 117.2272),
        "南昌" to doubleArrayOf(28.6820, 115.8579),
        "太原" to doubleArrayOf(37.8706, 112.5489),
        "石家庄" to doubleArrayOf(38.0428, 114.5149),
        "海口" to doubleArrayOf(20.0440, 110.1999),
        "三亚" to doubleArrayOf(18.2528, 109.5119),
        "大理" to doubleArrayOf(25.6065, 100.2676),
        "丽江" to doubleArrayOf(26.8721, 100.2299),
        "西双版纳" to doubleArrayOf(22.0017, 100.7979),
        "Beijing" to doubleArrayOf(39.9042, 116.4074),
        "Shanghai" to doubleArrayOf(31.2304, 121.4737),
        "Guangzhou" to doubleArrayOf(23.1291, 113.2644),
        "Shenzhen" to doubleArrayOf(22.5431, 114.0579),
        "Hong Kong" to doubleArrayOf(22.3193, 114.1694),
        "Taipei" to doubleArrayOf(25.0330, 121.5654),
        "Tokyo" to doubleArrayOf(35.6762, 139.6503),
        "London" to doubleArrayOf(51.5072, -0.1276),
        "New York" to doubleArrayOf(40.7128, -74.0060)
    )
    private val refreshTick = object : Runnable {
        override fun run() {
            refreshMarkers()
            main.postDelayed(this, 15_000)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        overridePendingTransition(0, 0)
        Theme.load(this)
        Theme.window(this)
        core = Core.get(this)
        val acc = core.accounts.get(intent.getStringExtra("account") ?: "")
        val peer = intent.getStringExtra("peer") ?: ""
        val s = if (acc != null && peer.isNotEmpty()) core.db.session(acc.id, peer) else null
        if (acc == null || s == null) {
            Ui.notice(this, "会话不存在")
            finish()
            return
        }
        account = acc
        session = s
        messageId = intent.getStringExtra("msgId") ?: ""
        focusLat = intent.getDoubleExtra("lat", Double.NaN)
        focusLon = intent.getDoubleExtra("lon", Double.NaN)
        val label = intent.getStringExtra("label") ?: ""
        if (!focusLat.isNaN() && !focusLon.isNaN()) {
            selectedLat = focusLat
            selectedLon = focusLon
            selectedLabel = label
            selectedAddress = label
        }
        setContentView(build())
        if (selectedLat.isNaN()) {
            // 从聊天里打开地图时先落到正在共享的人，而不是世界地图原点。
            val first = try {
                core.db.liveLocations(account.id, session.peerId, true)
                    .firstOrNull { it.active && it.expiresAt > System.currentTimeMillis() }
            } catch (_: Exception) { null }
            if (first != null) {
                selectedLat = first.lat
                selectedLon = first.lon
                selectedLabel = if (first.userId == account.userId) "我的位置" else first.userName
                selectedAddress = selectedLabel
            }
        }
        refreshLiveStrip()
        if (!selectedLat.isNaN()) refreshSelection()
        main.postDelayed(refreshTick, 15_000)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        try { searchPool.shutdownNow() } catch (_: Exception) {}
        try { web.destroy() } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun build(): View {
        val root = FrameLayout(this)
        root.setBackgroundColor(Theme.BG)
        val page = FrameLayout(this)
        root.addView(page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // 顶部：返回 + 标题 + 外部地图
        val bar = Ui.row(this)
        bar.setBackgroundColor(Theme.SURF)
        bar.setPadding(Ui.dp(this, 8f), 0, Ui.dp(this, 12f), 0)
        val back = Ui.text(this, "←", 24f, Theme.INK)
        back.gravity = Gravity.CENTER
        Ui.tap(back) { finish() }
        bar.addView(back, LinearLayout.LayoutParams(Ui.dp(this, 44f), Ui.dp(this, 56f)))
        val titles = Ui.col(this)
        val t = Ui.title(this, if (sName().isEmpty()) "地图" else sName(), 16f, Theme.INK)
        t.maxLines = 1
        t.ellipsize = TextUtils.TruncateAt.END
        titles.addView(t)
        val sub = Ui.mono(this, if (session.isGroup()) "群聊 · 所有共享位置" else "私聊 · 位置共享", 9f, Theme.SUB)
        titles.addView(sub)
        bar.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val ext = Ui.text(this, "外部地图", 11f, Theme.ACCENT)
        Ui.tap(ext) { openExternal() }
        ext.setPadding(Ui.dp(this, 10f), 0, 0, 0)
        bar.addView(ext)
        page.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 56f)))

        // 地图本体
        val mapWrap = FrameLayout(this)
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        lp.topMargin = Ui.dp(this, 56f)
        page.addView(mapWrap, lp)
        web = WebView(this)
        web.setBackgroundColor(Color.TRANSPARENT)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = true
        web.settings.allowContentAccess = false
        web.settings.cacheMode = WebSettings.LOAD_DEFAULT
        web.settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        web.settings.setGeolocationEnabled(false)
        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                // 主文档失败才提示；单张瓦片失败交给页面自己的 watchdog 换源。
                if (request?.isForMainFrame == true) {
                    if (::loading.isInitialized) loading.visibility = View.GONE
                    Ui.notice(this@MapActivity, "地图页面加载失败，请检查网络后再打开")
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                ready = true
                if (::loading.isInitialized) loading.visibility = View.GONE
                if (!selectedLat.isNaN()) {
                    js("focusAt($selectedLat,$selectedLon,15)")
                    js("setPick($selectedLat,$selectedLon,${JSONObject.quote(selectedLabel.ifEmpty { "位置" })},15)")
                }
                refreshMarkers()
            }
        }
        web.addJavascriptInterface(Bridge(), "Android")
        mapWrap.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        loading = Ui.text(this, "正在准备地图…", 12f, Theme.SUB)
        loading.gravity = Gravity.CENTER
        loading.setBackgroundColor(0xCCF7F4EE.toInt())
        val llp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 42f))
        llp.gravity = Gravity.CENTER
        mapWrap.addView(loading, llp)
        // 地图滑到别处后，一键回到“我当前的位置”；不用记住刚才从哪滑走。
        val recenter = Ui.text(this, "◎", 24f, Theme.ACCENT)
        recenter.contentDescription = "回到我的当前位置"
        recenter.gravity = Gravity.CENTER
        recenter.background = Theme.panel(this, Theme.SURF, Theme.ACCENT, 25f, 1.6f, 4f)
        Ui.tap(recenter) { locateMe() }
        val rlp = FrameLayout.LayoutParams(Ui.dp(this, 48f), Ui.dp(this, 48f))
        rlp.gravity = Gravity.END or Gravity.BOTTOM
        rlp.rightMargin = Ui.dp(this, 14f)
        rlp.bottomMargin = Ui.dp(this, 138f)
        mapWrap.addView(recenter, rlp)
        // 必须先有尺寸再加载页面：反过来会让 WebView 用 0×0 首帧初始化 Leaflet，
        // 地图控件出来了但瓦片一直不铺满。
        // 先探测能最快返回瓦片的 OSM 镜像，再带着 host 加载页面，避免 WebView 对着挂起的连接干等。
        Thread {
            com.luogen.weavechat.util.MapTiles.fastestHost { host ->
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    web.post {
                        try {
                            web.loadUrl("file:///android_asset/map/index.html?host=" + android.net.Uri.encode(host))
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        }.start()

        // 搜索条（浮在地图上方）
        val searchLayer = Ui.col(this)
        searchLayer.setPadding(Ui.dp(this, 12f), Ui.dp(this, 8f), Ui.dp(this, 12f), 0)
        searchCard = Ui.row(this)
        searchCard.background = Theme.panel(this, Theme.SURF, Theme.LINE, 13f, 1.4f, 3f)
        searchCard.setPadding(Ui.dp(this, 10f), 0, Ui.dp(this, 4f), 0)
        searchEdit = EditText(this)
        searchEdit.hint = "搜索地点、城市、地址"
        searchEdit.textSize = 14f
        searchEdit.setSingleLine(true)
        searchEdit.setTextColor(Theme.INK)
        searchEdit.setHintTextColor(Theme.SUB)
        searchEdit.setBackgroundColor(Color.TRANSPARENT)
        searchEdit.setPadding(Ui.dp(this, 4f), 0, 0, 0)
        searchEdit.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        searchEdit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                search(searchEdit.text.toString())
                true
            } else false
        }
        searchCard.addView(searchEdit, LinearLayout.LayoutParams(0, Ui.dp(this, 48f), 1f))
        val go = Ui.text(this, "搜索", 12f, Theme.ACCENT)
        go.typeface = Theme.BOLD
        Ui.tap(go) { search(searchEdit.text.toString()) }
        go.setPadding(Ui.dp(this, 8f), 0, Ui.dp(this, 8f), 0)
        searchCard.addView(go, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 48f)))
        searchLayer.addView(searchCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 48f)))

        searchScroll = ScrollView(this)
        searchScroll.visibility = View.GONE
        results = Ui.col(this)
        results.setPadding(0, Ui.dp(this, 4f), 0, 0)
        searchScroll.addView(results)
        val slp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 250f))
        slp.topMargin = Ui.dp(this, 4f)
        searchLayer.addView(searchScroll, slp)
        val searchLp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        searchLp.gravity = Gravity.TOP
        searchLp.topMargin = Ui.dp(this, 56f)
        page.addView(searchLayer, searchLp)

        // 底部信息与操作卡
        val panel = Ui.col(this)
        panel.background = Theme.panel(this, Theme.SURF, Theme.LINE, 16f, 1.5f, 4f)
        panel.setPadding(Ui.dp(this, 14f), Ui.dp(this, 10f), Ui.dp(this, 14f), Ui.dp(this, 12f))
        address = Ui.title(this, "点地图选一个位置，或搜索地点", 14f, Theme.INK)
        address.maxLines = 2
        address.ellipsize = TextUtils.TruncateAt.END
        panel.addView(address)
        meta = Ui.mono(this, "OpenStreetMap · 全球", 9f, Theme.SUB)
        meta.setPadding(0, Ui.dp(this, 3f), 0, Ui.dp(this, 6f))
        panel.addView(meta)

        val liveRow = Ui.row(this)
        live = Ui.title(this, "", 12f, Theme.ACCENT)
        live.maxLines = 1
        live.ellipsize = TextUtils.TruncateAt.END
        liveRow.addView(live, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        stop = Ui.text(this, "停止共享", 11f, Theme.DANGER)
        stop.setPadding(Ui.dp(this, 10f), 0, 0, 0)
        Ui.tap(stop) { stopMine() }
        liveRow.addView(stop)
        panel.addView(liveRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 30f)))

        strip = Ui.row(this)
        val hsv = HorizontalScrollView(this)
        hsv.isHorizontalScrollBarEnabled = false
        hsv.addView(strip)
        panel.addView(hsv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 34f)))

        val actions = Ui.row(this)
        here = Ui.outline(this, "分享这里", Runnable { shareHere() })
        val hereLp = LinearLayout.LayoutParams(0, Ui.dp(this, 46f), 1f)
        actions.addView(here, hereLp)
        val start = Ui.primary(this, "共享我的位置", Runnable { askMinutes() })
        val startLp = LinearLayout.LayoutParams(0, Ui.dp(this, 46f), 1.25f)
        startLp.leftMargin = Ui.dp(this, 8f)
        actions.addView(start, startLp)
        panel.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 46f)).also { it.topMargin = Ui.dp(this, 4f) })

        val plp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        plp.gravity = Gravity.BOTTOM
        plp.leftMargin = Ui.dp(this, 12f)
        plp.rightMargin = Ui.dp(this, 12f)
        plp.bottomMargin = Ui.dp(this, 12f)
        page.addView(panel, plp)

        Ui.insets(root)
        refreshSelection()
        return root
    }

    private fun sName(): String = session.name.ifEmpty { session.peerId }

    private fun js(code: String) {
        if (!ready) return
        runOnUiThread { try { web.evaluateJavascript(code, null) } catch (_: Exception) {} }
    }

    // ---------------- 地图标记 ----------------

    private fun refreshMarkers() {
        if (!ready) return
        val arr = JSONArray()
        val seen = HashSet<String>()
        val now = System.currentTimeMillis()
        try {
            for (l in core.db.liveLocations(account.id, session.peerId, true)) {
                if (!l.active || l.expiresAt <= now) continue
                val o = JSONObject()
                o.put("id", "live:" + l.liveId)
                o.put("name", if (l.userId == account.userId) "我" else l.userName.ifEmpty { "成员" })
                o.put("lat", l.lat)
                o.put("lon", l.lon)
                o.put("live", true)
                arr.put(o)
            }
            val list = core.db.messages(account.id, session.peerId, 800)
            var n = 0
            for (i in list.indices.reversed()) {
                val m = list[i]
                if (m.kind != "location") continue
                val ex = try { JSONObject(m.extra ?: "") } catch (_: Exception) { null } ?: continue
                val la = ex.optDouble("lat", Double.NaN)
                val lo = ex.optDouble("lon", Double.NaN)
                if (la.isNaN() || lo.isNaN()) continue
                if (ex.optBoolean("live", false)) continue
                val key = String.format(java.util.Locale.US, "%.5f,%.5f", la, lo)
                if (!seen.add(key)) continue
                val o = JSONObject()
                o.put("id", m.msgId.ifEmpty { m.localId })
                o.put("name", if (m.outgoing) "我分享的位置" else (m.senderName.ifEmpty { "位置" }))
                o.put("lat", la)
                o.put("lon", lo)
                o.put("live", false)
                arr.put(o)
                n++
                if (n >= 60) break
            }
        } catch (_: Exception) {
        }
        js("showMarkers(" + JSONObject.quote(arr.toString()) + ")")
        // showMarkers 会清空图层；选中的大头针要补回来，否则每 15 秒刷新一次就消失。
        if (!selectedLat.isNaN() && !selectedLon.isNaN()) {
            js("setPick($selectedLat,$selectedLon,${JSONObject.quote(selectedLabel.ifEmpty { "位置" })},map.getZoom())")
        }
        refreshLiveStrip()
    }

    private fun refreshLiveStrip() {
        val lives = try {
            core.db.liveLocations(account.id, session.peerId, true)
                .filter { it.active && it.expiresAt > System.currentTimeMillis() }
        } catch (_: Exception) { emptyList() }
        live.text = if (lives.isEmpty()) "暂无实时共享" else "实时共享中 · ${lives.size} 人"
        stop.visibility = if (lives.any { it.userId == account.userId }) View.VISIBLE else View.GONE
        strip.removeAllViews()
        for (l in lives) {
            val chip = Ui.pill(this, (if (l.userId == account.userId) "我" else l.userName.ifEmpty { "成员" }) +
                " · " + Fmt.chatTime(l.updatedAt), true, Runnable {
                js("focusAt(${l.lat},${l.lon},16)")
                selectedLat = l.lat
                selectedLon = l.lon
                selectedLabel = if (l.userId == account.userId) "我的位置" else l.userName
                selectedAddress = selectedLabel
                refreshSelection()
            })
            chip.textSize = 10.5f
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 28f))
            lp.rightMargin = Ui.dp(this, 6f)
            strip.addView(chip, lp)
        }
        if (lives.isNotEmpty()) {
            live.visibility = View.VISIBLE
        }
    }

    private fun refreshSelection() {
        if (selectedLat.isNaN() || selectedLon.isNaN()) {
            address.text = "点地图选一个位置，或搜索地点"
            meta.text = "OpenStreetMap · 全球 · 外部地图可选"
            here.visibility = View.INVISIBLE
            return
        }
        address.text = selectedAddress.ifEmpty { selectedLabel.ifEmpty { "已选位置" } }
        meta.text = String.format(java.util.Locale.US, "%.5f, %.5f · OpenStreetMap", selectedLat, selectedLon)
        here.visibility = View.VISIBLE
        here.text = if (selectedAddress.isEmpty()) "分享这个坐标" else "分享这里"
        js("setPick($selectedLat,$selectedLon,${JSONObject.quote(address.text.toString())},16)")
    }

    private fun select(lat: Double, lon: Double, label: String, addr: String) {
        selectedLat = lat
        selectedLon = lon
        selectedLabel = label
        selectedAddress = addr
        refreshSelection()
        js("focusAt($lat,$lon,16)")
    }

    // ---------------- 搜索 / 反向地理编码 ----------------

    private fun search(q: String) {
        val text = q.trim()
        if (text.length < 2) {
            Ui.notice(this, "至少输入两个字")
            return
        }
        searchGen++
        val gen = searchGen
        results.removeAllViews()
        searchScroll.visibility = View.VISIBLE
        val tip = Ui.text(this, "正在搜索…", 12f, Theme.SUB)
        tip.setPadding(Ui.dp(this, 12f), Ui.dp(this, 10f), Ui.dp(this, 12f), Ui.dp(this, 10f))
        results.addView(tip)
        searchPool.execute {
            val hit = searchCache[text] ?: cachedSearch(text)
            val arr = if (hit != null) hit else searchRemote(text).also {
                if (it.length() > 0) {
                    searchCache[text] = it
                    cacheSearch(text, it)
                }
            }
            main.post {
                if (gen != searchGen || isFinishing) return@post
                results.removeAllViews()
                if (arr.length() == 0) {
                    val t = Ui.text(this, "没有找到这个地方；可以换成城市名、地标名或当地语言再试。", 12f, Theme.SUB)
                    t.setPadding(Ui.dp(this, 12f), Ui.dp(this, 10f), Ui.dp(this, 12f), Ui.dp(this, 10f))
                    results.addView(t)
                    return@post
                }
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val la = o.optString("lat").toDoubleOrNull() ?: continue
                    val lo = o.optString("lon").toDoubleOrNull() ?: continue
                    val name = o.optString("name").ifEmpty { o.optString("display_name").substringBefore(",") }
                    val disp = o.optString("display_name")
                    val row = Ui.col(this)
                    row.setPadding(Ui.dp(this, 12f), Ui.dp(this, 8f), Ui.dp(this, 12f), Ui.dp(this, 8f))
                    val tt = Ui.title(this, name, 13.5f, Theme.INK)
                    tt.maxLines = 1
                    tt.ellipsize = TextUtils.TruncateAt.END
                    row.addView(tt)
                    val dd = Ui.mono(this, disp, 9.5f, Theme.SUB)
                    dd.maxLines = 2
                    dd.ellipsize = TextUtils.TruncateAt.END
                    row.addView(dd)
                    Ui.press(row) {
                        searchGen++
                        searchScroll.visibility = View.GONE
                        select(la, lo, name, disp)
                        searchEdit.setText(name)
                    }
                    results.addView(row)
                    results.addView(Ui.hair(this))
                }
            }
        }
    }

    private fun reverse(lat: Double, lon: Double, gen: Int) {
        searchPool.execute {
            val name = reverseRemote(lat, lon)
            main.post {
                if (gen != searchGen || isFinishing) return@post
                if (name.isNotEmpty() && !selectedLat.isNaN() &&
                    Math.abs(selectedLat - lat) < 0.0002 && Math.abs(selectedLon - lon) < 0.0002
                ) {
                    selectedAddress = name
                    refreshSelection()
                }
            }
        }
    }

    private fun httpText(url: okhttp3.HttpUrl): String {
        return try {
            val req = Request.Builder().url(url)
                .header("User-Agent", "WeaveChat/2.7 (https://github.com/luogen-vip/weavechat)")
                .build()
            http.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string().orEmpty() else "" }
        } catch (_: Exception) {
            ""
        }
    }

    private fun cachedSearch(q: String): JSONArray? {
        val raw = searchPrefs.getString("q-" + q, null) ?: return null
        return try { JSONArray(raw).takeIf { it.length() > 0 } } catch (_: Exception) { null }
    }

    private fun cacheSearch(q: String, arr: JSONArray) {
        try {
            val e = searchPrefs.edit()
            // 只保留最近 80 条，避免偏好文件无限增长。
            val keys = searchPrefs.all.keys.filter { it.startsWith("q-") && !it.endsWith("-ts") }
            if (keys.size > 80) {
                val drop = keys.sortedBy { searchPrefs.getLong(it + "-ts", 0L) }.take(keys.size - 70)
                for (k in drop) e.remove(k).remove(k + "-ts")
            }
            e.putString("q-" + q, arr.toString())
            e.putLong("q-" + q + "-ts", System.currentTimeMillis())
            e.apply()
        } catch (_: Exception) {
        }
    }

    /** Photon 和 Nominatim 同时查询，谁先返回非空结果就用谁；最坏 4.5 秒给出结论。 */
    private fun searchRemote(q: String): JSONArray {
        val key = q.trim()
        val common = commonPlaces[key] ?: commonPlaces[key.lowercase()]
        if (common != null) {
            val one = JSONObject()
            one.put("lat", common[0])
            one.put("lon", common[1])
            one.put("name", key)
            one.put("display_name", key)
            return JSONArray().put(one)
        }
        val result = java.util.concurrent.LinkedBlockingQueue<JSONArray>()
        fun worker(block: () -> JSONArray) {
            val t = Thread {
                try {
                    val a = block()
                    if (a.length() > 0) result.offer(a)
                } catch (_: Exception) {
                }
            }
            t.isDaemon = true
            t.start()
        }
        worker {
            parsePhoton(httpText(
                okhttp3.HttpUrl.Builder().scheme("https").host("photon.komoot.io")
                    .addPathSegment("api")
                    .addQueryParameter("q", q)
                    .addQueryParameter("limit", "7")
                    .build()
            ))
        }
        worker {
            try {
                JSONArray(httpText(
                    okhttp3.HttpUrl.Builder().scheme("https").host("nominatim.openstreetmap.org")
                        .addPathSegment("search")
                        .addQueryParameter("q", q)
                        .addQueryParameter("format", "jsonv2")
                        .addQueryParameter("limit", "7")
                        .addQueryParameter("addressdetails", "1")
                        .addQueryParameter("accept-language", lang())
                        .build()
                ))
            } catch (_: Exception) { JSONArray() }
        }
        return try { result.poll(4500, java.util.concurrent.TimeUnit.MILLISECONDS) ?: JSONArray() }
        catch (_: Exception) { JSONArray() }
    }

    private fun parsePhoton(raw: String): JSONArray {
        val out = JSONArray()
        try {
            val features = JSONObject(raw).optJSONArray("features") ?: return out
            for (i in 0 until features.length()) {
                val f = features.optJSONObject(i) ?: continue
                val c = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
                val props = f.optJSONObject("properties") ?: JSONObject()
                val name = props.optString("name").ifEmpty {
                    props.optString("street").ifEmpty { props.optString("city").ifEmpty { "地点" } }
                }
                val disp = listOf(
                    props.optString("name"), props.optString("street"), props.optString("city"),
                    props.optString("state"), props.optString("country")
                ).filter { it.isNotBlank() }.distinct().joinToString(", ")
                val o = JSONObject()
                o.put("lat", c.optDouble(1, 0.0))
                o.put("lon", c.optDouble(0, 0.0))
                o.put("name", name)
                o.put("display_name", if (disp.isEmpty()) name else disp)
                out.put(o)
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun reverseRemote(lat: Double, lon: Double): String {
        val photon = httpText(
            okhttp3.HttpUrl.Builder().scheme("https").host("photon.komoot.io")
                .addPathSegment("reverse")
                .addQueryParameter("lat", lat.toString())
                .addQueryParameter("lon", lon.toString())
                .build()
        )
        var fromPhoton = ""
        try {
            val f = JSONObject(photon).optJSONArray("features")?.optJSONObject(0)
            val p = f?.optJSONObject("properties")
            if (p != null) {
                fromPhoton = listOf(
                    p.optString("name"), p.optString("street"), p.optString("city"),
                    p.optString("state"), p.optString("country")
                ).filter { it.isNotBlank() }.distinct().joinToString(", ")
            }
        } catch (_: Exception) {
        }
        if (fromPhoton.isNotEmpty()) return fromPhoton
        val nom = httpText(
            okhttp3.HttpUrl.Builder().scheme("https").host("nominatim.openstreetmap.org")
                .addPathSegment("reverse")
                .addQueryParameter("lat", lat.toString())
                .addQueryParameter("lon", lon.toString())
                .addQueryParameter("format", "jsonv2")
                .addQueryParameter("zoom", "18")
                .addQueryParameter("accept-language", lang())
                .build()
        )
        return try { JSONObject(nom).optString("display_name") } catch (_: Exception) { "" }
    }

    private fun lang(): String {
        val l = java.util.Locale.getDefault().toLanguageTag()
        return "$l,zh-CN,zh,en"
    }

    // ---------------- 操作 ----------------

    private fun locateMe() {
        if (!LocationHelper.hasPermission(this)) {
            pendingLocate = true
            requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                LocationHelper.REQ
            )
            return
        }
        Ui.notice(this, "正在定位…")
        LocationHelper.requestOnce(this) { loc ->
            if (loc == null) {
                Ui.notice(this, "暂时没有拿到定位。请确认系统定位已开启，或到窗边/室外再试。")
                return@requestOnce
            }
            val lat = loc.latitude
            val lon = loc.longitude
            select(lat, lon, "我的位置", String.format(java.util.Locale.US, "%.5f, %.5f", lat, lon))
            js("focusAt($lat,$lon,16)")
            js("setPick($lat,$lon,\"我的位置\",16)")
            searchScroll.visibility = View.GONE
            meta.text = String.format(java.util.Locale.US, "%.5f, %.5f · 我的位置", lat, lon)
        }
    }

    private fun askMinutes() {
        if (!LocationHelper.hasPermission(this)) {
            pendingShareMinutes = -1
            requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                LocationHelper.REQ
            )
            return
        }
        val sheet = Sheet.of(this)
            .title("共享实时位置")
            .note("对方会在地图上看到你的移动位置。群聊里每位成员都能各自共享，其他人打开这张地图就能看到，不需要单独“加入”；一对一只有你们两人可见。共享随时可以停止，过期自动结束；只在你选择的时间段内更新。")
        for (m in intArrayOf(15, 60, 480)) {
            sheet.item(if (m == 480) "8 小时" else "$m 分钟") { startShare(m) }
        }
        sheet.cancelRow().show()
    }

    private fun startShare(minutes: Int) {
        if (!LocationHelper.hasPermission(this)) {
            Ui.notice(this, "需要定位权限才能共享位置；可以先去系统设置里允许织语定位。")
            return
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2402)
        }
        LocationHelper.requestOnce(this) { loc ->
            if (loc == null) {
                Ui.notice(this, "暂时没有拿到定位。请确认手机定位已开启，或到窗边/室外再试。")
                return@requestOnce
            }
            // 同一会话再次点“共享”时先停掉旧的，避免两个 liveId 同时更新、界面上出现两条共享。
            stopOwnLive()
            val now = System.currentTimeMillis()
            val liveId = "live-" + now + "-" + (Math.random() * 10000).toInt()
            val expiresAt = now + minutes * 60_000L
            // 地址由地图页的在线反向地理编码补齐；这里先用坐标，绝不在主线程跑 Geocoder。
            val addr = String.format(java.util.Locale.US, "%.5f, %.5f", loc.latitude, loc.longitude)
            core.sendLocation(
                account, session, loc.latitude, loc.longitude, "我的实时位置", addr,
                liveId, expiresAt, if (loc.hasAccuracy()) loc.accuracy.toDouble() else 0.0
            )
            core.pushLiveLocation(
                account, session, liveId, loc.latitude, loc.longitude,
                if (loc.hasAccuracy()) loc.accuracy.toDouble() else 0.0, true, expiresAt
            )
            LiveLocationService.start(this, account.id, session.peerId, liveId, minutes)
            select(loc.latitude, loc.longitude, "我的位置", addr)
            refreshMarkers()
            Ui.notice(this, "已开始共享，$minutes 分钟后自动停止")
        }
    }

    private fun shareHere() {
        if (selectedLat.isNaN() || selectedLon.isNaN()) {
            Ui.notice(this, "先在地图上点一个位置，或者搜索地点")
            return
        }
        val addr = selectedAddress.ifEmpty {
            String.format(java.util.Locale.US, "%.5f, %.5f", selectedLat, selectedLon)
        }
        val m = core.sendLocation(
            account, session, selectedLat, selectedLon,
            selectedLabel.ifEmpty { "位置" }, addr
        )
        Ui.notice(this, "已发送位置")
        refreshMarkers()
        // 发送后返回聊天，用户能立刻看到刚发出去的卡片；地图仍可从卡片再次打开。
        main.postDelayed({ finish() }, 650)
    }

    private fun stopOwnLive(): Int {
        val mine = try {
            core.db.liveLocations(account.id, session.peerId, true).filter {
                it.active && it.userId == account.userId
            }
        } catch (_: Exception) { emptyList() }
        for (l in mine) {
            core.stopLiveLocation(
                account, session, l.liveId, l.userId,
                if (account.displayName.isEmpty()) account.shortName() else account.displayName
            )
        }
        LiveLocationService.stop(this)
        return mine.size
    }

    private fun stopMine() {
        val n = stopOwnLive()
        refreshMarkers()
        Ui.notice(this, if (n == 0) "当前没有正在共享的位置" else "已停止共享")
    }

    private fun openExternal() {
        if (selectedLat.isNaN() || selectedLon.isNaN()) {
            Ui.notice(this, "先选一个位置")
            return
        }
        try {
            startActivity(com.luogen.weavechat.util.MapTiles.externalIntent(
                selectedLat, selectedLon, selectedLabel
            ))
        } catch (_: Exception) {
            Ui.notice(this, "手机里没有能打开坐标的地图应用")
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == LocationHelper.REQ) {
            if (LocationHelper.hasPermission(this)) {
                if (pendingLocate) {
                    pendingLocate = false
                    locateMe()
                } else if (pendingShareMinutes != 0) {
                    val m = pendingShareMinutes
                    pendingShareMinutes = 0
                    if (m > 0) startShare(m) else askMinutes()
                }
            } else {
                pendingLocate = false
                Ui.notice(this, "没有定位权限时仍可浏览地图、搜索地点和分享选点；回到当前位置需要权限。")
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (Sheet.closeTop(this)) return
        super.onBackPressed()
    }

    inner class Bridge {
        @JavascriptInterface
        fun onTileFallback() {
            runOnUiThread {
                meta.text = if (selectedLat.isNaN()) "备用瓦片 · OpenStreetMap"
                else String.format(java.util.Locale.US, "%.5f, %.5f · 备用瓦片 · OpenStreetMap", selectedLat, selectedLon)
            }
        }

        @JavascriptInterface
        fun onMapPick(lat: Double, lon: Double) {
            runOnUiThread {
                searchGen++
                selectedLat = lat
                selectedLon = lon
                selectedLabel = "地图选点"
                selectedAddress = ""
                refreshSelection()
                meta.text = String.format(java.util.Locale.US, "%.5f, %.5f · 正在查地址…", lat, lon)
                reverse(lat, lon, searchGen)
            }
        }

        @JavascriptInterface
        fun onMarkerClick(id: String, name: String, lat: Double, lon: Double) {
            runOnUiThread {
                selectedLat = lat
                selectedLon = lon
                selectedLabel = name
                selectedAddress = name
                refreshSelection()
            }
        }
    }
}
