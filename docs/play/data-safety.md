# Анкета Data safety для TouchBridge 1.2: ответы по пунктам

> **06.12.2026:** приложение теперь называется **Too-Touch**: бесплатное, Pro — разовая покупка $0.99 (решение 06.12.2026 22:20), в сборке play — 10 дней пробного Pro (о хранении даты пробного — раздел «1.7» ниже). Краткие ответы для форм консоли под новые решения — `console-forms.md`; ниже — подробное обоснование версии 1.2 (по смыслу верно, имя старое).

Play Console → Policy → App content → **Data safety**. Определения Google (проверены 01.12.2026, answer/10787469):

- **Collect** — «transmitting data from your app off a user's device».
- **Не нужно раскрывать как сбор**:
  - данные, обработанные только на устройстве;
  - данные, отправленные с устройства, но «unreadable by you or anyone other than the sender and recipient»: E2E, «must not be readable by any intermediary entity, including the developer», ключи только у отправителя и получателя.
- **Share** — передача третьей стороне. Не считается передачей, если её запустил сам пользователь («user-initiated action»).

У TouchBridge все данные идут только между двумя устройствами пользователя, шифруются ECDH P-256 + AES-256-GCM, ключи есть только на этих двух устройствах (`core/Crypto.kt`, `core/Link.kt:192-212`). Серверов, SDK и аналитики нет. Поэтому ответ на анкету — **«нет сбора, нет передачи»**.

---

## Шаг 1. Overview

Прочитать → Next.

## Шаг 2. Data collection and security

| Вопрос | Ответ |
|---|---|
| **Does your app collect or share any of the required user data types?** | **No** |

После «No» вопросы о шифровании при передаче и об удалении данных **не показываются**: по справке Google они появляются только при ответе «Yes». Значок «Data is encrypted in transit» в карточке поэтому не появится. Это нормально: шифрование описано в политике и в описании.

Поле **Privacy policy** (обязательно даже без сбора): URL опубликованной `privacy-policy.md`.

## Шаг 3. Data types

Не заполняется (при «No» этого шага нет).

## Шаг 4. Preview → Submit

Карточка покажет: **«No data collected»** и **«No data shared with third parties»**.

## Связанные вопросы в других формах

| Форма | Ответ |
|---|---|
| Account creation / Data deletion | Приложение **не позволяет создать аккаунт** → ссылка на удаление аккаунта не нужна |
| Independent security review | No |
| Advertising ID | No |

---

## Обоснование по каждому типу данных (на случай вопроса от проверяющего)

| Тип в анкете Google | Что делает приложение (файл:строка) | Покидает устройство? | Почему не «collected» |
|---|---|---|---|
| **Messages → Other in-app messages / Other user-generated content** (текст поля ввода, набранный и надиктованный текст) | чтение поля `screen/TextOps.kt:29-38` → `ControlService.kt:320-323`; ввод `ControlService.kt:442-448` | только на свой второй телефон | E2E между двумя устройствами пользователя, разработчик не может прочитать |
| **App activity → Installed apps** (названия, значки) | `screen/AppCatalog.kt:14-36` → `ControlService.kt:599-612` | только на свой пульт | E2E |
| **App activity → App interactions** (касания пульта) | `pad/GestureEngine.kt` → команды по каналу | только на свой «Экран» | E2E |
| То же: запись жестов (последние 60 с, по умолчанию выключена) | `pad/GestureLog.kt:13-38`, «Поделиться» `ui/SettingsActivity.kt:186-199` | приложение само не отправляет. Пользователь сам отдаёт текст через системное «Поделиться» в выбранное им приложение | Приложение ничего не передаёт: это действие пользователя (user-initiated) через другое приложение |
| **Photos and videos / App interactions (screenshots)**: снимки экрана для «Мини-экрана», если функцию оставили | `screen/Preview.kt:48-64` | только на свой пульт, не сохраняются | E2E + эфемерно |
| Видимый текст на экране (проверка шага ленты) | `screen/FeedCheck.kt:51-72` | **нет**, только в памяти | обработка только на устройстве |
| **Audio → Voice or sound recordings** | Распознаёт системная служба (`pad/Speech.kt:37,57-65`). Приложение звук не получает: `onBufferReceived` пустой, `:43` | приложение звук не получает и не отправляет | Не собирается. Работа службы распознавания (например, Google) регулируется её собственной политикой |
| **Location** | только разрешение для Bluetooth-поиска на Android 6–11 (`core/Bt.kt:51-53`). Координаты нигде не запрашиваются (в коде нет `LocationManager.getLastKnownLocation`/`requestLocationUpdates`, только проверка «геолокация включена», `Bt.kt:62-69`) | — | не читается |
| **Device or other IDs** | случайный id приложения для сопряжения и имя устройства в HELLO и NSD (`core/Proto.kt:135-145`, `core/Lan.kt`) | на второй телефон пользователя (в открытом виде в рукопожатии) | Разработчику не передаётся. **Чтобы формулировка была безупречной**, перенести имя и id внутрь шифрованного канала (compliance.md, 6.7) |
| Состояние устройства (заряд, громкость, экран вкл.) | `ControlService.kt:306-318` | на свой пульт | E2E. Это не пользовательский тип данных из списка Google |
| **Financial info → Purchase history** | покупку обрабатывает Google Play | — | Это сбор Google, а не приложения |
| **App info and performance → Crash logs / Diagnostics** | своего сбора нет. Android vitals собирает Google с согласия пользователя | — | не сбор приложения |

---

## 1.7: пробный Pro и резервная копия (сборка play)

**Что хранится.** Запись о пробном Pro (`store/Trial.kt`, `TrialRecord`): три числа — начало пробного, самое позднее время часов, которое видело приложение, и сколько пробного прошло. Ни имени, ни аккаунта, ни идентификатора устройства, ни данных об использовании.

**Где.**
1. Файл `trial.xml` в памяти приложения. Это **единственное**, что приложение отдаёт в резервную копию Android (Auto Backup): правила `app/src/main/res/xml/backup_rules.xml` (Android 6–11) и `data_extraction_rules.xml` (Android 12+, облако и перенос на новый телефон). Настройки, сопряжённые устройства и ключи (`tb.xml`) в копию не попадают (тест `TrialTest.backupHoldsOnlyTrialFile`). Копия лежит в аккаунте Google пользователя; на Android 9+ с блокировкой экрана она зашифрована его PIN/графическим ключом/паролем — Google её прочитать не может.
2. Block Store в Google Play services (`store/BlockStoreTrial.kt`): та же строка на телефоне (переживает удаление приложения, если включено резервное копирование Google), а в облако — только со сквозным шифрованием (Android 9+ и блокировка экрана; иначе облачная копия не делается).

**У разработчика доступа нет:** своего сервера нет, обе копии хранит Google в аккаунте пользователя.

**Ответ в анкете не меняется — «No data collected».** Обоснование:
- это резервная копия самого пользователя в его аккаунте Google, которую ведёт система (её можно выключить в настройках телефона). Справка Google (answer/10787469, FAQ про выгрузку в Google Drive/Dropbox) — данные, которые уходят в собственное облачное хранилище пользователя, раскрывать как сбор не нужно;
- в облако Block Store запись уходит только со сквозным шифрованием, Auto Backup на Android 9+ с блокировкой экрана — тоже: подходит и исключение «end-to-end encryption, unreadable by you»;
- три даты пробного не относятся ни к одному типу пользовательских данных из списка Google (личная информация, активность в приложении, идентификаторы устройства и т. д.).

В политике конфиденциальности это описано открыто (раздел «Free Pro trial and backup»), чтобы проверяющий не увидел расхождения.

**Если проверяющий всё же потребует раскрыть** (только по прямому замечанию): App activity → **Other actions** — Collected: Yes, Shared: No, Processed ephemerally: No, Required (пользователь не может отказаться, кроме как выключить резервное копирование в телефоне), Purpose: **Fraud prevention, security, and compliance**; «Is all of the user data collected by your app encrypted in transit?» — Yes.

## Консервативная альтернатива (только если Google потребует считать передачу между устройствами «сбором»)

Применять **только** по прямому замечанию проверяющего. Сначала ответить на замечание ссылкой на исключение E2E из справки Google.

1. Does your app collect or share…? → **Yes**
2. Is all of the user data collected by your app encrypted in transit? → **Yes**
3. Do you provide a way for users to request that their data is deleted? → **No**. Хранилища у разработчика нет; на устройствах данные удаляются вместе с приложением или кнопкой «Забыть».
4. Типы данных (у каждого **Collected = Yes, Shared = No, Processed ephemerally = Yes, Required/Optional = Optional** (пользователь сам решает, пользоваться ли функцией), **Purpose = App functionality**):
   - Messages → Other in-app messages (текст поля, набранный и надиктованный текст);
   - App activity → Installed apps;
   - App activity → App interactions;
   - (если мини-экран оставлен) App activity → App interactions покрывает и скриншоты: в справке Google сказано «screenshots taken».

В карточке появится «Data is encrypted in transit», но и «collected» тоже. Для маркетинга это хуже, поэтому основной ответ — «No».

## Источник

- https://support.google.com/googleplay/android-developer/answer/10787469 (Data safety: определения, исключения E2E и эфемерной обработки, вопросы о безопасности)
- https://developer.android.com/identity/data/autobackup (Auto Backup: только перечисленные в include файлы; восстановление при установке до первого запуска)
- https://developer.android.com/identity/block-store (Block Store: переживает переустановку при включённом резервном копировании; облако — со сквозным шифрованием при блокировке экрана)
- https://security.googleblog.com/2018/10/google-and-android-have-your-back-by.html (резервная копия Android 9+ шифруется PIN/паролем блокировки экрана, Google её прочитать не может)
