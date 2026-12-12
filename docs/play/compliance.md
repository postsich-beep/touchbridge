# Too-Touch (бывший TouchBridge) → Google Play: соответствие требованиям

> 1.7: «Мини-экрана» в сборке play нет (снимки экрана выключены в коде: `Act.previewAllowed`, `CAP_SCREENSHOT`, `Preview.supported`), поэтому в декларации спецвозможностей его не упоминать. Цель в декларации — только **App functionality**; «собирает или передаёт персональные данные через API» — **No** (только на второе устройство самого пользователя, сквозное шифрование) — так же, как в Data safety. Перед загрузкой: `bundletool dump manifest --bundle=touchbridge-play.aab` — проверить итоговые разрешения (нет REQUEST_INSTALL_PACKAGES, UPDATE_PACKAGES_WITHOUT_USER_ACTION, REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, AD_ID).

> **Обновлено 06.12.2026 (решения Алексея, 22:20):** имя — **Too-Touch**; приложение **бесплатное**, **Too-Touch Pro** — разовая покупка в приложении (товар `touchbridge_pro`, $1.99 с 12.12.2026), 10 дней полного Pro при первом запуске; роли с 1.6 — «Тачпад для компьютера», «Пульт» (Remote), «Экран» (Screen); версию с GitHub убирают при выходе в Play. Ниже — разбор кода версии 1.2 (номера строк того времени); тексты для вставки в консоль (§3.2, §4, §5, §7, §8) уже с новым именем и названиями ролей. Короткие ответы для форм — `console-forms.md`, шаги владельца — `STEPS.md`.

Снимок кода: `scratchpad/cons2` (версия 1.1.13). Пути ниже — от `app/src/main/`. Правила Google Play проверены 01.12.2026, ссылки в конце.

## 0. Итог в пяти строках

1. **Блокеры, без которых сборку отклонят:** самообновление (`update/Updater.kt` + `REQUEST_INSTALL_PACKAGES`). Отклонят и службу спецвозможностей, пока перед её включением нет экрана раскрытия данных с кнопкой согласия: сейчас вместо него диалог «Открыть настройки / Позже» (`ui/ScreenActivity.kt:293-303`), а строка проверки «Включить» ведёт прямо в системные настройки (`ui/ScreenActivity.kt:194-199`).
2. **Высокий риск:** `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` вместе с прямым системным запросом (`ui/ScreenActivity.kt:232`, `ui/SettingsActivity.kt:82`). Нашего случая нет в списке допустимых исключений Google. Это разрешение лучше убрать.
3. **Решение за владельцем:** `canTakeScreenshot`. Атрибут используется по-настоящему, им снимается «Мини-экран» (`screen/Preview.kt:48`). Для первого релиза в Play я рекомендую его выключить (раздел 2.2).
4. **Названия чужих брендов в интерфейсе:** TikTok/YouTube/Instagram (`ui/SettingsActivity.kt:68`, `core/Prefs.kt:98`, `ui/PadPanels.kt:134`). В интерфейсе их держать можно, в карточке, на скриншотах и в видео — нельзя.
5. **Нужно новое:** экран раскрытия данных, ссылка на политику конфиденциальности внутри приложения, две декларации в Play Console (спецвозможности и фоновая служба) с двумя видео, анкета Data safety (ответ «нет»), возрастной рейтинг.

---

## 1. Разрешения: что сейчас и что в сборке `play`

Сделать два варианта сборки (product flavors): `github` (как сейчас) и `play`. Лишние разрешения в варианте `play` убираются файлом `src/play/AndroidManifest.xml` с `tools:node="remove"`.

| Разрешение (AndroidManifest.xml) | Где используется | Сборка для Play |
|---|---|---|
| `BLUETOOTH`, `BLUETOOTH_ADMIN` maxSdk 30 (:6-7) | Bluetooth на Android ≤ 11 | **Оставить** |
| `BLUETOOTH_CONNECT` (:8) | RFCOMM `core/Bt.kt:75,82`, HID `pad/Hid.kt` | **Оставить** (группа «Устройства поблизости») |
| `BLUETOOTH_ADVERTISE` (:9) | «Сделать видимым» `ui/ScreenActivity.kt:125`, `ui/HidActivity.kt:134` | **Оставить** |
| `BLUETOOTH_SCAN` neverForLocation (:10) | поиск `core/Bt.kt:134` | **Оставить** |
| `ACCESS_FINE_LOCATION` maxSdk 30 (:13) | без него Android 6–11 не ищет устройства по Bluetooth (`core/Bt.kt:51-53`). Само местоположение приложение **не читает** | **Оставить**. В политике и в Data safety пишем «местоположение не собирается» |
| `ACCESS_COARSE_LOCATION` maxSdk 30 (:14) | в рантайме не запрашивается (`core/Bt.kt:52` просит только FINE) | Можно удалить: не нужно и ничему не мешает |
| `INTERNET` (:17) | TCP по Wi‑Fi (`core/Lan.kt:33`), без него сокеты не работают | **Оставить** (серверов нет) |
| `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE` (:18-19) | Wi‑Fi, WifiLock (`core/Lan.kt:61-63`) | **Оставить** |
| `CHANGE_WIFI_MULTICAST_STATE` (:20) | NSD `core/Lan.kt:127` | **Оставить обязательно.** Это ещё и обязательное условие для службы типа `connectedDevice` на Android 14+: обычное разрешение, выдаётся всегда |
| `RECORD_AUDIO` (:23) | `SpeechRecognizer` требует его у вызывающего приложения (`pad/Speech.kt:37,65`). Запрашивается только при нажатии на микрофон (`ui/PadActivity.kt:1104-1106`, `ui/HidActivity.kt:167-168`). Сам звук приложение не получает: `onBufferReceived` пустой (`pad/Speech.kt:43`) | **Оставить.** Отдельной декларации не нужно. В политике: «распознаёт системная служба речи» |
| `VIBRATE`, `WAKE_LOCK` (:24-25) | вибро; `PadLinkService.kt:153-156` (до 21 мин при погашенном экране) | **Оставить**, см. риск 9.1 |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE` (:27-28) | `pad/PadLinkService.kt:297` | **Оставить** и заполнить декларацию (раздел 5) |
| `POST_NOTIFICATIONS` (:29) | уведомления службы и экрана | **Оставить** |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (:30) | прямой системный запрос «без ограничений» `ui/ScreenActivity.kt:232`, `ui/SettingsActivity.kt:82` | **Удалить в play.** Вместо запроса открывать список `Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` (он уже есть запасным путём в `:234` и `:84`; разрешения не требует) и одной строкой подсказать: «найдите Too-Touch → Не оптимизировать». Почему: Google разрешает прямой запрос только если без него ломается основная функция и только для перечисленных случаев (мессенджеры без FCM, приложения безопасности, автоматизация по расписанию, компаньон периферии, *дающий ей доступ в интернет*). Наш случай туда не попадает |
| `REQUEST_INSTALL_PACKAGES` (:32) | `update/Updater.kt:153-168` | **Удалить в play.** Правило Device and Network Abuse: приложение из Play «may not modify, replace, or update itself using any method other than Google Play's update mechanism». Правило о разрешении: «may not be used to perform self updates» |
| `<receiver .update.InstallReceiver>` (:116) | — | **Удалить в play** |
| `<queries>` MAIN/LAUNCHER + RecognitionService (:39-49) | `screen/AppCatalog.kt:14-24` | **Оставить.** Это узкая видимость пакетов, `QUERY_ALL_PACKAGES` не нужен и не используется |
| Advertising ID | не используется, зависимостей нет | В Play Console: «Does your app use advertising ID? — No» |

**Как убрать обновлятор из play (по коду):** `update/Updater.kt` перенести в `src/github/java/...`, а в `src/play/java/...` положить заглушку `object Updater { val enabled = false; ... }` с теми же сигнатурами, где все функции ничего не делают. Тогда вызовы `ControlService.kt:104`, `App.kt:55`, `PadActivity.kt:179`, `Base.kt:39-63` и `SettingsActivity.kt:166-178` в Play-сборке ничего не делают. Строки «Автообновление» и «Проверить обновление» (`SettingsActivity.kt:166-178`) прятать при `!Updater.enabled`. Поставить `UPDATE_REPO=""` недостаточно: код установки APK остаётся в сборке, а Google проверяет её автоматически.

---

## 2. Служба спецвозможностей: что она на самом деле читает и делает (по коду)

`res/xml/accessibility_service.xml`: `isAccessibilityTool="false"` (:10). Так и оставить: «инструментом спецвозможностей» по правилам Google считается только приложение, чья **основная** цель — помощь людям с инвалидностью. Это не наш случай, и такая заявка вызовет отказ.

### 2.1 Таблица доступа

| Что | Где в коде | Куда уходит | Отразить в раскрытии? |
|---|---|---|---|
| Жесты: тап, свайп, удержание, перетаскивание, щипок | `screen/Injector.kt`, `ControlService.kt:349-440` | — | да («выполняет касания по вашей команде») |
| Системные действия: Назад, Домой, Недавние, шторка, быстрые настройки, меню питания, блокировка, системный скриншот | `ControlService.kt:646-652, 701-704` | — | да |
| Громкость, медиа-клавиши | `ControlService.kt:661-689` | — | да |
| Разбудить экран + (опция) свайп вверх на экране блокировки **без PIN** | `ControlService.kt:708-727`, опция `SettingsActivity.kt:138` | — | да: «PIN, графический ключ, пароль и биометрию не обходит» |
| **Текст поля ввода в фокусе** (текст, выделение, подсказка) | чтение `screen/TextOps.kt:29-38`; отправка `ControlService.kt:320-323` (FIELD_STATE), пока пульт включил «зеркало» (`:445`) или после ввода (`:442-448`) | на свой пульт, E2E | **да** |
| Запись в поле (вставка, замена, удаление, Enter) | `TextOps.kt:56-127` | — | да |
| **Буфер обмена: только запись** (запасной путь вставки, не чтение) | `TextOps.kt:129-133` | — | да, одной фразой |
| **Список установленных приложений** (названия, значки) | `screen/AppCatalog.kt:14-36` → `ControlService.kt:599-612` | на свой пульт, E2E | **да** |
| **Видимые надписи на экране** (до 600 узлов, без цифр) для проверки шага ленты | `screen/FeedCheck.kt:51-72` | **никуда**, только в памяти | **да** («читается на мгновение, не отправляется») |
| Автоматический повтор шага ленты (ACTION_SCROLL или второй свайп), если лента не сдвинулась | `FeedCheck.kt:75-104`, `ControlService.kt:570-591` | — | да: «один повтор той же команды по правилу». Это детерминированная автоматизация по команде человека, такая разрешена |
| **Снимки экрана** (мини-экран, ~1 кадр/с, JPEG 360/540 px) | `screen/Preview.kt:48-64`, запуск `ControlService.kt:461-472`, флаг `CAP_SCREENSHOT` `:296` | на свой пульт, E2E, не сохраняется | **да, если оставить** (2.2) |
| Состояние: заряд, зарядка, экран вкл., громкость | `ControlService.kt:306-318` | на свой пульт, E2E | можно одной строкой |
| Затемняющий слой и курсор (TYPE_ACCESSIBILITY_OVERLAY) | `screen/Overlay.kt:315-328` | — | да («затемнение по кнопке ☀») |

**Пароли.** `TextOps.state()` (`TextOps.kt:29-38`) не проверяет `isPassword`. Рекомендация: для поля пароля отправлять пустой текст, то есть в начале `state()` добавить `if (n.isPassword) return Field(true, "", 0, 0, hint)`. Тогда в раскрытии и декларации можно честно написать: «текст полей пароля не читается».

### 2.2 `canTakeScreenshot`: нужен ли

Он **используется**: «Мини-экран» в «Лаборатории» (ползунок `SettingsActivity.kt:143`, съёмка `Preview.kt:48`). Системный скриншот (`Act.SCREENSHOT` → `GLOBAL_ACTION_TAKE_SCREENSHOT`, `ControlService.kt:652`) этот атрибут **не требует**.

- **Вариант А (рекомендую для 1.2):** в сборке `play` убрать `android:canTakeScreenshot` (отдельный `src/play/res/xml/accessibility_service.xml`), не ставить `CAP_SCREENSHOT` в `caps()` (`ControlService.kt:296`), спрятать ползунок мини-экрана. Плюсы: Google прямо приводит запись экрана как пример «personal and sensitive data». Без неё раскрытие, декларация и видео короче, меньше поводов для ручной проверки. Функцию можно вернуть в 1.3: обновить раскрытие, отправить декларацию заново (Google требует этого при изменении использования API) и записать новое видео.
- **Вариант Б (оставить):** в раскрытие добавить абзац в скобках из 3.2, показать мини-экран в видео и упомянуть его в декларации. По Data safety ответ не меняется: снимки идут только на свой пульт, E2E.

### 2.3 Остальные флаги (`accessibility_service.xml:4-7`)

`canRetrieveWindowContent`, `flagRetrieveInteractiveWindows`, `flagIncludeNotImportantViews` и события `typeViewFocused|typeViewTextChanged|typeViewTextSelectionChanged|typeWindowStateChanged|typeViewScrolled` нужны `TextOps` и `FeedCheck`. **Оставить.** События используются только как сигнал «обновить поле» (`ControlService.kt:180-191`) и «лента прокрутилась» (`FeedCheck.kt:37-48`); их содержимое нигде не хранится.

`strings.xml:5` (`a11y_description`, система показывает этот текст в настройках спецвозможностей) привести в соответствие с раскрытием: добавить «reads the focused text field and the list of apps». Google отдельно предупреждает, что это поле не заменяет раскрытие внутри приложения.

---

## 3. Экран раскрытия данных и согласия (в приложении)

### 3.1 Логика (требования Google + как встроить)

- Отдельный экран (Activity или полноэкранный диалог без закрытия по тапу мимо). Показывается **в обычном пути**: при выборе роли «Экран» (`MainActivity.choose("screen")`) и всегда перед переходом в системные настройки спецвозможностей. Сейчас такие переходы есть в `ScreenActivity.kt:101` (askService), `:196-199` (строка «Включить») и `:300`.
- Две кнопки: **«I agree» / «No, thanks»**. Согласием считается только нажатие «I agree». «Назад», тап мимо и сворачивание согласием не считаются, автоисчезновения нет.
- Согласие хранить в `Prefs` (например, `a11y_consent_v = 1`). Если текст раскрытия меняется (например, вернули мини-экран), поднять версию и показать экран снова.
- При отказе системные настройки не открываются. В «Подготовке» строка «Control service — needs your consent → Review» открывает раскрытие заново. Роли «Пульт» и «Тачпад для компьютера» работают без согласия.
- Экран раскрытия **не объединять** с запросом Bluetooth или уведомлений. На нём ссылка «Privacy policy».
- Если служба уже включена, а согласия нет (пользователь обновился с GitHub-версии), при старте ScreenActivity показать раскрытие. До согласия ScreenServer не запускать: в `ControlService.applyRole()` (`:149`) проверять `prefs.a11yConsent`.

### 3.2 Текст раскрытия (EN, перевести на все языки интерфейса)

> **Allow Too-Touch to control this device?**
>
> Too-Touch uses the Android **Accessibility Service API** on this device (the "Screen") so that your other device (the "Remote") can control it. Please read what the service does before you turn it on.
>
> **What the Too-Touch service does — only when you send a command from your paired Remote:**
> • Performs taps, swipes, scrolling, long presses and pinch gestures.
> • Performs system actions: Back, Home, Recent apps, notifications, quick settings, volume, media keys, lock and wake the screen. It can swipe up on the lock screen if you turn this on, but it cannot enter a PIN, pattern, password or fingerprint.
> • Dims the screen with an overlay when you press ☀.
> • In Feed mode, if a "next/previous" step did not move the page, it repeats the same step once.
>
> **What data the service reads, and why:**
> • **The text field you are typing in** (its text and hint), to show and edit it on your Remote and to insert typed or dictated text. Password fields are not read. If a field does not accept text directly, the text you send may be placed on the clipboard to paste it.
> • **The list of installed apps** (names and icons), when you open the app list on the Remote, so you can launch an app.
> • **Text that is visible on the screen**, for a moment after a Feed step, to check whether the page moved. This text stays in memory on this device and is never sent anywhere.
> • Battery level, screen on/off and volume, to show them on the Remote.
>
> **Where the data goes:** only to your own paired Remote, directly over Bluetooth or your local Wi-Fi network, end-to-end encrypted. Too-Touch has no servers, no accounts, no ads and no analytics. Nothing is sent to the developer or to anyone else, and nothing is kept after the connection ends.
>
> The service never acts on its own. You can turn it off at any time in Settings › Accessibility › Too-Touch.
>
> [Privacy policy]                                   **[No, thanks]**  **[I agree]**

---

## 4. Декларация AccessibilityService в Play Console (EN, вставить как есть)

**Policy › App content › Accessibility API** (приложение **не** является инструментом спецвозможностей)

*Why does your app use the AccessibilityService API? / Core functionality:*

> Too-Touch turns one Android device (the "Remote", held by the user) into a remote control for a second Android device owned by the same user (the "Screen"), for example a phone on a stand or next to a TV. The AccessibilityService runs only on the Screen device and only while the user has chosen the Screen role and given consent in our in-app disclosure. It executes commands that the user sends in real time from the paired Remote: taps, swipes, scrolling, long presses, pinch, drag (dispatchGesture); global actions (Back, Home, Recents, notifications, quick settings, power dialog, lock screen, screenshot); and text input into the focused field (ACTION_SET_TEXT / ACTION_SET_SELECTION / ACTION_IME_ENTER). It draws a cursor and an optional dimming layer as an accessibility overlay. To make typing work, it reads the focused editable field (text, selection, hint; password fields are excluded) and sends it to the Remote. To launch apps, it lists launcher apps (names and icons). In Feed mode it reads visible on-screen text in memory, only to confirm that a "next/previous" step happened, and if not, repeats the same step once (a fixed rule, not autonomous decision-making). The service never initiates actions on its own: every action is a direct, deterministic response to a user command.

*Does your app collect or share personal and sensitive user data via the Accessibility API? — пояснение:*

> Data accessed through the API (the focused text field, the list of installed apps, [screen images]) is sent only to the user's own paired Remote device, directly over Bluetooth RFCOMM or a local Wi-Fi TCP connection. It is end-to-end encrypted (ECDH P-256 + AES-256-GCM, keys exist only on the two paired devices; first pairing requires a 6-digit code shown on the Screen). The developer has no servers and never receives this data; it is not stored, not used for analytics or ads, and not shared with any third party. Visible on-screen text used for the Feed-step check never leaves the device.

Если в форме вопрос Да/Нет о «collect/share», отвечать так же, как в Data safety (data-safety.md, «нет»): сбором по правилам Google считается передача с устройства, а данные, зашифрованные E2E и недоступные разработчику, от раскрытия освобождены. В тексте выше всё описано полностью, чтобы проверяющий не увидел расхождения.

*Video link:* сценарий в разделе 8.1.

---

## 5. Декларация фоновой службы (Foreground service) в Play Console (EN)

**Policy › App content › Foreground service permissions › connectedDevice**

*Use case:* **Continuous Data Transfer to an External Device**

*Description:*

> When the user connects the Too-Touch Remote to their other device (the Screen) inside the app, the app starts a foreground service of type connectedDevice (PadLinkService). It keeps the end-to-end encrypted Bluetooth RFCOMM or local Wi-Fi TCP connection to the external Screen device open and transfers the user's input to it in real time. This allows the user to turn off the Remote's display and keep controlling the Screen device with the Remote's volume keys: each press sends one "next/previous" command, confirmed by a short vibration. The service shows an ongoing notification with a Disconnect button. It stops when the user taps Disconnect, disconnects in the app, unlocks the phone and switches to another app, swipes the app away from Recents, or after 20 minutes without any key press. It never starts on boot and never runs while no device is connected.

*Impact if deferred:*

> The feature is real-time remote input and cannot be deferred: if the service were deferred, the connection to the Screen device would drop as soon as the Remote's screen turns off, volume-key presses would not reach the Screen, and the user would have to unlock the phone, reopen the app and reconnect.

*Impact if interrupted:*

> The connection to the Screen device is lost immediately. Any finger hold currently performed on the Screen is cancelled, volume keys return to normal volume control, and the user has to reopen the app to reconnect.

*Video link:* сценарий в разделе 8.2. Google требует: «The video must show the in-app setup and subsequent device interaction, not system settings».

Технические условия уже выполнены: тип в манифесте (`AndroidManifest.xml:114`), `startForeground(..., FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)` (`PadLinkService.kt:297`), служба запускается, пока окно пульта видно (`PadLinkService.kt:347-354`), обязательное условие типа закрыто через `CHANGE_WIFI_MULTICAST_STATE`.

---

## 6. Другие правки кода для варианта `play`

| # | Что | Где | Почему |
|---|---|---|---|
| 6.1 | Строка «Privacy policy» → открыть URL политики | `SettingsActivity.kt` (раздел «Приложение», рядом с `:181`) и экран раскрытия | Правило User Data: ссылка на политику обязательна и в Console, и **внутри приложения** |
| 6.2 | Убрать бренды из интерфейса Play-сборки: выбор «Плитка Лента открывает» сделать выбором из установленных приложений (`AppCatalog.list()`), без жёсткого списка | `SettingsActivity.kt:68`, по умолчанию `""` вместо `"TikTok"` (`Prefs.kt:98`) | Риск жалобы по IP и проще модерация. Пример голосовой команды «открой YouTube» заменить на «открой камеру» (`PadPanels.kt:134`) |
| 6.3 | «3 цифры» → «6 цифр» | `Help.kt:11,15,19`, `Crypto.kt:28` (`code3`) | План 1.2. Заодно усиливает заявление E2E при первом сопряжении (1/10⁶ вместо 1/1000) |
| 6.4 | «Отправьте запись разработчику» → «Share the recording» | `SettingsActivity.kt:144-147` | Отправка идёт через системное «Поделиться» по действию пользователя, а не самим приложением. Формулировка не должна обещать передачу разработчику |
| 6.5 | Подсказку «Разрешить ограниченные настройки» показывать только в варианте `github` | `ScreenActivity.kt:200-207`, `Help.kt:70,74,78` | У установок из Play этого ограничения нет |
| 6.6 | Ссылку на GitHub оставить как «Source code», без «скачать APK» | `SettingsActivity.kt:181`, `Base.kt:87` | Правилами не запрещено; версию с GitHub при выходе в Play всё равно убирают, поэтому ссылки на APK быть не должно |
| 6.7 | (Опционально) имя устройства и id отправлять уже внутри шифрованного канала | `Handshake.kt:21`, `Proto.kt:144` (HELLO открытым текстом), TXT-запись NSD с `n` (`Lan.kt`) | Тогда «всё E2E» буквально верно. Сейчас имя видно в сети, как имя любого Bluetooth-устройства. Сделать, если протокол всё равно меняется под 6 цифр |
| 6.8 | Пароли не читать | `TextOps.kt:30` (см. 2.1) | Сильнее раскрытие и декларация |

---

## 7. Остальные формы Play Console (App content)

| Форма | Ответ |
|---|---|
| Privacy policy | URL с `privacy-policy.md`, опубликованный как HTML (например, GitHub Pages репозитория). Не PDF, без геоблокировки, неизменяемая страница |
| App access | «All functionality is available without special access» **плюс** инструкция для проверяющих — текст в `console-forms.md` §4 (оба сценария: тачпад для компьютера с одним телефоном и пульт для второго телефона) |
| Ads | No |
| Content rating (IARC) | Категория «All Other App Types» (утилита). Насилие, секс, лексика, наркотики, азартные игры — No. «Users can interact or exchange content?» — **No** (связь только между своими устройствами). «Shares user's location?» — No. «Digital purchases?» — **Yes** (Too-Touch Pro — покупка внутри приложения). «Unrestricted internet access / web browser?» — No. Ожидаемый результат: IARC 3+ / PEGI 3 / ESRB Everyone / USK 0 |
| Target audience | **18+** (можно добавить 13–17). Возраст до 13 **не** выбирать, иначе включится программа Families со своими требованиями |
| Data safety | см. `data-safety.md` |
| Advertising ID | No |
| Government / Financial features / Health / News | No / None / No / No |
| Accessibility API | раздел 4 + видео 8.1 |
| Foreground service | раздел 5 + видео 8.2 |
| Store listing → Category | **Tools** (запасной вариант — Productivity). Email обязателен, сайт — страница GitHub Pages |

---

## 8. Сценарии видео (YouTube, «По ссылке», без музыки, английские подписи)

Общее: два телефона (A = Screen, B = Remote), **чистая установка релизной сборки из тестового трека Play**. Каждое устройство записывать встроенной записью экрана и сводить рядом (side-by-side). Для 8.2 нужна внешняя камера: при погашенном экране B запись экрана нажатий не покажет. На экране только нейтральный контент: своя галерея, своё демо-видео, браузер с Википедией. **Никаких логотипов и лент чужих сервисов.** Длительность 1–3 мин. Листать медленно, чтобы весь текст раскрытия был читаем (требование Google).

### 8.1 Accessibility (раскрытие → отказ → повторный показ → согласие → функция)

1. *(caption: "Too-Touch — in-app disclosure and consent for the Accessibility Service")* A: открыть Too-Touch с иконки → «What will this phone do?» → **Screen**.
2. Сам открывается экран **«Allow Too-Touch to control this device?»**. Медленно прокрутить весь текст, по 3–4 с на абзац.
3. Нажать **No, thanks**. Показать: системные настройки не открылись, в «Setup» строка «Control service — needs your consent». *(caption: "Declined — the service cannot be enabled")*
4. Нажать эту строку → **Review** → тот же экран раскрытия открывается снова, быстро прокрутить.
5. Нажать **I agree** → приложение открывает Settings › Accessibility › Too-Touch → включить → системный диалог «Allow full control?» → Allow → вернуться в приложение: «Control service: Enabled».
6. B: открыть Too-Touch → **Remote** → в списке A → ввести 6 цифр, показанных на A → «Connected» на обоих.
7. Основная функция, видно оба экрана: режим **Mouse** (курсор, двойной тап открывает приложение) → режим **Feed** (свайп на B листает вертикальную ленту своего демо-контента на A) → **клавиатура** (набор на B, текст появляется в заметке на A) → **список приложений** (открыть «Камеру» на A с B) → ☀ затемнение.
9. Финальная подпись: *"Data goes only to the paired Remote, end-to-end encrypted. No servers."*

### 8.2 Foreground service connectedDevice

1. *(caption: "Too-Touch — connectedDevice foreground service: remote with the screen off")* A в роли Screen, служба включена.
2. B: открыть Too-Touch → Remote → подключиться к A **в приложении**. Опустить шторку на B: уведомление «Remote connected · <A> — Turn the screen off — the volume keys will flip the feed». *(caption: "Foreground service starts when the user connects")*
3. B: Settings в приложении → показать включённый переключатель «Screen off: volume keys flip the feed».
4. Внешняя камера: на B нажать кнопку питания (экран гаснет) → нажать громкость вниз 3 раза → на A лента листается на 3 шага, на B короткая вибрация. *(caption: "Each key press is sent to the Screen device over the open connection")*
5. Включить экран B, открыть шторку: уведомление «Remote screen off: the volume keys flip the feed».
6. Нажать **Disconnect** в уведомлении → уведомление исчезает, A показывает «Waiting for the touchpad». *(caption: "Service stops when the user disconnects")*

---

## 9. Риски, которые не блокируют публикацию, но о которых нужно знать

1. **Частичная блокировка от сна (Android vitals, с 01.03.2026).** Порог: в среднем ≥ 2 ч неосвобождённой блокировки при погашенном экране больше чем в 5 % сессий за 28 дней. За превышение — предупреждение в карточке и исключение из рекомендаций. Пульт держит блокировку до `IDLE_MS + 60 с` ≈ 21 мин и продлевает её на каждый шаг (`PadLinkService.kt:153-156, 230, 336`). Реальный риск невысокий, но после запуска нужно следить за Android vitals → Excessive partial wake locks. Если начнёт расти, отпускать блокировку, пока по пути 2 играет тишина (`:241-267`): тогда сон держит звуковая подсистема, а такие блокировки Google считает исключением.
2. **Товарный знак «TOUCH BRIDGE».** В USPTO зарегистрирован знак «TOUCH BRIDGE» (рег. № 6599562 от 28.12.2021, владелец — Tacyt/Tacyx Limited, международная регистрация по Мадридской системе). Класс 9 включает «downloadable mobile software applications» для удалённой тактильной связи. Совпадение не полное (у нас TouchBridge слитно, другая функция), но классы пересекаются. **Владельцу (юристу) проверить в WIPO Madrid Monitor, в каких странах действует регистрация (ЕС, UA, JP, KR…), и оценить риск жалобы в Play.** С 06.12.2026 приложение называется **Too-Touch**, слово TouchBridge в карточке и интерфейсе не используется — риск жалобы по этому знаку заметно ниже. Остаётся только имя пакета `ua.touchbridge` (видно в адресе карточки).
3. **Target 37 в 2027 году:** для TCP и mDNS в локальной сети понадобится runtime-разрешение `ACCESS_LOCAL_NETWORK` (группа «Устройства поблизости», та же, что у Bluetooth, поэтому повторного запроса не будет). При target 36 оно не нужно.
4. **Верификация разработчиков для APK вне Play** (с 30.09.2026 в Бразилии, Индонезии, Сингапуре и Таиланде, в 2027 году по всему миру): см. countries.md, §8.
5. **Тишина в медиапотоке и MediaSession** (`PadLinkService.kt:160-196, 241-267`) правилам не противоречат. В карточке и декларации этот приём не описывать, только итог: «volume keys work with the screen off».

## Источники

- Accessibility API policy: https://support.google.com/googleplay/android-developer/answer/10964491
- Permissions and APIs that access sensitive information: https://support.google.com/googleplay/android-developer/answer/9888170
- User Data (privacy policy, prominent disclosure): https://support.google.com/googleplay/android-developer/answer/10144311
- Foreground service declarations: https://support.google.com/googleplay/android-developer/answer/13392821
- Device and Network Abuse: https://support.google.com/googleplay/android-developer/answer/9888379
- Doze / battery optimization exemptions: https://developer.android.com/training/monitoring-device-state/doze-standby
- Excessive partial wake locks enforcement: https://android-developers.googleblog.com/2026/03/battery-technical-quality-enforcement.html
- Local network permission: https://developer.android.com/privacy-and-security/local-network-permission
- Trademark TOUCH BRIDGE: https://trademarkdir.com/trademark/touch-bridge-79297739
