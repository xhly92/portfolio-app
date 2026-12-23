#!/usr/bin/env python3
"""组合罗盘 · 应用图标成品与 Android 启动图标资源生成脚本。"""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont, ImageFilter
import numpy as np

ROOT = Path(__file__).resolve().parent
SRC = ROOT / "candidates" / "B.png"          # 1536 原始主图（P + 环形资产配置图 + 上升箭头）
OUT_1024 = ROOT / "组合罗盘-图标-1024.png"
OUT_ROUND = ROOT / "组合罗盘-图标-圆角1024.png"
OUT_PREVIEW = ROOT / "组合罗盘-图标-预览.png"
AND = ROOT / "android-res"

FONT_CN_BOLD = "C:/Windows/Fonts/msyhbd.ttc"
FONT_CN = "C:/Windows/Fonts/msyh.ttc"
FONT_EN = "C:/Windows/Fonts/segoeuib.ttf"

NAVY_DARK = "#0B1020"
BLUE = "#2563EB"
SKY = "#60A5FA"
AMBER = "#F59E0B"
INK = "#111827"
GREY = "#6B7280"


def rounded_mask(size: int, ratio=0.22) -> Image.Image:
    m = Image.new("L", (size, size), 0)
    ImageDraw.Draw(m).rounded_rectangle((0, 0, size - 1, size - 1), radius=round(size * ratio), fill=255)
    return m


def circle_mask(size: int) -> Image.Image:
    m = Image.new("L", (size, size), 0)
    ImageDraw.Draw(m).ellipse((0, 0, size - 1, size - 1), fill=255)
    return m


def build_adaptive_foreground(master: Image.Image, canvas=432, target=254) -> Image.Image:
    """自适应前景：取主图内圈（去掉烘焙的外框），缩到安全区，四周用同色暗海军蓝渐变羽化。"""
    inner = master.crop((72, 72, 952, 952))  # 1024 的中间 86%，去掉原图外缘亮边
    # 背景底色取自原图边缘平均色
    arr = np.array(master.resize((canvas, canvas), Image.LANCZOS))
    edge = np.concatenate([arr[:2].reshape(-1, 3), arr[-2:].reshape(-1, 3),
                           arr[:, :2].reshape(-1, 3), arr[:, -2:].reshape(-1, 3)])
    base_col = edge.mean(axis=0)
    y, x = np.mgrid[0:canvas, 0:canvas]
    r = np.sqrt((x - canvas / 2) ** 2 + (y - canvas / 2) ** 2) / (canvas / 2)
    g = np.clip(1 - r, 0, 1)[..., None]
    glow = np.array([26, 40, 72], dtype=float)
    bg = (base_col[None, None, :] * (1 - g * 0.35) + glow[None, None, :] * (g * 0.35)).astype(np.uint8)
    canvas_img = Image.fromarray(bg).convert("RGBA")

    fg = inner.resize((target, target), Image.LANCZOS).convert("RGBA")
    fm = Image.new("L", (target, target), 0)
    ImageDraw.Draw(fm).rounded_rectangle((0, 0, target - 1, target - 1), radius=28, fill=255)
    fm = fm.filter(ImageFilter.GaussianBlur(9))
    fg.putalpha(fm)
    canvas_img.alpha_composite(fg, ((canvas - target) // 2, (canvas - target) // 2))
    return canvas_img


def main():
    master = Image.open(SRC).convert("RGB").resize((1024, 1024), Image.LANCZOS)
    master.save(OUT_1024, optimize=True)

    # 圆角透明 1024
    r = master.convert("RGBA")
    r.putalpha(rounded_mask(1024))
    r.save(OUT_ROUND, optimize=True)

    # ---------------- Android 启动图标 ----------------
    densities = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
    for name, px in densities.items():
        d = AND / f"mipmap-{name}"
        d.mkdir(parents=True, exist_ok=True)
        icon = master.resize((px, px), Image.LANCZOS).convert("RGBA")
        sq = icon.copy(); sq.putalpha(rounded_mask(px))
        sq.save(d / "ic_launcher.png", optimize=True)
        rd = icon.copy(); rd.putalpha(circle_mask(px))
        rd.save(d / "ic_launcher_round.png", optimize=True)

    ad = AND / "drawable-nodpi"
    ad.mkdir(parents=True, exist_ok=True)
    fg = build_adaptive_foreground(master, 432, 254)
    fg.save(ad / "ic_launcher_foreground.png", optimize=True)
    # 自适应背景：纯深海军蓝；前景本身已经铺满整张 108dp 画布
    bg = Image.new("RGB", (432, 432), "#0B1020")
    bg.save(ad / "ic_launcher_background.png", optimize=True)

    anydpi = AND / "mipmap-anydpi-v26"
    anydpi.mkdir(parents=True, exist_ok=True)
    xml = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
</adaptive-icon>
"""
    for fn in ("ic_launcher.xml", "ic_launcher_round.xml"):
        (anydpi / fn).write_text(xml, encoding="utf-8")

    val = AND / "values"
    val.mkdir(parents=True, exist_ok=True)
    (val / "ic_launcher_colors.xml").write_text(
        """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="ic_launcher_background">#0B1020</color>
</resources>
""", encoding="utf-8")

    # ---------------- 预览图 ----------------
    W, H = 1600, 1000
    sheet = Image.new("RGB", (W, H), "#F5F7FB")
    deco = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(deco)
    d.ellipse((880, -360, 1900, 660), fill=(37, 99, 235, 34))
    d.ellipse((-300, 660, 480, 1440), fill=(96, 165, 250, 30))
    deco = deco.filter(ImageFilter.GaussianBlur(70))
    sheet = Image.alpha_composite(sheet.convert("RGBA"), deco).convert("RGB")

    big = r.resize((560, 560), Image.LANCZOS)
    sh = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    ImageDraw.Draw(sh).rounded_rectangle((154, 160, 154 + 560, 160 + 560), radius=123, fill=(11, 16, 32, 105))
    sh = sh.filter(ImageFilter.GaussianBlur(26))
    sheet = Image.alpha_composite(sheet.convert("RGBA"), sh)
    sheet.alpha_composite(big, (150, 120))
    d = ImageDraw.Draw(sheet)

    tx = 800
    # 小标签
    d.rounded_rectangle((tx, 150, tx + 220, 192), radius=21, fill="#0B1020")
    d.text((tx + 110, 171), "PORTFOLIO COMPASS", font=ImageFont.truetype(FONT_EN, 19), fill="#FFFFFF", anchor="mm")
    d.text((tx + 236, 171), "跨市场投资组合管理", font=ImageFont.truetype(FONT_CN, 24), fill="#6B7280", anchor="lm")

    # 主标题
    f_title = ImageFont.truetype(FONT_CN_BOLD, 150)
    cx = tx - 4
    for ch in "组合罗盘":
        d.text((cx, 240), ch, font=f_title, fill=INK)
        cx += 150
    d.text((tx + 2, 432), "A股 · 美股，一屏掌握", font=ImageFont.truetype(FONT_CN, 46), fill=BLUE)

    # 尺寸预览
    y = 606
    d.text((tx + 2, y - 56), "桌面实际大小预览", font=ImageFont.truetype(FONT_CN, 25), fill="#9CA3AF")
    x = tx + 2
    for px in (144, 108, 72, 48):
        ic = master.resize((px, px), Image.LANCZOS).convert("RGBA")
        ic.putalpha(rounded_mask(px))
        sheet.alpha_composite(ic, (x, y + (144 - px) // 2))
        d.text((x + px / 2, y + 150), f"{px}px", font=ImageFont.truetype(FONT_EN, 19), fill="#9CA3AF", anchor="ma")
        x += px + 36

    # 圆形遮罩
    cxx, cyy, cs = 1420, 668, 124
    circ = master.resize((cs, cs), Image.LANCZOS).convert("RGBA")
    circ.putalpha(circle_mask(cs))
    d.text((cxx, y - 56), "圆形遮罩", font=ImageFont.truetype(FONT_CN, 25), fill="#9CA3AF", anchor="ma")
    sheet.alpha_composite(circ, (cxx - cs // 2, cyy))
    d.text((cxx, cyy + cs + 14), "Android 自适应图标", font=ImageFont.truetype(FONT_CN, 20), fill="#9CA3AF", anchor="ma")

    d.line((tx + 2, 880, W - 150, 880), fill="#DDE3EE", width=1)
    d.text((tx + 2, 900), "多组合 · 实时盈亏 · 健康分 · 资产分布 · 收益曲线 · AI 诊断", font=ImageFont.truetype(FONT_CN, 24), fill="#6B7280")

    sheet.convert("RGB").save(OUT_PREVIEW, optimize=True)
    print("done")


if __name__ == "__main__":
    main()