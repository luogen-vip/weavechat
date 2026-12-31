package com.luogen.weavechat.util

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle

/**
 * 桌面未读数字角标。
 *
 * Android 没有“一套 API 所有桌面都显示数字”的标准：
 * - 原生 Android 8+ / 多数国际桌面遵守 Notification.setNumber()，在通知上显示数字；
 * - 国产 ROM 的桌面各自有广播协议，这里按厂商分别补充。
 *
 * 因此这里做的是“能支持的都接上”，不能承诺所有第三方桌面都一定显示数字；
 * 不支持数字的桌面至少还会有系统通知点。计数为 0 时同时清掉广播角标。
 */
object Badge {
    fun update(ctx: Context, count: Int) {
        val n = count.coerceAtLeast(0)
        val pkg = ctx.packageName
        val launcher = launcherComponent(ctx)
        val cls = launcher?.className ?: ""
        try {
            when {
                Build.MANUFACTURER.contains("Xiaomi", true) ||
                    Build.BRAND.contains("Xiaomi", true) ||
                    Build.BRAND.contains("Redmi", true) -> xiaomi(ctx, pkg, cls, n)
                Build.MANUFACTURER.contains("Huawei", true) ||
                    Build.BRAND.contains("Huawei", true) ||
                    Build.MANUFACTURER.contains("Honor", true) ||
                    Build.BRAND.contains("Honor", true) -> huawei(ctx, pkg, cls, n)
                Build.MANUFACTURER.contains("Samsung", true) -> samsung(ctx, pkg, cls, n)
                Build.MANUFACTURER.contains("Sony", true) -> sony(ctx, pkg, cls, n)
                Build.MANUFACTURER.contains("OPPO", true) ||
                    Build.BRAND.contains("OPPO", true) ||
                    Build.BRAND.contains("realme", true) -> oppo(ctx, pkg, cls, n)
                Build.MANUFACTURER.contains("vivo", true) ||
                    Build.BRAND.contains("vivo", true) ||
                    Build.BRAND.contains("iQOO", true) -> vivo(ctx, pkg, cls, n)
                Build.MANUFACTURER.contains("HTC", true) -> htc(ctx, pkg, cls, n)
            }
        } catch (_: Exception) {
        }
        // 厂商判断覆盖不到第三方桌面（Nova、Lawnchair 等）。再发一条 ShortcutBadger
        // 兼容的通用广播，能接的桌面会直接采用 count；不接的只会忽略。
        generic(ctx, pkg, cls, n)
        // 部分桌面会读取最近一条通知的 number；这里不主动发空通知，避免多一条常驻通知。
    }

    private fun generic(ctx: Context, pkg: String, cls: String, n: Int) {
        for ((action, countKey) in listOf(
            "com.anddoes.launcher.action.UPDATE_BADGE" to "count",
            "com.android.launcher.action.UPDATE_BADGE" to "badge_count"
        )) {
            try {
                val i = Intent(action)
                i.putExtra("package", pkg)
                i.putExtra("class", cls)
                i.putExtra("badge_count_package_name", pkg)
                i.putExtra("badge_count_class_name", cls)
                i.putExtra(countKey, n)
                i.putExtra("badge_count", n)
                ctx.sendBroadcast(i)
            } catch (_: Exception) {
            }
        }
    }

    /** 给通知本身挂上数字，原生桌面和一部分国产桌面会直接采用。 */
    fun number(builder: Notification.Builder, count: Int): Notification.Builder {
        return try {
            builder.setNumber(count.coerceAtLeast(0))
        } catch (_: Exception) {
            builder
        }
    }

    private fun launcherComponent(ctx: Context): ComponentName? {
        // 先问自己的启动 Intent；targetSdk 34 的包可见性会限制 queryIntentActivities，
        // 但查询自己包的启动入口是允许的，避免广播里的 class 变成空字符串。
        val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
        launch?.component?.let { return it }
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(ctx.packageName)
        val list = ctx.packageManager.queryIntentActivities(i, 0)
        val first = list.firstOrNull() ?: return ComponentName(ctx.packageName, "com.luogen.weavechat.ui4.SignInActivity")
        return ComponentName(first.activityInfo.packageName, first.activityInfo.name)
    }

    private fun send(ctx: Context, action: String, targetPkg: String, pkg: String, cls: String, n: Int, extras: (Intent) -> Unit) {
        val i = Intent(action)
        i.setPackage(targetPkg)
        extras(i)
        i.putExtra("badge_count", n)
        i.putExtra("badge_count_package_name", pkg)
        i.putExtra("badge_count_class_name", cls)
        ctx.sendBroadcast(i)
    }

    private fun xiaomi(ctx: Context, pkg: String, cls: String, n: Int) {
        val i = Intent("android.intent.action.APPLICATION_MESSAGE_UPDATE")
        i.setPackage("com.miui.home")
        i.putExtra("android.intent.extra.update_application_component_name", "$pkg/$cls")
        i.putExtra("android.intent.extra.update_application_message_text", if (n > 0) n.toString() else "")
        ctx.sendBroadcast(i)
        // 旧版 MIUI 桌面
        val old = Intent("android.intent.action.APPLICATION_MESSAGE_UPDATE")
        old.putExtra("android.intent.extra.update_application_component_name", "$pkg/$cls")
        old.putExtra("android.intent.extra.update_application_message_text", if (n > 0) n.toString() else "")
        ctx.sendBroadcast(old)
    }

    private fun huawei(ctx: Context, pkg: String, cls: String, n: Int) {
        val honor = Build.MANUFACTURER.contains("Honor", true) || Build.BRAND.contains("Honor", true)
        // 荣耀/华为桌面不认普通广播，必须走桌面的 badge ContentProvider。
        // 只发广播时系统设置里可能永远不出现“桌面图标角标”，数字也不会变。
        badgeProvider(ctx, if (honor) "com.hihonor.android.launcher.settings" else "com.huawei.android.launcher.settings", pkg, cls, n)
        val i = Intent("com.huawei.launcher.action.UPDATE_BADGE")
        i.setPackage(if (honor) "com.hihonor.android.launcher" else "com.huawei.android.launcher")
        i.putExtra("package", pkg)
        i.putExtra("class", cls)
        i.putExtra("badge_count", n)
        i.putExtra("badge_count_package_name", pkg)
        i.putExtra("badge_count_class_name", cls)
        ctx.sendBroadcast(i)
    }

    /** 荣耀 MagicOS / 华为 EMUI 的桌面角标入口。 */
    private fun badgeProvider(ctx: Context, authority: String, pkg: String, cls: String, n: Int) {
        try {
            val b = Bundle()
            b.putString("package", pkg)
            b.putString("class", cls)
            b.putInt("badgenumber", n)
            b.putInt("badge_count", n)
            ctx.contentResolver.call(
                Uri.parse("content://$authority/badge/"),
                "change_badge",
                null,
                b
            )
        } catch (_: Exception) {
        }
    }

    private fun samsung(ctx: Context, pkg: String, cls: String, n: Int) =
        send(ctx, "com.samsung.android.launcher.action.UPDATE_BADGE", "com.sec.android.app.launcher", pkg, cls, n) { }

    private fun sony(ctx: Context, pkg: String, cls: String, n: Int) {
        val i = Intent("com.sonyericsson.home.action.UPDATE_BADGE")
        i.setPackage("com.sonyericsson.home")
        i.putExtra("com.sonyericsson.home.intent.extra.badge.SHOW_MESSAGE", n > 0)
        i.putExtra("com.sonyericsson.home.intent.extra.badge.MESSAGE", n.toString())
        i.putExtra("com.sonyericsson.home.intent.extra.badge.PACKAGE_NAME", pkg)
        i.putExtra("com.sonyericsson.home.intent.extra.badge.ACTIVITY_NAME", cls)
        ctx.sendBroadcast(i)
    }

    private fun oppo(ctx: Context, pkg: String, cls: String, n: Int) {
        val i = Intent("com.oppo.launcher.action.UPDATE_BADGE")
        i.setPackage("com.oppo.launcher")
        i.putExtra("package", pkg)
        i.putExtra("class", cls)
        i.putExtra("badge_count", n)
        ctx.sendBroadcast(i)
    }

    private fun vivo(ctx: Context, pkg: String, cls: String, n: Int) {
        val i = Intent("com.vivo.notification.action.UPDATE_BADGE")
        i.setPackage("com.vivo.launcher")
        i.putExtra("package", pkg)
        i.putExtra("class", cls)
        i.putExtra("badge_count", n)
        ctx.sendBroadcast(i)
    }

    private fun htc(ctx: Context, pkg: String, cls: String, n: Int) {
        val i = Intent("com.htc.launcher.action.SET_NOTIFICATION")
        i.setPackage("com.htc.launcher")
        i.putExtra("com.htc.launcher.extra.COMPONENT", ComponentName(pkg, cls).flattenToString())
        i.putExtra("com.htc.launcher.extra.COUNT", n)
        ctx.sendBroadcast(i)
        val u = Intent("com.htc.launcher.action.UPDATE_SHORTCUT")
        u.putExtra("packagename", pkg)
        u.putExtra("count", n)
        ctx.sendBroadcast(u)
    }
}
