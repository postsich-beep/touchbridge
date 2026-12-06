# Too-Touch — скриншоты для Google Play

Обновлено 06.12.2026. Четыре готовых скриншота 1080×1920 (PNG) — в `graphics/`, исходники — в `graphics/src/`.
Тексты карточки — `listing-<язык>.txt`.

## Готовые картинки (порядок = порядок в карточке)

| № | Файл | Подпись (en) | Что на экране |
|---|---|---|---|
| 1 | `graphics/screenshot-1-trackpad.png` | Your phone becomes a touchpad and mouse · For a computer, laptop or TV over Bluetooth | «Тачпад для компьютера» подключён: имя компьютера, подсказка жестов (жесты 3–4 пальцами помечены PRO), жест тремя пальцами вверх → «Window overview», кнопки снизу |
| 2 | `graphics/screenshot-2-connect.png` | Nothing to install on the computer · It sees your phone as a Bluetooth mouse | Экран до подключения: знак, шаги «How to connect»; поверх — карточка «на компьютере»: новое Bluetooth-устройство Too-Touch, «Connect» |
| 3 | `graphics/screenshot-3-roles.png` | One app: a trackpad or a remote · Pick what this phone will do | Первый экран: «What will this phone do?», плитки «Computer trackpad», «Remote», «Screen» |
| 4 | `graphics/screenshot-4-remote.png` | A remote for your second phone · Control a phone on a stand from the sofa | Роль «Пульт»: подключено к телефону на подставке, режимы 1 Screen / 2 Mouse / 3 Feed, плитки, поверхность, кнопки снизу |

Первым идёт тачпад компьютера: ради него приложение ищут в магазине (так же устроен и первый экран приложения).

**Это макеты, нарисованные по коду 1.7** (`HidActivity`, `MainActivity`, `PadActivity`; тексты — английские строки приложения,
значки — `IconSet.kt`, знак — `tools/logo.py`). Отличия от настоящего экрана, сделанные намеренно, чтобы не было чужих брендов:
- в строке под именем компьютера вместо названия системы — «Connected · link 11 ms»;
- на плитке «Computer trackpad» — «…for a computer or TV» вместо «…for Windows, Mac or TV».
Когда версия 1.7 будет на телефоне, макеты можно заменить настоящими снимками экрана (Play советует показывать настоящий
интерфейс): в `screenshots.html` вместо блока `.ui` вставить `<img>` со снимком, подпись сверху останется.

Подписи к картинкам для незрячих (alt text, до 140 знаков) — вписать в консоли:
1. Too-Touch computer trackpad: connected to a PC, gesture hints and a three-finger swipe up opening window overview
2. Connecting the phone to a computer over Bluetooth: three steps, the computer finds Too-Touch as a mouse
3. Start screen: choose Computer trackpad, Remote or Screen
4. Remote for a second phone: Mouse mode, tiles and a touch surface

## Как пересобрать
```bash
pip install playwright            # браузер: PLAYWRIGHT_BROWSERS_PATH=/opt/pw-browsers или python3 -m playwright install chromium
python3 docs/play/graphics/src/render.py
```
`render.py` открывает `screenshots.html?s=1…4` и сохраняет `graphics/screenshot-<n>-<имя>.png`. Шрифт Manrope берётся из
`app/src/main/assets/fonts` (скрипт проверяет, что он загрузился). Подпись меняется прямо в `screenshots.html` (блок `.head`).

## Оформление (стиль 1.5)
Фон #0B0D10 с лёгким синим свечением за экраном, сверху знак и «Too-Touch», подпись белым Manrope 80 px, вторая строка #A9AFB8.
Экран телефона — 880×1290 px со скруглением 56 px (24 dp), без рамки устройства; внутри интерфейс в dp, увеличенный в 2 раза:
поверхности #15181D / #1F232A, акцент #4D82FF, скругления 8 / 14 / 24 dp, строка состояния чистая (полная батарея, без уведомлений).

## Требования Play (проверено 06.12.2026)
- Телефон: от 2 до 8 скриншотов, PNG или JPEG до 8 МБ, сторона от 320 до 3840 px, 16:9 или 9:16.
- Для рекомендаций: не меньше 4 скриншотов от 1080 px — у нас 4 × 1080×1920.
- Подпись — только если нужна, не больше 20% картинки (у нас блок подписи ≈ 18% высоты), без мелкого шрифта;
  отдельные картинки для каждого языка с текстом.
- Скриншоты должны показывать настоящий интерфейс (снятый с экрана); без пальцев и людей. Точки касания на картинках 1 и 4 —
  как системный показ касаний, не руки.
- Строка состояния чистая: полная батарея, Wi‑Fi и связь, без уведомлений и оператора.
- Нельзя: «best», «#1», «free», цену, скидки, призывы «скачайте», значки магазинов, логотипы и названия чужих брендов.
- Значок 512×512 PNG 32 бита — `graphics/store-icon-512.png`; обложка 1024×500 — `graphics/feature-graphic-1024x500*.png`.

## Подписи для ru и uk (если делать отдельные наборы)
| № | ru | uk |
|---|---|---|
| 1 | Телефон — тачпад и мышь · Для компьютера, ноутбука и ТВ по Bluetooth | Телефон — тачпад і миша · Для комп'ютера, ноутбука й ТВ через Bluetooth |
| 2 | На компьютер ничего ставить не нужно · Он видит телефон как Bluetooth-мышь | На комп'ютер нічого встановлювати не треба · Він бачить телефон як Bluetooth-мишу |
| 3 | Одно приложение: тачпад или пульт · Выберите, что будет делать телефон | Один застосунок: тачпад або пульт · Виберіть, що робитиме телефон |
| 4 | Пульт для второго телефона · Управляйте телефоном на подставке с дивана | Пульт для другого телефона · Керуйте телефоном на підставці з дивана |

Для них нужны и русские/украинские тексты внутри экрана — проще снять настоящие снимки 1.7 на телефоне с этим языком.

## Источники
- Preview assets: https://support.google.com/googleplay/android-developer/answer/9866151
- Best practices for your store listing: https://support.google.com/googleplay/android-developer/answer/13393723
- Metadata policy: https://support.google.com/googleplay/android-developer/answer/9898842
