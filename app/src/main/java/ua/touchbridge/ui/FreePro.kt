package ua.touchbridge.ui

import ua.touchbridge.core.Act
import ua.touchbridge.pad.Computer

/**
 * Что бесплатно, а что в Pro (решение Алексея 06.12.2026 22:20) — одна таблица на всё приложение.
 * Чистая логика без Android: проверяется тестами (FreeProTest). Экраны спрашивают через ProGate.
 *
 * Бесплатная часть — цельная, ей реально пользуются каждый день: курсор (такой же плавный, как в Pro), клик,
 * правый клик, перетаскивание, прокрутка двумя пальцами, кнопки звука, основные клавиши, один компьютер;
 * в «Пульте» — режимы, курсор и касания, прокрутка, жесты, плитки с основными кнопками, запуск приложений.
 * Pro — «больше и удобнее»: жесты 3–4 пальцами и щипок, клавиатура и голос, несколько компьютеров, инерция
 * прокрутки, тонкие настройки; в «Пульте» — голос, ввод текста, свои плитки и тонкие настройки.
 * Роль «Экран» бесплатна целиком: Pro покупают на телефоне, которым управляют.
 * Что настроено во время пробного, не стирается: Pro-функции просто перестают работать, а тонкие
 * настройки берутся стандартные (как у нового человека); вернётся Pro — вернутся и они.
 */
object FreePro {
    enum class Role { COMPUTER, REMOTE }

    /** Функция приложения; pro = true — только с Pro (купленным, пробным или в сборке с GitHub). */
    enum class F(val role: Role, val pro: Boolean) {
        // ---- Тачпад для компьютера: бесплатно
        /** Курсор одним пальцем — то же сглаживание и та же плавность, что в Pro. */
        CURSOR(Role.COMPUTER, false),
        /** Клик и двойной клик касанием. */
        CLICK(Role.COMPUTER, false),
        /** Правый клик: касание двумя пальцами или долгое касание. */
        RIGHT_CLICK(Role.COMPUTER, false),
        /** Перетаскивание: коснуться дважды и вести. */
        TAP_DRAG(Role.COMPUTER, false),
        /** Прокрутка двумя пальцами (скорость и «естественная» — тоже бесплатно). */
        SCROLL(Role.COMPUTER, false),
        /** Пауза, тише, громче внизу экрана и кнопки громкости телефона. */
        MEDIA_KEYS(Role.COMPUTER, false),
        /** Esc, Enter, Tab, ⌫, Del, стрелки. */
        BASIC_KEYS(Role.COMPUTER, false),
        /** Один компьютер: подключение и автоподключение. */
        ONE_COMPUTER(Role.COMPUTER, false),
        /** ОС, способ подключения, скорость курсора и прокрутки, «долгое касание — правый клик». */
        BASIC_SETTINGS(Role.COMPUTER, false),

        // ---- Тачпад для компьютера: Pro
        /** Мазки 3 и 4 пальцами, касание тремя — средняя кнопка. */
        GESTURES_34(Role.COMPUTER, true),
        /** Щипок — масштаб. */
        PINCH_ZOOM(Role.COMPUTER, true),
        /** Перетаскивание тремя пальцами, как в macOS. */
        THREE_DRAG(Role.COMPUTER, true),
        /** Плавная прокрутка: инерция после мазка. */
        MOMENTUM(Role.COMPUTER, true),
        /** Быстрые клавиши: копировать, вставить, вкладки, снимок экрана… */
        SHORTCUTS(Role.COMPUTER, true),
        /** Напечатать текст на компьютере (и выбор раскладки для этого). */
        TYPE_TEXT(Role.COMPUTER, true),
        /** Диктовка — голосовой ввод на компьютер. */
        DICTATION(Role.COMPUTER, true),
        /** Несколько компьютеров: запомнить второй и следующие, переключаться между ними. */
        MULTI_COMPUTER(Role.COMPUTER, true),
        /** Тонкая настройка: ускорение курсора. */
        POINTER_ACCEL(Role.COMPUTER, true),
        /** Тонкая настройка: свои действия для жестов 3 и 4 пальцами. */
        GESTURE_SETUP(Role.COMPUTER, true),

        // ---- Пульт: бесплатно
        /** Режимы ① ② ③ и ◫, курсор, касания и нажатия. */
        PAD_TOUCH(Role.REMOTE, false),
        /** Прокрутка и лента. */
        PAD_SCROLL(Role.REMOTE, false),
        /** Жесты пульта (2 и 3 пальца) — со стандартными действиями. */
        PAD_GESTURES(Role.REMOTE, false),
        /** Плитки с основными кнопками: назад, домой, звук, громкость, погасить, ×2, приложения… */
        PAD_BUTTONS(Role.REMOTE, false),
        /** Кнопки громкости и «Назад» пульта, скрытый и тусклый экран, ночь, поворот, скорость курсора и прокрутки. */
        PAD_BASIC_SETTINGS(Role.REMOTE, false),

        // ---- Пульт: Pro
        /** Голосовой ввод и голосовые команды (и их настройки). */
        PAD_VOICE(Role.REMOTE, true),
        /** Ввод текста с клавиатуры этого телефона. */
        PAD_KEYBOARD(Role.REMOTE, true),
        /** Набор, порядок, ряды и подписи плиток (редактор плиток). */
        PAD_TILE_SETUP(Role.REMOTE, true),
        /** Тонкая настройка: ускорение курсора пульта. */
        PAD_ACCEL(Role.REMOTE, true),
        /** Тонкая настройка: свои действия для жестов пульта. */
        PAD_GESTURE_SETUP(Role.REMOTE, true),
    }

    /** Можно ли пользоваться: с Pro — всем, без Pro — только бесплатным. */
    fun allowed(f: F, pro: Boolean): Boolean = pro || !f.pro

    /** Действие пульта (плитка, жест, голосовая команда), которое требует Pro; null — бесплатное. */
    fun actFeature(a: Act): F? = when (a) {
        Act.VOICE -> F.PAD_VOICE
        Act.KEYBOARD -> F.PAD_KEYBOARD
        else -> null
    }

    fun actAllowed(a: Act, pro: Boolean): Boolean = actFeature(a)?.let { allowed(it, pro) } ?: true

    /** Клавиши без Pro: то, без чего не обойтись (Esc, Enter, Tab, удаление, стрелки). */
    val FREE_KEYS: Set<Computer.Key> = setOf(Computer.Key.ESC, Computer.Key.ENTER, Computer.Key.TAB, Computer.Key.BACKSPACE,
        Computer.Key.DELETE, Computer.Key.UP, Computer.Key.DOWN, Computer.Key.LEFT, Computer.Key.RIGHT)

    fun keyFeature(k: Computer.Key): F = if (k in FREE_KEYS) F.BASIC_KEYS else F.SHORTCUTS

    /** Ускорение курсора компьютера без Pro — «Как на Mac» (то же, что по умолчанию в Pro). */
    const val FREE_COMP_ACCEL = 0.6f
    /** Ускорение курсора пульта без Pro — то же, что по умолчанию в настройках. */
    const val FREE_PAD_ACCEL = 1.0f

    fun compAccel(pro: Boolean, chosen: Float): Float = if (allowed(F.POINTER_ACCEL, pro)) chosen else FREE_COMP_ACCEL
    fun compMomentum(pro: Boolean, on: Boolean): Boolean = on && allowed(F.MOMENTUM, pro)
    fun compThreeDrag(pro: Boolean, on: Boolean): Boolean = on && allowed(F.THREE_DRAG, pro)
    fun padAccel(pro: Boolean, chosen: Float): Float = if (allowed(F.PAD_ACCEL, pro)) chosen else FREE_PAD_ACCEL

    /** Действие жеста пульта: своё — с Pro; без Pro — стандартное. */
    fun padGesture(pro: Boolean, chosen: Act, default: Act): Act = if (allowed(F.PAD_GESTURE_SETUP, pro)) chosen else default

    /** Что показать в окне Pro и в строке статуса. */
    enum class Status {
        /** Pro куплен (или сборка с GitHub). */
        FULL,
        /** Идёт пробный Pro. */
        TRIAL,
        /** Покупка оплачивается — Pro включится, когда Play подтвердит. */
        PENDING,
        /** Бесплатная версия (в сборке для Play — значит, пробный уже закончился). */
        FREE,
    }

    fun status(unlocked: Boolean, inTrial: Boolean, pending: Boolean): Status = when {
        unlocked && inTrial -> Status.TRIAL
        unlocked -> Status.FULL
        pending -> Status.PENDING
        else -> Status.FREE
    }
}
