package com.luogen.weavechat.ui4

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable

/**
 * 十七种真实气泡样式。不是只换名字：填充、描边、圆角、投影、内边距、文字颜色和装饰都不同。
 */
enum class BubbleStyle(
    val key: String,
    val label: String,
    val tagline: String
) {
    STICKER("sticker", "贴纸", "硬边 + 实心投影"),
    ROUND("round", "圆润", "柔边、大圆角"),
    TAIL("tail", "小尾巴", "带一个指向角"),
    MINIMAL("minimal", "极简", "无边框、无投影"),
    EDITORIAL("editorial", "报刊", "直角 + 粗墨线"),
    PILL("pill", "胶囊", "整条全圆角"),
    NEON("neon", "霓虹", "亮色描边发光"),
    RIBBON("ribbon", "丝带", "侧边丝带 + 纸标签"),
    STITCH("stitch", "缝线", "虚线缝边 + 软布"),
    DOUBLE("double", "双框", "双层描边 + 内衬"),
    TAPE("tape", "胶带", "四角胶带 + 手账"),
    NOTCH("notch", "折角", "右上折角 + 纸片"),
    ZIGZAG("zigzag", "锯齿", "锯齿边 + 漫画感"),
    STAMP("stamp", "邮票", "齿孔边 + 邮戳"),
    GLASS("glass", "玻璃", "半透明 + 高光"),
    HOLO("holo", "虹膜", "渐变虹彩 + 细边"),
    CLOUD("cloud", "云朵", "云朵边 + 小尾泡"),
    ARCH("arch", "拱券", "拱形顶 + 方底"),
    WAVE("wave", "波浪", "上下波浪边"),
    FRAME("frame", "画框", "四角框条 + 细内框"),
    LABEL("label", "吊牌", "打孔 + 挂绳"),
    NOTE("note", "便签", "折角 + 顶部胶带"),
    GRID("grid", "方格", "方格纸 + 手账线"),
    CONFETTI("confetti", "彩纸", "撒落彩点"),
    SCALLOP("scallop", "花边", "细密半圆花边"),
    MONO("mono", "线稿", "透明底 + 墨线"),
    TICKET("ticket", "票券", "两侧齿孔 + 虚线"),
    QUOTE("quote", "引号", "大引号 + 纸片"),
    PIXEL("pixel", "像素", "阶梯像素边 + 方块点"),
    OCTAGON("octagon", "切角", "八边形 + 四角铆钉"),
    CASSETTE("cassette", "磁带", "双卷盘 + 磁带标签"),
    CLIP("clip", "回形针", "纸片 + 金属回形针"),
    HEX("hex", "徽章", "六边形 + 底部缎带"),
    ORIGAMI("origami", "折纸", "对角折痕 + 阴影面"),
    CHALK("chalk", "黑板", "墨绿板面 + 粉笔虚线"),
    FROST("frost", "冰霜", "半透明冰面 + 雪花角"),
    RADIO("radio", "电波", "圆气泡 + 三道信号弧");

    fun radiusDp(): Float = when (this) {
        STICKER -> 18f
        ROUND -> 26f
        TAIL -> 20f
        MINIMAL -> 14f
        EDITORIAL -> 4f
        PILL -> 44f
        NEON -> 20f
        RIBBON -> 8f
        STITCH -> 16f
        DOUBLE -> 14f
        TAPE -> 6f
        NOTCH -> 10f
        ZIGZAG -> 7f
        STAMP -> 4f
        GLASS -> 22f
        HOLO -> 18f
        CLOUD -> 28f
        ARCH -> 24f
        WAVE -> 18f
        FRAME -> 10f
        LABEL -> 12f
        NOTE -> 8f
        GRID -> 6f
        CONFETTI -> 20f
        SCALLOP -> 16f
        MONO -> 20f
        TICKET -> 6f
        QUOTE -> 18f
        PIXEL -> 2f
        OCTAGON -> 10f
        CASSETTE -> 8f
        CLIP -> 14f
        HEX -> 6f
        ORIGAMI -> 4f
        CHALK -> 3f
        FROST -> 20f
        RADIO -> 22f
    }

    fun strokeDp(): Float = when (this) {
        STICKER -> 1.4f
        ROUND -> 1.0f
        TAIL -> 1.2f
        MINIMAL -> 0f
        EDITORIAL -> 2.1f
        PILL -> 1.0f
        NEON -> 2.2f
        RIBBON -> 1.2f
        STITCH -> 1.6f
        DOUBLE -> 1.8f
        TAPE -> 1.0f
        NOTCH -> 1.4f
        ZIGZAG -> 1.8f
        STAMP -> 1.2f
        GLASS -> 1.4f
        HOLO -> 1.6f
        CLOUD -> 1.2f
        ARCH -> 1.6f
        WAVE -> 1.6f
        FRAME -> 2.2f
        LABEL -> 1.3f
        NOTE -> 1.2f
        GRID -> 1.0f
        CONFETTI -> 1.4f
        SCALLOP -> 1.2f
        MONO -> 1.8f
        TICKET -> 1.4f
        QUOTE -> 1.2f
        PIXEL -> 2.2f
        OCTAGON -> 1.6f
        CASSETTE -> 1.4f
        CLIP -> 1.2f
        HEX -> 2.0f
        ORIGAMI -> 1.0f
        CHALK -> 1.6f
        FROST -> 1.2f
        RADIO -> 1.8f
    }

    fun shadowDp(): Float = when (this) {
        STICKER -> 2.4f
        ROUND -> 1.1f
        TAIL -> 1.5f
        MINIMAL -> 0f
        EDITORIAL -> 3.2f
        PILL -> 0.7f
        NEON -> 0f
        RIBBON -> 2.0f
        STITCH -> 1.4f
        DOUBLE -> 1.2f
        TAPE -> 2.2f
        NOTCH -> 2.5f
        ZIGZAG -> 2.0f
        STAMP -> 1.6f
        GLASS -> 0f
        HOLO -> 0.8f
        CLOUD -> 1.5f
        ARCH -> 2.2f
        WAVE -> 2.0f
        FRAME -> 3.2f
        LABEL -> 2.0f
        NOTE -> 1.8f
        GRID -> 1.0f
        CONFETTI -> 1.6f
        SCALLOP -> 0f
        MONO -> 3.6f
        TICKET -> 2.2f
        QUOTE -> 2.0f
        PIXEL -> 3.0f
        OCTAGON -> 1.8f
        CASSETTE -> 2.4f
        CLIP -> 2.0f
        HEX -> 2.2f
        ORIGAMI -> 1.4f
        CHALK -> 0f
        FROST -> 1.0f
        RADIO -> 1.8f
    }

    fun padH(): Float = when (this) {
        PILL -> 16f
        EDITORIAL -> 12f
        TAPE -> 14f
        CLOUD -> 15f
        GLASS -> 14f
        QUOTE -> 32f
        PIXEL -> 15f
        OCTAGON -> 14f
        CASSETTE -> 15f
        CLIP -> 15f
        HEX -> 16f
        ORIGAMI -> 24f
        CHALK -> 15f
        FROST -> 16f
        RADIO -> 34f
        else -> 13f
    }

    fun padV(): Float = when (this) {
        PILL -> 7f
        EDITORIAL -> 9f
        TAPE -> 11f
        CLOUD -> 12f
        GLASS -> 11f
        LABEL -> 12f
        NOTE -> 11f
        GRID -> 11f
        TICKET -> 11f
        QUOTE -> 12f
        PIXEL -> 11f
        OCTAGON -> 11f
        CASSETTE -> 24f
        CLIP -> 20f
        HEX -> 11f
        ORIGAMI -> 12f
        CHALK -> 12f
        FROST -> 12f
        RADIO -> 11f
        else -> 10f
    }

    fun textSp(): Float = when (this) {
        EDITORIAL, PILL -> 14f
        else -> 14.5f
    }

    fun fill(out: Boolean): Int = when (this) {
        STICKER -> if (out) Theme.OUT_BG else Theme.IN_BG
        ROUND -> if (out) Theme.ACCENT else Theme.SURF
        TAIL -> if (out) Theme.ACCENT_SOFT else Theme.SURF
        MINIMAL -> if (out) Theme.ACCENT_SOFT else Theme.SURF2
        EDITORIAL -> if (out) Theme.INK else Theme.SURF
        PILL -> if (out) Theme.ACCENT else Theme.SURF
        NEON -> if (out) Theme.ACCENT_SOFT else Theme.SURF
        RIBBON -> if (out) Theme.ACCENT_SOFT else Theme.SURF
        STITCH -> if (out) Theme.ACCENT_SOFT else Theme.SURF2
        DOUBLE -> if (out) Theme.ACCENT_SOFT else Theme.SURF
        TAPE -> if (out) Theme.POP else Theme.SURF
        NOTCH -> if (out) Theme.ACCENT else Theme.SURF
        ZIGZAG -> if (out) Theme.ACCENT_SOFT else Theme.SURF
        STAMP -> if (out) Theme.OUT_BG else Theme.IN_BG
        GLASS -> if (out) Theme.alpha(Theme.ACCENT_SOFT, 0.78f) else Theme.alpha(Theme.SURF, 0.78f)
        HOLO -> if (out) Theme.ACCENT_SOFT else Theme.SURF
        CLOUD -> if (out) Theme.ACCENT_SOFT else Theme.SURF
        ARCH -> if (out) Theme.ACCENT_SOFT else Theme.SURF
        WAVE -> if (out) Theme.ACCENT else Theme.SURF2
        FRAME -> if (out) Theme.OUT_BG else Theme.SURF
        LABEL -> if (out) Theme.POP else Theme.SURF2
        NOTE -> if (out) Theme.ACCENT_SOFT else Theme.SURF
        GRID -> if (out) Theme.ACCENT_SOFT else Theme.SURF
        CONFETTI -> if (out) Theme.ACCENT_SOFT else Theme.SURF
        SCALLOP -> if (out) Theme.ACCENT_SOFT else Theme.SURF
        MONO -> Color.TRANSPARENT
        TICKET -> if (out) Theme.ACCENT_SOFT else Theme.SURF
        QUOTE -> if (out) Theme.SURF else Theme.SURF2
        PIXEL -> if (out) Theme.OUT_BG else Theme.IN_BG
        OCTAGON -> if (out) Theme.ACCENT_SOFT else Theme.SURF
        CASSETTE -> if (out) 0xFF262630.toInt() else 0xFF3B3B45.toInt()
        CLIP -> if (out) Theme.SURF else 0xFFFBF7EE.toInt()
        HEX -> if (out) Theme.ACCENT else Theme.SURF
        ORIGAMI -> if (out) Theme.SURF2 else Theme.SURF
        CHALK -> if (out) 0xFF2F4A3D.toInt() else 0xFF3B5748.toInt()
        FROST -> if (out) Theme.alpha(Theme.ACCENT_SOFT, 0.62f) else Theme.alpha(Theme.SURF, 0.62f)
        RADIO -> if (out) Theme.SURF else Theme.SURF2
    }

    fun line(out: Boolean): Int = when (this) {
        STICKER -> if (out) Theme.OUT_LINE else Theme.IN_LINE
        ROUND -> if (out) Theme.ACCENT else Theme.LINE_SOFT
        TAIL -> if (out) Theme.ACCENT else Theme.LINE
        MINIMAL -> Color.TRANSPARENT
        EDITORIAL -> Theme.INK
        PILL -> if (out) Theme.ACCENT else Theme.LINE
        NEON -> Theme.ACCENT
        RIBBON -> Theme.ACCENT
        STITCH -> Theme.ACCENT
        DOUBLE -> Theme.ACCENT
        TAPE -> Theme.INK
        NOTCH -> Theme.INK
        ZIGZAG -> Theme.INK
        STAMP -> Theme.ACCENT
        GLASS -> Theme.alpha(Theme.INK, 0.45f)
        HOLO -> Theme.ACCENT
        CLOUD -> Theme.LINE
        ARCH -> Theme.ACCENT
        WAVE -> Theme.INK
        FRAME -> Theme.INK
        LABEL -> Theme.INK
        NOTE -> Theme.LINE
        GRID -> Theme.alpha(Theme.INK, 0.55f)
        CONFETTI -> Theme.ACCENT
        SCALLOP -> Theme.ACCENT
        MONO -> Theme.INK
        TICKET -> Theme.INK
        QUOTE -> Theme.alpha(Theme.ACCENT, 0.45f)
        PIXEL -> Theme.INK
        OCTAGON -> Theme.ACCENT
        CASSETTE -> Theme.alpha(Theme.INK, 0.65f)
        CLIP -> Theme.LINE
        HEX -> Theme.INK
        ORIGAMI -> Theme.alpha(Theme.INK, 0.4f)
        CHALK -> Theme.alpha(0xFFFFFFFF.toInt(), 0.5f)
        FROST -> Theme.alpha(Theme.ACCENT, 0.65f)
        RADIO -> Theme.ACCENT
    }

    fun textColor(out: Boolean): Int = when (this) {
        STICKER -> if (out) Theme.ON_POP else Theme.INK
        ROUND -> if (out) Theme.ON_ACCENT else Theme.INK
        TAIL -> Theme.INK
        MINIMAL -> Theme.INK
        EDITORIAL -> if (out) Theme.BG else Theme.INK
        PILL -> if (out) Theme.ON_ACCENT else Theme.INK
        NEON -> if (out) Theme.ACCENT else Theme.INK
        RIBBON, STITCH, DOUBLE, TAPE, NOTCH, ZIGZAG, STAMP, GLASS, HOLO, CLOUD,
        ARCH, WAVE, FRAME, LABEL, NOTE, GRID, CONFETTI, SCALLOP, MONO, TICKET,
        QUOTE, PIXEL, OCTAGON, CLIP, ORIGAMI, FROST, RADIO -> Theme.INK
        CASSETTE, CHALK -> 0xFFFFFFFF.toInt()
        HEX -> if (out) Theme.ON_ACCENT else Theme.INK
    }

    fun hasTail(): Boolean = this == TAIL
}

/** 八套完整界面风格：调色、圆角、投影、字体、导航、头像形状和默认气泡都会变。 */
enum class Skin(
    val key: String,
    val label: String,
    val tagline: String,
    val defaultBubble: BubbleStyle
) {
    PAPER("paper", "纸白", "硬边贴纸 · 荧光绿", BubbleStyle.STICKER),
    MINT("mint", "青瓷", "柔边圆角 · 青绿", BubbleStyle.ROUND),
    SUNSET("sunset", "落日", "大圆角 · 珊瑚橙", BubbleStyle.PILL),
    INK("ink", "墨刊", "直角报刊 · 衬线字", BubbleStyle.EDITORIAL),
    FOREST("forest", "松间", "松针绿 · 纸张纹理", BubbleStyle.STITCH),
    OCEAN("ocean", "海盐", "冷蓝玻璃 · 细白边", BubbleStyle.GLASS),
    PLUM("plum", "梅笺", "梅子紫 · 细衬线", BubbleStyle.RIBBON),
    CANDY("candy", "糖纸", "奶油粉 · 超大圆角", BubbleStyle.CLOUD);

    companion object {
        fun of(key: String?): Skin {
            val k = key?.trim().orEmpty()
            values().forEach { if (it.key == k) return it }
            return PAPER
        }
    }
}

/**
 * ui4 视觉规范。八套皮肤共用同一套自绘控件，但通过调色板、圆角倍率、投影、
 * 字体、头像形状、导航样式和默认气泡产生真正的界面差异。
 */
object Theme {
    @JvmField var dark: Boolean = false
    @JvmField var skin: Skin = Skin.PAPER
    /** 护眼模式的琥珀色蒙层强度：0 表示关闭，35 表示默认中等。 */
    @JvmField var eyeStrength: Int = 0
    @JvmField var autoDark: Boolean = false
    @JvmField var autoDarkStart: Int = 21 * 60
    @JvmField var autoDarkEnd: Int = 7 * 60
    @JvmField var autoBrightness: Boolean = false

    /** 画布 / 面板 / 次级面板 */
    @JvmField var BG: Int = 0
    @JvmField var BG2: Int = 0
    @JvmField var SURF: Int = 0
    @JvmField var SURF2: Int = 0

    /** 硬边框 / 柔和分隔线 */
    @JvmField var LINE: Int = 0
    @JvmField var LINE_SOFT: Int = 0

    /** 主文字 / 次文字 */
    @JvmField var INK: Int = 0
    @JvmField var SUB: Int = 0

    /** 主色 / 主色淡底 / 主色上的文字 */
    @JvmField var ACCENT: Int = 0
    @JvmField var ACCENT_SOFT: Int = 0
    @JvmField var ON_ACCENT: Int = 0

    /** 荧光副色，只给“自己的消息”和强调小块 */
    @JvmField var POP: Int = 0
    @JvmField var ON_POP: Int = 0

    /** 危险 */
    @JvmField var DANGER: Int = 0
    @JvmField var DANGER_SOFT: Int = 0

    /** 气泡 */
    @JvmField var OUT_BG: Int = 0
    @JvmField var OUT_LINE: Int = 0
    @JvmField var IN_BG: Int = 0
    @JvmField var IN_LINE: Int = 0

    /** 投影颜色 */
    @JvmField var SHADOW: Int = 0

    /** 八套皮肤的形态参数 */
    @JvmField var radiusScale: Float = 1f
    @JvmField var shadowScale: Float = 1f
    @JvmField var borderScale: Float = 1f
    @JvmField var avatarRound: Float = 0.28f
    @JvmField var markRadius: Float = 0.28f
    @JvmField var tabStyle: Int = 0
    @JvmField var headerAvatarDp: Float = 36f
    @JvmField var headerTitleSp: Float = 16f
    @JvmField var pagePaddingDp: Float = 18f

    @JvmField var bodyFace: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    @JvmField var titleFace: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    @JvmField var displayFace: Typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
    @JvmField var labelFace: Typeface = Typeface.MONOSPACE
    @JvmField var monoFace: Typeface = Typeface.MONOSPACE

    @JvmField var BLACK: Typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
    @JvmField var BOLD: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    @JvmField val MONO: Typeface = Typeface.MONOSPACE

    private const val PREFS = "weavechat"
    private const val KEY_SKIN = "ui_skin"
    private const val KEY_AUTO_DARK = "ui_auto_dark"
    private const val KEY_DARK_START = "ui_dark_start"
    private const val KEY_DARK_END = "ui_dark_end"
    private const val KEY_EYE = "ui_eye_strength"
    private const val KEY_AUTO_BRIGHT = "ui_auto_bright"

    init {
        refresh()
    }

    @JvmStatic
    fun refresh() {
        when (skin) {
            Skin.PAPER -> if (dark) paperDark() else paperLight()
            Skin.MINT -> if (dark) mintDark() else mintLight()
            Skin.SUNSET -> if (dark) sunsetDark() else sunsetLight()
            Skin.INK -> if (dark) inkDark() else inkLight()
            Skin.FOREST -> if (dark) forestDark() else forestLight()
            Skin.OCEAN -> if (dark) oceanDark() else oceanLight()
            Skin.PLUM -> if (dark) plumDark() else plumLight()
            Skin.CANDY -> if (dark) candyDark() else candyLight()
        }
        when (skin) {
            Skin.PAPER -> {
                radiusScale = 1f; shadowScale = 1f; borderScale = 1f
                avatarRound = 0.28f; markRadius = 0.28f; tabStyle = 0
                headerAvatarDp = 36f; headerTitleSp = 16f; pagePaddingDp = 18f
                bodyFace = Typeface.create("sans-serif", Typeface.NORMAL)
                titleFace = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                displayFace = Typeface.create("sans-serif-black", Typeface.NORMAL)
                labelFace = Typeface.MONOSPACE
                monoFace = Typeface.MONOSPACE
                BLACK = Typeface.create("sans-serif-black", Typeface.NORMAL)
                BOLD = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            Skin.MINT -> {
                radiusScale = 1.5f; shadowScale = 0.42f; borderScale = 0.82f
                avatarRound = 0.36f; markRadius = 0.36f; tabStyle = 1
                headerAvatarDp = 38f; headerTitleSp = 17f; pagePaddingDp = 18f
                bodyFace = Typeface.create("sans-serif", Typeface.NORMAL)
                titleFace = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                displayFace = Typeface.create("serif", Typeface.NORMAL)
                labelFace = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
                monoFace = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
                BLACK = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                BOLD = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            Skin.SUNSET -> {
                radiusScale = 2.3f; shadowScale = 0.22f; borderScale = 0.95f
                avatarRound = 0.5f; markRadius = 0.5f; tabStyle = 2
                headerAvatarDp = 40f; headerTitleSp = 17f; pagePaddingDp = 16f
                bodyFace = Typeface.create("sans-serif", Typeface.NORMAL)
                titleFace = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                displayFace = Typeface.create("sans-serif-black", Typeface.NORMAL)
                labelFace = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                monoFace = Typeface.create("sans-serif", Typeface.NORMAL)
                BLACK = Typeface.create("sans-serif-black", Typeface.NORMAL)
                BOLD = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            Skin.INK -> {
                radiusScale = 0.18f; shadowScale = 1.25f; borderScale = 1.35f
                avatarRound = 0.04f; markRadius = 0.06f; tabStyle = 3
                headerAvatarDp = 34f; headerTitleSp = 18f; pagePaddingDp = 20f
                bodyFace = Typeface.create("serif", Typeface.NORMAL)
                titleFace = Typeface.create("serif", Typeface.BOLD)
                displayFace = Typeface.create("serif", Typeface.BOLD)
                labelFace = Typeface.MONOSPACE
                monoFace = Typeface.MONOSPACE
                BLACK = Typeface.create("serif", Typeface.BOLD)
                BOLD = Typeface.create("serif", Typeface.BOLD)
            }
            Skin.FOREST -> {
                radiusScale = 1.15f; shadowScale = 0.62f; borderScale = 1.0f
                avatarRound = 0.24f; markRadius = 0.22f; tabStyle = 4
                headerAvatarDp = 38f; headerTitleSp = 17f; pagePaddingDp = 18f
                bodyFace = Typeface.create("sans-serif", Typeface.NORMAL)
                titleFace = Typeface.create("serif", Typeface.BOLD)
                displayFace = Typeface.create("serif", Typeface.BOLD)
                labelFace = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
                monoFace = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
                BLACK = Typeface.create("serif", Typeface.BOLD)
                BOLD = Typeface.create("serif", Typeface.BOLD)
            }
            Skin.OCEAN -> {
                radiusScale = 1.85f; shadowScale = 0.32f; borderScale = 0.72f
                avatarRound = 0.5f; markRadius = 0.5f; tabStyle = 5
                headerAvatarDp = 40f; headerTitleSp = 17f; pagePaddingDp = 17f
                bodyFace = Typeface.create("sans-serif", Typeface.NORMAL)
                titleFace = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                displayFace = Typeface.create("sans-serif-light", Typeface.NORMAL)
                labelFace = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
                monoFace = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
                BLACK = Typeface.create("sans-serif-light", Typeface.NORMAL)
                BOLD = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            Skin.PLUM -> {
                radiusScale = 0.48f; shadowScale = 0.95f; borderScale = 1.08f
                avatarRound = 0.14f; markRadius = 0.12f; tabStyle = 6
                headerAvatarDp = 35f; headerTitleSp = 18f; pagePaddingDp = 19f
                bodyFace = Typeface.create("serif", Typeface.NORMAL)
                titleFace = Typeface.create("serif", Typeface.BOLD)
                displayFace = Typeface.create("serif", Typeface.BOLD)
                labelFace = Typeface.create("serif", Typeface.ITALIC)
                monoFace = Typeface.create("serif", Typeface.ITALIC)
                BLACK = Typeface.create("serif", Typeface.BOLD)
                BOLD = Typeface.create("serif", Typeface.BOLD)
            }
            Skin.CANDY -> {
                radiusScale = 2.8f; shadowScale = 0.12f; borderScale = 1.05f
                avatarRound = 1.0f; markRadius = 1.0f; tabStyle = 7
                headerAvatarDp = 40f; headerTitleSp = 17f; pagePaddingDp = 16f
                bodyFace = Typeface.create("sans-serif", Typeface.NORMAL)
                titleFace = Typeface.create("sans-serif-black", Typeface.NORMAL)
                displayFace = Typeface.create("sans-serif-black", Typeface.NORMAL)
                labelFace = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                monoFace = Typeface.create("sans-serif", Typeface.NORMAL)
                BLACK = Typeface.create("sans-serif-black", Typeface.NORMAL)
                BOLD = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
        }
    }

    private fun paperLight() {
        BG = 0xFFE9ECF1.toInt(); BG2 = 0xFFE9ECF1.toInt()
        SURF = 0xFFFFFFFF.toInt(); SURF2 = 0xFFDDE2E9.toInt()
        LINE = 0xFF101319.toInt(); LINE_SOFT = 0xFFC9D0DA.toInt()
        INK = 0xFF0D1015.toInt(); SUB = 0xFF5B6472.toInt()
        ACCENT = 0xFF2F52FF.toInt(); ACCENT_SOFT = 0xFFDCE2FF.toInt(); ON_ACCENT = 0xFFFFFFFF.toInt()
        POP = 0xFFD9F25A.toInt(); ON_POP = 0xFF0B0C0F.toInt()
        DANGER = 0xFFD93A20.toInt(); DANGER_SOFT = 0xFFFBE2DD.toInt()
        OUT_BG = 0xFFD9F25A.toInt(); OUT_LINE = 0xFF0D1015.toInt()
        IN_BG = 0xFFFFFFFF.toInt(); IN_LINE = 0xFF0D1015.toInt()
        SHADOW = 0xFF101319.toInt()
    }

    private fun paperDark() {
        BG = 0xFF0A0B0E.toInt(); BG2 = 0xFF0A0B0E.toInt()
        SURF = 0xFF15171C.toInt(); SURF2 = 0xFF1E2128.toInt()
        LINE = 0xFFE9EBF0.toInt(); LINE_SOFT = 0xFF2C3038.toInt()
        INK = 0xFFF3F4F7.toInt(); SUB = 0xFF9AA1AE.toInt()
        ACCENT = 0xFF6C86FF.toInt(); ACCENT_SOFT = 0xFF202A4D.toInt(); ON_ACCENT = 0xFF08090C.toInt()
        POP = 0xFFD8F24E.toInt(); ON_POP = 0xFF0B0C0F.toInt()
        DANGER = 0xFFFF7A66.toInt(); DANGER_SOFT = 0xFF3A1B16.toInt()
        OUT_BG = 0xFFD8F24E.toInt(); OUT_LINE = 0xFF0B0C0F.toInt()
        IN_BG = 0xFF15171C.toInt(); IN_LINE = 0xFFE9EBF0.toInt()
        SHADOW = 0xFFE9EBF0.toInt()
    }

    private fun mintLight() {
        BG = 0xFFE7F0EA.toInt(); BG2 = 0xFFD9EADF.toInt()
        SURF = 0xFFFBFFFC.toInt(); SURF2 = 0xFFD4E5DB.toInt()
        LINE = 0xFF123B2C.toInt(); LINE_SOFT = 0xFFBFD6CA.toInt()
        INK = 0xFF10281F.toInt(); SUB = 0xFF4F6E60.toInt()
        ACCENT = 0xFF0E8F6B.toInt(); ACCENT_SOFT = 0xFFD2F0E3.toInt(); ON_ACCENT = 0xFFFFFFFF.toInt()
        POP = 0xFFBFE86A.toInt(); ON_POP = 0xFF10281F.toInt()
        DANGER = 0xFFB3372A.toInt(); DANGER_SOFT = 0xFFF5DED8.toInt()
        OUT_BG = 0xFFBFE86A.toInt(); OUT_LINE = 0xFF123B2C.toInt()
        IN_BG = 0xFFFBFFFC.toInt(); IN_LINE = 0xFFC3D9CE.toInt()
        SHADOW = 0xFF2C5A48.toInt()
    }

    private fun mintDark() {
        BG = 0xFF08120E.toInt(); BG2 = 0xFF0B1A13.toInt()
        SURF = 0xFF0D1B15.toInt(); SURF2 = 0xFF14271E.toInt()
        LINE = 0xFFD7E9DF.toInt(); LINE_SOFT = 0xFF24372D.toInt()
        INK = 0xFFEAF4EE.toInt(); SUB = 0xFF94AFA1.toInt()
        ACCENT = 0xFF4AD3A4.toInt(); ACCENT_SOFT = 0xFF113B2C.toInt(); ON_ACCENT = 0xFF06100B.toInt()
        POP = 0xFFD6F26B.toInt(); ON_POP = 0xFF06100B.toInt()
        DANGER = 0xFFFF7A66.toInt(); DANGER_SOFT = 0xFF3A1B16.toInt()
        OUT_BG = 0xFFD6F26B.toInt(); OUT_LINE = 0xFF06100B.toInt()
        IN_BG = 0xFF0D1B15.toInt(); IN_LINE = 0xFFD7E9DF.toInt()
        SHADOW = 0xFFB7E4D0.toInt()
    }

    private fun sunsetLight() {
        BG = 0xFFF6EAE1.toInt(); BG2 = 0xFFF9DFD0.toInt()
        SURF = 0xFFFFFAF6.toInt(); SURF2 = 0xFFEED8CB.toInt()
        LINE = 0xFF3D2118.toInt(); LINE_SOFT = 0xFFDCC1B2.toInt()
        INK = 0xFF2C1710.toInt(); SUB = 0xFF7A584A.toInt()
        ACCENT = 0xFFDB4F2A.toInt(); ACCENT_SOFT = 0xFFFFD9C9.toInt(); ON_ACCENT = 0xFFFFFFFF.toInt()
        POP = 0xFFFFC24B.toInt(); ON_POP = 0xFF2B130B.toInt()
        DANGER = 0xFFB3261E.toInt(); DANGER_SOFT = 0xFFF6DAD5.toInt()
        OUT_BG = 0xFFFFC24B.toInt(); OUT_LINE = 0xFF3D2118.toInt()
        IN_BG = 0xFFFFFAF6.toInt(); IN_LINE = 0xFFDCC1B2.toInt()
        SHADOW = 0xFF4A2418.toInt()
    }

    private fun sunsetDark() {
        BG = 0xFF1A0F0A.toInt(); BG2 = 0xFF24140C.toInt()
        SURF = 0xFF26160F.toInt(); SURF2 = 0xFF332016.toInt()
        LINE = 0xFFFFD9C9.toInt(); LINE_SOFT = 0xFF4A2D20.toInt()
        INK = 0xFFFFEEE4.toInt(); SUB = 0xFFC49A85.toInt()
        ACCENT = 0xFFFF8157.toInt(); ACCENT_SOFT = 0xFF442318.toInt(); ON_ACCENT = 0xFF1A0F0A.toInt()
        POP = 0xFFFFC24B.toInt(); ON_POP = 0xFF2B130B.toInt()
        DANGER = 0xFFFF7A66.toInt(); DANGER_SOFT = 0xFF3A1B16.toInt()
        OUT_BG = 0xFFFFC24B.toInt(); OUT_LINE = 0xFF1A0F0A.toInt()
        IN_BG = 0xFF26160F.toInt(); IN_LINE = 0xFFFFD9C9.toInt()
        SHADOW = 0xFF7A4030.toInt()
    }

    private fun inkLight() {
        BG = 0xFFF1EEE6.toInt(); BG2 = 0xFFE9E4D8.toInt()
        SURF = 0xFFFFFDF6.toInt(); SURF2 = 0xFFE5E0D4.toInt()
        LINE = 0xFF121212.toInt(); LINE_SOFT = 0xFFC9C2B4.toInt()
        INK = 0xFF101010.toInt(); SUB = 0xFF676157.toInt()
        ACCENT = 0xFFB83A2A.toInt(); ACCENT_SOFT = 0xFFF1D8D2.toInt(); ON_ACCENT = 0xFFFFFFFF.toInt()
        POP = 0xFF121212.toInt(); ON_POP = 0xFFF7F3E9.toInt()
        DANGER = 0xFFB3261E.toInt(); DANGER_SOFT = 0xFFF3DDD8.toInt()
        OUT_BG = 0xFF121212.toInt(); OUT_LINE = 0xFF121212.toInt()
        IN_BG = 0xFFFFFDF6.toInt(); IN_LINE = 0xFF121212.toInt()
        SHADOW = 0xFF121212.toInt()
    }

    private fun inkDark() {
        BG = 0xFF0A0A0A.toInt(); BG2 = 0xFF121212.toInt()
        SURF = 0xFF151515.toInt(); SURF2 = 0xFF202020.toInt()
        LINE = 0xFFF2EEE3.toInt(); LINE_SOFT = 0xFF33302A.toInt()
        INK = 0xFFF5F1E8.toInt(); SUB = 0xFFA8A196.toInt()
        ACCENT = 0xFFE26A56.toInt(); ACCENT_SOFT = 0xFF3A1E19.toInt(); ON_ACCENT = 0xFF0A0A0A.toInt()
        POP = 0xFFF5F1E8.toInt(); ON_POP = 0xFF0A0A0A.toInt()
        DANGER = 0xFFFF7A66.toInt(); DANGER_SOFT = 0xFF3A1B16.toInt()
        OUT_BG = 0xFFF5F1E8.toInt(); OUT_LINE = 0xFF0A0A0A.toInt()
        IN_BG = 0xFF151515.toInt(); IN_LINE = 0xFF33302A.toInt()
        SHADOW = 0xFFF5F1E8.toInt()
    }

    private fun forestLight() {
        BG = 0xFFE7EEE1.toInt(); BG2 = 0xFFDCE8D3.toInt()
        SURF = 0xFFFBFDF7.toInt(); SURF2 = 0xFFD7E3CF.toInt()
        LINE = 0xFF1C2B1B.toInt(); LINE_SOFT = 0xFFB9C9B1.toInt()
        INK = 0xFF152015.toInt(); SUB = 0xFF576A52.toInt()
        ACCENT = 0xFF2F6B45.toInt(); ACCENT_SOFT = 0xFFD6E8D8.toInt(); ON_ACCENT = 0xFFFFFFFF.toInt()
        POP = 0xFFC9D96B.toInt(); ON_POP = 0xFF121A10.toInt()
        DANGER = 0xFFB3372A.toInt(); DANGER_SOFT = 0xFFF5DED8.toInt()
        OUT_BG = 0xFFC9D96B.toInt(); OUT_LINE = 0xFF1C2B1B.toInt()
        IN_BG = 0xFFFBFDF7.toInt(); IN_LINE = 0xFFB9C9B1.toInt()
        SHADOW = 0xFF243C26.toInt()
    }

    private fun forestDark() {
        BG = 0xFF0A120C.toInt(); BG2 = 0xFF0F1A12.toInt()
        SURF = 0xFF121E15.toInt(); SURF2 = 0xFF1C2D20.toInt()
        LINE = 0xFFDCEBDC.toInt(); LINE_SOFT = 0xFF293A2C.toInt()
        INK = 0xFFEAF4E8.toInt(); SUB = 0xFF9AB09A.toInt()
        ACCENT = 0xFF78C894.toInt(); ACCENT_SOFT = 0xFF173A24.toInt(); ON_ACCENT = 0xFF07100A.toInt()
        POP = 0xFFD6E87A.toInt(); ON_POP = 0xFF0A120C.toInt()
        DANGER = 0xFFFF7A66.toInt(); DANGER_SOFT = 0xFF3A1B16.toInt()
        OUT_BG = 0xFFD6E87A.toInt(); OUT_LINE = 0xFF07100A.toInt()
        IN_BG = 0xFF121E15.toInt(); IN_LINE = 0xFFDCEBDC.toInt()
        SHADOW = 0xFF9ACBA8.toInt()
    }

    private fun oceanLight() {
        BG = 0xFFE1EEF5.toInt(); BG2 = 0xFFD3E5F0.toInt()
        SURF = 0xFFF8FDFF.toInt(); SURF2 = 0xFFD4E5EF.toInt()
        LINE = 0xFF14313D.toInt(); LINE_SOFT = 0xFFB5CEDC.toInt()
        INK = 0xFF0D2530.toInt(); SUB = 0xFF4E6D7B.toInt()
        ACCENT = 0xFF156C8A.toInt(); ACCENT_SOFT = 0xFFD1EBF5.toInt(); ON_ACCENT = 0xFFFFFFFF.toInt()
        POP = 0xFF7ED6D0.toInt(); ON_POP = 0xFF062125.toInt()
        DANGER = 0xFFB3372A.toInt(); DANGER_SOFT = 0xFFF5DED8.toInt()
        OUT_BG = 0xFF7ED6D0.toInt(); OUT_LINE = 0xFF14313D.toInt()
        IN_BG = 0xFFF8FDFF.toInt(); IN_LINE = 0xFFB5CEDC.toInt()
        SHADOW = 0xFF2F5A6A.toInt()
    }

    private fun oceanDark() {
        BG = 0xFF071218.toInt(); BG2 = 0xFF0B1C24.toInt()
        SURF = 0xFF0E2029.toInt(); SURF2 = 0xFF17333F.toInt()
        LINE = 0xFFD9EEF5.toInt(); LINE_SOFT = 0xFF27444F.toInt()
        INK = 0xFFEAF8FC.toInt(); SUB = 0xFF94B5C2.toInt()
        ACCENT = 0xFF61C8E8.toInt(); ACCENT_SOFT = 0xFF103642.toInt(); ON_ACCENT = 0xFF061218.toInt()
        POP = 0xFF9AF0E8.toInt(); ON_POP = 0xFF06171A.toInt()
        DANGER = 0xFFFF7A66.toInt(); DANGER_SOFT = 0xFF3A1B16.toInt()
        OUT_BG = 0xFF9AF0E8.toInt(); OUT_LINE = 0xFF061218.toInt()
        IN_BG = 0xFF0E2029.toInt(); IN_LINE = 0xFFD9EEF5.toInt()
        SHADOW = 0xFF8FD3E2.toInt()
    }

    private fun plumLight() {
        BG = 0xFFF3E7EE.toInt(); BG2 = 0xFFEAD7E2.toInt()
        SURF = 0xFFFFF9FC.toInt(); SURF2 = 0xFFE7D5DF.toInt()
        LINE = 0xFF3B1B2B.toInt(); LINE_SOFT = 0xFFD5BECB.toInt()
        INK = 0xFF28121E.toInt(); SUB = 0xFF755566.toInt()
        ACCENT = 0xFF8B3A62.toInt(); ACCENT_SOFT = 0xFFF1D6E2.toInt(); ON_ACCENT = 0xFFFFFFFF.toInt()
        POP = 0xFFE7B4C9.toInt(); ON_POP = 0xFF2B1020.toInt()
        DANGER = 0xFFB3263A.toInt(); DANGER_SOFT = 0xFFF6D8DD.toInt()
        OUT_BG = 0xFFE7B4C9.toInt(); OUT_LINE = 0xFF3B1B2B.toInt()
        IN_BG = 0xFFFFF9FC.toInt(); IN_LINE = 0xFFD5BECB.toInt()
        SHADOW = 0xFF5A2C40.toInt()
    }

    private fun plumDark() {
        BG = 0xFF140B10.toInt(); BG2 = 0xFF1D1017.toInt()
        SURF = 0xFF24141D.toInt(); SURF2 = 0xFF33202B.toInt()
        LINE = 0xFFF3E1E8.toInt(); LINE_SOFT = 0xFF452C38.toInt()
        INK = 0xFFF9ECF2.toInt(); SUB = 0xFFC0A0AE.toInt()
        ACCENT = 0xFFE58AB0.toInt(); ACCENT_SOFT = 0xFF44202F.toInt(); ON_ACCENT = 0xFF140B10.toInt()
        POP = 0xFFF2C0D2.toInt(); ON_POP = 0xFF2B1020.toInt()
        DANGER = 0xFFFF7A8A.toInt(); DANGER_SOFT = 0xFF3A1B22.toInt()
        OUT_BG = 0xFFF2C0D2.toInt(); OUT_LINE = 0xFF140B10.toInt()
        IN_BG = 0xFF24141D.toInt(); IN_LINE = 0xFFF3E1E8.toInt()
        SHADOW = 0xFFC28AA2.toInt()
    }

    private fun candyLight() {
        BG = 0xFFFDEBF1.toInt(); BG2 = 0xFFF9DCE6.toInt()
        SURF = 0xFFFFFFFF.toInt(); SURF2 = 0xFFF6DCE5.toInt()
        LINE = 0xFF3A1422.toInt(); LINE_SOFT = 0xFFE8C2D1.toInt()
        INK = 0xFF2B0F1A.toInt(); SUB = 0xFF8A5B6D.toInt()
        ACCENT = 0xFFE0527D.toInt(); ACCENT_SOFT = 0xFFFFD8E5.toInt(); ON_ACCENT = 0xFFFFFFFF.toInt()
        POP = 0xFFF7D45C.toInt(); ON_POP = 0xFF2B1608.toInt()
        DANGER = 0xFFC22F45.toInt(); DANGER_SOFT = 0xFFFFDDE2.toInt()
        OUT_BG = 0xFFF7D45C.toInt(); OUT_LINE = 0xFF3A1422.toInt()
        IN_BG = 0xFFFFFFFF.toInt(); IN_LINE = 0xFFE8C2D1.toInt()
        SHADOW = 0xFF6A2B42.toInt()
    }

    private fun candyDark() {
        BG = 0xFF160B10.toInt(); BG2 = 0xFF211019.toInt()
        SURF = 0xFF26141D.toInt(); SURF2 = 0xFF37202C.toInt()
        LINE = 0xFFFFE3EE.toInt(); LINE_SOFT = 0xFF4A2A39.toInt()
        INK = 0xFFFFEEF5.toInt(); SUB = 0xFFD0A3B6.toInt()
        ACCENT = 0xFFFF86A8.toInt(); ACCENT_SOFT = 0xFF4A1E30.toInt(); ON_ACCENT = 0xFF160B10.toInt()
        POP = 0xFFFFD86B.toInt(); ON_POP = 0xFF2B1608.toInt()
        DANGER = 0xFFFF7A8A.toInt(); DANGER_SOFT = 0xFF3A1B22.toInt()
        OUT_BG = 0xFFFFD86B.toInt(); OUT_LINE = 0xFF160B10.toInt()
        IN_BG = 0xFF26141D.toInt(); IN_LINE = 0xFFFFE3EE.toInt()
        SHADOW = 0xFFD18AA5.toInt()
    }

    @JvmStatic
    fun load(c: Context) {
        val sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        autoDark = sp.getBoolean(KEY_AUTO_DARK, false)
        autoDarkStart = sp.getInt(KEY_DARK_START, 21 * 60)
        autoDarkEnd = sp.getInt(KEY_DARK_END, 7 * 60)
        autoBrightness = sp.getBoolean(KEY_AUTO_BRIGHT, false)
        eyeStrength = sp.getInt(KEY_EYE, 0).coerceIn(0, 100)
        val manualDark = "dark" == sp.getString("theme", "light")
        // 自动深色开启时，明暗由时间段决定；手动开关仍保留，关掉自动后继续用它。
        dark = if (autoDark) inNight(autoDarkStart, autoDarkEnd, nowMinute()) else manualDark
        skin = Skin.of(sp.getString(KEY_SKIN, Skin.PAPER.key))
        refresh()
    }

    /** 当前是否处于夜间时段；支持跨午夜，例如 21:00–07:00。 */
    @JvmStatic
    fun inNight(startMinute: Int, endMinute: Int, nowMinute: Int): Boolean {
        val s = startMinute.coerceIn(0, 1439)
        val e = endMinute.coerceIn(0, 1439)
        if (s == e) return false
        return if (s < e) nowMinute in s until e else nowMinute >= s || nowMinute < e
    }

    @JvmStatic
    fun nowMinute(): Int {
        val cal = java.util.Calendar.getInstance()
        return cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
    }

    /** 跨过夜间/白天边界时，已打开的页面也能自动换主题；返回是否真的切换了。 */
    @JvmStatic
    fun syncAutoDark(c: Context): Boolean {
        if (!autoDark) return false
        val want = inNight(autoDarkStart, autoDarkEnd, nowMinute())
        if (want == dark) return false
        dark = want
        refresh()
        return true
    }

    @JvmStatic
    fun save(c: Context, isDark: Boolean) {
        dark = isDark
        // 用户手动切换明暗，说明这次要自己决定；关掉自动，避免下一次加载又被时间段覆盖。
        autoDark = false
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("theme", if (isDark) "dark" else "light")
            .putBoolean(KEY_AUTO_DARK, false).apply()
        refresh()
    }

    @JvmStatic
    fun setAutoDark(c: Context, on: Boolean, start: Int = autoDarkStart, end: Int = autoDarkEnd) {
        autoDark = on
        autoDarkStart = start.coerceIn(0, 1439)
        autoDarkEnd = end.coerceIn(0, 1439)
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_AUTO_DARK, on)
            .putInt(KEY_DARK_START, autoDarkStart)
            .putInt(KEY_DARK_END, autoDarkEnd).apply()
        if (on) {
            dark = inNight(autoDarkStart, autoDarkEnd, nowMinute())
            refresh()
        }
    }

    @JvmStatic
    fun setEye(c: Context, strength: Int) {
        eyeStrength = strength.coerceIn(0, 100)
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_EYE, eyeStrength).apply()
    }

    @JvmStatic
    fun setAutoBrightness(c: Context, on: Boolean) {
        autoBrightness = on
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_AUTO_BRIGHT, on).apply()
    }

    @JvmStatic
    fun saveSkin(c: Context, s: Skin) {
        skin = s
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SKIN, s.key).apply()
        refresh()
    }

    /** 用某套皮肤实际构建视图，构建完恢复当前皮肤；预览里看到的就是真实控件。 */
    inline fun <T> withSkin(s: Skin, block: () -> T): T {
        val oldSkin = skin
        val oldDark = dark
        skin = s
        refresh()
        return try {
            block()
        } finally {
            skin = oldSkin
            dark = oldDark
            refresh()
        }
    }

    @JvmStatic
    fun defaultBubble(): BubbleStyle = skin.defaultBubble

    @JvmStatic
    fun bubbleFor(key: String?): BubbleStyle {
        val k = key?.trim().orEmpty()
        if (k.isEmpty()) return defaultBubble()
        for (b in BubbleStyle.values()) if (b.key == k) return b
        return defaultBubble()
    }

    @JvmStatic
    fun dp(c: Context, v: Float): Int = Math.round(v * c.resources.displayMetrics.density)

    @JvmStatic
    fun alpha(color: Int, a: Float): Int {
        val al = Math.round(Color.alpha(color) * maxOf(0f, minOf(1f, a)))
        return (color and 0x00FFFFFF) or (al shl 24)
    }

    /** 纯色圆角 */
    @JvmStatic
    fun round(color: Int, c: Context, radiusDp: Float): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadius = dp(c, radiusDp * radiusScale).toFloat()
        return d
    }

    /** 描边圆角（硬边框） */
    @JvmStatic
    fun stroke(fill: Int, c: Context, radiusDp: Float, line: Int, widthDp: Float): GradientDrawable {
        val d = round(fill, c, radiusDp)
        d.setStroke(maxOf(1, dp(c, widthDp * borderScale)), line)
        return d
    }

    /** 面板：底色 + 边框 + 投影；八套皮肤的圆角/边框/投影倍率在这里统一生效 */
    @JvmStatic
    fun panel(c: Context, fill: Int, line: Int, radiusDp: Float, strokeDp: Float, offsetDp: Float): Drawable {
        return HardBg(
            c, fill, line,
            radiusDp * radiusScale,
            strokeDp * borderScale,
            offsetDp * shadowScale,
            SHADOW
        )
    }

    /** 页面底色：八套皮肤有各自的轻微渐变，不是简单换一张纯色 */
    @JvmStatic
    fun canvas(): Drawable {
        if (BG == BG2) return ColorDrawable(BG)
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(BG, BG2))
    }

    /** 统一窗口外观：透明状态栏 + 深色图标 + 底色铺满 */
    @JvmStatic
    fun window(a: android.app.Activity) {
        val w = a.window
        w.setBackgroundDrawable(ColorDrawable(BG))
        w.setWindowAnimations(0)
        w.statusBarColor = Color.TRANSPARENT
        w.navigationBarColor = BG
        val v = w.decorView
        var flags = android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        if (!dark) {
            flags = flags or android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        v.systemUiVisibility = flags
        applyEye(a)
        AutoBrightness.attach(a)
    }

    /**
     * 护眼蒙层：在整棵视图之上叠一层很淡的暖色，浅色/深色皮肤都生效，且不拦截触摸。
     * 强度用百分比，0 为关闭；不改系统色温权限，避免需要 WRITE_SETTINGS。
     */
    @JvmStatic
    fun applyEye(a: android.app.Activity) {
        try {
            val overlay = a.window.decorView.overlay
            overlay.clear()
            val s = eyeStrength.coerceIn(0, 100)
            if (s <= 0) return
            val alpha = (s / 100f * 0.36f * 255).toInt().coerceIn(0, 120)
            overlay.add(ColorDrawable(Color.argb(alpha, 255, 188, 96)))
        } catch (_: Throwable) {
        }
    }

    /** 描边 + 实心投影的小标签 */
    @JvmStatic
    fun tag(c: Context, fill: Int, radiusDp: Float): Drawable =
        panel(c, fill, LINE, radiusDp, 1.2f, 2f)

    @JvmStatic
    fun panel(c: Context): Drawable = panel(c, SURF, LINE, 16f, 1.4f, 3f)

    class HardBg(
        c: Context,
        fillColor: Int,
        lineColor: Int,
        radiusDp: Float,
        strokeDp: Float,
        offsetDp: Float,
        shadowColor: Int = Theme.SHADOW
    ) : Drawable() {
        private val shadow = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        private val radius: Float
        private val offset: Float
        private val strokePx: Float

        init {
            radius = dp(c, radiusDp).toFloat()
            offset = dp(c, offsetDp).toFloat()
            strokePx = maxOf(1f, dp(c, strokeDp).toFloat())
            shadow.color = shadowColor
            shadow.style = Paint.Style.FILL
            fill.color = fillColor
            fill.style = Paint.Style.FILL
            edge.color = lineColor
            edge.style = Paint.Style.STROKE
            edge.strokeWidth = strokePx
            if (strokeDp <= 0.01f) edge.alpha = 0
        }

        override fun draw(canvas: Canvas) {
            val pad = strokePx / 2f
            r.set(
                pad,
                pad,
                bounds.width() - pad - offset,
                bounds.height() - pad - offset
            )
            if (offset > 0.3f && shadow.alpha > 0) {
                canvas.drawRoundRect(
                    r.left + offset, r.top + offset, r.right + offset, r.bottom + offset,
                    radius, radius, shadow
                )
            }
            canvas.drawRoundRect(r, radius, radius, fill)
            if (edge.alpha > 0) canvas.drawRoundRect(r, radius, radius, edge)
        }

        override fun setAlpha(a: Int) {
            fill.alpha = a
            edge.alpha = a
            shadow.alpha = a
        }

        override fun setColorFilter(cf: android.graphics.ColorFilter?) {
            fill.colorFilter = cf
            edge.colorFilter = cf
            shadow.colorFilter = cf
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = android.graphics.PixelFormat.OPAQUE
    }
}
