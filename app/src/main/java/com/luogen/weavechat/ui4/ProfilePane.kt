package com.luogen.weavechat.ui4

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.core.VCardInfo
import com.luogen.weavechat.proto.ChatBackend
import com.luogen.weavechat.proto.AuthDiscovery
import com.luogen.weavechat.proto.ServerLinks
import com.luogen.weavechat.proto.MatrixBackend
import com.luogen.weavechat.proto.XmppBackend
import com.luogen.weavechat.util.ImageCache
import com.luogen.weavechat.util.Perf
import java.io.File
import java.io.FileOutputStream

/** 「我」：资料卡、偏好开关、账号管理、关于。 */
class ProfilePane(
    c: Context,
    private val core: Core,
    private var account: Account,
    private val host: Host
) : ScrollView(c) {

    interface Host {
        fun onSwitched(a: Account)
        fun onLoggedOut()
        fun recreateAll()
        fun current(): Account
        fun openTab(i: Int)
    }

    private val page: LinearLayout
    private val big: Ui.Avatar
    private val nameView: TextView
    private val idView: TextView
    private val protoView: TextView
    private var bubbleValue: TextView? = null
    private var statusValue: TextView? = null
    private var callToneValue: TextView? = null
    private var videoToneValue: TextView? = null
    private var msgToneValue: TextView? = null
    private var editPreview: Ui.Avatar? = null
    private var editSheet: Sheet? = null

    init {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        clipToPadding = false
        core.ensureNotificationChannels()

        page = Ui.col(c)
        page.setPadding(Ui.dp(c, Theme.pagePaddingDp), Ui.dp(c, 4f), Ui.dp(c, Theme.pagePaddingDp), Ui.dp(c, 96f))
        addView(
            page,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        page.addView(Ui.display(c, "我"))
        page.addView(Ui.spacer(c, 16f))

        // 资料卡
        val card = Ui.card(c)
        card.setPadding(Ui.dp(c, 18f), Ui.dp(c, 18f), Ui.dp(c, 18f), Ui.dp(c, 16f))
        page.addView(card)

        val top = Ui.row(c)
        card.addView(top)
        big = Ui.Avatar(c)
        top.addView(big, LinearLayout.LayoutParams(Ui.dp(c, 62f), Ui.dp(c, 62f)))
        val info = Ui.col(c)
        val ilp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        ilp.leftMargin = Ui.dp(c, 14f)
        top.addView(info, ilp)
        nameView = Ui.title(c, "", 19f, Theme.INK)
        info.addView(nameView)
        idView = Ui.text(c, "", 12f, Theme.SUB)
        idView.setPadding(0, Ui.dp(c, 4f), 0, 0)
        info.addView(idView)
        protoView = Ui.title(c, "", 10f, Theme.ON_ACCENT)
        protoView.letterSpacing = 0.12f
        protoView.gravity = Gravity.CENTER
        protoView.typeface = Theme.BLACK
        protoView.background = Theme.panel(c, Theme.ACCENT, Theme.LINE, 5f, 1.2f, 1.5f)
        protoView.setPadding(Ui.dp(c, 8f), Ui.dp(c, 3f), Ui.dp(c, 8f), Ui.dp(c, 3f))
        val plp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        plp.topMargin = Ui.dp(c, 6f)
        info.addView(protoView, plp)

        card.addView(Ui.spacer(c, 14f))
        val actions = Ui.row(c)
        card.addView(actions)
        val edit = Ui.outline(c, "编辑资料") { editProfile() }
        val copy = Ui.outline(c, "复制 ID") { copyId() }
        val a1 = LinearLayout.LayoutParams(0, Ui.dp(c, 42f), 1f)
        a1.rightMargin = Ui.dp(c, 5f)
        val a2 = LinearLayout.LayoutParams(0, Ui.dp(c, 42f), 1f)
        a2.leftMargin = Ui.dp(c, 5f)
        actions.addView(edit, a1)
        actions.addView(copy, a2)

        page.addView(Ui.spacer(c, 10f))
        val statusCard = Ui.card(c)
        page.addView(statusCard)
        statusValue = row(statusCard, Glyph.INFO, "我的状态", statusSummary()) { editStatus() }
        row(statusCard, Glyph.LOCK, "谁可以看我的状态", visibilityLabel()) { pickVisibility() }

        page.addView(Ui.spacer(c, 20f))
        page.addView(Ui.label(c, "外观"))
        page.addView(Ui.spacer(c, 8f))
        val look = Ui.card(c)
        look.setPadding(Ui.dp(c, 12f), Ui.dp(c, 12f), Ui.dp(c, 12f), Ui.dp(c, 10f))
        page.addView(look)
        look.addView(Appearance.skinSection(context, Theme.skin) { picked ->
            if (picked != Theme.skin) {
                Theme.saveSkin(context, picked)
                host.recreateAll()
            }
        })
        bubbleValue = row(look, Glyph.CHAT, "聊天气泡", Appearance.bubbleSummary(core.chatPrefs, account.id, null)) {
            Appearance.showBubblePicker(context as Activity, core.chatPrefs, account.id, null, Runnable {
                bubbleValue?.text = Appearance.bubbleSummary(core.chatPrefs, account.id, null)
            })
        }

        page.addView(Ui.spacer(c, 20f))
        page.addView(Ui.label(c, "偏好"))
        page.addView(Ui.spacer(c, 8f))

        val prefs = Ui.card(c)
        page.addView(prefs)
        addSwitch(prefs, "深色界面", "八套界面都支持明暗", Theme.dark, Bool { v ->
            Theme.save(context, v)
            host.recreateAll()
        })
        addSwitch(prefs, "夜间自动深色", "到设定时间自动转深色，白天自动回浅色；默认关闭", Theme.autoDark, Bool { v ->
            Theme.setAutoDark(context, v)
            host.recreateAll()
        })
        val rangeValue = row(prefs, Glyph.MOON, "夜间时间段", timeRangeLabel()) {
            editDarkRange()
        }
        addSwitch(prefs, "护眼模式", "暖色蒙层，浅色/深色界面都能用；默认关闭", Theme.eyeStrength > 0, Bool { v ->
            Theme.setEye(context, if (v) 35 else 0)
            Theme.applyEye(context as Activity)
        })
        val eyeValue = row(prefs, Glyph.SUN, "护眼强度", if (Theme.eyeStrength > 0) Theme.eyeStrength.toString() + "%" else "已关闭") {
            editEyeStrength()
        }
        addSwitch(prefs, "环境光自动亮度", "按环境光调整本应用窗口亮度，不改系统全局亮度；默认关闭", Theme.autoBrightness, Bool { v ->
            Theme.setAutoBrightness(context, v)
            com.luogen.weavechat.ui4.AutoBrightness.attach(context as Activity)
        })
        addSwitch(prefs, "新消息通知", "锁屏和通知栏提醒", core.accounts.notifyEnabled(), Bool { v ->
            core.accounts.setNotifyEnabled(v)
            if (v) ensureNotificationPermission()
        })
        addSwitch(prefs, "私聊消息通知", "一对一聊天是否弹通知", core.notifyCategory("dm"), Bool { v ->
            core.setNotifyCategory("dm", v)
        })
        addSwitch(prefs, "群聊消息通知", "群/房间的普通消息是否弹通知", core.notifyCategory("group"), Bool { v ->
            core.setNotifyCategory("group", v)
        })
        addSwitch(prefs, "提及通知", "群里的 @我 / @所有人 是否弹通知", core.notifyCategory("mention"), Bool { v ->
            core.setNotifyCategory("mention", v)
        })
        addSwitch(prefs, "媒体消息通知", "图片、视频、语音、文件、贴纸是否弹通知", core.notifyCategory("media"), Bool { v ->
            core.setNotifyCategory("media", v)
        })
        addSwitch(prefs, "位置消息通知", "位置和实时位置是否弹通知", core.notifyCategory("location"), Bool { v ->
            core.setNotifyCategory("location", v)
        })
        addSwitch(prefs, "锁屏显示消息内容", "关闭后锁屏只显示有通知，不显示具体内容", core.lockScreenContentEnabled(), Bool { v ->
            core.setLockScreenContentEnabled(v)
        })
        addSwitch(prefs, "通知显示群名称", "关闭后群通知只写「群聊」，不暴露群名", core.notifyShow("group"), Bool { v ->
            core.setNotifyShow("group", v)
        })
        addSwitch(prefs, "通知显示发送者", "关闭后不显示是谁发的", core.notifyShow("sender"), Bool { v ->
            core.setNotifyShow("sender", v)
        })
        addSwitch(prefs, "通知显示消息内容", "关闭后只提示有新消息，不显示正文", core.notifyShow("content"), Bool { v ->
            core.setNotifyShow("content", v)
        })
        addSwitch(prefs, "桌面图标角标", "未读数字显示在桌面图标上", core.accounts.badgeEnabled(), Bool { v ->
            core.accounts.setBadgeEnabled(v)
            core.updateBadge()
        })
        row(prefs, Glyph.BELL, "系统通知设置", "权限、通知渠道与桌面图标角标") {
            val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            try {
                context.startActivity(i)
            } catch (_: Exception) {
                try {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
                    )
                } catch (_: Exception) {
                    Ui.notice(context as Activity, "系统没有开放通知设置页")
                }
            }
        }
        addSwitch(prefs, "发送已读回执", "告诉对方你已经看过", core.accounts.sendReadReceipts(), Bool { v ->
            core.accounts.setSendReadReceipts(v)
        })
        addSwitch(prefs, "共享输入状态", "让对方看到「正在输入」", core.accounts.sendTyping(), Bool { v ->
            core.accounts.setSendTyping(v)
        })
        addSwitch(prefs, "回车即发送", "不按发送键，回车上屏直接发", core.accounts.sendOnEnter(), Bool { v ->
            core.accounts.setSendOnEnter(v)
        })

        page.addView(Ui.spacer(c, 18f))
        page.addView(Ui.label(c, "存储"))
        page.addView(Ui.spacer(c, 8f))
        val storage = Ui.card(c)
        page.addView(storage)
        val storageValue = row(storage, Glyph.TRASH, "存储与缓存", "") {
            showStorage()
        }
        storageValue.text = storageSummary()

        page.addView(Ui.spacer(c, 18f))
        page.addView(Ui.label(c, "声音"))
        page.addView(Ui.spacer(c, 8f))
        val sounds = Ui.card(c)
        page.addView(sounds)
        callToneValue = row(sounds, Glyph.PHONE, "语音来电铃声", if (core.chatPrefs.callRingtone().isEmpty()) "默认" else "已自定义") {
            pickTone(true)
        }
        videoToneValue = row(sounds, Glyph.VIDEO, "视频来电铃声", if (core.chatPrefs.videoCallRingtone().isEmpty()) "跟随语音" else "已自定义") {
            pickVideoTone()
        }
        msgToneValue = row(sounds, Glyph.BELL, "消息提示音", if (core.chatPrefs.messageTone().isEmpty()) "默认" else "已自定义") {
            pickTone(false)
        }
        row(sounds, Glyph.CLOSE, "恢复默认声音", "语音、视频和消息都恢复系统默认") {
            core.chatPrefs.setCallRingtone("")
            core.chatPrefs.setVideoCallRingtone("")
            core.chatPrefs.setMessageTone("")
            callToneValue?.text = "默认"
            videoToneValue?.text = "跟随语音"
            msgToneValue?.text = "默认"
            com.luogen.weavechat.call.CallNotifications.install(context)
            Ui.notice(context as Activity, "已恢复默认声音")
        }

        page.addView(Ui.spacer(c, 22f))
        page.addView(Ui.label(c, "账号"))
        page.addView(Ui.spacer(c, 8f))
        val accounts = Ui.card(c)
        page.addView(accounts)
        rebuildAccounts(accounts)

        page.addView(Ui.spacer(c, 22f))
        page.addView(Ui.label(c, "关于"))
        page.addView(Ui.spacer(c, 8f))
        val about = Ui.card(c)
        page.addView(about)
        row(about, Glyph.INFO, "协议能力", if (account.isMatrix()) "Matrix" else "XMPP") {
            val d = Sheet.of(context as Activity)
                .title(if (account.isMatrix()) "Matrix 能力" else "XMPP 能力")
            d.note(core.ensureBackend(account).capabilityNote())
            d.cancelRow().show()
        }
        if (account.isMatrix()) {
            row(about, Glyph.LOCK, "加密诊断", "本机密钥与最近错误") {
                val b = core.ensureBackend(account)
                if (b is MatrixBackend) {
                    val d = Sheet.of(context as Activity).title("加密诊断")
                    d.note(b.cryptoDiagnostics())
                    val repair = b.cryptoRepairHint()
                    d.note(if (repair.isEmpty()) "" else "\n" + repair)
                    // 身份已经和服务器不一致时，重建本地库只会换一套新身份，
                    // 越重建越解不开；这里不再提供这个误导按钮。
                    if (repair.isEmpty()) {
                        d.item(Glyph.TRASH, "重建本机加密库（重建后可能需要重新登录）", Theme.DANGER) {
                            d.dismiss()
                            val done = b.resetCryptoNow()
                            val hint = if (done) b.cryptoRepairHint() else ""
                            Ui.notice(context as Activity, if (!done) "重建失败，请稍后再试"
                                else if (hint.isNotEmpty()) hint else "加密库已重建，正在重新同步房间密钥")
                        }
                    }
                    d.cancelRow().show()
                }
            }
            row(about, Glyph.INFO, "运行诊断", "点击/返回的实际耗时") {
                val d = Sheet.of(context as Activity).title("运行诊断")
                d.note(Perf.report())
                d.cancelRow().show()
            }
            row(about, Glyph.LOCK, "设备验证", "接收其他客户端的验证申请") {
                val i = Intent(context, VerifyActivity::class.java)
                i.putExtra("account", account.id)
                context.startActivity(i)
            }
            row(about, Glyph.USERS, "设备管理", "所有登录设备、改名、验证、删除") {
                val i = Intent(context, DeviceActivity::class.java)
                i.putExtra("account", account.id)
                context.startActivity(i)
            }
        } else {
            row(about, Glyph.USERS, "设备管理（OMEMO）", "所有 OMEMO 设备、指纹、本机备注") {
                val i = Intent(context, XmppDeviceActivity::class.java)
                i.putExtra("account", account.id)
                context.startActivity(i)
            }
            row(about, Glyph.LOCK, "OMEMO 加密诊断", "设备 ID、指纹、最近错误") {
                val b = core.ensureBackend(account)
                if (b is XmppBackend) {
                    val d = Sheet.of(context as Activity).title("OMEMO 加密诊断")
                    d.note(b.omemoDiagnostics())
                    d.item(Glyph.CHECK, "重建本机 OMEMO 设备密钥", Theme.ACCENT) {
                        d.dismiss()
                        if (b.rebuildOmemo()) {
                            Ui.notice(context as Activity, "正在重新发布 OMEMO 设备列表，几秒后再发一条加密消息")
                        } else {
                            Ui.notice(context as Activity, "OMEMO 还没就绪或连接已断开，请先确认账号在线")
                        }
                    }
                    d.cancelRow().show()
                }
            }
        }
        row(
            about, Glyph.BELL, "后台保活",
            if (core.ignoringBattery()) "已在允许名单里" else "允许后台常驻，消息才不漏"
        ) {
            if (core.ignoringBattery()) {
                Ui.notice(context as Activity, "已经在电池优化允许名单里，不需要再点")
                return@row
            }
            core.requestIgnoreBattery()
            Ui.notice(context as Activity, "已打开系统设置，请选择「允许」")
        }
        row(about, Glyph.BELL, "自启动与后台运行", "开机自启、被杀后复活、厂商白名单") {
            openKeepAlive()
        }
        row(about, Glyph.LOCK, "版本", com.luogen.weavechat.BuildConfig.VERSION_NAME) {
            val d = Sheet.of(context as Activity).title("织语 " + com.luogen.weavechat.BuildConfig.VERSION_NAME)
            d.note(
                "Matrix 端到端加密走官方 Rust 加密核心（Olm/Megolm），XMPP 走 TLS。\n" +
                    "2.1.4 修掉 Matrix 同步里每个在线状态事件都全表扫会话、逐条写库、反复刷新的问题；去掉全部图标的软件层；" +
                    "复用头像和气泡的绘制对象，减少每帧分配；返回改为直接 finish，窗口底色与画布一致，不再黑一下。\n" +
                    "Matrix 设备验证在「我 → 设备验证」里接收和比对数字。"
            )
            d.cancelRow().show()
        }

        refresh()
    }

    /** 系统不允许 App 自己给自己“授权”，但可以把对应设置页直接打开，少让用户自己找。 */
    private fun openKeepAlive() {
        val act = context as Activity
        val s = Sheet.of(act).title("自启动与后台运行")
            .note(
                "织语会常驻前台服务保持 Matrix / XMPP 长连接，开机和被杀后会尝试复活。\n" +
                    "但 Android 和厂商 ROM 仍可能拦截，需要你在系统里允许：自启动、后台活动、关联启动、忽略电池优化。"
            )
        s.item(Glyph.BELL, "允许忽略电池优化", Theme.ACCENT) {
            core.requestIgnoreBattery()
        }
        s.item(Glyph.INFO, "打开应用详情（权限/自启动）", Theme.INK) {
            try {
                val i = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                i.data = Uri.parse("package:" + act.packageName)
                act.startActivity(i)
            } catch (_: Exception) {
                Ui.notice(act, "打不开应用详情")
            }
        }
        s.item(Glyph.USERS, "厂商自启动管理", Theme.INK) {
            openOemAutostart(act)
        }
        s.cancelRow().show()
    }

    private fun openOemAutostart(act: Activity) {
        val candidates = arrayOf(
            "com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity",
            "com.huawei.systemmanager/com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            "com.huawei.systemmanager/com.huawei.systemmanager.optimize.process.ProtectActivity",
            "com.coloros.safecenter/com.coloros.safecenter.permission.startup.StartupAppListActivity",
            "com.coloros.safecenter/com.coloros.safecenter.startupapp.StartupAppListActivity",
            "com.oppo.safe/com.oppo.safe.permission.startup.StartupAppListActivity",
            "com.vivo.permissionmanager/com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
            "com.iqoo.secure/com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
            "com.meizu.safe/com.meizu.safe.permission.SmartBGActivity",
            "com.samsung.android.lool/com.samsung.android.sm.ui.battery.BatteryActivity"
        )
        for (c in candidates) {
            try {
                val i = Intent()
                i.setClassName(c.substringBefore("/"), c.substringAfter("/"))
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                act.startActivity(i)
                return
            } catch (_: Exception) {
            }
        }
        try {
            val i = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            i.data = Uri.parse("package:" + act.packageName)
            act.startActivity(i)
            Ui.notice(act, "这台手机没有公开的自启动页，请在应用详情里允许自启动和后台活动")
        } catch (_: Exception) {
            Ui.notice(act, "请在系统设置里允许织语自启动和后台运行")
        }
    }

    private fun statusSummary(): String {
        val p = core.chatPrefs.myPresence(account.id)
        val t = core.chatPrefs.myStatus(account.id)
        val v = core.chatPrefs.statusVisibility(account.id)
        if (v == "none") return "不公开"
        return PresenceText.full(p, t).ifEmpty { "在线" }
    }

    private fun visibilityLabel(): String = when (core.chatPrefs.statusVisibility(account.id)) {
        "none" -> "不公开"
        "contacts" -> if (account.isMatrix()) "共同房间可见" else "联系人可见"
        else -> "所有人可见"
    }

    private fun editStatus() {
        val act = context as Activity
        val d = Sheet.of(act).title("我的状态")
            .note(
                "状态会随在线状态一起发给对方。XMPP 通过 presence 广播，Matrix 通过服务器 presence 接口。\n" +
                    "Matrix 没有“仅联系人”这个服务器概念，选“仅联系人”时按共同房间可见处理；这是协议边界，不是假装成功。"
            )
        val curP = core.chatPrefs.myPresence(account.id)
        val curT = core.chatPrefs.myStatus(account.id)
        d.item(Glyph.CHECK, "在线" + (if (curP == "online") " · 当前" else ""), Theme.INK) {
            applyStatus("online", "")
        }
        d.item(Glyph.MOON, "离开" + (if (curP == "away") " · 当前" else ""), Theme.INK) {
            applyStatus("away", curT)
        }
        d.item(Glyph.CLOSE, "忙碌" + (if (curP == "busy") " · 当前" else ""), Theme.INK) {
            applyStatus("busy", curT)
        }
        d.item(Glyph.LOCK, "不公开在线状态", Theme.SUB) {
            applyStatus("invisible", "", "none")
        }
        d.item(Glyph.EDIT, "自定义状态…", Theme.ACCENT) { customStatus() }
        d.group("当前：" + statusSummary())
        d.cancelRow().show()
    }

    private fun customStatus() {
        val act = context as Activity
        val d = Sheet.of(act).title("自定义状态")
        val f = Ui.Field(act, "状态文字", "例如：在开会，稍后回复")
        f.setText(core.chatPrefs.myStatus(account.id))
        f.edit.filters = arrayOf(android.text.InputFilter.LengthFilter(60))
        d.custom(f.box)
        d.note("最多 60 个字；对方是否能看到，取决于下面的可见范围。")
        val save = Ui.primary(act, "保存状态") {
            d.dismiss()
            applyStatus(core.chatPrefs.myPresence(account.id), f.value())
        }
        d.footer(save, "取消").show()
    }

    private fun pickVisibility() {
        val act = context as Activity
        val cur = core.chatPrefs.statusVisibility(account.id)
        val d = Sheet.of(act).title("谁可以看我的状态")
        d.item(Glyph.USERS, "所有人可见" + (if (cur == "all") " · 当前" else ""), Theme.INK) {
            applyStatus(core.chatPrefs.myPresence(account.id), core.chatPrefs.myStatus(account.id), "all")
        }
        val contacts = if (account.isMatrix()) "仅共同房间可见" else "仅联系人可见"
        d.item(Glyph.USERS, contacts + (if (cur == "contacts") " · 当前" else ""), Theme.INK) {
            applyStatus(core.chatPrefs.myPresence(account.id), core.chatPrefs.myStatus(account.id), "contacts")
        }
        d.item(Glyph.LOCK, "不公开" + (if (cur == "none") " · 当前" else ""), Theme.SUB) {
            applyStatus("invisible", "", "none")
        }
        d.note("XMPP 只能向花名册和群成员广播；Matrix 只能向共同房间的人暴露。没有共同房间的人看不到，这是协议本身的上限。")
        d.cancelRow().show()
    }

    /** Android 13 起通知是运行时权限；开关打开时顺带补申请，避免只改了本地布尔值。 */
    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return
        val act = context as? Activity ?: return
        if (act.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        act.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 9102)
    }

    private fun applyStatus(p: String, text: String, visibility: String = core.chatPrefs.statusVisibility(account.id)) {
        val act = context as Activity
        // 本地先落盘并刷新，切回消息页立刻就是新状态；服务器回包只负责确认同步，
        // 不再让界面等 presence 往返。失败时会恢复旧值并在 onErr 里提示。
        val oldP = core.chatPrefs.myPresence(account.id)
        val oldT = core.chatPrefs.myStatus(account.id)
        val oldV = core.chatPrefs.statusVisibility(account.id)
        core.chatPrefs.setMyStatus(account.id, p, text, visibility)
        statusValue?.text = statusSummary()
        core.ensureBackend(account).setStatus(p, text, visibility, object : ChatBackend.Callback<String> {
            override fun onOk(value: String) {
                act.runOnUiThread {
                    statusValue?.text = statusSummary()
                    Ui.notice(act, "状态已更新")
                }
            }

            override fun onErr(message: String) {
                act.runOnUiThread {
                    core.chatPrefs.setMyStatus(account.id, oldP, oldT, oldV)
                    statusValue?.text = statusSummary()
                    Ui.notice(act, "状态没有同步：" + message)
                }
            }
        })
    }

    private fun pickTone(call: Boolean) {
        val act = context as Activity
        val i = Intent(android.media.RingtoneManager.ACTION_RINGTONE_PICKER)
        i.putExtra(
            android.media.RingtoneManager.EXTRA_RINGTONE_TYPE,
            if (call) android.media.RingtoneManager.TYPE_RINGTONE
            else android.media.RingtoneManager.TYPE_NOTIFICATION
        )
        i.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
        i.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
        i.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TITLE, if (call) "选择来电铃声" else "选择消息提示音")
        val cur = if (call) core.chatPrefs.callRingtone() else core.chatPrefs.messageTone()
        if (cur.isNotEmpty()) {
            try { i.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(cur)) } catch (_: Exception) {}
        }
        act.startActivityForResult(i, if (call) 2002 else 2003)
    }

    private fun pickVideoTone() {
        val act = context as Activity
        val i = Intent(android.media.RingtoneManager.ACTION_RINGTONE_PICKER)
        i.putExtra(
            android.media.RingtoneManager.EXTRA_RINGTONE_TYPE,
            android.media.RingtoneManager.TYPE_RINGTONE
        )
        i.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
        i.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
        i.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TITLE, "选择视频来电铃声")
        val cur = core.chatPrefs.videoCallRingtone()
        if (cur.isNotEmpty()) {
            try { i.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(cur)) } catch (_: Exception) {}
        }
        act.startActivityForResult(i, 2004)
    }

    fun onTonePicked(req: Int, uri: Uri?) {
        val act = context as Activity
        val value = uri?.toString().orEmpty()
        if (req == 2002) {
            core.chatPrefs.setCallRingtone(value)
            callToneValue?.text = if (value.isEmpty()) "默认" else "已自定义"
            // 通知通道的声音创建后不可改，必须用新通道重新注册。
            com.luogen.weavechat.call.CallNotifications.install(act)
            Ui.notice(act, if (value.isEmpty()) "来电铃声已恢复默认" else "来电铃声已更新")
        } else if (req == 2003) {
            core.chatPrefs.setMessageTone(value)
            msgToneValue?.text = if (value.isEmpty()) "默认" else "已自定义"
            Ui.notice(act, if (value.isEmpty()) "消息提示音已恢复默认" else "消息提示音已更新")
        } else if (req == 2004) {
            core.chatPrefs.setVideoCallRingtone(value)
            videoToneValue?.text = if (value.isEmpty()) "跟随语音" else "已自定义"
            com.luogen.weavechat.call.CallNotifications.install(act)
            Ui.notice(act, if (value.isEmpty()) "视频铃声改为跟随语音来电" else "视频通话铃声已更新")
        }
    }

    // ---------------- 存储清理 ----------------

    private fun cacheFiles(): List<java.io.File> {
        val out = ArrayList<java.io.File>()
        context.cacheDir?.let { out.add(it) }
        context.externalCacheDir?.let { out.add(it) }
        return out
    }

    private fun dirSize(f: java.io.File?): Long {
        if (f == null || !f.exists()) return 0
        if (f.isFile) return f.length()
        var n = 0L
        try {
            f.listFiles()?.forEach { n += dirSize(it) }
        } catch (_: Exception) {
        }
        return n
    }

    private fun fmtSize(n: Long): String {
        if (n < 1024) return n.toString() + " B"
        val kb = n / 1024.0
        if (kb < 1024) return String.format(java.util.Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(java.util.Locale.US, "%.1f MB", mb)
        return String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0)
    }

    private fun storageSummary(): String {
        val total = cacheFiles().sumOf { dirSize(it) }
        return "缓存 " + fmtSize(total) + " · 点这里清理"
    }

    private fun deleteTree(f: java.io.File?) {
        if (f == null || !f.exists()) return
        if (f.isDirectory) {
            try { f.listFiles()?.forEach { deleteTree(it) } } catch (_: Exception) {}
        }
        try { f.delete() } catch (_: Exception) {}
    }

    private fun clearCaches(mediaOnly: Boolean) {
        val targets = if (mediaOnly) {
            listOf(
                java.io.File(context.cacheDir, "media-cache"),
                java.io.File(context.cacheDir, "anim-stickers"),
                java.io.File(context.cacheDir, "stickers")
            )
        } else {
            cacheFiles()
        }
        for (f in targets) deleteTree(f)
        // cacheDir 子目录被删后目录本身也可能被删，重新建出来，避免后续写入失败。
        try { context.cacheDir?.mkdirs() } catch (_: Exception) {}
        try { context.externalCacheDir?.mkdirs() } catch (_: Exception) {}
        try { com.luogen.weavechat.util.ImageCache.get(context).clearMemory() } catch (_: Exception) {}
    }

    private fun showStorage() {
        val sh = Sheet.of(context as android.app.Activity).title("存储与缓存")
        val total = cacheFiles().sumOf { dirSize(it) }
        val media = dirSize(java.io.File(context.cacheDir, "media-cache")) +
            dirSize(java.io.File(context.cacheDir, "anim-stickers")) +
            dirSize(java.io.File(context.cacheDir, "stickers"))
        sh.note(
            "应用缓存 " + fmtSize(total) + "\n" +
                "其中图片/贴纸/视频缩略图 " + fmtSize(media) + "\n\n" +
                "清理缓存不会删除聊天记录、账号、已下载保存的附件；清理后图片会按需重新下载。"
        )
        sh.item(Glyph.IMAGE, "清理图片/贴纸/缩略图缓存（" + fmtSize(media) + "）", Theme.INK) {
            clearCaches(true)
            sh.dismiss()
            host.recreateAll()
            Ui.notice(context as Activity, "已清理图片缓存")
        }
        sh.item(Glyph.TRASH, "清理全部应用缓存（" + fmtSize(total) + "）", Theme.DANGER) {
            val c = Sheet.of(context as android.app.Activity).title("确认清理全部缓存？")
            c.note("会清掉临时文件、图片缓存、贴纸缓存和地图瓦片；聊天记录与账号不会删。")
            c.item(Glyph.CLOSE, "取消", Theme.SUB) { c.dismiss() }
            c.item(Glyph.TRASH, "确认清理", Theme.DANGER) {
                c.dismiss()
                sh.dismiss()
                clearCaches(false)
                host.recreateAll()
                Ui.notice(context as Activity, "已清理全部应用缓存")
            }
            c.show()
        }
        sh.cancelRow().show()
    }

    private fun timeRangeLabel(): String = hm(Theme.autoDarkStart) + " – " + hm(Theme.autoDarkEnd) + "，跨午夜也支持"

    private fun hm(minute: Int): String {
        val m = minute.coerceIn(0, 1439)
        return String.format(java.util.Locale.US, "%02d:%02d", m / 60, m % 60)
    }

    private fun parseHm(s: String): Int? {
        val t = s.trim().replace('：', ':')
        val a = t.split(':')
        if (a.size != 2) return null
        val h = a[0].toIntOrNull() ?: return null
        val m = a[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }

    private fun editDarkRange() {
        val sh = Sheet.of(context as android.app.Activity).title("夜间自动深色时间段")
        val start = Ui.field(context, "开始时间", "例如 21:00")
        val end = Ui.field(context, "结束时间（可跨午夜）", "例如 07:00")
        start.setText(hm(Theme.autoDarkStart))
        end.setText(hm(Theme.autoDarkEnd))
        sh.custom(start.box)
        sh.custom(end.box)
        sh.note("到开始时间自动切深色，到结束时间自动回浅色；如果正在使用，会在下一分钟自动切换。")
        sh.item(Glyph.CHECK, "保存时间段", Theme.ACCENT) {
            val s = parseHm(start.value())
            val e = parseHm(end.value())
            if (s == null || e == null) {
                Ui.notice(context as Activity, "时间要写成 HH:MM，例如 21:00")
                return@item
            }
            if (s == e) {
                Ui.notice(context as Activity, "开始和结束不能一样")
                return@item
            }
            Theme.setAutoDark(context, true, s, e)
            sh.dismiss()
            host.recreateAll()
        }
        sh.cancelRow().show()
    }

    private fun editEyeStrength() {
        val sh = Sheet.of(context as android.app.Activity).title("护眼强度")
        val col = Ui.col(context)
        col.setPadding(Ui.dp(context, 18f), Ui.dp(context, 6f), Ui.dp(context, 18f), Ui.dp(context, 6f))
        val label = Ui.text(context, if (Theme.eyeStrength > 0) Theme.eyeStrength.toString() + "%" else "已关闭", 13f, Theme.SUB)
        col.addView(label)
        val seek = android.widget.SeekBar(context)
        seek.max = 100
        seek.progress = Theme.eyeStrength.coerceIn(0, 100)
        col.addView(seek)
        seek.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                val v = progress.coerceIn(0, 100)
                label.text = if (v == 0) "已关闭" else v.toString() + "%"
                Theme.setEye(context, v)
                Theme.applyEye(context as Activity)
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })
        sh.custom(col)
        sh.note("0% 就是关闭；建议 20%–40%。蒙层不拦截触摸，浅色和深色界面都生效。")
        sh.item(Glyph.CHECK, "完成", Theme.ACCENT) { sh.dismiss() }
        sh.cancelRow().show()
    }

    private fun addSwitch(parent: LinearLayout, title: String, sub: String, def: Boolean, on: Bool) {
        val r = Ui.SwitchRow(context, title, sub, def, null)
        r.onChange { v -> on.set(v) }
        parent.addView(r)
        parent.addView(Ui.hair(context, 18f))
    }

    private fun interface Bool {
        fun set(v: Boolean)
    }

    private fun row(parent: LinearLayout, g: Glyph, title: String, value: String, click: Runnable): TextView {
        // 标题和说明改成上下两行：横排时中文说明一长就被挤成多行，
        // 行高被撑大，卡片里就会出现一大片空白。
        val r = Ui.row(context)
        r.setPadding(
            Ui.dp(context, 16f), Ui.dp(context, 11f),
            Ui.dp(context, 16f), Ui.dp(context, 11f)
        )
        r.addView(Ui.icon(context, g, Theme.SUB, 18f))
        val col = Ui.col(context)
        val clp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        clp.leftMargin = Ui.dp(context, 12f)
        r.addView(col, clp)
        col.addView(Ui.title(context, title, 14f, Theme.INK))
        val v = Ui.text(context, value, 11.5f, Theme.SUB)
        v.maxLines = 2
        v.ellipsize = android.text.TextUtils.TruncateAt.END
        v.setPadding(0, Ui.dp(context, 3f), 0, 0)
        col.addView(v)
        Ui.tap(r, click)
        parent.addView(r)
        parent.addView(Ui.hair(context, 16f))
        return v
    }

    private fun rebuildAccounts(box: LinearLayout) {
        box.removeAllViews()
        // 当前账号第一，上次使用的账号第二，其余按最近使用时间排。
        val all = core.accounts.ordered(account.id)
        for (a in all) {
            val r = Ui.row(context)
            r.setPadding(
                Ui.dp(context, 14f), Ui.dp(context, 11f),
                Ui.dp(context, 10f), Ui.dp(context, 11f)
            )
            val av = Ui.Avatar(context)
            av.set(a.shortName())
            r.addView(av, LinearLayout.LayoutParams(Ui.dp(context, 38f), Ui.dp(context, 38f)))
            loadAvatar(av, a)
            val mid = Ui.col(context)
            val mlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            mlp.leftMargin = Ui.dp(context, 11f)
            r.addView(mid, mlp)
            val title = Ui.title(
                context,
                a.shortName() + (if (a.id == account.id) " · 当前" else ""),
                14f, Theme.INK
            )
            title.maxLines = 1
            title.ellipsize = android.text.TextUtils.TruncateAt.END
            mid.addView(title)
            val s = Ui.text(
                context,
                (if (a.isMatrix()) "Matrix" else "XMPP") + " · " + a.host(),
                11f, Theme.SUB
            )
            s.maxLines = 2
            s.ellipsize = android.text.TextUtils.TruncateAt.END
            s.setPadding(0, Ui.dp(context, 3f), 0, 0)
            mid.addView(s)
            val unread = core.db.totalUnread(a.id)
            if (unread > 0) {
                val n = Ui.text(context, if (unread > 99) "99+" else unread.toString(), 10f, Theme.BG)
                n.typeface = Theme.BLACK
                n.gravity = android.view.Gravity.CENTER
                n.background = Theme.panel(context, Theme.ACCENT, Theme.ACCENT, 10f, 0f, 0f)
                n.setPadding(Ui.dp(context, 6f), Ui.dp(context, 2f), Ui.dp(context, 6f), Ui.dp(context, 2f))
                r.addView(n)
            }
            val out = Ui.text(context, "退出", 11.5f, Theme.DANGER)
            out.setPadding(Ui.dp(context, 8f), Ui.dp(context, 8f), Ui.dp(context, 2f), Ui.dp(context, 8f))
            Ui.tap(out) { confirmLogout(a) }
            r.addView(out)
            Ui.press(r) {
                if (a.id != account.id) {
                    core.accounts.setCurrent(a.id)
                    core.connect(a)
                    account = a
                    rebuildAccounts(box)
                    host.onSwitched(a)
                }
            }
            box.addView(r)
            box.addView(Ui.hair(context, 14f))
        }
        val add = Ui.row(context)
        add.setPadding(
            Ui.dp(context, 16f), Ui.dp(context, 14f),
            Ui.dp(context, 16f), Ui.dp(context, 14f)
        )
        add.addView(Ui.icon(context, Glyph.PLUS, Theme.INK, 18f))
        val label = Ui.title(context, "添加另一个账号", 14.5f, Theme.INK)
        label.typeface = Theme.BOLD
        val llp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        llp.leftMargin = Ui.dp(context, 10f)
        add.addView(label, llp)
        Ui.tap(add) {
            val i = Intent(context, SignInActivity::class.java)
            i.putExtra("add", true)
            context.startActivity(i)
        }
        box.addView(add)
        row(box, Glyph.INBOX, "导出聊天记录", "会话与全部消息导出成一个 JSON，可保存或发给别的设备") {
            DataTransfer.export(context as Activity, core, account)
        }
        row(box, Glyph.PLUS, "导入聊天记录", "从 WeaveChat 导出的 JSON 合并回来，重复消息不会重复插入") {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
            }
            (context as Activity).startActivityForResult(i, 2011)
        }
        row(box, Glyph.TRASH, "删除本机账号与数据", "删除这台手机上的登录状态和全部聊天记录；服务器账号不动") {
            Sheet.of(context as Activity).title("删除本机账号与全部数据？")
                .note("会退出这个账号并清空它的会话和消息。服务器上的账号、消息和其他设备不受影响；要注销服务器账号请用上面的网页管理。")
                .danger(Glyph.TRASH, "删除本机数据") {
                    core.db.deleteAccount(account.id)
                    core.logout(account)
                    core.accounts.remove(account.id)
                    core.syncLinkService()
                    host.onLoggedOut()
                }.cancelRow().show()
        }
        row(box, Glyph.IMAGE, "全部媒体", "跨会话集中看图片、视频、音频、文件、链接，标注来自哪个聊天和时间") {
            val i = Intent(context, MediaActivity::class.java)
            i.putExtra("account", account.id)
            context.startActivity(i)
        }
        row(box, Glyph.STAR, "收藏中心", "所有收藏过的消息快照，标注收藏时间、来源聊天和消息类型") {
            val i = Intent(context, FavoriteActivity::class.java)
            i.putExtra("account", account.id)
            context.startActivity(i)
        }
        row(box, Glyph.HASH, "投票中心", "进行中的投票和历史投票分开列，点一条回到原消息投票") {
            val i = Intent(context, PollCenterActivity::class.java)
            i.putExtra("account", account.id)
            context.startActivity(i)
        }
        if (account.isMatrix()) {
            row(
                box, Glyph.LOCK, "恢复密钥",
                "创建、查看、复制；换机或重装后用它解密历史消息"
            ) { showRecoveryKey() }
        }
        row(box, Glyph.INFO, "账号网页入口", "登录、注册、改密码、看设备、重置账户都在服务器自己的页面") {
            showAccountWeb()
        }
    }

    fun onImportPicked(uri: android.net.Uri?) {
        if (uri == null) return
        DataTransfer.import(context as Activity, core, account, uri) { ns, nm ->
            Ui.notice(context as Activity, "导入了 $ns 个会话、$nm 条消息")
            host.onSwitched(account)
        }
    }

    // ---------------- 服务器网页入口 / 恢复密钥 ----------------

    private var pendingSaveKey: String? = null

    /** 列出这台服务器真正的登录、注册、账号管理、重置入口，再让用户选。 */
    private fun showAccountWeb() {
        val act = context as? Activity ?: return
        val b = core.ensureBackend(account)
        if (b is MatrixBackend) {
            Ui.notice(act, "正在探测这台服务器的网页入口…")
            b.webLinks(object : ChatBackend.Callback<Array<String>> {
                override fun onOk(value: Array<String>) {
                    post { showWebSheet(value) }
                }

                override fun onErr(message: String) {
                    post { Ui.notice(act, "探测失败：" + message) }
                }
            })
            return
        }
        val known = ServerLinks.knownXmpp(account.host())
        if (known != null) {
            showWebSheet(arrayOf(known.login, known.register, known.manage, known.reset, known.note))
            return
        }
        Ui.notice(act, "正在探测这台服务器的网页入口…")
        Thread {
            val au = AuthDiscovery.xmpp(account.server)
            post {
                showWebSheet(
                    arrayOf(
                        au.loginUrl, au.registerUrl, au.accountUrl, au.resetUrl, au.note
                    )
                )
            }
        }.start()
    }

    private fun showWebSheet(v: Array<String>) {
        val act = context as? Activity ?: return
        val login = v.getOrNull(0).orEmpty()
        val register = v.getOrNull(1).orEmpty()
        val manage = v.getOrNull(2).orEmpty()
        val reset = v.getOrNull(3).orEmpty()
        val note = v.getOrNull(4).orEmpty()
        val s = Sheet.of(act).title("账号网页入口")
        if (note.isNotEmpty()) s.note(note)
        if (login.isNotEmpty()) s.item(Glyph.CHEVRON, "网页登录", Theme.ACCENT) { openWeb(login, "网页登录") }
        if (register.isNotEmpty()) s.item(Glyph.CHEVRON, "网页注册", Theme.ACCENT) { openWeb(register, "网页注册") }
        if (manage.isNotEmpty()) s.item(Glyph.CHEVRON, "账号管理（改密码 / 设备 / 注销）", Theme.INK) {
            openWeb(manage, "账号管理")
        }
        if (reset.isNotEmpty()) s.item(Glyph.CHEVRON, "重置密码 / 重置账户", Theme.INK) {
            openWeb(reset, "重置账户")
        }
        if (login.isEmpty() && register.isEmpty() && manage.isEmpty() && reset.isEmpty()) {
            s.note("没有找到可用的网页入口，请打开服务器主页或联系管理员。")
        }
        s.cancelRow().show()
    }

    /** 自定义服务器的重置页需要异步探测；不能在主线程直接发网络请求。 */
    private fun openResetAccount(b: MatrixBackend) {
        val act = context as? Activity ?: return
        Ui.notice(act, "正在探测这台服务器的重置页…")
        b.webLinks(object : ChatBackend.Callback<Array<String>> {
            override fun onOk(value: Array<String>) {
                post {
                    val u = value.getOrNull(3).orEmpty()
                    if (u.isEmpty()) {
                        Ui.notice(act, "这台服务器没有可用的网页重置页；请先在账号网页登录后找「忘记密码」，或联系管理员")
                    } else {
                        openWeb(u, "重置账户")
                    }
                }
            }

            override fun onErr(message: String) {
                post { Ui.notice(act, "探测重置页失败：" + message) }
            }
        })
    }

    private fun openWeb(url: String, title: String) {
        val act = context as? Activity ?: return
        if (url.isEmpty()) {
            Ui.notice(act, "没有可用的网页地址")
            return
        }
        try {
            // 账号网页入口（登录、注册、管理、重置）必须用系统默认浏览器。
            // Element/MAS 会拒绝内置 WebView，显示“Unsupported browser”。
            act.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        } catch (_: Exception) {
            Ui.notice(act, "没找到浏览器，复制地址后手动打开：" + url)
        }
    }

    private fun showRecoveryKey() {
        val b = core.ensureBackend(account)
        if (b !is MatrixBackend) return
        b.recoveryInfo(object : ChatBackend.Callback<Array<String>> {
            override fun onOk(value: Array<String>) {
                post {
                    if (value.isEmpty()) createRecoverySheet(b)
                    else showRecoverySheet(value, b)
                }
            }

            override fun onErr(message: String) {
                post { Ui.notice(context as Activity, "读取恢复密钥失败：" + message) }
            }
        })
    }

    private fun createRecoverySheet(b: MatrixBackend) {
        val act = context as? Activity ?: return
        Sheet.of(act).title("还没有恢复密钥")
            .note(
                "恢复密钥用来在换手机、重装或清数据后解密已备份的历史消息。" +
                    "它只显示在本机一次，请保存到安全的地方；丢了只能用服务器重置账户重新开始。"
            )
            .item(Glyph.LOCK, "创建恢复密钥并开始备份", Theme.ACCENT) {
                Sheet.of(act).title("创建恢复密钥？")
                    .note("创建后会生成一把只显示一次的恢复密钥，并启用服务器密钥备份。请先确认：\n\n" +
                        "· 换机/重装/清数据后，只有这把密钥能解密已备份的历史消息；\n" +
                        "· 不要截图发给别人，拿到它的人可以解密你的备份；\n" +
                        "· 如果服务器上已有备份，导入旧密钥通常比新建更安全；新建不会覆盖已有密钥。")
                    .item(Glyph.CHECK, "我明白，创建并开始备份", Theme.ACCENT) {
                        Ui.notice(act, "正在创建并上传密钥备份…")
                        b.createRecoveryKey(object : ChatBackend.Callback<Array<String>> {
                            override fun onOk(value: Array<String>) {
                                post {
                                    Ui.notice(act, "恢复密钥已创建，本机密钥已开始备份")
                                    showRecoverySheet(value, b)
                                }
                            }

                            override fun onErr(message: String) {
                                post { Ui.notice(act, "创建恢复密钥失败：" + message) }
                            }
                        })
                    }
                    .cancelRow().show()
            }
            .item(Glyph.INBOX, "导入已有的恢复密钥", Theme.INK) {
                val f = Ui.field(act, "粘贴恢复密钥", "例如 3fK9…（base58）")
                Sheet.of(act).title("导入恢复密钥")
                    .note("用于换机、重装或清数据后恢复已备份的聊天密钥。导入后会从服务器读取当前备份版本并启用解密，不会新建或覆盖服务器上的备份。")
                    .custom(f.box)
                    .item(Glyph.CHECK, "导入并恢复", Theme.ACCENT) {
                        val raw = f.value().trim()
                        if (raw.isEmpty()) {
                            Ui.notice(act, "先粘贴恢复密钥")
                        } else {
                            b.importRecoveryKey(raw, object : ChatBackend.Callback<Array<String>> {
                                override fun onOk(value: Array<String>) {
                                    post {
                                        Ui.notice(act, "恢复密钥已导入，正在恢复历史密钥")
                                        showRecoverySheet(value, b)
                                    }
                                }
                                override fun onErr(message: String) {
                                    post { Ui.notice(act, "导入失败：" + message) }
                                }
                            })
                        }
                    }
                    .cancelRow().show()
            }
            .item(Glyph.INFO, "忘了密码？重置账户 / 重设密码", Theme.INK) {
                openResetAccount(b)
            }
            .cancelRow().show()
    }

    private fun showRecoverySheet(v: Array<String>, b: MatrixBackend) {
        val act = context as? Activity ?: return
        val key = v.getOrNull(0).orEmpty()
        val version = v.getOrNull(1).orEmpty()
        val enabled = v.getOrNull(2) == "1"
        if (key.isEmpty()) {
            createRecoverySheet(b)
            return
        }
        Sheet.of(act).title("恢复密钥")
            .note(
                "这是这台账号的恢复密钥（备份版本 $version，" +
                    (if (enabled) "已启用备份" else "备份尚未启用") + "）。\n\n" + key +
                    "\n\n只给信任的人看。拿到它的人可以解密你的聊天备份。"
            )
            .item(Glyph.COPY, "一键复制恢复密钥", Theme.ACCENT) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("recovery key", key))
                Ui.notice(act, "恢复密钥已复制")
            }
            .item(Glyph.INBOX, "保存到文件", Theme.INK) {
                pendingSaveKey = key
                val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TITLE, "weavechat-recovery-key-" + account.shortName() + ".txt")
                }
                act.startActivityForResult(i, 2020)
            }
            .item(Glyph.LOCK, "立即备份当前聊天密钥", Theme.INK) {
                b.backupNow(object : ChatBackend.Callback<Boolean> {
                    override fun onOk(value: Boolean) {
                        post {
                            Ui.notice(act, if (value) "已发出密钥备份"
                            else "当前没有新的房间密钥需要备份；以前备份过的密钥不会重复上传")
                        }
                    }

                    override fun onErr(message: String) {
                        post { Ui.notice(act, "备份失败：" + message) }
                    }
                })
            }
            .item(Glyph.INFO, "恢复密钥丢失？重置账户 / 重设密码", Theme.INK) {
                openResetAccount(b)
            }
            .cancelRow().show()
    }

    /** 用户在系统文件选择器里选好位置后，把恢复密钥写成文本。 */
    fun onRecoverySavePicked(uri: android.net.Uri?) {
        val key = pendingSaveKey ?: return
        pendingSaveKey = null
        if (uri == null) return
        try {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write((key + "\n").toByteArray(Charsets.UTF_8))
            }
            Ui.notice(context as Activity, "恢复密钥已保存到文件")
        } catch (e: Exception) {
            Ui.notice(context as Activity, "保存失败：" + e.message)
        }
    }

    private fun confirmLogout(a: Account) {
        Sheet.of(context as Activity).title("退出 " + a.shortName())
            .note("只清本机登录状态，服务器消息不受影响。")
            .danger(Glyph.EXIT, "确定退出") {
                core.logout(a)
                core.accounts.remove(a.id)
                core.syncLinkService()
                host.onLoggedOut()
            }.cancelRow().show()
    }

    private fun loadAvatar(view: Ui.Avatar, a: Account) {
        val url = a.avatarUrl
        if (url.isEmpty()) {
            view.bitmap(null)
            return
        }
        val hit = ImageCache.get(context).peek(url)
        if (hit != null) {
            view.bitmap(hit)
            return
        }
        view.bitmap(null)
        val key = a.id + "|" + url
        view.tag = key
        core.ensureBackend(a)
        ImageCache.get(context).load(a.id, url) { bmp ->
            if (bmp != null && key == view.tag) view.bitmap(bmp)
        }
    }

    fun refreshProfile() {
        refresh()
    }

    private fun refresh() {
        big.set(account.shortName())
        loadAvatar(big, account)
        nameView.text = if (account.displayName.isEmpty()) account.shortName() else account.displayName
        idView.text = if (account.userId.isEmpty()) account.username + "@" + account.host() else account.userId
        protoView.text = if (account.isMatrix()) "MATRIX" else "XMPP"
    }

    private fun copyId() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val id = if (account.userId.isEmpty()) account.username + "@" + account.host() else account.userId
        cm?.setPrimaryClip(ClipData.newPlainText("id", id))
        Ui.notice(context as Activity, "ID 已复制")
    }

    private fun editProfile() {
        val act = context as Activity
        // XMPP 的“编辑资料”就是完整名片：直接进入 XEP-0054 编辑器，
        // 不再先弹一层只有昵称的弹层、再让用户点一次“完整名片”。
        if (account.isXmpp()) {
            editVCard()
            return
        }
        val box = Ui.col(context)
        box.setPadding(Ui.dp(context, 20f), 0, Ui.dp(context, 20f), Ui.dp(context, 4f))

        // 头像预览：打开就能看到当前头像；选完图先本地立即显示，再上传。
        val head = Ui.row(context)
        head.setPadding(0, Ui.dp(context, 4f), 0, Ui.dp(context, 14f))
        val preview = Ui.Avatar(context)
        preview.set(account.shortName())
        loadAvatar(preview, account)
        head.addView(preview, LinearLayout.LayoutParams(Ui.dp(context, 64f), Ui.dp(context, 64f)))
        val headCol = Ui.col(context)
        val hlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        hlp.leftMargin = Ui.dp(context, 14f)
        head.addView(headCol, hlp)
        headCol.addView(Ui.title(context, "头像", 13f, Theme.INK))
        val hint = Ui.text(context, "选一张新图会先在本机立即显示，上传成功后再同步到服务器。", 10.5f, Theme.SUB)
        hint.setPadding(0, Ui.dp(context, 3f), 0, Ui.dp(context, 6f))
        headCol.addView(hint)
        val change = Ui.outline(context, "更换头像") {
            val i = Intent(Intent.ACTION_GET_CONTENT)
            i.type = "image/*"
            act.startActivityForResult(i, 2001)
        }
        headCol.addView(change, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(context, 34f)))
        val reset = Ui.text(context, "恢复默认头像", 11f, Theme.DANGER)
        reset.setPadding(0, Ui.dp(context, 8f), 0, 0)
        Ui.tap(reset) {
            core.ensureBackend(account).clearAvatar(object : ChatBackend.Callback<String> {
                override fun onOk(value: String) {
                    act.runOnUiThread {
                        account.avatarUrl = ""
                        core.accounts.save(account)
                        preview.bitmap(null)
                        preview.set(account.shortName())
                        Ui.notice(act, "已恢复默认头像")
                        host.recreateAll()
                    }
                }

                override fun onErr(message: String) {
                    act.runOnUiThread { Ui.notice(act, "恢复默认失败：" + message) }
                }
            })
        }
        headCol.addView(reset)
        box.addView(head)
        editPreview = preview

        val nick = Ui.field(context, "昵称", "显示给别人看的名字")
        nick.setText(account.displayName)
        box.addView(nick.box)
        val s = Sheet.of(act).title("编辑资料").custom(box)
        editSheet = s
        if (account.isXmpp()) {
            s.item(Glyph.INFO, "完整名片（简介 / 电话 / 地址…）", Theme.INK) {
                s.dismiss()
                editVCard()
            }
        }
        s.item(Glyph.CHECK, "保存昵称", Theme.ACCENT) {
            val n = nick.value()
            if (n.isEmpty()) {
                Ui.notice(act, "昵称不能空着")
                return@item
            }
            core.ensureBackend(account).updateProfile(n, null, object : ChatBackend.Callback<String> {
                override fun onOk(value: String) {
                    // updateProfile 的回调在网络线程，直接改 UI / recreate 会崩或闪。
                    act.runOnUiThread {
                        account.displayName = n
                        core.accounts.save(account)
                        host.recreateAll()
                    }
                }

                override fun onErr(message: String) {
                    act.runOnUiThread { Ui.notice(act, "改名失败：$message") }
                }
            })
        }
        s.cancelRow().show()
    }

    /** XMPP vCard（XEP-0054）完整编辑：简介、电话、组织、地址等都能写回服务器。 */
    private fun editVCard() {
        val act = context as Activity
        val b = core.ensureBackend(account)
        if (b !is XmppBackend) return
        Thread({
            try {
                val v = b.loadVCard()
                act.runOnUiThread { showVCardEditor(v) }
            } catch (e: Exception) {
                act.runOnUiThread { Ui.notice(act, "读取 XMPP 名片失败：" + (e.message ?: "网络错误")) }
            }
        }, "vcard-load").start()
    }

    private fun showVCardEditor(v: VCardInfo) {
        val act = context as Activity
        val box = Ui.col(context)
        box.setPadding(Ui.dp(context, 20f), 0, Ui.dp(context, 20f), Ui.dp(context, 4f))
        // 头像和完整名片放在同一个编辑页：打开就能看见自己的真实名片，
        // 不需要再点一次“完整名片”才看到字段。
        val head = Ui.row(context)
        head.setPadding(0, Ui.dp(context, 4f), 0, Ui.dp(context, 14f))
        val preview = Ui.Avatar(context)
        preview.set(account.shortName())
        loadAvatar(preview, account)
        editPreview = preview
        head.addView(preview, LinearLayout.LayoutParams(Ui.dp(context, 66f), Ui.dp(context, 66f)))
        val headCol = Ui.col(context)
        val hlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        hlp.leftMargin = Ui.dp(context, 14f)
        head.addView(headCol, hlp)
        headCol.addView(Ui.title(context, "头像", 13f, Theme.INK))
        val hint = Ui.text(context, "更换后会立即上传到服务器；下方保存完整名片。", 10.5f, Theme.SUB)
        hint.setPadding(0, Ui.dp(context, 3f), 0, Ui.dp(context, 6f))
        headCol.addView(hint)
        val change = Ui.outline(context, "更换头像") {
            val i = Intent(Intent.ACTION_GET_CONTENT)
            i.type = "image/*"
            act.startActivityForResult(i, 2001)
        }
        headCol.addView(change, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(context, 34f)))
        box.addView(head)

        // 先显示服务器返回的完整名片摘要；下面每个字段都是可编辑的真实值。
        val summary = v.lines()
        if (summary.isNotEmpty()) {
            val card = Ui.text(context, summary, 11.5f, Theme.SUB)
            card.setLineSpacing(Ui.dp(context, 3f).toFloat(), 1f)
            card.setPadding(Ui.dp(context, 12f), Ui.dp(context, 10f), Ui.dp(context, 12f), Ui.dp(context, 10f))
            card.background = Theme.panel(context, Theme.SURF, Theme.LINE, 12f, 1.2f, 2f)
            box.addView(card)
            box.addView(Ui.spacer(context, 10f))
        }
        val fields = ArrayList<Pair<String, Ui.Field>>()
        fun add(key: String, label: String, hint: String, value: String) {
            val f = Ui.field(context, label, hint)
            f.setText(value)
            box.addView(f.box)
            fields.add(key to f)
        }
        add("nickname", "昵称", "在这个账号上显示的名字", v.nickname)
        add("fullName", "全名", "例如：罗根", v.fullName)
        add("firstName", "名", "First name", v.firstName)
        add("lastName", "姓", "Last name", v.lastName)
        add("middleName", "中间名", "Middle name", v.middleName)
        add("organization", "公司 / 组织", "例如：织语工作室", v.organization)
        add("organizationUnit", "部门", "例如：开发", v.organizationUnit)
        add("title", "职位", "例如：开发者", v.title)
        add("role", "角色", "例如：维护者", v.role)
        add("email", "邮箱", "name@example.com", v.email)
        add("phone", "电话", "可选", v.phone)
        add("url", "网站", "https://…", v.url)
        add("birthday", "生日", "例如：2010-06-05", v.birthday)
        add("description", "个人简介", "写一段介绍自己的话", v.description)
        add("note", "签名 / 备注", "短签名", v.note)
        add("country", "国家", "CTRY", v.country)
        add("region", "省 / 州", "REGION", v.region)
        add("locality", "城市", "LOCALITY", v.locality)
        add("pcode", "邮政编码", "PCODE", v.pcode)
        add("street", "街道地址", "STREET", v.street)
        val sh = Sheet.of(act).title("XMPP 名片").custom(box)
        sh.note("这些字段来自 XEP-0054 vcard-temp；保存后会写到服务器，别的 XMPP 客户端也能看到。留空表示不填。")
        sh.item(Glyph.CHECK, "保存完整名片", Theme.ACCENT) {
            val nv = VCardInfo()
            nv.jid = v.jid
            for ((k, f) in fields) {
                val x = f.value().trim()
                when (k) {
                    "nickname" -> nv.nickname = x
                    "fullName" -> nv.fullName = x
                    "firstName" -> nv.firstName = x
                    "lastName" -> nv.lastName = x
                    "middleName" -> nv.middleName = x
                    "organization" -> nv.organization = x
                    "organizationUnit" -> nv.organizationUnit = x
                    "title" -> nv.title = x
                    "role" -> nv.role = x
                    "email" -> nv.email = x
                    "phone" -> nv.phone = x
                    "url" -> nv.url = x
                    "birthday" -> nv.birthday = x
                    "description" -> nv.description = x
                    "note" -> nv.note = x
                    "country" -> nv.country = x
                    "region" -> nv.region = x
                    "locality" -> nv.locality = x
                    "pcode" -> nv.pcode = x
                    "street" -> nv.street = x
                }
            }
            if (nv.nickname.isEmpty()) {
                Ui.notice(act, "昵称不能空着")
                return@item
            }
            val xb = core.ensureBackend(account)
            if (xb !is XmppBackend) return@item
            xb.saveVCard(nv, null, object : ChatBackend.Callback<String> {
                override fun onOk(value: String) {
                    act.runOnUiThread {
                        account.displayName = nv.nickname
                        core.accounts.save(account)
                        sh.dismiss()
                        Ui.notice(act, "XMPP 名片已保存")
                        host.recreateAll()
                    }
                }

                override fun onErr(message: String) {
                    act.runOnUiThread { Ui.notice(act, "名片保存失败：" + message) }
                }
            })
        }
        sh.cancelRow().show()
    }

    /** Inbox 把选好的图交回来，这里先本地预览，再上传头像 */
    fun onPicked(uri: Uri?) {
        if (uri == null) return
        val act = context as Activity
        Thread {
            try {
                val input = act.contentResolver.openInputStream(uri)
                if (input == null) {
                    act.runOnUiThread { Ui.notice(act, "图片读不出来") }
                    return@Thread
                }
                val f = File(act.cacheDir, "avatar_" + System.currentTimeMillis() + ".jpg")
                FileOutputStream(f).use { out ->
                    input.use { inp ->
                        val buf = ByteArray(8192)
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                        }
                    }
                }
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(f.absolutePath, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 720 || bounds.outHeight / sample > 720) sample *= 2
                val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = android.graphics.BitmapFactory.decodeFile(f.absolutePath, opts)
                act.runOnUiThread {
                    // 先显示本地图：用户点完相册马上就能看到，不用等服务器。
                    if (bmp != null) editPreview?.bitmap(bmp)
                }
                core.ensureBackend(account).updateProfile(
                    if (account.displayName.isEmpty()) account.shortName() else account.displayName,
                    f,
                    object : ChatBackend.Callback<String> {
                        override fun onOk(value: String) {
                            act.runOnUiThread {
                                Ui.notice(act, "头像已更新")
                                editPreview?.bitmap(bmp)
                                host.recreateAll()
                            }
                        }

                        override fun onErr(message: String) {
                            act.runOnUiThread { Ui.notice(act, "头像没传上去：$message") }
                        }
                    }
                )
            } catch (_: Exception) {
                act.runOnUiThread { Ui.notice(act, "图片读不出来") }
            }
        }.start()
    }
}
