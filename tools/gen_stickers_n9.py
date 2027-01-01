# 2.7.11 第 9 批贴纸：50 组心情/生活/节日/运动，静态 PNG + 动态 WebP。
from pathlib import Path
import math, sys

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
import gen_stickers_n5 as base  # noqa: E402
from PIL import Image

OUT = ROOT / "app/src/main/assets/stickers"
OUT.mkdir(parents=True, exist_ok=True)

ITEMS = [
    ("xingfu", "🥰", "幸福"),
    ("bixin", "🫰", "比心"),
    ("jixu2", "💪", "继续加油"),
    ("xiwang", "🌟", "有希望"),
    ("pingjing", "🧘", "平静"),
    ("fennu", "😡", "愤怒"),
    ("weiqu", "🥺", "委屈"),
    ("jingya", "😲", "惊呀"),
    ("haixiu", "😳", "害羞"),
    ("sikao", "🤔", "思考"),
    ("wuyu2", "🙄", "无语"),
    ("kun", "😴", "困"),
    ("tangping", "🛋️", "躺平"),
    ("jiaban", "🌙", "加班"),
    ("fangjia", "🏖️", "放假"),
    ("lvxing", "✈️", "旅行"),
    ("chuzuche", "🚕", "打车"),
    ("ditie", "🚇", "地铁"),
    ("gaotie", "🚄", "高铁"),
    ("qiche", "🚗", "开车"),
    ("shengqi2", "😤", "气鼓鼓"),
    ("haha", "🤣", "哈哈"),
    ("hehe", "😏", "呵呵"),
    ("zan2", "👍", "赞"),
    ("bucuo", "👏", "不错"),
    ("haode2", "👌", "好哒"),
    ("shoudao2", "✅", "收到"),
    ("mingbai2", "💡", "明白"),
    ("wen", "❓", "问一下"),
    ("deng", "⏳", "等一下"),
    ("lai", "🙋", "我来了"),
    ("zou", "👋", "走了"),
    ("shuijiao2", "🌙", "睡了"),
    ("zaoan", "🌅", "早安"),
    ("wanan2", "🌃", "晚安"),
    ("chifan2", "🍚", "吃饭"),
    ("heshui3", "💧", "喝水"),
    ("kafei", "☕", "咖啡"),
    ("naicha", "🧋", "奶茶"),
    ("dangao", "🍰", "蛋糕"),
    ("shuiguo", "🍓", "水果"),
    ("huoguo", "🍲", "火锅"),
    ("shengri2", "🎂", "生日快乐"),
    ("xinnian2", "🧧", "新年好"),
    ("zhongqiu2", "🥮", "中秋"),
    ("shengdan2", "🎄", "圣诞"),
    ("qingren2", "💘", "情人节"),
    ("bisai", "🏆", "比赛"),
    ("yundong", "🏃", "运动"),
    ("yinyue2", "🎵", "听歌"),
    ("youxi2", "🎮", "游戏"),
    ("kanju", "🎬", "看剧"),
    ("shopping", "🛒", "购物"),
]

STYLES = ["o", "b", "p"]


def animate(still, path):
    frames = []
    for i in range(8):
        t = i / 8 * math.tau
        ang = math.sin(t) * 3.0
        scale = 1.0 + 0.04 * math.sin(t * 2)
        bob = math.sin(t) * 5
        fr = still.rotate(ang, resample=Image.Resampling.BICUBIC, center=(110, 110))
        nw = int(fr.width * scale)
        nh = int(fr.height * scale)
        fr = fr.resize((nw, nh), Image.Resampling.LANCZOS)
        layer = Image.new("RGBA", (220, 220), (0, 0, 0, 0))
        layer.alpha_composite(fr, ((220 - nw) // 2, int((220 - nh) // 2 + bob)))
        frames.append(layer)
    frames[0].save(path, "WEBP", save_all=True, append_images=frames[1:],
                   duration=110, loop=0, quality=70, method=4)


def make(key, glyph, style):
    png = OUT / f"n9-{key}.png"
    webp = OUT / f"anim-n9-{key}.webp"
    if png.exists() and webp.exists():
        return 0
    still = base.render(glyph, style, size=512)
    if still is None:
        return 0
    still = still.resize((220, 220), Image.Resampling.LANCZOS)
    still.save(png, "PNG", optimize=True)
    animate(still, webp)
    return 1


if __name__ == "__main__":
    made = 0
    for i, (key, glyph, _name) in enumerate(ITEMS):
        made += make(key, glyph, STYLES[i % len(STYLES)])
    print("generated", made, "pairs", len(ITEMS))
