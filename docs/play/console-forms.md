# Too-Touch → Play Console: что вписать

Обновлено 06.12.2026 по решениям Алексея (22:20): имя **Too-Touch**, приложение **бесплатное**, **Too-Touch Pro** — разовая
покупка в приложении ($0.99, товар `touchbridge_pro`), 10 дней полного Pro при первом запуске, основной язык карточки — English,
Play App Signing ключом Google. Порядок действий — `STEPS.md`. Подробные обоснования по коду — `compliance.md` и `data-safety.md`.
Требования Play проверены 06.12.2026 (ссылки внизу). «ВПИШИТЕ» — то, что знает только Алексей.

> **12.12.2026: до апреля 2027 Pro бесплатен для всех, продаж и пробного нет** (ФОП остаётся на 2-й группе).
> Товар Pro (§2 ниже), лицензионное тестирование и платёжный профиль — к апрелю. Подробно и как включить продажу —
> [`PRO-SALES-APRIL.md`](PRO-SALES-APRIL.md).

> Content rating (IARC): пока продаж нет — «Digital purchases» **No**.

## 1. Создание приложения (Home → Create app)
| Поле | Ответ |
|---|---|
| App name | `Too-Touch: Touchpad & Mouse` (27 знаков). Переводы названия — в `listing-<язык>.txt` |
| Default language | **English (United States) – en-US** |
| App or game | App |
| Free or paid | **Free.** Деньги приносит Pro внутри приложения. Бесплатное приложение потом нельзя сделать платным — это и не нужно |
| Declarations | согласиться с Developer Program Policies и US export laws |

## 2. Монетизация
**App pricing:** Free.

**Товар Pro** — Monetize with Play → Products → **One-time products** → Create one-time product.
Раздел появится, когда в консоль загружен AAB с Play Billing (наш `touchbridge-play.aab`) и подключён платёжный профиль продавца.

| Поле | Значение |
|---|---|
| Product ID | **`touchbridge_pro`** — ровно так, его ждёт код. Поменять или использовать снова потом нельзя |
| Name | `Too-Touch Pro` |
| Description (en) | `Gestures, keyboard and voice typing, several computers. One-time purchase` |
| Перевод ru | `Too-Touch Pro` · `Жесты, клавиатура и голосовой ввод, несколько компьютеров. Разовая покупка` |
| Перевод uk | `Too-Touch Pro` · `Жести, клавіатура й голосове введення, кілька комп'ютерів. Разова покупка` |
| Tax, compliance, and programs | оставить как предлагает консоль (цифровой товар в приложении) |
| Purchase option ID | `buy` |
| Purchase type | **Buy** (не Rent). Первый вариант Buy консоль сама отмечает «backwards compatible» — так и оставить |
| Цена | Set prices → **$0.99 USD**, остальные страны Play пересчитает сам (Bulk edit pricing — если хочется поправить вручную) |
| Доступность | все страны, где есть приложение (решение по RU/BY — `countries.md`) |
| Статус | **Activate** — и товар, и вариант покупки (черновик приложение не видит) |

10 дней пробного Pro делает само приложение (не Play): в консоли для этого ничего настраивать не нужно.

## 3. Тестирование перед выпуском (личный аккаунт)
| Что | Где | Кто и зачем |
|---|---|---|
| Внутренний тест | Test and release → Testing → Internal testing | до 100 человек, сборка доступна через минуты, проверки Google ждать не нужно. Алексей и 1–2 знакомых |
| Лицензионное тестирование | Settings (Manage account) → Play apps settings → Monetization settings → **License testing** | все, кто проверяет Pro: покупка проходит с тестовой картой, деньги не списываются. Аккаунт владельца — тестер всегда |
| **Закрытый тест — обязателен** | Test and release → Testing → Closed testing → Manage track → Testers | **не меньше 12 тестировщиков, подписанных без перерыва не меньше 14 дней, — ДО выхода в рабочую версию.** Рабочая версия в консоли закрыта, пока это не выполнено. Ушёл и вернулся — его дни считаются заново |
| Заявка на рабочую версию | Dashboard → **Apply for production** | после 14 дней: вопросы о тесте, приложении и готовности. Проверка обычно до 7 дней |

Приложение бесплатное — тестировщики ставят его без оплаты. Pro в тестовых треках списывает настоящие деньги, **если тестировщика нет
в License testing** — поэтому всех 12 добавить и туда.

## 4. App content (Policy → App content)
| Форма | Ответ |
|---|---|
| Privacy policy | `https://github.com/postsich-beep/touchbridge/blob/main/PRIVACY.md`. В политике нужна почта для связи — **ВПИШИТЕ** |
| App access | «All functionality is available without special access» + текст для проверяющих ниже |
| Ads | No |
| Content rating (IARC) | All Other App Types. Насилие, секс, лексика, наркотики, азартные игры — No. Users interact / exchange content — **No** (связь только между своими устройствами). Shares location — No. Unrestricted internet / browser — No. **Digital purchases — Yes** (Too-Touch Pro) |
| Target audience | 18+ (можно добавить 13–17). До 13 **не** выбирать — иначе программа Families |
| Data safety | по `data-safety.md` |
| Advertising ID | No |
| Government / Financial features / Health / News | No / None / No / No |
| Accessibility API | декларация — `compliance.md` §4. Служба нужна только роли «Экран»; тачпад для компьютера её не использует |
| Foreground service (connectedDevice) | `compliance.md` §5. Только связь «Пульт → Экран»; экран компьютера фоновую службу не запускает |
| Категория (Store settings) | **Tools** (запасной вариант — Productivity). Контактная почта обязательна — **ВПИШИТЕ**; сайт и телефон — по желанию |

### Текст для проверяющих (App access → Instructions)
> Too-Touch has two uses. No account or login is needed; all functionality is available without special access.
>
> 1) Computer trackpad — one phone with Android 9 or newer and a computer or TV with Bluetooth. Open the app → "Computer trackpad". On the computer open Bluetooth settings → Add device → choose "Too-Touch" → confirm the pairing on both screens. The phone now works as a touchpad and mouse; the computer reconnects by itself next time. Multi-finger gestures, keyboard and voice typing and several computers are Too-Touch Pro features: they are on for the first 10 days after the first launch, then they need the one-time in-app purchase "Too-Touch Pro".
>
> 2) Remote for a second Android device — install the app on both devices. Device A: "Screen" → read the disclosure → "I agree" → turn on Too-Touch in Accessibility settings. Device B: "Remote" → select device A → enter the 6-digit code shown on A.
>
> Demo video: ВПИШИТЕ ссылку

## 5. Карточка магазина — что где лежит
| Что | Файл |
|---|---|
| Название, краткое и полное описание, «Что нового» — 18 языков | `listing-<язык>.txt`; длины проверяет `python3 docs/play/check-lengths.py` |
| Значок 512×512 (PNG 32 бита) | `graphics/store-icon-512.png` |
| Обложка 1024×500 | `graphics/feature-graphic-1024x500.png` (en), `…-ru.png`, `…-uk.png`; исходник `graphics/feature-graphic.html` |
| Скриншоты 1080×1920 | `graphics/screenshot-1…4-*.png`, исходники `graphics/src/`, список — `screenshots.md` |

Испанский текст написан для Латинской Америки (computadora, mouse): вставлять в **es-419**; для **es-ES** тот же текст можно взять,
название тогда лучше `Too-Touch: touchpad y ratón`. Португальский — для **pt-BR**. Китайский: `zh` → zh-CN, `zh-TW` → zh-TW.

## Источники
- Create and set up your app: https://support.google.com/googleplay/android-developer/answer/9859152
- One-time products (новая модель, purchase options): https://support.google.com/googleplay/android-developer/answer/16430488
- Set up an open, closed or internal test: https://support.google.com/googleplay/android-developer/answer/9845334
- License testing: https://support.google.com/googleplay/android-developer/answer/6062777
- Test Google Play Billing: https://developer.android.com/google/play/billing/test
- Testing requirements for new personal developer accounts: https://support.google.com/googleplay/android-developer/answer/14151465
- Metadata policy: https://support.google.com/googleplay/android-developer/answer/9898842
- Best practices for your store listing: https://support.google.com/googleplay/android-developer/answer/13393723
- Preview assets (значок, обложка, скриншоты): https://support.google.com/googleplay/android-developer/answer/9866151
