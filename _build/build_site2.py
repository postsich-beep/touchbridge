"""Build tootouch.app: landing in en/uk/ru + privacy page. Usage: build_site2.py REPO ASSETS OUT"""
import sys, re, shutil, pathlib, markdown
from PIL import Image
sys.path.insert(0, str(pathlib.Path(__file__).parent))
from site_text import T

repo, assets_in, out = map(pathlib.Path, sys.argv[1:4])
PLAY = "https://play.google.com/store/apps/details?id=ua.touchbridge"
LANGS = ["en", "uk", "ru"]
D = "font-family: 'Unbounded', 'Manrope', sans-serif;"  # display font

CSS = """
body{margin:0;background:#0B0D10}
a{color:#A9C1FF;text-decoration:none}a:hover{color:#fff}
.btn-p{transition:transform .2s ease,box-shadow .2s ease,filter .2s ease}
.btn-p:hover{color:#fff;transform:translateY(-2px);filter:brightness(1.08);box-shadow:inset 0 1px 0 rgba(255,255,255,.42),inset 0 0 0 1px rgba(255,255,255,.16),0 20px 48px -8px rgba(47,107,255,.9),0 2px 6px rgba(0,0,0,.4)!important}
.btn-p:active{transform:translateY(0);filter:brightness(.96)}
.btn-g{transition:background .2s ease,border-color .2s ease,transform .2s ease}
.btn-g:hover{color:#fff;transform:translateY(-2px);background:rgba(255,255,255,.12)!important;border-color:rgba(255,255,255,.28)!important}
.nl:hover{color:#fff;background:rgba(255,255,255,.08)}
.card{transition:border-color .25s ease,transform .25s ease}
.card:hover{transform:translateY(-3px);border-color:rgba(127,164,255,.35)!important}
details.lang{position:relative}
details.lang>summary{list-style:none;cursor:pointer}
details.lang>summary::-webkit-details-marker{display:none}
details.lang[open]>summary{background:rgba(255,255,255,.12)!important}
details.lang>summary:hover{transform:none}
html{scroll-behavior:smooth}
section{scroll-margin-top:96px}
@media (max-width:880px){.bento,.two{grid-template-columns:minmax(0,1fr)!important}.s2,.s3{grid-column:auto!important}.nav-links{display:none!important}}
@media (max-width:420px){.get-top{display:none!important}}
@media (max-width:520px){.hero-card{aspect-ratio:4 / 5!important}.hc{font-size:12.5px!important;padding:7px 9px!important;gap:6px!important}}
"""
FONTS = ('<link rel="preconnect" href="https://fonts.googleapis.com"><link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>'
         '<link rel="stylesheet" href="https://fonts.googleapis.com/css2?family=Manrope:wght@400;500;600;700;800&amp;family=Unbounded:wght@500;600;700&amp;display=swap">')
SCRIPT = """<script>
document.addEventListener('click',function(e){document.querySelectorAll('details.lang[open]').forEach(function(d){if(!d.contains(e.target))d.removeAttribute('open')})});
document.addEventListener('keydown',function(e){if(e.key==='Escape')document.querySelectorAll('details.lang[open]').forEach(function(d){d.removeAttribute('open')})});
</script>"""

# ---------- small pieces ----------
def svg_icon(paths, size=26, sw="1.75"):
    return (f'<svg width="{size}" height="{size}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="{sw}" '
            f'stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">{paths}</svg>')
I_MONITOR = '<rect x="3" y="4" width="18" height="12" rx="2"></rect><path d="M8 20h8M12 16v4"></path>'
I_PHONE = '<rect x="7" y="2.5" width="10" height="19" rx="2.5"></rect><path d="M11 18.5h2"></path>'
I_FINGERS = '<circle cx="7" cy="9" r="2"></circle><circle cx="12" cy="6" r="2"></circle><circle cx="17" cy="9" r="2"></circle><path d="M7 11v8M12 8v11M17 11v8"></path>'
I_LOCK = '<rect x="5" y="10.5" width="14" height="10" rx="2.5"></rect><path d="M8 10.5V8a4 4 0 0 1 8 0v2.5"></path>'
I_TAG = '<path d="M3.5 12.5V5A1.5 1.5 0 0 1 5 3.5h7.5l8 8a1.5 1.5 0 0 1 0 2.1l-6.9 6.9a1.5 1.5 0 0 1-2.1 0z"></path><circle cx="8" cy="8" r="1.5"></circle>'
I_BT = '<path d="M7 7l10 10-5 4V3l5 4L7 17"></path>'
I_RECYCLE = '<path d="M4 12a8 8 0 0 1 13.7-5.6L20 8.7"></path><path d="M20 4v4.7h-4.7"></path><path d="M20 12a8 8 0 0 1-13.7 5.6L4 15.3"></path><path d="M4 20v-4.7h4.7"></path>'
CHECK = lambda c="#4D82FF", w="2.4", s=20: (f'<svg width="{s}" height="{s}" viewBox="0 0 24 24" fill="none" stroke="{c}" stroke-width="{w}" '
            'stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" style="flex: none; margin-top: 2px;"><path d="M5 12.5l4.5 4.5L19 7.5"></path></svg>')
ARROW_R = '<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M5 12h14M13 6l6 6-6 6"></path></svg>'
ARROW_D = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 5v14M6 13l6 6 6-6"></path></svg>'
CHEV = '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M6 9l6 6 6-6"></path></svg>'
PLAY_TRI = '<svg width="20" height="20" viewBox="0 0 24 24" aria-hidden="true"><path d="M8 5.5v13l10.5-6.5z" fill="#FFFFFF"></path></svg>'

DOTS = '<circle cx="29.2" cy="44" r="2.6"></circle><circle cx="32.7" cy="35.9" r="2.6"></circle><circle cx="38.2" cy="29.1" r="2.6"></circle><circle cx="45.9" cy="25" r="2.6"></circle><circle cx="54.5" cy="25.1" r="2.6"></circle><circle cx="62.2" cy="29.3" r="2.6"></circle><circle cx="67.7" cy="36" r="2.6"></circle><circle cx="71.2" cy="44" r="2.6"></circle>'
TEES = ''.join(f'<rect x="{x}" y="{y}" width="8.5" height="8.5" rx="2"></rect>' for x, y in [(15,50),(25,50),(35,50),(25,60),(25,70)])
TEES2 = ''.join(f'<rect x="{x}" y="{y}" width="8.5" height="8.5" rx="2"></rect>' for x, y in [(57,50),(67,50),(77,50),(67,60),(67,70)])
def logo(w=34, h=30, dots="#FFFFFF"):
    return (f'<svg width="{w}" height="{h}" viewBox="12 19 76 63" aria-hidden="true"><g fill="{dots}">{DOTS}</g>'
            f'<g fill="#2F6BFF">{TEES}</g><g fill="#FF7A3D">{TEES2}</g></svg>')
WORD = f'<span style="{D} font-weight: 600; font-size: 18px; letter-spacing: -0.01em;">Too<span style="color: #6B7280;">-</span>Touch</span>'

_uid = [0]
def flag(lang, w=22, h=16):
    _uid[0] += 1; u = _uid[0]
    box = f'width="{w}" height="{h}" style="flex: none; border-radius: 3px; box-shadow: 0 0 0 1px rgba(255,255,255,0.18);"'
    if lang == "en":
        return (f'<svg {box} viewBox="0 0 60 30" preserveAspectRatio="xMidYMid slice" aria-hidden="true">'
                f'<clipPath id="ft{u}"><path d="M30,15 h30 v15 z v15 h-30 z h-30 v-15 z v-15 h30 z"></path></clipPath>'
                '<rect width="60" height="30" fill="#012169"></rect>'
                '<path d="M0,0 L60,30 M60,0 L0,30" stroke="#FFFFFF" stroke-width="6"></path>'
                f'<path d="M0,0 L60,30 M60,0 L0,30" clip-path="url(#ft{u})" stroke="#C8102E" stroke-width="4"></path>'
                '<path d="M30,0 v30 M0,15 h60" stroke="#FFFFFF" stroke-width="10"></path>'
                '<path d="M30,0 v30 M0,15 h60" stroke="#C8102E" stroke-width="6"></path></svg>')
    if lang == "uk":
        return (f'<svg {box} viewBox="0 0 3 2" preserveAspectRatio="none" aria-hidden="true">'
                '<rect width="3" height="1" fill="#0057B7"></rect><rect y="1" width="3" height="1" fill="#FFD700"></rect></svg>')
    # ru: no national flag, a neutral language mark
    return (f'<svg {box} viewBox="0 0 22 16" aria-hidden="true"><rect width="22" height="16" fill="#2A2F37"></rect>'
            '<text x="11" y="11.6" text-anchor="middle" font-family="Manrope, sans-serif" font-size="8" font-weight="800" fill="#C9CED6">Ру</text></svg>')

def lang_picker(cur):
    t = T[cur]
    items = []
    for l in LANGS:
        tl = T[l]; on = l == cur
        mark = CHECK("#4D82FF", "2.6", 18) if on else '<span style="width: 18px;"></span>'
        items.append(f'<a class="nl" href="{tl["path"]}" hreflang="{l}" lang="{l}"{" aria-current=\"page\"" if on else ""} '
                     f'style="display: flex; align-items: center; gap: 12px; padding: 10px 12px; border-radius: 12px; color: {"#FFFFFF" if on else "#C9CED6"}; font-size: 15px; font-weight: {"700" if on else "600"};">'
                     f'{flag(l)}<span style="flex: 1;">{tl["lang_name"]}</span>{mark}</a>')
    return (f'<details class="lang"><summary class="btn-g" aria-label="{t["lang_label"]}: {t["lang_name"]}" '
            'style="display: flex; align-items: center; gap: 8px; height: 44px; padding: 0 12px; border-radius: 14px; color: #E6E8EC; font-size: 14px; font-weight: 700; background: rgba(255,255,255,0.06); border: 1px solid rgba(255,255,255,0.12);">'
            f'{flag(cur)}<span>{t["code"]}</span>{CHEV}</summary>'
            '<div role="menu" style="position: absolute; right: 0; top: calc(100% + 10px); z-index: 30; min-width: 210px; padding: 8px; border-radius: 18px; background: rgba(20,23,29,0.86); backdrop-filter: blur(20px) saturate(170%); -webkit-backdrop-filter: blur(20px) saturate(170%); border: 1px solid rgba(255,255,255,0.10); box-shadow: 0 24px 60px rgba(0,0,0,0.55); display: flex; flex-direction: column; gap: 2px;">'
            + "".join(items) + '</div></details>')

def nav(cur, home_links=True):
    t = T[cur]; base = t["path"]
    links = ""
    if home_links:
        links = '<div class="nav-links" style="display: flex; gap: 4px;">' + "".join(
            f'<a class="nl" href="{h}" style="color: #C9CED6; font-size: 15px; font-weight: 500; padding: 10px 14px; border-radius: 12px;">{x}</a>'
            for h, x in [("#modes", t["nav_modes"]), ("#features", t["nav_features"]), ("#pro", t["nav_pro"]), ("/privacy/", t["nav_privacy"])]) + '</div>'
    return f'''<header style="position: sticky; top: 0; z-index: 20; padding: 16px clamp(12px, 4vw, 48px) 0;">
<nav aria-label="Main" style="max-width: 1200px; margin: 0 auto; display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 10px 10px 10px 18px; border-radius: 22px; background: rgba(20,23,29,0.55); backdrop-filter: blur(20px) saturate(170%); -webkit-backdrop-filter: blur(20px) saturate(170%); border: 1px solid rgba(255,255,255,0.09); box-shadow: inset 0 1px 0 rgba(255,255,255,0.07), 0 12px 40px rgba(0,0,0,0.35);">
<a href="{base}" aria-label="Too-Touch" style="display: flex; align-items: center; gap: 10px; color: #FFFFFF;">{logo()}{WORD}</a>
{links}
<div style="display: flex; align-items: center; gap: 8px;">{lang_picker(cur)}
<a class="btn-p get-top" href="{PLAY}" style="display: flex; align-items: center; height: 44px; padding: 0 18px; border-radius: 14px; color: #FFFFFF; font-size: 15px; font-weight: 700; white-space: nowrap; background: linear-gradient(180deg, #5C8DFF 0%, #2F6BFF 100%); box-shadow: inset 0 1px 0 rgba(255,255,255,0.35), 0 8px 24px -6px rgba(47,107,255,0.7);">{t["get_app"]}</a>
</div></nav></header>'''

def play_btn(t, center=False):
    return (f'<a class="btn-p" href="{PLAY}" style="display: inline-flex; align-items: center; gap: 14px; height: 62px; padding: 0 24px 0 10px; border-radius: 20px; color: #FFFFFF; '
            'background: linear-gradient(180deg, #5C8DFF 0%, #2F6BFF 100%); box-shadow: inset 0 1px 0 rgba(255,255,255,0.38), inset 0 0 0 1px rgba(255,255,255,0.12), 0 14px 36px -8px rgba(47,107,255,0.75), 0 2px 6px rgba(0,0,0,0.4);">'
            f'<span style="display: flex; align-items: center; justify-content: center; width: 42px; height: 42px; border-radius: 14px; background: rgba(255,255,255,0.18);">{PLAY_TRI}</span>'
            f'<span style="display: flex; flex-direction: column; align-items: flex-start; line-height: 1.15;"><span style="font-size: 12px; font-weight: 600; color: rgba(255,255,255,0.85);">{t["play_small"]}</span><span style="font-size: 18px; font-weight: 700;">Google Play</span></span>'
            f'<span style="margin-left: 6px; display: flex;">{ARROW_R}</span></a>')

def icon_tile(paths, accent="blue"):
    bg, fg = ("rgba(77,130,255,0.14)", "#8FB0FF") if accent == "blue" else ("rgba(255,122,61,0.14)", "#FFA27A")
    return f'<div style="display: flex; align-items: center; justify-content: center; width: 52px; height: 52px; border-radius: 16px; background: {bg}; color: {fg};">{svg_icon(paths)}</div>'

def h2block(label, h2):
    return (f'<div style="display: flex; flex-direction: column; gap: 14px; max-width: 760px; margin-bottom: 40px;">'
            f'<span style="font-size: 15px; font-weight: 700; color: #7FA4FF;">{label}</span>'
            f'<h2 style="margin: 0; {D} font-weight: 600; font-size: clamp(28px, 3.4vw, 46px); line-height: 1.12; letter-spacing: -0.03em;">{h2}</h2></div>')

CARD = "position: relative; overflow: hidden; display: flex; flex-direction: column; gap: 14px; padding: 32px; border-radius: 28px; border: 1px solid rgba(255,255,255,0.07);"
CARD_BG = "background: linear-gradient(180deg, #171B22 0%, #111419 100%);"
H3 = f"margin: 0; {D} font-weight: 600; font-size: 22px; line-height: 1.25; letter-spacing: -0.02em;"
P = "margin: 0; font-size: 16px; line-height: 1.6; color: #A9AFB8;"

def bridge(target, color):
    # phone ··· target, the same dotted bridge as in the logo
    pts = []
    for i in range(7):
        s = i / 6; x = (1-s)**2*30 + 2*(1-s)*s*64 + s*s*98; y = (1-s)**2*24 + 2*(1-s)*s*(-6) + s*s*24
        pts.append(f'<circle cx="{x:.1f}" cy="{y:.1f}" r="2.4"></circle>')
    tgt = ('<rect x="104" y="9" width="26" height="18" rx="3"></rect><path d="M111 35h12M117 27v8"></path>' if target == "pc"
           else '<rect x="107" y="4" width="22" height="34" rx="4"></rect><path d="M116 33h4"></path>')
    return (f'<svg width="134" height="42" viewBox="0 0 134 42" fill="none" aria-hidden="true">'
            '<g stroke="#FFFFFF" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="4" y="6" width="18" height="32" rx="4"></rect><path d="M11 33h4"></path></g>'
            f'<g fill="{color}">{"".join(pts)}</g>'
            f'<g stroke="{color}" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">{tgt}</g></svg>')

def li_list(items, color="#4D82FF", text="#D5D9E0"):
    return (f'<ul style="list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 12px; font-size: 16px; line-height: 1.45; color: {text};">'
            + "".join(f'<li style="display: flex; gap: 10px;">{CHECK(color)}<span>{x}</span></li>' for x in items) + '</ul>')

def head(lang, title, desc, path, alternates=True):
    alt = ""
    if alternates:
        alt = "".join(f'<link rel="alternate" hreflang="{l}" href="https://tootouch.app{T[l]["path"]}">' for l in LANGS) + \
              '<link rel="alternate" hreflang="x-default" href="https://tootouch.app/">'
    return f'''<!doctype html>
<html lang="{lang}">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{title}</title>
<meta name="description" content="{desc}">
<link rel="canonical" href="https://tootouch.app{path}">
{alt}
<meta name="theme-color" content="#0B0D10">
<meta property="og:type" content="website">
<meta property="og:site_name" content="Too-Touch">
<meta property="og:title" content="{title}">
<meta property="og:description" content="{desc}">
<meta property="og:url" content="https://tootouch.app{path}">
<meta property="og:image" content="https://tootouch.app/assets/og.png">
<meta name="twitter:card" content="summary_large_image">
<link rel="icon" href="/favicon.svg" type="image/svg+xml">
<link rel="icon" href="/assets/icon-192.png" sizes="192x192" type="image/png">
<link rel="apple-touch-icon" href="/assets/icon-180.png">
{FONTS}
<style>{CSS}</style>
</head>
<body>
'''

GLOWS = ('<div aria-hidden="true" style="position: absolute; top: -280px; left: -220px; width: 780px; height: 780px; border-radius: 50%; background: radial-gradient(closest-side, rgba(47,107,255,0.30), rgba(47,107,255,0)); pointer-events: none;"></div>'
         '<div aria-hidden="true" style="position: absolute; top: -220px; right: -260px; width: 720px; height: 720px; border-radius: 50%; background: radial-gradient(closest-side, rgba(255,122,61,0.18), rgba(255,122,61,0)); pointer-events: none;"></div>')
FOG = "linear-gradient(180deg, rgba(11,13,16,0.32) 0%, rgba(11,13,16,0) 32%, rgba(11,13,16,0.25) 60%, rgba(11,13,16,0.7) 100%)"
FOG_CTA = "linear-gradient(180deg, rgba(11,13,16,0.35) 0%, rgba(11,13,16,0.49) 60%, rgba(11,13,16,0.7) 100%)"
GLASS = "background: rgba(14,17,22,0.45); backdrop-filter: blur(16px); -webkit-backdrop-filter: blur(16px); border: 1px solid rgba(255,255,255,0.12);"

def page(lang):
    t = T[lang]
    trust = "".join(f'<span style="display: flex; align-items: center; gap: 6px;">{CHECK("#4D82FF", "2.4", 16)}{x}</span>' for x in t["trust"])
    hero = f'''<section style="max-width: 1200px; margin: 0 auto; padding: 56px 0 32px; display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 480px), 1fr)); gap: 56px; align-items: center;">
<div style="display: flex; flex-direction: column; gap: 26px;">
<div style="align-self: flex-start; display: flex; align-items: center; gap: 10px; padding: 8px 14px 8px 12px; border-radius: 999px; background: rgba(255,255,255,0.05); border: 1px solid rgba(255,255,255,0.10); font-size: 14px; font-weight: 600; color: #D5D9E0;"><span style="width: 8px; height: 8px; flex: none; border-radius: 50%; background: #3DDC84; box-shadow: 0 0 0 4px rgba(61,220,132,0.18);"></span>{t["chip"]}</div>
<h1 style="margin: 0; {D} font-weight: 600; font-size: clamp(32px, 4vw, 54px); line-height: 1.1; letter-spacing: -0.035em;">{t["h1"]}</h1>
<p style="margin: 0; max-width: 540px; font-size: 19px; line-height: 1.6; color: #A9AFB8;">{t["sub"]}</p>
<div style="display: flex; flex-wrap: wrap; gap: 14px;">{play_btn(t)}
<a class="btn-g" href="#modes" style="display: inline-flex; align-items: center; gap: 10px; height: 62px; padding: 0 24px; border-radius: 20px; color: #FFFFFF; font-size: 16px; font-weight: 600; background: rgba(255,255,255,0.06); border: 1px solid rgba(255,255,255,0.14);">{t["see_how"]}{ARROW_D}</a></div>
<div style="display: flex; flex-wrap: wrap; gap: 8px 20px; font-size: 14px; font-weight: 600; color: #8C93A0;">{trust}</div>
</div>
<div class="hero-card" style="position: relative; width: 100%; aspect-ratio: 23 / 25; max-height: 640px; border-radius: 32px; overflow: hidden; border: 1px solid rgba(255,255,255,0.08); box-shadow: 0 40px 100px -40px rgba(0,0,0,0.9);">
<img src="/assets/hero.jpg" alt="" style="position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover;">
<div aria-hidden="true" style="position: absolute; left: 0; right: 0; bottom: 0; height: 60%; backdrop-filter: blur(10px); -webkit-backdrop-filter: blur(10px); mask-image: linear-gradient(to top, #000 35%, transparent); -webkit-mask-image: linear-gradient(to top, #000 35%, transparent);"></div>
<div aria-hidden="true" style="position: absolute; inset: 0; background: {FOG};"></div>
<img src="/assets/trackpad.png" alt="{t["alt_trackpad"]}" width="883" height="1293" fetchpriority="high" style="position: absolute; top: 15%; left: 6%; width: 46%; max-width: 262px; height: auto; transform: rotate(-7deg); filter: drop-shadow(0 40px 60px rgba(0,0,0,0.65));">
<img src="/assets/remote.png" alt="{t["alt_remote"]}" width="883" height="1293" style="position: absolute; top: 21%; right: 6%; width: 43%; max-width: 244px; height: auto; transform: rotate(7deg); filter: drop-shadow(0 40px 60px rgba(0,0,0,0.65));">
<div style="position: absolute; top: 18px; left: 18px; right: 18px; display: flex; flex-wrap: wrap; justify-content: space-between; gap: 8px;"><div class="hc" style="display: flex; align-items: center; gap: 8px; padding: 8px 12px; border-radius: 14px; {GLASS} font-size: 14px; font-weight: 700; color: #FFFFFF;"><span style="color: #8FB0FF; display: flex;">{svg_icon(I_MONITOR, 18, "2")}</span>{t["hero_left"]}</div>
<div class="hc" style="display: flex; align-items: center; gap: 8px; padding: 8px 12px; border-radius: 14px; {GLASS} font-size: 14px; font-weight: 700; color: #FFFFFF;"><span style="color: #FFA27A; display: flex;">{svg_icon(I_PHONE, 18, "2")}</span>{t["hero_right"]}</div></div>
<div style="position: absolute; left: 22px; right: 22px; bottom: 22px; display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 10px 12px; padding: 14px 16px; border-radius: 20px; {GLASS}">
<span style="font-size: 15px; font-weight: 700; color: #FFFFFF;">{t["hero_panel"]}</span>
<span style="display: flex; flex-wrap: wrap; gap: 8px;"><span style="padding: 6px 11px; border-radius: 10px; background: #2F6BFF; font-size: 13px; font-weight: 700; color: #FFFFFF;">{t["pill1"]}</span><span style="padding: 6px 11px; border-radius: 10px; background: #E8692F; font-size: 13px; font-weight: 700; color: #FFFFFF;">{t["pill2"]}</span></span>
</div></div></section>'''

    def mode_card(n, accent, target, img, alt):
        glow = "rgba(47,107,255,0.22)" if accent == "blue" else "rgba(255,122,61,0.20)"
        col = "#4D82FF" if accent == "blue" else "#FF8A52"
        tag_bg = "rgba(77,130,255,0.14)" if accent == "blue" else "rgba(255,122,61,0.14)"
        tag_fg = "#A9C1FF" if accent == "blue" else "#FFB08C"
        return f'''<div class="card" style="{CARD} gap: 18px; padding: 36px 36px 0; background: radial-gradient(90% 60% at 100% 0%, {glow}, rgba(0,0,0,0) 70%), linear-gradient(180deg, #171B22 0%, #111419 100%);">
<div style="display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 12px;"><span style="padding: 7px 12px; border-radius: 999px; background: {tag_bg}; font-size: 13px; font-weight: 700; color: {tag_fg};">{t[f"m{n}_tag"]}</span>
<span style="display: flex; align-items: center; gap: 10px; font-size: 13px; font-weight: 600; color: #8C93A0;">{bridge(target, col)}</span></div>
<h3 style="margin: 0; {D} font-weight: 600; font-size: clamp(22px, 2.2vw, 28px); line-height: 1.2; letter-spacing: -0.02em;">{t[f"m{n}_h3"]}</h3>
<p style="{P} font-size: 17px;">{t[f"m{n}_p"]}</p>
{li_list(t[f"m{n}_li"], col)}
<div style="position: relative; margin-top: auto; height: 260px; display: flex; justify-content: center;">
<img src="/assets/{img}.png" alt="{alt}" loading="lazy" width="883" height="1293" style="position: absolute; top: 28px; width: 250px; height: auto; filter: drop-shadow(0 30px 50px rgba(0,0,0,0.6));">
<div aria-hidden="true" style="position: absolute; left: -36px; right: -36px; bottom: 0; height: 170px; background: linear-gradient(180deg, rgba(17,20,25,0) 0%, #111419 85%);"></div>
</div></div>'''
    modes = (f'<section id="modes" style="max-width: 1200px; margin: 0 auto; padding: 64px 0 32px;">{h2block(t["m_label"], t["m_h2"])}'
             f'<div class="two" style="display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 20px;">'
             f'{mode_card(1, "blue", "pc", "trackpad", t["alt_trackpad"])}{mode_card(2, "orange", "tab", "remote", t["alt_remote"])}</div></section>')

    os_chips = "".join(f'<span style="padding: 8px 12px; border-radius: 10px; background: rgba(255,255,255,0.06); font-size: 14px; font-weight: 600; color: #D5D9E0;">{x}</span>'
                       for x in ["Windows", "macOS", "Linux", "ChromeOS", "Android TV"])
    steps_arrow = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="#5B6270" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M5 12h14M13 6l6 6-6 6"></path></svg>'
    c1, c2, c3 = t["c_steps"]
    bento = f'''<section id="features" style="max-width: 1200px; margin: 0 auto; padding: 64px 0 32px;">{h2block(t["f_label"], t["f_h2"])}
<div class="bento" style="display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 20px;">
<div class="card s2" style="grid-column: span 2; {CARD} flex-direction: row; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 24px; padding: 36px; background: radial-gradient(70% 90% at 100% 0%, rgba(47,107,255,0.22), rgba(47,107,255,0) 70%), linear-gradient(180deg, #171B22 0%, #111419 100%);">
<div style="flex: 1 1 340px; display: flex; flex-direction: column; gap: 14px;">{icon_tile(I_MONITOR)}<h3 style="{H3} font-size: 24px;">{t["a_h3"]}</h3><p style="{P}">{t["a_p"]}</p><div style="display: flex; flex-wrap: wrap; gap: 8px; margin-top: 6px;">{os_chips}</div></div>
<div style="flex: 0 0 auto; display: flex; flex-direction: column; align-items: center; gap: 4px; padding: 0 24px;"><span style="{D} font-weight: 700; font-size: 150px; line-height: 1; letter-spacing: -0.05em; color: #FFFFFF; text-shadow: 0 0 60px rgba(77,130,255,0.65);">0</span><span style="font-size: 15px; font-weight: 600; color: #A9AFB8; text-align: center;">{t["a_zero"]}</span></div></div>
<div class="card" style="{CARD} {CARD_BG}">{icon_tile(I_FINGERS)}<h3 style="{H3}">{t["b_h3"]}</h3><p style="{P}">{t["b_p"]}</p>
<div aria-hidden="true" style="display: flex; justify-content: center; align-items: flex-start; gap: 26px; height: 96px; margin-top: auto; padding-top: 12px;">
<div style="display: flex; flex-direction: column; align-items: center; margin-top: 18px;"><span style="width: 20px; height: 20px; border-radius: 50%; background: #FFFFFF; box-shadow: 0 0 0 9px rgba(255,255,255,0.08);"></span><span style="width: 2px; height: 52px; background: linear-gradient(180deg, rgba(255,255,255,0.5), rgba(255,255,255,0));"></span></div>
<div style="display: flex; flex-direction: column; align-items: center;"><span style="width: 20px; height: 20px; border-radius: 50%; background: #FFFFFF; box-shadow: 0 0 0 9px rgba(255,255,255,0.08);"></span><span style="width: 2px; height: 66px; background: linear-gradient(180deg, rgba(255,255,255,0.5), rgba(255,255,255,0));"></span></div>
<div style="display: flex; flex-direction: column; align-items: center; margin-top: 10px;"><span style="width: 20px; height: 20px; border-radius: 50%; background: #FFFFFF; box-shadow: 0 0 0 9px rgba(255,255,255,0.08);"></span><span style="width: 2px; height: 58px; background: linear-gradient(180deg, rgba(255,255,255,0.5), rgba(255,255,255,0));"></span></div>
</div></div>
<div class="card" style="{CARD} {CARD_BG}">{icon_tile(I_LOCK)}<h3 style="{H3}">{t["d_h3"]}</h3><p style="{P}">{t["d_p"]}</p></div>
<div class="card" style="{CARD} gap: 10px; background: radial-gradient(80% 70% at 100% 0%, rgba(255,122,61,0.20), rgba(255,122,61,0) 70%), linear-gradient(180deg, #171B22 0%, #111419 100%);">{icon_tile(I_TAG, "orange")}<span style="{D} font-weight: 700; font-size: 54px; line-height: 1.05; letter-spacing: -0.04em; margin-top: 6px;">$0.99</span><h3 style="{H3}">{t["e_h3"]}</h3><p style="{P}">{t["e_p"]}</p></div>
<div class="card" style="{CARD} {CARD_BG}">{icon_tile(I_RECYCLE, "orange")}<h3 style="{H3}">{t["g_h3"]}</h3><p style="{P}">{t["g_p"]}</p></div>
<div class="card s3" style="grid-column: span 3; {CARD} {CARD_BG} flex-direction: row; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 24px; padding: 32px 36px;">
<div style="flex: 1 1 340px; display: flex; flex-direction: column; gap: 14px;">{icon_tile(I_BT)}<h3 style="{H3} font-size: 24px;">{t["c_h3"]}</h3><p style="{P}">{t["c_p"]}</p></div>
<div style="flex: 0 1 auto; display: flex; flex-wrap: wrap; align-items: center; gap: 10px;">
<span style="padding: 12px 16px; border-radius: 14px; background: rgba(255,255,255,0.06); font-size: 15px; font-weight: 600; color: #D5D9E0;">{c1}</span>{steps_arrow}
<span style="padding: 12px 16px; border-radius: 14px; background: rgba(255,255,255,0.06); font-size: 15px; font-weight: 600; color: #D5D9E0;">{c2}</span>{steps_arrow}
<span style="display: flex; align-items: center; gap: 8px; padding: 12px 16px; border-radius: 14px; background: rgba(61,220,132,0.12); font-size: 15px; font-weight: 700; color: #7FE9AE;"><span style="width: 8px; height: 8px; border-radius: 50%; background: #3DDC84;"></span>{c3}</span>
</div></div></div></section>'''

    step = lambda num, col, h, p: (f'<div style="display: flex; flex-direction: column; gap: 12px; padding: 28px; border-radius: 24px; background: rgba(255,255,255,0.03); border: 1px solid rgba(255,255,255,0.07);">'
                                  f'<span style="{D} font-weight: 600; font-size: 40px; line-height: 1; color: {col};">{num}</span>'
                                  f'<h3 style="margin: 0; font-size: 20px; font-weight: 700;">{h}</h3><p style="{P}">{p}</p></div>')
    how = (f'<section id="how" style="max-width: 1200px; margin: 0 auto; padding: 64px 0 32px;">{h2block(t["h_label"], t["h_h2"])}'
           '<div style="display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 280px), 1fr)); gap: 20px;">'
           f'{step("01", "#4D82FF", t["s1_h"], t["s1_p"])}{step("02", "#4D82FF", t["s2_h"], t["s2_p"])}{step("03", "#FF7A3D", t["s3_h"], t["s3_p"])}</div></section>')

    pro = f'''<section id="pro" style="max-width: 1200px; margin: 0 auto; padding: 64px 0 32px;">{h2block(t["p_label"], t["p_h2"])}
<div class="two" style="display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 20px;">
<div style="display: flex; flex-direction: column; gap: 22px; padding: 36px; border-radius: 28px; background: #111419; border: 1px solid rgba(255,255,255,0.07);">
<div style="display: flex; flex-direction: column; gap: 6px;"><span style="font-size: 18px; font-weight: 700; color: #D5D9E0;">{t["free"]}</span><span style="{D} font-weight: 700; font-size: 48px; line-height: 1.1; letter-spacing: -0.04em;">$0 <span style="font-family: 'Manrope', sans-serif; font-size: 16px; font-weight: 600; letter-spacing: 0; color: #8C93A0;">{t["forever"]}</span></span></div>
{li_list(t["free_li"], "#8C93A0")}
<a class="btn-g" href="{PLAY}" style="margin-top: auto; display: flex; align-items: center; justify-content: center; text-align: center; min-height: 56px; padding: 0 16px; border-radius: 18px; color: #FFFFFF; font-size: 16px; font-weight: 700; background: rgba(255,255,255,0.06); border: 1px solid rgba(255,255,255,0.14);">{t["free_btn"]}</a></div>
<div style="position: relative; display: flex; flex-direction: column; gap: 22px; padding: 36px; border-radius: 28px; background: radial-gradient(120% 70% at 50% 0%, rgba(47,107,255,0.24), rgba(47,107,255,0) 65%), #111419; border: 1px solid rgba(77,130,255,0.55); box-shadow: 0 30px 80px -30px rgba(47,107,255,0.55);">
<div style="display: flex; flex-direction: column; gap: 6px;"><div style="display: flex; align-items: center; justify-content: space-between; gap: 12px;"><span style="font-size: 18px; font-weight: 700;">Pro</span><span style="padding: 6px 12px; border-radius: 999px; background: rgba(255,122,61,0.16); font-size: 13px; font-weight: 700; color: #FFB08C;">{t["pro_badge"]}</span></div><span style="{D} font-weight: 700; font-size: 48px; line-height: 1.1; letter-spacing: -0.04em;">$0.99 <span style="font-family: 'Manrope', sans-serif; font-size: 16px; font-weight: 600; letter-spacing: 0; color: #A9AFB8;">{t["once"]}</span></span></div>
{li_list(t["pro_li"], "#4D82FF", "#FFFFFF")}
<a class="btn-p" href="{PLAY}" style="margin-top: auto; display: flex; align-items: center; justify-content: center; text-align: center; gap: 10px; min-height: 56px; padding: 0 16px; border-radius: 18px; color: #FFFFFF; font-size: 16px; font-weight: 700; background: linear-gradient(180deg, #5C8DFF 0%, #2F6BFF 100%); box-shadow: inset 0 1px 0 rgba(255,255,255,0.38), inset 0 0 0 1px rgba(255,255,255,0.12), 0 14px 36px -8px rgba(47,107,255,0.75);">{t["pro_btn"]}{ARROW_R}</a></div>
</div></section>'''

    cta = f'''<section id="get" style="max-width: 1200px; margin: 0 auto; padding: 64px 0 56px;">
<div style="position: relative; overflow: hidden; border-radius: 36px; border: 1px solid rgba(255,255,255,0.08); min-height: 440px; display: flex; align-items: center; justify-content: center; text-align: center; padding: 64px 24px;">
<img src="/assets/hero.jpg" alt="" loading="lazy" style="position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover;">
<div aria-hidden="true" style="position: absolute; inset: 0; backdrop-filter: blur(10px); -webkit-backdrop-filter: blur(10px); mask-image: linear-gradient(to top, #000 20%, transparent 90%); -webkit-mask-image: linear-gradient(to top, #000 20%, transparent 90%);"></div>
<div aria-hidden="true" style="position: absolute; inset: 0; background: {FOG_CTA};"></div>
<div style="position: relative; display: flex; flex-direction: column; align-items: center; gap: 22px; max-width: 680px;">
<div style="display: flex; align-items: center; justify-content: center; width: 80px; height: 80px; border-radius: 22px; background: #FFFFFF; box-shadow: 0 20px 50px rgba(0,0,0,0.45);">{logo(62, 52, "#111418")}</div>
<h2 style="margin: 0; {D} font-weight: 600; font-size: clamp(28px, 3.8vw, 50px); line-height: 1.1; letter-spacing: -0.035em;">{t["cta_h2"]}</h2>
<p style="margin: 0; font-size: 18px; line-height: 1.6; color: #C9CED6;">{t["cta_p"]}</p>
{play_btn(t)}
<span style="font-size: 14px; font-weight: 500; color: #A9AFB8;">Android 9+ · Bluetooth</span>
</div></div></section>'''

    footer = f'''<footer style="max-width: 1200px; margin: 0 auto; padding: 32px 0 48px; display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 20px; border-top: 1px solid rgba(255,255,255,0.07);">
<div style="display: flex; align-items: center; gap: 12px;">{WORD}<span style="font-size: 14px; color: #8C93A0;">{t["made"]}</span></div>
<div style="display: flex; flex-wrap: wrap; align-items: center; gap: 8px 24px; font-size: 14px;">
<a href="/privacy/" style="color: #C9CED6;">{t["privacy"]}</a>
<a href="mailto:support@tootouch.app" style="color: #C9CED6;">support@tootouch.app</a>
<span style="color: #8C93A0;">© 2026 Too-Touch</span></div></footer>'''

    body = (f'<div style="position: relative; min-height: 100vh; background: #0B0D10; color: #FFFFFF; font-family: \'Manrope\', system-ui, sans-serif; overflow-x: clip;">{GLOWS}'
            f'{nav(lang)}<main style="position: relative; padding: 0 clamp(16px, 4vw, 48px);">{hero}{modes}{bento}{how}{pro}{cta}{footer}</main></div>')
    return head(lang, t["title"], t["desc"], t["path"]) + body + SCRIPT + "\n</body>\n</html>\n"

# ---------- write ----------
out.mkdir(parents=True, exist_ok=True)
for l in LANGS:
    d = out / T[l]["path"].strip("/") if l != "en" else out
    d.mkdir(parents=True, exist_ok=True)
    (d / "index.html").write_text(page(l))

# privacy (English text, any language picker goes to the home pages)
md = (repo / "PRIVACY.md").read_text()
html = markdown.markdown(md, extensions=["extra", "sane_lists", "nl2br"])
html = re.sub(r'(https://[^\s<]+)', r'<a href="\1">\1</a>', html)
html = html.replace('support@tootouch.app', '<a href="mailto:support@tootouch.app">support@tootouch.app</a>')
pcss = """
.doc{max-width:760px;margin:0 auto;padding:48px 0 80px;font-size:17px;line-height:1.7;color:#C9CED6}
.doc h1{font-family:'Unbounded','Manrope',sans-serif;font-weight:600;font-size:clamp(30px,4vw,44px);line-height:1.15;letter-spacing:-.03em;color:#fff;margin:0 0 8px}
.doc h2{font-family:'Unbounded','Manrope',sans-serif;font-weight:600;font-size:24px;letter-spacing:-.02em;color:#fff;margin:48px 0 12px}
.doc h3{font-size:19px;color:#fff;margin:32px 0 8px}
.doc strong{color:#fff}.doc li{margin:6px 0}.doc a{word-break:break-word}
"""
(out / "privacy").mkdir(exist_ok=True)
ptitle, pdesc = "Privacy Policy — Too-Touch", "How the Too-Touch app handles your information: no accounts, no servers, no ads, no analytics."
(out / "privacy" / "index.html").write_text(
    head("en", ptitle, pdesc, "/privacy/", alternates=False).replace("</style>", pcss + "</style>")
    + f'<div style="position: relative; min-height: 100vh; background: #0B0D10; color: #FFFFFF; font-family: \'Manrope\', system-ui, sans-serif; overflow-x: clip;">{GLOWS}{nav("en", home_links=False)}'
    + f'<main style="position: relative; padding: 0 clamp(16px, 4vw, 48px);"><article class="doc">{html}</article></main></div>' + SCRIPT + "\n</body>\n</html>\n")

(out / "404.html").write_text(head("en", "Page not found — Too-Touch", T["en"]["desc"], "/404.html", alternates=False)
    + '<main style="min-height:100vh;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:20px;background:#0B0D10;color:#fff;font-family:Manrope,system-ui,sans-serif;text-align:center;padding:24px"><h1 style="margin:0;font-family:Unbounded,Manrope,sans-serif;font-weight:600;font-size:40px">Page not found</h1><a class="btn-g" href="/" style="display:flex;align-items:center;height:52px;padding:0 22px;border-radius:16px;color:#fff;font-weight:700;background:rgba(255,255,255,.06);border:1px solid rgba(255,255,255,.14)">Back to Too-Touch</a></main>\n</body>\n</html>\n')

(out / "assets").mkdir(exist_ok=True)
shutil.copy(assets_in / "hero-photo.jpg", out / "assets" / "hero.jpg")
shutil.copy(assets_in / "trackpad-phone.png", out / "assets" / "trackpad.png")
shutil.copy(assets_in / "remote-phone.png", out / "assets" / "remote.png")
shutil.copy(repo / "docs/play/graphics/feature-graphic-1024x500.png", out / "assets" / "og.png")
ic = Image.open(repo / "docs/play/graphics/store-icon-512.png").convert("RGBA")
ic.resize((192, 192), Image.LANCZOS).save(out / "assets" / "icon-192.png", optimize=True)
ic.resize((180, 180), Image.LANCZOS).save(out / "assets" / "icon-180.png", optimize=True)
(out / "favicon.svg").write_text(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100"><rect width="100" height="100" rx="22" fill="#fff"/><g transform="translate(50 50) scale(1.18) translate(-50 -50)"><g fill="#111418">{DOTS}</g><g fill="#2F6BFF">{TEES}</g><g fill="#FF7A3D">{TEES2}</g></g></svg>\n')
(out / "CNAME").write_text("tootouch.app\n")
(out / ".nojekyll").write_text("")
(out / "robots.txt").write_text("User-agent: *\nAllow: /\nSitemap: https://tootouch.app/sitemap.xml\n")
urls = ["/", "/uk/", "/ru/", "/privacy/"]
(out / "sitemap.xml").write_text('<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">' + "".join(f"<url><loc>https://tootouch.app{u}</loc></url>" for u in urls) + "</urlset>\n")
(out / "README.md").write_text("# tootouch.app\n\nStatic site for Too-Touch (en, uk, ru), published by GitHub Pages from this branch. The privacy page is generated from PRIVACY.md.\n")
print("ok")
