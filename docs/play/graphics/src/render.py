#!/usr/bin/env python3
"""
Скриншоты Google Play из screenshots.html → docs/play/graphics/screenshot-<n>-<имя>.png (1080×1920, PNG 24 бита).

  pip install playwright && python3 -m playwright install chromium   (или PLAYWRIGHT_BROWSERS_PATH=/opt/pw-browsers)
  python3 docs/play/graphics/src/render.py
"""
import os
from playwright.sync_api import sync_playwright

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.dirname(HERE)
SRC = "file://" + os.path.join(HERE, "screenshots.html")


def main():
    with sync_playwright() as p:
        # шрифты лежат в app/src/main/assets/fonts — странице с file:// нужен доступ к соседним файлам
        browser = p.chromium.launch(args=["--allow-file-access-from-files"])
        page = browser.new_page(viewport={"width": 1080, "height": 1920}, device_scale_factor=1)
        for n in range(1, 5):
            page.goto(f"{SRC}?s={n}")
            page.wait_for_function("window.__ready === true")
            ok = page.evaluate("document.fonts.check('600 16px Manrope') && document.fonts.check('400 16px Manrope')")
            if not ok:
                raise SystemExit("Шрифт Manrope не загрузился — проверьте путь к app/src/main/assets/fonts")
            shot = page.locator(f'.shot[data-s="{n}"]')
            name = shot.get_attribute("data-name")
            path = os.path.join(OUT, f"screenshot-{n}-{name}.png")
            shot.screenshot(path=path, omit_background=False)
            print("  ", os.path.relpath(path, os.path.dirname(os.path.dirname(OUT))))
        browser.close()


if __name__ == "__main__":
    main()
