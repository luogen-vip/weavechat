# 生成 2.7.2 新增贴纸：透明背景、白色描边/圆牌/轻贴纸三种样式，静态 PNG + 动态 WebP。
# 依赖 Pillow 和系统 NotoColorEmoji；输出到 app/src/main/assets/stickers。
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont, ImageFilter
import math, re

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "app/src/main/assets/stickers"
OUT.mkdir(parents=True, exist_ok=True)
FONT = "/usr/share/fonts/truetype/noto/NotoColorEmoji.ttf"
EMOJI = [
("grin","😀"),("smile","😄"),("laugh","😆"),("joy","😂"),("blush","😊"),("innocent","😇"),
("wink","😉"),("relaxed","😌"),("heart-eyes","😍"),("kiss","😘"),("yum","😋"),("silly","😜"),
("nerd","🤓"),("cool","😎"),("smirk","😏"),("unamused","😒"),("pensive","😔"),("worried","😟"),
("confused","😕"),("sad","🙁"),("persevere","😣"),("cry","😭"),("angry","😠"),("rage","😡"),
("explode","🤯"),("flushed","😳"),("hot","🥵"),("cold","🥶"),("scream","😱"),("fear","😨"),
("hug","🤗"),("think","🤔"),("shush","🤫"),("lying","🤥"),("neutral","😐"),("expressionless","😑"),
("grimace","😬"),("hushed","😯"),("open-mouth","😮"),("astonished","😲"),("sleep","😴"),("drool","🤤"),
("sleepy","😪"),("dizzy","😵"),("nausea","🤢"),("vomit","🤮"),("sneeze","🤧"),("sick","🤒"),
("hurt","🤕"),("cowboy","🤠"),("party-face","🥳"),("smiling-tears","🥲"),("star-struck","🤩"),("zipper","🤐"),
("dog","🐶"),("cat","🐱"),("mouse","🐭"),("hamster","🐹"),("rabbit","🐰"),("fox","🦊"),
("bear","🐻"),("panda","🐼"),("koala","🐨"),("tiger","🐯"),("lion","🦁"),("cow","🐮"),
("pig","🐷"),("frog","🐸"),("monkey","🐵"),("see-no-evil","🙈"),("hear-no-evil","🙉"),("speak-no-evil","🙊"),
("chick","🐤"),("penguin","🐧"),("bird","🐦"),("duck","🦆"),("eagle","🦅"),("owl","🦉"),
("bat","🦇"),("wolf","🐺"),("boar","🐗"),("horse","🐴"),("unicorn","🦄"),("bee","🐝"),
("butterfly","🦋"),("snail","🐌"),("ladybug","🐞"),("ant","🐜"),("spider","🕷"),("scorpion","🦂"),
("turtle","🐢"),("snake","🐍"),("lizard","🦎"),("trex","🦖"),("sauropod","🦕"),("octopus","🐙"),
("squid","🦑"),("shrimp","🦐"),("lobster","🦞"),("crab","🦀"),("blowfish","🐡"),("fish","🐟"),
("dolphin","🐬"),("whale","🐳"),("shark","🦈"),("crocodile","🐊"),("leopard","🐆"),("zebra","🦓"),
("gorilla","🦍"),("orangutan","🦧"),("elephant","🐘"),("hippo","🦛"),("rhino","🦏"),("camel","🐫"),
("giraffe","🦒"),("kangaroo","🦘"),("ox","🐂"),("goat","🐐"),("deer","🦌"),("poodle","🐩"),
("guide-dog","🦮"),("chicken","🐓"),("turkey","🦃"),("peacock","🦚"),("parrot","🦜"),("swan","🦢"),
("flamingo","🦩"),("dove","🕊"),("raccoon","🦝"),("skunk","🦨"),("badger","🦡"),("otter","🦦"),
("sloth","🦥"),("chipmunk","🐿"),("apple","🍎"),("pear","🍐"),("orange","🍊"),("lemon","🍋"),
("banana","🍌"),("watermelon","🍉"),("grapes","🍇"),("strawberry","🍓"),("blueberry","🫐"),("melon","🍈"),
("cherry","🍒"),("peach","🍑"),("mango","🥭"),("pineapple","🍍"),("coconut","🥥"),("kiwi","🥝"),
("tomato","🍅"),("eggplant","🍆"),("avocado","🥑"),("broccoli","🥦"),("cucumber","🥒"),("pepper","🌶"),
("corn","🌽"),("carrot","🥕"),("garlic","🧄"),("onion","🧅"),("potato","🥔"),("croissant","🥐"),
("bagel","🥯"),("bread","🍞"),("baguette","🥖"),("pretzel","🥨"),("cheese","🧀"),("egg","🥚"),
("pancake","🥞"),("waffle","🧇"),("bacon","🥓"),("steak","🥩"),("poultry","🍗"),("burger","🍔"),
("fries","🍟"),("pizza","🍕"),("sandwich","🥪"),("taco","🌮"),("burrito","🌯"),("salad","🥗"),
("spaghetti","🍝"),("ramen","🍜"),("stew","🍲"),("curry","🍛"),("sushi","🍣"),("bento","🍱"),
("dumpling","🥟"),("oyster","🦪"),("fried-shrimp","🍤"),("rice-ball","🍙"),("cooked-rice","🍚"),("dango","🍡"),
("icecream","🍦"),("cake","🎂"),("cupcake","🧁"),("pie","🥧"),("honey","🍯"),("cookie","🍪"),
("donut","🍩"),("candy","🍬"),("lollipop","🍭"),("chocolate","🍫"),("popcorn","🍿"),("milk","🥛"),
("tea","🍵"),("coffee","☕"),("bubble-tea","🧋"),("juice","🧃"),("beer","🍺"),("cheers","🍻"),
("wine","🍷"),("cocktail","🍸"),("sun","☀️"),("cloud","☁️"),("rain","🌧"),("thunder","⛈"),
("snow","❄️"),("snowman","⛄"),("wind","🌬"),("tornado","🌪"),("fog","🌫"),("rainbow","🌈"),
("umbrella","☂️"),("droplet","💧"),("wave","🌊"),("fire","🔥"),("sparkle","✨"),("star","⭐"),
("moon","🌙"),("comet","☄️"),("balloon","🎈"),("confetti","🎉"),("gift","🎁"),("ribbon","🎀"),
("camera","📷"),("palette","🎨"),("gamepad","🎮"),("dice","🎲"),("puzzle","🧩"),("teddy","🧸"),
("pinata","🪅"),("disco-ball","🪩"),("magic-wand","🪄"),("ticket","🎫"),("trophy","🏆"),("medal","🥇"),
("soccer","⚽"),("basketball","🏀"),("football","🏈"),("tennis","🎾"),("volleyball","🏐"),("baseball","⚾"),
("guitar","🎸"),("headphones","🎧"),("rocket","🚀"),("bicycle","🚲"),("car","🚗"),("taxi","🚕"),
("bus","🚌"),("train","🚆"),("airplane","✈️"),("ship","🚢"),("anchor","⚓"),("clock","⏰"),
("bulb","💡"),("key","🔑"),("lock","🔒"),("bell","🔔"),("book","📚"),("pencil","✏️")
]

# 去重，最多 144 个（120 个基础 + 24 个同义不同样式）
seen=set(); base=[]
for key,glyph in EMOJI:
    if key in seen: continue
    seen.add(key); base.append((key,glyph))
base=base[:120]
styles=[("o","描边"),("b","圆牌"),("p","贴纸")]

def render(glyph, style, size=512):
    f=ImageFont.truetype(FONT, 109)
    tmp=Image.new("RGBA",(180,180),(0,0,0,0))
    d=ImageDraw.Draw(tmp)
    d.text((28,28), glyph, font=f, embedded_color=True)
    bb=tmp.getbbox()
    if not bb: return None
    tmp=tmp.crop(bb)
    target=340 if style=="b" else 390
    w,h=tmp.size
    sc=min(target/w,target/h)
    tmp=tmp.resize((max(1,int(w*sc)),max(1,int(h*sc))),Image.Resampling.LANCZOS)
    canvas=Image.new("RGBA",(size,size),(0,0,0,0))
    # 阴影
    sh=Image.new("RGBA",(size,size),(0,0,0,0))
    mask=tmp.split()[-1]
    sh.paste((40,35,30,80),(0,0),mask)
    sh=sh.filter(ImageFilter.GaussianBlur(14))
    canvas.alpha_composite(sh,(0,10))
    if style=="b":
        bg=Image.new("RGBA",(size,size),(0,0,0,0))
        dd=ImageDraw.Draw(bg)
        pad=40
        dd.rounded_rectangle((pad,pad,size-pad,size-pad),radius=96,fill=(255,250,244,255),outline=(255,255,255,255),width=10)
        canvas.alpha_composite(bg)
    # 白色描边
    outline=Image.new("RGBA",tmp.size,(0,0,0,0))
    outline.paste((255,255,255,255),(0,0),mask)
    outline=outline.filter(ImageFilter.MaxFilter(17 if style!="b" else 13))
    x=(size-outline.width)//2; y=(size-outline.height)//2
    canvas.alpha_composite(outline,(x,y))
    canvas.alpha_composite(tmp,(x,y))
    return canvas

def animated(still, path):
    frames=[]
    for i in range(10):
        t=i/10*math.tau
        ang=math.sin(t)*4.5
        scale=1.0+0.035*math.sin(t*2)
        bob=math.sin(t)*10
        fr=still.rotate(ang,resample=Image.Resampling.BICUBIC,center=(256,256))
        nw=int(fr.width*scale); nh=int(fr.height*scale)
        fr=fr.resize((nw,nh),Image.Resampling.LANCZOS)
        layer=Image.new("RGBA",(512,512),(0,0,0,0))
        layer.alpha_composite(fr,((512-nw)//2,int((512-nh)//2+bob)))
        frames.append(layer.resize((384,384), Image.Resampling.LANCZOS).convert("RGBA"))
    frames[0].save(path,"WEBP",save_all=True,append_images=frames[1:],duration=100,loop=0,quality=68,method=4)

entries=[]
for i,(key,glyph) in enumerate(base):
    st,lab=styles[i%3]
    entries.append((f"{key}-{st}",glyph,lab))
for i,(key,glyph) in enumerate(base[:24]):
    used=styles[i%3][0]
    st,lab=next((s for s in styles if s[0]!=used),styles[(i+1)%3])
    entries.append((f"{key}-{st}2",glyph,lab+"·变体"))

def make_one(args):
    key, glyph, style = args
    png = OUT/f"st-n5-{key}.png"
    webp = OUT/f"anim-st-n5-{key}.webp"
    if png.exists() and webp.exists() and webp.stat().st_size > 80000:
        return 0
    still = render(glyph, style)
    if still is None:
        return 0
    still.save(png, "PNG", optimize=True)
    animated(still, webp)
    return 1

if __name__ == "__main__":
    tasks = [(key, glyph, key.split("-")[-1][:1]) for key, glyph, lab in entries]
    from multiprocessing import Pool
    with Pool(8) as pool:
        made = sum(pool.map(make_one, tasks))
    print("generated", made, "pairs", len(entries))
