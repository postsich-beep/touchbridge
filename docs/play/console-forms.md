# Too-Touch → Play Console: что вписать (черновик 06.12.2026)

Короткая шпаргалка по формам консоли под новые решения: имя **Too-Touch**, приложение **платное, $0.99**.
Подробные обоснования (по коду) — в `data-safety.md` и `compliance.md`: там старое имя TouchBridge, по смыслу ответы те же.
Требования Play проверены 06.12.2026 (ссылки внизу).

## 1. Создание приложения
| Поле | Ответ |
|---|---|
| App name | `Too-Touch: тачпад и мышь` (для английской карточки — `Too-Touch: Touchpad & Mouse`) |
| Default language | решает Алексей: русский или English (United States) — от этого зависит, какая карточка основная |
| App or game | App |
| **Free or paid** | **Paid**. Бесплатное потом платным сделать нельзя — выбрать сразу |
| Declarations | согласиться с Developer Program Policies и US export laws |

## 2. Цена
Monetize → App pricing → **$0.99** (Play сам пересчитает в валюты стран). Нужен платёжный профиль продавца — до этого платное приложение не выпустить.

## 3. Тестирование перед выпуском (личный аккаунт)
- Аккаунты, созданные после 13.11.2023: **закрытый тест, не меньше 12 тестировщиков, подписаны без перерыва не меньше 14 дней**, потом «Apply for production». Проверка заявки — обычно до 7 дней.
- **Важно для платного приложения:** в закрытом и открытом тесте тестировщики **покупают** платное приложение; во внутреннем тесте (до 100 человек) ставят **бесплатно**. Значит, 12 человек для обязательного закрытого теста платят по $0.99. Как с этим поступить (оплатить им, вернуть деньги позже) — решает Алексей. Возвращать деньги до одобрения рискованно: Play может забрать приложение у тестировщика, и его 14 дней прервутся.
- Себе и знакомым для проверки — внутренний тест (бесплатно).

## 4. App content
| Форма | Ответ |
|---|---|
| Privacy policy | `https://github.com/postsich-beep/touchbridge/blob/main/PRIVACY.md` (после слияния PR с новым именем). **Добавить в политику почту** — ждёт Алексея |
| App access | «All functionality is available without special access» + текст для проверяющих ниже |
| Ads | No |
| Content rating (IARC) | All Other App Types. Насилие, секс, лексика, наркотики, азартные игры — No. Users interact / exchange content — **No** (связь только между своими устройствами). Shares location — No. Unrestricted internet / browser — No. **Digital purchases — No, если Pro в версии для Play убран; Yes, если Pro остаётся** (покупка внутри приложения). Цена самого приложения покупкой внутри не считается |
| Target audience | 18+ (можно добавить 13–17). До 13 **не** выбирать — иначе программа Families |
| Data safety | **No data collected, no data shared** — обоснование в `data-safety.md` |
| Advertising ID | No |
| Government / Financial features / Health / News | No / None / No / No |
| Accessibility API | декларация — `compliance.md` §4 (заменить TouchBridge на Too-Touch). Служба нужна только роли «Экран»; тачпад для компьютера её не использует |
| Foreground service (connectedDevice) | `compliance.md` §5 (то же — заменить имя). Только связь «Тач-панель → Экран»; экран компьютера фоновую службу не запускает |
| Категория | Tools (запасной вариант — Productivity). Контактная почта обязательна |

### Текст для проверяющих (App access → Instructions, по-английски)
> Too-Touch has two uses. No account or login is needed; all functionality is available without special access.
>
> 1) Trackpad for a computer — one phone with Android 9 or newer and a computer, Mac or TV with Bluetooth. Open the app → "Trackpad for a computer". On the computer open Bluetooth settings → Add device → choose "Too-Touch" → confirm the pairing on both screens. The phone now works as a touchpad, mouse and keyboard. The computer reconnects by itself next time.
>
> 2) Remote for a second Android device — install the app on both devices. Device A: "Screen" → read the disclosure → "I agree" → turn on Too-Touch in Accessibility settings. Device B: "Touchpad" → select device A → enter the 6-digit code shown on A.
>
> Demo video: <link>

## 5. Карточка магазина — что где лежит
| Что | Файл | Где сделано |
|---|---|---|
| Название, краткое и полное описание ru/uk/en | `listing-ru.txt`, `listing-uk.txt`, `listing-en.txt` | PR #5 |
| Значок 512×512 (PNG 32 бита) | `graphics/store-icon-512.png` | PR #3 |
| Обложка 1024×500 (PNG 24 бита) | `graphics/feature-graphic-1024x500.png` (en), `…-ru.png`, `…-uk.png`; исходник `graphics/feature-graphic.html` | этот PR |
| Скриншоты 4–8 шт., 1080×1920 | список и подписи — `screenshots.md` | снимать после выпуска нового стиля |

## Источники
- Create and set up your app: https://support.google.com/googleplay/android-developer/answer/9859152
- Set up an open, closed or internal test (платные приложения в тестах): https://support.google.com/googleplay/android-developer/answer/9845334
- Testing requirements for new personal developer accounts: https://support.google.com/googleplay/android-developer/answer/14151465
- Preview assets (значок, обложка, скриншоты): https://support.google.com/googleplay/android-developer/answer/9866151
