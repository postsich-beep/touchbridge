#!/usr/bin/env python3
"""
Проверка длины текстов карточки Google Play: docs/play/listing-<язык>.txt.

Формат файла: разделы «### TITLE», «### SHORT», «### FULL», «### WHATS_NEW» (в заголовке может стоять
подсказка вида «(≤30)»), текст раздела — до следующего «###». Пустые строки по краям не считаются.
Длина — в символах Unicode (так же считает Play Console; для хинди и тайского это с запасом).

  python3 docs/play/check-lengths.py      — таблица длин; код выхода 1, если что-то длиннее нормы
"""
import glob, os, re, sys

LIMITS = {"TITLE": 30, "SHORT": 80, "FULL": 4000, "WHATS_NEW": 500}
HERE = os.path.dirname(os.path.abspath(__file__))


def sections(path):
    out, name, buf = {}, None, []
    with open(path, encoding="utf-8") as fh:
        for line in fh:
            m = re.match(r"^###\s+([A-Z_]+)", line)
            if m:
                if name:
                    out[name] = "".join(buf).strip()
                name, buf = m.group(1), []
            elif name:
                buf.append(line)
    if name:
        out[name] = "".join(buf).strip()
    return out


def main():
    files = sorted(glob.glob(os.path.join(HERE, "listing-*.txt")))
    bad = []
    print("| Язык | Название (≤30) | Кратко (≤80) | Полностью (≤4000) | Что нового (≤500) | Название |")
    print("|---|---|---|---|---|---|")
    for path in files:
        lang = os.path.basename(path)[len("listing-"):-len(".txt")]
        s = sections(path)
        cells = []
        for key, limit in LIMITS.items():
            if key not in s:
                cells.append("нет")
                bad.append(f"{lang}: нет раздела {key}")
                continue
            n = len(s[key])
            over = n > limit
            cells.append(f"**{n} — длиннее!**" if over else str(n))
            if over:
                bad.append(f"{lang}: {key} {n} > {limit}")
            if key == "TITLE" and "\n" in s[key]:
                bad.append(f"{lang}: в названии несколько строк")
        print(f"| {lang} | " + " | ".join(cells) + f" | {s.get('TITLE', '')} |")
    if bad:
        print("\nОшибки:\n" + "\n".join("  " + b for b in bad))
        sys.exit(1)
    print(f"\nВсе {len(files)} файлов в норме.")


if __name__ == "__main__":
    main()
