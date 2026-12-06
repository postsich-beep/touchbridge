# Пиктограммы Too-Touch 1.6 в духе информационного дизайна Питера Ґранді (принципы, не копии):
# плоские геометрические фигуры, минимум деталей, одна метафора на знак, ограниченная палитра.
# Сетка 96×96. Слой: (вид, цвет, толщина, путь). Вид f — заливка, s — линия (круглые концы).
# Цвета: w белый, b синий (этот телефон), o оранжевый (действие, сигнал), g серый (другое устройство), k фон (вырез).
import json, sys

def circle(cx, cy, r):
    return f"M{cx-r},{cy} a{r},{r} 0 1 0 {2*r},0 a{r},{r} 0 1 0 {-2*r},0 Z"

def rrect(x, y, w, h, r):
    return (f"M{x+r},{y} H{x+w-r} A{r},{r} 0 0 1 {x+w},{y+r} V{y+h-r} A{r},{r} 0 0 1 {x+w-r},{y+h} "
            f"H{x+r} A{r},{r} 0 0 1 {x},{y+h-r} V{y+r} A{r},{r} 0 0 1 {x+r},{y} Z")

def arc(cx, cy, r, a0, a1):
    import math
    x0 = cx + r*math.cos(math.radians(a0)); y0 = cy + r*math.sin(math.radians(a0))
    x1 = cx + r*math.cos(math.radians(a1)); y1 = cy + r*math.sin(math.radians(a1))
    large = 1 if abs(a1-a0) > 180 else 0
    sweep = 1 if a1 > a0 else 0
    return f"M{x0:.2f},{y0:.2f} A{r},{r} 0 {large} {sweep} {x1:.2f},{y1:.2f}"

def phone(x, y, w=16, h=28, c='b', screen=True):
    L = [('f', c, 0, rrect(x, y, w, h, 4))]
    if screen: L.append(('f', 'k', 0, rrect(x+3, y+4, w-6, h-9, 1.5)))
    return L

def laptop(x, y, w=40, c='g'):
    h = w*0.62
    return [('f', c, 0, rrect(x, y, w, h, 3)), ('f', 'k', 0, rrect(x+4, y+4, w-8, h-8, 1.5)),
            ('f', c, 0, rrect(x-6, y+h+1, w+12, 6, 3))]

def person(cx, top, c='w', arms='down'):
    """Фигура: голова-круг, корпус-трапеция, ноги-бруски."""
    L = [('f', c, 0, circle(cx, top+8, 8))]
    y0 = top + 20
    L.append(('f', c, 0, f"M{cx-12},{y0+4} Q{cx-12},{y0} {cx-8},{y0} H{cx+8} Q{cx+12},{y0} {cx+12},{y0+4} L{cx+9},{y0+26} H{cx-9} Z"))
    L.append(('s', c, 7, f"M{cx-5},{y0+26} V{y0+44} M{cx+5},{y0+26} V{y0+44}"))
    if arms == 'down':
        L.append(('s', c, 6, f"M{cx-13},{y0+6} L{cx-17},{y0+24} M{cx+13},{y0+6} L{cx+17},{y0+24}"))
    elif arms == 'up':
        L.append(('s', c, 6, f"M{cx-12},{y0+5} L{cx-22},{y0-14} M{cx+12},{y0+5} L{cx+22},{y0-14}"))
    elif arms == 'right_up':
        L.append(('s', c, 6, f"M{cx-13},{y0+6} L{cx-17},{y0+24} M{cx+12},{y0+5} L{cx+22},{y0-10}"))
    return L

def waves(cx, cy, rs, a0, a1, c='o', w=5):
    return [('s', c, w, arc(cx, cy, r, a0, a1)) for r in rs]

P = {}

# Разрешение «Устройства поблизости»: человек поднял свой телефон — сигнал идёт к компьютеру рядом
P['nearby'] = person(26, 22, 'w', 'right_up') + phone(42, 10, 15, 24, 'b') + \
    waves(50, 22, [14, 23], -50, 20) + laptop(62, 60, 26, 'g')

# Bluetooth включён: выключатель
P['bt'] = [('f', 'b', 0, rrect(10, 28, 76, 40, 20)), ('f', 'w', 0, circle(66, 48, 15)),
           ('s', 'b', 3.5, "M60.5,42.5 L71,53 L66,58 V38 L71,43 L60.5,53.5"),
           ('f', 'o', 0, circle(28, 48, 4.5))]

# Уведомления: колокольчик звенит
P['notify'] = [('f', 'w', 0, "M48,18 C35,18 30,28 30,40 V54 L24,64 H72 L66,54 V40 C66,28 61,18 48,18 Z"),
               ('f', 'o', 0, circle(48, 72, 6.5)), ('f', 'w', 0, rrect(44, 11, 8, 9, 3))] + \
    waves(48, 40, [30], 200, 235) + waves(48, 40, [30], -55, -20)

# Микрофон: голова говорит — звук идёт в микрофон
P['mic'] = [('f', 'w', 0, circle(24, 34, 12)),
           ('f', 'w', 0, "M6,78 V66 Q6,52 20,52 H28 Q42,52 42,66 V78 Z")] + \
    waves(32, 36, [10, 18], -40, 40) + \
    [('f', 'b', 0, rrect(64, 16, 18, 34, 9)), ('s', 'g', 5, f"M57,40 Q57,60 73,60 Q89,60 89,40 M73,60 V76 M63,78 H83")]

# Роль «Тачпад для компьютера»: этот телефон (синий) — тачпад под ноутбуком, палец (оранжевый)
P['computer'] = laptop(18, 12, 60, 'g') + [('f', 'b', 0, rrect(28, 60, 40, 26, 6)), ('f', 'k', 0, rrect(32, 64, 32, 18, 2)),
    ('f', 'o', 0, circle(54, 73, 5.5)), ('f', 'o', 0, circle(43, 75, 2.2)), ('f', 'o', 0, circle(37, 77, 1.6))]

# Роль «Пульт»: этот телефон управляет другим
P['remote'] = phone(10, 34, 22, 38, 'b') + [('f', 'o', 0, circle(21, 56, 4.5))] + \
    waves(34, 40, [10, 18], -60, 0) + phone(62, 22, 26, 46, 'g')

# Роль «Экран»: другим телефоном управляют этим
P['screen_role'] = phone(8, 34, 22, 38, 'g') + waves(32, 40, [10, 18], -60, 0, 'g') + phone(58, 18, 30, 52, 'b') + \
    [('f', 'o', 0, circle(73, 42, 6))]

# Этап «Телефон виден»: телефон рассылает сигнал
P['broadcast'] = phone(36, 42, 24, 40, 'b') + waves(48, 46, [12, 21, 30], 215, 325)

# Этап «Подтвердите на обоих»: ноутбук и телефон, между ними — галочки
def dots(p0, p1, ctrl, n, r, c='w'):
    out = []
    for i in range(n):
        t = i/(n-1)
        x = (1-t)**2*p0[0] + 2*(1-t)*t*ctrl[0] + t*t*p1[0]
        y = (1-t)**2*p0[1] + 2*(1-t)*t*ctrl[1] + t*t*p1[1]
        out.append(('f', c, 0, circle(round(x,2), round(y,2), r)))
    return out

P['pair'] = laptop(8, 40, 40, 'g') + phone(68, 44, 20, 34, 'b') + dots((30, 32), (78, 38), (52, 0), 7, 2.2, 'w') + \
    [('s', 'o', 5, "M22,56 L27,61 L35,52"), ('s', 'o', 4.5, "M72,59 L76,63 L83,55")]

# Этап «Подключено»: человек рад, над ним — галочка
P['done'] = person(48, 30, 'w', 'up') + [('s', 'o', 6, "M36,14 L45,22 L62,6")]

if __name__ == '__main__' and len(sys.argv) > 1 and sys.argv[1].endswith('.json'):
    json.dump(P, open(sys.argv[1], 'w'), indent=0)


def kotlin(P):
    """PictoSet.kt — данные для PictoDrawable (рисунок тот же, что в предпросмотре)."""
    lines = ['package ua.touchbridge.ui', '',
             '// Создано tools/picto.py — правьте там и запускайте: python3 tools/picto.py --kotlin',
             '', '/**',
             ' * Пиктограммы 1.6 — в духе информационного дизайна Питера Ґранді (принципы, а не копии его работ):',
             ' * плоские геометрические фигуры, одна метафора на знак, палитра логотипа. Синий — этот телефон,',
             ' * серый — другое устройство, оранжевый — сигнал и действие, белый — человек. Сетка 96×96.',
             ' * Слой: вид (f — заливка, s — линия), цвет (w b o g, k — вырез), толщина, контур SVG.',
             ' */', 'object PictoSet {', '    class Layer(val kind: Char, val color: Char, val width: Float, val d: String)', '',
             '    val all: Map<String, List<Layer>> = mapOf(']
    for name, layers in P.items():
        lines.append(f'        "{name}" to listOf(')
        for kind, c, w, d in layers:
            lines.append(f'            Layer(\'{kind}\', \'{c}\', {float(w)}f, "{d}"),')
        lines.append('        ),')
    lines += ['    )', '}', '']
    return '\n'.join(lines)


if __name__ == '__main__' and '--kotlin' in sys.argv:
    import os
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    out = os.path.join(root, 'app/src/main/java/ua/touchbridge/ui/PictoSet.kt')
    open(out, 'w').write(kotlin(P))
    print('written', out)
