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

    /** 新增的 155 张透明贴纸：白色描边 + 轻投影，静态与动态各一套。 */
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

    /** 再新增的 95 组透明贴纸：静态与动态各一套，主题覆盖动物、植物、天气、交通、建筑、节日、音乐、运动、科技和水果。 */
    private val extra2 = listOf(
        Triple("giraffe", "🦒", "长颈鹿"),
        Triple("zebra", "🦓", "斑马"),
        Triple("kangaroo", "🦘", "袋鼠"),
        Triple("sloth", "🦥", "树懒"),
        Triple("otter", "🦦", "水獭"),
        Triple("badger", "🦡", "獾"),
        Triple("camel", "🐪", "骆驼"),
        Triple("flamingo", "🦩", "火烈鸟"),
        Triple("peacock", "🦚", "孔雀"),
        Triple("ladybug", "🐞", "瓢虫"),
        Triple("snail", "🐌", "蜗牛"),
        Triple("cricket", "🦗", "蟋蟀"),
        Triple("fish", "🐠", "热带鱼"),
        Triple("shark", "🦈", "鲨鱼"),
        Triple("crocodile", "🐊", "鳄鱼"),
        Triple("dove", "🕊️", "和平鸽"),
        Triple("cactus", "🌵", "仙人掌"),
        Triple("tulip", "🌷", "郁金香"),
        Triple("evergreen", "🌲", "松树"),
        Triple("tree", "🌳", "大树"),
        Triple("maple", "🍁", "枫叶"),
        Triple("leaves", "🍂", "落叶"),
        Triple("rice", "🌾", "稻穗"),
        Triple("sprout", "🌱", "幼苗"),
        Triple("potted", "🪴", "盆栽"),
        Triple("hibiscus", "🌺", "扶桑花"),
        Triple("blossom", "🌼", "小花"),
        Triple("mushroom", "🍄", "蘑菇"),
        Triple("sun", "☀️", "太阳"),
        Triple("suncloud", "🌤️", "晴间云"),
        Triple("cloudsun", "⛅", "多云"),
        Triple("rain", "🌧️", "下雨"),
        Triple("storm", "⛈️", "雷雨"),
        Triple("snowflake", "❄️", "雪花"),
        Triple("snowman", "☃️", "雪人"),
        Triple("tornado", "🌪️", "龙卷风"),
        Triple("oceanwave", "🌊", "海浪"),
        Triple("moon", "🌙", "月亮"),
        Triple("car", "🚗", "小汽车"),
        Triple("taxi", "🚕", "出租车"),
        Triple("bus", "🚌", "公交车"),
        Triple("ambulance", "🚑", "救护车"),
        Triple("firetruck", "🚒", "消防车"),
        Triple("scooter", "🛵", "小踏板"),
        Triple("helicopter", "🚁", "直升机"),
        Triple("sailboat", "⛵", "帆船"),
        Triple("train", "🚂", "蒸汽火车"),
        Triple("metro", "🚇", "地铁"),
        Triple("ufo", "🛸", "飞碟"),
        Triple("house", "🏠", "小屋"),
        Triple("castle", "🏰", "城堡"),
        Triple("tokyo_tower", "🗼", "铁塔"),
        Triple("castle_jp", "🏯", "日式城堡"),
        Triple("shrine", "⛩️", "鸟居"),
        Triple("camping", "🏕️", "露营"),
        Triple("beach", "🏖️", "海滩"),
        Triple("ferris", "🎡", "摩天轮"),
        Triple("pumpkin", "🎃", "南瓜灯"),
        Triple("xmas_tree", "🎄", "圣诞树"),
        Triple("fireworks", "🎆", "烟花"),
        Triple("firecracker", "🧨", "鞭炮"),
        Triple("candle", "🕯️", "蜡烛"),
        Triple("confetti_ball", "🎊", "彩球"),
        Triple("piano", "🎹", "钢琴"),
        Triple("drum", "🥁", "鼓"),
        Triple("trumpet", "🎺", "小号"),
        Triple("violin", "🎻", "小提琴"),
        Triple("mic", "🎤", "麦克风"),
        Triple("score", "🎼", "乐谱"),
        Triple("notes", "🎶", "音符"),
        Triple("football", "🏈", "橄榄球"),
        Triple("baseball", "⚾", "棒球"),
        Triple("tennis", "🎾", "网球"),
        Triple("volleyball", "🏐", "排球"),
        Triple("pingpong", "🏓", "乒乓球"),
        Triple("badminton", "🏸", "羽毛球"),
        Triple("boxing", "🥊", "拳击手套"),
        Triple("desktop", "🖥️", "台式机"),
        Triple("keyboard", "⌨️", "键盘"),
        Triple("mouse", "🖱️", "鼠标"),
        Triple("landline", "☎️", "电话"),
        Triple("movie_camera", "🎥", "摄影机"),
        Triple("battery", "🔋", "电池"),
        Triple("search", "🔍", "放大镜"),
        Triple("books", "📚", "一摞书"),
        Triple("paperclip", "📎", "回形针"),
        Triple("apple", "🍎", "苹果"),
        Triple("orange", "🍊", "橘子"),
        Triple("lemon", "🍋", "柠檬"),
        Triple("banana", "🍌", "香蕉"),
        Triple("cherry", "🍒", "樱桃"),
        Triple("peach", "🍑", "桃子"),
        Triple("mango", "🥭", "芒果"),
        Triple("pineapple", "🍍", "菠萝"),
        Triple("kiwi", "🥝", "猕猴桃"),
    )

    /** 2.6.0 新增 24 组：海洋、旅行、天空和派对主题，静态与动态各一套。 */
    private val extra3 = listOf(
        Triple("seal", "🦭", "海豹"), Triple("beaver", "🦫", "河狸"),
        Triple("dodo", "🦤", "渡渡鸟"), Triple("feather", "🪶", "羽毛"),
        Triple("lobster", "🦞", "龙虾"), Triple("crab", "🦀", "螃蟹"),
        Triple("blowfish", "🐡", "河豚"), Triple("squid", "🦑", "鱿鱼"),
        Triple("shell", "🐚", "贝壳"), Triple("coral", "🪸", "珊瑚"),
        Triple("lotus", "🪷", "荷花"), Triple("volcano", "🌋", "火山"),
        Triple("island", "🏝️", "海岛"), Triple("sunrise", "🌅", "日出"),
        Triple("comet", "☄️", "彗星"), Triple("planet", "🪐", "行星"),
        Triple("compass", "🧭", "指南针"), Triple("map", "🗺️", "地图"),
        Triple("satellite", "🛰️", "卫星"), Triple("luggage", "🧳", "行李箱"),
        Triple("backpack", "🎒", "背包"), Triple("sneaker", "👟", "球鞋"),
        Triple("sunglasses", "🕶️", "墨镜"), Triple("disco", "🪩", "迪斯科球")
    )

    /** 2.7.0 新增 32 组：海洋、植物、工具、乐器、运动和生活物件，静态与动态各一套。 */
    private val extra4 = listOf(
        Triple("jellyfish", "🪼", "水母"),
        Triple("bubbles", "🫧", "泡泡"),
        Triple("hyacinth", "🪻", "风信子"),
        Triple("pea", "🫛", "豌豆"),
        Triple("ginger", "🫚", "姜"),
        Triple("moose", "🫎", "驼鹿"),
        Triple("donkey", "🫏", "驴"),
        Triple("wing", "🪽", "翅膀"),
        Triple("fan", "🪭", "折扇"),
        Triple("hairpick", "🪮", "发梳"),
        Triple("axe", "🪓", "斧头"),
        Triple("wheel", "🛞", "车轮"),
        Triple("rollerskate", "🛼", "轮滑鞋"),
        Triple("flute", "🪈", "长笛"),
        Triple("maracas", "🪇", "沙锤"),
        Triple("nesting", "🪆", "套娃"),
        Triple("pinata", "🪅", "皮纳塔"),
        Triple("knot", "🪢", "绳结"),
        Triple("ballet", "🩰", "芭蕾鞋"),
        Triple("briefs", "🩲", "泳裤"),
        Triple("shorts", "🩳", "短裤"),
        Triple("helmet", "🪖", "头盔"),
        Triple("accordion", "🪗", "手风琴"),
        Triple("longdrum", "🪘", "长鼓"),
        Triple("coin", "🪙", "金币"),
        Triple("saw", "🪚", "锯子"),
        Triple("screwdriver", "🪛", "螺丝刀"),
        Triple("ladder", "🪜", "梯子"),
        Triple("hook", "🪝", "挂钩"),
        Triple("mirror", "🪞", "镜子"),
        Triple("window", "🪟", "窗户"),
        Triple("toothbrush", "🪥", "牙刷"),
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
    ) + extra.map { s("st-" + it.first, it.second, it.third, false, it.third + " sticker") } +
        extra2.map { s("st-n-" + it.first, it.second, it.third, false, it.third + " sticker 新") } +
        extra3.map { s("st-n2-" + it.first, it.second, it.third, false, it.third + " sticker 2.6") } +
        extra4.map { s("st-n3-" + it.first, it.second, it.third, false, it.third + " sticker 2.7") }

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
    } + extra.map { s("anim-st-" + it.first, it.second, it.third + " 动", true, it.third + " 动态 sticker") } +
        extra2.map { s("anim-st-n-" + it.first, it.second, it.third + " 动", true, it.third + " 动态 sticker 新") } +
        extra3.map { s("anim-st-n2-" + it.first, it.second, it.third + " 动", true, it.third + " 动态 sticker 2.6") } +
        extra4.map { s("anim-st-n3-" + it.first, it.second, it.third + " 动", true, it.third + " 动态 sticker 2.7") }

    fun list(animated: Boolean): List<EmojiEntry> = if (animated) this.animated else static

    fun search(q: String): List<EmojiEntry> {
        val k = q.trim().lowercase()
        if (k.isEmpty()) return emptyList()
        return (static + animated).filter {
            it.glyph.contains(k) || it.name.lowercase().contains(k) || it.keywords.lowercase().contains(k)
        }
    }
}
