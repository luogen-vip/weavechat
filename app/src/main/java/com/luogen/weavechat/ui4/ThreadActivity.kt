package com.luogen.weavechat.ui4

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.media.MediaMetadataRetriever
import android.util.LruCache
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.content.ContentValues
import android.text.Editable
import android.text.Html
import android.text.SpannableString
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.BridgeStore
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.core.FavoriteStore
import com.luogen.weavechat.call.CallCenter
import com.luogen.weavechat.core.Msg
import com.luogen.weavechat.core.Session
import com.luogen.weavechat.core.UserInfo
import com.luogen.weavechat.proto.Addr
import com.luogen.weavechat.proto.ChatBackend
import com.luogen.weavechat.proto.MatrixBackend
import com.luogen.weavechat.proto.XmppBackend
import com.luogen.weavechat.util.BubbleImage
import com.luogen.weavechat.util.Err
import com.luogen.weavechat.util.Fmt
import com.luogen.weavechat.util.ImageCache
import com.luogen.weavechat.util.MapTiles
import com.luogen.weavechat.util.Perf
import java.io.File
import java.io.FileOutputStream
import java.util.ArrayList
import java.util.Calendar
import java.util.HashMap
import org.json.JSONArray
import org.json.JSONObject

/** 会话详情。 */
private data class PickedMedia(val uri: Uri, val kind: String, val name: String)

class ThreadActivity : Activity(), Core.Listener {

    private lateinit var core: Core
    private lateinit var account: Account
    private lateinit var session: Session
    private lateinit var backend: ChatBackend

    private lateinit var list: RecyclerView
    private lateinit var adapter: Adapter
    private lateinit var input: EditText
    private lateinit var title: TextView
    private lateinit var subtitle: TextView
    private lateinit var typing: TextView
    private lateinit var e2ee: TextView
    private lateinit var avatar: Ui.Avatar
    private lateinit var jump: View
    private var loadingMore = false
    private var lastTyping: Long = 0
    /** 本机一次渲染多少条；上滑时再逐步放大，避免一进会话就建几千行 */
    private var localLimit = 80
    private val memberAvatars = HashMap<String, String>()
    private val memberNames = HashMap<String, String>()
    private val memberList = ArrayList<UserInfo>()

    /** event id -> 已读用户；群聊里用来显示“谁读过” */
    private val readers = HashMap<String, MutableList<String>>()
    private var replyTarget: Msg? = null
    private var replyBar: LinearLayout? = null
    private var replyWho: TextView? = null
    private var replyText: TextView? = null
    private var moreTip: TextView? = null
    private var callBanner: View? = null
    private var callBannerText: TextView? = null
    /** 从通话页点返回进来的聊天页：再按返回要回首页，不能又弹回通话页。 */
    private var fromCall = false
    private var emojiPanel: View? = null
    private var emojiPanelOpen = false
    /** 表情网格分批渲染的版本号；切页签/搜索时旧批次必须作废。 */
    private var emojiRenderToken = 0
    private var emojiGrid: LinearLayout? = null
    private var emojiSearch: EditText? = null
    private var emojiTabRow: LinearLayout? = null
    private var emojiTab = EmojiCatalog.COMMON
    private var mentionSheet: Sheet? = null
    /** 本次输入里真正点了“提及”的人：发消息时写进 Matrix m.mentions / XMPP 0372 引用。 */
    private val pendingMentionIds = LinkedHashMap<String, String>()
    private var memberSheet: Sheet? = null
    private var suppressMention = false
    // 成员弹层：先开壳、再分批填行，网络慢也不会把主线程卡住。
    private var memberMentionMode = false
    private var memberRowsBox: LinearLayout? = null
    private val memberStatus = HashMap<String, Array<String>>()
    private var presenceFetchedAt = 0L
    private var presenceTick: Runnable? = null
    private var highlightKey: String? = null
    /** 气泡图片模式：只影响下一条文字消息，不替换原有文字气泡设置。 */
    private var bubbleImageMode = false
    private var pendingBubble: BubbleStyle? = null
    private var bubblePreviewRow: LinearLayout? = null
    private var bubblePreviewText: TextView? = null
    private var bubbleStyleBtn: TextView? = null
    private var bubbleModeIcon: LinearLayout? = null
    private var memberFooter: TextView? = null
    private var memberQuery: EditText? = null
    private var memberPending: MutableList<UserInfo> = ArrayList()
    private var memberBatchIndex = 0
    private var memberBatchGeneration = 0
    private var memberBatchScheduled = false
    private var memberFilterText = ""
    private var membersLoading = false
    private var membersLoadedAt = 0L
    private val membersWaiters = ArrayList<(List<UserInfo>?) -> Unit>()
    /** 私聊详情里显示对方地址，而不是 Matrix 房间 ID */
    private var peerAddress = ""
    private var refreshAtBottom = true
    /** 旋转恢复草稿时不要误发一次“正在输入”。 */
    private var restoringDraft = false
    private var pendingCameraUri: Uri? = null
    private var pendingVideoUri: Uri? = null
    private var shellView: FrameLayout? = null
    private var pendingBgAll = false
    /** 背景异步解码的代数，防止连续切换时旧图覆盖新图。 */
    private var bgLoadGen = 0
    private var bgOpenRotated = false
    private var recorder: android.media.MediaRecorder? = null
    private var audioPlayer: android.media.MediaPlayer? = null
    private var videoPlayer: ExoPlayer? = null
    private var inlinePlayer: android.media.MediaPlayer? = null
    private var inlineKey: String = ""
    private var inlineLoadingKey: String = ""
    private var inlineSeek: android.widget.SeekBar? = null
    private var inlineTime: TextView? = null
    private var inlinePlay: TextView? = null
    private var inlineTotal: Int = 0
    private val inlineTick = object : Runnable {
        override fun run() {
            val p = inlinePlayer ?: return
            try {
                if (p.isPlaying) {
                    val total = if (inlineTotal > 0) inlineTotal else p.duration.coerceAtLeast(1)
                    inlineSeek?.progress = (p.currentPosition * 1000 / total).coerceIn(0, 1000)
                    inlineTime?.text = fmtMs(p.currentPosition) + " / " + fmtMs(total)
                    inlinePlay?.text = "Ⅱ"
                    Handler(Looper.getMainLooper()).postDelayed(this, 300)
                } else {
                    inlinePlay?.text = "▶"
                }
            } catch (_: Exception) {
                inlinePlay?.text = "▶"
            }
        }
    }
    private var voicePreviewPlayer: android.media.MediaPlayer? = null
    private var voiceStartAt: Long = 0L
    private var voiceFile: File? = null
    private var voiceOverlay: LinearLayout? = null
    private var voiceTick: Runnable? = null
    /** 上滑加载更早消息前列表有多少条，用来判断是否真的加载到了。 */
    private var historyRequestCount = 0
    /** 已经确认没有更早的消息，不再因为停在顶部而反复请求。 */
    private var historyDone = false
    /** 历史加载超时后的冷却时间，防止一直滑就一直请求。 */
    private var historyCooldownUntil = 0L
    /** 每次刷新列表的代号：异步定位只认最后一次，避免旧回调把列表拉回去。 */
    private var reloadGen = 0
    private var historyStartedAt = 0L
    private var lastConnState = -1
    private val refreshHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val refreshRunnable = Runnable {
        if (!isFinishing) {
            reload(refreshAtBottom)
            if (refreshAtBottom) markRead()
        }
    }
    /** 顶栏资料单独合并刷新，不要每条新消息都同步读一次数据库。 */
    private val headerRunnable = Runnable {
        if (isFinishing || !::session.isInitialized) return@Runnable
        val fresh = core.db.session(account.id, session.peerId) ?: return@Runnable
        session.name = fresh.name
        session.avatar = fresh.avatar
        session.kind = fresh.kind
        session.extra = fresh.extra
        session.presence = fresh.presence
        session.status = fresh.status
        updateHeader()
    }

    override fun onCreate(b: Bundle?) {
        val t0 = android.os.SystemClock.uptimeMillis()
        super.onCreate(b)
        Perf.mark("会话.super", android.os.SystemClock.uptimeMillis() - t0)
        overridePendingTransition(0, 0)
        Theme.load(this)
        Theme.window(this)
        core = Core.get(this)
        val acc = core.accounts.get(intent.getStringExtra("account") ?: "")
        if (acc == null) {
            finish()
            return
        }
        account = acc
        val peer = intent.getStringExtra("peer") ?: ""
        if (TextUtils.isEmpty(peer)) {
            finish()
            return
        }
        val name = intent.getStringExtra("name")
        val kind = intent.getStringExtra("kind")
        fromCall = intent.getBooleanExtra("fromCall", false)
        val roomPeer = account.isMatrix() && Addr.isMatrixRoom(peer)
        val okPeer = if (account.isMatrix()) {
            roomPeer || Addr.validMatrixId(peer)
        } else {
            Addr.validXmppJid(peer)
        }
        if (!okPeer) {
            setContentView(badPeer(peer))
            return
        }
        val existing = core.db.session(account.id, peer)
        session = existing ?: core.ensureSession(
            account.id, peer,
            if (TextUtils.isEmpty(name)) peer else name!!,
            if (TextUtils.isEmpty(kind)) "dm" else kind!!
        ).also {
            // 新打开的私聊/房间要立刻排到聊天列表顶部；否则 last_ts=0 会被压到最后，
            // 用户会以为“私聊了但列表里没有”，只能等对方回复才浮上来。
            core.db.touchSession(account.id, peer, if (it.isGroup()) "新房间" else "新对话",
                System.currentTimeMillis(), false)
            core.refreshSessions()
        }
        // 用户重新打开这个聊天，表示不再保持“已删除”状态；之后的历史/新消息正常显示。
        core.chatPrefs.clearDeletedAt(account.id, peer)
        backend = core.ensureBackend(account)
        peerAddress = session.address()
        if (!backend.isConnected()) core.connect(account)
        setContentView(build())
        applyChatBackground()
        Perf.mark("会话.建视图", android.os.SystemClock.uptimeMillis() - t0)
        core.addListener(this)
        core.openPeer = session.peerId
        if (core.accounts.currentId() != account.id) {
            Ui.notice(this, "这是「" + account.shortName() + "」账号的消息，不是你当前使用的账号")
        }
        core.openAccount = account.id
        lastConnState = core.stateOf(account.id)
        loadMemberAvatars()
        // 打开房间时补拉一次 Matrix 房间状态：只靠 /sync 的精简 state 可能
        // 还没拿到成员/名称/join_rules，界面就会短暂把群当成私聊。
        try {
            backend.enrichSession(session, object : ChatBackend.Callback<Session> {
                override fun onOk(value: Session) {
                    runOnUiThread {
                        if (value.kind != session.kind) {
                            session.kind = value.kind
                            subtitle?.text = (if (session.isGroup()) "群聊" else "私聊") + " · " +
                                (if (account.isMatrix()) "Matrix" else "XMPP")
                        }
                        if (value.name.isNotEmpty() && value.name != session.name) session.name = value.name
                    }
                }
                override fun onErr(message: String) {}
            })
        } catch (_: Exception) {
        }
        if (b != null) {
            // 旋转后保留已经展开的历史数量，不能又缩回 80 条。
            localLimit = b.getInt("local_limit", localLimit).coerceIn(80, 5000)
        }
        reload(true)
        if (b != null) {
            val anchor = b.getString("anchor_key")
            if (!TextUtils.isEmpty(anchor)) {
                val off = b.getInt("anchor_offset", 0)
                list.postDelayed({
                    val lm = list.layoutManager as? LinearLayoutManager
                    val idx = adapter.data.indexOfFirst { keyOf(it) == anchor }
                    if (idx >= 0) lm?.scrollToPositionWithOffset(idx, off)
                }, 120)
            }
        }
        val jumpMsgId = intent.getStringExtra("msgId")
        val jumpTs = intent.getLongExtra("jumpTs", 0L)
        if (jumpTs > 0) {
            // 搜索命中必须按“时间窗口 + 精确消息 ID”一次加载，不能先滚到附近、
            // 再从当前窗口里找 ID；目标不在窗口时会被误判成“旧消息找不到”。
            list.postDelayed({ loadAround(jumpTs, jumpMsgId) }, 260)
        } else if (!TextUtils.isEmpty(jumpMsgId)) {
            list.postDelayed({ jumpToMessage(jumpMsgId) }, 700)
        }
        if (b != null) {
            restoringDraft = true
            input.setText(b.getString("draft", ""))
            input.setSelection(input.text.length)
            restoringDraft = false
            if (b.getBoolean("has_reply", false)) {
                val rm = Msg()
                rm.msgId = b.getString("reply_to", "")
                rm.senderId = b.getString("reply_sender_id", "")
                rm.senderName = b.getString("reply_sender", "")
                rm.body = b.getString("reply_body", "")
                rm.kind = b.getString("reply_kind", "text")
                rm.mediaUrl = b.getString("reply_media", "")
                startReply(rm, false)
            }
        }
        Perf.mark("会话.消息", android.os.SystemClock.uptimeMillis() - t0)
        if (backend.isConnected()) {
            backend.loadHistory(session, 40)
            markRead()
        }
        val ms = android.os.SystemClock.uptimeMillis() - t0
        Perf.mark("会话创建", ms)
        Perf.stop("进入会话")
    }

    /** 地址不合法时给一页说明，别让底层异常把人顶出去 */
    private fun badPeer(peer: String): View {
        val page = Ui.col(this)
        page.background = Theme.canvas()
        page.setPadding(Ui.dp(this, 20f), Ui.dp(this, 14f), Ui.dp(this, 20f), Ui.dp(this, 20f))
        val bar = Ui.row(this)
        page.addView(bar)
        bar.addView(Ui.iconButton(this, Glyph.BACK) { finish() })
        val t = Ui.title(this, "这个会话打不开", 22f, Theme.INK)
        t.typeface = Theme.BLACK
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        lp.leftMargin = Ui.dp(this, 10f)
        bar.addView(t, lp)
        val body = Ui.text(
            this,
            "「" + peer + "」不是一个完整的 " + (if (account.isMatrix()) "Matrix" else "XMPP") +
                " 地址，服务器无法投递消息。\n\n" +
                (if (account.isMatrix()) "Matrix 要写成 @名字:服务器。" else "XMPP 要写成 用户名@服务器，用户名只能是英文、数字和 . _ -。") +
                "\n\n这是旧版本留下的坏记录（以前把提示语或残缺 ID 当成了地址）。删掉这个会话，" +
                "再从「发现」里用正确的 ID 重新打开即可；房间 ID 以 ! 开头、用户 ID 以 @ 开头。",
            13f, Theme.SUB
        )
        body.setLineSpacing(Ui.dp(this, 5f).toFloat(), 1f)
        val blp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        blp.topMargin = Ui.dp(this, 20f)
        page.addView(body, blp)
        val del = Ui.pill(this, "删除这个坏会话", true) {
            core.db.deleteSession(account.id, peer)
            core.refreshSessions()
            finish()
        }
        val dlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Ui.dp(this, 44f)
        )
        dlp.topMargin = Ui.dp(this, 20f)
        page.addView(del, dlp)
        return page
    }

    private fun build(): View {
        val shell = FrameLayout(this)
        shell.background = Theme.canvas()
        shellView = shell

        val page = Ui.col(this)
        shell.addView(
            page,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // 顶栏
        val bar = Ui.row(this)
        bar.setPadding(Ui.dp(this, 4f), Ui.dp(this, 6f), Ui.dp(this, 8f), Ui.dp(this, 6f))
        page.addView(bar)
        bar.addView(Ui.iconButton(this, Glyph.BACK) { goBack() })
        avatar = Ui.Avatar(this)
        bar.addView(avatar, LinearLayout.LayoutParams(Ui.dp(this, 36f), Ui.dp(this, 36f)))
        Ui.tap(avatar) { showInfo() }
        val avatarLp = avatar.layoutParams as LinearLayout.LayoutParams
        avatarLp.leftMargin = Ui.dp(this, 2f)
        val who = Ui.col(this)
        val wlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        wlp.leftMargin = Ui.dp(this, 10f)
        bar.addView(who, wlp)
        title = Ui.title(this, "", 15.5f, Theme.INK)
        title.typeface = Theme.BLACK
        title.isSingleLine = true
        title.ellipsize = TextUtils.TruncateAt.END
        who.addView(title)
        subtitle = Ui.mono(this, "", 9.5f, Theme.SUB)
        subtitle.setPadding(0, Ui.dp(this, 2f), 0, 0)
        subtitle.isSingleLine = true
        who.addView(subtitle)
        if (backend.supportsCalls() && session.joined) {
            bar.addView(Ui.iconButton(this, Glyph.PHONE, Theme.SUB) {
                if (session.isGroup()) groupCallMenu(false)
                else CallCenter.startOutgoing(this, account, session, false)
            })
            bar.addView(Ui.iconButton(this, Glyph.VIDEO, Theme.SUB) {
                if (session.isGroup()) groupCallMenu(true)
                else CallCenter.startOutgoing(this, account, session, true)
            })
        }
        bar.addView(Ui.iconButton(this, Glyph.MORE, Theme.SUB) { menu() })
        page.addView(Ui.hair(this))

        // 邀请条
        if (!session.joined) {
            val invite = Ui.row(this)
            invite.background = Theme.panel(this, Theme.ACCENT_SOFT, Theme.LINE, 12f, 1.4f, 3f)
            invite.setPadding(
                Ui.dp(this, 14f), Ui.dp(this, 10f),
                Ui.dp(this, 8f), Ui.dp(this, 10f)
            )
            val rule = backend.joinRuleOf(session.peerId)
            val t = Ui.text(
                this,
                when (rule) {
                    "knock" -> "这个群需要申请，管理员批准后才能收发消息"
                    "invite" -> "这个群仅限邀请，只有成员能拉人进来"
                    "restricted" -> "这个群只允许空间成员加入；可以尝试申请，或先加入它的空间"
                    else -> "这是别人拉你进的群，加入后才能收发消息"
                },
                12f, Theme.INK
            )
            invite.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val j = Ui.pill(this, if (rule == "knock" || rule == "restricted") "申请加入" else "加入", true, null)
            j.setOnClickListener {
                // 点下去必须立刻有反馈：网络慢时按钮变“正在加入…”，不会再像没反应。
                j.text = "正在加入…"
                j.isEnabled = false
                Ui.notice(this, "正在加入这个房间…")
                backend.acceptInvite(session.peerId, object : ChatBackend.Callback<String> {
                    override fun onOk(value: String) {
                        runOnUiThread {
                            j.text = "加入"
                            j.isEnabled = true
                            if (value.startsWith("knock:")) {
                                // 申请制房间：保持禁用，避免连点重复提交。
                                j.text = "已申请"
                                j.isEnabled = false
                                Ui.notice(this@ThreadActivity, "已提交加入申请，等管理员批准")
                            } else {
                                session.joined = true
                                invite.visibility = View.GONE
                                Ui.notice(this@ThreadActivity, "已加入这个群")
                                reload(true)
                            }
                        }
                    }

                    override fun onErr(message: String) {
                        runOnUiThread {
                            j.text = "加入"
                            j.isEnabled = true
                            Ui.notice(this@ThreadActivity, "加入失败：" + Err.friendly(message))
                        }
                    }
                })
            }
            invite.addView(j)
            val ilp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            ilp.leftMargin = Ui.dp(this, 14f)
            ilp.rightMargin = Ui.dp(this, 14f)
            page.addView(invite, ilp)
        }

        // 加密房间提示：不假装能解密，也不让用户对着空白发呆
        e2ee = Ui.text(this, "🔒 已加密", 10.5f, Theme.INK)
        e2ee.background = Theme.panel(this, Theme.ACCENT_SOFT, Theme.LINE, 9f, 1.1f, 1.5f)
        e2ee.setPadding(Ui.dp(this, 9f), Ui.dp(this, 4f), Ui.dp(this, 9f), Ui.dp(this, 4f))
        e2ee.isClickable = true
        val elp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        elp.leftMargin = Ui.dp(this, 14f)
        elp.rightMargin = Ui.dp(this, 14f)
        elp.topMargin = Ui.dp(this, 6f)
        page.addView(e2ee, elp)
        e2ee.visibility = View.GONE

        if (session.kind == "group" && !session.joined) {
            page.addView(inviteBar())
        }

        // 消息区
        list = RecyclerView(this)
        val lm = LinearLayoutManager(this)
        lm.stackFromEnd = true
        list.layoutManager = lm
        list.clipToPadding = false
        list.setPadding(0, Ui.dp(this, 10f), 0, Ui.dp(this, 6f))
        list.overScrollMode = View.OVER_SCROLL_NEVER
        adapter = Adapter()
        list.adapter = adapter
        page.addView(
            list,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(r: RecyclerView, dx: Int, dy: Int) {
                jump.visibility = if (atBottom()) View.GONE else View.VISIBLE
                // 只有用户真的在往上翻、而且还没到头时才加载更早的消息。
                // 以前每次列表变化都会触发，停在顶部会反复请求，并把查询量一路加大。
                if (dy < 0 && lm.findFirstVisibleItemPosition() <= 1 &&
                    adapter.itemCount > 6 && !loadingMore && !historyDone &&
                    android.os.SystemClock.uptimeMillis() >= historyCooldownUntil
                ) {
                    loadingMore = true
                    historyRequestCount = adapter.itemCount
                    if (localLimit < 2000) localLimit = minOf(2000, localLimit + 60)
                    moreTip?.text = "正在加载更早的消息…"
                    moreTip?.visibility = View.VISIBLE
                    backend.loadMoreHistory(session, 60)
                    startHistoryWatch()
                }
            }
        })

        // 正在输入
        typing = Ui.mono(this, "", 10f, Theme.ACCENT)
        typing.setPadding(Ui.dp(this, 22f), 0, Ui.dp(this, 22f), Ui.dp(this, 2f))
        page.addView(typing)

        callBanner = buildCallBanner()
        page.addView(callBanner)
        page.addView(buildReplyBar())
        emojiPanel = buildEmojiPanel()
        emojiPanel?.visibility = View.GONE
        page.addView(emojiPanel)
        page.addView(buildComposer())

        // 上滑到顶部时的加载提示：先告诉用户“在加载”，别让人以为没有更多了
        moreTip = Ui.text(this, "正在加载更早的消息…", 11f, Theme.SUB)
        moreTip?.gravity = Gravity.CENTER
        moreTip?.setPadding(0, Ui.dp(this, 7f), 0, Ui.dp(this, 7f))
        moreTip?.background = Theme.panel(this, Theme.SURF, Theme.LINE, 12f, 1f, 2f)
        moreTip?.visibility = View.GONE
        val mtlp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        mtlp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        mtlp.topMargin = Ui.dp(this, 58f)
        shell.addView(moreTip, mtlp)

        // 回到底部
        jump = buildJump()
        val jlp = FrameLayout.LayoutParams(Ui.dp(this, 40f), Ui.dp(this, 40f))
        jlp.gravity = Gravity.BOTTOM or Gravity.END
        jlp.rightMargin = Ui.dp(this, 18f)
        jlp.bottomMargin = Ui.dp(this, 84f)
        shell.addView(jump, jlp)
        jump.visibility = View.GONE

        updateHeader()
        Ui.insets(shell)
        return shell
    }

    private fun buildReplyBar(): View {
        val bar = Ui.row(this)
        replyBar = bar
        bar.background = Theme.panel(this, Theme.ACCENT_SOFT, Theme.LINE, 12f, 1.2f, 3f)
        bar.setPadding(
            Ui.dp(this, 12f), Ui.dp(this, 7f),
            Ui.dp(this, 6f), Ui.dp(this, 7f)
        )
        val text = Ui.col(this)
        bar.addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val who = Ui.text(this, "", 11f, Theme.ACCENT)
        who.typeface = Theme.BOLD
        who.isSingleLine = true
        text.addView(who)
        replyWho = who
        val body = Ui.text(this, "", 11.5f, Theme.SUB)
        body.isSingleLine = true
        body.ellipsize = TextUtils.TruncateAt.END
        text.addView(body)
        replyText = body
        bar.addView(Ui.iconButton(this, Glyph.CLOSE, Theme.SUB) { clearReply() })
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.leftMargin = Ui.dp(this, 12f)
        lp.rightMargin = Ui.dp(this, 12f)
        lp.topMargin = Ui.dp(this, 5f)
        bar.layoutParams = lp
        bar.visibility = View.GONE
        return bar
    }

    private fun startReply(m: Msg?, focus: Boolean = true) {
        if (m == null) return
        replyTarget = m
        val rb = replyBar ?: return
        var who = if (TextUtils.isEmpty(m.senderName)) m.senderId else m.senderName
        if (m.outgoing) who = "你"
        replyWho?.text = "回复 $who"
        replyText?.text = previewOf(m)
        rb.visibility = View.VISIBLE
        refreshJumpOffset()
        if (focus) input.requestFocus()
    }

    private fun clearReply() {
        replyTarget = null
        replyBar?.visibility = View.GONE
        refreshJumpOffset()
    }

    /** 回复条出现时把“一键回到底部”抬高，避免它的叉号和回底按钮重叠。 */
    private fun refreshJumpOffset() {
        if (!::jump.isInitialized) return
        val lp = jump.layoutParams as? FrameLayout.LayoutParams ?: return
        lp.bottomMargin = Ui.dp(this, if (replyBar?.visibility == View.VISIBLE) 142f else 84f)
        jump.layoutParams = lp
    }

    private fun previewOf(m: Msg?): String {
        if (m == null) return ""
        if ("image" == m.kind) return "🖼 图片"
        if ("sticker" == m.kind) return "✨ 贴纸 " + m.body
        if ("video" == m.kind) return "🎬 视频" + (if (TextUtils.isEmpty(m.body)) "" else "：" + m.body)
        if ("audio" == m.kind) return "🎤 语音" + (if (TextUtils.isEmpty(m.body)) "" else "：" + m.body)
        if ("file" == m.kind) return "📎 " + (if (TextUtils.isEmpty(m.body)) "附件" else m.body)
        if ("location" == m.kind) return "📍 " + (if (TextUtils.isEmpty(m.body)) "位置" else m.body)
        if ("card" == m.kind) return "👤 " + (if (TextUtils.isEmpty(m.body)) "名片" else m.body)
        if ("poll" == m.kind) return "📊 " + (if (TextUtils.isEmpty(m.body)) "投票" else m.body)
        var body = m.body.replace('\n', ' ')
        if (body.length > 70) body = body.substring(0, 70) + "…"
        return body
    }

    private fun groupCallMenu(video: Boolean) {
        val s = Sheet.of(this).title(if (video) "群视频通话" else "群语音通话")
        if (account.isMatrix()) {
            s.item(Glyph.VIDEO, "Element Call / MatrixRTC（LiveKit）", Theme.ACCENT) {
                s.dismiss()
                val i = Intent(this, MatrixRtcActivity::class.java)
                i.putExtra("account", account.id)
                i.putExtra("room", session.peerId)
                i.putExtra("name", session.name)
                startActivity(i)
            }
            s.note("这条路径走 MatrixRTC 和 LiveKit，能和 Element Call、Element X 等支持 MatrixRTC 的客户端进同一个通话。服务器没开 MatrixRTC 时会明确提示。")
        }
        s.item(Glyph.USERS, "织语群通话（客户端之间直连）", Theme.INK) {
            s.dismiss()
            CallCenter.startOutgoing(this, account, session, video)
        }
        s.cancelRow().show()
    }

    private fun buildCallBanner(): View {
        val row = Ui.row(this)
        row.background = Theme.panel(this, Theme.ACCENT_SOFT, Theme.ACCENT, 12f, 1.4f, 3f)
        row.setPadding(Ui.dp(this, 12f), Ui.dp(this, 7f), Ui.dp(this, 12f), Ui.dp(this, 7f))
        row.visibility = View.GONE
        val icon = Ui.text(this, "📞", 16f, Theme.ACCENT)
        row.addView(icon)
        val t = Ui.text(this, "", 12f, Theme.INK)
        t.setPadding(Ui.dp(this, 8f), 0, 0, 0)
        row.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val open = Ui.text(this, "回到通话", 11.5f, Theme.ACCENT)
        row.addView(open)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.leftMargin = Ui.dp(this, 10f); lp.rightMargin = Ui.dp(this, 10f)
        row.layoutParams = lp
        Ui.tap(row) {
            val c = CallCenter.current ?: return@tap
            if (c.ended) return@tap
            val i = Intent(
                this,
                if (c.group) com.luogen.weavechat.call.GroupCallActivity::class.java
                else com.luogen.weavechat.call.CallActivity::class.java
            )
            i.putExtra("account", c.accountId)
            i.putExtra("room", c.roomId)
            i.putExtra("callId", c.callId)
            i.putExtra("video", c.video)
            i.putExtra("group", c.group)
            i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            startActivity(i)
        }
        callBannerText = t
        return row
    }

    private fun refreshCallBanner() {
        val banner = callBanner ?: return
        val c = CallCenter.current
        if (c == null || c.ended || c.accountId != account.id || c.roomId != session.peerId) {
            banner.visibility = View.GONE
            return
        }
        val sec = if (c.connectedAt > 0) ((System.currentTimeMillis() - c.connectedAt) / 1000).coerceAtLeast(0) else 0
        val dur = String.format("%d:%02d", sec / 60, sec % 60)
        callBannerText?.text = (if (c.video) "视频通话" else "语音通话") + "中 · " + dur + " · 点这里回到通话"
        banner.visibility = View.VISIBLE
    }

    /** 输入栏上方的表情/符号/贴纸面板；搜索、分类、静态和动态贴纸都在这里。 */
    private fun buildEmojiPanel(): View {
        val root = Ui.col(this)
        root.tag = "emojiPanel"
        root.background = Theme.panel(this, Theme.SURF, Theme.LINE, 16f, 1.5f, 3f)
        root.setPadding(Ui.dp(this, 10f), Ui.dp(this, 8f), Ui.dp(this, 10f), Ui.dp(this, 8f))
        root.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            Ui.dp(this, 306f)
        )

        val head = Ui.row(this)
        val caption = Ui.title(this, "表情 · 符号 · 贴纸", 13f, Theme.INK)
        caption.typeface = Theme.BOLD
        head.addView(caption, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val imp = Ui.text(this, "导入贴纸", 11f, Theme.ACCENT)
        imp.setPadding(Ui.dp(this, 8f), Ui.dp(this, 5f), Ui.dp(this, 8f), Ui.dp(this, 5f))
        imp.setOnClickListener {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/png", "image/jpeg", "image/webp", "image/gif", "image/*"))
            }
            startActivityForResult(i, REQ_CUSTOM_STICKER)
        }
        head.addView(imp)
        val close = Ui.text(this, "收起", 11f, Theme.SUB)
        close.setPadding(Ui.dp(this, 8f), Ui.dp(this, 5f), Ui.dp(this, 4f), Ui.dp(this, 5f))
        close.setOnClickListener { toggleEmojiPanel(false) }
        head.addView(close)
        root.addView(head)

        val search = EditText(this)
        search.hint = "搜索表情、符号、贴纸，例如：开心 / 星星 / 猫"
        search.setTextSize(12f)
        search.setTextColor(Theme.INK)
        search.setHintTextColor(Theme.alpha(Theme.SUB, 0.78f))
        search.background = Theme.panel(this, Theme.BG, Theme.LINE, 10f, 1.2f, 0f)
        search.setPadding(Ui.dp(this, 10f), 0, Ui.dp(this, 10f), 0)
        search.maxLines = 1
        search.inputType = android.text.InputType.TYPE_CLASS_TEXT
        val slp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            Ui.dp(this, 36f)
        )
        slp.topMargin = Ui.dp(this, 6f)
        root.addView(search, slp)
        emojiSearch = search

        // 16 个分类分两行排，新增的「自然 / 出行 / 天气 / 节日 / 音乐 / 运动」不用横向滑很远才能找到。
        val tabRow = LinearLayout(this)
        tabRow.orientation = LinearLayout.VERTICAL
        tabRow.setPadding(0, Ui.dp(this, 4f), 0, Ui.dp(this, 2f))
        root.addView(tabRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            Ui.dp(this, 76f)
        ))
        emojiTabRow = tabRow

        val gridScroll = ScrollView(this)
        gridScroll.isVerticalScrollBarEnabled = false
        val grid = Ui.col(this)
        gridScroll.addView(grid, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        root.addView(gridScroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        emojiGrid = grid

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (emojiSearch !== search) return
                renderEmojiGrid(grid, s?.toString().orEmpty())
            }
        })
        renderEmojiTabs(tabRow)
        renderEmojiGrid(grid, "")
        return root
    }

    private fun renderEmojiTabs(row: LinearLayout) {
        row.removeAllViews()
        row.orientation = LinearLayout.VERTICAL
        var line: LinearLayout? = null
        for ((i, label) in EmojiCatalog.tabs.withIndex()) {
            if (i % 8 == 0) {
                line = Ui.row(this)
                line.setPadding(0, 0, 0, 0)
                row.addView(line, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 35f)
                ))
            }
            val t = Ui.title(this, label, 10.5f, if (i == emojiTab) Theme.ON_ACCENT else Theme.SUB)
            t.gravity = Gravity.CENTER
            t.setPadding(Ui.dp(this, 3f), 0, Ui.dp(this, 3f), 0)
            t.background = Theme.panel(
                this,
                if (i == emojiTab) Theme.ACCENT else Theme.BG,
                Theme.LINE, 9f, 1.1f, 0f
            )
            val lp = LinearLayout.LayoutParams(0, Ui.dp(this, 31f), 1f)
            lp.rightMargin = Ui.dp(this, 4f)
            line?.addView(t, lp)
            t.setOnClickListener {
                emojiTab = i
                emojiSearch?.setText("")
                renderEmojiTabs(row)
                renderEmojiGrid(emojiGrid ?: return@setOnClickListener, "")
            }
        }
    }

    private fun renderEmojiGrid(grid: LinearLayout, query: String) {
        val token = ++emojiRenderToken
        grid.removeAllViews()
        val items: List<EmojiEntry> = when {
            query.trim().isNotEmpty() -> {
                (StickerCatalog.search(query) + EmojiCatalog.search(query) +
                    CustomStickers.entries(this).filter { it.name.contains(query.trim(), true) })
                    .distinctBy { it.asset.ifEmpty { it.glyph + it.name } }
            }
            emojiTab == EmojiCatalog.STICKER_STATIC ->
                StickerCatalog.list(false) + CustomStickers.entries(this).filter { !it.animated }
            emojiTab == EmojiCatalog.STICKER_ANIMATED ->
                StickerCatalog.list(true) + CustomStickers.entries(this).filter { it.animated }
            else -> EmojiCatalog.tab(emojiTab)
        }
        if (items.isEmpty()) {
            val empty = Ui.text(this, "没有匹配的表情，换一个关键词试试", 12f, Theme.SUB)
            empty.gravity = Gravity.CENTER
            empty.setPadding(0, Ui.dp(this, 24f), 0, Ui.dp(this, 24f))
            grid.addView(empty)
            return
        }
        val cols = if (emojiTab >= EmojiCatalog.STICKER_STATIC || items.any { it.sticker }) 4 else 8
        val rowsPerChunk = if (items.any { it.sticker }) 4 else 8

        fun addRows(from: Int, rows: Int) {
            var i = from
            val end = minOf(items.size, from + rows * cols)
            while (i < end) {
                val row = Ui.row(this)
                row.gravity = Gravity.TOP
                grid.addView(row, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ))
                var c = 0
                while (c < cols && i < end) {
                    val item = items[i++]
                    val cell = FrameLayout(this)
                    cell.background = Theme.panel(
                        this,
                        if (item.sticker) Theme.ACCENT_SOFT else Theme.BG,
                        if (item.sticker) Theme.ACCENT else Theme.LINE,
                        if (item.sticker) 14f else 10f,
                        if (item.sticker) 1.4f else 1f,
                        0f
                    )
                    if (item.asset.isNotEmpty()) {
                        cell.tag = "sticker:" + item.asset
                        cell.background = Theme.panel(this, Theme.SURF, Theme.SURF, 12f, 0f, 0f)
                        val pic = ImageView(this)
                        pic.tag = "sticker:" + item.asset
                        pic.scaleType = ImageView.ScaleType.FIT_CENTER
                        pic.setPadding(Ui.dp(this, 4f), Ui.dp(this, 4f), Ui.dp(this, 4f), Ui.dp(this, 4f))
                        // 面板只显示首帧缩略图；发送的仍是完整动态 WebP。
                        val bmp = StickerAssets.thumb(this, item.asset)
                        if (bmp != null) pic.setImageDrawable(android.graphics.drawable.BitmapDrawable(resources, bmp))
                        cell.addView(pic, FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            Ui.dp(this, 54f),
                            Gravity.CENTER
                        ))
                    } else {
                        val emoji = Ui.text(this, item.glyph, if (item.sticker) 32f else 24f, Theme.INK)
                        emoji.gravity = Gravity.CENTER
                        cell.addView(emoji, FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            if (item.sticker) Ui.dp(this, 52f) else Ui.dp(this, 44f),
                            Gravity.CENTER
                        ))
                    }
                    if (item.sticker) {
                        val name = Ui.mono(this, item.name.replace(" 动", ""), 8.5f, Theme.SUB)
                        name.gravity = Gravity.CENTER
                        name.isSingleLine = true
                        name.ellipsize = TextUtils.TruncateAt.END
                        name.setPadding(Ui.dp(this, 3f), 0, Ui.dp(this, 3f), Ui.dp(this, 3f))
                        val nlp = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            Gravity.BOTTOM
                        )
                        cell.addView(name, nlp)
                        if (item.animated) {
                            val dot = Ui.text(this, "动", 8f, Theme.ON_ACCENT)
                            dot.gravity = Gravity.CENTER
                            dot.background = Theme.round(Theme.ACCENT, this, 6f)
                            dot.setPadding(Ui.dp(this, 4f), 0, Ui.dp(this, 4f), 0)
                            val dlp = FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                Ui.dp(this, 15f),
                                Gravity.TOP or Gravity.END
                            )
                            dlp.topMargin = Ui.dp(this, 3f)
                            dlp.rightMargin = Ui.dp(this, 3f)
                            cell.addView(dot, dlp)
                        }
                    }
                    if (item.asset.startsWith("custom:")) {
                        cell.setOnLongClickListener {
                            val c = Sheet.of(this@ThreadActivity).title("删除这张自定义贴纸？")
                            c.note("只删除你导入的这张，内置贴纸不受影响。")
                            c.danger(Glyph.TRASH, "删除") {
                                c.dismiss()
                                CustomStickers.delete(this@ThreadActivity, item.asset)
                                renderEmojiGrid(grid, query)
                                Ui.notice(this@ThreadActivity, "已删除")
                            }
                            c.cancelRow().show()
                            true
                        }
                    }
                    Ui.tap(cell) {
                        if (item.asset.isNotEmpty()) {
                            val f = StickerAssets.copy(this, item.asset)
                            if (f == null) {
                                Ui.notice(this, "这张贴纸读取失败，请重试")
                            } else {
                                val mime = when {
                                    item.asset.endsWith(".webp", true) -> "image/webp"
                                    item.asset.endsWith(".gif", true) -> "image/gif"
                                    item.asset.endsWith(".jpg", true) || item.asset.endsWith(".jpeg", true) -> "image/jpeg"
                                    else -> "image/png"
                                }
                                core.sendStickerImage(
                                    account, session, Uri.fromFile(f),
                                    mime, item.asset, item.animated
                                )
                            }
                        } else if (item.sticker) {
                            core.sendSticker(account, session, item.glyph, item.animated)
                        } else {
                            core.sendText(account, session, item.glyph)
                        }
                        reload(true)
                        markRead()
                    }
                    val lp = LinearLayout.LayoutParams(0, if (item.sticker) Ui.dp(this, 72f) else Ui.dp(this, 44f), 1f)
                    lp.leftMargin = Ui.dp(this, 2f)
                    lp.rightMargin = Ui.dp(this, 2f)
                    lp.bottomMargin = Ui.dp(this, 5f)
                    row.addView(cell, lp)
                    c++
                }
                while (c < cols) {
                    val empty = View(this)
                    val lp = LinearLayout.LayoutParams(0, 1, 1f)
                    lp.leftMargin = Ui.dp(this, 2f); lp.rightMargin = Ui.dp(this, 2f)
                    row.addView(empty, lp)
                    c++
                }
            }
        }

        fun addFrom(start: Int) {
            if (token != emojiRenderToken || grid !== emojiGrid) return
            addRows(start, rowsPerChunk)
            val next = start + rowsPerChunk * cols
            if (next < items.size) {
                grid.post { addFrom(next) }
            }
        }

        // 先同步铺满首屏，保证点页签立刻有东西；剩余行在下一帧分批追加。
        addRows(0, rowsPerChunk)
        if (rowsPerChunk * cols < items.size) {
            grid.post { addFrom(rowsPerChunk * cols) }
        }
    }

    private fun toggleEmojiPanel(open: Boolean? = null) {
        val panel = emojiPanel ?: return
        val next = open ?: !emojiPanelOpen
        emojiPanelOpen = next
        emojiRenderToken++
        panel.visibility = if (next) View.VISIBLE else View.GONE
        if (next) {
            emojiSearch?.setText("")
            emojiTab = EmojiCatalog.COMMON
            emojiTabRow?.let { renderEmojiTabs(it) }
            emojiGrid?.let { renderEmojiGrid(it, "") }
            StickerAssets.warm(this, StickerCatalog.static.map { it.asset } + StickerCatalog.animated.map { it.asset })
            try {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm.hideSoftInputFromWindow(input.windowToken, 0)
            } catch (_: Exception) {
            }
            input.clearFocus()
        }
    }

    private fun buildComposer(): View {
        val outer = Ui.col(this)
        val preview = buildBubblePreviewRow()
        bubblePreviewRow = preview
        outer.addView(preview)
        val bar = Ui.row(this)
        bar.setPadding(
            Ui.dp(this, 8f), Ui.dp(this, 8f),
            Ui.dp(this, 8f), Ui.dp(this, 14f)
        )

        val field = Ui.row(this)
        field.background = Theme.panel(this, Theme.SURF, Theme.LINE, 14f, 1.5f, 3f)
        field.setPadding(Ui.dp(this, 2f), 0, Ui.dp(this, 2f), 0)
        val flp = LinearLayout.LayoutParams(0, Ui.dp(this, 46f), 1f)
        flp.rightMargin = Ui.dp(this, 6f)
        bar.addView(field, flp)

        // 四个小按钮只占点击所需宽度，给输入框留出空间；之前 42dp×4 把输入框挤得
        // “说点什么…”最后一个字都换到了第二行。30dp 宽仍按整格 46dp 高接收点击，
        // 不会点到旁边按钮。
        fun addIcon(g: Glyph, action: Runnable) {
            val b = Ui.iconButton(this, g, Theme.SUB) { action.run() }
            b.layoutParams = LinearLayout.LayoutParams(Ui.dp(this, 30f), Ui.dp(this, 46f))
            if (g == Glyph.SMILE) b.tag = "emoji"
            field.addView(b)
        }
        addIcon(Glyph.SMILE) { toggleEmojiPanel() }
        addIcon(Glyph.IMAGE) { pickImage() }
        addIcon(Glyph.PLUS) { openAttachSheet() }
        addIcon(Glyph.MIC) { startVoiceRecord() }
        val mode = Ui.iconButton(this, Glyph.CHAT, Theme.SUB) { toggleBubbleImageMode() }
        mode.layoutParams = LinearLayout.LayoutParams(Ui.dp(this, 28f), Ui.dp(this, 46f))
        mode.tag = "bubble-mode"
        bubbleModeIcon = mode
        field.addView(mode)

        input = EditText(this)
        input.hint = null
        input.setTextSize(14f)
        input.setTextColor(Theme.INK)
        input.background = null
        input.maxLines = 4
        input.gravity = Gravity.CENTER_VERTICAL
        input.setPadding(0, 0, Ui.dp(this, 6f), 0)
        input.includeFontPadding = false

        // 单独画一层单行提示，不再让 EditText 自己把 hint 折成两行。
        // 输入框再窄，提示也只在一行内省略，不会出现“说点什 / 么…”这种断行。
        val inputWrap = FrameLayout(this)
        val hint = Ui.text(this, "说点什么…", 13.5f, Theme.alpha(Theme.SUB, 0.78f))
        hint.isSingleLine = true
        hint.ellipsize = TextUtils.TruncateAt.END
        hint.gravity = Gravity.CENTER_VERTICAL
        hint.setPadding(0, 0, Ui.dp(this, 6f), 0)
        inputWrap.addView(input, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        inputWrap.addView(hint, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        input.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus && emojiPanelOpen) toggleEmojiPanel(false)
            hint.visibility = if (hasFocus || input.text.isNotEmpty()) View.GONE else View.VISIBLE
        }
        inputWrap.setOnClickListener { input.requestFocus() }
        field.addView(
            inputWrap,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        )

        val send = FrameLayout(this)
        send.background = Theme.panel(this, Theme.ACCENT, Theme.LINE, 12f, 1.5f, 3f)
        val ic = IconView(this)
        ic.glyph(Glyph.SEND).color(Theme.ON_ACCENT).stroke(2.4f)
        val ilp = FrameLayout.LayoutParams(Ui.dp(this, 18f), Ui.dp(this, 18f))
        ilp.gravity = Gravity.CENTER
        send.addView(ic, ilp)
        bar.addView(send, LinearLayout.LayoutParams(Ui.dp(this, 46f), Ui.dp(this, 46f)))
        Ui.tap(send) { send() }

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
            }

            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
            }

            override fun afterTextChanged(e: Editable?) {
                val text = e?.toString().orEmpty()
                hint.visibility = if (text.isEmpty() && !input.hasFocus()) View.VISIBLE else View.GONE
                if (bubbleImageMode) refreshBubblePreview()
                if (text.endsWith("@") && !suppressMention && session.isGroup()) {
                    showMentionPicker()
                }
                if (suppressMention && !text.endsWith("@")) suppressMention = false
                if (restoringDraft || !core.accounts.sendTyping()) return
                val now = System.currentTimeMillis()
                if (e.isNullOrEmpty()) {
                    // 清空输入框要立刻发 active，不能等对方自己超时。
                    if (lastTyping != 0L) {
                        lastTyping = 0
                        backend.sendTyping(session.peerId, false)
                    }
                    return
                }
                if (now - lastTyping > 4000) {
                    lastTyping = now
                    backend.sendTyping(session.peerId, true)
                }
            }
        })
        input.setOnEditorActionListener { _, _, _ ->
            if (core.accounts.sendOnEnter()) {
                send()
                true
            } else {
                false
            }
        }
        outer.addView(bar)
        refreshBubblePreview()
        return outer
    }

    private fun buildBubblePreviewRow(): LinearLayout {
        val row = Ui.row(this)
        row.setPadding(Ui.dp(this, 14f), Ui.dp(this, 5f), Ui.dp(this, 14f), 0)
        row.visibility = View.GONE
        // 让预览气泡靠右，和真正发出去的气泡方向一致。
        row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val tv = TextView(this)
        tv.maxWidth = (resources.displayMetrics.widthPixels * 0.62f).toInt()
        tv.includeFontPadding = false
        tv.setLineSpacing(Ui.dp(this, 2.5f).toFloat(), 1f)
        bubblePreviewText = tv
        row.addView(tv, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        val style = Ui.pill(this, "样式", false, Runnable { pickNextBubbleStyle() })
        val slp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 32f))
        slp.leftMargin = Ui.dp(this, 8f)
        row.addView(style, slp)
        bubbleStyleBtn = style
        return row
    }

    private fun previewStyle(): BubbleStyle =
        pendingBubble ?: Appearance.effectiveBubble(core.chatPrefs, account.id, session.peerId)

    private fun refreshBubblePreview() {
        val row = bubblePreviewRow ?: return
        val tv = bubblePreviewText ?: return
        val mode = bubbleImageMode
        bubbleModeIcon?.getChildAt(0)?.let {
            if (it is IconView) it.color(if (mode) Theme.ACCENT else Theme.SUB)
        }
        if (!mode) {
            row.visibility = View.GONE
            return
        }
        val text = input.text.toString()
        val style = previewStyle()
        tv.background = Ui.BubbleBg(this, true, style)
        tv.setPadding(
            Ui.dp(this, style.padH()), Ui.dp(this, style.padV()),
            Ui.dp(this, style.padH()), Ui.dp(this, style.padV())
        )
        tv.setTextColor(style.textColor(true))
        tv.setTextSize(style.textSp())
        tv.text = if (text.isEmpty()) "在下面输入文字，这里会实时预览" else text
        tv.alpha = if (text.isEmpty()) 0.62f else 1f
        bubbleStyleBtn?.text = "样式：" + BubbleImage.label(style)
        row.visibility = View.VISIBLE
    }

    private fun toggleBubbleImageMode() {
        val s = Sheet.of(this).title("发送方式")
        s.note("普通文字气泡保持原样；气泡图片会把当前气泡和文字画成一张真正的图片发出去，对方用什么客户端都能看到同样的气泡。每一句都可以单独换样式。")
        s.item(Glyph.CHAT, "普通文字气泡" + if (!bubbleImageMode) "（当前）" else "", Theme.INK) {
            bubbleImageMode = false
            refreshBubblePreview()
            Ui.notice(this, "已切回普通文字气泡")
        }
        s.item(Glyph.IMAGE, "气泡图片" + if (bubbleImageMode) "（当前）" else "", Theme.ACCENT) {
            bubbleImageMode = true
            refreshBubblePreview()
            Ui.notice(this, "气泡图片已开启；先输入文字预览，再发送")
        }
        s.item(Glyph.CHAT, "选择下一条气泡样式", Theme.INK) { pickNextBubbleStyle() }
        if (bubbleImageMode) {
            s.item(Glyph.CLOSE, "关闭气泡图片，保留样式", Theme.SUB) {
                bubbleImageMode = false
                refreshBubblePreview()
            }
        }
        s.cancelRow().show()
    }

    private fun pickNextBubbleStyle() {
        val s = Sheet.of(this).title("下一条用哪种气泡")
        s.note("只作用于下一条消息，不会改这个聊天的默认气泡；发完自动回到当前聊天的样式。")
        s.item(Glyph.CHAT, "跟随当前聊天 · " + Appearance.effectiveBubble(core.chatPrefs, account.id, session.peerId).label, Theme.INK) {
            pendingBubble = null
            refreshBubblePreview()
        }
        for (b in BubbleStyle.values()) {
            s.item(Glyph.CHAT, b.label + " · " + b.tagline, Theme.INK) {
                pendingBubble = b
                if (!bubbleImageMode) bubbleImageMode = true
                refreshBubblePreview()
                Ui.notice(this, "下一条用「" + b.label + "」气泡图片")
            }
        }
        s.cancelRow().show()
    }

    private fun sendBubbleImage(text: String) {
        val style = previewStyle()
        val maxW = (resources.displayMetrics.widthPixels - Ui.dp(this, 96f)).coerceAtLeast(Ui.dp(this, 180f))
        val bmp = BubbleImage.render(this, text, style, true, maxW)
        if (bmp == null) {
            Ui.notice(this, "这条文字没法画成气泡图片")
            return
        }
        val f = BubbleImage.savePng(this, bmp, style.key)
        bmp.recycle()
        if (f == null) {
            Ui.notice(this, "气泡图片写入失败，请再试一次")
            return
        }
        core.sendBubbleImage(account, session, Uri.fromFile(f), style.key, text)
        input.setText("")
        pendingBubble = null
        refreshBubblePreview()
        reload(true)
    }

    private fun showMentionPicker() {
        if (!session.isGroup()) return
        // 输入 @ 时立刻弹层：有缓存先显示缓存，没有缓存就显示“正在获取”，
        // 绝不等到服务器回来才弹，更不在主线程一次性建几百行。
        openMemberSheet(true)
    }

    private fun mentionUser(u: UserInfo?) {
        if (u == null || TextUtils.isEmpty(u.id)) return
        if (account.userId == u.id) {
            Ui.notice(this, "不能提及自己")
            return
        }
        val shown = if (TextUtils.isEmpty(u.name)) u.id else u.name
        insertMention(shown, u.id)
        Ui.notice(this, "已提及 " + shown + "；长按头像可看资料")
    }

    private fun insertMention(name: String, id: String? = null) {
        val text = input.text.toString()
        val cursor = input.selectionStart.coerceIn(0, text.length)
        val at = text.lastIndexOf('@', (cursor - 1).coerceAtLeast(0))
        val shown = if (name.isBlank()) (id ?: "") else name
        if (shown.isBlank()) return
        if (!id.isNullOrEmpty()) pendingMentionIds[shown] = id
        if (at < 0) {
            input.setText(text + "@" + shown + " ")
            input.setSelection(input.text.length)
            return
        }
        val insert = "@" + shown + " "
        val end = if (cursor > at) cursor else at + 1
        val next = text.substring(0, at) + insert + text.substring(end.coerceAtMost(text.length))
        suppressMention = true
        input.setText(next)
        input.setSelection((at + insert.length).coerceAtMost(next.length))
    }

    private fun buildJump(): View {
        val f = FrameLayout(this)
        f.background = Theme.panel(this, Theme.SURF, Theme.LINE, 16f, 1.5f, 3f)
        val ic = IconView(this)
        ic.glyph(Glyph.CHEVRON).color(Theme.ACCENT).stroke(2.2f)
        ic.rotation = 90f
        val lp = FrameLayout.LayoutParams(Ui.dp(this, 18f), Ui.dp(this, 18f))
        lp.gravity = Gravity.CENTER
        f.addView(ic, lp)
        Ui.tap(f) {
            if (adapter.itemCount > 0) list.smoothScrollToPosition(adapter.itemCount - 1)
        }
        return f
    }

    /** 头像：先用首字母顶着，拿到真图再换掉（mxc://、vcard:、http 都走 ImageCache） */
    private fun avatarInto(view: Ui.Avatar?, name: String?, url: String?) {
        if (view == null) return
        val key = (url ?: "") + "|" + (name ?: "")
        // 自己的消息头像用 view.tag="selfAvatar" 做点击入口，不能被 URL tag 覆盖。
        view.setTag(AVATAR_URL_TAG, key)
        view.set(if (name == null) "" else name)
        if (TextUtils.isEmpty(url)) {
            view.bitmap(null)
            return
        }
        val hit = ImageCache.get(this).peek(url)
        if (hit != null) {
            view.bitmap(hit)
            return
        }
        view.bitmap(null)
        fun attempt(n: Int) {
            ImageCache.get(this).load(account.id, url, null, n > 0) { bmp ->
                // 列表/弹层复用时，慢头像回来不能贴到已经换成别人的行上。
                if (bmp != null && !isFinishing && key == view.getTag(AVATAR_URL_TAG)) {
                    view.bitmap(bmp)
                } else if (bmp == null && !isFinishing && n < 2 && key == view.getTag(AVATAR_URL_TAG)) {
                    // 网络抖动/服务器限流时只失败一次，不能永久停在 #；最多自动补两次。
                    view.postDelayed({
                        if (!isFinishing && key == view.getTag(AVATAR_URL_TAG)) attempt(n + 1)
                    }, 1800L * (n + 1))
                }
            }
        }
        attempt(0)
    }

    private fun loadMemberAvatars() {
        if (!::session.isInitialized) return
        // 预加载只走同一个缓存/去重入口，进聊天页和点开成员不会各发一遍请求。
        refreshMembers(false)
    }

    /**
     * 聊天页顶部的在线状态不能只在打开时查一次。定时轻量刷新，对方上线/离线/改自定义状态后
     * 不用退出聊天页就能看到变化；Matrix 会走 /presence，XMPP 直接读 roster 缓存的 presence。
     */
    private fun privateRoomStyle(): Boolean {
        if (!::session.isInitialized) return false
        if (!session.isGroup() || !account.isMatrix()) return false
        if (session.peer2Id.isEmpty()) return false
        return core.chatPrefs.roomStyle(account.id, session.peerId) != "group"
    }

    private fun fetchPresence(force: Boolean) {
        if (!::session.isInitialized) return
        val priv = privateRoomStyle()
        if (session.isGroup() && !priv) return
        if (core.stateOf(account.id) != Core.ST_ONLINE) return
        val now = System.currentTimeMillis()
        if (!force && now - presenceFetchedAt < 12_000L) return
        presenceFetchedAt = now
        // Matrix 私聊的 peerId 是房间 ID，真正要查状态的是 address()（对方的 @user:server）；
        // XMPP 私聊两者相同。双人房按私聊样式显示时，查的是记录下来的另一方。
        val who = if (priv) session.peer2Id else session.address()
        backend.fetchPresence(who, session.peerId, object : ChatBackend.Callback<Array<String>> {
            override fun onOk(value: Array<String>) {
                runOnUiThread {
                    if (!::session.isInitialized) return@runOnUiThread
                    val p = value.getOrNull(0) ?: return@runOnUiThread
                    val st = value.getOrNull(1).orEmpty()
                    if (session.presence != p || session.status != st) {
                        session.presence = p
                        session.status = st
                        core.db.setPresenceStatus(account.id, session.peerId, p, st)
                    }
                    updateHeader()
                }
            }
            override fun onErr(message: String) {}
        })
    }

    private fun updateHeader() {
        val priv = privateRoomStyle()
        val realName = if (TextUtils.isEmpty(session.name)) session.peerId else session.name
        val roomRemark = core.chatPrefs.remark(account.id, session.peerId)
        val peerRemark = if (priv && session.peer2Id.isNotEmpty())
            core.chatPrefs.remark(account.id, session.peer2Id) else ""
        val shownName = if (priv) session.peer2Name.ifEmpty { session.peer2Id } else realName
        title.text = when {
            priv && peerRemark.isNotEmpty() -> peerRemark
            !priv && roomRemark.isNotEmpty() -> roomRemark
            else -> shownName
        }
        if (::e2ee.isInitialized) {
            val enc = session.extra.contains("e2ee")
            e2ee.visibility = if (enc) View.VISIBLE else View.GONE
            if (enc && backend is MatrixBackend) {
                val mb = backend as MatrixBackend
                var err = mb.cryptoError()
                val warn = mb.cryptoWarning()
                if (TextUtils.isEmpty(err)) err = warn
                val bad = !TextUtils.isEmpty(err)
                if (bad) {
                    e2ee.text = "🔒 加密异常 · 点按查看"
                    e2ee.setOnClickListener {
                        val sh = Sheet.of(this).title("加密状态")
                        sh.note(err + "\n\n到「我 → 加密诊断」可以看完整原因。")
                        sh.item(Glyph.CLOSE, "知道了", Theme.ACCENT) { sh.dismiss() }
                        sh.cancelRow().show()
                    }
                } else {
                    e2ee.text = "🔒 已加密"
                    e2ee.setOnClickListener(null)
                }
            }
            if (::input.isInitialized) {
                input.isEnabled = true
                // 占位文字只由 inputWrap 里那层单行 hint 画；EditText 自己再带一个
                // hint 会出现两个“说点什么…”，光标进去后原生 hint 还会折行。
                input.hint = null
            }
        }
        if (priv) {
            avatarInto(avatar, shownName, session.peer2Avatar)
        } else {
            avatarInto(avatar, session.name, session.avatar)
        }
        avatar.group(if (priv) false else session.isGroup()).state(session.presence)
        avatar.setOnClickListener {
            if (session.isGroup()) showInfo() else showInfo()
        }
        avatar.setOnLongClickListener {
            if (session.isGroup()) {
                showMembers()
                true
            } else false
        }
        fetchPresence(false)
        if (core.stateOf(account.id) != Core.ST_ONLINE) {
            subtitle.text = "离线 · 消息会在连上之后发出"
        } else if (priv) {
            val p = PresenceText.full(session.presence, session.status)
            subtitle.text = (if (p.isNotEmpty()) p else "状态未知") + " · 双人房（私聊样式）"
        } else if (session.isGroup()) {
            subtitle.text = "群聊 · " + session.peerId
        } else {
            val p = PresenceText.full(session.presence, session.status)
            subtitle.text = if (p.isNotEmpty()) p else if (core.chatPrefs.remark(account.id, session.peerId).isNotEmpty())
                realName + " · " + peerAddress else peerAddress
        }
        // 从其他账号的通知点进来时，页面必须明确标出“这不是当前账号”，否则返回后
        // 看到的是原账号列表，用户会以为消息发错人了。
        if (core.accounts.currentId() != account.id) {
            subtitle.text = subtitle.text.toString() + " · 账号 " + account.shortName()
        }
    }

    private fun atBottom(): Boolean {
        val lm = list.layoutManager as? LinearLayoutManager ?: return true
        return lm.findLastVisibleItemPosition() >= adapter.itemCount - 1
    }

    /** 加载提示至少在“真的拿到消息”或 25 秒无结果时才消失，不能先消失再让用户干等。 */
    private val historyWatch = object : Runnable {
        override fun run() {
            if (!loadingMore || isFinishing) return
            if (adapter.itemCount > historyRequestCount) {
                finishHistoryLoad()
                reload(false)
                return
            }
            val waited = android.os.SystemClock.uptimeMillis() - historyStartedAt
            if (waited >= 25_000L) {
                finishHistoryLoad()
                // 网络一时失败不能永久判定“没有更早消息”；留一个冷却时间让用户再滑可重试。
                historyDone = false
                historyCooldownUntil = android.os.SystemClock.uptimeMillis() + 8000L
                moreTip?.text = "加载超时，滑到顶再试"
                moreTip?.visibility = View.VISIBLE
                list.postDelayed({ moreTip?.visibility = View.GONE }, 1500)
                return
            }
            if (waited > 8000L) moreTip?.text = "还在加载更早的消息…"
            list.postDelayed(this, 400L)
        }
    }

    private fun startHistoryWatch() {
        list.removeCallbacks(historyWatch)
        historyStartedAt = android.os.SystemClock.uptimeMillis()
        list.postDelayed(historyWatch, 300L)
    }

    private fun finishHistoryLoad() {
        loadingMore = false
        list.removeCallbacks(historyWatch)
        moreTip?.visibility = View.GONE
    }

    private fun reload(toBottom: Boolean) {
        val t0 = android.os.SystemClock.uptimeMillis()
        val lm = list.layoutManager as? LinearLayoutManager
        val first = lm?.findFirstVisibleItemPosition() ?: -1
        var offset = 0
        if (first >= 0) {
            val fv = lm?.findViewByPosition(first)
            if (fv != null) offset = fv.top - list.paddingTop
        }
        // 用消息自己的稳定 ID 做锚点。之前用“第几个 item”，
        // 上面补进更早的消息后索引整体后移，列表就会跳一条甚至跳很远。
        val anchorKey = if (first >= 0) adapter.data.getOrNull(first)?.let { keyOf(it) } else null
        readers.clear()
        readers.putAll(core.db.readersForPeer(account.id, session.peerId))
        val all = core.db.messages(account.id, session.peerId, localLimit)
        // 只是底部来了新消息时增量追加，别把整表 notifyDataSetChanged 重画一遍。
        val old = adapter.data
        if (toBottom && old.isNotEmpty() && all.size > old.size &&
            (0 until old.size).all {
                keyOf(old[it]) == keyOf(all[it]) &&
                    old[it].body == all[it].body &&
                    old[it].state == all[it].state
            }
        ) {
            adapter.append(all.subList(old.size, all.size))
        } else {
            adapter.set(all)
        }
        reloadGen++
        val gen = reloadGen
        val anchorIdx = if (anchorKey == null) -1 else all.indexOfFirst { keyOf(it) == anchorKey }
        fun pin() {
            if (toBottom) {
                if (all.isNotEmpty()) list.scrollToPosition(all.size - 1)
            } else if (anchorIdx >= 0) {
                lm?.scrollToPositionWithOffset(anchorIdx, offset)
            }
        }
        pin()
        if (!toBottom) {
            // stackFromEnd 的列表在 notifyDataSetChanged 后可能先按“底部”排一次版，
            // 立刻调 scrollToPositionWithOffset 有时会被这次排版覆盖，表现为加载后直接跳到最顶。
            // 等这一帧排完再按同一条消息钉一次；只认最后一次 reload，旧回调不能把列表拉回去。
            list.post { if (gen == reloadGen && !isFinishing) pin() }
        }
        // 只有“原来第一条消息上面真的多了消息”才算加载成功；底部来新消息不能让加载提示消失。
        if (loadingMore && all.size > historyRequestCount && (anchorKey == null || anchorIdx > 0)) {
            finishHistoryLoad()
        }
        Perf.mark("消息刷新", android.os.SystemClock.uptimeMillis() - t0)
    }

    /** 从搜索结果跳进会话：只取目标附近一页，不把几千条历史全部铺开。 */
    private fun loadAround(ts: Long, focusId: String? = null) {
        val around = core.db.messagesAround(account.id, session.peerId, ts, 120)
        if (around.isEmpty()) return
        adapter.set(around)
        val byId = if (focusId.isNullOrEmpty()) -1 else around.indexOfFirst {
            it.msgId == focusId || it.localId == focusId
        }
        val idx = if (byId >= 0) byId else around.indexOfFirst { it.ts >= ts }
        val target = if (idx >= 0) idx else around.size - 1
        if (!focusId.isNullOrEmpty() && byId >= 0) {
            highlightKey = focusId
            adapter.notifyDataSetChanged()
            list.postDelayed({
                if (highlightKey == focusId) {
                    highlightKey = null
                    adapter.notifyDataSetChanged()
                }
            }, 2600L)
        }
        list.post {
            (list.layoutManager as? LinearLayoutManager)
                ?.scrollToPositionWithOffset(target, Ui.dp(this, 90f))
        }
    }

    private fun keyOf(m: Msg): String {
        if (m.id != 0L) return "id:" + m.id
        if (m.msgId.isNotEmpty()) return "m:" + m.msgId
        return "l:" + m.localId + ":" + m.ts
    }

    private fun send() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        backend.sendTyping(session.peerId, false)
        lastTyping = 0
        if (bubbleImageMode) {
            if (replyTarget != null) {
                Ui.notice(this, "气泡图片暂不支持回复引用，这条先按普通文字发出")
            } else {
                sendBubbleImage(t)
                markRead()
                return
            }
        }
        input.setText("")
        val target = replyTarget
        val mentions = pendingMentionIds.values.toList()
        pendingMentionIds.clear()
        if (target != null) {
            core.sendReply(account, session, t, target)
            clearReply()
        } else {
            core.sendText(account, session, t, mentions)
        }
        reload(true)
        markRead()
    }

    private fun markRead() {
        // 关掉“发送已读回执”只代表不告诉对方，不代表本机未读数可以不清。
        // 以前这里直接 return，导致关闭回执后桌面角标永远不消失。
        val receipts = core.accounts.sendReadReceipts()
        val all = adapter.data
        var lastIncoming: Msg? = null
        for (i in all.size - 1 downTo 0) {
            val m = all[i]
            if (!m.outgoing) {
                lastIncoming = m
                break
            }
        }
        // 记住“这次读到哪里”，以后一键定位未读时从这里往后找，不会把已读又算成未读。
        if (lastIncoming != null) {
            core.chatPrefs.setReadAnchor(account.id, session.peerId, keyOf(lastIncoming))
        }
        if (receipts && lastIncoming != null) {
            backend.markRead(session, if (TextUtils.isEmpty(lastIncoming.msgId)) null else lastIncoming.msgId)
        }
        core.db.clearUnread(account.id, session.peerId)
        core.db.clearNewDm(account.id, session.peerId)
        core.updateBadge()
    }

    private fun openLocation() {
        val i = Intent(this, MapActivity::class.java)
        i.putExtra("account", account.id)
        i.putExtra("peer", session.peerId)
        i.putExtra("name", session.name)
        i.putExtra("kind", session.kind)
        startActivity(i)
    }

    private fun openAttachSheet() {
        val s = Sheet.of(this).title("添加内容")
        s.note("所有按钮都是协议真实能力，不做只能看不能用的假入口。")
        s.item(Glyph.IMAGE, "从相册选图片", Theme.INK) { pickImage() }
        s.item(Glyph.IMAGE, "从相册选视频", Theme.INK) { pickVideo() }
        s.item(Glyph.IMAGE, "拍照", Theme.INK) { takePhoto() }
        s.item(Glyph.IMAGE, "录视频", Theme.INK) { recordVideo() }
        s.item(Glyph.PLUS, "发送文件", Theme.INK) { pickFile() }
        s.item(Glyph.MAP, "位置 / 实时共享", Theme.ACCENT) { openLocation() }
        if (backend.supportsPolls()) {
            s.item(Glyph.HASH, "发起投票", Theme.INK) { openPollComposer() }
        }
        if (session.isGroup()) {
            s.item(Glyph.USERS, "提及成员", Theme.INK) { pickMention() }
            if (account.isMatrix()) {
                s.item(Glyph.AT, "提醒所有人（@room）", Theme.ACCENT) {
                    val at = input.selectionStart.coerceAtLeast(0)
                    input.text.insert(at, "@room ")
                }
            }
        }
        s.cancelRow().show()
    }

    private fun pickMention() {
        if (!session.isGroup()) return
        openMemberSheet(true)
    }

    private fun pickVideo() {
        pickMedia("video")
    }

    private fun pickMedia(tab: String) {
        val i = Intent(this, MediaPickerActivity::class.java)
        i.putExtra("tab", tab)
        startActivityForResult(i, REQ_MEDIA)
    }

    private fun newCameraFile(prefix: String, ext: String): File {
        val dir = File(cacheDir, "out")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, prefix + "_" + System.currentTimeMillis() + "." + ext)
    }

    private fun takePhoto() {
        val f = newCameraFile("camera", "jpg")
        pendingCameraUri = Uri.fromFile(f)
        val out = FileProvider.getUriForFile(this, packageName + ".files", f)
        val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        i.putExtra(MediaStore.EXTRA_OUTPUT, out)
        i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivityForResult(i, REQ_CAMERA)
        } catch (_: Exception) {
            pendingCameraUri = null
            Ui.notice(this, "这台手机没有可用的相机应用")
        }
    }

    private fun recordVideo() {
        val f = newCameraFile("video", "mp4")
        pendingVideoUri = Uri.fromFile(f)
        val out = FileProvider.getUriForFile(this, packageName + ".files", f)
        val i = Intent(MediaStore.ACTION_VIDEO_CAPTURE)
        i.putExtra(MediaStore.EXTRA_OUTPUT, out)
        i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivityForResult(i, REQ_VIDEO_CAPTURE)
        } catch (_: Exception) {
            pendingVideoUri = null
            Ui.notice(this, "这台手机没有可用的录像应用")
        }
    }

    private fun captionThenSendMany(uris: List<Uri>, kind: String) {
        val items = uris.map { u ->
            PickedMedia(u, kind, displayName(u, if (kind == "image") "image.jpg" else "video.mp4"))
        }
        confirmMedia(items)
    }

    /** 发送前必须看到全部选中的图片/视频；可以逐个移除，避免手滑直接发出去。 */
    private fun confirmMedia(input: List<PickedMedia>) {
        if (input.isEmpty()) return
        val items = ArrayList(input)
        val s = Sheet.of(this).title(
            if (items.size == 1) (if (items[0].kind == "video") "发送视频" else "发送图片")
            else "发送 " + items.size + " 个媒体"
        )
        s.note("下面就是这次要发送的全部内容。点右上角 × 可以移除某一个；确认后再点发送。")
        val strip = Ui.row(this)
        val scroll = HorizontalScrollView(this)
        scroll.isHorizontalScrollBarEnabled = false
        scroll.addView(strip)
        s.custom(scroll)
        lateinit var rebuild: Runnable
        rebuild = Runnable {
            strip.removeAllViews()
            for ((idx, it) in items.withIndex()) {
                val cell = FrameLayout(this)
                val iv = ImageView(this)
                iv.scaleType = ImageView.ScaleType.CENTER_CROP
                iv.setBackgroundColor(Theme.alpha(Theme.INK, 0.06f))
                cell.addView(iv, FrameLayout.LayoutParams(Ui.dp(this, 76f), Ui.dp(this, 76f)))
                if (it.kind == "video") {
                    // 视频不能靠图片解码，直接抽第一帧，确认页里要看到真实画面。
                    val uri = it.uri
                    Thread {
                        var bmp: Bitmap? = null
                        try {
                            val r = MediaMetadataRetriever()
                            r.setDataSource(this, uri)
                            bmp = r.getFrameAtTime(0)
                            r.release()
                        } catch (_: Throwable) {
                        }
                        runOnUiThread { if (bmp != null) iv.setImageBitmap(bmp) }
                    }.start()
                } else {
                    ImageCache.get(this).load(account.id, it.uri.toString(), retry = true) { bmp ->
                        runOnUiThread { if (bmp != null) iv.setImageBitmap(bmp) }
                    }
                }
                val tag = TextView(this)
                tag.text = if (it.kind == "video") "▶" else ""
                tag.setTextColor(0xFFFFFFFF.toInt())
                tag.textSize = 8f
                tag.setBackgroundColor(0x99000000.toInt())
                if (tag.text.isNotEmpty()) {
                    val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START)
                    lp.setMargins(Ui.dp(this, 4f), 0, 0, Ui.dp(this, 4f))
                    cell.addView(tag, lp)
                }
                val x = TextView(this)
                x.text = "×"
                x.gravity = Gravity.CENTER
                x.setTextColor(0xFFFFFFFF.toInt())
                x.background = Theme.round(0xCC000000.toInt(), this, 10f)
                val xp = FrameLayout.LayoutParams(Ui.dp(this, 20f), Ui.dp(this, 20f), Gravity.TOP or Gravity.END)
                xp.setMargins(0, Ui.dp(this, 2f), Ui.dp(this, 2f), 0)
                x.setOnClickListener {
                    if (idx in items.indices) {
                        items.removeAt(idx)
                        if (items.isEmpty()) {
                            s.dismiss()
                            Ui.notice(this, "已经全部移除，没有发送")
                        } else {
                            rebuild.run()
                        }
                    }
                }
                cell.addView(x, xp)
                val lp = LinearLayout.LayoutParams(Ui.dp(this, 76f), Ui.dp(this, 76f))
                lp.rightMargin = Ui.dp(this, 8f)
                strip.addView(cell, lp)
            }
        }
        rebuild.run()

        val f = Ui.field(this, "标题 / 说明（可不填）", "例如：今天的照片")
        s.custom(f.box)
        val original = booleanArrayOf(false)
        if (items.any { it.kind == "image" }) {
            val og = Ui.SwitchRow(this, "原图", "不勾选会把图片压到 1600px 并去掉拍摄信息；视频不压缩", false, original)
            og.onChange { original[0] = it }
            s.custom(og)
        } else {
            s.note("视频按原文件发送，不做二次压缩。")
        }
        val send = Ui.primary(this, "发送 " + items.size + " 个", Runnable {
            if (items.isEmpty()) {
                Ui.notice(this, "没有可发送的内容")
                return@Runnable
            }
            val caption = f.value()
            val out = ArrayList(items)
            s.dismiss()
            sendChosenMany(out, caption, original[0])
        })
        s.custom(send)
        s.cancelRow().show()
    }

    private fun sendChosenMany(items: List<PickedMedia>, caption: String, original: Boolean) {
        Thread {
            val ready = ArrayList<Pair<PickedMedia, File>>()
            var failed = 0
            for (item in items) {
                try {
                    var f = copyToCache(item.uri, item.name + "_" + System.currentTimeMillis())
                    if (item.kind == "image" && !original) {
                        val small = compressImageForSend(f)
                        if (small != null && small.exists()) {
                            if (small.absolutePath != f.absolutePath) f.delete()
                            f = small
                        }
                    }
                    ready.add(item to f)
                } catch (_: Exception) {
                    failed++
                }
            }
            runOnUiThread {
                for ((item, f) in ready) {
                    when (item.kind) {
                        "video" -> core.sendVideo(account, session, Uri.fromFile(f), item.name, caption)
                        "audio" -> core.sendAudio(account, session, Uri.fromFile(f), item.name)
                        "file" -> core.sendFile(account, session, Uri.fromFile(f), item.name, caption)
                        else -> core.sendImage(account, session, Uri.fromFile(f), mimeOf(item.name, item.kind), caption)
                    }
                }
                if (failed > 0) Ui.notice(this, failed.toString() + " 个媒体读不出来，其余已发送")
                reload(true)
            }
        }.start()
    }

    private fun mimeOf(name: String, kind: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: if (kind == "video") "video/mp4" else "image/*"
    }

    private fun captionThenSend(uri: Uri, kind: String) {
        val name = displayName(uri, if (kind == "image") "image.jpg" else if (kind == "video") "video.mp4" else "file")
        confirmMedia(listOf(PickedMedia(uri, kind, name)))
    }

    /** 文件走 SAF 选完后先确认，绝不选完就直接发到聊天里。 */
    private fun confirmFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val files = ArrayList(uris)
        val s = Sheet.of(this).title("发送 " + files.size + " 个文件")
        s.note("这些是这次选中的全部文件。确认文件名和大小后再发送；点 × 可以移除。")
        val rows = Ui.col(this)
        s.custom(rows)
        lateinit var rebuild: Runnable
        rebuild = Runnable {
            rows.removeAllViews()
            for ((idx, u) in files.withIndex()) {
                val row = Ui.row(this)
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(0, Ui.dp(this, 6f), 0, Ui.dp(this, 6f))
                val icon = Ui.text(this, "文件", 10f, Theme.ACCENT)
                icon.setPadding(Ui.dp(this, 8f), Ui.dp(this, 3f), Ui.dp(this, 8f), Ui.dp(this, 3f))
                icon.background = Theme.panel(this, Theme.ACCENT_SOFT, Theme.ACCENT, 6f, 1f, 0f)
                row.addView(icon)
                val box = Ui.col(this)
                box.setPadding(Ui.dp(this, 10f), 0, 0, 0)
                box.addView(Ui.text(this, displayName(u, "文件"), 12.5f, Theme.INK))
                box.addView(Ui.mono(this, fileSize(u), 9.5f, Theme.SUB))
                row.addView(box, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val x = Ui.text(this, "×", 18f, Theme.SUB)
                x.setPadding(Ui.dp(this, 8f), 0, Ui.dp(this, 4f), 0)
                x.setOnClickListener {
                    if (idx in files.indices) {
                        files.removeAt(idx)
                        if (files.isEmpty()) { s.dismiss(); Ui.notice(this, "已经全部移除，没有发送") }
                        else rebuild.run()
                    }
                }
                row.addView(x)
                rows.addView(row)
            }
        }
        rebuild.run()
        val f = Ui.field(this, "文件备注（可不填）", "会作为每个文件的说明一起发出")
        s.custom(f.box)
        val send = Ui.primary(this, "确认发送 " + files.size + " 个", Runnable {
            if (files.isEmpty()) return@Runnable
            val caption = f.value()
            val out = ArrayList(files)
            s.dismiss()
            sendFiles(out, caption)
        })
        s.custom(send)
        s.cancelRow().show()
    }

    private fun sendFiles(uris: List<Uri>, caption: String) {
        Thread {
            val ready = ArrayList<Pair<String, File>>()
            var failed = 0
            for (u in uris) {
                try {
                    val name = displayName(u, "file_" + System.currentTimeMillis())
                    ready.add(name to copyToCache(u, name))
                } catch (_: Exception) {
                    failed++
                }
            }
            runOnUiThread {
                for ((name, f) in ready) core.sendFile(account, session, Uri.fromFile(f), name, caption)
                if (failed > 0) Ui.notice(this, failed.toString() + " 个文件读不出来，其余已发送")
                reload(true)
            }
        }.start()
    }

    private fun fileSize(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) {
                    val n = c.getLong(0)
                    return when {
                        n >= 1024L * 1024 -> String.format(java.util.Locale.US, "%.1f MB", n / 1024.0 / 1024)
                        n >= 1024 -> String.format(java.util.Locale.US, "%.0f KB", n / 1024.0)
                        else -> n.toString() + " B"
                    }
                }
            }
        } catch (_: Exception) {
        }
        return "大小未知"
    }

    private fun sendChosen(uri: Uri, kind: String, caption: String, original: Boolean = false) {
        Thread {
            try {
                val name = displayName(uri, if (kind == "image") "image.jpg" else if (kind == "video") "video.mp4" else "file")
                var f = copyToCache(uri, name)
                if (kind == "image" && !original) {
                    val small = compressImageForSend(f)
                    if (small != null && small.exists()) {
                        if (small.absolutePath != f.absolutePath) f.delete()
                        f = small
                    }
                }
                val out = f
                runOnUiThread {
                    when (kind) {
                        "image" -> core.sendImage(account, session, Uri.fromFile(out), "image/*", caption)
                        "video" -> core.sendVideo(account, session, Uri.fromFile(out), name, caption)
                        "audio" -> core.sendAudio(account, session, Uri.fromFile(out), name)
                        else -> core.sendFile(account, session, Uri.fromFile(out), name, caption)
                    }
                    reload(true)
                }
            } catch (e: Exception) {
                runOnUiThread { Ui.notice(this, "这个文件读不出来：" + Err.friendly(e.message ?: "")) }
            }
        }.start()
    }

    /** 不勾原图时压到长边 1600px、JPEG 88；重新编码会去掉 EXIF 定位等拍摄信息。 */
    private fun compressImageForSend(src: File): File? {
        try {
            val bounds = android.graphics.BitmapFactory.Options()
            bounds.inJustDecodeBounds = true
            android.graphics.BitmapFactory.decodeFile(src.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            var w = bounds.outWidth
            var h = bounds.outHeight
            while (maxOf(w, h) / sample > 3200) sample *= 2
            val opts = android.graphics.BitmapFactory.Options()
            opts.inSampleSize = sample
            var bmp = android.graphics.BitmapFactory.decodeFile(src.absolutePath, opts) ?: return null
            val longSide = maxOf(bmp.width, bmp.height)
            if (longSide > 1600) {
                val scale = 1600f / longSide
                val scaled = android.graphics.Bitmap.createScaledBitmap(
                    bmp,
                    (bmp.width * scale).toInt().coerceAtLeast(1),
                    (bmp.height * scale).toInt().coerceAtLeast(1),
                    true
                )
                if (scaled !== bmp) bmp.recycle()
                bmp = scaled
            }
            // 读取方向并转正，否则竖拍照片发出去会躺倒。
            try {
                val exif = android.media.ExifInterface(src.absolutePath)
                val ori = exif.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)
                val deg = when (ori) {
                    android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
                if (deg != 0f) {
                    val m = android.graphics.Matrix()
                    m.postRotate(deg)
                    val rotated = android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                    if (rotated !== bmp) bmp.recycle()
                    bmp = rotated
                }
            } catch (_: Exception) {
            }
            val out = File(cacheDir, "send_" + System.currentTimeMillis() + ".jpg")
            java.io.FileOutputStream(out).use { fos ->
                bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, fos)
            }
            bmp.recycle()
            return out
        } catch (_: Throwable) {
            return null
        }
    }

    private fun openPollComposer() {
        val s = Sheet.of(this).title("发起投票")
        val q = Ui.field(this, "问题", "例如：周末去哪里")
        s.custom(q.box)
        val optionsCol = Ui.col(this)
        val fields = ArrayList<Ui.Field>()
        val rows = ArrayList<LinearLayout>()
        fun removeOption(f: Ui.Field) {
            if (fields.size <= 1) {
                Ui.notice(this, "至少留一个选项")
                return
            }
            val i = fields.indexOf(f)
            if (i < 0) return
            fields.removeAt(i)
            optionsCol.removeView(rows.removeAt(i))
        }
        fun addOption(text: String = "") {
            val f = Ui.field(this, "选项 " + (fields.size + 1), "填写一个选项")
            if (text.isNotEmpty()) f.setText(text)
            val row = Ui.row(this)
            row.addView(f.box, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val del = Ui.text(this, "×", 20f, Theme.SUB)
            del.gravity = Gravity.CENTER
            del.setOnClickListener { removeOption(f) }
            row.addView(del, LinearLayout.LayoutParams(Ui.dp(this, 38f), Ui.dp(this, 46f)))
            fields.add(f)
            rows.add(row)
            optionsCol.addView(row)
        }
        addOption()
        addOption()
        s.custom(optionsCol)
        // 这里不能用 Sheet.item：item 的通用行为是先 dismiss 再执行 action，
        // 所以“再加一个选项”一点就把整个编辑页关了。自定义按钮不触发 dismiss。
        val add = Ui.outline(this, "＋ 再加一个选项") { addOption() }
        s.custom(add)
        val delLast = Ui.outline(this, "删掉最后一个选项") {
            if (fields.isNotEmpty()) removeOption(fields[fields.size - 1])
        }
        s.custom(delLast)
        val max = Ui.field(this, "每人最多可选几项", "默认 1")
        max.edit.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        max.setText("1")
        s.custom(max.box)
        val disclosed = Ui.SwitchRow(this, "结果公开", "关闭则投票结束后才显示结果", true, null)
        s.custom(disclosed)
        val btn = Ui.primary(this, "发布投票", Runnable {
            val question = q.value()
            if (question.isEmpty()) {
                Ui.notice(this, "先写投票问题")
                return@Runnable
            }
            val opts = ArrayList<String>()
            for (f in fields) {
                val t = f.value()
                if (t.isNotEmpty()) opts.add(t)
            }
            if (opts.size < 2) {
                Ui.notice(this, "至少填两个选项")
                return@Runnable
            }
            val n = max.value().toIntOrNull() ?: 1
            s.dismiss()
            // 先插一条本地投票卡片，网络慢或服务器回显慢时也不会点完“发布”什么都没有。
            val local = Msg()
            local.accountId = account.id
            local.peerId = session.peerId
            local.body = question
            local.kind = "poll"
            local.ts = System.currentTimeMillis()
            local.outgoing = true
            local.state = "sending"
            local.senderId = account.userId
            local.senderName = if (account.displayName.isEmpty()) account.shortName() else account.displayName
            local.localId = "P" + local.ts + "_" + (Math.random() * 10000).toInt()
            val ex = JSONObject()
            ex.put("question", question)
            ex.put("disclosed", disclosed.value())
            ex.put("max", n.coerceIn(1, opts.size))
            ex.put("closed", false)
            ex.put("votes", JSONObject())
            val oa = JSONArray()
            for ((i, t) in opts.withIndex()) {
                val o = JSONObject()
                o.put("id", "opt" + (i + 1))
                o.put("text", t)
                oa.put(o)
            }
            ex.put("options", oa)
            local.extra = ex.toString()
            core.db.insert(local)
            core.db.touchSession(account.id, session.peerId, "[投票] " + question, local.ts, false)
            reload(false)
            backend.sendPoll(session, question, opts, n.coerceIn(1, opts.size), disclosed.value(), object : ChatBackend.Callback<String> {
                override fun onOk(value: String) {
                    core.db.updateState(account.id, local.localId, value, "ok")
                    runOnUiThread { Ui.notice(this@ThreadActivity, "投票已发出"); reload(false) }
                }
                override fun onErr(message: String) {
                    core.db.markFailed(account.id, local.localId)
                    runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)); reload(false) }
                }
            })
        })
        s.footer(btn, "取消").show()
    }

    private fun startVoiceRecord() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        beginRecording()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC && grantResults.isNotEmpty() &&
            grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
        ) beginRecording()
        else if (requestCode == REQ_MIC) Ui.notice(this, "没有麦克风权限，不能发语音")
    }

    private fun beginRecording() {
        if (recorder != null) return
        val dir = File(cacheDir, "out")
        if (!dir.exists()) dir.mkdirs()
        val f = File(dir, "voice_" + System.currentTimeMillis() + ".m4a")
        try {
            val r = if (android.os.Build.VERSION.SDK_INT >= 31) android.media.MediaRecorder(this) else android.media.MediaRecorder()
            r.setAudioSource(android.media.MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(64000)
            r.setAudioSamplingRate(44100)
            r.setOutputFile(f.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            voiceFile = f
            showVoiceBar()
        } catch (e: Exception) {
            try { recorder?.release() } catch (_: Exception) {}
            recorder = null
            voiceFile = null
            Ui.notice(this, "录音启动失败：" + Err.friendly(e.message ?: ""))
        }
    }

    private fun showVoiceBar() {
        removeVoiceOverlay()
        val root = findViewById<ViewGroup>(android.R.id.content)
        val bar = Ui.row(this)
        bar.background = Theme.panel(this, Theme.SURF, Theme.DANGER, 14f, 1.6f, 4f)
        bar.setPadding(Ui.dp(this, 13f), Ui.dp(this, 10f), Ui.dp(this, 10f), Ui.dp(this, 10f))
        val dot = View(this)
        dot.background = Theme.round(Theme.DANGER, this, 5f)
        bar.addView(dot, LinearLayout.LayoutParams(Ui.dp(this, 10f), Ui.dp(this, 10f)))
        val time = Ui.mono(this, "正在录音 0:00", 12f, Theme.DANGER)
        time.setPadding(Ui.dp(this, 9f), 0, 0, 0)
        bar.addView(time, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val again = Ui.pill(this, "重录", false, Runnable { cancelVoiceAndRecordAgain() })
        bar.addView(again)
        val cancel = Ui.pill(this, "取消", false, Runnable { cancelVoice() })
        bar.addView(cancel)
        val ok = Ui.pill(this, "完成", true, Runnable { stopToPreview() })
        val okLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 32f))
        okLp.leftMargin = Ui.dp(this, 6f)
        bar.addView(ok, okLp)
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        )
        lp.leftMargin = Ui.dp(this, 12f)
        lp.rightMargin = Ui.dp(this, 12f)
        lp.bottomMargin = Ui.dp(this, 82f)
        bar.tag = "voiceOverlay"
        root.addView(bar, lp)
        voiceOverlay = bar
        voiceStartAt = System.currentTimeMillis()
        val h = Handler(Looper.getMainLooper())
        val tick = object : Runnable {
            override fun run() {
                if (recorder == null) return
                val sec = ((System.currentTimeMillis() - voiceStartAt) / 1000).toInt()
                time.text = "正在录音 " + String.format("%d:%02d", sec / 60, sec % 60)
                h.postDelayed(this, 500)
            }
        }
        voiceTick = tick
        h.post(tick)
    }

    /** 停止录音后不直接发，先进入试听；不满意可以重录，满意再发。 */
    private fun stopToPreview() {
        val r = recorder ?: return
        recorder = null
        try { r.stop() } catch (_: Exception) {}
        try { r.release() } catch (_: Exception) {}
        voiceTick = null
        val f = voiceFile
        if (f == null || !f.exists() || f.length() <= 0) {
            cancelVoice()
            Ui.notice(this, "这段录音没有声音，重录一次吧")
            return
        }
        showVoicePreview(f)
    }

    private fun showVoicePreview(f: File) {
        removeVoiceOverlay()
        val root = findViewById<ViewGroup>(android.R.id.content)
        val card = Ui.col(this)
        card.background = Theme.panel(this, Theme.SURF, Theme.ACCENT, 14f, 1.6f, 4f)
        card.setPadding(
            Ui.dp(this, 12f), Ui.dp(this, 10f),
            Ui.dp(this, 12f), Ui.dp(this, 10f)
        )

        val top = Ui.row(this)
        top.gravity = Gravity.CENTER_VERTICAL
        card.addView(top)
        val play = Ui.pill(this, "▶ 试听", false, null)
        top.addView(play, LinearLayout.LayoutParams(Ui.dp(this, 78f), Ui.dp(this, 32f)))
        val time = Ui.mono(this, "0:00", 10.5f, Theme.SUB)
        time.setPadding(Ui.dp(this, 10f), 0, 0, 0)
        top.addView(time, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val seek = SeekBar(this)
        seek.max = 1000
        seek.progress = 0
        val slp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 28f))
        slp.topMargin = Ui.dp(this, 2f)
        card.addView(seek, slp)

        val actions = Ui.row(this)
        actions.gravity = Gravity.CENTER_VERTICAL
        val alp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 34f))
        alp.topMargin = Ui.dp(this, 2f)
        card.addView(actions, alp)
        val again = Ui.pill(this, "重录", false, Runnable {
            releaseVoicePreview()
            f.delete()
            voiceFile = null
            removeVoiceOverlay()
            input.postDelayed({ startVoiceRecord() }, 250)
        })
        actions.addView(again, LinearLayout.LayoutParams(0, Ui.dp(this, 32f), 1f))
        val cancel = Ui.pill(this, "取消", false, Runnable {
            releaseVoicePreview()
            f.delete()
            voiceFile = null
            removeVoiceOverlay()
        })
        val clp = LinearLayout.LayoutParams(0, Ui.dp(this, 32f), 1f)
        clp.leftMargin = Ui.dp(this, 8f)
        actions.addView(cancel, clp)
        val send = Ui.pill(this, "发送", true, Runnable {
            releaseVoicePreview()
            voiceFile = null
            removeVoiceOverlay()
            sendVoiceFile(f)
        })
        val sendLp = LinearLayout.LayoutParams(0, Ui.dp(this, 32f), 1f)
        sendLp.leftMargin = Ui.dp(this, 8f)
        actions.addView(send, sendLp)

        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        )
        lp.leftMargin = Ui.dp(this, 12f)
        lp.rightMargin = Ui.dp(this, 12f)
        lp.bottomMargin = Ui.dp(this, 82f)
        card.tag = "voiceOverlay"
        root.addView(card, lp)
        voiceOverlay = card

        val p = android.media.MediaPlayer()
        voicePreviewPlayer = p
        var duration = 0
        var prepared = false
        try {
            p.setDataSource(f.absolutePath)
            p.prepare()
            duration = p.duration.coerceAtLeast(0)
            prepared = true
            seek.isEnabled = true
        } catch (_: Exception) {
            seek.isEnabled = false
            Ui.notice(this, "这段录音试听不了，可以直接发送或重录")
        }
        time.text = "0:00 / " + fmtMs(duration)
        var dragging = false
        play.setOnClickListener {
            if (!prepared) {
                Ui.notice(this, "这段录音试听不了，可以直接发送或重录")
                return@setOnClickListener
            }
            try {
                if (p.isPlaying) {
                    p.pause()
                    play.text = "▶ 继续"
                } else {
                    if (p.currentPosition >= duration - 80) p.seekTo(0)
                    p.start()
                    play.text = "Ⅱ 暂停"
                }
            } catch (_: Exception) {
            }
        }
        seek.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && prepared && duration > 0) {
                    val ms = duration * progress / 1000
                    try { p.seekTo(ms) } catch (_: Exception) {}
                    time.text = fmtMs(ms) + " / " + fmtMs(duration)
                }
            }

            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) { dragging = true }

            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) { dragging = false }
        })
        p.setOnCompletionListener {
            play.text = "▶ 重听"
            if (!dragging) seek.progress = 0
            time.text = "0:00 / " + fmtMs(duration)
        }
        val h = Handler(Looper.getMainLooper())
        val tick = object : Runnable {
            override fun run() {
                try {
                    if (p.isPlaying && !dragging && duration > 0) {
                        val pos = p.currentPosition.coerceAtLeast(0)
                        seek.progress = (pos * 1000 / duration).coerceIn(0, 1000)
                        time.text = fmtMs(pos) + " / " + fmtMs(duration)
                    }
                } catch (_: Exception) {
                }
                if (voiceOverlay != null && p === voicePreviewPlayer) h.postDelayed(this, 250)
            }
        }
        h.post(tick)
    }

    private fun sendVoiceFile(f: File) {
        core.sendAudio(account, session, Uri.fromFile(f), "语音消息")
        reload(true)
    }

    private fun cancelVoiceAndRecordAgain() {
        cancelVoice()
        input.postDelayed({ startVoiceRecord() }, 300)
    }

    private fun cancelVoice() {
        val r = recorder
        recorder = null
        if (r != null) {
            try { r.stop() } catch (_: Exception) {}
            try { r.release() } catch (_: Exception) {}
        }
        voiceTick = null
        releaseVoicePreview()
        voiceFile?.delete()
        voiceFile = null
        removeVoiceOverlay()
    }

    private fun releaseVoicePreview() {
        try { voicePreviewPlayer?.release() } catch (_: Exception) {}
        voicePreviewPlayer = null
    }

    private fun removeVoiceOverlay() {
        voiceOverlay?.let { (it.parent as? ViewGroup)?.removeView(it) }
        voiceOverlay = null
    }

    private fun pickImage() {
        pickMedia("image")
    }

    private fun pickFile() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.type = "*/*"
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        startActivityForResult(i, REQ_FILE)
    }

    private fun displayName(uri: Uri, fallback: String): String {
        try {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val n = c.getString(idx)
                        if (!TextUtils.isEmpty(n)) return n
                    }
                }
            }
        } catch (_: Exception) {
        }
        return fallback
    }

    private fun copyToCache(uri: Uri, name: String): File {
        val dir = File(cacheDir, "out")
        if (!dir.exists()) dir.mkdirs()
        val f = File(dir, name.replace(Regex("[\\\\/:*?\"<>|]"), "_"))
        val input = contentResolver.openInputStream(uri) ?: throw IllegalStateException("读不到文件")
        input.use { inp ->
            FileOutputStream(f).use { out ->
                val buf = ByteArray(8192)
                while (true) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
            }
        }
        return f
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == REQ_CAMERA) {
            val f = pendingCameraUri
            pendingCameraUri = null
            if (res == RESULT_OK && f != null && File(f.path!!).exists()) captionThenSend(f, "image")
            return
        }
        if (req == REQ_VIDEO_CAPTURE) {
            val f = pendingVideoUri
            pendingVideoUri = null
            if (res == RESULT_OK && f != null && File(f.path!!).exists()) captionThenSend(f, "video")
            return
        }
        if (res != RESULT_OK) return
        if (req == REQ_IMAGE) {
            val clip = data?.clipData
            if (clip != null && clip.itemCount > 0) {
                // 有的相册只回 clipData、不回 data.data；只选一张时也要按单张流程走。
                if (clip.itemCount == 1) {
                    captionThenSend(clip.getItemAt(0).uri, "image")
                } else {
                    val list = ArrayList<Uri>()
                    for (i in 0 until clip.itemCount) list.add(clip.getItemAt(i).uri)
                    captionThenSendMany(list, "image")
                }
                return
            }
        }
        if (req == REQ_MEDIA) {
            val uris = ArrayList<Uri>()
            val clip = data?.clipData
            if (clip != null) for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris.add(it) }
            data?.data?.let { if (uris.isEmpty()) uris.add(it) }
            if (uris.isEmpty()) return
            val kinds = data?.getStringArrayListExtra("kinds").orEmpty()
            val names = data?.getStringArrayListExtra("names").orEmpty()
            val items = uris.mapIndexed { i, u ->
                val mime = contentResolver.getType(u).orEmpty()
                val k = kinds.getOrNull(i)?.takeIf { it.isNotEmpty() }
                    ?: if (mime.startsWith("video/")) "video" else "image"
                PickedMedia(u, k, names.getOrNull(i)?.takeIf { it.isNotEmpty() } ?: displayName(u, if (k == "video") "video.mp4" else "image.jpg"))
            }
            confirmMedia(items)
            return
        }
        val uri = data?.data ?: return
        if (req == REQ_VIDEO) {
            captionThenSend(uri, "video")
            return
        }
        if (req == REQ_FILE) {
            val uris = ArrayList<Uri>()
            val clip = data?.clipData
            if (clip != null) for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris.add(it) }
            data?.data?.let { if (uris.isEmpty()) uris.add(it) }
            if (uris.isEmpty()) return
            confirmFiles(uris)
            return
        }
        if (req == REQ_BG) {
            val f = copyUri(uri, "chatbg_" + System.currentTimeMillis() + ".jpg") ?: return
            if (pendingBgAll) core.chatPrefs.setGlobalBackground(f.absolutePath)
            else core.chatPrefs.setBackground(account.id, session.peerId, f.absolutePath)
            applyChatBackground()
            Ui.notice(this, "聊天背景已更新")
            return
        }
        if (req == REQ_ROOM_AVATAR) {
            val uri = data?.data ?: return
            val f = copyUri(uri, "room_avatar_" + System.currentTimeMillis() + ".jpg") ?: return
            backend.setRoomAvatar(session.peerId, f, object : ChatBackend.Callback<String> {
                override fun onOk(value: String) { runOnUiThread { Ui.notice(this@ThreadActivity, "群头像已更新"); reload(false) } }
                override fun onErr(message: String) { runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)) } }
            })
            return
        }
        if (req == REQ_CUSTOM_STICKER) {
            val uri = data?.data ?: return
            Thread {
                val r = CustomStickers.import(this, uri, contentResolver.getType(uri))
                runOnUiThread {
                    if (r.isSuccess) {
                        emojiTab = EmojiCatalog.STICKER_STATIC
                        emojiTabRow?.let { renderEmojiTabs(it) }
                        emojiGrid?.let { renderEmojiGrid(it, "") }
                        Ui.notice(this, "已导入，可在静态贴纸页看到；长按可删除")
                    } else {
                        Ui.notice(this, r.exceptionOrNull()?.message ?: "导入失败")
                    }
                }
            }.start()
            return
        }
        if (req != REQ_IMAGE) return
        Thread {
            try {
                val original = displayName(uri, "image.jpg")
                val ext = if (original.contains(".")) original.substring(original.lastIndexOf('.')) else ".jpg"
                val input = contentResolver.openInputStream(uri)
                val f = File(cacheDir, "img_" + System.currentTimeMillis() + ext)
                FileOutputStream(f).use { out ->
                    input?.use { inp ->
                        val buf = ByteArray(8192)
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                        }
                    }
                }
                runOnUiThread { captionThenSend(Uri.fromFile(f), "image") }
            } catch (_: Exception) {
                runOnUiThread { Ui.notice(this, "这张图读不出来") }
            }
        }.start()
    }

    private fun encryptionMenuLabel(): String {
        if (!account.isXmpp()) {
            return if (backend.isEncrypted(session.peerId)) "已加密" else "未加密"
        }
        if (session.isGroup()) return "由群设置决定"
        return when (core.chatPrefs.encryptMode(account.id, session.peerId)) {
            "on" -> "必须加密"
            "off" -> "不加密"
            else -> if (backend.isEncrypted(session.peerId)) "已加密" else "自动（对方支持才加密）"
        }
    }

    private fun menu() {
        val s = Sheet.of(this).title(if (TextUtils.isEmpty(session.name)) session.peerId else session.name)
            .note((if (session.isGroup()) "群聊" else "私聊") + " · " + peerAddress)
        s.item(Glyph.USERS, "会话资料", Theme.INK) { showInfo() }
        s.item(Glyph.SEND, "分享这个会话", Theme.INK) { shareSession() }
        s.item(
            Glyph.LOCK,
            "加密设置 · " + encryptionMenuLabel(),
            Theme.INK
        ) { encryptionMenu() }
        val pinned = core.chatPrefs.pinned(account.id, session.peerId)
        s.item(Glyph.STAR, if (pinned) "取消置顶" else "置顶聊天", Theme.INK) {
            core.chatPrefs.setPinned(account.id, session.peerId, !pinned)
            Ui.notice(this, if (pinned) "已取消置顶" else "已置顶，回首页就能看到")
        }
        val remark = core.chatPrefs.remark(account.id, session.peerId)
        s.item(Glyph.EDIT, if (remark.isEmpty()) "设置备注" else "修改备注（$remark）", Theme.INK) {
            editRemark()
        }
        s.item(Glyph.SEARCH, "查找聊天记录", Theme.INK) { openSearch() }
        s.item(Glyph.BELL, "定位未读消息", Theme.INK) { jumpToUnread() }
        s.item(Glyph.BELL, "通知规则 · " + sessionRuleLabel(), Theme.INK) { sessionRuleMenu() }
        val bridgeTarget = BridgeStore.target(this, account.id, session.peerId)
        s.item(Glyph.CHAT, if (bridgeTarget == null) "桥接到另一个会话" else "管理桥接", Theme.INK) { bridgeMenu() }
        s.item(Glyph.HASH, "本会话投票", Theme.INK) {
            val i = Intent(this, PollCenterActivity::class.java)
            i.putExtra("account", account.id)
            i.putExtra("peer", session.peerId)
            startActivity(i)
        }
        s.item(Glyph.IMAGE, "聊天背景", Theme.INK) { backgroundMenu() }
        s.item(Glyph.CHAT, "聊天气泡", Theme.INK) {
            Appearance.showBubblePicker(this, core.chatPrefs, account.id, session.peerId, Runnable {
                adapter.notifyDataSetChanged()
            })
        }
        val muted = core.isSessionMuted(account.id, session.peerId)
        s.item(Glyph.BELL, if (muted) "恢复这个会话的通知" else "静音这个会话", Theme.INK) {
            if (muted) {
                core.setSessionMuted(account.id, session.peerId, false)
                core.setSessionMutedUntil(account.id, session.peerId, 0L)
                Ui.notice(this, "已恢复通知")
            } else muteDurationMenu()
        }
        if (session.isGroup()) s.item(Glyph.USERS, "看看成员", Theme.INK) { showMembers() }
        if (!session.isGroup() && account.isMatrix()) {
            s.item(Glyph.USERS, "邀请成员（变成多人聊天）", Theme.INK) { inviteDialog() }
        }
        if (session.isGroup()) {
            // 群菜单必须始终长一样：不再因为成员状态还没同步就少几项。
            // 真正没有权限时由服务器拒绝，并给出明确提示，而不是把入口藏起来。
            val admin = !account.isMatrix() || backend.myPower(session.peerId) >= 50
            s.item(Glyph.EDIT, if (account.isMatrix()) (if (admin) "群管理（管理员）" else "群管理") else "群配置", Theme.INK) { manageGroup() }
        }
        s.item(Glyph.INFO, "这个协议能做什么", Theme.INK) {
            val d = Sheet.of(this).title(if (account.isMatrix()) "Matrix 能力" else "XMPP 能力")
            d.note(backend.capabilityNote())
            d.cancelRow().show()
        }
        s.item(Glyph.TRASH, "清掉本机记录", Theme.INK) {
            val c = Sheet.of(this).title("清掉本机记录")
            c.note("会删除这个会话在这台手机上的全部消息记录，服务器和对方那边的消息不受影响。删除后不能恢复。")
            c.danger(Glyph.TRASH, "全部清掉") {
                core.clearHistory(account.id, session.peerId)
                historyDone = false
                localLimit = 80
                reload(true)
                Ui.notice(this, "本机记录已清空")
            }
            c.cancelRow().show()
        }
        val leaveTitle = if (session.isGroup()) "退出这个群" else "退出这个聊天"
        s.danger(Glyph.EXIT, leaveTitle) {
            val c = Sheet.of(this).title(leaveTitle)
            c.note(
                if (account.isMatrix())
                    "会从会话列表移除，并让这个账号离开对应的 Matrix 房间；服务器上的历史消息不会被删。"
                else if (session.isGroup())
                    "会退出这个 XMPP 群，并从会话列表移除；服务器上的群不会被删除。"
                else
                    "只会从这台手机的会话列表移除；XMPP 没有“退出单聊”的服务器概念，对方仍可给你发消息。"
            )
            c.danger(Glyph.EXIT, "确定退出") {
                if (!account.isMatrix() && !session.isGroup()) {
                    core.chatPrefs.setDeletedAt(account.id, session.peerId, System.currentTimeMillis())
                    core.db.deleteSession(account.id, session.peerId)
                    Ui.notice(this@ThreadActivity, "已从本机移除；对方再发消息会重新出现")
                    finish()
                    return@danger
                }
                backend.leaveRoom(session.peerId, object : ChatBackend.Callback<String> {
                    override fun onOk(value: String) {
                        runOnUiThread {
                            core.db.deleteSession(account.id, session.peerId)
                            Ui.notice(this@ThreadActivity, if (session.isGroup()) "已退出这个群" else "已退出这个聊天")
                            finish()
                        }
                    }

                    override fun onErr(message: String) {
                        runOnUiThread {
                            Ui.notice(this@ThreadActivity, "退出失败：" + Err.friendly(message) +
                                "。可以先用「清掉本机记录」把本机会话移除")
                        }
                    }
                })
            }
            c.cancelRow().show()
        }
        s.cancelRow().show()
    }

    /** 只改这个房间/群里的显示名，不影响账号总昵称。 */
    private fun editRoomNickname() {
        val f = Ui.field(this, "本群昵称", "只在这个群/房间里显示")
        f.setText(account.displayName)
        val sh = Sheet.of(this).title("本群昵称").custom(f.box)
        sh.note(
            if (account.isMatrix())
                "Matrix 会写这个房间的 m.room.member displayname；你的账号资料不会被改。"
            else
                "XMPP 会通过 MUC 改你的房间内昵称（muc#roomnick）；账号 vCard 不会被改。"
        )
        sh.item(Glyph.CHECK, "保存", Theme.ACCENT) {
            val n = f.value().trim()
            if (n.isEmpty()) {
                Ui.notice(this, "昵称不能空着")
                return@item
            }
            sh.dismiss()
            backend.setRoomNickname(session.peerId, n, object : ChatBackend.Callback<String> {
                override fun onOk(value: String) {
                    runOnUiThread { Ui.notice(this@ThreadActivity, "本群昵称已更新"); reload(false) }
                }

                override fun onErr(message: String) {
                    runOnUiThread { Ui.notice(this@ThreadActivity, "修改失败：" + Err.friendly(message)) }
                }
            })
        }
        sh.cancelRow().show()
    }

    /** Matrix 的加密是房间级，不能单方面“关掉”；XMPP 才能按会话选自动/必须/明文。 */
    private fun refreshEncryptionBanner() {
        if (::session.isInitialized) updateHeader()
    }

    private fun encryptionMenu() {
        val enc = backend.isEncrypted(session.peerId)
        val sh = Sheet.of(this).title("加密设置")
        if (account.isMatrix()) {
            sh.note(
                if (enc) "这个房间已经端到端加密。Matrix 协议不支持把已加密房间改回明文；" +
                    "要明文聊天，请新建一个不加密的房间。"
                else "这个房间目前是明文。开启后新消息会端到端加密，历史消息不变；Matrix 开启后不能关闭。"
            )
            if (!enc) {
                sh.item(Glyph.LOCK, "开启端到端加密", Theme.ACCENT) {
                    sh.dismiss()
                    val b = backend
                    if (b is MatrixBackend) {
                        b.enableRoomEncryption(session.peerId, object : ChatBackend.Callback<String> {
                            override fun onOk(value: String) {
                                runOnUiThread { Ui.notice(this@ThreadActivity, "已开启加密"); refreshEncryptionBanner() }
                            }

                            override fun onErr(message: String) {
                                runOnUiThread { Ui.notice(this@ThreadActivity, "开启失败：" + Err.friendly(message)) }
                            }
                        })
                    }
                }
            }
        } else {
            val seg = Ui.Seg(this, "自动", "必须加密", "不加密")
            seg.select(
                when (core.chatPrefs.encryptMode(account.id, session.peerId)) {
                    "on" -> 1
                    "off" -> 2
                    else -> 0
                }
            )
            seg.onPick = Runnable {
                val mode = when (seg.index()) { 1 -> "on"; 2 -> "off"; else -> "auto" }
                core.chatPrefs.setEncryptMode(account.id, session.peerId, mode)
                Ui.notice(this, when (mode) {
                    "on" -> "以后这条会话必须加密；对方不支持就不发"
                    "off" -> "以后这条会话发明文"
                    else -> "对方支持 OMEMO 就加密，不支持自动发明文"
                })
                refreshEncryptionBanner()
            }
            sh.custom(seg)
            sh.note("OMEMO 只对单聊生效；群聊是否加密由群本身决定。")
        }
        sh.cancelRow().show()
    }

    private fun showInfo() {
        val s = Sheet.of(this).title(if (TextUtils.isEmpty(session.name)) session.peerId else session.name)
        val head = Ui.row(this)
        head.setPadding(Ui.dp(this, 18f), 0, Ui.dp(this, 18f), Ui.dp(this, 12f))
        val av = Ui.Avatar(this)
        head.addView(av, LinearLayout.LayoutParams(Ui.dp(this, 54f), Ui.dp(this, 54f)))
        avatarInto(av, session.name, session.avatar)
        val infoCol = Ui.col(this)
        val n = Ui.text(this, if (TextUtils.isEmpty(session.name)) session.peerId else session.name, 16f, Theme.INK)
        n.typeface = Theme.BOLD
        infoCol.addView(n)
        val kind = Ui.mono(
            this,
            (if (session.isGroup()) "群聊" else "私聊") + " · " + (if (account.isMatrix()) "Matrix" else "XMPP"),
            10f, Theme.SUB
        )
        infoCol.addView(kind)
        if (session.isGroup()) {
            val enc = Ui.mono(this, if (backend.isEncrypted(session.peerId)) "已端到端加密" else "未加密", 10f, if (backend.isEncrypted(session.peerId)) Theme.ACCENT else Theme.SUB)
            infoCol.addView(enc)
        }
        val hlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        hlp.leftMargin = Ui.dp(this, 12f)
        head.addView(infoCol, hlp)
        s.custom(head)
        val topic = backend.topicOf(session.peerId)
        val lines = StringBuilder()
        lines.append("地址：").append(peerAddress)
        lines.append("\n类型：").append(if (session.isGroup()) "群聊/房间" else "私聊")
        lines.append("\n协议：").append(if (account.isMatrix()) "Matrix" else "XMPP")
        if (session.isGroup()) {
            val jr = backend.joinRuleOf(session.peerId)
            lines.append("\n房间类型：").append(
                when (jr) {
                    "public" -> "公开房间，任何人都可以加入"
                    "knock" -> "申请加入房间，管理员批准后进入"
                    "invite" -> "仅邀请房间，只有成员能拉人"
                    "restricted" -> "受限房间，只允许空间成员加入"
                    else -> "未设置加入规则（服务器默认通常为仅邀请）"
                }
            )
            lines.append("\n加入方式：").append(joinLabel(jr))
            lines.append("\n历史可见：").append(historyLabel(backend.historyVisibilityOf(session.peerId)))
            lines.append("\n端到端加密：").append(if (backend.isEncrypted(session.peerId)) "已开启" else "未开启")
            val power = backend.myPower(session.peerId)
            lines.append("\n你的权限：").append(
                when {
                    power >= 100 -> "创建者/最高管理员"
                    power >= 50 -> "管理员"
                    power > 0 -> "协管员"
                    else -> "普通成员"
                }
            )
        }
        if (topic.isNotEmpty()) lines.append("\n简介：").append(topic)
        if (session.isGroup()) lines.append("\n成员：正在读取…")
        val presenceLine = PresenceText.full(session.presence, session.status)
        if (presenceLine.isNotEmpty()) lines.append("\n状态：").append(presenceLine)
        val note = Ui.text(this, lines.toString(), 12f, Theme.SUB)
        note.setLineSpacing(Ui.dp(this, 3f).toFloat(), 1f)
        note.setPadding(Ui.dp(this, 18f), 0, Ui.dp(this, 18f), Ui.dp(this, 10f))
        s.custom(note)
        if (account.isXmpp() && !session.isGroup()) {
            val xb = backend as? XmppBackend
            if (xb != null) {
                Thread({
                    try {
                        val vc = xb.loadVCard(session.peerId)
                        runOnUiThread {
                            val extra = vc.lines()
                            if (extra.isNotEmpty()) note.text = note.text.toString() + "\n\n" + extra
                        }
                    } catch (_: Exception) {
                    }
                }, "vcard-peer").start()
            }
        }
        if (session.isGroup()) {
            backend.members(session.peerId, object : ChatBackend.Callback<List<UserInfo>> {
                override fun onOk(value: List<UserInfo>) {
                    runOnUiThread {
                        note.text = lines.toString().replace("成员：正在读取…", "成员：" + (value?.size ?: 0) + " 人")
                    }
                }
                override fun onErr(message: String) { }
            })
        }
        if (session.isGroup() && account.isMatrix() && session.peer2Id.isNotEmpty()) {
            val priv = privateRoomStyle()
            s.item(
                Glyph.USERS,
                if (priv) "切回群聊样式（保留双人房）" else "按私聊样式显示（仅两人）",
                Theme.ACCENT
            ) {
                core.chatPrefs.setRoomStyle(account.id, session.peerId, if (priv) "group" else "auto")
                s.dismiss()
                updateHeader()
                adapter.notifyDataSetChanged()
                reload(false)
            }
        }
        s.item(Glyph.IMAGE, "这个聊天的媒体", Theme.INK) {
            val i = Intent(this, MediaActivity::class.java)
            i.putExtra("account", account.id)
            i.putExtra("peer", session.peerId)
            i.putExtra("name", session.name)
            startActivity(i)
        }
        s.item(Glyph.SEND, "分享" + (if (session.isGroup()) "群名片" else "个人名片"), Theme.ACCENT) {
            shareCard()
        }
        s.item(Glyph.COPY, "复制地址", Theme.INK) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("peer", peerAddress))
            Ui.notice(this, "已复制")
        }
        s.cancelRow().show()
    }

    private fun shareCard() {
        if (session.isGroup()) {
            pickShareTarget(
                "room", session.peerId,
                if (TextUtils.isEmpty(session.name)) session.peerId else session.name,
                session.avatar
            )
        } else {
            val peer = session.address()
            val name = if (TextUtils.isEmpty(session.name)) peer else session.name
            pickShareTarget("user", peer, name, session.avatar)
        }
    }

    /** 点自己的头像：先展示自己的资料，再由用户选择分享目标，绝不自动发到当前会话。 */
    /** 名片预览：分享前先看到真实头像、名字、ID 和 XMPP 完整字段。 */
    private fun showCardPreview(type: String, id: String, name: String, avatar: String) {
        val s = Sheet.of(this).title("名片预览")
        val head = Ui.row(this)
        head.setPadding(Ui.dp(this, 18f), Ui.dp(this, 6f), Ui.dp(this, 18f), Ui.dp(this, 8f))
        val a = Ui.Avatar(this)
        head.addView(a, LinearLayout.LayoutParams(Ui.dp(this, 56f), Ui.dp(this, 56f)))
        avatarInto(a, name, avatar)
        val col = Ui.col(this)
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        lp.leftMargin = Ui.dp(this, 12f)
        head.addView(col, lp)
        col.addView(Ui.title(this, name.ifEmpty { id }, 16f, Theme.INK))
        col.addView(Ui.mono(this, id, 9.5f, Theme.SUB))
        s.custom(head)
        if (account.isXmpp()) {
            val v = Ui.text(this, "正在读取完整名片…", 11.5f, Theme.SUB)
            v.setPadding(Ui.dp(this, 18f), 0, Ui.dp(this, 18f), Ui.dp(this, 6f))
            s.custom(v)
            Thread({
                try {
                    val vc = (backend as XmppBackend).loadVCard(if (id == account.userId) null else id)
                    val text = vc.lines()
                    runOnUiThread {
                        v.text = if (text.isEmpty()) "服务器上没有填写可显示的完整名片。" else text
                    }
                } catch (e: Exception) {
                    runOnUiThread { v.text = "读取名片失败：" + (e.message ?: "网络错误") }
                }
            }, "vcard-preview").start()
        } else {
            val v = Ui.text(this, "Matrix 名片：名字和头像来自服务器资料；更多字段由对方在资料页填写。", 11.5f, Theme.SUB)
            v.setPadding(Ui.dp(this, 18f), 0, Ui.dp(this, 18f), Ui.dp(this, 6f))
            s.custom(v)
        }
        s.item(Glyph.SEND, "分享这张名片", Theme.ACCENT) {
            pickShareTarget(type, id, name, avatar)
        }
        s.cancelRow().show()
    }

    private fun showSelfProfile() {
        val name = if (TextUtils.isEmpty(account.displayName)) account.username else account.displayName
        val s = Sheet.of(this).title("我的名片")
        val head = Ui.row(this)
        head.setPadding(Ui.dp(this, 18f), 0, Ui.dp(this, 18f), Ui.dp(this, 10f))
        val av = Ui.Avatar(this)
        head.addView(av, LinearLayout.LayoutParams(Ui.dp(this, 58f), Ui.dp(this, 58f)))
        avatarInto(av, name, account.avatarUrl)
        val col = Ui.col(this)
        val t = Ui.title(this, if (TextUtils.isEmpty(name)) account.userId else name, 16f, Theme.INK)
        t.typeface = Theme.BOLD
        col.addView(t)
        col.addView(Ui.mono(this, account.userId, 10f, Theme.SUB))
        col.addView(Ui.mono(this, (if (account.isMatrix()) "Matrix" else "XMPP") + " · 本机账号", 9.5f, Theme.SUB))
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        lp.leftMargin = Ui.dp(this, 12f)
        head.addView(col, lp)
        s.custom(head)
        val cardNote = Ui.text(this, "正在读取自己的完整名片…", 11.5f, Theme.SUB)
        cardNote.setPadding(Ui.dp(this, 18f), 0, Ui.dp(this, 18f), Ui.dp(this, 8f))
        if (account.isXmpp()) {
            s.custom(cardNote)
            val xb = backend as? XmppBackend
            if (xb != null) {
                Thread({
                    try {
                        val vc = xb.loadVCard()
                        runOnUiThread {
                            cardNote.text = if (vc.lines().isEmpty()) "服务器上还没有填写完整名片；去「我 → 编辑资料」可以直接编辑。" else vc.lines()
                        }
                    } catch (e: Exception) {
                        runOnUiThread { cardNote.text = "读取自己的名片失败：" + (e.message ?: "网络错误") }
                    }
                }, "vcard-self").start()
            }
        } else {
            cardNote.visibility = View.GONE
        }
        s.item(Glyph.INFO, "预览我的名片", Theme.ACCENT) {
            showCardPreview("user", account.userId, if (TextUtils.isEmpty(name)) account.userId else name, account.avatarUrl)
        }
        s.item(Glyph.SEND, "分享我的名片", Theme.ACCENT) {
            pickShareTarget("user", account.userId, if (TextUtils.isEmpty(name)) account.userId else name, account.avatarUrl)
        }
        s.item(Glyph.COPY, "复制我的 ID", Theme.INK) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("id", account.userId))
            Ui.notice(this, "已复制")
        }
        s.cancelRow().show()
    }

    /**
     * 名片分享目标选择：头像、名字、完整 ID 都显示，支持多选；
     * 分享和转发一样，必须由用户点“发送”才真正发出。
     */
    private fun pickShareTarget(cardType: String, cardId: String, cardName: String, cardAvatar: String) {
        val allTargets = core.db.sessions(account.id).filter { it.joined }
        if (allTargets.isEmpty()) {
            Ui.notice(this, "还没有可以分享的会话")
            return
        }
        // 当前正在聊的会话置顶并标明，避免在一长串同名会话里选错。
        val current = allTargets.firstOrNull { it.peerId == session.peerId }
        val targets = if (current == null) allTargets
        else listOf(current) + allTargets.filter { it.peerId != session.peerId }
        val sheet = Sheet.of(this).title(if (cardType == "room") "分享群名片" else "分享个人名片")
        sheet.note("选择要发给谁，可以选多个；当前会话已置顶并标注，但不会自动选中。")
        val picked = LinkedHashSet<String>()
        for (t in targets) {
            val row = Ui.row(this)
            row.setPadding(Ui.dp(this, 14f), Ui.dp(this, 8f), Ui.dp(this, 14f), Ui.dp(this, 8f))
            val mark = Ui.text(this, "○", 18f, Theme.SUB)
            row.addView(mark, LinearLayout.LayoutParams(Ui.dp(this, 26f), ViewGroup.LayoutParams.WRAP_CONTENT))
            val av = Ui.Avatar(this)
            row.addView(av, LinearLayout.LayoutParams(Ui.dp(this, 38f), Ui.dp(this, 38f)))
            avatarInto(av, t.name, t.avatar)
            val col = Ui.col(this)
            val clp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            clp.leftMargin = Ui.dp(this, 10f)
            col.addView(Ui.title(this, if (t.name.isEmpty()) t.peerId else t.name, 13f, Theme.INK))
            val id = Ui.mono(this, t.peerId, 9f, Theme.SUB)
            id.maxLines = 2
            col.addView(id)
            val isCurrent = t.peerId == session.peerId
            col.addView(Ui.mono(
                this,
                (if (t.isGroup()) "群聊/房间" else "私聊") + if (isCurrent) " · 当前会话" else "",
                9f,
                if (isCurrent) Theme.ACCENT else Theme.SUB
            ))
            row.addView(col, clp)
            Ui.tap(row) {
                if (picked.contains(t.peerId)) picked.remove(t.peerId) else picked.add(t.peerId)
                mark.text = if (picked.contains(t.peerId)) "●" else "○"
                mark.setTextColor(if (picked.contains(t.peerId)) Theme.ACCENT else Theme.SUB)
            }
            sheet.custom(row)
        }
        val go = Ui.primary(this, "分享给 0 个会话", Runnable {
            if (picked.isEmpty()) {
                Ui.notice(this, "先选择分享目标")
                return@Runnable
            }
            val selected = targets.filter { picked.contains(it.peerId) }
            sheet.dismiss()
            for (t in selected) {
                core.sendCard(account, t, cardType, cardId, cardName, cardAvatar)
            }
            reload(true)
            Ui.notice(this, "名片已分享给 " + selected.size + " 个会话")
        })
        sheet.footer(go, "取消")
        val tick = object : Runnable {
            override fun run() {
                go.text = "分享给 " + picked.size + " 个会话"
                if (go.isAttachedToWindow) go.postDelayed(this, 300)
            }
        }
        sheet.show()
        go.post(tick)
    }

    private fun editRemark() {
        val old = core.chatPrefs.remark(account.id, session.peerId)
        val box = Ui.col(this)
        box.setPadding(Ui.dp(this, 20f), 0, Ui.dp(this, 20f), Ui.dp(this, 6f))
        val f = Ui.field(this, "备注名", "留空就是取消备注，仍会显示对方最新名字")
        f.setText(old)
        box.addView(f.box)
        val act = this
        val s = Sheet.of(this).title("设置备注").custom(box)
        s.item(Glyph.CHECK, "保存备注", Theme.ACCENT) {
            core.chatPrefs.setRemark(account.id, session.peerId, f.value())
            updateHeader()
            Ui.notice(act, if (f.value().isEmpty()) "已取消备注" else "备注已保存")
        }
        s.cancelRow().show()
    }

    private fun openSearch() {
        val i = Intent(this, SearchActivity::class.java)
        i.putExtra("account", account.id)
        i.putExtra("peer", session.peerId)
        i.putExtra("name", if (TextUtils.isEmpty(session.name)) session.peerId else session.name)
        startActivity(i)
    }

    private fun backgroundMenu() {
        val s = Sheet.of(this).title("聊天背景")
        s.note("只影响本机显示，不会发给对方。图片会自动铺满屏幕。")
        s.item(Glyph.IMAGE, "为这个聊天选图片", Theme.INK) {
            pendingBgAll = false
            pickBackground()
        }
        s.item(Glyph.IMAGE, "为全部聊天选图片", Theme.INK) {
            pendingBgAll = true
            pickBackground()
        }
        s.item(Glyph.IMAGE, "内置背景 · 为这个聊天", Theme.ACCENT) {
            pendingBgAll = false
            showBuiltinBackgrounds()
        }
        s.item(Glyph.IMAGE, "内置背景 · 为全部聊天", Theme.ACCENT) {
            pendingBgAll = true
            showBuiltinBackgrounds()
        }
        val perBg = core.chatPrefs.background(account.id, session.peerId)
        val allBg = core.chatPrefs.globalBackground()
        if (perBg.isNotEmpty()) {
            s.item(Glyph.IMAGE, "把当前聊天背景用到全部聊天", Theme.INK) {
                core.chatPrefs.setGlobalBackground(perBg)
                applyChatBackground()
                Ui.notice(this, "已应用到全部聊天")
            }
        }
        if (allBg.isNotEmpty()) {
            s.item(Glyph.IMAGE, "把全部背景只用到这个聊天", Theme.INK) {
                core.chatPrefs.setBackground(account.id, session.peerId, allBg)
                applyChatBackground()
                Ui.notice(this, "已只用于这个聊天")
            }
        }
        s.item(Glyph.CLOSE, "这个聊天恢复默认", Theme.INK) {
            core.chatPrefs.setBackground(account.id, session.peerId, "")
            applyChatBackground()
        }
        s.item(Glyph.CLOSE, "全部聊天恢复默认", Theme.INK) {
            core.chatPrefs.clearAllBackgrounds(account.id)
            applyChatBackground()
        }
        s.item(Glyph.IMAGE, "自动轮换背景", Theme.ACCENT) { autoBackgroundMenu() }
        val history = core.chatPrefs.backgroundHistory()
        if (history.isNotEmpty()) {
            s.item(Glyph.IMAGE, "从历史背景里选（" + history.size + "）", Theme.ACCENT) {
                showBackgroundHistory()
            }
        }
        s.cancelRow().show()
    }

    private fun autoBackgroundMenu() {
        val s = Sheet.of(this).title("自动轮换背景")
        s.note("默认关闭。只在本机换，不会改变对方看到的背景，也不会自动上传图片。")
        val on = booleanArrayOf(core.chatPrefs.bgAutoMode() != "off")
        val sw = Ui.SwitchRow(this, "开启自动轮换", "关闭时保持你选定的背景不动", on[0], on)
        sw.onChange {
            core.chatPrefs.setBgAutoMode(if (it) "interval" else "off")
            applyChatBackground()
        }
        s.custom(sw)
        val mode = core.chatPrefs.bgAutoMode()
        s.item(Glyph.IMAGE, "每次打开聊天换一张" + if (mode == "open") " ✓" else "", Theme.INK) {
            core.chatPrefs.setBgAutoMode("open")
            bgOpenRotated = true
            core.chatPrefs.rotateBackgroundNow(account.id, session.peerId)?.let { p ->
                core.chatPrefs.setBackground(account.id, session.peerId, p)
            }
            applyChatBackground()
            Ui.notice(this, "已改为每次打开换一张")
        }
        s.item(Glyph.MOON, "按时间间隔换（" + core.chatPrefs.bgAutoEvery() + " 分钟）", Theme.INK) {
            showAutoInterval()
        }
        s.item(Glyph.USERS, "作用范围：" + if (core.chatPrefs.bgAutoScope() == "all") "全部聊天" else "只这个聊天", Theme.SUB) {
            core.chatPrefs.setBgAutoScope(if (core.chatPrefs.bgAutoScope() == "all") "current" else "all")
            backgroundMenu()
        }
        val src = core.chatPrefs.bgAutoSource()
        s.item(Glyph.IMAGE, "轮换来源：" + when (src) { "builtin" -> "只用内置背景"; "uploaded" -> "只用我上传的背景"; else -> "内置 + 我上传的" }, Theme.SUB) {
            val next = when (src) { "builtin" -> "uploaded"; "uploaded" -> "both"; else -> "builtin" }
            core.chatPrefs.setBgAutoSource(next)
            backgroundMenu()
        }
        s.item(Glyph.SWITCH, "现在换一张", Theme.ACCENT) {
            val p = core.chatPrefs.rotateBackgroundNow(account.id, session.peerId)
            if (p == null) {
                Ui.notice(this, "还没有可轮换的背景。先选一张内置背景，或上传几张图片。")
            } else {
                if (core.chatPrefs.bgAutoScope() == "all") core.chatPrefs.setGlobalBackground(p)
                else core.chatPrefs.setBackground(account.id, session.peerId, p)
                applyChatBackground()
            }
        }
        s.cancelRow().show()
    }

    private fun showAutoInterval() {
        val s = Sheet.of(this).title("多久换一张")
        val opts = listOf(1, 5, 15, 30, 60, 180, 360, 720, 1440)
        for (m in opts) {
            val label = when {
                m < 60 -> m.toString() + " 分钟"
                m == 60 -> "1 小时"
                m < 1440 -> (m / 60).toString() + " 小时"
                else -> "1 天"
            }
            s.item(null, label + if (core.chatPrefs.bgAutoEvery() == m) " ✓" else "", Theme.INK) {
                core.chatPrefs.setBgAutoEvery(m)
                core.chatPrefs.setBgAutoMode("interval")
                applyChatBackground()
                Ui.notice(this, "已设为每 " + label + "换一张")
            }
        }
        s.cancelRow().show()
    }

    private fun showBuiltinBackgrounds() {
        val s = Sheet.of(this).title(
            if (pendingBgAll) "内置背景 · 全部聊天" else "内置背景 · 这个聊天"
        )
        s.note("共 60 张真实照片，已按手机竖屏裁切，平板会铺满显示。选一张立即生效。")
        val scope = Ui.row(this)
        scope.gravity = Gravity.CENTER_VERTICAL
        scope.setPadding(Ui.dp(this, 14f), 0, Ui.dp(this, 14f), Ui.dp(this, 6f))
        val scopeLabel = Ui.mono(this, "应用到", 10f, Theme.SUB)
        scope.addView(scopeLabel)
        val onlyOne = Ui.pill(this, "这个聊天", !pendingBgAll, Runnable {
            if (pendingBgAll) {
                pendingBgAll = false
                s.dismiss()
                showBuiltinBackgrounds()
            }
        })
        val lp1 = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 32f))
        lp1.leftMargin = Ui.dp(this, 8f)
        scope.addView(onlyOne, lp1)
        val allChats = Ui.pill(this, "全部聊天", pendingBgAll, Runnable {
            if (!pendingBgAll) {
                pendingBgAll = true
                s.dismiss()
                showBuiltinBackgrounds()
            }
        })
        val lp2 = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 32f))
        lp2.leftMargin = Ui.dp(this, 6f)
        scope.addView(allChats, lp2)
        s.custom(scope)
        val grid = Ui.col(this)
        grid.setPadding(Ui.dp(this, 12f), 0, Ui.dp(this, 12f), 0)
        for (chunk in BuiltinBackgrounds.all().chunked(4)) {
            val row = Ui.row(this)
            row.gravity = Gravity.TOP
            grid.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            for (item in chunk) {
                val cell = Ui.col(this)
                cell.setPadding(Ui.dp(this, 3f), Ui.dp(this, 5f), Ui.dp(this, 3f), Ui.dp(this, 6f))
                val iv = android.widget.ImageView(this)
                iv.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                iv.clipToOutline = true
                val path = BuiltinBackgrounds.key(item.id)
                val tag = path + "@thumb"
                iv.tag = tag
                BuiltinBackgrounds.thumb(this, path, 210) { bmp ->
                    if (bmp != null && iv.tag == tag && !isFinishing) iv.setImageBitmap(bmp)
                }
                iv.background = Theme.panel(this, Theme.SURF, Theme.LINE_SOFT, 10f, 1f, 1f)
                cell.addView(iv, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Ui.dp(this, 112f)
                ))
                val name = Ui.mono(this, item.label, 9f, Theme.SUB)
                name.gravity = Gravity.CENTER
                name.setPadding(0, Ui.dp(this, 4f), 0, 0)
                cell.addView(name)
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                row.addView(cell, lp)
                Ui.tap(cell) {
                    if (pendingBgAll) core.chatPrefs.setGlobalBackground(path)
                    else core.chatPrefs.setBackground(account.id, session.peerId, path)
                    applyChatBackground()
                    s.dismiss()
                    Ui.notice(this, if (pendingBgAll) "已设为全部聊天背景" else "已设为这个聊天的背景")
                }
            }
            // 最后一行不足四张时补空位，避免卡片被拉得过宽。
            repeat(4 - chunk.size) {
                val blank = View(this)
                row.addView(blank, LinearLayout.LayoutParams(0, 1, 1f))
            }
        }
        s.custom(grid)
        s.cancelRow().show()
    }

    private fun decodeBackground(path: String, maxSide: Int): Bitmap? =
        if (BuiltinBackgrounds.isBuiltin(path)) BuiltinBackgrounds.decode(this, path, maxSide)
        else decodeScaled(path, maxSide)

    private fun pickBackground() {
        val i = Intent(Intent.ACTION_GET_CONTENT)
        i.type = "image/*"
        startActivityForResult(i, REQ_BG)
    }

    /** 背景图按需要缩到长边 maxSide 再解码，不能把 4000px 原图整张塞进内存。 */
    private fun decodeScaled(path: String, maxSide: Int): Bitmap? {
        try {
            val bounds = BitmapFactory.Options()
            bounds.inJustDecodeBounds = true
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide * 2) sample *= 2
            val opts = BitmapFactory.Options()
            opts.inSampleSize = sample
            val bmp = BitmapFactory.decodeFile(path, opts) ?: return null
            val longSide = maxOf(bmp.width, bmp.height)
            if (longSide <= maxSide) return bmp
            val scale = maxSide.toFloat() / longSide
            val out = Bitmap.createScaledBitmap(
                bmp,
                (bmp.width * scale).toInt().coerceAtLeast(1),
                (bmp.height * scale).toInt().coerceAtLeast(1),
                true
            )
            if (out !== bmp) bmp.recycle()
            return out
        } catch (_: Exception) {
            return null
        } catch (_: OutOfMemoryError) {
            return null
        }
    }

    private fun applyChatBackground() {
        val shell = shellView ?: return
        // 顶栏和输入栏保持纯色，只给消息列表铺背景。
        // 以前整页铺图，顶部会被图片的边线切出一条，看起来像掉了一块。
        shell.background = Theme.canvas()
        if (!::list.isInitialized) return
        var path = core.chatPrefs.effectiveBackground(account.id, session.peerId)
        if (!bgOpenRotated) {
            bgOpenRotated = true
            core.chatPrefs.autoBackgroundOnOpen(account.id, session.peerId)?.let { path = it }
        } else {
            core.chatPrefs.autoBackgroundDue(account.id, session.peerId)?.let { path = it }
        }
        if (path.isEmpty()) {
            bgLoadGen++
            list.background = null
            return
        }
        val gen = ++bgLoadGen
        Thread {
            val bmp = decodeBackground(path, 1600)
            runOnUiThread {
                if (gen != bgLoadGen || isFinishing || !::list.isInitialized) return@runOnUiThread
                if (bmp == null) {
                    list.background = null
                    return@runOnUiThread
                }
                try {
                    val d = android.graphics.drawable.BitmapDrawable(resources, bmp)
                    d.setGravity(Gravity.FILL)
                    // 让气泡文字仍然清楚，又不把图片压成一块死灰。
                    d.alpha = 220
                    list.background = d
                } catch (_: Exception) {
                    list.background = null
                }
            }
        }.start()
    }

    private fun showBackgroundHistory() {
        val s = Sheet.of(this).title("历史背景")
        val list = core.chatPrefs.backgroundHistory()
        if (list.isEmpty()) s.note("还没有用过背景图片")
        for (path in list) {
            val row = Ui.row(this)
            row.setPadding(Ui.dp(this, 16f), Ui.dp(this, 7f), Ui.dp(this, 16f), Ui.dp(this, 7f))
            val iv = android.widget.ImageView(this)
            iv.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            try {
                val b = decodeBackground(path, 240)
                if (b != null) iv.setImageBitmap(b)
            } catch (_: Exception) {}
            iv.background = Theme.panel(this, Theme.SURF, Theme.LINE, 8f, 1f, 1f)
            row.addView(iv, LinearLayout.LayoutParams(Ui.dp(this, 72f), Ui.dp(this, 48f)))
            val col = Ui.col(this)
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            lp.leftMargin = Ui.dp(this, 10f)
            row.addView(col, lp)
            col.addView(Ui.text(this, "背景 " + (list.indexOf(path) + 1), 12.5f, Theme.INK))
            col.addView(Ui.mono(this, if (path == core.chatPrefs.globalBackground()) "当前全局" else "本机历史", 9.5f, Theme.SUB))
            val use = Ui.pill(this, "使用", false, Runnable {
                if (pendingBgAll) core.chatPrefs.setGlobalBackground(path)
                else core.chatPrefs.setBackground(account.id, session.peerId, path)
                applyChatBackground()
                s.dismiss()
            })
            row.addView(use)
            val del = Ui.text(this, "删", 12f, Theme.DANGER)
            del.setPadding(Ui.dp(this, 8f), 0, 0, 0)
            Ui.tap(del) {
                core.chatPrefs.deleteBackgroundHistory(path)
                s.dismiss()
                showBackgroundHistory()
            }
            row.addView(del)
            s.custom(row)
        }
        s.cancelRow().show()
    }

    private fun manageGroup() {
        val s = Sheet.of(this).title(if (account.isMatrix()) "群管理" else "群配置")
        if (account.isMatrix() && backend.myPower(session.peerId) < 50) {
            s.note("你在群里的权限不是管理员；可以查看设置，但保存修改会被服务器拒绝。")
        }
        val name = Ui.field(this, "群名称", session.name)
        s.custom(name.box)
        val topic = Ui.field(this, "群简介", backend.topicOf(session.peerId))
        s.custom(topic.box)
        if (!account.isMatrix()) {
            val membersOnly = Ui.SwitchRow(this, "仅成员可加入", "开启后只有被邀请/批准的人能进", backend.roomMembersOnly(session.peerId), null)
            val password = Ui.field(this, "房间密码（可不填）", "留空表示取消密码")
            password.setText(backend.roomPassword(session.peerId))
            password.edit.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            s.custom(membersOnly)
            s.custom(password.box)
            s.group("新成员能看到的历史")
            val hist = Ui.Seg(this, "加入后", "全部")
            hist.select(if (backend.roomHistory(session.peerId) == "shared") 1 else 0)
            s.custom(hist)
            val save = Ui.primary(this, "保存 XMPP 群配置", Runnable {
                backend.setRoomConfig(
                    session.peerId, name.value(), topic.value(), membersOnly.value(),
                    password.value(), if (hist.index() == 0) "joined" else "shared",
                    object : ChatBackend.Callback<String> {
                        override fun onOk(value: String) {
                            session.name = name.value()
                            runOnUiThread {
                                s.dismiss()
                                Ui.notice(this@ThreadActivity, "群配置已更新")
                                reload(false)
                            }
                        }
                        override fun onErr(message: String) {
                            runOnUiThread { Ui.notice(this@ThreadActivity, "没改成：" + Err.friendly(message)) }
                        }
                    }
                )
            })
            s.item(Glyph.USERS, "邀请成员", Theme.INK) { inviteDialog() }
            s.custom(save)
            s.cancelRow().show()
            return
        }
        val save = Ui.primary(this, "保存名称和简介", Runnable {
            backend.setRoomName(session.peerId, name.value(), object : ChatBackend.Callback<String> {
                override fun onOk(value: String) {
                    session.name = name.value()
                    backend.setRoomTopic(session.peerId, topic.value(), object : ChatBackend.Callback<String> {
                        override fun onOk(value: String) {
                            runOnUiThread {
                                s.dismiss()
                                Ui.notice(this@ThreadActivity, "群资料已更新")
                                reload(false)
                            }
                        }
                        override fun onErr(message: String) {
                            runOnUiThread { Ui.notice(this@ThreadActivity, "简介没改成：" + Err.friendly(message)) }
                        }
                    })
                }
                override fun onErr(message: String) {
                    runOnUiThread { Ui.notice(this@ThreadActivity, "名称没改成：" + Err.friendly(message)) }
                }
            })
        })
        s.custom(save)
        val mute = Ui.SwitchRow(this, "全员禁言", "开启后只有管理员能发言，再点一次解除", false, null)
        s.custom(mute)
        s.item(Glyph.CHECK, "应用禁言设置", Theme.INK) {
            backend.setRoomMute(session.peerId, mute.value(), object : ChatBackend.Callback<String> {
                override fun onOk(value: String) {
                    runOnUiThread {
                        Ui.notice(this@ThreadActivity, if (mute.value()) "已开启全员禁言" else "已解除全员禁言")
                        s.dismiss()
                    }
                }
                override fun onErr(message: String) {
                    runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)) }
                }
            })
        }
        s.item(Glyph.USERS, "邀请成员", Theme.INK) { inviteDialog() }
        s.item(Glyph.IMAGE, "修改群头像", Theme.INK) { pickRoomAvatar() }
        s.item(Glyph.SWITCH, "升级房间版本", Theme.INK) { roomUpgradeDialog() }
        s.item(Glyph.LOCK, "服务器 ACL", Theme.INK) { roomAclDialog() }
        s.item(Glyph.STAR, "查看固定消息", Theme.INK) { showPinned() }
        s.item(Glyph.LOCK, "修改加入方式", Theme.INK) { roomJoinRuleDialog() }
        s.item(Glyph.INFO, "修改历史可见性", Theme.INK) { roomHistoryDialog() }
        s.cancelRow().show()
    }

    private fun togglePin(m: Msg) {
        backend.pinnedEvents(session.peerId, object : ChatBackend.Callback<List<String>> {
            override fun onOk(value: List<String>) {
                val pinned = value?.contains(m.msgId) == true
                runOnUiThread {
                    backend.setPinned(session.peerId, m.msgId, !pinned, object : ChatBackend.Callback<String> {
                        override fun onOk(v: String) { runOnUiThread { Ui.notice(this@ThreadActivity, if (pinned) "已取消固定" else "已固定到群") } }
                        override fun onErr(msg: String) { runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(msg)) } }
                    })
                }
            }
            override fun onErr(message: String) {
                runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)) }
            }
        })
    }

    private fun showPinned() {
        backend.pinnedEvents(session.peerId, object : ChatBackend.Callback<List<String>> {
            override fun onOk(value: List<String>) {
                runOnUiThread {
                    val list = value ?: ArrayList()
                    val s = Sheet.of(this@ThreadActivity).title("固定消息（" + list.size + "）")
                    if (list.isEmpty()) s.note("这个群还没有固定消息。长按一条消息可以固定。")
                    else for (id in list) {
                        s.item(Glyph.STAR, id, Theme.INK) {
                            s.dismiss()
                            jumpToMessage(id)
                        }
                    }
                    s.cancelRow().show()
                }
            }
            override fun onErr(message: String) {
                runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)) }
            }
        })
    }

    private fun roomUpgradeDialog() {
        val s = Sheet.of(this).title("升级房间版本")
        s.note("Matrix 升级会创建一个新房间并把成员迁过去。旧房间不会自动删除。")
        val v = Ui.field(this, "目标版本", "例如 10")
        v.setText("10")
        s.custom(v.box)
        val go = Ui.primary(this, "开始升级", Runnable {
            val ver = v.value()
            if (ver.isEmpty()) { Ui.notice(this, "先填版本号"); return@Runnable }
            s.dismiss()
            backend.upgradeRoom(session.peerId, ver, object : ChatBackend.Callback<String> {
                override fun onOk(value: String) {
                    runOnUiThread {
                        Ui.notice(this@ThreadActivity, "房间已升级")
                        if (value.isNotEmpty()) {
                            val i = Intent(this@ThreadActivity, ThreadActivity::class.java)
                                .putExtra("account", account.id)
                                .putExtra("peer", value)
                                .putExtra("name", session.name)
                                .putExtra("kind", "group")
                            startActivity(i)
                        }
                    }
                }
                override fun onErr(message: String) { runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)) } }
            })
        })
        s.custom(go)
        s.cancelRow().show()
    }

    private fun roomJoinRuleDialog() {
        val s = Sheet.of(this).title("谁能加入")
        val seg = Ui.Seg(this, "任何人", "需要申请", "仅邀请")
        seg.select(if (backend.joinRuleOf(session.peerId) == "public") 0 else if (backend.joinRuleOf(session.peerId) == "knock") 1 else 2)
        seg.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 40f)); s.custom(seg)
        s.item(Glyph.CHECK, "保存", Theme.INK) {
            val rule = when (seg.index()) { 0 -> "public"; 1 -> "knock"; else -> "invite" }
            s.dismiss()
            backend.setRoomJoinRule(session.peerId, rule, object : ChatBackend.Callback<String> {
                override fun onOk(value: String) { runOnUiThread { Ui.notice(this@ThreadActivity, "加入方式已更新") } }
                override fun onErr(message: String) { runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)) } }
            })
        }
        s.cancelRow().show()
    }

    private fun roomHistoryDialog() {
        val s = Sheet.of(this).title("新成员能看到的历史")
        val seg = Ui.Seg(this, "加入后", "仅成员", "任何人")
        val cur = backend.historyVisibilityOf(session.peerId)
        seg.select(if (cur == "joined") 0 else if (cur == "shared") 1 else 2)
        seg.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 40f)); s.custom(seg)
        s.item(Glyph.CHECK, "保存", Theme.INK) {
            val v = when (seg.index()) { 0 -> "joined"; 1 -> "shared"; else -> "world_readable" }
            s.dismiss()
            backend.setRoomHistory(session.peerId, v, object : ChatBackend.Callback<String> {
                override fun onOk(value: String) { runOnUiThread { Ui.notice(this@ThreadActivity, "历史可见性已更新") } }
                override fun onErr(message: String) { runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)) } }
            })
        }
        s.cancelRow().show()
    }

    private fun roomAclDialog() {
        val s = Sheet.of(this).title("服务器 ACL")
        s.note("按域名限制谁能进这个房间。allow 写 * 表示允许其余所有服务器；deny 每行一个域名。")
        val allow = Ui.field(this, "allow（逗号分隔）", "*")
        allow.setText("*")
        val deny = Ui.field(this, "deny（逗号分隔）", "例如 bad.example")
        s.custom(allow.box)
        s.custom(deny.box)
        val go = Ui.primary(this, "保存 ACL", Runnable {
            val a = allow.value().split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val d = deny.value().split(',').map { it.trim() }.filter { it.isNotEmpty() }
            s.dismiss()
            backend.setRoomAcl(session.peerId, a, d, object : ChatBackend.Callback<String> {
                override fun onOk(value: String) { runOnUiThread { Ui.notice(this@ThreadActivity, "ACL 已保存") } }
                override fun onErr(message: String) { runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)) } }
            })
        })
        s.custom(go)
        s.cancelRow().show()
    }

    private fun pickRoomAvatar() {
        val i = Intent(Intent.ACTION_GET_CONTENT)
        i.type = "image/*"
        startActivityForResult(i, REQ_ROOM_AVATAR)
    }

    private fun copyUri(uri: Uri, name: String): File? {
        return try {
            val dir = File(cacheDir, "room")
            if (!dir.exists()) dir.mkdirs()
            val f = File(dir, name)
            contentResolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it) } }
            if (f.exists() && f.length() > 0) f else null
        } catch (_: Exception) {
            null
        }
    }

    private fun showMembers() {
        if (!session.isGroup()) return
        openMemberSheet(false)
    }

    /**
     * 成员弹层：先立即打开，再从缓存/服务器补数据。
     * 名单回来后每批只建 25 行，16ms 一批，主线程不会被几百行控件堵死。
     */
    private fun openMemberSheet(mention: Boolean) {
        if (!session.isGroup()) return
        memberSheet?.dismiss()
        memberSheet = null
        memberBatchGeneration++
        memberMentionMode = mention
        memberFilterText = ""
        memberBatchIndex = 0
        memberBatchScheduled = false

        val sheet = Sheet.of(this).title(if (mention) "提及成员" else "群成员")
        memberSheet = sheet
        sheet.note(
            if (mention) "输入名字或 ID 过滤；点谁就把 @昵称 插进输入框，也可以直接发普通消息。"
            else "创建者、管理员排在最上面。可搜索名字或 ID；点成员看资料、私聊或邀请。"
        )

        val root = Ui.col(this)
        val field = Ui.field(this, if (mention) "搜索后点选成员" else "搜索成员", "昵称、名字或准确 ID")
        memberQuery = field.edit
        root.addView(field.box)

        val rows = Ui.col(this)
        memberRowsBox = rows
        memberStatus.clear()
        memberStatus.putAll(core.db.memberPresenceMap(account.id, session.peerId))
        root.addView(rows)

        val foot = Ui.text(this, "", 11f, Theme.SUB)
        foot.setPadding(Ui.dp(this, 18f), Ui.dp(this, 6f), Ui.dp(this, 18f), Ui.dp(this, 2f))
        memberFooter = foot
        root.addView(foot)

        field.edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: Editable?) {
                memberFilterText = e?.toString()?.trim()?.lowercase().orEmpty()
                resetMemberBatch()
            }
        })

        sheet.custom(root)
        sheet.cancelRow().show()

        resetMemberBatch()
        refreshMembers(false)
        if (mention) field.edit.postDelayed({ field.edit.requestFocus() }, 120)
    }

    private fun resetMemberBatch() {
        val box = memberRowsBox ?: return
        memberBatchGeneration++
        val gen = memberBatchGeneration
        box.removeAllViews()
        memberPending = ArrayList()
        memberBatchIndex = 0
        memberBatchScheduled = false
        if (memberMentionMode && memberFilterText.isEmpty()) {
            val all = UserInfo()
            all.id = "@all"
            all.name = "所有人"
            memberPending.add(all)
        }
        val q = memberFilterText
        val sorted = memberList.sortedWith(
            compareByDescending<UserInfo> { it.creator }
                .thenByDescending { it.admin }
                .thenByDescending { it.power }
                .thenBy { if (it.name.isEmpty()) it.id else it.name.lowercase() }
        )
        for (u in sorted) {
            if (u == null || TextUtils.isEmpty(u.id)) continue
            if (q.isNotEmpty() && !(u.name + " " + u.id).lowercase().contains(q)) continue
            memberPending.add(u)
        }
        scheduleMemberBatch(gen)
        updateMemberFooter()
    }

    private fun scheduleMemberBatch(gen: Int) {
        if (memberBatchScheduled) return
        memberBatchScheduled = true
        list.postDelayed({
            memberBatchScheduled = false
            if (isFinishing || gen != memberBatchGeneration) return@postDelayed
            val box = memberRowsBox ?: return@postDelayed
            var made = 0
            while (memberBatchIndex < memberPending.size && made < 25) {
                val u = memberPending[memberBatchIndex++]
                val row = memberRow(u) {
                    if (memberMentionMode) {
                        insertMention(if (u.name.isEmpty()) u.id else u.name, u.id)
                        memberSheet?.dismiss()
                    } else {
                        memberSheet?.dismiss()
                        openMember(u)
                    }
                }
                box.addView(row)
                made++
            }
            updateMemberFooter()
            if (memberBatchIndex < memberPending.size) scheduleMemberBatch(gen)
        }, if (memberBatchIndex == 0) 0L else 16L)
    }

    private fun updateMemberFooter() {
        val foot = memberFooter ?: return
        foot.text = when {
            membersLoading && memberList.isEmpty() && memberPending.isEmpty() ->
                "正在向服务器获取成员名单…"
            membersLoading -> "共 " + memberList.size + " 位成员 · 正在刷新…"
            memberList.isEmpty() -> "没有读到成员，点这里重试"
            memberBatchIndex < memberPending.size ->
                "共 " + memberList.size + " 位成员 · 正在显示 " + memberBatchIndex + "/" + memberPending.size
            else -> "共 " + memberList.size + " 位成员"
        }
        if (!membersLoading && memberList.isEmpty()) {
            foot.setOnClickListener { refreshMembers(true) }
        } else {
            foot.setOnClickListener(null)
        }
    }

    private fun refreshMembers(force: Boolean = false, cb: ((List<UserInfo>?) -> Unit)? = null) {
        if (!::session.isInitialized) {
            cb?.invoke(null)
            return
        }
        val now = System.currentTimeMillis()
        if (!force && memberList.isNotEmpty() && now - membersLoadedAt < 30_000L) {
            cb?.invoke(memberList)
            return
        }
        if (cb != null) membersWaiters.add(cb)
        if (membersLoading) {
            updateMemberFooter()
            return
        }
        membersLoading = true
        updateMemberFooter()
        backend.members(session.peerId, object : ChatBackend.Callback<List<UserInfo>> {
            override fun onOk(value: List<UserInfo>) {
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    applyMembers(value ?: emptyList())
                }
            }

            override fun onErr(message: String) {
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    membersLoading = false
                    val waiters = ArrayList(membersWaiters)
                    membersWaiters.clear()
                    for (w in waiters) w(null)
                    updateMemberFooter()
                    if (memberRowsBox != null) {
                        Ui.notice(this@ThreadActivity, Err.friendly(message))
                    }
                }
            }
        })
    }

    private fun applyMembers(value: List<UserInfo>) {
        memberList.clear()
        memberList.addAll(value)
        memberAvatars.clear()
        memberNames.clear()
        for (u in memberList) {
            if (u == null) continue
            memberAvatars[u.id] = u.avatar
            memberNames[u.id] = if (u.name.isEmpty()) u.id else u.name
            if (!session.isGroup() && u.id != account.userId && u.id != session.peerId) {
                peerAddress = u.id
            }
        }
        memberList.sortWith(
            compareByDescending<UserInfo> { it.creator }
                .thenByDescending { it.admin }
                .thenByDescending { it.power }
                .thenBy { if (it.name.isEmpty()) it.id else it.name.lowercase() }
        )
        membersLoading = false
        membersLoadedAt = System.currentTimeMillis()
        val waiters = ArrayList(membersWaiters)
        membersWaiters.clear()
        for (w in waiters) w(memberList)
        updateHeader()
        adapter.notifyDataSetChanged()
        if (memberRowsBox != null) resetMemberBatch() else updateMemberFooter()
    }

    private fun memberRow(u: UserInfo, action: Runnable): View {
        val row = Ui.row(this)
        row.setPadding(
            Ui.dp(this, 18f), Ui.dp(this, 9f),
            Ui.dp(this, 18f), Ui.dp(this, 9f)
        )
        val av = Ui.Avatar(this)
        row.addView(av, LinearLayout.LayoutParams(Ui.dp(this, 36f), Ui.dp(this, 36f)))
        avatarInto(av, u.name, u.avatar)
        val col = Ui.col(this)
        val clp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        clp.leftMargin = Ui.dp(this, 11f)
        row.addView(col, clp)
        val nameRow = Ui.row(this)
        val name = Ui.text(this, if (TextUtils.isEmpty(u.name)) u.id else u.name, 14f, Theme.INK)
        name.typeface = Theme.BOLD
        name.isSingleLine = true
        name.ellipsize = TextUtils.TruncateAt.END
        nameRow.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (u.creator) nameRow.addView(badge("创建者", Theme.ACCENT))
        else if (u.admin) nameRow.addView(badge("管理员", Theme.SUB))
        else if (u.power > 0) nameRow.addView(badge("协管员", Theme.SUB))
        col.addView(nameRow)
        val id = Ui.mono(this, u.id, 9.5f, Theme.SUB)
        id.isSingleLine = true
        id.ellipsize = TextUtils.TruncateAt.MIDDLE
        col.addView(id)
        val ps = memberStatus[u.id] ?: core.db.memberPresence(account.id, session.peerId, u.id)
        if (ps != null) {
            val line = PresenceText.full(ps[0], ps[1])
            if (line.isNotEmpty()) {
                val st = Ui.text(this, line, 10f, PresenceText.color(ps[0]))
                st.maxLines = 1
                st.ellipsize = TextUtils.TruncateAt.END
                col.addView(st)
            }
        }
        row.addView(Ui.icon(this, Glyph.CHEVRON, Theme.SUB, 16f))
        Ui.tap(row, action)
        return row
    }

    private fun badge(text: String, color: Int): TextView {
        val t = Ui.text(this, text, 9f, color)
        t.typeface = Theme.BOLD
        t.setPadding(Ui.dp(this, 6f), Ui.dp(this, 2f), Ui.dp(this, 6f), Ui.dp(this, 2f))
        t.background = Theme.panel(this, Theme.ACCENT_SOFT, Theme.LINE, 6f, 1f, 0f)
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.leftMargin = Ui.dp(this, 6f)
        t.layoutParams = lp
        return t
    }

    /** 引用行要显示“被回复的那条”，不是当前这条；旧代码一直拿 m 自己，导致每次都显示同样的话。 */
    private fun replyPreviewOf(m: Msg): String {
        // 优先按 replyTo 找到真正被回复的消息。协议里的 quoted body 可能被其他客户端
        // 写成当前回复内容、空串或“原消息”，不能只相信 m.replyBody。
        val target = adapter.data.firstOrNull {
            it !== m && ((it.msgId.isNotEmpty() && it.msgId == m.replyTo) || it.localId == m.replyTo)
        } ?: if (m.replyTo.isNotEmpty()) {
            core.db.byMsgId(account.id, m.replyTo) ?: core.db.byLocalId(account.id, m.replyTo)
        } else null
        if (target != null && target !== m) return previewOf(target)

        if (!TextUtils.isEmpty(m.replyBody)) {
            val rawAll = Html.fromHtml(m.replyBody, Html.FROM_HTML_MODE_LEGACY).toString()
            val raw = cleanQuoted(rawAll, m.body)
            // 防止把“原消息”三个字当成正文，或者把当前这条的正文当成引用。
            if (raw.isNotEmpty() && raw != "原消息") {
                return if (raw.length > 70) raw.substring(0, 70) + "…" else raw
            }
        }
        return "引用的消息不在本机"
    }

    /**
     * Matrix/XMPP 其他客户端的 reply fallback 常把引用写成：
     * “> <@user:server> 原文\n\n我这次回复的内容”。
     * 直接显示会把本次回复也带进引用块，甚至只剩“原消息”。这里只取 > 开头的引用段。
     */
    private fun cleanQuoted(rawAll: String, currentBody: String): String {
        val lines = rawAll.replace("\r", "").split("\n")
        val quoted = ArrayList<String>()
        for (line in lines) {
            val t = line.trim()
            if (t.startsWith(">")) {
                quoted.add(t.trimStart('>', ' ').trim())
            } else if (quoted.isNotEmpty() && t.isEmpty()) {
                continue
            } else if (quoted.isNotEmpty()) {
                break
            } else if (t.isNotEmpty()) {
                // 没有 > 前缀时，只取第一段，避免把当前回复正文一起带进来。
                quoted.add(t)
                break
            }
        }
        var text = quoted.joinToString(" ").trim()
        text = text.replace(Regex("^<@[^>]+>\\s*"), "")
        text = text.replace(Regex("^@[^:：\\s]+[:：]\\s*"), "")
        if (text == currentBody.trim()) return ""
        return text
    }

    private fun showReaders(m: Msg, users: MutableList<String>) {
        if (users.isEmpty()) return
        val s = Sheet.of(this).title("已读 · " + users.size + " 人")
        s.note("这些人已经读过你发的这条消息。点名字可以看资料或私聊。")
        for (uid in users) {
            var found: UserInfo? = null
            for (x in memberList) {
                if (x != null && uid == x.id) {
                    found = x
                    break
                }
            }
            val u = found ?: UserInfo()
            u.id = uid
            if (!memberNames.containsKey(uid)) u.name = uid
            if (!memberAvatars.containsKey(uid)) u.avatar = ""
            s.custom(memberRow(u) { openMember(u) })
        }
        s.cancelRow().show()
    }

    /** 移出/封禁是不可逆的管理动作，先确认一次，避免误点。 */
    private fun confirmMemberAction(title: String, who: String, action: Runnable) {
        Sheet.of(this).title(title)
            .note("确定要对「" + who + "」执行这个操作吗？")
            .danger(Glyph.TRASH, "确定" + title, action)
            .cancelRow()
            .show()
    }

    /** 系统通知里的目标名字用主色加粗高亮；只高亮文字，不做成 URL 链接。 */
    private fun noticeText(m: Msg, targetName: String): CharSequence {
        val text = m.body ?: ""
        if (targetName.isEmpty()) return text
        val at = text.lastIndexOf(targetName)
        if (at < 0) return text
        val sp = SpannableString(text)
        sp.setSpan(ForegroundColorSpan(Theme.ACCENT), at, at + targetName.length, SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE)
        sp.setSpan(StyleSpan(android.graphics.Typeface.BOLD), at, at + targetName.length, SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE)
        return sp
    }

    private fun openMemberById(id: String, name: String, avatar: String) {
        if (TextUtils.isEmpty(id)) return
        val u = UserInfo()
        u.id = id
        u.name = name
        u.avatar = avatar
        openMember(u)
    }

    private fun openAvatar(name: String?, avatarUrl: String?, id: String?) {
        val i = Intent(this, AvatarActivity::class.java)
        i.putExtra("name", if (TextUtils.isEmpty(name)) id.orEmpty() else name)
        i.putExtra("avatar", avatarUrl.orEmpty())
        i.putExtra("account", account.id)
        startActivity(i)
    }

    private fun openMember(u: UserInfo?) {
        if (u == null || TextUtils.isEmpty(u.id)) return
        val s = Sheet.of(this).title(if (TextUtils.isEmpty(u.name)) u.id else u.name)
        val head = Ui.row(this)
        head.setPadding(
            Ui.dp(this, 18f), Ui.dp(this, 4f),
            Ui.dp(this, 18f), Ui.dp(this, 10f)
        )
        val av = Ui.Avatar(this)
        head.addView(av, LinearLayout.LayoutParams(Ui.dp(this, 58f), Ui.dp(this, 58f)))
        avatarInto(av, u.name, u.avatar)
        av.setOnClickListener { openAvatar(u.name, u.avatar, u.id) }
        val info = Ui.col(this)
        val ilp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        ilp.leftMargin = Ui.dp(this, 12f)
        head.addView(info, ilp)
        val nr = Ui.row(this)
        val n = Ui.title(this, if (TextUtils.isEmpty(u.name)) u.id else u.name, 17f, Theme.INK)
        n.typeface = Theme.BLACK
        nr.addView(n)
        if (u.creator) nr.addView(badge("创建者", Theme.ACCENT))
        else if (u.admin) nr.addView(badge("管理员", Theme.SUB))
        info.addView(nr)
        val id = Ui.mono(this, u.id, 10f, Theme.SUB)
        id.setPadding(0, Ui.dp(this, 4f), 0, 0)
        info.addView(id)
        s.custom(head)

        if (account.isXmpp() && !u.id.contains("/")) {
            val vnote = Ui.text(this, "正在读取 XMPP 名片…", 11.5f, Theme.SUB)
            vnote.setPadding(Ui.dp(this, 18f), 0, Ui.dp(this, 18f), Ui.dp(this, 10f))
            s.custom(vnote)
            val xb = backend as? XmppBackend
            if (xb != null) {
                Thread({
                    try {
                        val vc = xb.loadVCard(u.id)
                        runOnUiThread {
                            vnote.text = if (vc.lines().isEmpty()) "这个账号没有公开更多名片信息" else vc.lines()
                        }
                    } catch (_: Exception) {
                        runOnUiThread { vnote.text = "读取名片失败，可能对方服务器不支持 vCard" }
                    }
                }, "vcard-member").start()
            }
        }

        if (account.userId != u.id) {
            s.item(Glyph.SEND, "私聊 " + (if (TextUtils.isEmpty(u.name)) u.id else u.name), Theme.INK) {
                openDm(u)
            }
        }
        if (session.isGroup() && account.userId != u.id) {
            s.item(Glyph.AT, "在输入框里提及 TA", Theme.ACCENT) {
                s.dismiss()
                mentionUser(u)
            }
        }
        if (session.isGroup() && !hasMember(u.id)) {
            s.item(Glyph.USERS, "邀请进当前群", Theme.INK) { inviteToCurrentRoom(u) }
        }
        if (session.isGroup() && account.isMatrix() && account.userId != u.id &&
            backend.myPower(session.peerId) >= 50
        ) {
            s.item(Glyph.EXIT, "移出这个群", Theme.DANGER) {
                confirmMemberAction("移出成员", u.name.ifEmpty { u.id }, Runnable {
                    backend.kickUser(session.peerId, u.id, "管理员移出", object : ChatBackend.Callback<String> {
                        override fun onOk(value: String) {
                            runOnUiThread { Ui.notice(this@ThreadActivity, "已移出 " + (u.name.ifEmpty { u.id })); s.dismiss(); showMembers() }
                        }
                        override fun onErr(message: String) {
                            runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)) }
                        }
                    })
                })
            }
            s.item(Glyph.TRASH, "封禁，禁止再加入", Theme.DANGER) {
                confirmMemberAction("封禁成员", u.name.ifEmpty { u.id }, Runnable {
                    backend.banUser(session.peerId, u.id, "管理员封禁", object : ChatBackend.Callback<String> {
                        override fun onOk(value: String) {
                            runOnUiThread { Ui.notice(this@ThreadActivity, "已封禁 " + (u.name.ifEmpty { u.id })); s.dismiss(); showMembers() }
                        }
                        override fun onErr(message: String) {
                            runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)) }
                        }
                    })
                })
            }
        }
        s.item(Glyph.INFO, "预览完整名片", Theme.ACCENT) {
            showCardPreview("user", u.id, if (TextUtils.isEmpty(u.name)) u.id else u.name, u.avatar)
        }
        s.item(Glyph.SEND, "分享名片…", Theme.ACCENT) {
            pickShareTarget("user", u.id, if (TextUtils.isEmpty(u.name)) u.id else u.name, u.avatar)
        }
        s.item(Glyph.COPY, "复制 ID", Theme.INK) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("id", u.id))
            Ui.notice(this, "已复制")
        }
        s.cancelRow().show()
    }

    /** 群里的创建者/管理员/协管员，长按消息和提及建议都用同一套称呼。 */
    private fun roleLabel(id: String?): String {
        if (TextUtils.isEmpty(id)) return ""
        for (u in memberList) {
            if (u == null || u.id != id) continue
            if (u.creator) return "群主"
            if (u.admin) return "管理员"
            if (u.power > 0) return "协管员"
            return ""
        }
        return ""
    }

    private fun hasMember(id: String?): Boolean {
        if (id == null) return false
        for (x in memberList) {
            if (x != null && id == x.id) return true
        }
        return false
    }

    private fun openDm(u: UserInfo) {
        val old = core.findDmSession(account.id, u.id)
        if (old != null) {
            openThread(old)
            return
        }
        if (!account.isMatrix()) {
            openThread(
                core.ensureSession(
                    account.id, u.id,
                    if (TextUtils.isEmpty(u.name)) u.id else u.name, "dm"
                )
            )
            return
        }
        Ui.notice(this, "正在建立私聊…")
        backend.addContact(u.id, object : ChatBackend.Callback<String> {
            override fun onOk(roomId: String) {
                runOnUiThread {
                    var x = core.db.session(account.id, roomId)
                    if (x == null) {
                        x = core.ensureSession(
                            account.id, roomId,
                            if (TextUtils.isEmpty(u.name)) u.id else u.name, "dm"
                        )
                    }
                    openThread(x)
                }
            }

            override fun onErr(message: String) {
                runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)) }
            }
        })
    }

    private fun openThread(s: Session) {
        val i = Intent(this, ThreadActivity::class.java)
        i.putExtra("account", account.id)
        i.putExtra("peer", s.peerId)
        i.putExtra("name", s.name)
        i.putExtra("kind", s.kind)
        startActivity(i)
    }

    private fun inviteDialog() {
        val s = Sheet.of(this).title("邀请成员")
        s.note(
            if (account.isXmpp()) "下面列出所有聊过天的好友，点头像行可多选；也可以直接填对方的完整 XMPP 地址。"
            else "下面列出所有聊过天的好友，点头像行可多选；也可以直接填对方的 Matrix ID。"
        )

        val selected = LinkedHashMap<String, String>() // id -> name
        val picker = Ui.col(this)
        val search = Ui.field(this, "搜索好友", "名字或账号 ID")
        picker.addView(search.box)
        val list = Ui.col(this)
        picker.addView(list)
        val count = Ui.mono(this, "已选 0 人", 10f, Theme.SUB)
        count.setPadding(Ui.dp(this, 4f), Ui.dp(this, 4f), 0, Ui.dp(this, 3f))
        picker.addView(count)
        s.custom(picker)

        val friends = core.db.sessions(account.id)
            .filter { !it.isGroup() && it.address() != account.userId && it.joined }
            .distinctBy { it.address() }
            .sortedBy { (if (it.name.isEmpty()) it.address() else it.name).lowercase() }

        fun renderFriends() {
            list.removeAllViews()
            val q = search.value().trim().lowercase()
            var shown = 0
            for (sess in friends) {
                val id = sess.address()
                val name = if (sess.name.isEmpty()) id else sess.name
                if (q.isNotEmpty() && !name.lowercase().contains(q) && !id.lowercase().contains(q)) continue
                val row = Ui.row(this)
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(Ui.dp(this, 4f), Ui.dp(this, 7f), Ui.dp(this, 4f), Ui.dp(this, 7f))
                val av = Ui.Avatar(this)
                row.addView(av, LinearLayout.LayoutParams(Ui.dp(this, 36f), Ui.dp(this, 36f)))
                avatarInto(av, name, sess.avatar)
                val col = Ui.col(this)
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                lp.leftMargin = Ui.dp(this, 10f)
                row.addView(col, lp)
                col.addView(Ui.title(this, name, 13f, Theme.INK))
                val sub = Ui.mono(this, id, 9f, Theme.SUB)
                sub.isSingleLine = true
                sub.ellipsize = TextUtils.TruncateAt.MIDDLE
                col.addView(sub)
                val mark = Ui.text(this, if (selected.containsKey(id)) "☑" else "☐", 20f,
                    if (selected.containsKey(id)) Theme.ACCENT else Theme.SUB)
                mark.gravity = Gravity.CENTER
                row.addView(mark, LinearLayout.LayoutParams(Ui.dp(this, 40f), Ui.dp(this, 40f)))
                row.setOnClickListener {
                    if (selected.containsKey(id)) selected.remove(id) else selected[id] = name
                    mark.text = if (selected.containsKey(id)) "☑" else "☐"
                    mark.setTextColor(if (selected.containsKey(id)) Theme.ACCENT else Theme.SUB)
                    count.text = "已选 " + selected.size + " 人"
                }
                list.addView(row)
                shown++
            }
            if (shown == 0) {
                val empty = Ui.text(this, if (friends.isEmpty()) "还没有聊过天的好友；可在下面直接填 ID" else "没有匹配的好友", 11f, Theme.SUB)
                empty.setPadding(Ui.dp(this, 6f), Ui.dp(this, 8f), 0, Ui.dp(this, 8f))
                list.addView(empty)
            }
        }
        search.edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(x: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(x: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(x: Editable?) { renderFriends() }
        })
        renderFriends()

        val manual = Ui.field(this, "也可以直接填账号地址", if (account.isXmpp()) "name@example.org" else "@name:example.org")
        s.custom(manual.box)
        val invite = Ui.primary(this, "邀请已选好友", Runnable {
            val ids = ArrayList(selected.keys)
            if (ids.isEmpty()) { Ui.notice(this, "先选择至少一个好友"); return@Runnable }
            s.dismiss()
            var done = 0
            var failed = 0
            for (id in ids) {
                backend.inviteToRoom(session.peerId, id, object : ChatBackend.Callback<String> {
                    override fun onOk(value: String) {
                        runOnUiThread {
                            done++
                            if (done + failed == ids.size) {
                                Ui.notice(this@ThreadActivity, "已邀请 $done 人" + if (failed > 0) "，$failed 人失败" else "")
                                showMembers()
                            }
                        }
                    }
                    override fun onErr(message: String) {
                        runOnUiThread {
                            failed++
                            if (done + failed == ids.size) {
                                Ui.notice(this@ThreadActivity, "已邀请 $done 人，$failed 人失败：" + Err.friendly(message))
                                showMembers()
                            }
                        }
                    }
                })
            }
        })
        s.custom(invite)
        s.item(Glyph.AT, "只邀请上面填的账号", Theme.INK) {
            val id = manual.value().trim()
            if (id.isEmpty()) { Ui.notice(this, "先填账号地址"); return@item }
            if (account.isXmpp() && !id.contains("@")) { Ui.notice(this, "XMPP 地址要带 @服务器"); return@item }
            if (account.isMatrix() && !id.startsWith("@")) { Ui.notice(this, "Matrix ID 要以 @ 开头"); return@item }
            s.dismiss()
            backend.inviteToRoom(session.peerId, id, object : ChatBackend.Callback<String> {
                override fun onOk(value: String) { runOnUiThread { Ui.notice(this@ThreadActivity, "已邀请 $id"); showMembers() } }
                override fun onErr(message: String) { runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)) } }
            })
        }
        s.cancelRow().show()
    }

    private fun inviteToCurrentRoom(u: UserInfo) {
        backend.inviteToRoom(session.peerId, u.id, object : ChatBackend.Callback<String> {
            override fun onOk(value: String) {
                runOnUiThread { Ui.notice(this@ThreadActivity, "已邀请 " + (if (TextUtils.isEmpty(u.name)) u.id else u.name)) }
            }

            override fun onErr(message: String) {
                runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)) }
            }
        })
    }

    private fun jumpToMessage(id: String?) {
        if (TextUtils.isEmpty(id)) {
            Ui.notice(this, "这条旧消息没有可定位的记录")
            return
        }
        val keyNorm = id.orEmpty().removePrefix("$")
        for (i in adapter.data.indices) {
            val m = adapter.data[i]
            if (id == m.msgId || id == m.localId ||
                keyNorm == m.msgId.removePrefix("$") || keyNorm == m.localId.removePrefix("$")
            ) {
                highlightKey = id
                adapter.notifyDataSetChanged()
                (list.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(i, Ui.dp(this, 90f))
                list.postDelayed({
                    if (highlightKey == id) {
                        highlightKey = null
                        adapter.notifyDataSetChanged()
                    }
                }, 2600L)
                return
            }
        }
        // 不在当前窗口里就按这条消息的时间点重新取一圈；比只弹一句“找不到”有用。
        val key = id ?: ""
        val target = core.db.byMsgId(account.id, key)
            ?: core.db.byMsgId(account.id, "$" + key.removePrefix("$"))
            ?: core.db.byLocalId(account.id, key)
        if (target != null) {
            loadAround(target.ts, key)
            return
        }
        Ui.notice(this, "这条旧消息不在本机记录里")
    }

    private fun joinLabel(v: String): String = when (v) {
        "public" -> "任何人可直接加入"
        "knock" -> "需要申请，管理员批准"
        "invite" -> "仅邀请"
        "restricted" -> "仅空间成员"
        else -> "未知 / 服务器未返回"
    }

    private fun historyLabel(v: String): String = when (v) {
        "joined" -> "加入之后的消息"
        "shared" -> "所有成员可见"
        "world_readable" -> "任何人可见"
        "invited" -> "被邀请之后"
        else -> "未知 / 服务器未返回"
    }

    private fun inviteBar(): View {
        val card = Ui.col(this)
        card.background = Theme.panel(this, Theme.SURF, Theme.LINE, 14f, 1.5f, 4f)
        card.setPadding(Ui.dp(this, 16f), Ui.dp(this, 12f), Ui.dp(this, 16f), Ui.dp(this, 12f))
        card.addView(Ui.title(this, "你还没有加入这个房间", 15f, Theme.INK))
        val note = Ui.mono(this, "点接受会直接加入；如果是申请制房间，会提交申请等待管理员批准。", 11f, Theme.SUB)
        note.setPadding(0, Ui.dp(this, 4f), 0, Ui.dp(this, 8f))
        card.addView(note)
        val row = Ui.row(this)
        val yes = Ui.primary(this, "接受 / 申请加入", null)
        yes.setOnClickListener {
            yes.text = "正在加入…"
            yes.isEnabled = false
            Ui.notice(this, "正在加入这个房间…")
            backend.acceptInvite(session.peerId, object : ChatBackend.Callback<String> {
                override fun onOk(value: String) {
                    val fresh = core.db.session(account.id, session.peerId)
                    val knocked = value.startsWith("knock:")
                    session.joined = if (knocked) false else (fresh?.joined ?: true)
                    runOnUiThread {
                        yes.text = if (knocked) "已申请，等批准" else "接受 / 申请加入"
                        yes.isEnabled = true
                        if (session.joined) {
                            card.visibility = View.GONE
                            Ui.notice(this@ThreadActivity, "已加入房间")
                        } else {
                            note.text = "申请已提交，管理员批准后会自动进群。"
                            Ui.notice(this@ThreadActivity, "已提交加入申请，等管理员批准")
                        }
                        reload(true)
                    }
                }
                override fun onErr(message: String) {
                    runOnUiThread {
                        yes.text = "接受 / 申请加入"
                        yes.isEnabled = true
                        Ui.notice(this@ThreadActivity, Err.friendly(message))
                    }
                }
            })
        }
        row.addView(yes, LinearLayout.LayoutParams(0, Ui.dp(this, 40f), 1f))
        val no = Ui.pill(this, "拒绝", false, Runnable {
            backend.leaveRoom(session.peerId, object : ChatBackend.Callback<String> {
                override fun onOk(value: String) { runOnUiThread { finish() } }
                override fun onErr(message: String) { runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)) } }
            })
        })
        val nlp = LinearLayout.LayoutParams(0, Ui.dp(this, 40f), 0.6f)
        nlp.leftMargin = Ui.dp(this, 10f)
        row.addView(no, nlp)
        card.addView(row)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.leftMargin = Ui.dp(this, 14f); lp.rightMargin = Ui.dp(this, 14f); lp.topMargin = Ui.dp(this, 8f)
        card.layoutParams = lp
        return card
    }

    private fun linksInMessage(m: Msg): List<String> {
        val text = StringBuilder()
        text.append(m.body).append('\n').append(richText(m))
        if (!TextUtils.isEmpty(m.replyBody)) text.append('\n').append(m.replyBody)
        return Ui.findLinks(this, text)
    }

    private fun copyLinks(links: List<String>) {
        fun put(url: String) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("link", url))
            Ui.notice(this, "链接已复制")
        }
        if (links.size <= 1) {
            put(links.first())
            return
        }
        val s = Sheet.of(this).title("复制哪个链接")
        for (url in links) {
            val shown = if (url.length > 62) url.substring(0, 62) + "…" else url
            s.item(Glyph.COPY, shown, Theme.INK) { put(url) }
        }
        s.cancelRow().show()
    }

    private fun shareTextOf(m: Msg): String {
        val base = when {
            m.kind == "image" -> "[图片]" + (if (m.body.isBlank()) "" else " " + m.body)
            m.kind == "video" -> "[视频]" + (if (m.body.isBlank()) "" else " " + m.body)
            m.kind == "audio" -> "[语音]" + (if (m.body.isBlank()) "" else " " + m.body)
            m.kind == "file" -> "[文件]" + (if (m.body.isBlank()) "" else " " + m.body)
            m.kind == "location" -> "[位置]" + (if (m.body.isBlank()) "" else " " + m.body)
            m.kind == "card" -> "[名片]" + (if (m.body.isBlank()) "" else " " + m.body)
            m.kind == "poll" -> "[投票]" + (if (m.body.isBlank()) "" else " " + m.body)
            else -> m.body
        }.trim().ifEmpty { previewOf(m) }
        return if (m.replyTo.isNotEmpty() || m.replyBody.isNotEmpty()) {
            "> " + (if (m.replySender.isBlank()) "原消息" else m.replySender) + "：" +
                replyPreviewOf(m) + "\n\n" + base
        } else base
    }

    /** 分享房间/用户链接；别的客户端和浏览器也能识别，选织语则直接定位。 */
    private fun shareSession() {
        val link = if (account.isMatrix()) {
            val user = session.extra.split(',').firstOrNull { it.startsWith("peer:") }
                ?.removePrefix("peer:")
            if (!session.isGroup() && !user.isNullOrEmpty()) "https://matrix.to/#/" + user
            else "https://matrix.to/#/" + session.peerId
        } else {
            "xmpp:" + session.peerId + (if (session.isGroup()) "?join" else "")
        }
        val name = if (session.name.isEmpty()) session.peerId else session.name
        val text = name + "\n" + link
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(i, "分享这个会话"))
    }

    private fun shareMessage(m: Msg) {
        val text = shareTextOf(m)
        val local = localFileOf(m)
        if (local != null && (m.kind == "image" || m.kind == "video" ||
                    m.kind == "audio" || m.kind == "file")
        ) {
            shareFile(local, m, text)
            return
        }
        if ((m.kind == "image" || m.kind == "video" || m.kind == "audio" || m.kind == "file") &&
            !TextUtils.isEmpty(m.mediaUrl) && !m.mediaUrl.startsWith("/") &&
            !m.mediaUrl.startsWith("file:")
        ) {
            // 远端附件先落盘再交给系统分享；不能只把需要登录的 URL 丢出去，对方打不开。
            Ui.notice(this, "正在准备分享…")
            cacheMedia(m, fileNameOf(m)) { f ->
                if (f != null) shareFile(f, m, text) else {
                    val i = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, text + (if (m.mediaUrl.isNotEmpty()) "\n" + m.mediaUrl else ""))
                    startActivity(Intent.createChooser(i, "分享这条消息"))
                }
            }
            return
        }
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(i, "分享这条消息"))
    }

    private fun shareFile(f: File, m: Msg, text: String) {
        try {
            val uri = FileProvider.getUriForFile(this, packageName + ".files", f)
            val mime = mediaMime(m, f)
            val i = Intent(Intent.ACTION_SEND)
                .setType(if (mime == "*/*") mimeOf(fileNameOf(m)) else mime)
                .putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_TEXT, text)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(i, "分享这条消息"))
        } catch (e: Exception) {
            val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            startActivity(Intent.createChooser(i, "分享这条消息"))
        }
    }

    /** 让用户只复制想复制的那一段：系统原生的文字选择、拖动手柄、复制都可用。 */
    private fun selectTextToCopy(m: Msg) {
        val tv = TextView(this)
        tv.text = m.body
        tv.textSize = 15f
        tv.setTextColor(Theme.INK)
        tv.setTextIsSelectable(true)
        tv.setPadding(Ui.dp(this, 18f), Ui.dp(this, 12f), Ui.dp(this, 18f), Ui.dp(this, 12f))
        val scroll = ScrollView(this)
        scroll.addView(tv)
        AlertDialog.Builder(this)
            .setTitle("选择要复制的文字")
            .setView(scroll)
            .setPositiveButton("复制全部") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("msg", m.body))
                Ui.notice(this, "已复制全部文字")
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    /** Matrix 用标准 matrix.to 消息链接；XMPP 没有标准消息链接，用织语自己的深链。 */
    private fun messageLink(m: Msg): String {
        if (account.isMatrix() && m.msgId.isNotEmpty()) {
            return "https://matrix.to/#/" + session.peerId + "/" + m.msgId
        }
        val q = "peer=" + Uri.encode(session.peerId) +
            "&account=" + Uri.encode(account.id) +
            (if (m.msgId.isEmpty()) "" else "&msgId=" + Uri.encode(m.msgId))
        return "weavechat://chat?" + q
    }

    private fun copyMessageLink(m: Msg) {
        val link = messageLink(m)
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("message link", link))
        Ui.notice(this, if (account.isMatrix()) "消息链接已复制，其他客户端也能打开" else "织语消息链接已复制")
    }

    /**
     * 定位未读：有未读时找第一条未读；已经全部读过时，从“上次读到的那条”
     * 往后找第一条新消息，绝不把已读消息重新当成未读。
     */
    private fun jumpToUnread() {
        val all = core.db.messages(account.id, session.peerId, 5000)
        if (all.isEmpty()) {
            Ui.notice(this, "还没有可定位的消息")
            return
        }
        val s = core.db.session(account.id, session.peerId)
        val unread = s?.unread ?: 0
        var target: Msg? = null
        if (unread > 0) {
            target = all[(all.size - unread).coerceIn(0, all.size - 1)]
        } else {
            val anchor = core.chatPrefs.readAnchor(account.id, session.peerId)
            if (anchor.isNotEmpty()) {
                val at = all.indexOfFirst { keyOf(it) == anchor || it.msgId == anchor || it.localId == anchor }
                if (at >= 0 && at < all.size - 1) target = all[at + 1]
                else if (at < 0) {
                    // 锚点消息可能被清理，按时间找它之后的第一条。
                    target = all.firstOrNull { it.ts > (s?.lastTs ?: 0L) }
                }
            }
        }
        if (target == null) {
            Ui.notice(this, "没有新的未读消息；上次读到的位置就是最新")
            return
        }
        val id = if (target.msgId.isNotEmpty()) target.msgId else target.localId
        if (adapter.data.any { keyOf(it) == keyOf(target) }) jumpToMessage(id)
        else loadAround(target.ts, id)
    }

    private fun sessionRuleLabel(): String = when (core.sessionRule(account.id, session.peerId)) {
        "mentions" -> "仅 @我"
        "none" -> "不通知"
        else -> "全部消息"
    }

    private fun sessionRuleMenu() {
        val s = Sheet.of(this).title("这个会话怎么通知")
        s.note("只影响这台手机。默认全部通知；选择“仅 @我”后，普通群消息不再弹，只有 @你、@所有人、回复你或关键词命中才提醒。")
        val cur = core.sessionRule(account.id, session.peerId)
        fun mark(v: String) = if (cur == v) " ✓" else ""
        s.item(Glyph.BELL, "全部消息" + mark("all"), Theme.INK) {
            core.setSessionRule(account.id, session.peerId, "all")
            core.setSessionMuted(account.id, session.peerId, false)
            Ui.notice(this, "已设为全部通知")
        }
        s.item(Glyph.AT, "仅 @我 / @所有人" + mark("mentions"), Theme.INK) {
            core.setSessionRule(account.id, session.peerId, "mentions")
            core.setSessionMuted(account.id, session.peerId, false)
            Ui.notice(this, "只提醒 @你 和 @所有人")
        }
        s.item(Glyph.BELL, "不通知" + mark("none"), Theme.INK) {
            core.setSessionRule(account.id, session.peerId, "none")
            Ui.notice(this, "这个会话已不通知")
        }
        s.cancelRow().show()
    }

    /**
     * 选择桥接目标。这里只做“本机在线时转发”，不假装是服务端 bridge；
     * 这样用户在织语里就能把 XMPP 和 Matrix 的会话互通。
     */
    private fun bridgeMenu() {
        val cur = BridgeStore.target(this, account.id, session.peerId)
        val sh = Sheet.of(this).title("桥接这个会话")
        sh.note(
            "选择另一个账号/会话后，这里收到的消息会自动转发过去，并在前面标「🌉 桥接」。" +
                "这是本机客户端转发：织语必须保持在线，离线期间不会补发；" +
                "真正的服务端 XMPP↔Matrix 桥接需要部署 bridge，织语没有服务器，不能冒充。"
        )
        if (cur != null) {
            sh.danger(Glyph.TRASH, "关闭当前桥接") {
                BridgeStore.clear(this, account.id, session.peerId)
                Ui.notice(this, "已关闭这个会话的桥接")
            }
        }
        val items = ArrayList<Triple<Account, Session, String>>()
        for (a in core.accounts.accounts()) {
            for (x in core.db.sessions(a.id)) {
                if (a.id == account.id && x.peerId == session.peerId) continue
                if (!x.joined) continue
                items.add(Triple(a, x, a.shortName() + " · " + (if (x.name.isEmpty()) x.peerId else x.name) +
                    " · " + (if (a.isMatrix()) "Matrix" else "XMPP")))
            }
        }
        if (items.isEmpty()) {
            sh.note("现在没有其他已加入的会话可桥接。先登录另一个协议账号，或先加入一个房间。")
        }
        for ((a, x, label) in items.take(40)) {
            sh.item(Glyph.CHAT, label, Theme.INK) {
                BridgeStore.set(this, account.id, session.peerId, a.id, x.peerId)
                Ui.notice(this, "已桥接到「" + (if (x.name.isEmpty()) x.peerId else x.name) + "」；本机在线时双向转发")
            }
        }
        sh.cancelRow().show()
    }

    private fun muteDurationMenu() {
        val s = Sheet.of(this).title("静音这个会话")
        s.note("默认不静音。静音只影响这台手机的通知，不会改变服务器状态，对方仍可正常发消息。")
        val items = listOf(
            3600_000L to "静音 1 小时",
            8 * 3600_000L to "静音 8 小时",
            24 * 3600_000L to "静音 1 天",
            7 * 24 * 3600_000L to "静音 7 天",
            -1L to "一直静音，直到手动恢复"
        )
        for ((ms, label) in items) {
            s.item(Glyph.BELL, label, Theme.INK) {
                if (ms < 0) core.setSessionMuted(account.id, session.peerId, true)
                else core.setSessionMutedUntil(account.id, session.peerId, System.currentTimeMillis() + ms)
                Ui.notice(this, label + "，已生效")
            }
        }
        s.cancelRow().show()
    }

    private fun msgMenu(m: Msg) {
        // 保证长按只出菜单，不会顺手把气泡里的链接也打开。
        Ui.suppressLinks(1600L)
        if (m.kind == "call") {
            callMenu(m)
            return
        }
        if (m.state == "redacted") {
            val rex = extraOf(m)
            val reason = rex?.optString("redactReason").orEmpty()
            val by = rex?.optString("redactedBy").orEmpty()
            val s = Sheet.of(this).title("已移除的消息")
            s.note(
                "这条消息已经被移除，正文不再显示，也不能编辑、转发或复制。" +
                    (if (by.isNotEmpty()) "\n\n操作人：" + by else "") +
                    (if (reason.isNotEmpty()) "\n移除原因：" + reason else "\n对方没有填写移除原因。")
            )
            s.danger(Glyph.TRASH, "从本机删除这条记录") {
                core.db.deleteMessage(account.id, m.id)
                reload(false)
                Ui.notice(this, "已删除这条记录")
            }
            s.cancelRow().show()
            return
        }
        val senderLabel = when {
            m.outgoing -> "你"
            TextUtils.isEmpty(m.senderName) -> m.senderId
            else -> m.senderName
        }
        val role = roleLabel(m.senderId)
        val s = Sheet.of(this).title("这条消息 · " + senderLabel + (if (role.isEmpty()) "" else "（$role）"))
        if (m.kind == "poll") {
            val pex = extraOf(m)
            val closed = pex?.optBoolean("closed", false) ?: false
            s.item(Glyph.CHAT, "回复这条投票", Theme.INK) { startReply(m) }
            if (m.outgoing && !closed && backend.supportsPolls()) {
                s.item(Glyph.CHECK, "结束这个投票", Theme.DANGER) {
                    backend.endPoll(session, m.msgId, object : ChatBackend.Callback<String> {
                        override fun onOk(value: String) {
                            runOnUiThread { Ui.notice(this@ThreadActivity, "投票已结束"); reload(false) }
                        }
                        override fun onErr(message: String) {
                            runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)) }
                        }
                    })
                }
            }
            s.item(Glyph.COPY, "复制投票内容", Theme.INK) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("poll", m.body))
                Ui.notice(this, "投票内容已复制")
            }
        } else {
            s.item(Glyph.SEND, "回复这条消息", Theme.INK) { startReply(m) }
        }
        if (backend.supportsReactions()) {
            s.item(Glyph.STAR, "表情回应", Theme.INK) { pickReaction(m) }
        }
        val favKey = m.msgId.ifEmpty { m.localId }
        val favorited = FavoriteStore.isFavorite(this, account.id, favKey)
        s.item(
            if (favorited) Glyph.TRASH else Glyph.STAR,
            if (favorited) "取消收藏" else "收藏这条消息",
            if (favorited) Theme.DANGER else Theme.ACCENT
        ) {
            val now = FavoriteStore.toggle(this, account.id, session, m,
                if (m.senderName.isEmpty()) m.senderId else m.senderName)
            Ui.notice(this, if (now) "已收藏，可在「我 → 收藏中心」查看" else "已取消收藏")
            reload(false)
        }
        s.item(Glyph.SEND, "转发这条消息", Theme.INK) { forwardSheet(listOf(m)) }
        s.item(Glyph.CHECK, "多选消息转发", Theme.INK) { pickMessagesForForward() }
        if (!m.outgoing || ("text" != m.kind && "notice" != m.kind)) {
            s.item(Glyph.EDIT, "重新编辑后发送", Theme.INK) { editAsNew(m) }
        }
        if (m.outgoing && backend.supportsEdits() && ("text" == m.kind || "notice" == m.kind)) {
            s.item(Glyph.EDIT, "编辑这条消息", Theme.INK) { editMessage(m) }
        }
        if (session.isGroup() && account.isMatrix() && backend.myPower(session.peerId) >= 50) {
            s.item(Glyph.STAR, "固定 / 取消固定到群", Theme.INK) { togglePin(m) }
        }
        val stickerExtra = try { extraOf(m) } catch (_: Exception) { null }
        if (m.kind == "image" && stickerExtra?.optBoolean("sticker", false) == true) {
            val current = stickerExtra.optString("stickerSize")
            fun setSize(v: String, label: String) {
                val ex = JSONObject(stickerExtra.toString())
                ex.put("stickerSize", v)
                if (m.msgId.isNotEmpty()) core.db.updateExtra(account.id, m.msgId, ex.toString())
                else core.db.updateExtraById(account.id, m.id, ex.toString())
                reload(false)
                Ui.notice(this, "贴纸已换成" + label)
            }
            val mark = { v: String -> if (current == v) " ✓" else "" }
            s.item(Glyph.IMAGE, "小贴纸" + mark("small"), Theme.INK) { setSize("small", "小号") }
            s.item(Glyph.IMAGE, "中贴纸" + mark("medium"), Theme.INK) { setSize("medium", "中号") }
            s.item(Glyph.IMAGE, "大贴纸" + mark("large"), Theme.INK) { setSize("large", "大号") }
        }
        if (m.kind == "image" || m.kind == "video" || m.kind == "audio" || m.kind == "file") {
            s.item(Glyph.IMAGE, "保存到手机", Theme.INK) { saveMedia(m) }
        }
        // 消息里有链接时单独给“复制链接”，不要把整段文字都塞进剪贴板。
        val links = linksInMessage(m)
        if (links.isNotEmpty()) {
            s.item(Glyph.COPY, "复制链接", Theme.INK) { copyLinks(links) }
        }
        s.item(Glyph.SEND, "分享这条消息", Theme.INK) { shareMessage(m) }
        if (m.body.isNotEmpty()) {
            s.item(Glyph.COPY, "复制文字", Theme.INK) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("msg", m.body))
                Ui.notice(this, "已复制")
            }
            if (m.kind == "text" || m.kind == "notice") {
                s.item(Glyph.EDIT, "选择文字复制", Theme.INK) { selectTextToCopy(m) }
            }
        }
        s.item(Glyph.COPY, "复制消息链接", Theme.INK) { copyMessageLink(m) }
        if (!m.outgoing && session.isGroup() && account.isMatrix() && backend.myPower(session.peerId) >= 50) {
            s.item(Glyph.TRASH, "管理员撤回这条消息", Theme.DANGER) {
                backend.deleteMessage(session, m)
                Ui.notice(this, "正在请服务器撤回…")
            }
        }
        if (m.outgoing) {
            if (account.isMatrix()) {
                s.item(Glyph.TRASH, "撤回这条消息", Theme.INK) {
                    backend.deleteMessage(session, m)
                    Ui.notice(this, "正在向服务器撤回…")
                }
            } else {
                s.item(Glyph.TRASH, "从本机删除这条消息", Theme.INK) {
                    val c = Sheet.of(this).title("XMPP 不能撤回")
                    c.note("XMPP 协议本身没有“服务器端撤回”。这里只能从这台手机删掉记录，对方仍然看得到这条消息。")
                    c.item(Glyph.TRASH, "仅从本机删除", Theme.DANGER) {
                        backend.deleteMessage(session, m)
                    }
                    c.cancelRow().show()
                }
            }
        }
        s.item(Glyph.INFO, "消息详情", Theme.INK) {
            val d = Sheet.of(this).title("消息详情")
            d.note(
                "发送者：" + (if (TextUtils.isEmpty(m.senderName)) m.senderId else m.senderName) +
                    (if (role.isEmpty()) "" else "（$role）") +
                    "\n时间：" + Fmt.fullTime(m.ts) +
                    "\n状态：" + m.state +
                    "\n事件：" + (if (TextUtils.isEmpty(m.msgId)) "仅本机" else m.msgId)
            )
            d.cancelRow().show()
        }
        s.danger(Glyph.TRASH, "从本机删除这条记录") {
            val c = Sheet.of(this).title("删除这条记录")
            c.note("只删除这台手机上的这一条消息，服务器和对方仍然看得到。")
            c.danger(Glyph.TRASH, "删除") {
                core.db.deleteMessage(account.id, m.id)
                reload(false)
                Ui.notice(this, "已删除这条记录")
            }
            c.cancelRow().show()
        }
        s.cancelRow().show()
    }


    /**
     * 通话记录是本机根据通话结果写下的记录（kind=call），不是服务器消息，
     * 因此没有“撤回”这个概念，也不该出现编辑/撤回入口。
     * 这里给它专用菜单：重新拨打、看详情、本机删除。
     */
    private fun callMenu(m: Msg) {
        val ex = try { JSONObject(m.extra ?: "{}") } catch (_: Exception) { JSONObject() }
        val video = ex.optBoolean("video", false)
        val group = ex.optBoolean("group", false)
        val incoming = ex.optBoolean("incoming", false)
        val sec = ex.optLong("duration", 0L)
        val reason = ex.optString("reason", "")
        val type = if (video) "视频通话" else "语音通话"
        val s = Sheet.of(this).title(
            if (group) "通话记录 · " + (if (TextUtils.isEmpty(session.name)) "群聊" else session.name)
            else "通话记录 · " + (if (incoming) (if (TextUtils.isEmpty(m.senderName)) "对方" else m.senderName) else "你")
        )
        s.note(
            type + " · " + (if (sec > 0) (sec / 60).toString() + ":" + String.format("%02d", sec % 60) else "未接通") +
                (if (reason.isNotEmpty() && sec <= 0) "（" + reason + "）" else "") +
                "\n这是本机根据通话结果生成的记录，服务器没有事件 ID；可以转发或删除，不能像服务器消息那样做表情回应。"
        )
        s.item(Glyph.PHONE, "重新拨打语音通话", Theme.INK) {
            CallCenter.startOutgoing(this, account, session, false)
        }
        s.item(Glyph.VIDEO, "重新拨打视频通话", Theme.INK) {
            CallCenter.startOutgoing(this, account, session, true)
        }
        s.item(Glyph.SEND, "转发这条通话记录", Theme.INK) {
            forwardSheet(listOf(m))
        }
        s.item(Glyph.INFO, "通话详情", Theme.INK) {
            val d = Sheet.of(this).title("通话详情")
            d.note(
                "类型：" + type +
                    "\n方向：" + (if (incoming) "对方打给你" else "你打给对方") +
                    "\n场景：" + (if (group) "群聊通话" else "一对一通话") +
                    "\n时长：" + (if (sec > 0) (sec / 60).toString() + " 分 " + (sec % 60) + " 秒" else "未接通") +
                    "\n结果：" + (if (reason.isEmpty()) "已结束" else reason) +
                    "\n时间：" + Fmt.fullTime(m.ts) +
                    "\n说明：这是本机根据通话结果生成的记录，不是服务器消息，所以不能撤回；只能从本机删除。"
            )
            d.cancelRow().show()
        }
        s.danger(Glyph.TRASH, "从本机删除这条通话记录") {
            core.db.deleteMessage(account.id, m.id)
            reload(false)
            Ui.notice(this, "已删除通话记录")
        }
        s.cancelRow().show()
    }

    /** 多选最近的消息，再选择转发目标。所有选择都是真实消息，不做占位。 */
    private fun pickMessagesForForward() {
        val all = core.db.messages(account.id, session.peerId, 200)
        if (all.isEmpty()) {
            Ui.notice(this, "这个会话还没有可转发的消息")
            return
        }
        val sheet = Sheet.of(this).title("选择要转发的消息")
        val box = Ui.col(this)
        val picked = LinkedHashSet<Long>()
        val views = ArrayList<Pair<Msg, TextView>>()
        for (m in all.reversed()) {
            val row = Ui.row(this)
            row.setPadding(Ui.dp(this, 14f), Ui.dp(this, 8f), Ui.dp(this, 14f), Ui.dp(this, 8f))
            val mark = Ui.text(this, "○", 18f, Theme.SUB)
            row.addView(mark, LinearLayout.LayoutParams(Ui.dp(this, 26f), ViewGroup.LayoutParams.WRAP_CONTENT))
            val col = Ui.col(this)
            val kind = when (m.kind) {
                "image" -> "图片"; "video" -> "视频"; "audio" -> "语音"; "file" -> "文件"; "poll" -> "投票"
                else -> if (m.outgoing) "我" else (m.senderName.ifEmpty { "对方" })
            }
            val t = Ui.text(this, "[" + kind + "] " + previewOf(m), 12f, Theme.INK)
            t.maxLines = 2
            col.addView(t)
            col.addView(Ui.mono(this, Fmt.chatTime(m.ts), 9f, Theme.SUB))
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            Ui.tap(row) {
                if (picked.contains(m.id)) picked.remove(m.id) else picked.add(m.id)
                mark.text = if (picked.contains(m.id)) "●" else "○"
                mark.setTextColor(if (picked.contains(m.id)) Theme.ACCENT else Theme.SUB)
            }
            views.add(m to mark)
            sheet.custom(row)
        }
        val go = Ui.primary(this, "下一步（已选 0 条）", Runnable {
            if (picked.isEmpty()) {
                Ui.notice(this, "先勾选要转发的消息")
                return@Runnable
            }
            val chosen = all.filter { picked.contains(it.id) }
            sheet.dismiss()
            forwardSheet(chosen)
        })
        sheet.footer(go, "取消")
        // 行内的圆点已经能看出勾选状态；按钮文字用定时器更新，避免再去改 Sheet 的内部结构。
        val tick = object : Runnable {
            override fun run() {
                go.text = "下一步（已选 " + picked.size + " 条）"
                if (go.isAttachedToWindow) go.postDelayed(this, 300)
            }
        }
        sheet.show()
        go.post(tick)
    }

    private fun forwardSheet(msgs: List<Msg>) {
        val targets = core.db.sessions(account.id).filter { it.joined }
        if (targets.isEmpty()) {
            Ui.notice(this, "还没有可以转发的会话")
            return
        }
        val sheet = Sheet.of(this).title("转发 " + msgs.size + " 条消息")
        val picked = LinkedHashSet<String>()
        for (t in targets) {
            val row = Ui.row(this)
            row.setPadding(Ui.dp(this, 14f), Ui.dp(this, 9f), Ui.dp(this, 14f), Ui.dp(this, 9f))
            val mark = Ui.text(this, "○", 18f, Theme.SUB)
            row.addView(mark, LinearLayout.LayoutParams(Ui.dp(this, 26f), ViewGroup.LayoutParams.WRAP_CONTENT))
            val av = Ui.Avatar(this)
            row.addView(av, LinearLayout.LayoutParams(Ui.dp(this, 38f), Ui.dp(this, 38f)))
            avatarInto(av, t.name, t.avatar)
            val col = Ui.col(this)
            val clp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            clp.leftMargin = Ui.dp(this, 10f)
            col.addView(Ui.title(this, if (t.name.isEmpty()) t.peerId else t.name, 13f, Theme.INK))
            val tid = Ui.mono(this, t.peerId, 9f, Theme.SUB)
            tid.maxLines = 2
            col.addView(tid)
            val isCurrent = t.peerId == session.peerId
            col.addView(Ui.mono(
                this,
                (if (t.isGroup()) "群聊/房间" else "私聊") + if (isCurrent) " · 当前会话" else "",
                9f,
                if (isCurrent) Theme.ACCENT else Theme.SUB
            ))
            row.addView(col, clp)
            Ui.tap(row) {
                if (picked.contains(t.peerId)) picked.remove(t.peerId) else picked.add(t.peerId)
                mark.text = if (picked.contains(t.peerId)) "●" else "○"
                mark.setTextColor(if (picked.contains(t.peerId)) Theme.ACCENT else Theme.SUB)
            }
            sheet.custom(row)
        }
        val go = Ui.primary(this, "转发给 0 个会话", Runnable {
            if (picked.isEmpty()) {
                Ui.notice(this, "先选择转发目标")
                return@Runnable
            }
            val selected = targets.filter { picked.contains(it.peerId) }
            sheet.dismiss()
            doForward(msgs, selected)
        })
        sheet.footer(go, "取消")
        val tick = object : Runnable {
            override fun run() {
                go.text = "转发给 " + picked.size + " 个会话"
                if (go.isAttachedToWindow) go.postDelayed(this, 300)
            }
        }
        sheet.show()
        go.post(tick)
    }

    private fun doForward(msgs: List<Msg>, targets: List<Session>) {
        Ui.notice(this, "正在转发…")
        Thread {
            var ok = 0
            var bad = 0
            for (t in targets) {
                for (m in msgs) {
                    try {
                        forwardOne(t, m)
                        ok++
                    } catch (_: Exception) {
                        bad++
                    }
                }
            }
            runOnUiThread {
                if (!isFinishing) {
                    if (bad == 0) Ui.notice(this, "已转发 " + ok + " 条")
                    else Ui.notice(this, "转发完成 " + ok + " 条，失败 " + bad + " 条")
                }
            }
        }.start()
    }

    private fun forwardOne(t: Session, m: Msg) {
        when (m.kind) {
            "image" -> cacheMedia(m, "forward.jpg") { f ->
                if (f != null) core.sendImage(account, t, Uri.fromFile(f), mediaMime(m, f), "")
            }
            "video" -> cacheMedia(m, "forward.mp4") { f ->
                if (f != null) core.sendVideo(account, t, Uri.fromFile(f), if (m.body.isEmpty()) "视频" else m.body, "")
            }
            "audio" -> cacheMedia(m, "forward.m4a") { f ->
                if (f != null) core.sendAudio(account, t, Uri.fromFile(f), "语音消息")
            }
            "file" -> cacheMedia(m, if (m.body.isEmpty()) "附件" else m.body) { f ->
                if (f != null) core.sendFile(account, t, Uri.fromFile(f), if (m.body.isEmpty()) "附件" else m.body)
            }
            "poll" -> core.sendText(account, t, "【投票】" + m.body)
            else -> core.sendText(account, t, m.body)
        }
    }

    private fun editAsNew(m: Msg) {
        if (TextUtils.isEmpty(m.body)) {
            Ui.notice(this, "这条消息没有可编辑的文字")
            return
        }
        input.setText(m.body)
        input.setSelection(input.text.length)
        input.requestFocus()
        Ui.notice(this, "内容已放进输入框；修改后点发送会作为新消息发出")
    }

    private fun pickReaction(m: Msg) {
        val s = Sheet.of(this).title("回应这条消息")
        s.note("可以搜索表情或符号；点一个就发送，再点一次已经回应的表情可以取消。")
        val search = Ui.field(this, "搜索表情", "例如：开心、星星、猫、✅")
        s.custom(search.box)
        val grid = Ui.col(this)
        s.custom(grid)
        fun send(e: String) {
            if (e.isEmpty()) return
            s.dismiss()
            backend.sendReaction(session, m.msgId, e, object : ChatBackend.Callback<String> {
                override fun onOk(value: String) {
                    runOnUiThread { reload(false) }
                }

                override fun onErr(message: String) {
                    runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)) }
                }
            })
        }
        fun render(query: String) {
            grid.removeAllViews()
            val items = if (query.trim().isEmpty()) {
                EmojiCatalog.all.filter { !it.sticker }
            } else {
                EmojiCatalog.search(query).filter { !it.sticker }
            }
            if (items.isEmpty()) {
                val empty = Ui.text(this, "没有匹配的表情", 12f, Theme.SUB)
                empty.gravity = Gravity.CENTER
                empty.setPadding(0, Ui.dp(this, 18f), 0, Ui.dp(this, 18f))
                grid.addView(empty)
                return
            }
            var i = 0
            while (i < items.size) {
                val row = Ui.row(this)
                row.setPadding(Ui.dp(this, 10f), Ui.dp(this, 2f), Ui.dp(this, 10f), Ui.dp(this, 2f))
                var c = 0
                while (c < 6 && i < items.size) {
                    val item = items[i++]
                    val cell = Ui.text(this, item.glyph, 23f, Theme.INK)
                    cell.gravity = Gravity.CENTER
                    cell.setOnClickListener { send(item.glyph) }
                    row.addView(cell, LinearLayout.LayoutParams(0, Ui.dp(this, 46f), 1f))
                    c++
                }
                grid.addView(row)
            }
        }
        render("")
        search.edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                render(s?.toString().orEmpty())
            }
        })
        val f = Ui.field(this, "其他表情", "用输入法打任意 emoji，比如 🥳")
        s.custom(f.box)
        s.itemKeepOpen(Glyph.SEND, "发送这个表情", Theme.INK) {
            val e = f.value().trim()
            if (e.isEmpty()) {
                Ui.notice(this, "先输入一个表情")
            } else {
                send(e)
            }
        }
        s.cancelRow().show()
    }

    private fun editMessage(m: Msg) {
        val s = Sheet.of(this).title("编辑消息")
        val f = Ui.field(this, "新内容", "输入修改后的文字")
        f.setText(m.body)
        s.custom(f.box)
        val btn = Ui.primary(this, "保存修改", Runnable {
            val text = f.value()
            if (text.isEmpty()) {
                Ui.notice(this, "内容不能为空")
                return@Runnable
            }
            s.dismiss()
            backend.sendEdit(session, m.msgId, text, object : ChatBackend.Callback<String> {
                override fun onOk(value: String) { runOnUiThread { reload(false) } }
                override fun onErr(message: String) { runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)) } }
            })
        })
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 48f))
        lp.leftMargin = Ui.dp(this, 18f)
        lp.rightMargin = Ui.dp(this, 18f)
        lp.topMargin = Ui.dp(this, 8f)
        s.custom(btn)
        s.cancelRow().show()
    }

    /** 看大图：双指缩放、拖动、双击放大；动态 WebP/GIF 在查看器里继续播放。 */
    @android.annotation.SuppressLint("NewApi")
    private fun showImage(m: Msg) {
        // 同一会话里的图片按列表顺序排好，左右滑就能看上一张/下一张。
        val images = adapter.data.filter { it.kind == "image" }
        val at = images.indexOfFirst { keyOf(it) == keyOf(m) }
        val holder = FrameLayout(this)
        holder.setBackgroundColor(0xFF000000.toInt())
        val zoom = ZoomImageView(this)
        zoom.tag = "zoomImage"
        holder.addView(
            zoom,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        val progress = Ui.text(this, "正在打开…", 13f, 0xCCFFFFFF.toInt())
        progress.gravity = Gravity.CENTER
        holder.addView(progress, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))
        val root = findViewById<ViewGroup>(android.R.id.content)
        root.addView(
            holder,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        val close = Ui.text(this, "关闭", 14f, 0xFFFFFFFF.toInt())
        close.setPadding(Ui.dp(this, 14f), Ui.dp(this, 16f), Ui.dp(this, 14f), Ui.dp(this, 16f))
        holder.addView(close, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START
        ))
        close.setOnClickListener { closeImageOverlay(root, holder) }
        zoom.onSwipe = { dir ->
            if (at < 0) {
                Ui.notice(this, "这个会话里没有可切换的图片")
            } else {
                val ni = at + dir
                if (ni < 0 || ni >= images.size) {
                    Ui.notice(this, if (dir < 0) "已经是第一张" else "已经是最后一张")
                } else {
                    closeImageOverlay(root, holder)
                    showImage(images[ni])
                }
            }
        }
        val save = Ui.text(this, "保存", 14f, 0xFFFFFFFF.toInt())
        save.setPadding(Ui.dp(this, 14f), Ui.dp(this, 16f), Ui.dp(this, 14f), Ui.dp(this, 16f))
        holder.addView(save, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END
        ))
        save.setOnClickListener { saveMedia(m) }
        val hint = Ui.text(
            this,
            (if (at >= 0) (at + 1).toString() + "/" + images.size + " · " else "") +
                "左右滑切换 · 双指缩放 · 双击放大",
            11f, 0x99FFFFFF.toInt()
        )
        hint.gravity = Gravity.CENTER
        hint.setPadding(0, Ui.dp(this, 10f), 0, Ui.dp(this, 16f))
        holder.addView(hint, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        ))

        val url = if (!TextUtils.isEmpty(m.localPath)) m.localPath else m.mediaUrl
        val local = !TextUtils.isEmpty(m.localPath) && File(m.localPath).exists()
        val animatedHint = try {
            org.json.JSONObject(m.extra).optBoolean("animated", false)
        } catch (_: Exception) { false }
        val animatedFile = animatedHint ||
            (local && (m.localPath.endsWith(".webp", true) || m.localPath.endsWith(".gif", true)))
        if (local) {
            Thread {
                var d: android.graphics.drawable.Drawable? = null
                var owned: Bitmap? = null
                try {
                    if (animatedFile && Build.VERSION.SDK_INT >= 28) {
                        d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(File(m.localPath)))
                    }
                    if (d == null) {
                        owned = decodeViewerBitmap(m.localPath)
                        if (owned != null) d = android.graphics.drawable.BitmapDrawable(resources, owned)
                    }
                } catch (_: Throwable) {
                }
                val result = d
                runOnUiThread {
                    if (holder.parent == null || isFinishing) return@runOnUiThread
                    progress.visibility = View.GONE
                    if (result == null) {
                        Ui.notice(this@ThreadActivity, "图片打开失败")
                        return@runOnUiThread
                    }
                    if (result is android.graphics.drawable.AnimatedImageDrawable) {
                        result.repeatCount = android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE
                        result.start()
                    }
                    zoom.showDrawable(result)
                    if (result is android.graphics.drawable.AnimatedImageDrawable) result.start()
                }
            }.start()
        } else if (animatedFile && Build.VERSION.SDK_INT >= 28) {
            // 远程动态贴纸/GIF 不能只拿 ImageCache 的首帧 Bitmap，要原始字节重新解码。
            Thread {
                val raw = ImageCache.get(this).bytes(account.id, url)
                var d: android.graphics.drawable.Drawable? = null
                if (raw != null) {
                    try {
                        d = ImageDecoder.decodeDrawable(
                            ImageDecoder.createSource(java.nio.ByteBuffer.wrap(raw))
                        )
                    } catch (_: Throwable) {
                    }
                }
                val result = d
                runOnUiThread {
                    if (holder.parent == null || isFinishing) return@runOnUiThread
                    progress.visibility = View.GONE
                    if (result != null) {
                        zoom.showDrawable(result)
                        if (result is android.graphics.drawable.AnimatedImageDrawable) {
                            result.repeatCount = android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE
                            result.start()
                        }
                    } else {
                        ImageCache.get(this@ThreadActivity).load(account.id, url) { b ->
                            if (holder.parent == null || isFinishing) return@load
                            if (b != null) zoom.showDrawable(android.graphics.drawable.BitmapDrawable(resources, b))
                            else Ui.notice(this@ThreadActivity, "图片下载失败，请重试")
                        }
                    }
                }
            }.start()
        } else {
            val cached = ImageCache.get(this).peek(url)
            if (cached != null) {
                progress.visibility = View.GONE
                zoom.showDrawable(android.graphics.drawable.BitmapDrawable(resources, cached))
            } else {
                ImageCache.get(this).load(account.id, url) { b ->
                    if (holder.parent == null || isFinishing) return@load
                    progress.visibility = View.GONE
                    if (b != null) zoom.showDrawable(android.graphics.drawable.BitmapDrawable(resources, b))
                    else Ui.notice(this@ThreadActivity, "图片下载失败，请重试")
                }
            }
        }
        holder.tag = "imageOverlay"
    }

    /** 查看器单独解一张大图；不用聊天缩略图的 1280 上限，放大后仍然清楚。 */
    private fun decodeViewerBitmap(path: String): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options()
            bounds.inJustDecodeBounds = true
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2600) sample *= 2
            val o = BitmapFactory.Options()
            o.inSampleSize = sample
            o.inPreferredConfig = Bitmap.Config.ARGB_8888
            BitmapFactory.decodeFile(path, o)
        } catch (_: Throwable) {
            null
        }
    }

    private fun closeImageOverlay(root: ViewGroup, holder: View) {
        (holder.findViewWithTag<View>("zoomImage") as? ZoomImageView)?.showDrawable(null)
        root.removeView(holder)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("fromCall", false)) fromCall = true
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val root = findViewById<ViewGroup>(android.R.id.content)
        val voice = root.findViewWithTag<View>("voiceOverlay")
        if (voice != null) {
            // 返回键先收起录音/试听条，不能让人正试听时一下退回首页。
            cancelVoice()
            return
        }
        val overlay = root.findViewWithTag<View>("imageOverlay")
            ?: root.findViewWithTag<View>("audioOverlay")
            ?: root.findViewWithTag<View>("videoOverlay")
        if (overlay != null) {
            // 返回键关掉图片/语音/视频层时，先停掉正在播放的声音和视频；
            // 否则画面没了，声音还在后台响，或者 MediaPlayer 一直占着。
            if (overlay.tag == "audioOverlay") stopOverlayAudio()
            if (overlay.tag == "videoOverlay") stopVideoIn(overlay)
            if (overlay.tag == "imageOverlay") {
                (overlay.findViewWithTag<View>("zoomImage") as? ZoomImageView)?.showDrawable(null)
            }
            releaseInlineAudio()
            root.removeView(overlay)
            return
        }
        // 表情面板是输入栏的一部分，不是新页面：返回键先收面板，仍停留在当前聊天。
        // 以前直接走到 goBack()，用户点返回会被丢回消息列表。
        if (emojiPanelOpen) {
            toggleEmojiPanel(false)
            return
        }
        if (Sheet.closeTop(this)) return
        goBack()
    }

    private fun stopOverlayAudio() {
        try { audioPlayer?.stop() } catch (_: Exception) {}
        try { audioPlayer?.release() } catch (_: Exception) {}
        audioPlayer = null
    }

    private fun stopVideoIn(v: View) {
        if (v.tag == "videoOverlay") {
            try {
                videoPlayer?.stop()
                videoPlayer?.release()
            } catch (_: Exception) {}
            videoPlayer = null
            return
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) stopVideoIn(v.getChildAt(i))
        }
    }

    /**
     * 从通知点进来时，ThreadActivity 可能是整个任务栈的根。
     * 这时 finish() 会直接把人丢到桌面，必须先补一个首页，再结束当前页。
     */
    private fun goBack() {
        // 通话页 -> 聊天页 -> 返回：必须是首页，而不是又回到通话页。
        // 通话本身继续，首页会有“通话中”横幅，点一下还能回到通话。
        if (fromCall && CallCenter.current != null && !CallCenter.current!!.ended) {
            try {
                // 用 REORDER 而不是 CLEAR_TOP：首页本来就在通话页下面，
                // CLEAR_TOP 会把通话页一起结束，正在进行的通话会被误挂断。
                val i = Intent(this, InboxActivity::class.java)
                i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                startActivity(i)
            } catch (_: Exception) {
            }
            finish()
            overridePendingTransition(0, 0)
            return
        }
        if (!isFinishing && isTaskRoot) {
            try {
                val i = Intent(this, InboxActivity::class.java)
                i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                startActivity(i)
            } catch (_: Exception) {
            }
            finish()
            overridePendingTransition(0, 0)
            return
        }
        // 直接 finish，不走 super.onBackPressed 的 Fragment/预测返回分发；
        // 返回是最高频操作，少一层分发就少一帧卡顿。
        finish()
        overridePendingTransition(0, 0)
    }

    // ---------------- 列表 ----------------

    private inner class Adapter : RecyclerView.Adapter<H>() {
        val data: MutableList<Msg> = ArrayList()

        init {
            setHasStableIds(true)
        }

        override fun getItemId(pos: Int): Long {
            if (pos < 0 || pos >= data.size) return RecyclerView.NO_ID
            val m = data[pos]
            if (m.id != 0L) return m.id
            var h = m.ts
            h = h * 31 + m.msgId.hashCode()
            h = h * 31 + m.localId.hashCode()
            return h
        }

        fun set(d: List<Msg>) {
            data.clear()
            data.addAll(d)
            notifyDataSetChanged()
        }

        fun append(more: List<Msg>) {
            if (more.isEmpty()) return
            val from = data.size
            data.addAll(more)
            notifyItemRangeInserted(from, more.size)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): H = H()

        override fun onBindViewHolder(h: H, pos: Int) {
            if (pos < 0 || pos >= data.size) return
            h.bind(data[pos], pos)
        }

        override fun getItemCount(): Int = data.size
    }

    private inner class H : RecyclerView.ViewHolder(Ui.col(this@ThreadActivity)) {
        val wrap: LinearLayout
        val dayRow: LinearLayout
        val row: LinearLayout
        val content: LinearLayout
        val readRow: LinearLayout
        val day: TextView
        val sender: TextView
        val body: TextView
        val meta: TextView
        val quote: TextView
        val image: ImageView
        val mediaBox: FrameLayout
        val play: TextView
        val audioBox: LinearLayout
        val audioPlay: TextView
        val audioSeek: android.widget.SeekBar
        val audioTime: TextView
        val fileBox: LinearLayout
        val locationBox: LinearLayout
        val locationMap: ImageView
        val locationTitle: TextView
        val locationMeta: TextView
        val locationStop: TextView
        val locationOpen: TextView
        val locationExt: TextView
        val caption: TextView
        val extraBox: LinearLayout
        val av: Ui.Avatar
        val avOut: Ui.Avatar

        init {
            wrap = itemView as LinearLayout
            wrap.orientation = LinearLayout.VERTICAL
            val lp = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(Ui.dp(this@ThreadActivity, 14f), 0, Ui.dp(this@ThreadActivity, 14f), 0)
            wrap.layoutParams = lp

            dayRow = LinearLayout(this@ThreadActivity)
            dayRow.orientation = LinearLayout.HORIZONTAL
            dayRow.gravity = Gravity.CENTER
            dayRow.setPadding(0, Ui.dp(this@ThreadActivity, 14f), 0, Ui.dp(this@ThreadActivity, 12f))
            day = Ui.mono(this@ThreadActivity, "", 9.5f, Theme.INK)
            day.setPadding(
                Ui.dp(this@ThreadActivity, 10f), Ui.dp(this@ThreadActivity, 4f),
                Ui.dp(this@ThreadActivity, 10f), Ui.dp(this@ThreadActivity, 4f)
            )
            day.background = Theme.panel(this@ThreadActivity, Theme.SURF, Theme.LINE, 8f, 1.3f, 0f)
            dayRow.addView(
                day,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            wrap.addView(
                dayRow,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )

            row = Ui.row(this@ThreadActivity)
            row.gravity = Gravity.TOP
            wrap.addView(
                row,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )

            av = Ui.Avatar(this@ThreadActivity)
            val alp = LinearLayout.LayoutParams(
                Ui.dp(this@ThreadActivity, 30f),
                Ui.dp(this@ThreadActivity, 30f)
            )
            alp.rightMargin = Ui.dp(this@ThreadActivity, 8f)
            alp.topMargin = Ui.dp(this@ThreadActivity, 2f)
            row.addView(av, alp)

            content = Ui.col(this@ThreadActivity)
            row.addView(
                content,
                LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f
                )
            )

            avOut = Ui.Avatar(this@ThreadActivity)
            val olp = LinearLayout.LayoutParams(
                Ui.dp(this@ThreadActivity, 30f),
                Ui.dp(this@ThreadActivity, 30f)
            )
            olp.leftMargin = Ui.dp(this@ThreadActivity, 8f)
            olp.topMargin = Ui.dp(this@ThreadActivity, 2f)
            row.addView(avOut, olp)

            sender = Ui.text(this@ThreadActivity, "", 11f, Theme.SUB)
            sender.typeface = Theme.BOLD
            sender.setPadding(
                0, Ui.dp(this@ThreadActivity, 1f),
                0, Ui.dp(this@ThreadActivity, 4f)
            )
            content.addView(
                sender,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )

            quote = Ui.text(this@ThreadActivity, "", 11.5f, Theme.SUB)
            quote.setPadding(
                Ui.dp(this@ThreadActivity, 9f), Ui.dp(this@ThreadActivity, 6f),
                Ui.dp(this@ThreadActivity, 9f), Ui.dp(this@ThreadActivity, 6f)
            )
            quote.background = Theme.panel(this@ThreadActivity, Theme.ACCENT_SOFT, Theme.LINE, 8f, 1f, 0f)
            quote.maxWidth = (resources.displayMetrics.widthPixels * 0.68f).toInt()
            val qlp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            qlp.gravity = Gravity.START
            qlp.bottomMargin = Ui.dp(this@ThreadActivity, 3f)
            content.addView(quote, qlp)

            body = Ui.text(this@ThreadActivity, "", 14.5f, Theme.INK)
            body.setLineSpacing(Ui.dp(this@ThreadActivity, 3.5f).toFloat(), 1f)
            body.setPadding(
                Ui.dp(this@ThreadActivity, 13f), Ui.dp(this@ThreadActivity, 10f),
                Ui.dp(this@ThreadActivity, 13f), Ui.dp(this@ThreadActivity, 10f)
            )
            body.maxWidth = (resources.displayMetrics.widthPixels * 0.72f).toInt()
            val blp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            blp.gravity = Gravity.START
            body.gravity = Gravity.START
            content.addView(body, blp)

            image = ImageView(this@ThreadActivity)
            image.adjustViewBounds = true
            // 按原图比例完整显示，绝不裁切成统一宽度/高度。
            image.scaleType = ImageView.ScaleType.FIT_CENTER
            image.maxWidth = (resources.displayMetrics.widthPixels * 0.48f).toInt()
            image.maxHeight = Ui.dp(this@ThreadActivity, 190f)
            image.setPadding(
                Ui.dp(this@ThreadActivity, 3f), Ui.dp(this@ThreadActivity, 3f),
                Ui.dp(this@ThreadActivity, 3f), Ui.dp(this@ThreadActivity, 3f)
            )
            mediaBox = FrameLayout(this@ThreadActivity)
            val flp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            flp.gravity = Gravity.START
            content.addView(mediaBox, flp)
            val ilp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            ilp.gravity = Gravity.START
            mediaBox.addView(image, ilp)

            play = TextView(this@ThreadActivity)
            play.text = "▶"
            play.gravity = Gravity.CENTER
            play.setTextColor(Theme.BG)
            play.textSize = 18f
            play.typeface = Theme.BOLD
            play.background = Theme.panel(this@ThreadActivity, Theme.ACCENT, Theme.LINE, 26f, 1.5f, 3f)
            play.isClickable = false
            play.visibility = View.GONE
            val plp = FrameLayout.LayoutParams(Ui.dp(this@ThreadActivity, 46f), Ui.dp(this@ThreadActivity, 46f))
            plp.gravity = Gravity.CENTER
            mediaBox.addView(play, plp)

            caption = Ui.text(this@ThreadActivity, "", 12.5f, Theme.SUB)
            caption.setPadding(
                Ui.dp(this@ThreadActivity, 5f), Ui.dp(this@ThreadActivity, 3f),
                Ui.dp(this@ThreadActivity, 5f), 0
            )
            caption.maxWidth = (resources.displayMetrics.widthPixels * 0.72f).toInt()
            val clp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            clp.gravity = Gravity.START
            content.addView(caption, clp)

            audioBox = LinearLayout(this@ThreadActivity)
            audioBox.orientation = LinearLayout.HORIZONTAL
            audioBox.gravity = Gravity.CENTER_VERTICAL
            audioBox.setPadding(
                Ui.dp(this@ThreadActivity, 9f), Ui.dp(this@ThreadActivity, 8f),
                Ui.dp(this@ThreadActivity, 10f), Ui.dp(this@ThreadActivity, 8f)
            )
            audioBox.background = Theme.panel(this@ThreadActivity, Theme.SURF, Theme.LINE, 14f, 1.4f, 3f)
            audioBox.visibility = View.GONE
            audioPlay = Ui.text(this@ThreadActivity, "▶", 16f, Theme.ON_ACCENT)
            audioPlay.gravity = Gravity.CENTER
            audioPlay.typeface = Theme.BLACK
            audioPlay.background = Theme.panel(this@ThreadActivity, Theme.ACCENT, Theme.LINE, 18f, 1.2f, 1.5f)
            audioBox.addView(audioPlay, LinearLayout.LayoutParams(Ui.dp(this@ThreadActivity, 36f), Ui.dp(this@ThreadActivity, 36f)))
            val audioCol = Ui.col(this@ThreadActivity)
            val audioColLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            audioColLp.leftMargin = Ui.dp(this@ThreadActivity, 9f)
            audioBox.addView(audioCol, audioColLp)
            audioSeek = android.widget.SeekBar(this@ThreadActivity)
            audioSeek.max = 1000
            audioSeek.progress = 0
            audioCol.addView(audioSeek, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this@ThreadActivity, 24f)))
            audioTime = Ui.mono(this@ThreadActivity, "语音", 9.5f, Theme.SUB)
            audioCol.addView(audioTime)
            content.addView(audioBox, LinearLayout.LayoutParams(
                minOf((resources.displayMetrics.widthPixels * 0.72f).toInt(), Ui.dp(this@ThreadActivity, 280f)),
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))

            fileBox = LinearLayout(this@ThreadActivity)
            fileBox.orientation = LinearLayout.VERTICAL
            fileBox.setPadding(
                Ui.dp(this@ThreadActivity, 12f), Ui.dp(this@ThreadActivity, 10f),
                Ui.dp(this@ThreadActivity, 12f), Ui.dp(this@ThreadActivity, 10f)
            )
            fileBox.background = Theme.panel(this@ThreadActivity, Theme.SURF, Theme.LINE, 14f, 1.4f, 3f)
            fileBox.visibility = View.GONE
            content.addView(fileBox, LinearLayout.LayoutParams(
                minOf((resources.displayMetrics.widthPixels * 0.72f).toInt(), Ui.dp(this@ThreadActivity, 290f)),
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))

            locationBox = LinearLayout(this@ThreadActivity)
            locationBox.orientation = LinearLayout.VERTICAL
            locationBox.setPadding(
                Ui.dp(this@ThreadActivity, 4f), Ui.dp(this@ThreadActivity, 4f),
                Ui.dp(this@ThreadActivity, 4f), Ui.dp(this@ThreadActivity, 6f)
            )
            locationBox.background = Theme.panel(this@ThreadActivity, Theme.SURF, Theme.LINE, 14f, 1.4f, 3f)
            locationBox.visibility = View.GONE
            locationMap = ImageView(this@ThreadActivity)
            locationMap.scaleType = ImageView.ScaleType.CENTER_CROP
            locationMap.background = Theme.panel(this@ThreadActivity, Theme.BG, Theme.LINE, 10f, 1f, 0f)
            locationBox.addView(
                locationMap,
                LinearLayout.LayoutParams(
                    minOf((resources.displayMetrics.widthPixels * 0.64f).toInt(), Ui.dp(this@ThreadActivity, 248f)),
                    Ui.dp(this@ThreadActivity, 132f)
                )
            )
            locationTitle = Ui.title(this@ThreadActivity, "位置", 12.5f, Theme.INK)
            locationTitle.maxLines = 2
            locationTitle.ellipsize = TextUtils.TruncateAt.END
            locationTitle.setPadding(Ui.dp(this@ThreadActivity, 8f), Ui.dp(this@ThreadActivity, 6f), Ui.dp(this@ThreadActivity, 8f), 0)
            locationBox.addView(locationTitle)
            locationMeta = Ui.mono(this@ThreadActivity, "", 9f, Theme.SUB)
            locationMeta.maxLines = 1
            locationMeta.ellipsize = TextUtils.TruncateAt.END
            locationMeta.setPadding(Ui.dp(this@ThreadActivity, 8f), Ui.dp(this@ThreadActivity, 2f), Ui.dp(this@ThreadActivity, 8f), 0)
            locationBox.addView(locationMeta)
            val locActions = Ui.row(this@ThreadActivity)
            locActions.setPadding(Ui.dp(this@ThreadActivity, 8f), Ui.dp(this@ThreadActivity, 5f), Ui.dp(this@ThreadActivity, 8f), 0)
            val openMap = Ui.text(this@ThreadActivity, "查看地图", 10.5f, Theme.ACCENT)
            openMap.setPadding(0, Ui.dp(this@ThreadActivity, 4f), Ui.dp(this@ThreadActivity, 12f), Ui.dp(this@ThreadActivity, 2f))
            locationOpen = openMap
            locActions.addView(openMap)
            val extMap = Ui.text(this@ThreadActivity, "外部地图", 10.5f, Theme.SUB)
            extMap.setPadding(0, Ui.dp(this@ThreadActivity, 4f), Ui.dp(this@ThreadActivity, 12f), Ui.dp(this@ThreadActivity, 2f))
            locationExt = extMap
            locActions.addView(extMap)
            locationStop = Ui.text(this@ThreadActivity, "停止共享", 10.5f, Theme.DANGER)
            locationStop.setPadding(0, Ui.dp(this@ThreadActivity, 4f), 0, Ui.dp(this@ThreadActivity, 2f))
            locationStop.visibility = View.GONE
            locActions.addView(locationStop)
            locationBox.addView(locActions)
            content.addView(locationBox, LinearLayout.LayoutParams(
                minOf((resources.displayMetrics.widthPixels * 0.72f).toInt(), Ui.dp(this@ThreadActivity, 264f)),
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))

            extraBox = LinearLayout(this@ThreadActivity)
            extraBox.orientation = LinearLayout.VERTICAL
            extraBox.setPadding(0, Ui.dp(this@ThreadActivity, 4f), 0, 0)
            content.addView(
                extraBox,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )

            readRow = LinearLayout(this@ThreadActivity)
            readRow.orientation = LinearLayout.HORIZONTAL
            readRow.gravity = Gravity.CENTER_VERTICAL
            readRow.setPadding(Ui.dp(this@ThreadActivity, 4f), Ui.dp(this@ThreadActivity, 4f), 0, 0)
            content.addView(
                readRow,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )

            meta = Ui.mono(this@ThreadActivity, "", 9f, Theme.SUB)
            meta.maxWidth = (resources.displayMetrics.widthPixels * 0.72f).toInt()
            meta.setPadding(
                Ui.dp(this@ThreadActivity, 6f), Ui.dp(this@ThreadActivity, 3f),
                Ui.dp(this@ThreadActivity, 6f), 0
            )
            content.addView(
                meta,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }

        fun bind(m: Msg, pos: Int) {
            // 房间事件是时间线，不是“我说的话”：即使操作者是自己，也画在左侧，
            // 并显示被操作/执行操作那个人的头像，点开就是完整用户卡。
            val noticeExtra = extraOf(m)
            val isGroupEvent = m.kind == "notice" && noticeExtra?.optBoolean("groupEvent") == true
            val out = if (isGroupEvent) false else (m.outgoing || account.userId == m.senderId)
            val privStyle = privateRoomStyle()
            val noticeTargetId = if (isGroupEvent)
                noticeExtra?.optString("eventUserId").orEmpty().ifEmpty { m.senderId } else ""
            val noticeTargetName = if (noticeTargetId.isNotEmpty())
                (noticeExtra?.optString("eventName").orEmpty().ifEmpty {
                    if (noticeTargetId == m.senderId) m.senderName else noticeTargetId
                }) else ""
            val bubble = Appearance.effectiveBubble(core.chatPrefs, account.id, session.peerId)
            val hl = !highlightKey.isNullOrEmpty() &&
                (m.msgId == highlightKey || m.localId == highlightKey)
            // 搜索/通知跳转的定位高亮只铺一层很淡的底色，不画红色描边。
            // 之前用 1.4dp 的 ACCENT 描边，图片/语音加载时看起来像气泡外冒出一条红线。
            row.background = if (hl) Theme.panel(
                this@ThreadActivity, Theme.alpha(Theme.ACCENT, 0.10f), Theme.alpha(Theme.ACCENT, 0f),
                8f, 0f, 0f
            ) else null
            val newDay = pos == 0 || !sameDay(adapter.data[pos - 1].ts, m.ts)
            dayRow.visibility = if (newDay) View.VISIBLE else View.GONE
            day.text = if (newDay) dayLabel(m.ts) else ""

            val prev = if (pos > 0) adapter.data[pos - 1] else null
            val next = if (pos + 1 < adapter.data.size) adapter.data[pos + 1] else null
            val grouped = prev != null && prev.outgoing == out &&
                TextUtils.equals(prev.senderId, m.senderId) &&
                !newDay && m.ts - prev.ts < 5 * 60_000L
            val lastOfGroup = next == null || next.outgoing != out ||
                !TextUtils.equals(next.senderId, m.senderId) ||
                !sameDay(next.ts, m.ts) ||
                next.ts - m.ts >= 5 * 60_000L

            row.gravity = Gravity.TOP
            av.visibility = if (out) View.GONE else if (grouped) View.INVISIBLE else View.VISIBLE
            avOut.visibility = if (out) (if (grouped) View.INVISIBLE else View.VISIBLE) else View.GONE
            avOut.tag = if (out && !grouped) "selfAvatar" else null
            if (!out) {
                val avUrl = if (session.isGroup()) memberAvatars[m.senderId] else session.avatar
                avatarInto(av, if (session.isGroup()) m.senderName else session.name, avUrl)
                av.online(false)
                av.setOnClickListener {
                    if (session.isGroup()) {
                        val u = memberList.firstOrNull { it.id == m.senderId }
                            ?: UserInfo().also {
                                it.id = m.senderId
                                it.name = m.senderName
                                it.avatar = memberAvatars[m.senderId].orEmpty()
                            }
                        // 群里点成员头像直接 @ 提及，少一步“看看成员 → 找人 → 提及”。
                        // 想先看资料再决定，长按头像即可打开完整用户卡。
                        mentionUser(u)
                    } else {
                        // 私聊头像也必须直接打开对方的完整名片，而不是只进会话信息页；
                        // 资料卡里会继续读取 XMPP vCard，并显示真实字段。
                        val u = UserInfo()
                        u.id = session.address()
                        u.name = session.name
                        u.avatar = session.avatar
                        openMember(u)
                    }
                }
                av.setOnLongClickListener {
                    if (session.isGroup()) {
                        val u = memberList.firstOrNull { it.id == m.senderId }
                            ?: UserInfo().also {
                                it.id = m.senderId
                                it.name = m.senderName
                                it.avatar = memberAvatars[m.senderId].orEmpty()
                            }
                        openMember(u)
                        true
                    } else false
                }
            } else if (!grouped) {
                avatarInto(
                    avOut,
                    if (TextUtils.isEmpty(account.displayName)) account.username else account.displayName,
                    account.avatarUrl
                )
                // 自己的头像也能点，但先看资料再决定要不要分享，不能一点就发出去。
                avOut.setOnClickListener { showSelfProfile() }
            }

            // 系统通知（加入/退出/被移出/权限变更）左侧显示“被操作的人”，点开就是完整用户卡；
            // 没有目标 ID 的普通系统提示仍显示操作者。这样能区分“谁改的”和“谁发生了变化”。
            if (!out && noticeTargetId.isNotEmpty()) {
                val targetName = noticeTargetName.ifEmpty { noticeTargetId }
                val targetAvatar = noticeExtra?.optString("eventAvatar").orEmpty()
                    .ifEmpty { memberAvatars[noticeTargetId].orEmpty() }
                avatarInto(av, targetName, targetAvatar)
                av.setOnClickListener { openMemberById(noticeTargetId, targetName, targetAvatar) }
            }

            content.gravity = if (out) Gravity.END else Gravity.START
            val bodyLp = body.layoutParams as LinearLayout.LayoutParams
            bodyLp.gravity = if (out) Gravity.END else Gravity.START
            body.gravity = Gravity.START
            val imgLp = image.layoutParams as FrameLayout.LayoutParams
            imgLp.gravity = if (out) Gravity.END else Gravity.START
            val boxLp = mediaBox.layoutParams as LinearLayout.LayoutParams
            boxLp.gravity = if (out) Gravity.END else Gravity.START

            sender.visibility = if (!out && session.isGroup() && !privStyle && !grouped) View.VISIBLE else View.GONE
            val su = if (session.isGroup()) memberList.firstOrNull { it.id == m.senderId } else null
            sender.text = m.senderName + when {
                su == null -> ""
                su.creator -> " · 创建者"
                su.admin -> " · 管理员"
                su.power > 0 -> " · 协管员"
                else -> ""
            }

            val hasReply = !TextUtils.isEmpty(m.replyTo) || !TextUtils.isEmpty(m.replyBody)
            quote.visibility = if (hasReply) View.VISIBLE else View.GONE
            if (hasReply) {
                var who = if (TextUtils.isEmpty(m.replySender)) "原消息" else m.replySender
                if (account.userId == who) who = "你"
                quote.text = "↩ $who：" + replyPreviewOf(m)
                quote.setOnClickListener { jumpToMessage(m.replyTo) }
                quote.setOnLongClickListener {
                    msgMenu(m)
                    true
                }
            }

            val img = "image" == m.kind
            val video = "video" == m.kind
            val audio = "audio" == m.kind
            val file = "file" == m.kind
            val poll = "poll" == m.kind
            val card = "card" == m.kind
            val location = "location" == m.kind
            val msgKey = keyOf(m)
            val ex = extraOf(m)
            val isSticker = ex?.optBoolean("sticker", false) == true
            // 气泡图片本身已经画好气泡、投影和尾巴，不能再套一层聊天外框。
            val isBubbleImage = ex?.optBoolean("bubbleImage", false) == true
            val videoThumb = if (video) ex?.optString("thumb").orEmpty() else ""
            val localVideo = video && !TextUtils.isEmpty(m.localPath) && File(m.localPath).exists()
            val showMedia = img || (video && (videoThumb.isNotEmpty() || localVideo))
            if (video) {
                val vt = mediaTitle(m)
                body.text = "▶  " + (if (vt.isEmpty()) "视频" else vt) + "\n点击播放"
                body.setOnClickListener { openVideo(m) }
                body.setOnLongClickListener {
                    msgMenu(m)
                    true
                }
            }
            image.tag = msgKey
            body.visibility = if (img || poll || card || location || (video && showMedia) || audio || file) View.GONE else View.VISIBLE
            mediaBox.visibility = if (showMedia) View.VISIBLE else View.GONE
            image.visibility = if (showMedia) View.VISIBLE else View.GONE
            play.visibility = if (video && showMedia) View.VISIBLE else View.GONE
            audioBox.visibility = if (audio) View.VISIBLE else View.GONE
            fileBox.visibility = if (file) View.VISIBLE else View.GONE
            if (audio) bindInlineAudio(m, this)
            if (file) bindFileCard(m, this)
            if (location) bindLocation(m, this) else {
                locationBox.visibility = View.GONE
                locationMap.tag = null
            }
            if (isSticker || m.kind == "sticker") {
                // 表情贴纸本身就是完整图案，再套一层彩泡会像“图片缩略图”，也会压小图案。
                body.background = null
                body.setPadding(0, 0, 0, 0)
            } else {
                val bg = body.background
                if (bg !is Ui.BubbleBg || bg.outgoing() != out || bg.styleKey() != bubble.key) {
                    body.background = Ui.BubbleBg(this@ThreadActivity, out, bubble)
                }
                body.setPadding(
                    Ui.dp(this@ThreadActivity, bubble.padH()),
                    Ui.dp(this@ThreadActivity, bubble.padV()),
                    Ui.dp(this@ThreadActivity, bubble.padH()),
                    Ui.dp(this@ThreadActivity, bubble.padV())
                )
            }
            if (showMedia) {
                // 先用元数据里的宽高（Matrix 会带 info.w/h）占位，没有就按消息类型给一个合理比例。
                // 这样图片还在下载时气泡已经有稳定大小，不会聊了半天突然冒出一张图把列表顶开。
                if (img && !isSticker) {
                    val ph = imagePlaceholder(ex, isBubbleImage)
                    val ilp2 = image.layoutParams as FrameLayout.LayoutParams
                    ilp2.width = ph.first
                    ilp2.height = ph.second
                    image.layoutParams = ilp2
                } else if (img && isSticker) {
                    val ilp2 = image.layoutParams as FrameLayout.LayoutParams
                    ilp2.width = Ui.dp(this@ThreadActivity, 152f)
                    ilp2.height = Ui.dp(this@ThreadActivity, 152f)
                    image.layoutParams = ilp2
                } else if (video && showMedia) {
                    val ilp2 = image.layoutParams as FrameLayout.LayoutParams
                    if (ilp2.width <= 0 || ilp2.height <= 0) {
                        ilp2.width = minOf(Ui.dp(this@ThreadActivity, 220f), (resources.displayMetrics.widthPixels * 0.48f).toInt())
                        ilp2.height = (ilp2.width * 9 / 16).coerceAtLeast(Ui.dp(this@ThreadActivity, 120f))
                        image.layoutParams = ilp2
                    }
                }
                // 图片/视频不再套聊天气泡的彩色描边。截图里的“红色一条线”就是
                // 出站气泡 ROUND/ACCENT 描边落在图片边缘，和加载状态无关。
                // 解密失败/还没下载完时不能是一块黑底：黑色缩略图会被误认为“消息坏了”。
                image.background = if (isSticker || isBubbleImage) null
                    else Theme.panel(this@ThreadActivity, Theme.BG, Theme.LINE, 10f, 0f, 0f)
                val mediaPad = if (isSticker || isBubbleImage) 0 else Ui.dp(this@ThreadActivity, 3f)
                image.setPadding(mediaPad, mediaPad, mediaPad, mediaPad)
                if (img && ex?.optBoolean("animated", false) == true &&
                    !TextUtils.isEmpty(m.localPath) && m.localPath.endsWith(".webp") &&
                    File(m.localPath).exists() &&
                    Build.VERSION.SDK_INT >= 28
                ) {
                    // 内置动态贴纸是真实的动画 WebP，聊天里也要播放，不能只画第一帧。
                    var shown = false
                    try {
                        val src = ImageDecoder.createSource(File(m.localPath))
                        val d = ImageDecoder.decodeDrawable(src)
                        if (d != null && d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                            if (d is AnimatedImageDrawable) {
                                d.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                                d.start()
                            }
                            image.setImageDrawable(d)
                            if (isSticker) fitSticker(image, m)
                            shown = true
                        }
                    } catch (_: Exception) {
                    }
                    if (!shown) {
                        // 老系统或个别 ROM 不认动画 WebP 时，至少显示第一帧，不能留空白。
                        val bmp = BitmapFactory.decodeFile(m.localPath)
                        if (bmp != null) {
                            image.setImageBitmap(bmp)
                            fitImage(image, bmp, isBubbleImage)
                            if (isSticker) fitSticker(image, m)
                        } else {
                            image.setImageBitmap(null)
                        }
                    }
                } else if (img && ex?.optBoolean("animated", false) == true &&
                    TextUtils.isEmpty(m.localPath) && Build.VERSION.SDK_INT >= 28
                ) {
                    // 别人发来的动态贴纸：ImageCache 的普通 load() 只有第一帧，
                    // 这里取原始 WebP 解码成 AnimatedImageDrawable，收到后也继续动。
                    val url = m.mediaUrl
                    // 先用已经缓存的第一帧顶住；动画解码是异步的，不能先清空留白。
                    val first = ImageCache.get(this@ThreadActivity).peek(url)
                    if (first != null) {
                        image.setImageBitmap(first)
                        fitImage(image, first, isBubbleImage)
                        if (isSticker) fitSticker(image, m)
                    } else {
                        image.setImageDrawable(null)
                    }
                    ImageCache.get(this@ThreadActivity).animatedDrawable(account.id, url) { d ->
                        if (image.tag != msgKey) return@animatedDrawable
                        if (d != null) {
                            if (d is AnimatedImageDrawable) {
                                d.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                                d.start()
                            }
                            image.setImageDrawable(d)
                            if (isSticker) fitSticker(image, m)
                        } else {
                            // 解码失败时退回首帧，至少不是空白。
                            ImageCache.get(this@ThreadActivity).load(account.id, url) { bmp ->
                                if (bmp != null && image.tag == msgKey) {
                                    image.setImageBitmap(bmp)
                                    fitImage(image, bmp, isBubbleImage)
                                    if (isSticker) fitSticker(image, m)
                                }
                            }
                        }
                    }
                } else if (img) {
                    val remote = m.mediaUrl
                    val url = if (!TextUtils.isEmpty(m.localPath)) m.localPath else remote
                    // 自己发的图用本地 content:// 立即显示；系统回收/重启后这个地址可能失效，
                    // 必须能回落到同一张图的远端地址，不能永久留一块空白。
                    val fallback = if (remote.isNotEmpty() && remote != url) remote else null
                    val cached = ImageCache.get(this@ThreadActivity).peek(url)
                    if (cached != null) {
                        image.setImageBitmap(cached)
                        fitImage(image, cached, isBubbleImage)
                        if (isSticker) fitSticker(image, m)
                    } else {
                        image.setImageBitmap(null)
                        fun loadImage(n: Int) {
                            ImageCache.get(this@ThreadActivity).load(account.id, url, fallback, n > 0) { bmp ->
                                // RecyclerView 复用后，晚到的图片不能盖到别的消息上。
                                if (bmp != null && image.tag == msgKey) {
                                    image.setImageBitmap(bmp)
                                    fitImage(image, bmp, isBubbleImage)
                                    if (isSticker) fitSticker(image, m)
                                } else if (bmp == null && n < 2 && !isFinishing && image.tag == msgKey) {
                                    // 第一次失败只说明这次网络/解码抖动，不能让消息永久空白；
                                    // 最多自动补两次，之后用户仍可点开查看或用“重新加载”。
                                    image.postDelayed({
                                        if (!isFinishing && image.tag == msgKey) loadImage(n + 1)
                                    }, 1500L * (n + 1))
                                }
                            }
                        }
                        loadImage(0)
                    }
                } else {
                    image.setImageBitmap(null)
                    if (videoThumb.isNotEmpty()) {
                        ImageCache.get(this@ThreadActivity).load(account.id, videoThumb) { bmp ->
                            if (image.tag == msgKey) {
                                runOnUiThread {
                                    if (bmp != null) {
                                        image.setImageBitmap(bmp)
                                        fitImage(image, bmp, isBubbleImage)
                                        if (isSticker) fitSticker(image, m)
                                    } else {
                                        mediaBox.visibility = View.GONE
                                        body.visibility = View.VISIBLE
                                    }
                                }
                            }
                        }
                    } else if (localVideo) {
                        VideoFrames.load(m.localPath) { bmp ->
                            if (image.tag == msgKey) {
                                runOnUiThread {
                                    if (bmp != null) {
                                        image.setImageBitmap(bmp)
                                        fitImage(image, bmp, isBubbleImage)
                                        if (isSticker) fitSticker(image, m)
                                    } else {
                                        mediaBox.visibility = View.GONE
                                        body.visibility = View.VISIBLE
                                    }
                                }
                            }
                        }
                    }
                }
                image.setOnClickListener { if (img) showImage(m) else openVideo(m) }
                image.setOnLongClickListener {
                    msgMenu(m)
                    true
                }
                caption.text = mediaTitle(m)
                caption.visibility = if (caption.text.isEmpty()) View.GONE else View.VISIBLE
                caption.gravity = if (out) Gravity.END else Gravity.START
            } else {
                caption.visibility = View.GONE
                if (m.state == "redacted") {
                    // 独立移除占位，不会被用户自己发的“消息撤回”文字混淆。
                    val rex = extraOf(m)
                    val reason = rex?.optString("redactReason").orEmpty()
                    body.text = if (reason.isNotEmpty()) "消息已移除\n原因：" + reason else "消息已移除"
                    body.setTextColor(Theme.SUB)
                    body.typeface = Theme.bodyFace
                    body.setOnClickListener(null)
                } else {
                    body.typeface = Theme.bodyFace
                    body.text = when {
                        video -> "▶  " + (mediaTitle(m).ifEmpty { "视频" }) + "\n点击播放"
                        audio -> "🎙  " + (mediaTitle(m).ifEmpty { "语音消息" }) + "\n点击播放"
                        m.kind == "location" -> "📍 " + (if (TextUtils.isEmpty(m.body)) "位置" else m.body) + "\n点击打开地图"
                        m.kind == "call" -> "📞 " + m.body
                        m.kind == "notice" && noticeTargetId.isNotEmpty() -> noticeText(m, noticeTargetName)
                        else -> richText(m)
                    }
                    if (m.kind == "notice" && noticeTargetId.isNotEmpty()) {
                        // 通知里的目标名字用主色高亮，但不高亮成可点击链接：点整个气泡就是打开资料，
                        // 和真正的 URL 链接区分开。长按仍可复制/转发这条系统消息。
                        body.setOnClickListener {
                            openMemberById(
                                noticeTargetId, noticeTargetName.ifEmpty { noticeTargetId },
                                noticeExtra?.optString("eventAvatar").orEmpty()
                                    .ifEmpty { memberAvatars[noticeTargetId].orEmpty() }
                            )
                        }
                    } else {
                        Ui.linkify(body, this@ThreadActivity)
                        body.setOnClickListener(
                            when {
                                video -> View.OnClickListener { openVideo(m) }
                                audio -> View.OnClickListener { openAudio(m) }
                                file -> View.OnClickListener { openAttachment(m) }
                                m.kind == "location" -> View.OnClickListener {
                                    try {
                                        val geo = if (m.body.contains(":")) m.body else "geo:0,0?q=" + m.body
                                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(geo)))
                                    } catch (_: Exception) {
                                        Ui.notice(this@ThreadActivity, "没有可打开地图的应用")
                                    }
                                }
                                poll -> null
                                m.kind == "call" -> View.OnClickListener { callMenu(m) }
                                else -> null
                            }
                        )
                    }
                }
                body.setOnLongClickListener {
                    msgMenu(m)
                    true
                }
            }
            if (m.state != "redacted") body.setTextColor(bubble.textColor(out))
            body.setTextSize(bubble.textSp())
            if (m.kind == "sticker" && m.state != "redacted") {
                // 贴纸是大号图案；动态贴纸在本机做一次缩放弹跳，其他客户端看到的是同一个 emoji 的静态版。
                body.setTextSize(40f)
                body.gravity = Gravity.CENTER
                val pad = Ui.dp(this@ThreadActivity, 10f)
                body.setPadding(pad, pad, pad, pad)
                if (ex?.optBoolean("animated", false) == true) {
                    body.scaleX = 1f
                    body.scaleY = 1f
                    body.animate().scaleX(1.12f).scaleY(1.12f).setDuration(360)
                        .setInterpolator(android.view.animation.DecelerateInterpolator())
                        .withEndAction {
                            body.animate().scaleX(1f).scaleY(1f).setDuration(420)
                                .setInterpolator(android.view.animation.AccelerateDecelerateInterpolator())
                                .start()
                        }.start()
                }
            }
            bindExtras(m, out, extraBox)

            readRow.removeAllViews()
            readRow.gravity = if (out) Gravity.END else Gravity.START
            readRow.visibility = View.GONE
            var readUsers = readers[m.msgId]
            if (readUsers == null) readUsers = readers[m.localId]
            val finalReadUsers = readUsers
            if (out && session.isGroup() && finalReadUsers != null && finalReadUsers.isNotEmpty()) {
                readRow.visibility = View.VISIBLE
                var shown = 0
                for (uid in finalReadUsers) {
                    if (shown >= 5) break
                    val a = Ui.Avatar(this@ThreadActivity)
                    val alp = LinearLayout.LayoutParams(
                        Ui.dp(this@ThreadActivity, 17f),
                        Ui.dp(this@ThreadActivity, 17f)
                    )
                    alp.rightMargin = Ui.dp(this@ThreadActivity, 2f)
                    readRow.addView(a, alp)
                    avatarInto(a, memberNames[uid], memberAvatars[uid])
                    shown++
                }
                if (finalReadUsers.size > shown) {
                    val plus = Ui.mono(
                        this@ThreadActivity, "+" + (finalReadUsers.size - shown),
                        8.5f, Theme.SUB
                    )
                    plus.setPadding(Ui.dp(this@ThreadActivity, 2f), 0, 0, 0)
                    readRow.addView(plus)
                }
                readRow.setOnClickListener { showReaders(m, finalReadUsers) }
            }

            meta.visibility = if (lastOfGroup) View.VISIBLE else View.GONE
            var state = ""
            if (out) {
                if ("sending" == m.state) state = " · 发送中"
                else if ("failed" == m.state) state = " · 没发出去"
                else if (session.isGroup() && finalReadUsers != null && finalReadUsers.isNotEmpty()) {
                    state = " · " + finalReadUsers.size + " 人已读"
                } else state = if (m.readByPeer) " · 已读"
                else if (m.delivered) " · 已送达" else " · 已发送"
            }
            meta.setOnClickListener(
                if (out && session.isGroup() && finalReadUsers != null && finalReadUsers.isNotEmpty()) {
                    View.OnClickListener { showReaders(m, finalReadUsers) }
                } else {
                    null
                }
            )
            meta.setTextColor(if ("failed" == m.state) Theme.DANGER else Theme.SUB)
            meta.text = Fmt.chatTime(m.ts) + state +
                if (FavoriteStore.isFavorite(this@ThreadActivity, account.id, m.msgId.ifEmpty { m.localId })) " · ★ 已收藏" else ""
            meta.gravity = if (out) Gravity.END else Gravity.START

            val lp = wrap.layoutParams as RecyclerView.LayoutParams
            lp.topMargin = if (newDay) 0 else if (grouped) Ui.dp(this@ThreadActivity, 2f)
            else Ui.dp(this@ThreadActivity, 10f)
            lp.bottomMargin = if (lastOfGroup) Ui.dp(this@ThreadActivity, 4f) else 0
            wrap.layoutParams = lp
        }
    }


    private fun bindLocation(m: Msg, h: H) {
        val ex = extraOf(m) ?: JSONObject()
        var lat = ex.optDouble("lat", Double.NaN)
        var lon = ex.optDouble("lon", Double.NaN)
        // 其他客户端经常把位置只写成 OpenStreetMap / Google Maps 链接，或者 extra 丢了。
        // 只要正文里还能解析出坐标，就按位置卡处理，不能直接判成“缺少经纬度”。
        if (lat.isNaN() || lon.isNaN() || lat == 0.0 && lon == 0.0) {
            val parsed = latLonFromText(m.body)
            if (parsed != null) {
                lat = parsed.first
                lon = parsed.second
            }
        }
        val hasPoint = !(lat.isNaN() || lon.isNaN() || lat == 0.0 && lon == 0.0)
        if (!hasPoint) {
            // 老客户端只发链接或纯文本时，卡片仍然要能长按、能点。
            // 以前这里直接 return，导致所有监听器都没挂上，用户点“查看地图/外部地图”完全没反应。
            h.locationBox.visibility = View.VISIBLE
            h.locationMap.visibility = View.GONE
            h.locationTitle.text = m.body.ifEmpty { "位置" }
            h.locationMeta.text = "缺少可用的经纬度"
            h.locationStop.visibility = View.GONE
            h.locationStop.setOnClickListener(null)
            h.locationOpen.setOnClickListener { showNoCoordinateLocation(m) }
            h.locationExt.setOnClickListener { openOriginalLocationLink(m) }
            h.locationBox.setOnClickListener { showNoCoordinateLocation(m) }
            h.locationBox.setOnLongClickListener {
                msgMenu(m)
                true
            }
            return
        }
        h.locationBox.visibility = View.VISIBLE
        h.locationMap.visibility = View.VISIBLE
        val name = ex.optString("name").ifEmpty { m.body.ifEmpty { "位置" } }
        val address = ex.optString("address").ifEmpty { name }
        h.locationTitle.text = if (address == name) name else address
        val live = ex.optBoolean("live", false)
        val liveId = ex.optString("liveId")
        val mine = m.outgoing || account.userId == m.senderId
        val active = if (live && liveId.isNotEmpty()) {
            core.db.liveLocations(account.id, session.peerId, false).firstOrNull {
                it.liveId == liveId && it.userId == m.senderId
            }
        } else null
        val fresh = active != null && active.active && active.expiresAt > System.currentTimeMillis()
        h.locationMeta.text = if (live) {
            val who = if (mine) "你" else (if (m.senderName.isEmpty()) "对方" else m.senderName)
            when {
                fresh -> "实时共享中 · " + who + " · " + Fmt.chatTime(active.updatedAt)
                active != null -> "共享已结束"
                else -> "实时位置 · 等待更新"
            }
        } else {
            String.format(java.util.Locale.US, "%.5f, %.5f", lat, lon)
        }
        val key = "map:" + lat + "," + lon + "," + h.locationMap.width
        h.locationMap.tag = key
        val w = h.locationMap.layoutParams.width.coerceAtLeast(Ui.dp(this, 180f))
        MapTiles.preview(this, lat, lon, w, Ui.dp(this, 132f), 15) { bmp ->
            if (h.locationMap.tag == key) {
                if (bmp != null) h.locationMap.setImageBitmap(bmp) else h.locationMap.setImageBitmap(null)
            }
        }
        h.locationOpen.setOnClickListener { openMap(m, lat, lon, name) }
        h.locationExt.setOnClickListener { openExternalMap(lat, lon, name) }
        h.locationBox.setOnClickListener {
            openMap(m, lat, lon, name)
        }
        h.locationBox.setOnLongClickListener {
            // 长按正在共享的实时位置直接停止；普通位置仍走消息菜单。
            if (live && mine && fresh && liveId.isNotEmpty()) {
                core.stopLiveLocation(account, session, liveId, account.userId, account.shortName())
                Ui.notice(this, "已停止共享实时位置")
                reload(false)
            } else {
                msgMenu(m)
            }
            true
        }
        // 实时共享卡片上直接给“停止共享”，不用再进地图页找按钮。
        h.locationStop.visibility = if (live && mine && fresh && liveId.isNotEmpty()) View.VISIBLE else View.GONE
        if (h.locationStop.visibility == View.VISIBLE) {
            h.locationStop.setOnClickListener {
                core.stopLiveLocation(account, session, liveId, account.userId, account.shortName())
                Ui.notice(this, "已停止共享实时位置")
                reload(false)
            }
        } else {
            h.locationStop.setOnClickListener(null)
        }
    }

    /** 从 geo:/OSM/Google 链接里尽量解析坐标；解析不到再明确告诉用户。 */
    private fun latLonFromText(raw: String): Pair<Double, Double>? {
        if (raw.isBlank()) return null
        val s = try { java.net.URLDecoder.decode(raw, "UTF-8") } catch (_: Exception) { raw }
        val patterns = listOf(
            Regex("geo:(-?\\d+(?:\\.\\d+)?),(-?\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE),
            Regex("[?&#](?:mlat|lat)=(-?\\d+(?:\\.\\d+)?)[^\\d-]+(?:mlon|lon)=(-?\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE),
            Regex("#map=\\d+(?:\\.\\d+)?/(-?\\d+(?:\\.\\d+)?)/(-?\\d+(?:\\.\\d+)?)"),
            Regex("@(-?\\d+(?:\\.\\d+)?),(-?\\d+(?:\\.\\d+)?)(?:,|\\b)")
        )
        for (p in patterns) {
            val hit = p.find(s) ?: continue
            val a = hit.groupValues[1].toDoubleOrNull() ?: continue
            val b = hit.groupValues[2].toDoubleOrNull() ?: continue
            if (a in -90.0..90.0 && b in -180.0..180.0 && !(a == 0.0 && b == 0.0)) return a to b
        }
        return null
    }

    private fun showNoCoordinateLocation(m: Msg) {
        val sh = Sheet.of(this).title("这条位置没有经纬度")
        sh.note(
            "对方发来的位置消息里没有坐标，只有文字或链接。织语不会伪造一个位置。\n\n" +
                "如果原文里有地图链接，可以用“外部地图”打开原链接；没有链接就只能看到对方发来的文字。"
        )
        if (m.body.startsWith("http", true)) {
            sh.item(Glyph.MAP, "用浏览器打开原链接", Theme.ACCENT) {
                sh.dismiss()
                openExternalUrl(m.body)
            }
        }
        sh.item(Glyph.CHAT, "长按菜单 · 复制/转发/收藏", Theme.INK) {
            sh.dismiss()
            msgMenu(m)
        }
        sh.cancelRow().show()
    }

    private fun openOriginalLocationLink(m: Msg) {
        val link = Regex("https?://[^\\s]+").find(m.body)?.value
        if (link != null) {
            openExternalUrl(link)
        } else {
            Ui.notice(this, "对方这条位置没有经纬度，也没有可打开的地图链接")
        }
    }

    private fun openExternalUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Ui.notice(this, "没有可打开这个链接的应用")
        }
    }

    private fun openExternalMap(lat: Double, lon: Double, name: String) {
        val label = Uri.encode(name.ifEmpty { "位置" })
        val geo = Uri.parse("geo:$lat,$lon?q=$lat,$lon($label)")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, geo))
        } catch (_: Exception) {
            try {
                startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/?mlat=$lat&mlon=$lon#map=16/$lat/$lon"))
                )
            } catch (_: Exception) {
                Ui.notice(this, "没有可打开地图的应用")
            }
        }
    }

    private fun openMap(m: Msg, lat: Double, lon: Double, name: String) {
        val i = Intent(this, MapActivity::class.java)
        i.putExtra("account", account.id)
        i.putExtra("peer", session.peerId)
        i.putExtra("name", session.name)
        i.putExtra("kind", session.kind)
        i.putExtra("msgId", m.msgId.ifEmpty { m.localId })
        i.putExtra("lat", lat)
        i.putExtra("lon", lon)
        i.putExtra("label", name)
        startActivity(i)
    }

    private fun fitSticker(iv: ImageView, m: Msg) {
        val size = try { extraOf(m)?.optString("stickerSize") ?: "" } catch (_: Exception) { "" }
        val side = when (size) {
            "small" -> Ui.dp(this, 108f)
            "large" -> Ui.dp(this, 208f)
            else -> Ui.dp(this, 152f)
        }
        iv.maxWidth = side
        iv.maxHeight = side
        val lp = iv.layoutParams
        lp.width = side
        lp.height = side
        iv.layoutParams = lp
    }

    private fun fitImage(iv: ImageView, bmp: Bitmap, bubble: Boolean = false) {
        // adjustViewBounds + FIT_CENTER 会按图片真实宽高比显示；这里只负责别超过气泡宽度。
        val maxW = if (bubble) resources.displayMetrics.widthPixels - Ui.dp(this, 72f)
            else (resources.displayMetrics.widthPixels * 0.48f).toInt()
        val maxH = if (bubble) Ui.dp(this, 360f) else Ui.dp(this, 190f)
        var w = bmp.width
        var h = bmp.height
        if (w > maxW) {
            h = (h.toFloat() * maxW / w).toInt()
            w = maxW
        }
        if (h > maxH) {
            w = (w.toFloat() * maxH / h).toInt()
            h = maxH
        }
        // 气泡图片要跟普通文字气泡同一量级；太短的一句话不能缩成一个小方块。
        if (bubble && w < Ui.dp(this, 132f)) {
            val scale = Ui.dp(this, 132f).toFloat() / w
            w = Ui.dp(this, 132f)
            h = (h * scale).toInt().coerceAtMost(maxH)
        }
        val lp = iv.layoutParams
        lp.width = w.coerceAtLeast(1)
        lp.height = h.coerceAtLeast(1)
        iv.layoutParams = lp
    }

    /** 图片下载前的稳定占位尺寸；有 info.w/h 就用真实比例，没有就用 4:3。 */
    private fun imagePlaceholder(ex: JSONObject?, bubble: Boolean = false): Pair<Int, Int> {
        val maxW = if (bubble) resources.displayMetrics.widthPixels - Ui.dp(this, 72f)
            else (resources.displayMetrics.widthPixels * 0.48f).toInt()
        val maxH = if (bubble) Ui.dp(this, 360f) else Ui.dp(this, 190f)
        var w = ex?.optInt("w", 0) ?: 0
        var h = ex?.optInt("h", 0) ?: 0
        if (w <= 0 || h <= 0) {
            w = maxW
            h = (maxW * 3 / 4).coerceAtMost(maxH)
        } else {
            if (w > maxW) {
                h = (h.toFloat() * maxW / w).toInt()
                w = maxW
            }
            if (h > maxH) {
                w = (w.toFloat() * maxH / h).toInt()
                h = maxH
            }
        }
        return Pair(
            w.coerceAtLeast(Ui.dp(this, if (bubble) 132f else 96f)),
            h.coerceAtLeast(Ui.dp(this, if (bubble) 96f else 72f))
        )
    }

    private fun extraOf(m: Msg): JSONObject? {
        if (TextUtils.isEmpty(m.extra)) return null
        return try {
            JSONObject(m.extra)
        } catch (_: Exception) {
            null
        }
    }

    private fun richText(m: Msg): CharSequence {
        val ex = extraOf(m)
        val html = ex?.optString("html").orEmpty()
        if (html.isNotEmpty()) {
            return try {
                Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY)
            } catch (_: Exception) {
                m.body
            }
        }
        return m.body
    }

    /** 收到的媒体常把文件名放在 body 里；没有标题时不要把一串文件名当成说明文字。 */
    private fun looksLikeFileName(s: String): Boolean {
        val n = s.trim()
        if (n.isEmpty() || n.contains('\n') || n.length > 120) return false
        return n.matches(
            Regex("(?i).+\\.(jpg|jpeg|png|gif|webp|heic|bmp|mp4|mov|mkv|webm|3gp|m4v|m4a|mp3|ogg|opus|wav|amr|pdf|zip|apk|doc|docx|xls|xlsx|ppt|pptx)$")
        )
    }

    private fun mediaTitle(m: Msg): String {
        val b = m.body.trim()
        return if (b.isEmpty() || looksLikeFileName(b)) "" else b
    }

    private fun bindInlineAudio(m: Msg, h: H) {
        val key = keyOf(m)
        h.audioBox.tag = key
        val ex = extraOf(m)
        val known = ex?.optLong("duration", 0L) ?: 0L
        h.audioSeek.setOnSeekBarChangeListener(null)
        h.audioSeek.progress = 0
        h.audioTime.text = if (known > 0) "点击播放 · " + fmtMs(known.toInt()) else "点击播放"
        h.audioPlay.text = "▶"
        h.audioBox.setOnClickListener { toggleInlineAudio(m, h) }
        h.audioBox.setOnLongClickListener { msgMenu(m); true }
        h.audioBox.setOnClickListener { toggleInlineAudio(m, h) }
        h.audioPlay.setOnClickListener { toggleInlineAudio(m, h) }
        h.audioSeek.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && inlineKey == key) {
                    val total = if (inlineTotal > 0) inlineTotal else 1
                    try { inlinePlayer?.seekTo(total * progress / 1000) } catch (_: Exception) {}
                }
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })
        if (inlineKey == key) {
            inlineSeek = h.audioSeek
            inlineTime = h.audioTime
            inlinePlay = h.audioPlay
            val p = inlinePlayer
            if (p != null) {
                try {
                    h.audioPlay.text = if (p.isPlaying) "Ⅱ" else "▶"
                    val total = if (inlineTotal > 0) inlineTotal else p.duration.coerceAtLeast(1)
                    h.audioSeek.progress = (p.currentPosition * 1000 / total).coerceIn(0, 1000)
                    h.audioTime.text = fmtMs(p.currentPosition) + " / " + fmtMs(total)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun toggleInlineAudio(m: Msg, h: H) {
        val key = keyOf(m)
        if (inlineKey == key && inlinePlayer != null) {
            val p = inlinePlayer!!
            try {
                if (p.isPlaying) {
                    p.pause()
                    h.audioPlay.text = "▶"
                } else {
                    p.start()
                    h.audioPlay.text = "Ⅱ"
                    inlineSeek = h.audioSeek
                    inlineTime = h.audioTime
                    inlinePlay = h.audioPlay
                    Handler(Looper.getMainLooper()).post(inlineTick)
                }
            } catch (_: Exception) {
                releaseInlineAudio()
            }
            return
        }
        if (inlineLoadingKey == key) return
        releaseInlineAudio()
        inlineLoadingKey = key
        h.audioTime.text = "正在准备…"

        fun prepare(attempt: Int) {
            cacheMedia(m, m.body.ifEmpty { "voice.m4a" }) { f ->
                if (f == null) {
                    inlineLoadingKey = ""
                    h.audioTime.text = "语音下载失败"
                    return@cacheMedia
                }
                val p = android.media.MediaPlayer()
                inlinePlayer = p
                inlineKey = key
                inlineLoadingKey = ""
                try {
                    p.setDataSource(f.absolutePath)
                    p.setOnPreparedListener { mp ->
                        inlineTotal = mp.duration.coerceAtLeast(0)
                        inlineSeek = h.audioSeek
                        inlineTime = h.audioTime
                        inlinePlay = h.audioPlay
                        h.audioTime.text = "0:00 / " + fmtMs(inlineTotal)
                        h.audioPlay.text = "Ⅱ"
                        mp.setOnCompletionListener {
                            h.audioPlay.text = "▶"
                            h.audioSeek.progress = 0
                            h.audioTime.text = fmtMs(inlineTotal)
                        }
                        try { mp.start() } catch (_: Exception) { }
                        Handler(Looper.getMainLooper()).post(inlineTick)
                    }
                    p.setOnErrorListener { _, _, _ ->
                        try { p.release() } catch (_: Exception) {}
                        if (inlinePlayer === p) {
                            inlinePlayer = null
                            inlineKey = ""
                            inlineTotal = 0
                        }
                        inlineLoadingKey = ""
                        if (attempt == 0 && isMediaCache(f)) {
                            // 断网留下的半截文件：清掉再下一次，而不是一直报同一个错。
                            f.delete()
                            h.audioTime.text = "语音文件损坏，正在重新下载…"
                            prepare(1)
                        } else {
                            h.audioTime.text = "语音播放失败（格式或文件问题）"
                            Ui.notice(this, "语音播放失败；文件已下载，但内置解码器无法解码这个格式")
                        }
                        true
                    }
                    p.prepareAsync()
                } catch (e: Exception) {
                    try { p.release() } catch (_: Exception) {}
                    if (inlinePlayer === p) {
                        inlinePlayer = null
                        inlineKey = ""
                    }
                    inlineLoadingKey = ""
                    h.audioTime.text = "语音播放失败（客户端）"
                    Ui.notice(this, "语音播放失败：" + Err.friendly(e.message ?: ""))
                }
            }
        }
        prepare(0)
    }

    private fun releaseInlineAudio() {
        try { inlinePlayer?.release() } catch (_: Exception) {}
        inlinePlayer = null
        inlineKey = ""
        inlineLoadingKey = ""
        inlineTotal = 0
    }

    private fun fmtMs(ms: Int): String {
        val s = (ms.coerceAtLeast(0)) / 1000
        return String.format("%d:%02d", s / 60, s % 60)
    }

    private fun bindFileCard(m: Msg, h: H) {
        h.fileBox.removeAllViews()
        val ex = extraOf(m)
        val name = fileNameOf(m)
        val kind = mediaKindOf(name, m)
        val top = Ui.row(this)
        top.gravity = Gravity.CENTER_VERTICAL

        val thumb = ImageView(this)
        thumb.scaleType = ImageView.ScaleType.CENTER_CROP
        thumb.background = Theme.panel(this, Theme.BG, Theme.LINE, 8f, 1f, 0f)
        val thumbWrap = FrameLayout(this)
        thumbWrap.addView(thumb, FrameLayout.LayoutParams(-1, -1))
        val mark = Ui.text(
            this,
            when (kind) { "image" -> "图"; "video" -> "▶"; "audio" -> "♪"; else -> "文" },
            15f, Theme.ACCENT
        )
        mark.gravity = Gravity.CENTER
        thumbWrap.addView(mark, FrameLayout.LayoutParams(-1, -1))
        val thumbUrl = when (kind) {
            "image" -> if (!TextUtils.isEmpty(m.localPath)) m.localPath else m.mediaUrl
            "video" -> ex?.optString("thumb").orEmpty()
            else -> ""
        }
        if (thumbUrl.isNotEmpty()) {
            val hit = ImageCache.get(this).peek(thumbUrl)
            if (hit != null) {
                thumb.setImageBitmap(hit)
                mark.visibility = View.GONE
            } else {
                ImageCache.get(this).load(account.id, thumbUrl) { bmp ->
                    if (bmp != null) {
                        runOnUiThread {
                            thumb.setImageBitmap(bmp)
                            mark.visibility = View.GONE
                        }
                    }
                }
            }
        }
        top.addView(thumbWrap, LinearLayout.LayoutParams(Ui.dp(this, 44f), Ui.dp(this, 44f)))

        val col = Ui.col(this)
        val clp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        clp.leftMargin = Ui.dp(this, 10f)
        top.addView(col, clp)
        val t = Ui.title(this, name, 13f, Theme.INK)
        t.isSingleLine = true
        t.ellipsize = TextUtils.TruncateAt.MIDDLE
        col.addView(t)
        val ext = name.substringAfterLast('.', "").uppercase()
        val action = when (kind) {
            "image" -> "图片 · 点击查看"
            "video" -> "视频 · 点击播放"
            "audio" -> "音频 · 点击播放"
            else -> (if (ext.isEmpty()) "文件" else ext + " 文件") + " · 点击打开"
        }
        val sub = Ui.mono(
            this,
            action + (if (m.mediaSize > 0) " · " + fmtSize(m.mediaSize) else ""),
            9.5f, Theme.SUB
        )
        col.addView(sub)
        h.fileBox.addView(top)
        h.fileBox.setOnClickListener { openAttachment(m) }
        h.fileBox.setOnLongClickListener { msgMenu(m); true }
    }

    private fun fmtSize(n: Long): String {
        if (n < 1024) return "$n B"
        if (n < 1024 * 1024) return String.format("%.1f KB", n / 1024.0)
        return String.format("%.1f MB", n / 1024.0 / 1024.0)
    }

    private fun bindCard(m: Msg, ex: org.json.JSONObject, out: Boolean, box: LinearLayout) {
        val isRoom = ex.optString("cardType") == "room"
        val name = ex.optString("cardName").ifEmpty { ex.optString("cardId") }
        val id = ex.optString("cardId")
        val av = ex.optString("cardAvatar")
        val card = Ui.col(this)
        card.setPadding(Ui.dp(this, 11f), Ui.dp(this, 9f), Ui.dp(this, 11f), Ui.dp(this, 9f))
        card.background = Theme.panel(this, Theme.SURF, Theme.LINE, 14f, 1.4f, 3f)
        val head = Ui.row(this)
        val a = Ui.Avatar(this)
        head.addView(a, LinearLayout.LayoutParams(Ui.dp(this, 34f), Ui.dp(this, 34f)))
        avatarInto(a, name, av)
        val col = Ui.col(this)
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        lp.leftMargin = Ui.dp(this, 10f)
        head.addView(col, lp)
        val kind = Ui.mono(this, if (isRoom) "群名片" else "个人名片", 9f, Theme.SUB)
        col.addView(kind)
        val t = Ui.title(this, name, 14f, Theme.INK)
        t.isSingleLine = true
        t.ellipsize = TextUtils.TruncateAt.END
        col.addView(t)
        val sub = Ui.mono(this, id, 9f, Theme.SUB)
        sub.isSingleLine = true
        sub.ellipsize = TextUtils.TruncateAt.MIDDLE
        col.addView(sub)
        card.addView(head)
        card.setOnClickListener {
            if (isRoom) openSharedRoom(id, name) else showSharedUser(id, name, av)
        }
        card.setOnLongClickListener { msgMenu(m); true }
        box.addView(card)
    }

    private fun showSharedUser(id: String, name: String, avatar: String) {
        val s = Sheet.of(this).title(name.ifEmpty { id })
        s.note("个人名片 · " + id)
        if (account.userId != id) {
            s.item(Glyph.SEND, "发消息", Theme.ACCENT) {
                val u = UserInfo()
                u.id = id
                u.name = name
                u.avatar = avatar
                openDm(u)
            }
        }
        s.item(Glyph.COPY, "复制 ID", Theme.INK) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("id", id))
            Ui.notice(this, "已复制")
        }
        if (session.isGroup()) {
            s.item(Glyph.USERS, "邀请进当前群", Theme.INK) {
                val u = UserInfo()
                u.id = id
                u.name = name
                inviteToCurrentRoom(u)
            }
        }
        s.cancelRow().show()
    }

    private fun openSharedRoom(id: String, name: String) {
        if (TextUtils.isEmpty(id)) return
        val old = core.db.session(account.id, id)
        if (old != null) {
            openThread(old)
            return
        }
        Ui.notice(this, "正在加入房间…")
        backend.joinRoom(id, object : ChatBackend.Callback<String> {
            override fun onOk(value: String) {
                runOnUiThread {
                    val session = core.ensureSession(account.id, id, name.ifEmpty { id }, "group")
                    openThread(session)
                }
            }
            override fun onErr(message: String) {
                runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)) }
            }
        })
    }

    private fun bindExtras(m: Msg, out: Boolean, box: LinearLayout) {
        box.removeAllViews()
        val ex = extraOf(m)
        if (m.kind == "poll" && ex != null) {
            bindPoll(m, ex, out, box)
        }
        if (m.kind == "card" && ex != null) {
            bindCard(m, ex, out, box)
        }
        val reactions = ex?.optJSONObject("reactions")
        if (reactions != null && reactions.length() > 0) {
            val row = FlowRow(this)
            row.alignEnd = out
            row.setPadding(0, Ui.dp(this, 2f), 0, 0)
            val keys = reactions.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val users = reactions.optJSONArray(key) ?: continue
                if (users.length() == 0) continue
                val chip = Ui.text(this, key + " " + users.length(), 12f, Theme.INK)
                chip.setPadding(
                    Ui.dp(this, 8f), Ui.dp(this, 4f),
                    Ui.dp(this, 8f), Ui.dp(this, 4f)
                )
                var mine = false
                for (i in 0 until users.length()) if (users.optString(i) == account.userId) mine = true
                chip.background = Theme.panel(
                    this,
                    if (mine) Theme.ACCENT_SOFT else Theme.SURF,
                    if (mine) Theme.ACCENT else Theme.LINE,
                    12f, 1.2f, 0f
                )
                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                lp.rightMargin = Ui.dp(this, 5f)
                row.addView(chip, lp)
                chip.setOnClickListener {
                    if (!backend.supportsReactions()) {
                        Ui.notice(this, "当前协议或服务器不支持表情回应")
                    } else {
                        // 点已有回应只更新这一条消息，不调用 reload：否则列表会整段重排，
                        // 看起来像“点了小表情又回了一次首页”。服务器回调成功后再由同步结果校正。
                        fun local(add: Boolean) {
                            try {
                                val ex2 = extraOf(m) ?: JSONObject()
                                val rs = ex2.optJSONObject("reactions") ?: JSONObject()
                                val arr = rs.optJSONArray(key) ?: JSONArray()
                                val ids = ArrayList<String>()
                                for (j in 0 until arr.length()) ids.add(arr.optString(j))
                                if (add) {
                                    if (!ids.contains(account.userId)) ids.add(account.userId)
                                } else {
                                    ids.removeAll { it == account.userId }
                                }
                                val next = JSONArray()
                                for (x in ids) next.put(x)
                                if (next.length() == 0) rs.remove(key) else rs.put(key, next)
                                ex2.put("reactions", rs)
                                m.extra = ex2.toString()
                                // 只改这一颗小胶囊，不 notifyItemChanged：
                                // 列表在底部时重排一次会让整页向下抖，连点几次表情会越跑越远。
                                if (ids.isEmpty()) {
                                    (chip.parent as? ViewGroup)?.removeView(chip)
                                } else {
                                    chip.text = key + " " + ids.size
                                }
                            } catch (_: Exception) {
                            }
                        }
                        local(!mine)
                        val cb = object : ChatBackend.Callback<String> {
                            override fun onOk(value: String) {
                                // 服务器已经接受；不整页 reload，列表由后续同步事件校正。
                            }

                            override fun onErr(message: String) {
                                runOnUiThread {
                                    local(mine)
                                    Ui.notice(this@ThreadActivity, Err.friendly(message))
                                }
                            }
                        }
                        if (mine) backend.removeReaction(session, m.msgId, key, cb)
                        else backend.sendReaction(session, m.msgId, key, cb)
                    }
                }
            }
            if (row.childCount > 0) box.addView(row)
        }
        if (ex?.optBoolean("edited") == true) {
            val t = Ui.mono(this, "已编辑", 9f, Theme.SUB)
            t.setPadding(Ui.dp(this, 6f), Ui.dp(this, 3f), 0, 0)
            box.addView(t)
        }
    }

    private fun bindPoll(m: Msg, ex: JSONObject, out: Boolean, box: LinearLayout) {
        val card = Ui.col(this)
        card.background = Theme.panel(this, Theme.SURF, Theme.LINE, 12f, 1.4f, 0f)
        card.setPadding(Ui.dp(this, 11f), Ui.dp(this, 9f), Ui.dp(this, 11f), Ui.dp(this, 8f))
        val q = Ui.text(this, ex.optString("question", m.body), 14f, Theme.INK)
        q.typeface = Theme.BOLD
        card.addView(q)
        val max = ex.optInt("max", 1).coerceAtLeast(1)
        val closed = ex.optBoolean("closed", false)
        val disclosed = ex.optBoolean("disclosed", true)
        val voteMap = ex.optJSONObject("votes") ?: JSONObject()
        val options = ex.optJSONArray("options") ?: JSONArray()
        if (options.length() == 0) {
            // 2.5.1 之前的旧记录没有把选项写进 extra，无法还原创建者当时的选项。
            // 不再只显示一个“结束投票”按钮让人误以为能投，直接说明并提示重新发起。
            val note = Ui.text(this, "这条投票是旧版本留下的记录，没有保存选项，已经无法投票。请让对方重新发起一个投票。", 11.5f, Theme.SUB)
            note.setPadding(0, Ui.dp(this, 6f), 0, Ui.dp(this, 4f))
            card.addView(note)
            box.addView(card)
            return
        }
        val counts = HashMap<String, Int>()
        var totalVotes = 0
        val voters = voteMap.keys()
        while (voters.hasNext()) {
            val u = voters.next()
            val ans = voteMap.optJSONArray(u) ?: continue
            totalVotes++
            for (i in 0 until ans.length()) {
                val id = ans.optString(i)
                counts[id] = (counts[id] ?: 0) + 1
            }
        }
        val mine = voteMap.optJSONArray(account.userId)
        val mineSet = HashSet<String>()
        if (mine != null) for (i in 0 until mine.length()) mineSet.add(mine.optString(i))
        val selected = HashSet<String>(mineSet)
        val rows = ArrayList<TextView>()
        for (i in 0 until options.length()) {
            val o = options.optJSONObject(i) ?: continue
            val id = o.optString("id")
            val text = o.optString("text")
            val count = counts[id] ?: 0
            val pct = if (totalVotes == 0) 0 else Math.round(count * 100f / totalVotes)
            val line = if (!disclosed && !closed) {
                text
            } else {
                text + "  " + count + " 票" + (if (totalVotes > 0) " · $pct%" else "")
            }
            val row = Ui.text(this, (if (selected.contains(id)) "● " else "○ ") + line, 13f, Theme.INK)
            row.setPadding(
                Ui.dp(this, 8f), Ui.dp(this, 8f),
                Ui.dp(this, 8f), Ui.dp(this, 8f)
            )
            row.background = Theme.panel(
                this,
                if (selected.contains(id)) Theme.ACCENT_SOFT else Theme.BG,
                if (selected.contains(id)) Theme.ACCENT else Theme.LINE,
                9f, 1.2f, 0f
            )
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = Ui.dp(this, 5f)
            card.addView(row, lp)
            rows.add(row)
            row.setOnClickListener {
                if (closed) {
                    Ui.notice(this, "投票已结束")
                    return@setOnClickListener
                }
                if (max <= 1) {
                    submitVote(m, listOf(id))
                } else {
                    if (selected.contains(id)) selected.remove(id) else {
                        if (selected.size >= max) {
                            Ui.notice(this, "最多选择 $max 项")
                            return@setOnClickListener
                        }
                        selected.add(id)
                    }
                    for (j in 0 until options.length()) {
                        val oo = options.optJSONObject(j) ?: continue
                        val rid = oo.optString("id")
                        val rv = rows[j]
                        val on = selected.contains(rid)
                        rv.text = (if (on) "● " else "○ ") + oo.optString("text")
                    }
                }
            }
        }
        if (max > 1 && !closed) {
            val btn = Ui.primary(this, "提交投票", Runnable {
                if (selected.isEmpty()) Ui.notice(this, "先选至少一项")
                else submitVote(m, selected.toList())
            })
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 40f)
            )
            lp.topMargin = Ui.dp(this, 7f)
            card.addView(btn, lp)
        }
        if (out && !closed && backend.supportsPolls()) {
            val end = Ui.pill(this, "结束投票", false, Runnable {
                backend.endPoll(session, m.msgId, object : ChatBackend.Callback<String> {
                    override fun onOk(value: String) {
                        runOnUiThread {
                            Ui.notice(this@ThreadActivity, "投票已结束")
                            reload(false)
                        }
                    }
                    override fun onErr(message: String) {
                        runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)) }
                    }
                })
            })
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 34f)
            )
            lp.topMargin = Ui.dp(this, 6f)
            card.addView(end, lp)
        }
        val note = Ui.mono(
            this,
            (if (closed) "已结束 · " else "") + "最多 $max 项 · " +
                (if (disclosed) "结果公开" else "结束后公开结果") +
                " · 已投 $totalVotes 人",
            9f, Theme.SUB
        )
        note.setPadding(0, Ui.dp(this, 6f), 0, 0)
        card.addView(note)
        val cardLp = LinearLayout.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.78f).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        card.isLongClickable = true
        card.setOnLongClickListener {
            msgMenu(m)
            true
        }
        box.addView(card, cardLp)
    }

    private fun submitVote(m: Msg, ids: List<String>) {
        if (!backend.supportsPolls()) {
            Ui.notice(this, "当前协议或服务器不支持投票")
            return
        }
        // 先本地落票，服务器回包后同步会以真实结果覆盖；失败则重新拉取。
        val ex = extraOf(m)
        if (ex != null) {
            val votes = ex.optJSONObject("votes") ?: JSONObject()
            val arr = JSONArray()
            for (id in ids) arr.put(id)
            votes.put(account.userId, arr)
            ex.put("votes", votes)
            core.db.updateExtra(account.id, m.msgId, ex.toString())
            reload(false)
        }
        backend.votePoll(session, m.msgId, ids, object : ChatBackend.Callback<String> {
            override fun onOk(value: String) {
                runOnUiThread { reload(false) }
            }
            override fun onErr(message: String) {
                runOnUiThread { Ui.notice(this@ThreadActivity, Err.friendly(message)) }
            }
        })
    }


    /** 把加密/远程附件下载到缓存，返回可直接播放的本地文件。 */
    private fun cacheMedia(m: Msg, nameHint: String, done: (File?) -> Unit) {
        val local = localFileOf(m)
        if (local != null) {
            done(local)
            return
        }
        val rawLocal = m.localPath
        if (rawLocal.startsWith("content:")) {
            Thread {
                try {
                    val dir = File(cacheDir, "media")
                    if (!dir.exists()) dir.mkdirs()
                    var ext = MimeTypeMap.getFileExtensionFromUrl(nameHint)
                    if (ext.isEmpty()) ext = "bin"
                    val base = (m.msgId.ifEmpty { m.localId.ifEmpty { m.ts.toString() } })
                    val out = File(dir, "c" + Math.abs(base.hashCode()) + "." + ext)
                    if (!out.exists() || out.length() == 0L) {
                        val part = File(out.path + ".part")
                        if (part.exists()) part.delete()
                        contentResolver.openInputStream(Uri.parse(rawLocal)).use { input ->
                            if (input == null) throw IllegalStateException("读不到这个文件")
                            FileOutputStream(part).use { o -> input.copyTo(o) }
                        }
                        if (!part.renameTo(out)) {
                            part.inputStream().use { i -> out.outputStream().use { o -> i.copyTo(o) } }
                            part.delete()
                        }
                    }
                    runOnUiThread { done(out) }
                } catch (e: Exception) {
                    runOnUiThread {
                        Ui.notice(this@ThreadActivity, mediaFailText(m) + Err.friendly(e.message ?: ""))
                        done(null)
                    }
                }
            }.start()
            return
        }
        if (TextUtils.isEmpty(m.mediaUrl) || "/" == m.mediaUrl) {
            done(null)
            return
        }
        // 旧版本留下过“/”开头的坏 URL，不能再丢给网络层去报 Expected URL scheme。
        if (m.mediaUrl.startsWith("/") || m.mediaUrl.startsWith("file:")) {
            Ui.notice(this@ThreadActivity, "这条附件在本机已不存在，请对方重新发一次")
            done(null)
            return
        }
        Thread {
            try {
                val dir = File(cacheDir, "media")
                if (!dir.exists()) dir.mkdirs()
                var ext = MimeTypeMap.getFileExtensionFromUrl(nameHint)
                if (ext.isEmpty()) ext = "bin"
                val base = (m.msgId.ifEmpty { m.localId.ifEmpty { m.ts.toString() } })
                val out = File(dir, "m" + Math.abs(base.hashCode()) + "." + ext)
                // 之前只要文件长度 > 0 就直接复用，断网留下的半截语音会永久“播放失败”。
                // 现在按服务器给的大小校验；大小未知时保留旧文件，播放失败会清掉重下。
                val expected = m.mediaSize
                val valid = out.exists() && out.length() > 0 &&
                    (expected <= 0 || out.length() == expected)
                if (!valid) {
                    if (out.exists()) out.delete()
                    val part = File(out.path + ".part")
                    if (part.exists()) part.delete()
                    backend.openMedia(m.mediaUrl).use { input ->
                        FileOutputStream(part).use { o ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                o.write(buf, 0, n)
                            }
                            o.flush()
                        }
                    }
                    if (!part.exists() || part.length() == 0L) {
                        part.delete()
                        throw java.io.IOException("下载到的文件是空的")
                    }
                    if (expected > 0 && part.length() != expected) {
                        val got = part.length()
                        part.delete()
                        throw java.io.IOException("下载不完整（" + got + "/" + expected + " 字节）")
                    }
                    if (!part.renameTo(out)) {
                        part.inputStream().use { i -> out.outputStream().use { o -> i.copyTo(o) } }
                        part.delete()
                    }
                }
                runOnUiThread { done(out) }
            } catch (e: Exception) {
                runOnUiThread {
                    Ui.notice(this@ThreadActivity, mediaFailText(m) + Err.friendly(e.message ?: ""))
                    done(null)
                }
            }
        }.start()
    }

    /** 出错的提示必须说对类型：语音不能显示“图片下载失败”。 */
    private fun mediaFailText(m: Msg): String = when (m.kind) {
        "image" -> "图片打不开："
        "video" -> "视频打不开："
        "audio" -> "语音打不开："
        else -> "附件打不开："
    }

    private fun mediaMime(m: Msg, file: File): String {
        val ex = extraOf(m)
        val fromExtra = ex?.optString("mime").orEmpty()
        if (fromExtra.isNotEmpty()) return fromExtra
        val ext = MimeTypeMap.getFileExtensionFromUrl(file.name)
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
    }

    private fun openVideo(m: Msg) {
        val root = findViewById<ViewGroup>(android.R.id.content)
        val holder = FrameLayout(this)
        holder.tag = "videoOverlay"
        holder.setBackgroundColor(0xFF000000.toInt())
        val playerView = PlayerView(this)
        playerView.setBackgroundColor(0xFF000000.toInt())
        holder.addView(
            playerView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        )
        val close = Ui.text(this, "关闭", 14f, 0xFFFFFFFF.toInt())
        close.setPadding(Ui.dp(this, 14f), Ui.dp(this, 14f), Ui.dp(this, 14f), Ui.dp(this, 14f))
        holder.addView(close, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END
        ))
        close.setOnClickListener {
            try {
                videoPlayer?.stop()
                videoPlayer?.release()
            } catch (_: Exception) {}
            videoPlayer = null
            holder.removeAllViews()
            root.removeView(holder)
        }
        val save = Ui.text(this, "保存", 14f, 0xFFFFFFFF.toInt())
        save.setPadding(Ui.dp(this, 14f), Ui.dp(this, 14f), Ui.dp(this, 14f), Ui.dp(this, 14f))
        holder.addView(save, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START
        ))
        save.setOnClickListener { saveMedia(m) }
        val tip = Ui.text(this, "正在准备视频…", 13f, 0xFFFFFFFF.toInt())
        tip.setPadding(Ui.dp(this, 16f), Ui.dp(this, 16f), 0, 0)
        holder.addView(tip)
        root.addView(holder, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        cacheMedia(m, m.body.ifEmpty { "video.mp4" }) { f ->
            if (f == null) {
                tip.text = "视频下载失败"
                return@cacheMedia
            }
            tip.visibility = View.GONE
            val player = ExoPlayer.Builder(this).build()
            videoPlayer = player
            playerView.player = player
            player.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    Ui.notice(this@ThreadActivity, "内置播放器不支持这个视频编码，正在用系统播放器打开")
                    showVideoFallback(m, f)
                }
            })
            player.setMediaItem(MediaItem.fromUri(Uri.fromFile(f)))
            player.prepare()
            player.playWhenReady = true
        }
    }

    private fun showVideoFallback(m: Msg, f: File) {
        try {
            val uri = FileProvider.getUriForFile(this, packageName + ".files", f)
            val i = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, mediaMime(m, f))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(i, "用其他播放器打开"))
        } catch (_: Exception) {
            Ui.notice(this, "没有能播放这种视频的应用")
        }
    }

    private fun openAudio(m: Msg) {
        val root = findViewById<ViewGroup>(android.R.id.content)
        val holder = FrameLayout(this)
        holder.setBackgroundColor(0xAA000000.toInt())
        holder.setOnClickListener { holder.removeAllViews(); root.removeView(holder) }
        val card = Ui.col(this)
        card.background = Theme.panel(this, Theme.SURF, Theme.LINE, 16f, 1.6f, 5f)
        card.setPadding(Ui.dp(this, 16f), Ui.dp(this, 14f), Ui.dp(this, 16f), Ui.dp(this, 14f))
        val title = Ui.text(this, "语音消息", 15f, Theme.INK)
        title.typeface = Theme.BOLD
        card.addView(title)
        val seek = SeekBar(this)
        card.addView(seek, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        val time = Ui.mono(this, "正在准备…", 10f, Theme.SUB)
        card.addView(time)
        val btn = Ui.primary(this, "播放", null)
        card.addView(btn)
        val closeTop = Ui.outline(this, "关闭") {
            try { audioPlayer?.stop() } catch (_: Exception) {}
            try { audioPlayer?.release() } catch (_: Exception) {}
            audioPlayer = null
            root.removeView(holder)
        }
        card.addView(closeTop)
        holder.tag = "audioOverlay"
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        )
        lp.leftMargin = Ui.dp(this, 26f)
        lp.rightMargin = Ui.dp(this, 26f)
        holder.addView(card, lp)
        root.addView(holder, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        card.setOnClickListener { }
        fun fmt(ms: Int): String {
            val s = ms / 1000
            return String.format("%d:%02d", s / 60, s % 60)
        }
        fun loadAndPlay(attempt: Int) {
            cacheMedia(m, m.body.ifEmpty { "voice.m4a" }) { f ->
                if (f == null) {
                    time.text = "语音下载失败（网络或服务器）"
                    return@cacheMedia
                }
                val player = android.media.MediaPlayer()
                audioPlayer = player
                try {
                    player.setDataSource(f.absolutePath)
                    player.setOnPreparedListener { p ->
                        val total = p.duration.coerceAtLeast(0)
                        time.text = "0:00 / " + fmt(total)
                        seek.max = 1000
                        btn.text = "暂停"
                        p.start()
                        val h = Handler(Looper.getMainLooper())
                        val tick = object : Runnable {
                            override fun run() {
                                if (p.isPlaying) {
                                    seek.progress = if (total > 0) p.currentPosition * 1000 / total else 0
                                    time.text = fmt(p.currentPosition) + " / " + fmt(total)
                                    h.postDelayed(this, 300)
                                }
                            }
                        }
                        h.post(tick)
                        btn.setOnClickListener {
                            if (p.isPlaying) {
                                p.pause(); btn.text = "继续"
                            } else {
                                p.start(); btn.text = "暂停"; h.post(tick)
                            }
                        }
                        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                                if (fromUser && total > 0) p.seekTo(total * progress / 1000)
                            }
                            override fun onStartTrackingTouch(sb: SeekBar?) { }
                            override fun onStopTrackingTouch(sb: SeekBar?) { }
                        })
                        p.setOnCompletionListener { btn.text = "重播"; seek.progress = 0 }
                        holder.setOnClickListener(null)
                        val close = Ui.text(this, "关闭", 13f, Theme.SUB)
                        close.setPadding(0, Ui.dp(this, 10f), 0, 0)
                        close.gravity = Gravity.CENTER
                        close.setOnClickListener {
                            try { p.stop() } catch (_: Exception) {}
                            p.release()
                            if (audioPlayer === p) audioPlayer = null
                            holder.removeAllViews()
                            root.removeView(holder)
                        }
                        card.addView(close)
                    }
                    player.setOnErrorListener { _, _, _ ->
                        try { player.release() } catch (_: Exception) {}
                        if (audioPlayer === player) audioPlayer = null
                        if (attempt == 0 && isMediaCache(f)) {
                            // 半截缓存或旧文件先清掉，再重新下载一次。
                            f.delete()
                            time.text = "语音文件损坏，正在重新下载…"
                            loadAndPlay(1)
                        } else {
                            time.text = "语音无法解码（客户端格式问题）"
                            Ui.notice(this, "内置播放器无法解码这个语音，可点“用系统播放器打开”")
                            showAudioFallback(m, f)
                        }
                        true
                    }
                    player.prepareAsync()
                } catch (e: Exception) {
                    try { player.release() } catch (_: Exception) {}
                    if (audioPlayer === player) audioPlayer = null
                    time.text = "语音播放失败（客户端解码问题）"
                    Ui.notice(this, "语音播放失败：" + Err.friendly(e.message ?: ""))
                }
            }
        }
        loadAndPlay(0)
    }

    private fun isMediaCache(f: File): Boolean {
        return try {
            f.canonicalPath.startsWith(File(cacheDir, "media").canonicalPath)
        } catch (_: Exception) {
            false
        }
    }

    /** 内置解码器不支持时，至少让系统播放器/VLC 之类能接手，而不是只剩一句“播放失败”。 */
    private fun showAudioFallback(m: Msg, f: File) {
        try {
            val uri = FileProvider.getUriForFile(this, packageName + ".files", f)
            val i = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, mediaMime(m, f))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(i, "用其他播放器打开"))
        } catch (_: Exception) {
            Ui.notice(this, "没有能播放这种音频的应用")
        }
    }

    /** 保存图片/视频/语音/文件到系统“下载”或对应媒体库。 */
    private fun saveMedia(m: Msg) {
        val name = if (TextUtils.isEmpty(m.body)) {
            when (m.kind) {
                "image" -> "weavechat-image.jpg"
                "video" -> "weavechat-video.mp4"
                "audio" -> "weavechat-voice.m4a"
                else -> "weavechat-file"
            }
        } else m.body
        cacheMedia(m, name) { f ->
            if (f == null) return@cacheMedia
            try {
                if (android.os.Build.VERSION.SDK_INT < 29) {
                    val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
                    if (!dir.exists()) dir.mkdirs()
                    val out = File(dir, name)
                    f.inputStream().use { input -> out.outputStream().use { o -> input.copyTo(o) } }
                    Ui.notice(this, "已保存到 " + out.absolutePath)
                    return@cacheMedia
                }
                val resolver = contentResolver
                val mime = mediaMime(m, f)
                val values = ContentValues()
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                values.put(MediaStore.MediaColumns.MIME_TYPE, mime)
                values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/WeaveChat")
                values.put(MediaStore.MediaColumns.IS_PENDING, 1)
                val uri = resolver.insert(MediaStore.Files.getContentUri("external"), values)
                    ?: throw java.io.IOException("无法创建下载文件")
                resolver.openOutputStream(uri)?.use { out ->
                    f.inputStream().use { input -> input.copyTo(out) }
                }
                val done = ContentValues()
                done.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, done, null, null)
                Ui.notice(this, "已保存到「下载/WeaveChat」")
            } catch (e: Exception) {
                // Android 10 以下没有 Downloads 集合，退回应用自己的下载目录，至少文件不会丢。
                try {
                    val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
                    if (!dir.exists()) dir.mkdirs()
                    val out = File(dir, name)
                    f.inputStream().use { input -> out.outputStream().use { o -> input.copyTo(o) } }
                    Ui.notice(this, "已保存到 " + out.absolutePath)
                } catch (e2: Exception) {
                    Ui.notice(this, "保存失败：" + Err.friendly(e2.message ?: ""))
                }
            }
        }
    }

    /** 附件：先按真实类型预览/播放，再交给系统或内置查看器；不再一上来就下载失败。 */
    private fun openAttachment(m: Msg) {
        val local = localFileOf(m)
        if (local != null) {
            openLocalMedia(local, m)
            return
        }
        // 相册/文件选择器给出的 content://，直接交给系统打开。
        val lp = m.localPath
        if (lp.startsWith("content:")) {
            try {
                val name = m.body.ifEmpty { "file" }
                val mime = mimeOf(name)
                val i = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(Uri.parse(lp), mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(Intent.createChooser(i, "打开文件"))
                return
            } catch (_: Exception) {
            }
        }
        if (TextUtils.isEmpty(m.mediaUrl) || "/" == m.mediaUrl) {
            Ui.notice(this, "这条附件没有可下载的地址")
            return
        }
        val previewKind = mediaKindOf(fileNameOf(m), m)
        Ui.notice(
            this,
            if (previewKind == "image" || previewKind == "video" || previewKind == "audio")
                "正在准备预览…" else "开始下载…"
        )
        cacheMedia(m, fileNameOf(m)) { f ->
            if (f == null) return@cacheMedia
            openLocalMedia(f, m)
        }
    }

    private fun localFileOf(m: Msg): File? {
        fun check(raw: String): File? {
            if (raw.isEmpty()) return null
            try {
                if (raw.startsWith("file:")) {
                    val f = File(Uri.parse(raw).path ?: return null)
                    return if (f.exists() && f.length() > 0) f else null
                }
                if (raw.startsWith("/")) {
                    val f = File(raw)
                    return if (f.exists() && f.length() > 0) f else null
                }
            } catch (_: Exception) {
            }
            return null
        }
        return check(m.localPath) ?: check(m.mediaUrl)
    }

    private fun fileNameOf(m: Msg): String {
        val ex = extraOf(m)
        val fromEx = ex?.optString("filename").orEmpty()
        if (fromEx.isNotEmpty()) return fromEx
        val b = m.body.trim()
        if (b.isNotEmpty() && !b.contains('\n') && b.length <= 120) return b
        return "file"
    }

    private fun mimeOf(name: String): String {
        val ext = MimeTypeMap.getFileExtensionFromUrl(name)
        val mime = if (ext.isEmpty()) null else MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        return mime ?: "*/*"
    }

    private fun mediaKindOf(name: String, m: Msg): String {
        if (m.kind == "image" || m.kind == "video" || m.kind == "audio") return m.kind
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif" -> "image"
            "mp4", "mov", "mkv", "webm", "3gp", "m4v", "avi", "ts" -> "video"
            "mp3", "m4a", "aac", "ogg", "opus", "wav", "amr", "flac", "wma" -> "audio"
            else -> "file"
        }
    }

    private fun openLocalMedia(f: File, m: Msg) {
        val name = fileNameOf(m)
        when (mediaKindOf(name, m)) {
            "image" -> {
                m.localPath = f.absolutePath
                showImage(m)
            }
            "video" -> {
                m.localPath = f.absolutePath
                openVideo(m)
            }
            "audio" -> {
                m.localPath = f.absolutePath
                openAudio(m)
            }
            else -> {
                try {
                    val uri = FileProvider.getUriForFile(this, packageName + ".files", f)
                    val i = Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, mimeOf(name))
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    startActivity(Intent.createChooser(i, "打开文件"))
                } catch (_: Exception) {
                    Ui.notice(this, "没有能打开这种文件的应用")
                }
            }
        }
    }

    // ---------------- Core 回调 ----------------

    override fun onSessionsChanged() {
    }

    override fun onMessagesChanged(accountId: String, peerId: String) {
        if (!::account.isInitialized || account.id != accountId) return
        if (!::session.isInitialized || session.peerId != peerId) return
        runOnUiThread {
            if (isFinishing) return@runOnUiThread
            // 一次 sync 可能带回几十条消息；每条都重建列表会把主线程刷爆。
            // 合并到 100ms 一次，点击/返回才不会被消息刷新拖住。
            refreshAtBottom = atBottom()
            refreshHandler.removeCallbacks(refreshRunnable)
            refreshHandler.postDelayed(refreshRunnable, 100)
            refreshHandler.removeCallbacks(headerRunnable)
            refreshHandler.postDelayed(headerRunnable, 120)
        }
    }

    override fun onPresenceChanged(accountId: String, peerId: String, userId: String, presence: String, status: String) {
        if (accountId != account.id || peerId != session.peerId) return
        runOnUiThread {
            memberStatus[userId] = arrayOf(presence, status)
            if (session.peerId == userId || session.address() == userId) {
                session.presence = presence
                session.status = status
                updateHeader()
            }
            if (memberRowsBox != null) resetMemberBatch()
        }
    }

    override fun onToast(text: String) {
        if (text.isEmpty() || isFinishing) return
        runOnUiThread { if (!isFinishing) Ui.notice(this, text) }
    }

    override fun onConnectionChanged(accountId: String?, state: Int, detail: String?) {
        if (!::account.isInitialized || accountId != account.id) return
        val was = lastConnState
        lastConnState = state
        runOnUiThread {
            if (isFinishing) return@runOnUiThread
            updateHeader()
            if (state == Core.ST_ONLINE && was != Core.ST_ONLINE && ::session.isInitialized) {
                // 断网时打开聊天页，恢复网络后原来只在连接回调里换标题，
                // 历史消息不会重新拉；这里补一次，断网期间的消息才能出现。
                historyDone = false
                backend.loadHistory(session, 40)
                reload(false)
            }
        }
    }

    override fun onTyping(accountId: String, peerId: String, isTyping: Boolean) {
        if (!::account.isInitialized || account.id != accountId) return
        if (!::session.isInitialized || session.peerId != peerId) return
        // 群聊只认“具体到人”的输入状态；不知道是谁时宁可不显示，也不要笼统写“有人正在输入”。
        if (session.isGroup()) return
        runOnUiThread {
            if (isFinishing) return@runOnUiThread
            typing.text = if (isTyping) "对方正在输入…" else ""
            typing.removeCallbacks(hideTyping)
            if (isTyping) typing.postDelayed(hideTyping, 6000)
        }
    }

    override fun onTypingUsers(accountId: String, peerId: String, users: MutableList<String>) {
        if (!::session.isInitialized || session.peerId != peerId || !::account.isInitialized) return
        if (account.id != accountId) return
        runOnUiThread {
            if (isFinishing || !::typing.isInitialized) return@runOnUiThread
            typing.removeCallbacks(hideTyping)
            if (users.isEmpty()) {
                typing.text = ""
                return@runOnUiThread
            }
            val sb = StringBuilder()
            var n = 0
            for (uid in users) {
                if (uid == account.userId) continue
                if (n > 0) sb.append("、")
                var name = memberNames[uid]
                if (name.isNullOrEmpty()) {
                    name = if (uid.startsWith("@")) uid.substring(1).split(":")[0] else uid
                }
                sb.append(name)
                n++
                if (n >= 3) break
            }
            if (users.size > 3) sb.append(" 等 ").append(users.size).append(" 人")
            if (n == 0) {
                typing.text = ""
                return@runOnUiThread
            }
            typing.text = "$sb 正在输入…"
            typing.postDelayed(hideTyping, 7000)
        }
    }

    private val hideTyping = Runnable {
        if (::typing.isInitialized) typing.text = ""
    }

    override fun onResume() {
        super.onResume()
        if (!::session.isInitialized) return
        core.openPeer = session.peerId
        core.openAccount = account.id
        markRead()
        ImageCache.get(this).retryFailed()
        loadMemberAvatars()
        adapter.notifyDataSetChanged()
        updateHeader()
        fetchPresence(true)
        presenceTick?.let { avatar?.removeCallbacks(it) }
        presenceTick = object : Runnable {
            override fun run() {
                fetchPresence(true)
                avatar?.postDelayed(this, 12_000L)
            }
        }
        presenceTick?.let { avatar?.postDelayed(it, 12_000L) }
        refreshCallBanner()
        callBanner?.postDelayed(callBannerTick, 500)
    }

    private val callBannerTick = object : Runnable {
        override fun run() {
            refreshCallBanner()
            if (callBanner?.visibility == View.VISIBLE) callBanner?.postDelayed(this, 1000)
        }
    }

    override fun onPause() {
        super.onPause()
        callBanner?.removeCallbacks(callBannerTick)
        presenceTick?.let { avatar?.removeCallbacks(it) }
        presenceTick = null
        if (::core.isInitialized) {
            core.openPeer = null
            core.openAccount = null
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::input.isInitialized) outState.putString("draft", input.text.toString())
        outState.putInt("local_limit", localLimit)
        if (::adapter.isInitialized && ::list.isInitialized) {
            val lm = list.layoutManager as? LinearLayoutManager
            val first = lm?.findFirstVisibleItemPosition() ?: -1
            val m = if (first >= 0) adapter.data.getOrNull(first) else null
            if (m != null) {
                outState.putString("anchor_key", keyOf(m))
                val fv = lm?.findViewByPosition(first)
                outState.putInt("anchor_offset", if (fv != null) fv.top - list.paddingTop else 0)
            }
        }
        val r = replyTarget
        if (r != null) {
            outState.putBoolean("has_reply", true)
            outState.putString("reply_to", r.msgId)
            outState.putString("reply_sender_id", r.senderId)
            outState.putString("reply_sender", r.senderName)
            outState.putString("reply_body", r.body)
            outState.putString("reply_kind", r.kind)
            outState.putString("reply_media", r.mediaUrl)
        }
    }

    override fun onDestroy() {
        try {
            recorder?.stop()
        } catch (_: Exception) {
        }
        try {
            recorder?.release()
        } catch (_: Exception) {
        }
        recorder = null
        voiceFile?.delete()
        voiceFile = null
        try {
            audioPlayer?.release()
            try { inlinePlayer?.release() } catch (_: Exception) {}
            inlinePlayer = null
        } catch (_: Exception) {
        }
        audioPlayer = null
        // 页面销毁时停掉视频播放器和语音试听，否则声音会一直放到结束
        try { videoPlayer?.stop(); videoPlayer?.release() } catch (_: Exception) {}
        videoPlayer = null
        try { voicePreviewPlayer?.release() } catch (_: Exception) {}
        voicePreviewPlayer = null
        if (::core.isInitialized) core.removeListener(this)
        super.onDestroy()
    }

    override fun finish() {
        Perf.start("返回收件箱")
        super.finish()
        overridePendingTransition(0, 0)
    }

    companion object {
        /** 头像 URL 的独立 tag key，避免和 selfAvatar 等语义 tag 冲突。 */
        private const val AVATAR_URL_TAG = 0x7f0f0001
        private const val REQ_IMAGE = 3001
        private const val REQ_FILE = 3002
        private const val REQ_VIDEO = 3003
        private const val REQ_CAMERA = 3004
        private const val REQ_VIDEO_CAPTURE = 3005
        private const val REQ_MIC = 3006
        private const val REQ_ROOM_AVATAR = 3007
        private const val REQ_BG = 3008
        private const val REQ_CUSTOM_STICKER = 3009
        private const val REQ_MEDIA = 3010

        private fun sameDay(a: Long, b: Long): Boolean {
            val ca = Calendar.getInstance()
            val cb = Calendar.getInstance()
            ca.timeInMillis = a
            cb.timeInMillis = b
            return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) &&
                ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR)
        }

        private fun dayLabel(ts: Long): String {
            val now = Calendar.getInstance()
            if (sameDay(ts, now.timeInMillis)) return "今天"
            now.add(Calendar.DAY_OF_YEAR, -1)
            if (sameDay(ts, now.timeInMillis)) return "昨天"
            val c = Calendar.getInstance()
            c.timeInMillis = ts
            val sameYear = c.get(Calendar.YEAR) == Calendar.getInstance().get(Calendar.YEAR)
            return (if (sameYear) "" else c.get(Calendar.YEAR).toString() + " 年 ") +
                (c.get(Calendar.MONTH) + 1) + " 月 " + c.get(Calendar.DAY_OF_MONTH) + " 日"
        }
    }
}


/** 本地视频首帧缩略图：只解码一帧，按文件路径缓存，避免列表滚动时反复解码。 */
private object VideoFrames {
    private val cache = LruCache<String, Bitmap>(24)
    private val exec = java.util.concurrent.Executors.newSingleThreadExecutor()

    fun load(path: String, cb: (Bitmap?) -> Unit) {
        val hit = cache.get(path)
        if (hit != null) {
            cb(hit)
            return
        }
        exec.execute {
            var r: MediaMetadataRetriever? = null
            try {
                r = MediaMetadataRetriever()
                r.setDataSource(path)
                val bmp = r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (bmp != null) cache.put(path, bmp)
                cb(bmp)
            } catch (_: Throwable) {
                cb(null)
            } finally {
                try { r?.release() } catch (_: Exception) {}
            }
        }
    }
}
