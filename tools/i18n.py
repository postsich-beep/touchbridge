#!/usr/bin/env python3
"""
Строки интерфейса TouchBridge: tr("рус", "укр", "eng") прямо в коде, остальные языки — каталоги
app/src/main/assets/i18n/<язык>.txt (строка: английский_текст TAB перевод; \\n, \\t, \\\\ экранированы).

  python3 tools/i18n.py extract            — все строки (английский мастер) в JSON на stdout
  python3 tools/i18n.py templates          — переписать tr() со вставками $x/${..} в trf("… {0} …", x)
  python3 tools/i18n.py missing <lang>     — английские строки без перевода в каталоге языка (JSON)
  python3 tools/i18n.py merge <lang> <json> — добавить переводы {english: translation} в каталог
  python3 tools/i18n.py check <json> [master.json] — проверить перевод: полнота, вставки {n}, строки, символы
"""
import json, os, re, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "app/src/main/java")
CAT = os.path.join(ROOT, "app/src/main/assets/i18n")


def kt_files():
    for d, _, fs in os.walk(SRC):
        for f in fs:
            if f.endswith(".kt"):
                yield os.path.join(d, f)


def parse_string(s, i):
    """Kotlin "..." at s[i]=='"'. Returns (raw_inner, end_index, templates[list of (start,end,expr)])."""
    assert s[i] == '"'
    if s.startswith('"""', i):
        return None
    j = i + 1
    temps = []
    while j < len(s):
        c = s[j]
        if c == '\\':
            j += 2
            continue
        if c == '"':
            return s[i + 1:j], j + 1, temps
        if c == '$':
            if j + 1 < len(s) and s[j + 1] == '{':
                depth = 0
                k = j + 1
                while k < len(s):
                    if s[k] == '{':
                        depth += 1
                    elif s[k] == '}':
                        depth -= 1
                        if depth == 0:
                            break
                    elif s[k] == '"':
                        r = parse_string(s, k)
                        if r is None:
                            return None
                        k = r[1] - 1
                    k += 1
                temps.append((j - i - 1, k + 1 - i - 1, s[j + 2:k]))
                j = k + 1
                continue
            m = re.match(r'\$([A-Za-z_][A-Za-z0-9_]*)', s[j:])
            if m:
                temps.append((j - i - 1, j + len(m.group(0)) - i - 1, m.group(1)))
                j += len(m.group(0))
                continue
        j += 1
    return None


def parse_concat(s, i):
    """"a" + "b" + … → (raw, end, templates) с общими смещениями; None, если не строковые литералы."""
    if i >= len(s) or s[i] != '"':
        return None
    raw, temps, end = '', [], i
    while True:
        r = parse_string(s, end)
        if r is None:
            return None
        off = len(raw)
        raw += r[0]
        temps += [(a + off, b + off, e) for (a, b, e) in r[2]]
        end = r[1]
        j = skip_ws(s, end)
        if j < len(s) and s[j] == '+':
            k = skip_ws(s, j + 1)
            if k < len(s) and s[k] == '"':
                end = k
                continue
        return raw, end, temps


def skip_ws(s, i):
    while i < len(s):
        if s[i] in ' \t\r\n':
            i += 1
        elif s.startswith('//', i):
            i = s.index('\n', i)
        else:
            break
    return i


def unescape(raw):
    out = []
    i = 0
    while i < len(raw):
        c = raw[i]
        if c == '\\' and i + 1 < len(raw):
            n = raw[i + 1]
            if n == 'n': out.append('\n'); i += 2; continue
            if n == 't': out.append('\t'); i += 2; continue
            if n == 'u': out.append(chr(int(raw[i + 2:i + 6], 16))); i += 6; continue
            out.append(n); i += 2; continue
        out.append(c)
        i += 1
    return ''.join(out)


def calls(path):
    s = open(path, encoding='utf-8').read()
    for m in re.finditer(r'(?<![A-Za-z0-9_.])(trf?)\(', s):
        i = skip_ws(s, m.end())
        args = []
        ok = True
        for k in range(3):
            r = parse_concat(s, i)
            if r is None:
                ok = False
                break
            args.append(r)
            i = skip_ws(s, r[1])
            if k < 2:
                if s[i] != ',':
                    ok = False
                    break
                i = skip_ws(s, i + 1)
        if not ok:
            continue
        yield {
            "fn": m.group(1), "start": m.start(), "argsEnd": i, "line": s.count('\n', 0, m.start()) + 1,
            "args": args, "file": os.path.relpath(path, ROOT),
        }


def extract():
    out = {}
    for p in kt_files():
        for c in calls(p):
            raw_en, _, temps = c["args"][2]
            if temps and c["fn"] == "tr":
                continue  # шаблоны со вставками сначала переписать в trf
            out.setdefault(unescape(raw_en), []).append(f'{c["file"]}:{c["line"]}')
    return out


def templates():
    changed = 0
    for p in kt_files():
        s = open(p, encoding='utf-8').read()
        edits = []
        for c in calls(p):
            if c["fn"] != "tr":
                continue
            en = c["args"][2]
            if not en[2]:
                continue
            exprs = []
            for (_, _, e) in en[2]:
                if e not in exprs:
                    exprs.append(e)
            new_args = []
            for (raw, _, temps) in c["args"]:
                buf = raw
                for (a, b, e) in sorted(temps, reverse=True):
                    if e not in exprs:
                        raise SystemExit(f'{c["file"]}:{c["line"]}: вставка {e} есть не во всех языках')
                    buf = buf[:a] + '{' + str(exprs.index(e)) + '}' + buf[b:]
                new_args.append('"' + buf + '"')
            # вызов: tr( a, b, c [,] ) → trf(a, b, c, e0, e1)
            s_call_end = s.index(')', c["argsEnd"]) if s[c["argsEnd"]] in ',)' else None
            j = c["argsEnd"]
            if s[j] == ',':
                j = skip_ws(s, j + 1)
            if s[j] != ')':
                raise SystemExit(f'{c["file"]}:{c["line"]}: непонятный конец вызова')
            repl = 'trf(' + ', '.join(new_args + ['(' + e + ')' if not re.fullmatch(r'[A-Za-z_][A-Za-z0-9_.]*', e) else e for e in exprs]) + ')'
            edits.append((c["start"], j + 1, repl))
        for (a, b, r) in sorted(edits, reverse=True):
            s = s[:a] + r + s[b:]
            changed += 1
        if edits:
            open(p, 'w', encoding='utf-8').write(s)
    print(f'переписано вызовов: {changed}')


def esc(t):
    return t.replace('\\', '\\\\').replace('\n', '\\n').replace('\t', '\\t')


def unesc(t):
    return unescape(t)


def load(lang):
    p = os.path.join(CAT, lang + '.txt')
    d = {}
    if os.path.exists(p):
        for line in open(p, encoding='utf-8'):
            line = line.rstrip('\n')
            if not line or line.startswith('#'):
                continue
            k, v = line.split('\t', 1)
            d[unesc(k)] = unesc(v)
    return d


def save(lang, d):
    os.makedirs(CAT, exist_ok=True)
    with open(os.path.join(CAT, lang + '.txt'), 'w', encoding='utf-8') as f:
        f.write('# TouchBridge: английский текст TAB перевод (' + lang + ')\n')
        for k in sorted(d):
            f.write(esc(k) + '\t' + esc(d[k]) + '\n')


if __name__ == '__main__':
    cmd = sys.argv[1]
    if cmd == 'extract':
        json.dump(extract(), sys.stdout, ensure_ascii=False, indent=1)
    elif cmd == 'templates':
        templates()
    elif cmd == 'missing':
        have = load(sys.argv[2])
        json.dump({k: v for k, v in extract().items() if k not in have}, sys.stdout, ensure_ascii=False, indent=1)
    elif cmd == 'check':
        # check <json>: переводы {english: translation} против текущих строк — все ли есть, целы ли вставки
        new = json.load(open(sys.argv[2], encoding='utf-8'))
        master = json.load(open(sys.argv[3], encoding='utf-8')) if len(sys.argv) > 3 else extract()
        bad = []
        for k in master:
            v = new.get(k)
            if not isinstance(v, str) or not v.strip():
                bad.append('нет перевода: ' + k[:60]); continue
            ph = lambda t: sorted(re.findall(r'\{\d+\}', t))
            if ph(k) != ph(v): bad.append('вставки {n} не совпадают: ' + k[:60])
            if k.count('\n') != v.count('\n'): bad.append('число строк (\\n) не совпадает: ' + k[:60])
            for sym in '①②③◫⟳☀👁▲▼×':
                if k.count(sym) != v.count(sym): bad.append(f'символ {sym} потерян: ' + k[:60])
        extra = [k for k in new if k not in master]
        print(f'строк: {len(master)}, переведено: {sum(1 for k in master if isinstance(new.get(k), str) and new.get(k).strip())}, лишних ключей: {len(extra)}')
        print('\n'.join(bad[:80]) if bad else 'OK')
    elif cmd == 'merge':
        d = load(sys.argv[2])
        new = json.load(open(sys.argv[3], encoding='utf-8'))
        keys = set(extract())
        d.update({k: v for k, v in new.items() if k in keys})
        save(sys.argv[2], d)
        print(f'{sys.argv[2]}: {len(d)} строк, без перевода: {len(keys - set(d))}')
