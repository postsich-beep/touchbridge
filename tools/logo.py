#!/usr/bin/env python3
"""
Знак Too-Touch (эскиз 10, решение 06.12.2026) → значки приложения и картинки для магазина.

Знак в квадрате 100×100: белая плитка (скругление 24), дуга из чёрных точек #111418 —
кривая (30,50) (38,22) (62,22) (70,50), штрих 3.5, узор «0.5 штрих / 8 пусто», круглые концы;
синий квадрат #2F6BFF (19,53, 22×22, скругление 4) — тачскрин, оранжевый #FF7A3D (59,53) — монитор.
До 24 px — сплошная дуга (30,50) (38,24) (62,24) (70,50) толщиной 6 вместо точек.
Та же геометрия — в LogoMark (LogoView.kt), там точки бегут по дуге.

  python3 tools/logo.py   — переписать значки в app/src/main/res и картинки в docs/
Нужен Pillow (pip install pillow).
"""
import math, os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app/src/main/res")

INK, BLUE, ORANGE, TILE, EDGE = "#111418", "#2F6BFF", "#FF7A3D", "#FFFFFF", "#DCDFE4"
ARC = ((30, 50), (38, 22), (62, 22), (70, 50))
ARC_SOLID = ((30, 50), (38, 24), (62, 24), (70, 50))
DOT_W, DASH, STEP = 3.5, 0.5, 8.5
SQUARES = ((19, 53, BLUE), (59, 53, ORANGE))
SQ, SQ_R = 22, 4


def bez(p, t):
    (x0, y0), (x1, y1), (x2, y2), (x3, y3) = p
    u = 1 - t
    return (u ** 3 * x0 + 3 * u * u * t * x1 + 3 * u * t * t * x2 + t ** 3 * x3,
            u ** 3 * y0 + 3 * u * u * t * y1 + 3 * u * t * t * y2 + t ** 3 * y3)


def table(p, n=4000):
    pts = [bez(p, i / n) for i in range(n + 1)]
    acc = [0.0]
    for a, b in zip(pts, pts[1:]):
        acc.append(acc[-1] + math.dist(a, b))
    return pts, acc


def at(tab, s):
    pts, acc = tab
    s = max(0.0, min(s, acc[-1]))
    lo, hi = 0, len(acc) - 1
    while hi - lo > 1:
        m = (lo + hi) // 2
        if acc[m] <= s:
            lo = m
        else:
            hi = m
    seg = acc[hi] - acc[lo] or 1
    f = (s - acc[lo]) / seg
    (ax, ay), (bx, by) = pts[lo], pts[hi]
    return ax + (bx - ax) * f, ay + (by - ay) * f


def dashes(shift=0.0):
    """Штрихи узора, попавшие на дугу: пары точек (начало, конец), как рисует браузер со stroke-dasharray."""
    tab = table(ARC)
    length = tab[1][-1]
    out = []
    a = shift % STEP - STEP
    while a <= length:
        lo, hi = max(a, 0.0), min(a + DASH, length)
        if hi >= lo:
            out.append((at(tab, lo), at(tab, hi)))
        a += STEP
    return out


def f(v):
    return ("%.2f" % v).rstrip("0").rstrip(".")


# ---------- векторные значки Android ----------

def vector_mark(mono=False, solid=False):
    """Пути знака в координатах 100×100 (без плитки)."""
    ink = "#FFFFFF" if mono else INK
    if solid:
        (x0, y0), (x1, y1), (x2, y2), (x3, y3) = ARC_SOLID
        arc = (f'<path android:pathData="M{x0},{y0} C{x1},{y1} {x2},{y2} {x3},{y3}" android:strokeColor="{ink}" '
               f'android:strokeWidth="6" android:strokeLineCap="round" />')
    else:
        d = " ".join(f"M{f(a[0])},{f(a[1])} L{f(b[0])},{f(b[1])}" for a, b in dashes())
        arc = (f'<path android:pathData="{d}" android:strokeColor="{ink}" android:strokeWidth="{DOT_W}" '
               f'android:strokeLineCap="round" />')
    sq = []
    for x, y, c in SQUARES:
        r = SQ_R
        d = (f"M{x + r},{y} H{x + SQ - r} A{r},{r} 0 0 1 {x + SQ},{y + r} V{y + SQ - r} "
             f"A{r},{r} 0 0 1 {x + SQ - r},{y + SQ} H{x + r} A{r},{r} 0 0 1 {x},{y + SQ - r} "
             f"V{y + r} A{r},{r} 0 0 1 {x + r},{y} Z")
        sq.append(f'<path android:pathData="{d}" android:fillColor="{"#FFFFFF" if mono else c}" />')
    return [arc] + sq


def vector(w, vp, tx, ty, s, paths, comment):
    body = "\n".join("        " + p for p in paths)
    return f'''<?xml version="1.0" encoding="utf-8"?>
<!-- {comment} Создано tools/logo.py — правьте там. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="{w}dp" android:height="{w}dp"
    android:viewportWidth="{vp}" android:viewportHeight="{vp}">
    <group android:translateX="{f(tx)}" android:translateY="{f(ty)}" android:scaleX="{f(s)}" android:scaleY="{f(s)}">
{body}
    </group>
</vector>
'''


def write(path, text):
    with open(path, "w", encoding="utf-8") as fh:
        fh.write(text)
    print("  ", os.path.relpath(path, ROOT))


def android_vectors():
    # адаптивный значок 108×108: видимая часть — центральные 72×72, туда ложится плитка 100×100 из макета
    # (знак целиком внутри безопасного круга диаметром 66)
    d = os.path.join(RES, "drawable")
    write(os.path.join(d, "ic_launcher_foreground.xml"), vector(108, 108, 18, 18, 0.72, vector_mark(),
          "Значок Too-Touch: дуга из точек между синим (тачскрин) и оранжевым (монитор) квадратами, фон — белый."))
    write(os.path.join(d, "ic_launcher_monochrome.xml"), vector(108, 108, 18, 18, 0.72, vector_mark(mono=True),
          "Тематический значок Android 13+: тот же знак одним цветом (цвет задаёт система)."))
    # уведомление 24×24: сплошная дуга, знак по ширине 22 dp
    s = 22 / 62
    write(os.path.join(d, "ic_stat.xml"), vector(24, 24, 1 - 19 * s, (24 - 47.5 * s) / 2 - 27.5 * s, s,
          vector_mark(mono=True, solid=True), "Значок уведомления: знак Too-Touch одним цветом, дуга сплошная."))
    write(os.path.join(d, "ic_launcher_background.xml"), '''<?xml version="1.0" encoding="utf-8"?>
<!-- Фон значка Too-Touch — белая плитка. -->
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="#FFFFFF" />
</shape>
''')


# ---------- картинки (Pillow, рисуем в 8 раз крупнее и уменьшаем — сглаживание) ----------

def raster(size, shape="tile", pad=0.0, edge=False, solid=None):
    from PIL import Image, ImageDraw
    k = 8
    big = size * k
    img = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    g = ImageDraw.Draw(img)
    inner = big * (1 - 2 * pad)
    o = big * pad
    u = inner / 100  # пикселей на единицу макета
    def P(x, y):
        return (o + x * u, o + y * u)
    if shape == "tile":
        g.rounded_rectangle([P(0, 0), P(100, 100)], radius=24 * u, fill=TILE,
                            outline=EDGE if edge else None, width=max(1, int(1.2 * u)) if edge else 0)
    elif shape == "round":
        g.ellipse([P(0, 0), P(100, 100)], fill=TILE, outline=EDGE if edge else None,
                  width=max(1, int(1.2 * u)) if edge else 0)
    elif shape == "full":
        g.rectangle([0, 0, big, big], fill=TILE)
    if solid is None:
        solid = size <= 24
    if solid:
        tab = table(ARC_SOLID)
        n = 200
        pts = [P(*at(tab, tab[1][-1] * i / n)) for i in range(n + 1)]
        g.line(pts, fill=INK, width=int(6 * u), joint="curve")
        r = 3 * u
        for x, y in (pts[0], pts[-1]):
            g.ellipse([x - r, y - r, x + r, y + r], fill=INK)
    else:
        r = DOT_W / 2 * u
        for a, b in dashes():
            (ax, ay), (bx, by) = P(*a), P(*b)
            g.line([(ax, ay), (bx, by)], fill=INK, width=int(DOT_W * u))
            for x, y in ((ax, ay), (bx, by)):
                g.ellipse([x - r, y - r, x + r, y + r], fill=INK)
    for x, y, c in SQUARES:
        g.rounded_rectangle([P(x, y), P(x + SQ, y + SQ)], radius=SQ_R * u, fill=c)
    return img.resize((size, size), Image.LANCZOS)


def svg_tile():
    d = " ".join(f"M{f(a[0])},{f(a[1])} L{f(b[0])},{f(b[1])}" for a, b in dashes())
    return f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100">
 <rect width="100" height="100" rx="24" fill="{TILE}"/>
 <path d="M30 50 C 38 22, 62 22, 70 50" fill="none" stroke="{INK}" stroke-width="{DOT_W}" stroke-linecap="round" stroke-dasharray="{DASH} {STEP - DASH}"/>
 <rect x="19" y="53" width="22" height="22" rx="4" fill="{BLUE}"/>
 <rect x="59" y="53" width="22" height="22" rx="4" fill="{ORANGE}"/>
</svg>
'''


def pictures():
    # старые лаунчеры (Android 5–7.1): плитка/круг с тонкой серой каймой, чтобы белое не сливалось со светлыми обоями
    for dens, px in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)):
        d = os.path.join(RES, "mipmap-" + dens)
        raster(px, "tile", pad=0.06, edge=True, solid=False).save(os.path.join(d, "ic_launcher.png"), optimize=True)
        raster(px, "round", pad=0.04, edge=True, solid=False).save(os.path.join(d, "ic_launcher_round.png"), optimize=True)
        print("   mipmap-%s/ic_launcher*.png (%d px)" % (dens, px))
    # Google Play: квадрат 512×512 без скруглений (маску накладывает Play)
    raster(512, "full", solid=False).convert("RGB").save(os.path.join(ROOT, "docs/play/graphics/store-icon-512.png"), optimize=True)
    raster(512, "full", solid=False).convert("RGB").save(os.path.join(ROOT, "docs/icon-512.png"), optimize=True)
    write(os.path.join(ROOT, "docs/icon.svg"), svg_tile())
    print("   docs/play/graphics/store-icon-512.png, docs/icon-512.png")


if __name__ == "__main__":
    print("дуга: длина %.2f, точек %d" % (table(ARC)[1][-1], len(dashes())))
    android_vectors()
    pictures()
