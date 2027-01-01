package com.luogen.weavechat.ui4

/**
 * 聊天表情、符号和贴纸的内置目录。
 *
 * 这里是真正的数据源：输入栏面板、回应选择、通话页表情都从同一份目录取。
 * 贴纸先用“大号 emoji + 动效”实现，发送时是标准 emoji 文本，别的客户端至少能看到静态版；
 * 织语自己会在本地把动态贴纸播放成缩放动效，不依赖对方客户端支持。
 */
data class EmojiEntry(
    val glyph: String,
    val name: String,
    val tab: Int,
    val animated: Boolean = false,
    val sticker: Boolean = false,
    val keywords: String = "",
    /** 内置贴纸资源；空表示普通 emoji/符号。 */
    val asset: String = ""
)

object EmojiCatalog {
    const val COMMON = 0
    const val FACE = 1
    const val GESTURE = 2
    const val SYMBOL = 3
    const val ANIMAL = 4
    const val FOOD = 5
    const val ACTIVITY = 6
    const val OBJECT = 7
    const val NATURE = 8
    const val TRAVEL = 9
    const val WEATHER = 10
    const val FESTIVAL = 11
    const val MUSIC = 12
    const val SPORTS = 13
    const val STICKER_STATIC = 14
    const val STICKER_ANIMATED = 15

    val tabs = listOf(
        "常用", "表情", "手势", "符号", "动物", "美食", "活动", "物品",
        "自然", "出行", "天气", "节日", "音乐", "运动", "静态", "动态"
    )

    private fun e(g: String, n: String, t: Int, k: String = "") = EmojiEntry(g, n, t, false, false, k)
    private fun s(g: String, n: String, t: Int = STICKER_STATIC, animated: Boolean = false, k: String = "") =
        EmojiEntry(g, n, t, animated, true, k)

    /** 一行一个：emoji|中文名|搜索词。用紧凑文本扩充大类，避免几百个 e(...) 把文件撑成流水账。 */
    private fun pack(t: Int, raw: String): List<EmojiEntry> = raw.trim().lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { line ->
            val p = line.split('|')
            e(p[0], p.getOrElse(1) { p[0] }, t, p.getOrElse(2) { "" })
        }

    val all: List<EmojiEntry> = listOf(
        // 常用
        e("👍", "赞 好 顶", COMMON, "good like yes"),
        e("❤️", "爱心 喜欢 红心", COMMON, "heart love"),
        e("😂", "笑哭 大笑", COMMON, "laugh funny"),
        e("😮", "惊讶 吃惊", COMMON, "wow surprise"),
        e("😢", "哭 难过", COMMON, "sad cry"),
        e("🎉", "庆祝 彩带", COMMON, "party celebrate"),
        e("🔥", "火 热门", COMMON, "fire hot"),
        e("👏", "鼓掌 棒", COMMON, "clap good"),
        e("🙏", "感谢 拜托", COMMON, "thanks please"),
        e("💪", "加油 力量", COMMON, "strong"),
        e("👌", "好的 可以", COMMON, "ok"),
        e("✌️", "胜利 耶", COMMON, "victory"),
        e("🥰", "喜欢 爱你", COMMON, "love"),
        e("😎", "酷 墨镜", COMMON, "cool"),
        e("🤔", "思考 疑问", COMMON, "think"),
        e("😅", "汗 尴尬", COMMON, "sweat"),
        e("🙈", "捂眼 害羞", COMMON, "shy"),
        e("💯", "满分 一百", COMMON, "100"),
        e("✅", "对 完成", COMMON, "check done"),
        e("❌", "错 不行", COMMON, "no cross"),
        e("⭐", "星 收藏", COMMON, "star"),
        e("🚀", "火箭 冲", COMMON, "rocket"),
        e("🌹", "玫瑰 花", COMMON, "rose flower"),
        e("🍻", "干杯 喝酒", COMMON, "cheers"),
        e("🥳", "派对 开心", COMMON, "party"),
        e("😴", "睡觉 困", COMMON, "sleep"),
        e("🤯", "爆炸头 震惊", COMMON, "mind blown"),
        e("🤝", "握手 合作", COMMON, "handshake"),
        e("💐", "花束 祝福", COMMON, "bouquet"),
        e("🌈", "彩虹 好运", COMMON, "rainbow"),

        // 表情
        e("😀", "开心 笑", FACE, "smile"),
        e("😃", "高兴 笑", FACE, "happy"),
        e("😄", "大笑 开心", FACE, "laugh"),
        e("😁", "露齿笑", FACE, "grin"),
        e("😆", "眯眼笑", FACE, "laugh"),
        e("😉", "眨眼", FACE, "wink"),
        e("😊", "微笑 害羞", FACE, "smile"),
        e("🙂", "微笑", FACE, "smile"),
        e("🙃", "倒脸 无奈", FACE, "upside"),
        e("😋", "好吃 馋", FACE, "yummy"),
        e("😛", "吐舌", FACE, "tongue"),
        e("😜", "眨眼吐舌", FACE, "wink tongue"),
        e("🤪", "滑稽 疯", FACE, "crazy"),
        e("😝", "吐舌 搞怪", FACE, "tongue"),
        e("🤑", "发财 钱", FACE, "money"),
        e("🤗", "拥抱", FACE, "hug"),
        e("🤭", "偷笑 捂嘴", FACE, "giggle"),
        e("🤫", "嘘 安静", FACE, "quiet"),
        e("🤐", "闭嘴 拉链", FACE, "zip"),
        e("😐", "无语 平静", FACE, "neutral"),
        e("😑", "无语", FACE, "blank"),
        e("😶", "沉默", FACE, "silent"),
        e("😏", "得意 坏笑", FACE, "smirk"),
        e("😒", "不爽 嫌弃", FACE, "annoyed"),
        e("🙄", "翻白眼", FACE, "eye roll"),
        e("😬", "尴尬 咬牙", FACE, "awkward"),
        e("😌", "放松 舒心", FACE, "relax"),
        e("😔", "失落", FACE, "sad"),
        e("😪", "困 想睡", FACE, "sleepy"),
        e("🤤", "流口水", FACE, "drool"),
        e("😵", "晕", FACE, "dizzy"),
        e("🤐", "保密", FACE, "secret"),
        e("🥺", "可怜 求求", FACE, "please"),
        e("😭", "大哭", FACE, "cry"),
        e("😤", "生气 哼", FACE, "angry"),
        e("😡", "愤怒", FACE, "angry"),
        e("🤬", "骂人 生气", FACE, "swear"),
        e("😱", "惊恐 害怕", FACE, "scream"),
        e("😨", "害怕", FACE, "fear"),
        e("😰", "冷汗", FACE, "anxious"),
        e("😥", "失望 汗", FACE, "sad"),
        e("😓", "流汗", FACE, "sweat"),
        e("🤩", "星星眼 追星", FACE, "star eyes"),
        e("😲", "吃惊", FACE, "surprised"),
        e("😳", "脸红 尴尬", FACE, "blush"),
        e("🥶", "冷 冻", FACE, "cold"),
        e("🥵", "热", FACE, "hot"),
        e("😷", "口罩 生病", FACE, "mask"),
        e("🤒", "发烧", FACE, "sick"),
        e("🤕", "受伤", FACE, "hurt"),
        e("🤢", "恶心", FACE, "sick"),
        e("🤮", "吐", FACE, "vomit"),
        e("🤧", "打喷嚏", FACE, "sneeze"),
        e("😇", "天使 好人", FACE, "angel"),
        e("🤠", "牛仔", FACE, "cowboy"),
        e("🥸", "伪装 假发", FACE, "disguise"),
        e("🤓", "书呆子", FACE, "nerd"),
        e("🧐", "单片眼镜 研究", FACE, "monocle"),
        e("👻", "鬼 幽灵", FACE, "ghost"),
        e("👽", "外星人", FACE, "alien"),
        e("🤖", "机器人", FACE, "robot"),
        e("💩", "便便", FACE, "poop"),
        e("😺", "猫 笑", FACE, "cat"),
        e("😸", "猫 开心", FACE, "cat"),
        e("😹", "猫 笑哭", FACE, "cat"),
        e("😻", "猫 爱心眼", FACE, "cat love"),
        e("😼", "猫 得意", FACE, "cat"),
        e("😽", "猫 亲", FACE, "cat kiss"),
        e("🙀", "猫 惊", FACE, "cat"),
        e("😿", "猫 哭", FACE, "cat cry"),
        e("😾", "猫 生气", FACE, "cat angry"),

        // 手势
        e("👋", "挥手 你好 再见", GESTURE, "hello bye"),
        e("🤚", "举手", GESTURE, "hand"),
        e("🖐️", "手掌 五", GESTURE, "five"),
        e("✋", "停 举手", GESTURE, "stop"),
        e("🖖", "瓦肯 举手", GESTURE, "spock"),
        e("👈", "左指", GESTURE, "left"),
        e("👉", "右指", GESTURE, "right"),
        e("👆", "上指", GESTURE, "up"),
        e("👇", "下指", GESTURE, "down"),
        e("☝️", "食指 上", GESTURE, "one"),
        e("👊", "拳头 加油", GESTURE, "fist"),
        e("✊", "举拳", GESTURE, "fist"),
        e("🤛", "左拳", GESTURE, "fist"),
        e("🤜", "右拳", GESTURE, "fist"),
        e("👏", "鼓掌", GESTURE, "clap"),
        e("🙌", "举手庆祝", GESTURE, "hooray"),
        e("👐", "张开手", GESTURE, "open hands"),
        e("🤲", "捧手", GESTURE, "palms"),
        e("🤝", "握手", GESTURE, "handshake"),
        e("🙏", "合十 感谢", GESTURE, "pray thanks"),
        e("✍️", "写字", GESTURE, "write"),
        e("💅", "美甲", GESTURE, "nail"),
        e("🤳", "自拍", GESTURE, "selfie"),
        e("💪", "肌肉 加油", GESTURE, "muscle"),
        e("🦾", "机械臂", GESTURE, "robot arm"),
        e("🦿", "机械腿", GESTURE, "robot leg"),
        e("🦵", "腿", GESTURE, "leg"),
        e("🦶", "脚", GESTURE, "foot"),
        e("👂", "耳朵 听", GESTURE, "ear"),
        e("👃", "鼻子", GESTURE, "nose"),
        e("🧠", "大脑 聪明", GESTURE, "brain"),
        e("👀", "眼睛 看", GESTURE, "eyes"),
        e("👁️", "一只眼", GESTURE, "eye"),
        e("👅", "舌头", GESTURE, "tongue"),
        e("👄", "嘴唇", GESTURE, "lips"),
        e("💋", "吻", GESTURE, "kiss"),
        e("🫶", "比心", GESTURE, "heart hands"),
        e("🫰", "比心 手指", GESTURE, "finger heart"),
        e("🤌", "捏手", GESTURE, "pinch"),
        e("🤏", "一点点", GESTURE, "small"),
        e("👌", "OK", GESTURE, "ok"),
        e("🤟", "爱你手势", GESTURE, "love"),
        e("🤘", "摇滚", GESTURE, "rock"),
        e("🤙", "打电话 六", GESTURE, "call"),
        e("👎", "踩 不行", GESTURE, "down no"),
        e("👊", "碰拳", GESTURE, "fist"),
        e("🫡", "敬礼", GESTURE, "salute"),
        e("🫠", "融化", GESTURE, "melt"),
        e("🫣", "偷看", GESTURE, "peek"),
        e("🫢", "惊讶捂嘴", GESTURE, "gasp"),
        e("🫥", "隐身", GESTURE, "invisible"),
        e("🫦", "咬唇", GESTURE, "lip"),
        e("🫅", "戴皇冠", GESTURE, "crown"),
        e("🫃", "怀孕", GESTURE, "pregnant"),
        e("🫄", "怀孕", GESTURE, "pregnant"),

        // 符号
        e("❤️", "红心", SYMBOL, "heart"),
        e("🧡", "橙心", SYMBOL, "heart"),
        e("💛", "黄心", SYMBOL, "heart"),
        e("💚", "绿心", SYMBOL, "heart"),
        e("💙", "蓝心", SYMBOL, "heart"),
        e("💜", "紫心", SYMBOL, "heart"),
        e("🖤", "黑心", SYMBOL, "heart"),
        e("🤍", "白心", SYMBOL, "heart"),
        e("🤎", "棕心", SYMBOL, "heart"),
        e("💔", "心碎", SYMBOL, "broken heart"),
        e("❣️", "心叹号", SYMBOL, "heart"),
        e("💕", "两颗心", SYMBOL, "hearts"),
        e("💞", "旋转心", SYMBOL, "hearts"),
        e("💓", "心跳", SYMBOL, "heartbeat"),
        e("💗", "成长心", SYMBOL, "heart"),
        e("💖", "闪亮心", SYMBOL, "heart"),
        e("💘", "一箭穿心", SYMBOL, "cupid"),
        e("💝", "礼物心", SYMBOL, "gift heart"),
        e("💟", "心装饰", SYMBOL, "heart"),
        e("✨", "闪光 星星", SYMBOL, "sparkle"),
        e("🌟", "亮星", SYMBOL, "star"),
        e("💫", "眩晕星", SYMBOL, "dizzy"),
        e("⭐", "星", SYMBOL, "star"),
        e("🌠", "流星", SYMBOL, "shooting star"),
        e("🌌", "银河", SYMBOL, "galaxy"),
        e("☀️", "太阳 晴", SYMBOL, "sun"),
        e("🌤️", "晴间云", SYMBOL, "sun cloud"),
        e("⛅", "多云", SYMBOL, "cloud"),
        e("☁️", "云", SYMBOL, "cloud"),
        e("🌧️", "下雨", SYMBOL, "rain"),
        e("⛈️", "雷雨", SYMBOL, "storm"),
        e("❄️", "雪花 冷", SYMBOL, "snow"),
        e("🔥", "火", SYMBOL, "fire"),
        e("💧", "水滴", SYMBOL, "drop"),
        e("🌊", "海浪", SYMBOL, "wave"),
        e("🎵", "音符", SYMBOL, "music"),
        e("🎶", "音符 音乐", SYMBOL, "music"),
        e("🎤", "麦克风", SYMBOL, "mic"),
        e("🎧", "耳机", SYMBOL, "headphone"),
        e("🎸", "吉他", SYMBOL, "guitar"),
        e("🥁", "鼓", SYMBOL, "drum"),
        e("🎹", "钢琴", SYMBOL, "piano"),
        e("🎺", "小号", SYMBOL, "trumpet"),
        e("🎻", "小提琴", SYMBOL, "violin"),
        e("📷", "相机", SYMBOL, "camera"),
        e("📱", "手机", SYMBOL, "phone"),
        e("💻", "电脑", SYMBOL, "laptop"),
        e("⌨️", "键盘", SYMBOL, "keyboard"),
        e("🖥️", "显示器", SYMBOL, "desktop"),
        e("🖨️", "打印机", SYMBOL, "printer"),
        e("💡", "灯泡 想法", SYMBOL, "idea"),
        e("🔋", "电池", SYMBOL, "battery"),
        e("🔌", "插头", SYMBOL, "plug"),
        e("🔒", "锁 安全", SYMBOL, "lock"),
        e("🔑", "钥匙", SYMBOL, "key"),
        e("🛡️", "盾牌 安全", SYMBOL, "shield"),
        e("⚙️", "齿轮 设置", SYMBOL, "gear"),
        e("🔧", "扳手", SYMBOL, "wrench"),
        e("🔨", "锤子", SYMBOL, "hammer"),
        e("⚡", "闪电", SYMBOL, "bolt"),
        e("💥", "爆炸", SYMBOL, "boom"),
        e("💯", "满分", SYMBOL, "100"),
        e("✅", "对", SYMBOL, "check"),
        e("☑️", "勾选", SYMBOL, "check"),
        e("✔️", "勾", SYMBOL, "check"),
        e("❌", "错", SYMBOL, "cross"),
        e("✖️", "乘 错", SYMBOL, "multiply"),
        e("➕", "加", SYMBOL, "plus"),
        e("➖", "减", SYMBOL, "minus"),
        e("➗", "除", SYMBOL, "divide"),
        e("🟰", "等号", SYMBOL, "equal"),
        e("❓", "问号", SYMBOL, "question"),
        e("❔", "白问号", SYMBOL, "question"),
        e("❗", "感叹号", SYMBOL, "exclamation"),
        e("❕", "白感叹号", SYMBOL, "exclamation"),
        e("‼️", "双叹号", SYMBOL, "exclamation"),
        e("⁉️", "叹问号", SYMBOL, "question"),
        e("©️", "版权", SYMBOL, "copyright"),
        e("®️", "注册商标", SYMBOL, "registered"),
        e("™️", "商标", SYMBOL, "trademark"),
        e("§", "章节", SYMBOL, "section"),
        e("¶", "段落", SYMBOL, "paragraph"),
        e("•", "点", SYMBOL, "bullet"),
        e("…", "省略", SYMBOL, "ellipsis"),
        e("—", "破折号", SYMBOL, "dash"),
        e("€", "欧元", SYMBOL, "euro"),
        e("£", "英镑", SYMBOL, "pound"),
        e("¥", "人民币 日元", SYMBOL, "yen"),
        e("¢", "美分", SYMBOL, "cent"),
        e("₹", "卢比", SYMBOL, "rupee"),
        e("₽", "卢布", SYMBOL, "ruble"),
        e("₩", "韩元", SYMBOL, "won"),
        e("₪", "谢克尔", SYMBOL, "shekel"),
        e("₫", "越南盾", SYMBOL, "dong"),
        e("₴", "格里夫纳", SYMBOL, "hryvnia"),
        e("₦", "奈拉", SYMBOL, "naira"),
        e("₱", "比索", SYMBOL, "peso"),
        e("₡", "科朗", SYMBOL, "colon"),
        e("₲", "瓜拉尼", SYMBOL, "guarani"),
        e("₵", "塞地", SYMBOL, "cedi"),
        e("₸", "坚戈", SYMBOL, "tenge"),
        e("₮", "图格里克", SYMBOL, "tugrik"),
        e("₺", "里拉", SYMBOL, "lira"),
        e("₼", "马纳特", SYMBOL, "manat"),
        e("₾", "拉里", SYMBOL, "lari"),
        e("₿", "比特币", SYMBOL, "bitcoin"),
        e("→", "右箭头", SYMBOL, "arrow right"),
        e("←", "左箭头", SYMBOL, "arrow left"),
        e("↑", "上箭头", SYMBOL, "arrow up"),
        e("↓", "下箭头", SYMBOL, "arrow down"),
        e("↔️", "左右箭头", SYMBOL, "arrow"),
        e("↕️", "上下箭头", SYMBOL, "arrow"),
        e("↗️", "右上箭头", SYMBOL, "arrow"),
        e("↘️", "右下箭头", SYMBOL, "arrow"),
        e("↙️", "左下箭头", SYMBOL, "arrow"),
        e("↖️", "左上箭头", SYMBOL, "arrow"),
        e("🔄", "刷新 循环", SYMBOL, "refresh"),
        e("🔁", "重复", SYMBOL, "repeat"),
        e("🔂", "单曲循环", SYMBOL, "repeat one"),
        e("▶️", "播放", SYMBOL, "play"),
        e("⏸️", "暂停", SYMBOL, "pause"),
        e("⏹️", "停止", SYMBOL, "stop"),
        e("⏺️", "录制", SYMBOL, "record"),
        e("⏭️", "下一首", SYMBOL, "next"),
        e("⏮️", "上一首", SYMBOL, "previous"),
        e("⏩", "快进", SYMBOL, "fast forward"),
        e("⏪", "快退", SYMBOL, "rewind"),
        e("🔔", "铃铛 通知", SYMBOL, "bell"),
        e("🔕", "静音", SYMBOL, "mute"),
        e("📌", "图钉 置顶", SYMBOL, "pin"),
        e("📍", "位置", SYMBOL, "location"),
        e("📎", "回形针 附件", SYMBOL, "clip"),
        e("📁", "文件夹", SYMBOL, "folder"),
        e("📂", "打开文件夹", SYMBOL, "folder"),
        e("📄", "文件", SYMBOL, "file"),
        e("📝", "备忘录", SYMBOL, "note"),
        e("📅", "日历", SYMBOL, "calendar"),
        e("⏰", "闹钟", SYMBOL, "alarm"),
        e("⏳", "沙漏", SYMBOL, "hourglass"),
        e("⌛", "沙漏", SYMBOL, "hourglass"),
        e("🕐", "时钟", SYMBOL, "clock"),

        // 静态贴纸：大号图案，点一下作为贴纸消息发送
        s("🐱", "猫 可爱", STICKER_STATIC, false, "cat"),
        s("🐶", "狗 可爱", STICKER_STATIC, false, "dog"),
        s("🐼", "熊猫", STICKER_STATIC, false, "panda"),
        s("🐸", "青蛙", STICKER_STATIC, false, "frog"),
        s("🐰", "兔子", STICKER_STATIC, false, "rabbit"),
        s("🦊", "狐狸", STICKER_STATIC, false, "fox"),
        s("🐻", "熊", STICKER_STATIC, false, "bear"),
        s("🐨", "考拉", STICKER_STATIC, false, "koala"),
        s("🐯", "老虎", STICKER_STATIC, false, "tiger"),
        s("🦁", "狮子", STICKER_STATIC, false, "lion"),
        s("🐮", "牛", STICKER_STATIC, false, "cow"),
        s("🐷", "猪", STICKER_STATIC, false, "pig"),
        s("🐵", "猴", STICKER_STATIC, false, "monkey"),
        s("🐔", "鸡", STICKER_STATIC, false, "chicken"),
        s("🐧", "企鹅", STICKER_STATIC, false, "penguin"),
        s("🐦", "鸟", STICKER_STATIC, false, "bird"),
        s("🦄", "独角兽", STICKER_STATIC, false, "unicorn"),
        s("🐝", "蜜蜂", STICKER_STATIC, false, "bee"),
        s("🦋", "蝴蝶", STICKER_STATIC, false, "butterfly"),
        s("🐙", "章鱼", STICKER_STATIC, false, "octopus"),
        s("🐳", "鲸鱼", STICKER_STATIC, false, "whale"),
        s("🐬", "海豚", STICKER_STATIC, false, "dolphin"),
        s("🦖", "恐龙", STICKER_STATIC, false, "dinosaur"),
        s("🌻", "向日葵", STICKER_STATIC, false, "flower"),
        s("🌷", "郁金香", STICKER_STATIC, false, "flower"),
        s("🌸", "樱花", STICKER_STATIC, false, "flower"),
        s("🍀", "四叶草 好运", STICKER_STATIC, false, "clover luck"),
        s("🍎", "苹果", STICKER_STATIC, false, "apple"),
        s("🍓", "草莓", STICKER_STATIC, false, "strawberry"),
        s("🍉", "西瓜", STICKER_STATIC, false, "watermelon"),
        s("🍕", "披萨", STICKER_STATIC, false, "pizza"),
        s("🍔", "汉堡", STICKER_STATIC, false, "burger"),
        s("🍟", "薯条", STICKER_STATIC, false, "fries"),
        s("🍰", "蛋糕", STICKER_STATIC, false, "cake"),
        s("🍩", "甜甜圈", STICKER_STATIC, false, "donut"),
        s("☕", "咖啡", STICKER_STATIC, false, "coffee"),
        s("🍵", "茶", STICKER_STATIC, false, "tea"),
        s("🍺", "啤酒", STICKER_STATIC, false, "beer"),
        s("🎁", "礼物", STICKER_STATIC, false, "gift"),
        s("🎈", "气球", STICKER_STATIC, false, "balloon"),
        s("🎂", "生日蛋糕", STICKER_STATIC, false, "birthday"),
        s("💎", "钻石", STICKER_STATIC, false, "diamond"),
        s("👑", "皇冠", STICKER_STATIC, false, "crown"),
        s("🔮", "水晶球", STICKER_STATIC, false, "crystal"),
        s("🧸", "泰迪熊", STICKER_STATIC, false, "teddy"),
        s("🎮", "游戏手柄", STICKER_STATIC, false, "game"),
        s("⚽", "足球", STICKER_STATIC, false, "football"),
        s("🏀", "篮球", STICKER_STATIC, false, "basketball"),
        s("🎯", "靶心", STICKER_STATIC, false, "target"),

        // 动态贴纸：织语内显示缩放/弹跳动效；发送仍是兼容的 emoji
        s("🎉", "庆祝 彩带 动", STICKER_ANIMATED, true, "party"),
        s("🎊", "撒花 动", STICKER_ANIMATED, true, "confetti"),
        s("❤️", "爱心 跳动", STICKER_ANIMATED, true, "heart"),
        s("💖", "闪亮爱心 动", STICKER_ANIMATED, true, "heart"),
        s("🔥", "火焰 动", STICKER_ANIMATED, true, "fire"),
        s("🌈", "彩虹 动", STICKER_ANIMATED, true, "rainbow"),
        s("⭐", "星星 闪", STICKER_ANIMATED, true, "star"),
        s("✨", "闪光 动", STICKER_ANIMATED, true, "sparkle"),
        s("💫", "晕星 动", STICKER_ANIMATED, true, "dizzy"),
        s("🚀", "火箭 动", STICKER_ANIMATED, true, "rocket"),
        s("🦄", "独角兽 动", STICKER_ANIMATED, true, "unicorn"),
        s("👻", "幽灵 动", STICKER_ANIMATED, true, "ghost"),
        s("🤖", "机器人 动", STICKER_ANIMATED, true, "robot"),
        s("🐱", "猫猫 动", STICKER_ANIMATED, true, "cat"),
        s("🐶", "狗狗 动", STICKER_ANIMATED, true, "dog"),
        s("🐼", "熊猫 动", STICKER_ANIMATED, true, "panda"),
        s("🎂", "蛋糕 动", STICKER_ANIMATED, true, "cake"),
        s("🎁", "礼物 动", STICKER_ANIMATED, true, "gift"),
        s("🍀", "四叶草 动", STICKER_ANIMATED, true, "luck"),
        s("🌻", "向日葵 动", STICKER_ANIMATED, true, "flower"),
        s("💎", "钻石 动", STICKER_ANIMATED, true, "diamond"),
        s("👑", "皇冠 动", STICKER_ANIMATED, true, "crown"),
        s("🎮", "游戏 动", STICKER_ANIMATED, true, "game"),
        s("💯", "满分 动", STICKER_ANIMATED, true, "100")
    ) + pack(
        ANIMAL, """
🐶|狗|dog puppy
🐱|猫|cat
🐭|老鼠|mouse
🐹|仓鼠|hamster
🐰|兔子|rabbit
🦊|狐狸|fox
🐻|熊|bear
🐼|熊猫|panda
🐨|考拉|koala
🐯|老虎|tiger
🦁|狮子|lion
🐮|牛|cow
🐷|猪|pig
🐸|青蛙|frog
🐵|猴子|monkey
🐔|鸡|chicken
🐧|企鹅|penguin
🐦|小鸟|bird
🐤|小鸡|chick
🦆|鸭子|duck
🦅|老鹰|eagle
🦉|猫头鹰|owl
🦇|蝙蝠|bat
🐺|狼|wolf
🐗|野猪|boar
🐴|马|horse
🦄|独角兽|unicorn
🐝|蜜蜂|bee
🐛|毛毛虫|bug
🦋|蝴蝶|butterfly
🐌|蜗牛|snail
🐞|瓢虫|ladybug
🐜|蚂蚁|ant
🕷️|蜘蛛|spider
🐢|乌龟|turtle
🐍|蛇|snake
🦎|蜥蜴|lizard
🐙|章鱼|octopus
🦑|鱿鱼|squid
🦐|虾|shrimp
🦀|螃蟹|crab
🐡|河豚|puffer
🐠|热带鱼|fish
🐟|鱼|fish
🐬|海豚|dolphin
🐳|鲸鱼|whale
🦈|鲨鱼|shark
🦭|海豹|seal
🐊|鳄鱼|crocodile
🦓|斑马|zebra
🦒|长颈鹿|giraffe
🦘|袋鼠|kangaroo
🦬|野牛|bison
🐎|马|horse
🐖|猪|pig
🐏|公羊|ram
🐑|绵羊|sheep
🦙|羊驼|llama
🐐|山羊|goat
🦌|鹿|deer
🐕|狗|dog
🐩|贵宾犬|poodle
🐈|猫|cat
🐓|公鸡|rooster
🦃|火鸡|turkey
🦚|孔雀|peacock
🦜|鹦鹉|parrot
🦢|天鹅|swan
🦩|火烈鸟|flamingo
🕊️|白鸽|dove
🐇|兔子|rabbit
🦝|浣熊|raccoon
🦨|臭鼬|skunk
🦡|獾|badger
🦫|河狸|beaver
🦦|水獭|otter
🦥|树懒|sloth
🐿️|松鼠|squirrel
🦔|刺猬|hedgehog
"""
    ) + pack(
        FOOD, """
🍏|青苹果|apple
🍎|苹果|apple
🍐|梨|pear
🍊|橘子|orange
🍋|柠檬|lemon
🍌|香蕉|banana
🍉|西瓜|watermelon
🍇|葡萄|grape
🍓|草莓|strawberry
🫐|蓝莓|blueberry
🍈|甜瓜|melon
🍒|樱桃|cherry
🍑|桃子|peach
🥭|芒果|mango
🍍|菠萝|pineapple
🥥|椰子|coconut
🥝|猕猴桃|kiwi
🍅|番茄|tomato
🍆|茄子|eggplant
🥑|牛油果|avocado
🥦|西兰花|broccoli
🥬|青菜|leafy
🥒|黄瓜|cucumber
🌶️|辣椒|chili
🫑|甜椒|pepper
🌽|玉米|corn
🥕|胡萝卜|carrot
🫒|橄榄|olive
🧄|大蒜|garlic
🧅|洋葱|onion
🥔|土豆|potato
🍠|红薯|sweet potato
🥐|可颂|croissant
🥯|贝果|bagel
🍞|面包|bread
🥖|法棍|baguette
🥨|椒盐卷饼|pretzel
🧀|奶酪|cheese
🥚|鸡蛋|egg
🍳|煎蛋|fried egg
🧈|黄油|butter
🥞|松饼|pancake
🧇|华夫饼|waffle
🥓|培根|bacon
🥩|牛排|steak
🍗|鸡腿|chicken leg
🍖|肉|meat
🦴|骨头|bone
🌭|热狗|hotdog
🍔|汉堡|burger
🍟|薯条|fries
🍕|披萨|pizza
🫓|烤饼|flatbread
🥪|三明治|sandwich
🥙|口袋饼|pita
🧆|炸丸子|falafel
🌮|塔可|taco
🌯|卷饼|burrito
🥗|沙拉|salad
🥘|炖菜|paella
🫕|火锅|hotpot
🥫|罐头|can
🍝|意面|pasta
🍜|拉面|ramen
🍲|汤|soup
🍛|咖喱饭|curry
🍣|寿司|sushi
🍱|便当|bento
🥟|饺子|dumpling
🦪|生蚝|oyster
🍤|炸虾|shrimp
🍙|饭团|rice ball
🍚|米饭|rice
🍘|米饼|rice cracker
🍥|鱼板|fish cake
🥠|幸运饼|fortune cookie
🥮|月饼|mooncake
🍢|关东煮|oden
🍡|团子|dango
🍧|刨冰|shaved ice
🍨|冰淇淋|ice cream
🍦|甜筒|icecream
🥧|派|pie
🧁|纸杯蛋糕|cupcake
🍰|蛋糕|cake
🎂|生日蛋糕|birthday cake
🍮|布丁|pudding
🍭|棒棒糖|lollipop
🍬|糖果|candy
🍫|巧克力|chocolate
🍿|爆米花|popcorn
🍩|甜甜圈|donut
🍪|饼干|cookie
🌰|栗子|chestnut
🥜|花生|peanut
🍯|蜂蜜|honey
🥛|牛奶|milk
🍼|奶瓶|baby bottle
🫖|茶壶|teapot
☕|咖啡|coffee
🍵|茶|tea
🧃|果汁|juice
🥤|饮料|drink
🧋|奶茶|boba
🍶|清酒|sake
🍺|啤酒|beer
🍻|干杯|cheers
🥂|香槟|champagne
🍷|红酒|wine
🥃|威士忌|whisky
🍸|鸡尾酒|cocktail
🍹|果汁酒|tropical
🧉|马黛茶|mate
🍾|香槟瓶|champagne
"""
    ) + pack(
        ACTIVITY, """
⚽|足球|soccer
🏀|篮球|basketball
🏈|橄榄球|football
⚾|棒球|baseball
🥎|垒球|softball
🎾|网球|tennis
🏐|排球|volleyball
🏉|橄榄球|rugby
🥏|飞盘|frisbee
🎱|台球|billiards
🪀|悠悠球|yoyo
🏓|乒乓|pingpong
🏸|羽毛球|badminton
🏒|冰球|hockey
🏑|曲棍球|field hockey
🥍|长曲棍球|lacrosse
🏏|板球|cricket
🪃|回旋镖|boomerang
🥅|球门|goal
⛳|高尔夫|golf
🪁|风筝|kite
🏹|射箭|archery
🎣|钓鱼|fishing
🤿|潜水|diving
🥊|拳击|boxing
🥋|武术|martial arts
🎽|运动服|running shirt
🛹|滑板|skateboard
🛼|轮滑|roller skate
🛷|雪橇|sled
🥌|冰壶|curling
🎿|滑雪|ski
⛷️|滑雪者|skier
🏂|单板滑雪|snowboard
🪂|滑翔伞|parachute
🏋️|举重|weightlifting
🤼|摔跤|wrestling
🤸|侧手翻|cartwheel
⛹️|运球|basketball player
🤺|击剑|fencing
🤾|手球|handball
🏌️|高尔夫|golfer
🏇|赛马|horse racing
🧘|瑜伽|yoga
🏄|冲浪|surfing
🏊|游泳|swimming
🤽|水球|water polo
🚣|划船|rowing
🧗|攀岩|climbing
🚵|山地车|mountain bike
🚴|骑车|cycling
🎪|马戏团|circus
🎭|戏剧|theater
🎨|调色板|palette
🎬|打板|movie
🎤|麦克风|microphone
🎧|耳机|headphones
🎼|乐谱|sheet music
🎹|钢琴|piano
🥁|鼓|drum
🪘|长鼓|conga
🎷|萨克斯|sax
🎺|小号|trumpet
🪗|手风琴|accordion
🎸|吉他|guitar
🪕|班卓琴|banjo
🎻|小提琴|violin
🎲|骰子|dice
♟️|棋子|chess
🎯|靶心|target
🎳|保龄球|bowling
🎮|游戏手柄|gamepad
🎰|老虎机|slot
🧩|拼图|puzzle
"""
    ) + pack(
        OBJECT, """
⌚|手表|watch
📱|手机|phone
💻|电脑|laptop
⌨️|键盘|keyboard
🖥️|显示器|desktop
🖨️|打印机|printer
🖱️|鼠标|mouse
🕹️|摇杆|joystick
💽|光盘|disk
💾|软盘|floppy
💿|光盘|cd
📀|dvd|dvd
📼|录像带|vhs
📷|相机|camera
📸|闪光灯相机|camera flash
📹|摄像机|video camera
🎥|电影机|movie camera
📽️|放映机|projector
🎞️|胶片|film
📞|电话|phone
☎️|座机|telephone
📟|寻呼机|pager
📠|传真|fax
📺|电视|tv
📻|收音机|radio
🎙️|录音棚话筒|studio mic
🧭|指南针|compass
⏱️|秒表|stopwatch
⏲️|计时器|timer
⏰|闹钟|alarm
🕰️|座钟|clock
⌛|沙漏|hourglass
📡|卫星天线|satellite
🔋|电池|battery
🔌|插头|plug
💡|灯泡|idea
🔦|手电筒|flashlight
🕯️|蜡烛|candle
🪔|油灯|oil lamp
🧯|灭火器|extinguisher
🛢️|油桶|oil drum
💸|飞钱|money
💵|美元|dollar
💴|日元|yen
💶|欧元|euro
💷|英镑|pound
🪙|硬币|coin
💰|钱袋|money bag
💳|银行卡|card
🧾|收据|receipt
💎|钻石|diamond
⚖️|天平|scale
🧰|工具箱|toolbox
🔧|扳手|wrench
🔨|锤子|hammer
⚒️|锤镐|tools
🛠️|工具|tools
⛏️|镐|pick
🪚|锯子|工具 木工 saw
🔩|螺母|nut
⚙️|齿轮|gear
🧱|砖|brick
⛓️|链条|chain
🧲|磁铁|magnet
💣|炸弹|bomb
🧨|爆竹|firecracker
🪓|斧头|工具 砍伐 axe
🔪|刀|knife
🗡️|匕首|dagger
⚔️|交叉剑|swords
🛡️|盾牌|shield
⚰️|棺材|coffin
🏺|陶罐|amphora
🔮|水晶球|crystal ball
📿|念珠|beads
🧿|护身符|amulet
💈|理发店|barber
⚗️|蒸馏器|alembic
🔭|望远镜|telescope
🔬|显微镜|microscope
🩹|创可贴|bandage
🩺|听诊器|stethoscope
🩻|X光|xray
💊|药丸|pill
💉|针筒|syringe
🧬|DNA|dna
🦠|微生物|microbe
🧫|培养皿|petri
🧪|试管|test tube
🌡️|温度计|thermometer
🧹|扫帚|broom
🧺|篮子|basket
🧻|卷纸|toilet paper
🚽|马桶|toilet
🚿|淋浴|shower
🛁|浴缸|bathtub
🧼|肥皂|soap
🪥|牙刷|toothbrush
🧥|外套|coat
👖|裤子|jeans
👗|连衣裙|dress
🪒|剃刀|razor
🧽|海绵|sponge
🪣|水桶|工具 清洁 bucket
🧴|乳液|lotion
🔑|钥匙|key
🗝️|旧钥匙|old key
🚪|门|door
🪑|椅子|chair
🛋️|沙发|sofa
🛏️|床|bed
🛌|睡觉|sleeping
🧸|泰迪熊|teddy
🪆|套娃|nesting doll
🖼️|画框|picture
🪞|镜子|mirror
🪟|窗户|window
🛍️|购物袋|shopping bag
🛒|购物车|cart
🎁|礼物|gift
🎈|气球|balloon
🎏|鲤鱼旗|carp flag
🎀|蝴蝶结|ribbon
🪄|魔法棒|magic wand
🪅|皮纳塔|pinata
🎊|彩球|confetti
🎉|彩带|party
🎎|人偶|dolls
🏮|灯笼|lantern
🎐|风铃|wind chime
🧧|红包|red envelope
"""
    ) + pack(
        NATURE, """
🌵|仙人掌|cactus desert
🌷|郁金香|tulip flower
🌲|松树|evergreen pine
🌳|大树|tree forest
🌴|棕榈树|palm
🌱|幼苗|sprout grow
🪴|盆栽|potted plant
🌺|扶桑花|hibiscus flower
🌼|小花|blossom flower
🌻|向日葵|sunflower
🌹|玫瑰|rose
🌷|郁金香|tulip
🌸|樱花|cherry blossom
💐|花束|bouquet
🪷|荷花|lotus
💮|白花|white flower
🍄|蘑菇|mushroom
🌰|栗子|chestnut
🍁|枫叶|maple leaf
🍂|落叶|fallen leaves
🍃|叶子|leaf
🌿|草本|herb
🪵|木头|wood
🌍|地球|earth
🌎|美洲|americas
🌏|亚洲|asia
🌋|火山|volcano
🏔️|雪山|snow mountain
⛰️|山|mountain
🏕️|露营|camping
🌅|日出|sunrise
🌄|山日出|mountain sunrise
🌠|流星|shooting star
🌌|银河|galaxy
"""
    ) + pack(
        TRAVEL, """
🚗|小汽车|car
🚕|出租车|taxi
🚌|公交车|bus
🚑|救护车|ambulance
🚒|消防车|fire truck
🛵|踏板车|scooter
🚁|直升机|helicopter
⛵|帆船|sailboat
🚂|蒸汽火车|steam train
🚇|地铁|metro
🛸|飞碟|ufo
🏠|小屋|house
🏰|城堡|castle
🗼|铁塔|tower
🏯|日式城堡|japanese castle
⛩️|鸟居|shrine
🏖️|海滩|beach
🎡|摩天轮|ferris wheel
🗺️|地图|map
🧳|行李|luggage
🎫|票|ticket
🛫|起飞|takeoff
🛬|降落|landing
🚢|轮船|ship
⛴️|渡轮|ferry
🚤|快艇|speedboat
🛶|独木舟|canoe
🚠|缆车|cable car
🚡|索道|ropeway
🚟|悬挂铁路|suspension railway
🚃|车厢|railway car
🚄|高铁|high speed train
🚅|动车|bullet train
🚈|轻轨|light rail
🚝|单轨|monorail
🚞|登山铁路|mountain railway
🏎️|赛车|race car
🏍️|摩托车|motorcycle
🛺|三轮车|auto rickshaw
🚏|公交站|bus stop
🗽|自由女神|statue of liberty
🗿|摩艾|moai
"""
    ) + pack(
        WEATHER, """
☀️|太阳|sun sunny
🌤️|晴间云|sun cloud
⛅|多云|cloud sun
🌥️|阴天|overcast
☁️|云|cloud
🌦️|阵雨|shower
🌧️|下雨|rain
⛈️|雷雨|thunderstorm
🌩️|闪电|lightning
🌨️|下雪|snow
❄️|雪花|snowflake
☃️|雪人|snowman
⛄|雪人|snowman
🌬️|风|wind
💨|疾风|dash wind
🌪️|龙卷风|tornado
🌫️|雾|fog
🌈|彩虹|rainbow
☔|雨伞|umbrella rain
⚡|闪电|lightning bolt
🔥|火|fire
🌊|海浪|wave
🌙|月亮|moon
⭐|星星|star
🌟|闪星|glowing star
✨|闪光|sparkles
🌞|太阳脸|sun face
🌝|满月脸|full moon face
🌚|新月脸|new moon face
🌛|上弦月|first quarter moon
🌜|下弦月|last quarter moon
🌡️|温度计|thermometer
"""
    ) + pack(
        FESTIVAL, """
🎃|南瓜灯|pumpkin halloween
🎄|圣诞树|christmas tree
🎆|烟花|fireworks
🎇|仙女棒|sparkler
🧨|鞭炮|firecracker
🎈|气球|balloon
🎁|礼物|gift
🎂|生日蛋糕|birthday cake
🎉|彩带|party
🎊|彩球|confetti
🪅|皮纳塔|pinata
🎏|鲤鱼旗|carp streamer
🎐|风铃|wind chime
🏮|灯笼|lantern
🧧|红包|red envelope
🎀|蝴蝶结|ribbon
🕯️|蜡烛|candle
🪔|油灯|oil lamp
🥳|派对脸|party face
🎅|圣诞老人|santa
🤶|圣诞奶奶|mrs claus
🧑‍🎄|圣诞人|mx claus
🎭|面具|mask
🎪|马戏团|circus
🎠|旋转木马|carousel
🎋|七夕竹|tanabata tree
🎍|门松|pine decoration
🎑|月见|moon viewing
🧿|护身符|amulet
🪬|法蒂玛之手|hamsa
"""
    ) + pack(
        MUSIC, """
🎵|音符|music note
🎶|多个音符|music notes
🎼|乐谱|score
🎤|麦克风|microphone
🎧|耳机|headphones
🎷|萨克斯|saxophone
🎸|吉他|guitar
🎹|钢琴|piano
🎺|小号|trumpet
🎻|小提琴|violin
🥁|鼓|drum
🪘|长鼓|conga
🎙️|录音话筒|studio microphone
📻|收音机|radio
💿|光盘|cd
🎬|场记板|clapper
🎚️|调音台|level slider
🎛️|控制台|control knobs
🔔|铃铛|bell
🔕|静音|mute
📢|喇叭|megaphone
📣|扩音器|cheering
🎳|保龄球|bowling
🎮|游戏手柄|gamepad
"""
    ) + pack(
        SPORTS, """
⚽|足球|soccer
🏀|篮球|basketball
🏈|橄榄球|football
⚾|棒球|baseball
🥎|垒球|softball
🎾|网球|tennis
🏐|排球|volleyball
🏉|英式橄榄球|rugby
🥏|飞盘|frisbee
🎱|台球|billiards
🪀|悠悠球|yo yo
🏓|乒乓球|ping pong
🏸|羽毛球|badminton
🏒|冰球|ice hockey
🏑|曲棍球|field hockey
🥍|长曲棍球|lacrosse
🏏|板球|cricket
🪃|回旋镖|boomerang
🥊|拳击手套|boxing glove
🥋|道服|martial arts
⛳|高尔夫|golf
⛸️|冰鞋|ice skate
🥌|冰壶|curling
🛷|雪橇|sled
🎿|滑雪|ski
⛷️|滑雪者|skier
🏂|单板滑雪|snowboarder
🏋️|举重|weight lifter
🤸|侧手翻|cartwheel
🤺|击剑|fencer
🏇|赛马|horse racing
🧘|冥想|meditation
🏄|冲浪|surfer
🏊|游泳|swimmer
🤽|水球|water polo
🚴|骑车|cyclist
🚵|山地车|mountain biker
🤾|手球|handball
🤼|摔跤|wrestlers
"""
    ) + pack(
        FOOD, """
🧊|冰块|ice cube
"""
    ) + pack(
        OBJECT, """
🪠|皮搋子|plunger
🪤|捕鼠夹|mousetrap
🪦|墓碑|headstone
🪧|牌子|placard
🫀|心脏|anatomical heart
🫁|肺|lungs
🦺|反光背心|safety vest
🪩|迪斯科球|disco ball
"""
    ) + pack(
        GESTURE, """
🫂|拥抱|hug
"""
    ) + pack(
        NATURE, """
🪐|行星|planet
"""
    ) + pack(
        ANIMAL, """
🦮|导盲犬|guide dog
"""
    ) + pack(
        TRAVEL, """
🛻|皮卡|pickup truck
🛴|滑板车|kick scooter
"""
    ) + pack(
        FACE, """
😶‍🌫️|雾脸|fog face
🫠|融化|melting face
🫥|虚线脸|dotted line face
🫨|晃动脸|shaking face
🥹|忍泪|holding back tears
😮‍💨|呼气|exhale
😵‍💫|晕眩|dizzy
😬|龇牙|grimace
🫣|偷看|peeking
🫡|敬礼|salute
🫤|斜嘴|diagonal mouth
🥲|含泪笑|smile tear
😌|安心|relieved
😔|失落|pensive
🤗|抱抱|hugging
🤭|捂嘴笑|hand over mouth
🫢|惊讶捂嘴|gasp
🫣|偷看|peek
"""
    ) + pack(
        GESTURE, """
🫱|向右的手|rightwards hand
🫲|向左的手|leftwards hand
🫳|掌心向下|palm down
🫴|掌心向上|palm up
🫷|向左推|push left
🫸|向右推|push right
🤌|捏手指|pinched fingers
🤏|一点点|pinch
🫰|比心|finger heart
🫵|指着你|point you
🙌|举手庆祝|raised hands
🤲|双手托|palms up
🤜|右拳|right fist
🤛|左拳|left fist
🫸|推|push
"""
    ) + pack(
        ANIMAL, """
🫎|驼鹿|moose
🫏|驴|donkey
🪼|水母|jellyfish
🪸|珊瑚|coral
🪱|蠕虫|worm
🦬|野牛|bison
🦣|猛犸|mammoth
🦫|河狸|beaver
🦤|渡渡鸟|dodo
🪶|羽毛|feather
🦭|海豹|seal
🦩|火烈鸟|flamingo
🦚|孔雀|peacock
🦜|鹦鹉|parrot
🦢|天鹅|swan
🦤|渡渡鸟|dodo
🪰|苍蝇|fly
🪱|虫|worm
🦂|蝎子|scorpion
🦟|蚊子|mosquito
🦠|微生物|microbe
🐙|章鱼|octopus
🦑|鱿鱼|squid
🦞|龙虾|lobster
🦀|螃蟹|crab
🐡|河豚|blowfish
"""
    ) + pack(
        FOOD, """
🫐|蓝莓|blueberries
🫒|橄榄|olive
🫑|彩椒|bell pepper
🫓|饼|flatbread
🫔|玉米粽|tamale
🫕|火锅|fondue
🫖|茶壶|teapot
🧋|奶茶|bubble tea
🧃|果汁|juice box
🧉|马黛茶|mate
🧊|冰块|ice
🥮|月饼|moon cake
🥠|幸运饼干|fortune cookie
🥡|外卖盒|takeout box
🍢|关东煮|oden
🍡|团子|dango
🍧|刨冰|shaved ice
🍨|冰淇淋|ice cream
🍦|甜筒|soft ice cream
🥧|派|pie
🧁|纸杯蛋糕|cupcake
🍰|蛋糕|shortcake
🍫|巧克力|chocolate
🍬|糖|candy
🍭|棒棒糖|lollipop
"""
    ) + pack(
        ACTIVITY, """
🪩|迪斯科球|disco ball
🪅|皮纳塔|pinata
🪆|套娃|nesting dolls
🪐|行星|planet
🛸|飞碟|ufo
🎠|旋转木马|carousel
🎡|摩天轮|ferris wheel
🎢|过山车|roller coaster
🎪|马戏团|circus
🎭|戏剧|theater
🎨|调色板|palette
🧵|线|thread
🧶|毛线|yarn
🪡|针|sewing needle
🪢|绳结|knot
🎯|靶心|bullseye
🎳|保龄球|bowling
🎮|游戏|video game
🕹️|摇杆|joystick
🎰|老虎机|slot machine
"""
    ) + pack(
        OBJECT, """
🪞|镜子|mirror
🪟|窗户|window
🪜|梯子|工具 爬高 ladder
🪝|挂钩|工具 悬挂 hook
🪚|锯子|工具 木工 saw
🪛|螺丝刀|工具 修理 screwdriver
🪓|斧头|工具 砍伐 axe
🪙|金币|coin
🛞|车轮|wheel
🪮|发梳|hair pick
🪥|牙刷|toothbrush
🧥|外套|coat
👖|裤子|jeans
👗|连衣裙|dress
🪣|水桶|工具 清洁 bucket
🪧|牌子|placard
🪪|证件|id card
🪫|低电量|low battery
🩻|X 光|x-ray
🩼|拐杖|crutch
🩺|听诊器|stethoscope
💊|药丸|pill
🩹|创可贴|bandage
"""
    ) + pack(
        NATURE, """
🪷|荷花|lotus
🪻|风信子|hyacinth
🪴|盆栽|potted plant
🌵|仙人掌|cactus
🌾|稻穗|rice
🌿|香草|herb
🍀|四叶草|clover
🍁|枫叶|maple
🍂|落叶|fallen leaf
🍃|风吹叶|leaf in wind
🌱|幼苗|seedling
🌳|大树|tree
🌲|松树|evergreen
🌴|棕榈树|palm
🌵|仙人掌|cactus
🪨|石头|rock
🪵|木头|wood
🌋|火山|volcano
🏔️|雪山|snow mountain
🏕️|露营|camping
"""
    ) + pack(
        TRAVEL, """
🛻|皮卡|pickup truck
🛺|三轮车|auto rickshaw
🚝|单轨|monorail
🚠|缆车|cable car
🚡|索道|aerial tram
🛤️|铁轨|railway track
🛣️|公路|motorway
🗺️|地图|map
🧭|指南针|compass
🧳|行李|luggage
🎒|背包|backpack
🛖|小屋|hut
🏰|城堡|castle
🏯|日式城堡|Japanese castle
🏛️|古典建筑|classical building
🕌|清真寺|mosque
⛪|教堂|church
🛕|印度庙|hindu temple
🗿|摩艾|moai
🗼|铁塔|Tokyo tower
"""
    ) + pack(
        SYMBOL, """
🫧|泡泡|bubbles
🩷|粉心|pink heart
🩵|浅蓝心|light blue heart
🩶|灰心|grey heart
🩴|人字拖|thong sandal
🪾|无叶树|leafless tree
🪃|回旋镖|boomerang
🪁|风筝|kite
🪀|悠悠球|yo-yo
🪄|魔法棒|magic wand
🧿|护身符|nazar
🪬|法蒂玛之手|hamsa
⚜️|鸢尾花|fleur-de-lis
♾️|无限|infinity
✳️|八角星|eight-spoked asterisk
❇️|闪烁|sparkle
〽️|alternation|part alternation
🔱|三叉戟|trident
📿|念珠|prayer beads
🧿|蓝眼|evil eye
"""
    ) + pack(
        FACE, """
🥹|忍住眼泪|holding back tears
🫠|融化|melting face
🫡|敬礼|saluting face
🫢|捂嘴惊讶|face with open eyes and hand over mouth
🫣|偷看|face peeking
🫤|斜嘴|face with diagonal mouth
🫥|虚线脸|dotted line face
🫨|摇晃脸|shaking face
🫪|歪脸|distorted face
🫯|打斗云|fight cloud
🫰|比心|finger heart
🫱|右手|rightward hand
🫲|左手|leftward hand
🫳|掌心向下|palm down hand
🫴|掌心向上|palm up hand
🫵|指向你|pointing at viewer
🫶|双手比心|heart hands
🫷|向左推|leftwards pushing hand
🫸|向右推|rightwards pushing hand
"""
    ) + pack(
        ANIMAL, """
🪿|鹅|goose
🪭|扇子|folding fan
🪮|梳子|hair pick
🪇|沙锤|maracas
🪈|长笛|flute
🪉|竖琴|harp
🪊|长号|trombone
🪏|铲子|shovel
🐦‍🔥|凤凰|phoenix
🐦‍⬛|黑鸟|black bird
🦤|渡渡鸟|dodo
🪶|羽毛|feather
"""
    ) + pack(
        FOOD, """
🫚|姜|ginger
🫛|豌豆|pea pod
🫜|根菜|root vegetable
🫝|豆子|beans
🫘|红豆|kidney beans
🫗|倒水|pouring liquid
🫙|罐子|jar
🫓|馕|flatbread
🫔|玉米粽|tamale
🫕|奶酪锅|fondue
🫖|茶壶|teapot
🧋|奶茶|bubble tea
"""
    ) + pack(
        WEATHER, """
🌤️|晴间多云|sun behind small cloud
🌥️|多云|sun behind large cloud
🌦️|阵雨|sun behind rain cloud
🌨️|阵雪|cloud with snow
🌩️|闪电|cloud with lightning
🌪️|龙卷风|tornado
🌫️|雾|fog
🌬️|风|wind face
🫧|泡泡|bubbles
☄️|彗星|comet
🌌|银河|milky way
🌠|流星|shooting star
"""
    ) + pack(
        OBJECT, """
🪑|椅子|chair
🪒|剃刀|razor
🪓|斧头|axe
🪔|油灯|diya lamp
🪧|牌子|placard
🪪|证件|identification card
🪫|低电量|low battery
🪬|护身符|hamsa
🪭|折扇|folding fan
🪮|梳子|hair pick
🪯|坎达|khanda
🛜|无线|wireless
"""
    ) + pack(
        FACE, """
🥹|感动|touched
🫠|融化|melting
🫥|隐身|dotted
🫡|敬礼|salute
🫢|惊讶捂嘴|gasp
🫣|偷看|peek
🫤|斜嘴|meh
🥸|伪装|disguise
🤭|偷笑|giggle
🤫|嘘|quiet
🤥|说谎|liar
🤨|挑眉|skeptic
🧐|单片眼镜|monocle
🤓|书呆子|nerd
😶‍🌫️|茫然|fog
😮‍💨|叹气|sigh
😵‍💫|晕头转向|dizzy
🥴|醉|woozy
🤪|疯狂|zany
😜|眨眼吐舌|wink tongue
😝|眯眼吐舌|squint tongue
🤤|流口水|drool
😪|困|sleepy
🥱|打哈欠|yawn
🤧|打喷嚏|sneeze
🥵|热|hot
🥶|冷|cold
😱|惊恐|scream
😨|害怕|fear
😰|冷汗|anxious
😥|失望|disappointed
😓|汗|sweat
🤩|星星眼|starstruck
🥳|派对脸|party
🫨|震动|shaking
"""
    ) + pack(
        GESTURE, """
🫰|比心|finger heart
🫱|右手|right hand
🫲|左手|left hand
🫳|手掌向下|palm down
🫴|手掌向上|palm up
🫵|指你|point you
🫶|双手比心|heart hands
🤌|捏|pinched
🤏|一点点|small
🫸|推|push
🫷|挡|stop
🫂|拥抱|hug
🙌|举手|raise hands
👐|张开手|open hands
🤲|掌心向上|palms up
"""
    ) + pack(
        SYMBOL, """
🫧|泡泡|bubbles
🩷|粉心|pink heart
🩵|浅蓝心|light blue heart
🩶|灰心|grey heart
🩶|灰心|grey heart
❤️‍🔥|燃烧的心|heart on fire
❤️‍🩹|修复的心|mending heart
💖|闪亮爱心|sparkling heart
💗|成长爱心|growing heart
💓|心跳|beating heart
💞|旋转爱心|revolving hearts
💕|两颗心|two hearts
💔|心碎|broken heart
❣️|心叹号|heart exclamation
💟|心形装饰|heart decoration
♥️|红桃|heart suit
♦️|方块|diamond suit
♠️|黑桃|spade suit
♣️|梅花|club suit
"""
    ) + pack(
        ANIMAL, """
🪼|水母|jellyfish
🪻|风信子|hyacinth
🪾|枯树|leafless tree
🫎|驼鹿|moose
🫏|驴|donkey
🪿|鹅|goose
🪤|老鼠夹|mousetrap
🪳|蟑螂|cockroach
🪰|苍蝇|fly
🪱|蚯蚓|worm
🦠|微生物|microbe
🐦‍⬛|黑鸟|black bird
🦭|海豹|seal
🦫|河狸|beaver
🦤|渡渡鸟|dodo
🪶|羽毛|feather
"""
    ) + pack(
        FOOD, """
🫐|蓝莓|blueberries
🫒|橄榄|olive
🫑|甜椒|bell pepper
🫓|饼|flatbread
🫔|塔马利|tamale
🫕|奶酪锅|fondue
🫖|茶壶|teapot
🧋|奶茶|bubble tea
🧃|果汁盒|juice box
🧉|马黛茶|mate
🧊|冰块|ice
🫘|豆子|beans
🫛|豌豆荚|pea pod
🫚|姜|ginger
🥮|月饼|mooncake
🍡|团子|dango
🍧|刨冰|shaved ice
🥠|幸运饼干|fortune cookie
🥡|外卖盒|takeout box
"""
    ) + pack(
        ACTIVITY, """
🪅|皮纳塔|piñata
🪩|镜面球|mirror ball
🪆|套娃|nesting dolls
🎊|彩球|confetti ball
🎐|风铃|wind chime
🎏|鲤鱼旗|carp streamer
🎑|月见|moon viewing
🎎|人偶|dolls
🎋|七夕竹|tanabata tree
🎍|门松|pine decoration
"""
    ) + pack(
        OBJECT, """
🪞|镜子|mirror
🪟|窗户|window
🪣|桶|bucket
🪥|牙刷|toothbrush
🪦|墓碑|headstone
🪨|石头|rock
🪪|证件|id card
🪫|低电量|low battery
🪬|护身符|hamsa
🪭|折扇|folding fan
🪮|梳子|hair pick
🛜|无线|wireless
"""
    ) + pack(
        NATURE, """
🪴|盆栽|potted plant
🪵|木头|wood
🪸|珊瑚|coral
🪹|空巢|empty nest
🪺|鸟巢|nest with eggs
🍀|四叶草|four leaf clover
🍃|叶子|leaf
🌿|香草|herb
🌱|幼苗|seedling
🌾|稻穗|rice
🌺|木槿|hibiscus
🌻|向日葵|sunflower
🌼|花|blossom
🌷|郁金香|tulip
"""
    ) + pack(
        TRAVEL, """
🛝|滑梯|playground slide
🛞|车轮|wheel
🛟|救生圈|ring buoy
🛠️|工具|tools
🛢️|油桶|oil drum
🛣️|高速路|motorway
🛤️|铁路|railway
🛥️|摩托艇|motor boat
🛳️|客轮|passenger ship
🚤|快艇|speedboat
🛶|独木舟|canoe
🚁|直升机|helicopter
🛸|飞碟|flying saucer
🚡|缆车|aerial tramway
🚠|索道|mountain cableway
"""
    ) + pack(
        WEATHER, """
🌤️|晴间多云|mostly sunny
🌥️|多云|cloudy
🌦️|阵雨|sun shower
🌧️|下雨|rain
🌨️|下雪|snow
🌩️|雷暴|thunder
🌪️|龙卷风|tornado
🌫️|雾|fog
🌬️|风|wind
⛅|晴转云|partly cloudy
🌚|新月脸|new moon face
🌝|满月脸|full moon face
🌞|太阳脸|sun face
"""
    ) + pack(
        FESTIVAL, """
🎆|烟花|fireworks
🎇|火花|sparkler
🧨|鞭炮|firecracker
🎃|南瓜灯|jack o lantern
🎄|圣诞树|christmas tree
🧧|红包|red envelope
🎊|彩球|confetti
🎉|庆祝|party popper
🪅|皮纳塔|piñata
🪩|镜面球|disco ball
"""
    ) + pack(
        MUSIC, """
🎙️|麦克风|studio mic
🎚️|推子|level slider
🎛️|旋钮|control knobs
🎼|乐谱|score
🎷|萨克斯|saxophone
🎺|小号|trumpet
🪕|班卓琴|banjo
🥁|鼓|drum
📯|号角|postal horn
🔔|铃|bell
"""
    ) + pack(
        SPORTS, """
🏅|奖牌|medal
🏏|板球|cricket
🏐|排球|volleyball
🏑|曲棍球|field hockey
🏒|冰球|ice hockey
🏓|乒乓球|ping pong
🏸|羽毛球|badminton
🥊|拳击|boxing
🥋|道服|martial arts
🥅|球门|goal net
⛳|高尔夫|golf
⛸️|滑冰|ice skate
🛷|雪橇|sled
🥌|冰壶|curling
🎿|滑雪|ski
"""
    ) + pack(
        FACE, """
🥰|爱心眼|smiling face with hearts
😍|花痴|heart eyes
🤩|星星眼|star eyes
😘|飞吻|kiss
😗|亲亲|kissing
😙|微笑亲吻|kissing smiling eyes
😚|闭眼亲吻|kissing closed eyes
🫦|咬唇|biting lip
🫧|泡泡|bubbles
🫨|震惊|shaking face
🥹|感动|touched
🫠|融化|melting
🫡|敬礼|salute
🫢|惊讶|gasp
🫣|偷看|peek
"""
    ) + pack(
        GESTURE, """
🫶|比心|heart hands
🫰|手指比心|finger heart
🤟|爱你|love you gesture
🤘|摇滚|rock on
🤙|打电话|call me
🫳|放下|palm down
🫴|托起|palm up
🤌|捏|pinched fingers
🤏|一点点|pinch
🫵|指你|point at viewer
"""
    ) + pack(
        ANIMAL, """
🦔|刺猬|hedgehog
🦦|水獭|otter
🦥|树懒|sloth
🦫|河狸|beaver
🦣|猛犸|mammoth
🦬|野牛|bison
🦌|鹿|deer
🦙|羊驼|llama
🦒|长颈鹿|giraffe
🦓|斑马|zebra
🦘|袋鼠|kangaroo
🦡|獾|badger
🦤|渡渡鸟|dodo
🦩|火烈鸟|flamingo
🦚|孔雀|peacock
🦜|鹦鹉|parrot
🦢|天鹅|swan
🦭|海豹|seal
🪼|水母|jellyfish
🪸|珊瑚|coral
"""
    ) + pack(
        FOOD, """
🥯|贝果|bagel
🥨|椒盐卷饼|pretzel
🥐|可颂|croissant
🥖|法棍|baguette
🥪|三明治|sandwich
🥙|口袋饼|stuffed flatbread
🌯|卷饼|burrito
🫔|玉米粽|tamale
🥘|海鲜饭|paella
🫕|奶酪锅|fondue
🍲|火锅|pot of food
🍛|咖喱饭|curry rice
🍜|拉面|ramen
🍝|意面|spaghetti
🍠|烤红薯|roasted sweet potato
🥟|饺子|dumpling
🍤|炸虾|fried shrimp
🍣|寿司|sushi
🍱|便当|bento
🍙|饭团|rice ball
"""
    ) + pack(
        ACTIVITY, """
🎪|马戏团|circus
🎭|戏剧|theater
🎨|画画|art
🖌️|画笔|paintbrush
🖍️|蜡笔|crayon
🧵|缝纫|thread
🧶|毛线|yarn
🎲|骰子|dice
♟️|棋子|chess pawn
🎯|靶心|bullseye
"""
    ) + pack(
        OBJECT, """
🪞|镜子|mirror
🪟|窗|window
🪑|椅子|chair
🪒|剃刀|razor
🪜|梯子|ladder
🪝|挂钩|hook
🪚|锯|saw
🪛|螺丝刀|screwdriver
🪓|斧头|axe
🛜|无线|wireless
🪫|低电量|low battery
🔋|电池|battery
💡|灯泡|light bulb
🔑|钥匙|key
🔒|锁|lock
"""
    ) + pack(
        NATURE, """
🪷|荷花|lotus
🪻|风信子|hyacinth
🪴|盆栽|potted plant
🪨|石头|rock
🪵|木头|wood
🌋|火山|volcano
🏔️|雪山|snow mountain
🏕️|露营|camping
🌅|日出|sunrise
🌄|山间日出|sunrise over mountains
🌠|流星|shooting star
🌌|银河|galaxy
🪐|行星|planet
☄️|彗星|comet
🌊|海浪|wave
"""
    ) + pack(
        TRAVEL, """
🚏|公交站|bus stop
🚇|地铁|metro
🚈|轻轨|light rail
🚝|单轨|monorail
🚞|登山铁路|mountain railway
🚟|悬挂铁路|suspension railway
🚠|缆车|cable car
🚡|索道|aerial tramway
🛖|小屋|hut
🏕️|帐篷|tent
🏖️|海滩|beach
🏝️|海岛|island
🏜️|沙漠|desert
🏞️|国家公园|national park
🛤️|铁轨|railway track
"""
    ) + pack(
        WEATHER, """
🌡️|温度|thermometer
🌬️|风|wind
🌪️|龙卷风|tornado
🌫️|雾|fog
🌩️|雷|lightning cloud
⛈️|雷雨|thunderstorm
🌦️|太阳雨|sun shower
🌥️|阴天|overcast
🌤️|晴间云|mostly sunny
🫧|泡泡|bubbles
"""
    ) + pack(
        FESTIVAL, """
🎍|门松|pine decoration
🎋|七夕竹|tanabata tree
🎑|月见|moon viewing
🎐|风铃|wind chime
🎏|鲤鱼旗|carp streamer
🎎|雏人形|japanese dolls
🏮|红灯笼|red lantern
🧧|红包|red envelope
🪔|油灯|diya lamp
🎆|烟花|fireworks
"""
    ) + pack(
        MUSIC, """
🎼|乐谱|sheet music
🎙️|录音|studio microphone
🎚️|调音|level slider
🎛️|控制台|control knobs
📻|收音机|radio
💿|光盘|cd
📀|DVD|dvd
🎬|场记板|clapper
🎤|话筒|microphone
🎧|耳机|headphones
"""
    ) + pack(
        SPORTS, """
🏅|奖牌|medal
🏆|奖杯|trophy
🥇|金牌|gold medal
🥈|银牌|silver medal
🥉|铜牌|bronze medal
🏏|板球|cricket
🏐|排球|volleyball
🏑|曲棍球|field hockey
🏒|冰球|ice hockey
🏓|乒乓球|ping pong
"""
    ) + pack(
        SYMBOL, """
🫧|泡泡|bubbles
🩷|粉心|pink heart
🩵|浅蓝心|light blue heart
🩶|灰心|grey heart
🪿|鹅|goose
🪮|梳子|hair pick
🪭|折扇|folding fan
🪯|坎达|khanda
🛜|无线|wireless
♾️|无限|infinity
"""

    ) + pack(
        FACE, """
🥹|感动 忍泪|touched
🫠|融化 无奈|melting
🫥|虚线脸 隐身|dotted
🫨|摇晃 震惊|shaking
🥸|伪装 眼镜|disguise
🤠|牛仔 帽子|cowboy
😶‍🌫️|云里雾里|cloud
🫡|敬礼 收到|salute
🫢|惊讶 捂嘴|gasp
🫣|偷看 害羞|peek
🫤|斜嘴 疑惑|doubt
🫥|透明 消失|invisible
🫧|吹泡泡|bubbles
🥲|笑着流泪|smile tears
🫦|咬唇 紧张|bite lip
"""
    ) + pack(
        GESTURE, """
🫱|右手 握手|right hand
🫲|左手 握手|left hand
🫳|手掌 放下|palm down
🫴|手掌 托起|palm up
🫵|指你|point you
🫶|比心|heart hands
🫷|向左推|push left
🫸|向右推|push right
🤌|捏 手势|pinched
🤏|一点点|pinch
🫰|比心 手指|finger heart
🖖|瓦肯礼|vulcan
🤟|爱你|love you
🤘|摇滚|rock
🤙|打电话|call me
👊|拳头|fist
✊|举起拳头|raised fist
🫷|推|push
"""
    ) + pack(
        SYMBOL, """
🩷|粉心|pink heart
🩵|浅蓝心|light blue heart
🩶|灰心|grey heart
🪮|梳子|hair pick
🪭|折扇|folding fan
🪯|坎达|khanda
🛜|无线|wireless
♾️|无限|infinity
☢️|辐射|radioactive
☣️|生物危害|biohazard
⚕️|医疗|medical
⚖️|天平|balance
⚗️|蒸馏|alembic
⚛️|原子|atom
☯️|阴阳|yin yang
☸️|法轮|dharma
✡️|六芒星|star of david
☪️|星月|crescent
🕉️|唵|om
☦️|东正十字|orthodox cross
⛎|蛇夫座|ophiuchus
🆔|身份|id
🆚|对决|vs
🈚|免费|free
🈶|收费|charge
🈯|指定位|reserved
🉐|得|bargain
🉑|可|acceptable
㊗️|祝贺|congratulations
㊙️|秘密|secret
"""
    ) + pack(
        ANIMAL, """
🪿|鹅|goose
🪼|水母|jellyfish
🦭|海豹|seal
🦫|海狸|beaver
🦤|渡渡鸟|dodo
🦬|野牛|bison
🦣|猛犸|mammoth
🦔|刺猬|hedgehog
🦡|獾|badger
🦨|臭鼬|skunk
🦥|树懒|sloth
🦦|水獭|otter
🦩|火烈鸟|flamingo
🪶|羽毛|feather
🪺|鸟巢|nest
🪹|空巢|empty nest
🐿️|松鼠|chipmunk
🦎|蜥蜴|lizard
🦖|霸王龙|trex
🦕|长颈龙|sauropod
🦈|鲨鱼|shark
🐊|鳄鱼|crocodile
🦐|虾|shrimp
🦞|龙虾|lobster
🦀|螃蟹|crab
🐙|章鱼|octopus
🦑|鱿鱼|squid
🪸|珊瑚|coral
"""
    ) + pack(
        FOOD, """
🫐|蓝莓|blueberry
🫒|橄榄|olive
🫑|甜椒|bell pepper
🫓|薄饼|flatbread
🫔|塔马利|tamale
🫕|奶酪锅|fondue
🫖|茶壶|teapot
🧋|奶茶|bubble tea
🧃|果汁|juice box
🧉|马黛茶|mate
🧊|冰块|ice
🥮|月饼|mooncake
🥠|幸运饼|fortune cookie
🥡|外卖盒|takeout
🥟|饺子|dumpling
🥧|派|pie
🧁|纸杯蛋糕|cupcake
🍱|便当|bento
🍘|米饼|rice cracker
🍙|饭团|rice ball
🍚|米饭|rice
🍛|咖喱|curry
🍜|拉面|ramen
🍝|意面|spaghetti
🍠|烤红薯|sweet potato
🍢|关东煮|oden
🍡|团子|dango
🍧|刨冰|shaved ice
🍨|冰淇淋|ice cream
🍩|甜甜圈|doughnut
🍪|饼干|cookie
🍫|巧克力|chocolate
🍬|糖果|candy
🍭|棒棒糖|lollipop
🍮|布丁|pudding
🍯|蜂蜜|honey
"""
    ) + pack(
        ACTIVITY, """
🎭|戏剧|theater
🎨|调色板|palette
🎬|场记板|clapper
🎤|话筒|microphone
🎧|耳机|headphones
🎼|乐谱|sheet music
🎹|钢琴|piano
🥁|鼓|drum
🪘|长鼓|long drum
🎷|萨克斯|saxophone
🎺|小号|trumpet
🪗|手风琴|accordion
🎻|小提琴|violin
🪕|班卓琴|banjo
🎸|吉他|guitar
🎲|骰子|dice
🧩|拼图|puzzle
🪄|魔法棒|magic wand
🪅|皮纳塔|pinata
🎯|靶心|target
🎳|保龄球|bowling
🎮|游戏手柄|gamepad
🕹️|街机摇杆|joystick
🎰|老虎机|slot machine
🧸|泰迪熊|teddy
🪩|迪斯科球|disco ball
"""
    ) + pack(
        OBJECT, """
📱|手机|phone
💻|笔记本电脑|laptop
⌨️|键盘|keyboard
🖥️|台式电脑|desktop
🖨️|打印机|printer
🖱️|鼠标|mouse
🖲️|轨迹球|trackball
💽|磁盘|minidisc
💾|软盘|floppy
💿|光盘|cd
📀|dvd|dvd
📼|录像带|vhs
📷|相机|camera
📸|拍照|camera flash
📹|摄像机|video camera
🎥|电影机|movie camera
📽️|放映机|film projector
📞|电话|telephone
☎️|座机|landline
📟|传呼机|pager
📠|传真|fax
📺|电视|tv
📻|收音机|radio
🎙️|录音话筒|studio mic
🎚️|调音台|level slider
🎛️|控制台|control knobs
🧭|指南针|compass
⏱️|秒表|stopwatch
⏲️|定时器|timer
🕰️|座钟|mantel clock
🔋|电池|battery
🪫|低电量|low battery
🔌|插头|plug
💡|灯泡|bulb
🔦|手电筒|flashlight
🕯️|蜡烛|candle
🪔|油灯|diya
🧯|灭火器|extinguisher
🛢️|油桶|oil drum
🧲|磁铁|magnet
🪜|梯子|ladder
🧰|工具箱|toolbox
🪛|螺丝刀|screwdriver
🔧|扳手|wrench
🔨|锤子|hammer
⚒️|锤镐|hammer pick
🛠️|工具|tools
⛏️|镐|pick
🪝|钩子|hook
🧪|试管|test tube
🧫|培养皿|petri dish
🧬|dna|dna
🔬|显微镜|microscope
🔭|望远镜|telescope
📡|卫星天线|satellite
💉|注射器|syringe
🩸|血滴|blood
💊|药丸|pill
🩹|创可贴|bandage
🩺|听诊器|stethoscope
🪬|护身符|amulet
🚪|门|door
🪟|窗户|window
🛏️|床|bed
🛋️|沙发|couch
🪑|椅子|chair
🚽|马桶|toilet
🪠|搋子|plunger
🧹|扫帚|broom
🧺|篮子|basket
🧻|卷纸|paper roll
🪣|水桶|bucket
🧴|乳液|lotion
🧷|别针|safety pin
🧵|线|thread
🪡|缝衣针|sewing needle
🧶|毛线|yarn
🪢|绳结|knot
"""
    ) + pack(
        NATURE, """
🌵|仙人掌|cactus
🌲|松树|evergreen
🌳|树|tree
🌴|棕榈树|palm
🌱|幼苗|seedling
🌿|香草|herb
☘️|三叶草|shamrock
🍀|四叶草|clover
🍁|枫叶|maple
🍂|落叶|fallen leaf
🍃|叶子|leaf
🌾|稻穗|rice
🌺|木槿|hibiscus
🌻|向日葵|sunflower
🌼|雏菊|daisy
🌷|郁金香|tulip
🌹|玫瑰|rose
💐|花束|bouquet
🌸|樱花|cherry blossom
🍄|蘑菇|mushroom
🪨|石头|rock
🪵|木头|wood
🌋|火山|volcano
🏔️|雪山|snow mountain
🏕️|露营|camping
🌅|日出|sunrise
🌄|山间日出|sunrise mountain
🌠|流星|shooting star
🌌|银河|galaxy
🪐|行星|planet
☄️|彗星|comet
🌊|海浪|wave
"""
    ) + pack(
        TRAVEL, """
🚏|公交站|bus stop
🚇|地铁|metro
🚈|轻轨|light rail
🚝|单轨|monorail
🚞|登山铁路|mountain railway
🚟|悬挂铁路|suspension railway
🚠|缆车|cable car
🚡|索道|aerial tram
🛖|小屋|hut
🏕️|帐篷|tent
🏖️|海滩|beach
🏝️|海岛|island
🏜️|沙漠|desert
🏞️|国家公园|national park
🛤️|铁轨|railway
🛣️|高速公路|highway
🚥|红绿灯|traffic light
🚦|信号灯|vertical light
🚧|施工|construction
🛑|停止|stop sign
⛽|加油站|fuel pump
🛞|轮胎|wheel
🚨|警灯|alert
🚔|警车|police car
🚓|巡逻车|police
🚑|救护车|ambulance
🚒|消防车|fire engine
🚚|货车|truck
🚛|重型卡车|lorry
🚜|拖拉机|tractor
🛴|滑板车|scooter
🛵|踏板车|motor scooter
🏍️|摩托车|motorcycle
🛺|三轮车|auto rickshaw
🚲|自行车|bicycle
🛸|飞碟|ufo
✈️|飞机|airplane
🛫|起飞|takeoff
🛬|降落|landing
🚁|直升机|helicopter
🚀|火箭|rocket
🛳️|游轮|cruise ship
⛴️|渡轮|ferry
🚢|轮船|ship
⚓|锚|anchor
🗺️|地图|map
🧳|行李|luggage
🎒|背包|backpack
"""
    ) + pack(
        WEATHER, """
🌡️|温度|thermometer
🌬️|风|wind
🌪️|龙卷风|tornado
🌫️|雾|fog
🌩️|雷|lightning
⛈️|雷雨|thunderstorm
🌦️|太阳雨|sun shower
🌥️|阴天|overcast
🌤️|晴间云|mostly sunny
🫧|泡泡|bubbles
☀️|太阳|sun
🌙|月亮|moon
⭐|星星|star
🌟|闪星|glowing star
✨|闪光|sparkles
⚡|闪电|lightning bolt
❄️|雪花|snowflake
⛄|雪人|snowman
☃️|雪人|snowman
🌈|彩虹|rainbow
☔|雨伞|umbrella rain
☂️|伞|umbrella
💧|水滴|droplet
🌊|海浪|wave
"""
    ) + pack(
        FESTIVAL, """
🎍|门松|pine decoration
🎋|七夕竹|tanabata
🎑|月见|moon viewing
🎐|风铃|wind chime
🎏|鲤鱼旗|carp streamer
🎎|雏人形|dolls
🏮|红灯笼|lantern
🧧|红包|red envelope
🪔|油灯|diya
🎆|烟花|fireworks
🎇|仙女棒|sparkler
🧨|鞭炮|firecracker
🎊|彩球|confetti ball
🎉|派对|party
🎈|气球|balloon
🎁|礼物|gift
🎀|蝴蝶结|ribbon
🪅|皮纳塔|pinata
🪩|迪斯科球|disco
🕯️|蜡烛|candle
🎂|蛋糕|birthday cake
🥳|派对脸|party face
"""
    ) + pack(
        MUSIC, """
🎼|乐谱|sheet music
🎙️|录音|microphone
🎚️|调音|slider
🎛️|控制台|knobs
📻|收音机|radio
💿|光盘|cd
📀|dvd|dvd
🎬|场记板|clapper
🎤|话筒|mic
🎧|耳机|headphones
🎵|音符|note
🎶|多个音符|notes
🎷|萨克斯|sax
🎸|吉他|guitar
🎹|钢琴|piano
🎺|小号|trumpet
🎻|小提琴|violin
🥁|鼓|drum
🪘|长鼓|long drum
🪗|手风琴|accordion
🪕|班卓琴|banjo
"""
    ) + pack(
        SPORTS, """
🏅|奖牌|medal
🏆|奖杯|trophy
🥇|金牌|gold
🥈|银牌|silver
🥉|铜牌|bronze
🏏|板球|cricket
🏐|排球|volleyball
🏑|曲棍球|field hockey
🏒|冰球|ice hockey
🏓|乒乓球|ping pong
🏸|羽毛球|badminton
🥊|拳击|boxing
🥋|武术|martial arts
🥏|飞盘|frisbee
🥅|球门|goal net
🛹|滑板|skateboard
🛼|轮滑|roller skate
🛷|雪橇|sled
⛸️|滑冰|ice skate
🏹|射箭|archery
🎣|钓鱼|fishing
🤿|潜水|diving
🏊|游泳|swimming
🚴|骑车|cycling
🏋️|举重|weightlifting
🤸|体操|cartwheel
⛹️|运球|basketball
🏌️|高尔夫|golf
🏄|冲浪|surfing
🏂|单板滑雪|snowboard
"""
    ) + pack(
        FACE, """
😀|咧嘴笑|grin
😃|开心笑|smile
😄|眯眼笑|laugh
😁|露齿笑|beaming
😆|大笑|laughing
😉|眨眼|wink
😊|微笑|blush
😋|好吃|yum
😛|吐舌|tongue
😜|眨眼吐舌|wink tongue
🤪|疯狂|zany
😝|眯眼吐舌|squint tongue
🤑|发财|money
🤗|拥抱|hug
🤭|捂嘴|hand over mouth
🫢|惊讶捂嘴|gasp
🫣|偷看|peek
🤫|嘘|shush
🤔|思考|think
🫡|敬礼|salute
🤐|闭嘴|zipper
🤨|挑眉|raised eyebrow
😐|无语|neutral
😑|面无表情|expressionless
😶|沉默|no mouth
🫥|隐身|dotted
😏|得意|smirk
😒|不爽|unamused
🙄|翻白眼|eye roll
😬|尴尬|grimace
🫨|震动|shaking
😮‍💨|呼气|exhale
🤥|说谎|lying
😌|放松|relieved
😔|失落|pensive
😪|困|sleepy
🤤|流口水|drool
😴|睡觉|sleep
😷|口罩|mask
🤒|发烧|thermometer
🤕|受伤|bandage
🤢|恶心|nauseated
🤮|呕吐|vomit
🤧|打喷嚏|sneeze
🥵|热|hot
🥶|冷|cold
🥴|醉|woozy
😵|晕|dizzy
🤠|牛仔|cowboy
🥳|派对|party
🥸|伪装|disguise
😎|酷|cool
🤓|书呆子|nerd
🧐|单片眼镜|monocle
😕|困惑|confused
🫤|斜嘴|diagonal mouth
😟|担心|worried
🙁|皱眉|frown
😮|惊讶|wow
😯|吃惊|hushed
😲|震惊|astonished
😳|脸红|flushed
🥺|恳求|pleading
😦|张嘴|frowning
😧|痛苦|anguished
😨|害怕|fearful
😰|冷汗|anxious
😥|失望|sad relieved
😢|哭|cry
😭|大哭|loud cry
😱|尖叫|scream
😖|难受|confounded
😣|忍耐|persevere
😞|失望|disappointed
😓|汗|sweat
😩|疲惫|weary
😫|累|tired
🥱|打哈欠|yawn
😤|生气|triumph
😡|愤怒|rage
😠|生气|angry
🤬|骂人|cursing
😈|恶魔|devil
👿|愤怒恶魔|angry devil
💀|骷髅|skull
☠️|危险|danger
💩|便便|poop
🤡|小丑|clown
👻|幽灵|ghost
👽|外星人|alien
🤖|机器人|robot
😺|猫笑|cat smile
😸|猫笑眼|cat grin
😹|猫笑哭|cat joy
😻|猫爱心|cat heart
😼|猫坏笑|cat smirk
😽|猫亲亲|cat kiss
🙀|猫惊|cat wow
😿|猫哭|cat cry
😾|猫生气|cat angry
🙈|捂眼|see no evil
🙉|捂耳|hear no evil
🙊|捂嘴|speak no evil
"""
    ) + pack(
        GESTURE, """
👋|挥手|wave
🤚|手背|raised back
🖐️|五指|hand
✋|举手|raised hand
🖖|瓦肯礼|vulcan
🫱|右手|right hand
🫲|左手|left hand
🫳|手心向下|palm down
🫴|手心向上|palm up
🫷|左推|left push
🫸|右推|right push
👌|ok|ok
🤌|捏|pinched
🤏|一点点|pinch
✌️|胜利|victory
🤞|交叉手指|crossed
🫰|比心|finger heart
🤟|爱你|love you
🤘|摇滚|rock
🤙|打电话|call me
👈|指左|left
👉|指右|right
👆|指上|up
👇|指下|down
☝️|食指|index
👍|赞|thumbs up
👎|踩|thumbs down
✊|拳头|fist
👊|碰拳|bump
🤛|左拳|left fist
🤜|右拳|right fist
👏|鼓掌|clap
🙌|举手庆祝|hooray
🫶|爱心手|heart hands
👐|张开手|open hands
🤲|双手捧|palms up
🤝|握手|handshake
🙏|合十|pray
✍️|写字|writing
💅|美甲|nail polish
🤳|自拍|selfie
💪|肌肉|strong
🦾|机械臂|mechanical arm
🦿|机械腿|mechanical leg
🦵|腿|leg
🦶|脚|foot
👂|耳朵|ear
🦻|助听器|hearing aid
👃|鼻子|nose
🧠|大脑|brain
🫀|心脏|heart organ
🫁|肺|lungs
🦷|牙齿|tooth
🦴|骨头|bone
👀|眼睛|eyes
👁️|单眼|eye
👅|舌头|tongue
👄|嘴|mouth
🫦|咬唇|biting lip
"""
    ) + pack(
        SYMBOL, """
❤️|红心|heart
🧡|橙心|orange heart
💛|黄心|yellow heart
💚|绿心|green heart
💙|蓝心|blue heart
💜|紫心|purple heart
🖤|黑心|black heart
🤍|白心|white heart
🤎|棕心|brown heart
💔|心碎|broken heart
❤️‍🔥|燃烧心|burning heart
❤️‍🩹|修复心|mending heart
💕|两颗心|two hearts
💞|旋转心|revolving hearts
💓|心跳|heartbeat
💗|成长心|growing heart
💖|闪光心|sparkling heart
💘|爱心箭|cupid
💝|心形礼物|heart gift
💟|心形装饰|heart decoration
☮️|和平|peace
✝️|十字|cross
☪️|星月|crescent
🕉️|唵|om
☸️|法轮|dharma
✡️|大卫星|star of david
🔯|六芒星|six pointed
🕎|烛台|menorah
☯️|阴阳|yin yang
☦️|东正十字|orthodox cross
🛐|礼拜|worship
⛎|蛇夫|ophiuchus
♈|白羊|aries
♉|金牛|taurus
♊|双子|gemini
♋|巨蟹|cancer
♌|狮子|leo
♍|处女|virgo
♎|天秤|libra
♏|天蝎|scorpio
♐|射手|sagittarius
♑|摩羯|capricorn
♒|水瓶|aquarius
♓|双鱼|pisces
🆔|id|id
⚛️|原子|atom
🉑|可|acceptable
☢️|辐射|radioactive
☣️|生物危害|biohazard
📴|关机|off
📳|震动|vibrate
📶|信号|signal
🛜|无线|wifi
📵|禁手机|no phones
🔞|未成年禁止|no under 18
☑️|勾选|check box
✔️|对|check
✖️|乘|multiply
❌|错|cross
❎|禁止|no
➕|加|plus
➖|减|minus
➗|除|divide
♾️|无限|infinity
‼️|双叹号|double exclamation
⁉️|叹问|exclamation question
❓|问号|question
❔|白问号|white question
❕|白叹号|white exclamation
❗|叹号|exclamation
〰️|波浪|wavy dash
💱|货币兑换|currency
💲|美元|dollar
⚕️|医疗|medical
♻️|回收|recycle
⚜️|鸢尾|fleur
🔱|三叉戟|trident
📛|名牌|name badge
🔰|新手|beginner
⭕|圆圈|hollow circle
✅|完成|done
🔘|按钮|radio button
"""
    ) + pack(
        ANIMAL, """
🐶|狗|dog
🐱|猫|cat
🐭|鼠|mouse
🐹|仓鼠|hamster
🐰|兔|rabbit
🦊|狐狸|fox
🐻|熊|bear
🐼|熊猫|panda
🐻‍❄️|北极熊|polar bear
🐨|考拉|koala
🐯|老虎|tiger
🦁|狮子|lion
🐮|牛|cow
🐷|猪|pig
🐽|猪鼻|pig nose
🐸|青蛙|frog
🐵|猴|monkey
🐒|猴子|monkey
🐔|鸡|chicken
🐧|企鹅|penguin
🐦|鸟|bird
🐤|小鸡|baby chick
🐣|破壳|hatching
🐥|小鸡|hatched
🦆|鸭|duck
🦅|鹰|eagle
🦉|猫头鹰|owl
🦇|蝙蝠|bat
🐺|狼|wolf
🐗|野猪|boar
🐴|马|horse
🦄|独角兽|unicorn
🐝|蜜蜂|bee
🪱|虫|worm
🐛|毛毛虫|caterpillar
🦋|蝴蝶|butterfly
🐌|蜗牛|snail
🐞|瓢虫|ladybug
🐜|蚂蚁|ant
🪰|苍蝇|fly
🪲|甲虫|beetle
🪳|蟑螂|cockroach
🦟|蚊子|mosquito
🦗|蟋蟀|cricket
🕷️|蜘蛛|spider
🕸️|蛛网|web
🦂|蝎子|scorpion
🐢|龟|turtle
🐍|蛇|snake
🦎|蜥蜴|lizard
🦖|霸王龙|t rex
🦕|恐龙|dinosaur
🐙|章鱼|octopus
🦑|鱿鱼|squid
🦐|虾|shrimp
🦞|龙虾|lobster
🦀|蟹|crab
🐡|河豚|blowfish
🐠|热带鱼|tropical fish
🐟|鱼|fish
🐬|海豚|dolphin
🐳|鲸|whale
🐋|鲸鱼|whale
🦈|鲨鱼|shark
🐊|鳄鱼|crocodile
🐅|虎|tiger
🐆|豹|leopard
🦓|斑马|zebra
🦍|大猩猩|gorilla
🦧|猩猩|orangutan
🐘|象|elephant
🦛|河马|hippo
🦏|犀牛|rhino
🐪|骆驼|camel
🐫|双峰驼|camel
🦒|长颈鹿|giraffe
🦘|袋鼠|kangaroo
🐃|水牛|buffalo
🐄|奶牛|cow
🐎|赛马|racehorse
🐖|猪|pig
🐏|公羊|ram
🐑|绵羊|sheep
🦙|羊驼|llama
🐐|山羊|goat
🦌|鹿|deer
🐕|狗|dog
🐩|贵宾犬|poodle
🦮|导盲犬|guide dog
🐈|猫|cat
🪶|羽毛|feather
🐓|公鸡|rooster
🦃|火鸡|turkey
🦤|渡渡鸟|dodo
🪿|鹅|goose
🦚|孔雀|peacock
🦜|鹦鹉|parrot
🦢|天鹅|swan
🪼|水母|jellyfish
🪸|珊瑚|coral
"""
    ) + pack(
        FOOD, """
🍏|青苹果|green apple
🍎|红苹果|apple
🍐|梨|pear
🍊|橘子|orange
🍋|柠檬|lemon
🍌|香蕉|banana
🍉|西瓜|watermelon
🍇|葡萄|grapes
🍓|草莓|strawberry
🫐|蓝莓|blueberries
🍈|甜瓜|melon
🍒|樱桃|cherries
🍑|桃|peach
🥭|芒果|mango
🍍|菠萝|pineapple
🥥|椰子|coconut
🥝|猕猴桃|kiwi
🍅|番茄|tomato
🍆|茄子|eggplant
🥑|牛油果|avocado
🥦|西兰花|broccoli
🥬|生菜|leafy green
🥒|黄瓜|cucumber
🌶️|辣椒|pepper
🫑|甜椒|bell pepper
🌽|玉米|corn
🥕|胡萝卜|carrot
🫒|橄榄|olive
🧄|蒜|garlic
🧅|洋葱|onion
🥔|土豆|potato
🍠|红薯|sweet potato
🫘|豆|beans
🥐|可颂|croissant
🥯|贝果|bagel
🍞|面包|bread
🥖|法棍|baguette
🥨|椒盐卷饼|pretzel
🧀|奶酪|cheese
🥚|蛋|egg
🍳|煎蛋|fried egg
🧈|黄油|butter
🥞|煎饼|pancakes
🧇|华夫饼|waffle
🥓|培根|bacon
🥩|肉|steak
🍗|鸡腿|chicken leg
🍖|排骨|meat bone
🌭|热狗|hot dog
🍔|汉堡|burger
🍟|薯条|fries
🍕|披萨|pizza
🥪|三明治|sandwich
🥙|卷饼|stuffed flatbread
🧆|鹰嘴豆丸|falafel
🌮|墨西哥卷|taco
🌯|卷饼|burrito
🫔|玉米粽|tamale
🥗|沙拉|salad
🥘|海鲜锅|paella
🫕|火锅|fondue
🥫|罐头|canned food
🍝|意面|spaghetti
🍜|拉面|ramen
🍲|炖锅|stew
🍛|咖喱|curry
🍣|寿司|sushi
🍱|便当|bento
🥟|饺子|dumpling
🦪|生蚝|oyster
🍤|炸虾|fried shrimp
🍙|饭团|rice ball
🍚|米饭|rice
🍘|米饼|rice cracker
🍥|鱼糕|fish cake
🥠|幸运饼|fortune cookie
🥮|月饼|moon cake
🍢|关东煮|oden
🍡|团子|dango
🍧|刨冰|shaved ice
🍨|冰淇淋|ice cream
🍦|甜筒|soft ice cream
🥧|派|pie
🧁|纸杯蛋糕|cupcake
🍰|蛋糕|cake
🎂|生日蛋糕|birthday cake
🍮|布丁|pudding
🍭|棒棒糖|lollipop
🍬|糖|candy
🍫|巧克力|chocolate
🍿|爆米花|popcorn
🍩|甜甜圈|donut
🍪|饼干|cookie
🌰|栗子|chestnut
🥜|花生|peanuts
🍯|蜂蜜|honey
🥛|牛奶|milk
🍼|奶瓶|baby bottle
🫖|茶壶|teapot
☕|咖啡|coffee
🍵|茶|tea
🧃|果汁|juice
🥤|饮料|cup straw
🧋|奶茶|bubble tea
🍶|清酒|sake
🍺|啤酒|beer
🍻|干杯|cheers
🥂|碰杯|clink
🍷|红酒|wine
🥃|威士忌|whisky
🍸|鸡尾酒|cocktail
🍹|热带饮料|tropical drink
🧉|马黛茶|mate
🍾|香槟|champagne
"""
    ) + pack(
        TRAVEL, """
🚗|汽车|car
🚕|出租车|taxi
🚙|越野车|suv
🚌|公交|bus
🚎|电车|trolleybus
🏎️|赛车|race car
🚓|警车|police car
🚑|救护车|ambulance
🚒|消防车|fire engine
🚐|面包车|minibus
🛻|皮卡|pickup
🚚|卡车|truck
🚛|大货车|lorry
🚜|拖拉机|tractor
🛵|摩托|motor scooter
🏍️|摩托车|motorcycle
🛺|三轮车|auto rickshaw
🚲|自行车|bicycle
🛴|滑板车|kick scooter
🛹|滑板|skateboard
🛼|轮滑|roller skate
🚏|公交站|bus stop
🛣️|公路|motorway
🛤️|铁轨|railway
⛽|加油站|fuel
🛞|轮胎|wheel
🚨|警灯|police light
🚥|红绿灯|traffic light
🚦|信号灯|traffic signal
🚧|施工|construction
⚓|锚|anchor
🛟|救生圈|ring buoy
⛵|帆船|sailboat
🛶|独木舟|canoe
🚤|快艇|speedboat
🛳️|邮轮|passenger ship
⛴️|渡轮|ferry
🛥️|摩托艇|motor boat
🚢|船|ship
✈️|飞机|airplane
🛩️|小飞机|small plane
🛫|起飞|takeoff
🛬|降落|landing
🪂|降落伞|parachute
💺|座位|seat
🚁|直升机|helicopter
🚀|火箭|rocket
🛸|飞碟|ufo
🚉|车站|station
🚞|山间铁路|mountain railway
🚝|单轨|monorail
🚄|高铁|high speed train
🚅|动车|bullet train
🚈|轻轨|light rail
🚂|火车|steam train
🚆|火车|train
🚇|地铁|metro
🚊|电车|tram
🚋|车厢|tram car
🚃|车厢|railway car
🚟|悬挂铁路|suspension railway
🚠|缆车|mountain cableway
🚡|索道|aerial tramway
🗺️|地图|map
🧭|指南针|compass
🏔️|雪山|mountain
⛰️|山|mountain
🌋|火山|volcano
🗻|富士山|fuji
🏕️|露营|camping
🏖️|海滩|beach
🏜️|沙漠|desert
🏝️|海岛|island
🏞️|公园|park
🏟️|体育场|stadium
🏛️|古典建筑|classical building
🏠|家|house
🏡|带花园的家|house garden
🏘️|房屋|houses
🏚️|废弃房屋|derelict
🏗️|施工|building construction
🏭|工厂|factory
🏢|办公楼|office
🏬|商场|department store
🏣|邮局|post office
🏤|邮局|post office
🏥|医院|hospital
🏦|银行|bank
🏨|酒店|hotel
🏪|便利店|convenience store
🏫|学校|school
🏩|爱情酒店|love hotel
💒|婚礼|wedding
🏰|城堡|castle
🏯|日式城堡|japanese castle
🗼|东京塔|tokyo tower
🗽|自由女神|statue liberty
⛪|教堂|church
🕌|清真寺|mosque
🛕|印度庙|hindu temple
🕍|犹太会堂|synagogue
⛩️|鸟居|shinto shrine
🕋|天房|kaaba
⛲|喷泉|fountain
⛺|帐篷|tent
🌁|雾中桥|foggy
🌃|夜景|night city
🏙️|城市|cityscape
🌄|日出山|sunrise mountain
🌅|日出|sunrise
🌆|黄昏城市|city sunset
🌇|日落城市|sunset
🌉|夜晚大桥|bridge night
🎠|旋转木马|carousel
🎡|摩天轮|ferris wheel
🎢|过山车|roller coaster
"""
    ) + pack(
        WEATHER, """
☀️|晴|sun
🌤️|少云|sun cloud
⛅|多云|cloud sun
🌥️|阴|cloud
☁️|云|cloud
🌦️|阵雨|sun rain
🌧️|雨|rain
⛈️|雷雨|thunder
🌩️|闪电|lightning
🌨️|雪|snow
❄️|雪花|snowflake
☃️|雪人|snowman
⛄|雪人|snowman
🌬️|风|wind
💨|疾风|dash
🌪️|龙卷风|tornado
🌫️|雾|fog
🌊|浪|wave
💧|水滴|droplet
💦|汗滴|sweat drops
🫧|泡泡|bubbles
☔|雨伞|umbrella rain
🌂|伞|umbrella
☂️|伞|umbrella
🌈|彩虹|rainbow
🌞|太阳脸|sun face
🌝|满月脸|moon face
🌚|新月脸|new moon face
🌙|月亮|moon
🌛|上弦月|first quarter
🌜|下弦月|last quarter
⭐|星|star
🌟|闪光星|glowing star
✨|闪光|sparkles
⚡|闪电|high voltage
🌡️|温度计|thermometer
🌍|地球|earth
🌎|美洲|earth americas
🌏|亚洲|earth asia
🪐|行星|planet
🌑|新月|new moon
🌒|蛾眉月|waxing crescent
🌓|上弦月|first quarter
🌔|盈凸月|waxing gibbous
🌕|满月|full moon
🌖|亏凸月|waning gibbous
🌗|下弦月|last quarter
🌘|残月|waning crescent
"""
    ) + pack(
        FESTIVAL, """
🎊|彩球|confetti
🎉|派对|party popper
🎈|气球|balloon
🎁|礼物|gift
🎀|蝴蝶结|ribbon
🪄|魔法棒|magic wand
🎄|圣诞树|christmas tree
🎅|圣诞老人|santa
🤶|圣诞奶奶|mrs claus
🧑‍🎄|圣诞人|mx claus
🦌|驯鹿|deer
🕯️|蜡烛|candle
🧧|红包|red envelope
🧨|鞭炮|firecracker
🎆|烟花|fireworks
🎇|火花|sparkler
🪔|油灯|diya lamp
🎃|南瓜灯|jack o lantern
👻|幽灵|ghost
🕸️|蛛网|web
🧛|吸血鬼|vampire
🧟|僵尸|zombie
🧙|巫师|mage
🧚|仙女|fairy
🧜|美人鱼|merperson
🧝|精灵|elf
🧞|精灵|genie
🧌|巨魔|troll
🎭|戏剧|theater
🎨|调色板|art
🎬|电影|movie
🎤|唱歌|sing
🎧|耳机|headphones
🎼|乐谱|score
🎹|钢琴|piano
🥳|派对脸|party
🎂|生日蛋糕|birthday
🎓|毕业|graduation
💍|戒指|ring
💐|花束|bouquet
🌹|玫瑰|rose
🌷|郁金香|tulip
🌸|樱花|cherry blossom
🌺|木槿|hibiscus
🌻|向日葵|sunflower
🌼|雏菊|daisy
🏮|红灯笼|lantern
🎐|风铃|wind chime
🎏|鲤鱼旗|carp streamer
🎋|七夕竹|tanabata tree
🎍|门松|pine decoration
"""
    ) + pack(
        OBJECT, """
⌚|手表|watch
📱|手机|phone
📲|手机箭头|mobile arrow
💻|电脑|laptop
⌨️|键盘|keyboard
🖥️|台式机|desktop
🖨️|打印机|printer
🖱️|鼠标|mouse
🖲️|轨迹球|trackball
💽|光盘|minidisc
💾|软盘|floppy
💿|cd|cd
📀|dvd|dvd
🧮|算盘|abacus
🎥|摄影机|camera
🎞️|胶片|film
📽️|放映机|projector
📺|电视|tv
📷|相机|camera
📸|闪光相机|camera flash
📹|摄像机|video camera
📼|录像带|vhs
🔍|放大镜|search
🔎|右放大镜|search right
💡|灯泡|bulb
🔦|手电|flashlight
🏮|灯笼|lantern
🪔|油灯|lamp
📔|笔记本|notebook
📕|红书|red book
📖|打开书|open book
📗|绿书|green book
📘|蓝书|blue book
📙|橙书|orange book
📚|书堆|books
📓|笔记本|notebook
📒|账本|ledger
📃|卷页|page
📜|卷轴|scroll
📄|文档|document
📰|报纸|newspaper
📑|书签|bookmark tabs
🔖|书签|bookmark
🏷️|标签|label
💰|钱袋|money bag
🪙|硬币|coin
💴|日元|yen
💵|美元|dollar
💶|欧元|euro
💷|英镑|pound
💸|飞钱|money wings
💳|银行卡|credit card
🧾|收据|receipt
✉️|信封|envelope
📧|邮件|email
📨|收到邮件|incoming envelope
📩|发邮件|envelope arrow
📤|发出|outbox
📥|收到|inbox
📦|包裹|package
📫|邮箱|mailbox
📪|关闭邮箱|closed mailbox
📬|开邮箱|open mailbox
📭|空邮箱|empty mailbox
📮|邮筒|postbox
🗳️|投票箱|ballot box
✏️|铅笔|pencil
✒️|钢笔|pen
🖋️|钢笔|fountain pen
🖊️|笔|pen
🖌️|画笔|brush
🖍️|蜡笔|crayon
📝|备忘录|memo
💼|公文包|briefcase
📁|文件夹|folder
📂|打开文件夹|open folder
🗂️|分隔卡|dividers
📅|日历|calendar
📆|撕页日历|tear calendar
🗒️|便签|spiral notepad
🗓️|日历|calendar
📇|名片索引|card index
📈|上升图|chart up
📉|下降图|chart down
📊|柱状图|bar chart
📋|剪贴板|clipboard
📌|图钉|pin
📍|圆图钉|round pin
📎|回形针|paperclip
🖇️|链接回形针|linked paperclips
📏|直尺|ruler
📐|三角尺|triangle ruler
✂️|剪刀|scissors
🗃️|文件盒|card file box
🗄️|文件柜|file cabinet
🗑️|垃圾桶|wastebasket
🔒|锁|lock
🔓|开锁|unlock
🔏|锁笔|lock pen
🔐|锁钥匙|lock key
🔑|钥匙|key
🗝️|旧钥匙|old key
🔨|锤子|hammer
🪓|斧头|axe
⛏️|镐|pick
⚒️|锤镐|hammer pick
🛠️|工具|tools
🗡️|匕首|dagger
⚔️|交叉剑|swords
🛡️|盾|shield
🔧|扳手|wrench
🪛|螺丝刀|screwdriver
🔩|螺母|nut bolt
⚙️|齿轮|gear
🗜️|夹钳|clamp
⚖️|天平|balance
🦯|盲杖|white cane
🔗|链接|link
⛓️|链条|chains
🪝|钩子|hook
🧰|工具箱|toolbox
🧲|磁铁|magnet
🪜|梯子|ladder
🧪|试管|test tube
🧫|培养皿|petri dish
🧬|dna|dna
🔬|显微镜|microscope
🔭|望远镜|telescope
📡|卫星天线|satellite
💉|注射器|syringe
🩸|血|blood
💊|药|pill
🩹|创可贴|bandage
🩺|听诊器|stethoscope
🚪|门|door
🛏️|床|bed
🛋️|沙发|couch
🪑|椅子|chair
🚽|马桶|toilet
🚿|淋浴|shower
🛁|浴缸|bathtub
🧴|乳液|lotion
🧷|别针|safety pin
🧹|扫帚|broom
🧺|篮子|basket
🧻|纸巾|paper roll
🧼|肥皂|soap
🧽|海绵|sponge
🧯|灭火器|extinguisher
🛒|购物车|cart
🚬|香烟|cigarette
⚰️|棺材|coffin
🪦|墓碑|headstone
⚱️|骨灰瓮|urn
🗿|摩艾|moai
🪧|牌子|placard
🪪|证件|id card
"""
    ) + pack(
        MUSIC, """
🎵|音符|note
🎶|音符|notes
🎼|乐谱|score
🎤|麦克风|mic
🎧|耳机|headphones
🎷|萨克斯|sax
🎸|吉他|guitar
🎹|钢琴|piano
🎺|小号|trumpet
🎻|小提琴|violin
🥁|鼓|drum
🪕|班卓琴|banjo
🪗|手风琴|accordion
🪘|长鼓|long drum
🎬|场记板|clapper
🎙️|录音棚|studio mic
📻|收音机|radio
💿|光盘|cd
📀|dvd|dvd
🔊|扬声器|speaker
🔉|低音量|low volume
🔈|喇叭|speaker
🔇|静音|mute
📢|扩音器|loudspeaker
📣|喇叭|megaphone
🔔|铃|bell
🔕|静音铃|no bell
🎚️|调音|level slider
🎛️|旋钮|control knobs
"""
    ) + pack(
        SPORTS, """
⚽|足球|soccer
🏀|篮球|basketball
🏈|橄榄球|football
⚾|棒球|baseball
🥎|垒球|softball
🎾|网球|tennis
🏐|排球|volleyball
🏉|橄榄球|rugby
🥏|飞盘|frisbee
🎱|台球|billiards
🪀|悠悠球|yo yo
🏓|乒乓|ping pong
🏸|羽毛球|badminton
🏒|冰球|hockey
🏑|曲棍球|field hockey
🥍|长曲棍球|lacrosse
🏏|板球|cricket
🪃|回旋镖|boomerang
🥅|球门|goal
⛳|高尔夫|golf
🪁|风筝|kite
🏹|射箭|archery
🎣|钓鱼|fishing
🤿|潜水|diving
🎽|运动服|running shirt
🎿|滑雪|ski
🛷|雪橇|sled
🥌|冰壶|curling
🎯|靶心|bullseye
🪆|套娃|nesting dolls
🎮|游戏手柄|gamepad
🕹️|摇杆|joystick
🎰|老虎机|slot machine
🧩|拼图|puzzle
♟️|棋子|chess
🎲|骰子|dice
🎳|保龄球|bowling
🏆|奖杯|trophy
🏅|奖牌|medal
🥇|金牌|gold
🥈|银牌|silver
🥉|铜牌|bronze
"""
    )

    fun tab(t: Int): List<EmojiEntry> = all.filter { it.tab == t }

    fun search(q: String): List<EmojiEntry> {
        val k = q.trim().lowercase()
        if (k.isEmpty()) return emptyList()
        return all.filter {
            it.glyph.contains(k) ||
                it.name.lowercase().contains(k) ||
                it.keywords.lowercase().contains(k)
        }
    }
}
