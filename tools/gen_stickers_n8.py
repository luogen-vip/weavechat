# 2.7.10 第 8 批贴纸：60 组日常/心情/节日/状态，静态 PNG + 动态 WebP 各一套。
# 复用 2.7.2 的绘制函数，保证和现有贴纸同一套透明底、描边、阴影风格。
from pathlib import Path
from PIL import Image
import math, sys

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
import gen_stickers_n5 as base  # noqa: E402

OUT = ROOT / "app/src/main/assets/stickers"
OUT.mkdir(parents=True, exist_ok=True)

ITEMS = [
    ("zao", "☀️", "早"),
    ("shuijiao", "😴", "睡觉"),
    ("qichuang", "⏰", "起床"),
    ("shangban", "💼", "上班"),
    ("xiaban", "🏃", "下班"),
    ("kaikai", "📅", "开会"),
    ("xuexi", "📚", "学习"),
    ("gongzuo", "💻", "工作"),
    ("wanshanghao", "🌃", "晚上好"),
    ("wanan", "🌙", "晚安"),
    ("zhoumo", "🎉", "周末"),
    ("shengri", "🎂", "生日快乐"),
    ("xinnian", "🧧", "新年快乐"),
    ("zhongqiu", "🥮", "中秋快乐"),
    ("guoqing", "🎆", "国庆快乐"),
    ("shengdan", "🎄", "圣诞快乐"),
    ("qingren", "💘", "情人节"),
    ("kaixin", "😄", "开心"),
    ("nanguo", "😢", "难过"),
    ("shengqi", "😠", "生气"),
    ("wuyu", "😑", "无语"),
    ("zhenjing", "😱", "震惊"),
    ("yiwen", "❓", "疑问"),
    ("bishi", "😒", "鄙视"),
    ("tiaopi", "😜", "调皮"),
    ("keai", "🥰", "可爱"),
    ("shuai", "😎", "帅"),
    ("meng", "🐣", "萌"),
    ("jixu", "➡️", "继续"),
    ("tingzhi", "⏹️", "停止"),
    ("kaishi", "▶️", "开始"),
    ("jieshu", "🏁", "结束"),
    ("chenggong", "🎯", "成功"),
    ("shibai", "💥", "失败"),
    ("shengli", "✌️", "胜利"),
    ("hezuo", "🤝", "合作"),
    ("tuanjie", "🫂", "团结"),
    ("wenhou", "👋", "问候"),
    ("zhufu", "🎊", "祝福"),
    ("ganxie", "🙏", "感谢"),
    ("baoquan", "🙇", "抱歉"),
    ("meishi", "👌", "没事"),
    ("fangxin", "🫶", "放心"),
    ("yiding", "💯", "一定"),
    ("shoudao", "📬", "收到"),
    ("mingbai", "💡", "明白"),
    ("zhidao", "👀", "知道"),
    ("buhaoyisi", "😅", "不好意思"),
    ("xinkule", "💦", "辛苦了"),
    ("lidou", "🔥", "厉害"),
    ("bang", "👍", "棒"),
    ("jiayou", "💪", "加油"),
    ("dengni", "⏳", "等你"),
    ("huilai", "🔙", "回来"),
    ("chumen", "🚪", "出门"),
    ("zhuyi", "⚠️", "注意"),
    ("anquan", "🛡️", "安全"),
    ("jiankang", "🍀", "健康"),
    ("pingan", "🕊️", "平安"),
    ("haoyun2", "🍀", "好运"),
    ("facai", "💰", "发财"),
    ("shengqian", "💸", "省钱"),
    ("maimai", "🛒", "买买买"),
    ("chifan", "🍚", "吃饭"),
    ("heshui2", "💧", "喝水"),
    ("mang", "🤔", "忙"),
    ("xianzou2", "👋", "先走"),
    ("zaijian2", "🙋", "再见"),
    ("xiangni2", "💭", "想你"),
    ("baobao", "🤗", "抱抱"),
]

STYLES = ["o", "b", "p"]


def animate(still, path):
    frames = []
    for i in range(8):
        t = i / 8 * math.tau
        ang = math.sin(t) * 3.2
        scale = 1.0 + 0.035 * math.sin(t * 2)
        bob = math.sin(t) * 6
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
    png = OUT / f"n8-{key}.png"
    webp = OUT / f"anim-n8-{key}.webp"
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
