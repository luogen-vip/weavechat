package com.luogen.weavechat.ui4

/**
 * 内置贴纸包：图片资源在 assets/stickers 下，静态 PNG、动态 WebP 都是真实文件。
 * 贴纸面板显示缩略图；发送时复制到缓存并作为图片消息发出，其他客户端至少能收到静态图。
 */
object StickerCatalog {
    private fun s(
        key: String,
        emoji: String,
        name: String,
        animated: Boolean,
        tags: String
    ) = EmojiEntry(
        emoji,
        name,
        if (animated) EmojiCatalog.STICKER_ANIMATED else EmojiCatalog.STICKER_STATIC,
        animated,
        true,
        tags,
        "stickers/" + key + (if (animated) ".webp" else ".png")
    )

    val static: List<EmojiEntry> = listOf(
        s("smile", "😄", "开心", false, "开心 笑 笑脸"),
        s("heart", "❤️", "爱心", false, "爱心 喜欢 红心"),
        s("thumb", "👍", "点赞", false, "赞 好 顶"),
        s("clap", "👏", "鼓掌", false, "鼓掌 棒"),
        s("thanks", "🙏", "谢谢", false, "感谢 拜托"),
        s("ok", "👌", "好的", false, "好的 可以 ok"),
        s("party", "🎉", "庆祝", false, "庆祝 彩带 派对"),
        s("star", "⭐", "星星", false, "星星 收藏"),
        s("fire", "🔥", "火", false, "火 热门"),
        s("cat", "🐱", "猫猫", false, "猫 可爱"),
        s("dog", "🐶", "狗狗", false, "狗 可爱"),
        s("panda", "🐼", "熊猫", false, "熊猫 可爱"),
        s("rainbow", "🌈", "彩虹", false, "彩虹 好运"),
        s("gift", "🎁", "礼物", false, "礼物 惊喜"),
        s("cake", "🎂", "蛋糕", false, "蛋糕 生日"),
        s("coffee", "☕", "咖啡", false, "咖啡 提神"),
        s("flower", "🌻", "向日葵", false, "花 向日葵"),
        s("clover", "🍀", "好运", false, "四叶草 好运"),
        s("rocket", "🚀", "火箭", false, "火箭 冲"),
        s("crown", "👑", "皇冠", false, "皇冠 第一"),
        s("diamond", "💎", "钻石", false, "钻石 闪"),
        s("game", "🎮", "游戏", false, "游戏 手柄"),
        s("beer", "🍻", "干杯", false, "干杯 啤酒"),
        s("music", "🎵", "音乐", false, "音乐 音符")
    )

    private val motions = listOf(
        "弹跳", "摇摆", "脉冲", "旋转", "漂浮", "心跳",
        "抖动", "弹出", "点头", "呼吸", "左右跳", "摇晃"
    )

    /** 24 张静态贴纸各自再做一个真实 WebP 动画，动态面板从 8 个扩到 32 个。 */
    val animated: List<EmojiEntry> = listOf(
        s("heart-beat", "❤️", "爱心跳动", true, "爱心 跳动 喜欢"),
        s("party-pop", "🎉", "彩带庆祝", true, "庆祝 彩带 派对"),
        s("fire-flicker", "🔥", "火焰闪动", true, "火 闪 热门"),
        s("rainbow-glow", "🌈", "彩虹发光", true, "彩虹 发光"),
        s("star-twinkle", "⭐", "星星闪烁", true, "星星 闪"),
        s("rocket-fly", "🚀", "火箭起飞", true, "火箭 飞"),
        s("cat-bounce", "🐱", "猫猫弹跳", true, "猫 弹跳 可爱"),
        s("crown-shine", "👑", "皇冠闪耀", true, "皇冠 闪")
    ) + static.mapIndexed { i, base ->
        s(
            "anim-" + base.asset.removePrefix("stickers/").removeSuffix(".png"),
            base.glyph,
            base.name + motions[i % motions.size],
            true,
            base.keywords + " 动态 " + motions[i % motions.size]
        )
    }

    fun list(animated: Boolean): List<EmojiEntry> = if (animated) this.animated else static

    fun search(q: String): List<EmojiEntry> {
        val k = q.trim().lowercase()
        if (k.isEmpty()) return emptyList()
        return (static + animated).filter {
            it.glyph.contains(k) || it.name.lowercase().contains(k) || it.keywords.lowercase().contains(k)
        }
    }
}
