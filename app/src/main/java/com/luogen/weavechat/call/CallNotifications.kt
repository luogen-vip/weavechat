package com.luogen.weavechat.call

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import com.luogen.weavechat.R

/** 通话通知：锁屏全屏、接听/挂断按钮、通话中常驻。 */
object CallNotifications {
    private const val BASE_CHANNEL = "weavechat_calls"
    private const val VIDEO_CHANNEL = "weavechat_calls_video"
    private const val ONGOING = "weavechat_calls_ongoing"

    fun channelId(ctx: Context, video: Boolean = false): String {
        val tone = com.luogen.weavechat.core.ChatPrefs(ctx).callToneFor(video)
        val base = if (video) VIDEO_CHANNEL else BASE_CHANNEL
        return if (tone.isEmpty()) base else base + "_" + Math.abs(tone.hashCode())
    }

    fun install(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        for (video in booleanArrayOf(false, true)) {
            val id = channelId(ctx, video)
            val ch = NotificationChannel(id, if (video) "视频通话" else "语音通话", NotificationManager.IMPORTANCE_HIGH)
            ch.description = if (video) "视频来电、通话中状态" else "语音来电、通话中状态"
            ch.setShowBadge(true)
            ch.enableVibration(true)
            ch.vibrationPattern = longArrayOf(0, 600, 500, 600)
            val tone = com.luogen.weavechat.core.ChatPrefs(ctx).callToneFor(video)
            val sound = if (tone.isEmpty()) RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            else android.net.Uri.parse(tone)
            ch.setSound(
                sound,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            nm.createNotificationChannel(ch)
        }
        val low = NotificationChannel(ONGOING, "通话中状态", NotificationManager.IMPORTANCE_LOW)
        low.setShowBadge(false)
        low.setSound(null, null)
        nm.createNotificationChannel(low)
    }

    private fun callIntent(ctx: Context, call: CallCenter.Call, answer: Boolean): Intent =
        Intent(ctx, if (call.group) GroupCallActivity::class.java else CallActivity::class.java)
            .putExtra("account", call.accountId)
            .putExtra("room", call.roomId)
            .putExtra("callId", call.callId)
            .putExtra("video", call.video)
            .putExtra("group", call.group)
            .putExtra("incoming", call.incoming)
            .putExtra("answer", answer)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    fun showIncoming(ctx: Context, call: CallCenter.Call) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.notify(call.callId.hashCode(), incoming(ctx, call))
    }

    /** 来电通知本体；前台服务启动时必须复用这一份，否则会被“正在接通…”覆盖掉接听按钮。 */
    fun incoming(ctx: Context, call: CallCenter.Call): Notification {
        val full = PendingIntent.getActivity(
            ctx, call.callId.hashCode(), callIntent(ctx, call, false),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val answer = PendingIntent.getActivity(
            ctx, call.callId.hashCode() + 1, callIntent(ctx, call, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val decline = PendingIntent.getBroadcast(
            ctx, call.callId.hashCode() + 2,
            Intent(ctx, CallActionReceiver::class.java)
                .setAction(CallActionReceiver.ACTION_DECLINE)
                .putExtra("account", call.accountId)
                .putExtra("room", call.roomId)
                .putExtra("callId", call.callId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val subtitle = if (call.group) (if (call.video) "邀请你加入视频群通话" else "邀请你加入语音群通话")
        else if (call.video) "邀请你视频通话" else "邀请你语音通话"
        // 自定义通知布局：接听/挂断是真正的圆形图标按钮，不是两行文字。
        val rv = android.widget.RemoteViews(ctx.packageName, R.layout.notification_call)
        rv.setTextViewText(R.id.n_title, call.peerName)
        rv.setTextViewText(R.id.n_text, subtitle)
        rv.setOnClickPendingIntent(R.id.n_answer, answer)
        rv.setOnClickPendingIntent(R.id.n_decline, decline)
        return Notification.Builder(ctx, channelId(ctx, call.video))
            .setSmallIcon(R.drawable.ic_call)
            .setContentTitle(call.peerName)
            .setContentText(subtitle)
            .setCategory(Notification.CATEGORY_CALL)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setFullScreenIntent(full, true)
            .setContentIntent(full)
            .setTimeoutAfter(60_000L)
            // 不添加系统 Action：系统 Action 只能带文字，用户要的是自定义布局里的圆形接听/挂断按钮。
            .setCustomContentView(rv)
            .setCustomBigContentView(rv)
            .build()
    }

    fun ongoing(ctx: Context, call: CallCenter.Call): Notification {
        val open = PendingIntent.getActivity(
            ctx, call.callId.hashCode(), callIntent(ctx, call, false),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val hang = PendingIntent.getBroadcast(
            ctx, call.callId.hashCode() + 3,
            Intent(ctx, CallActionReceiver::class.java)
                .setAction(CallActionReceiver.ACTION_HANGUP)
                .putExtra("account", call.accountId)
                .putExtra("room", call.roomId)
                .putExtra("callId", call.callId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val rv = android.widget.RemoteViews(ctx.packageName, R.layout.notification_call_ongoing)
        rv.setTextViewText(R.id.n_title, call.peerName)
        rv.setTextViewText(R.id.n_text, if (call.connected) "通话中" else "正在接通…")
        rv.setTextViewText(R.id.n_time, elapsedLabel(call))
        rv.setOnClickPendingIntent(R.id.n_hang, hang)
        return Notification.Builder(ctx, ONGOING)
            .setSmallIcon(R.drawable.ic_call)
            .setContentTitle(call.peerName)
            .setContentText(if (call.connected) "通话中" else "正在接通…")
            .setCategory(Notification.CATEGORY_CALL)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(open)
            .setCustomContentView(rv)
            .setCustomBigContentView(rv)
            .build()
    }

    /** 00:12 这种通话计时；未接通显示 00:00。 */
    fun elapsedLabel(call: CallCenter.Call): String {
        val start = if (call.connected && call.connectedAt > 0) call.connectedAt else 0L
        val sec = if (start > 0) ((System.currentTimeMillis() - start) / 1000).coerceAtLeast(0) else 0
        return String.format(java.util.Locale.US, "%02d:%02d", sec / 60, sec % 60)
    }

    /** 通话中每秒刷新通知，接通后持续显示时长；用户从通知栏也能看到真实通话状态。 */
    fun refresh(ctx: Context, call: CallCenter.Call) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        try {
            val n = if (call.incoming && !call.answered) incoming(ctx, call)
            else ongoing(ctx, call)
            nm.notify(call.callId.hashCode(), n)
        } catch (_: Exception) {
        }
    }

    /** 服务被启动但当前没有通话时，必须先有一个前台通知，否则 26+ 会直接抛异常崩溃。 */
    fun idle(ctx: Context): Notification =
        Notification.Builder(ctx, ONGOING)
            .setSmallIcon(R.drawable.ic_call)
            .setContentTitle("织语")
            .setContentText("正在整理通话状态…")
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOngoing(true)
            .setAutoCancel(false)
            .build()

    fun cancel(ctx: Context, call: CallCenter.Call) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.cancel(call.callId.hashCode())
    }
}
