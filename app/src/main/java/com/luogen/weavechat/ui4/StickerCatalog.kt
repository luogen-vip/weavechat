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

    /** 新增的 60 张透明贴纸：白色描边 + 轻投影，静态与动态各一套。 */
    private val extra = listOf(
        Triple("owl", "🦉", "猫头鹰"), Triple("fox", "🦊", "狐狸"), Triple("penguin", "🐧", "企鹅"),
        Triple("bee", "🐝", "蜜蜂"), Triple("butterfly", "🦋", "蝴蝶"), Triple("turtle", "🐢", "乌龟"),
        Triple("whale", "🐳", "鲸鱼"), Triple("dolphin", "🐬", "海豚"), Triple("octopus", "🐙", "章鱼"),
        Triple("dinosaur", "🦖", "恐龙"), Triple("squirrel", "🐿️", "松鼠"), Triple("deer", "🦌", "小鹿"),
        Triple("hedgehog", "🦔", "刺猬"), Triple("rabbit", "🐰", "兔子"), Triple("tiger", "🐯", "老虎"),
        Triple("lion", "🦁", "狮子"), Triple("frog", "🐸", "青蛙"), Triple("unicorn", "🦄", "独角兽"),
        Triple("boba", "🧋", "奶茶"), Triple("sushi", "🍣", "寿司"), Triple("ramen", "🍜", "拉面"),
        Triple("dumpling", "🥟", "饺子"), Triple("hotpot", "🍲", "火锅"), Triple("popcorn", "🍿", "爆米花"),
        Triple("donut", "🍩", "甜甜圈"), Triple("lollipop", "🍭", "棒棒糖"), Triple("avocado", "🥑", "牛油果"),
        Triple("watermelon", "🍉", "西瓜"), Triple("grape", "🍇", "葡萄"), Triple("pancake", "🥞", "松饼"),
        Triple("icecream", "🍦", "冰淇淋"), Triple("cake-slice", "🍰", "蛋糕"), Triple("latte", "☕", "拿铁"),
        Triple("strawberry", "🍓", "草莓"), Triple("pizza", "🍕", "披萨"), Triple("taco", "🌮", "塔可"),
        Triple("trophy", "🏆", "奖杯"), Triple("medal", "🥇", "金牌"), Triple("soccer", "⚽", "足球"),
        Triple("basketball", "🏀", "篮球"), Triple("guitar", "🎸", "吉他"), Triple("headphones", "🎧", "耳机"),
        Triple("camera", "📷", "相机"), Triple("palette", "🎨", "调色板"), Triple("bicycle", "🚲", "自行车"),
        Triple("airplane", "✈️", "飞机"), Triple("target", "🎯", "靶心"), Triple("gamepad", "🎮", "手柄"),
        Triple("key", "🔑", "钥匙"), Triple("lock", "🔒", "锁"), Triple("bulb", "💡", "灯泡"),
        Triple("book", "📖", "书本"), Triple("pencil", "✏️", "铅笔"), Triple("phone", "📱", "手机"),
        Triple("laptop", "💻", "电脑"), Triple("crystal", "🔮", "水晶球"), Triple("teddy", "🧸", "泰迪熊"),
        Triple("present", "🎁", "礼物"), Triple("balloon", "🎈", "气球"), Triple("magicwand", "🪄", "魔法棒")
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
    ) + extra.map { s("st-" + it.first, it.second, it.third, false, it.third + " sticker") }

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
    ) + static.take(24).mapIndexed { i, base ->
        s(
            "anim-" + base.asset.removePrefix("stickers/").removeSuffix(".png"),
            base.glyph,
            base.name + motions[i % motions.size],
            true,
            base.keywords + " 动态 " + motions[i % motions.size]
        )
    } + extra.map { s("anim-st-" + it.first, it.second, it.third + " 动", true, it.third + " 动态 sticker") }

    fun list(animated: Boolean): List<EmojiEntry> = if (animated) this.animated else static

    fun search(q: String): List<EmojiEntry> {
        val k = q.trim().lowercase()
        if (k.isEmpty()) return emptyList()
        return (static + animated).filter {
            it.glyph.contains(k) || it.name.lowercase().contains(k) || it.keywords.lowercase().contains(k)
        }
    }
}
