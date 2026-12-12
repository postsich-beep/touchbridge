package ua.touchbridge.ui

import ua.touchbridge.core.Act
import ua.touchbridge.pad.Computer

/**
 * Что бесплатно, а что в Pro — одна таблица на всё приложение. Чистая логика без Android: проверяется тестами
 * (FreeProTest). Экраны спрашивают через ProGate.
 *
 * Решение Алексея 08.12.2026 (вместо 06.12): ограничения бесплатной версии — серьёзные, чтобы Pro за $1.99 (цена с 12.12.2026) хотелось
 * купить. Бесплатно — только мышь: на компьютере курсор, нажатие (и перетаскивание) и правый клик; на пульте для
 * телефона или планшета — ② «Мышь» одним пальцем (курсор, нажатие — «открыть») и «Назад» («закрыть»).
 * Всё остальное — Pro: прокрутка двумя пальцами, клавиши, звук и пауза, жесты; на пульте — ① «Экран», ③ «Лента»,
 * ④ «Голос», две зоны, два и три пальца, плитки, кроме «Назад», и громкость пульта. 10 дней полного Pro на пробу.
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
        /** Перетаскивание: коснуться дважды и вести (это та же мышь — кнопка зажата). */
        TAP_DRAG(Role.COMPUTER, false),
        /** Один компьютер: подключение и автоподключение. */
        ONE_COMPUTER(Role.COMPUTER, false),
        /** ОС, способ подключения, скорость курсора, «долгое касание — правый клик». */
        BASIC_SETTINGS(Role.COMPUTER, false),

        // ---- Тачпад для компьютера: Pro
        /** Прокрутка двумя пальцами (08.12: в Pro). */
        SCROLL(Role.COMPUTER, true),
        /** Пауза, тише, громче внизу экрана и кнопки громкости телефона (08.12: в Pro). */
        MEDIA_KEYS(Role.COMPUTER, true),
        /** Esc, Enter, Tab, ⌫, Del, стрелки (08.12: в Pro). */
        BASIC_KEYS(Role.COMPUTER, true),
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
        /** ② «Мышь» одним пальцем: курсор, нажатие (открыть), долгое нажатие, перетаскивание. */
        PAD_MOUSE(Role.REMOTE, false),
        /** «Назад» (закрыть): плитка, кнопка «Назад» пульта. */
        PAD_BACK(Role.REMOTE, false),
        /** Скрытый экран 👁, ночь, поворот, скорость курсора; подключение к экранам. */
        PAD_BASIC_SETTINGS(Role.REMOTE, false),

        // ---- Пульт: Pro
        /** ① «Экран»: касание 1:1. */
        PAD_SCREEN(Role.REMOTE, true),
        /** ③ «Лента»; кнопки громкости пульта листают ленту (и при погашенном экране). */
        PAD_FEED(Role.REMOTE, true),
        /** ④ «Голос»: голосовое управление, свои команды, голосовой ввод. */
        PAD_VOICE(Role.REMOTE, true),
        /** ◫ «Две зоны» в горизонтальном пульте. */
        PAD_ZONES(Role.REMOTE, true),
        /** Два и три пальца: прокрутка, мазки, щипок, жесты. */
        PAD_TWO_FINGERS(Role.REMOTE, true),
        /** Плитки и кнопки, кроме «Назад»: домой, звук, громкость, погасить, ×2, приложения, тусклый экран… */
        PAD_BUTTONS(Role.REMOTE, true),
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

    /** Действия пульта без Pro: «Назад» и то, что относится к самой мыши и к виду этого пульта. */
    val FREE_ACTS: Set<Act> = setOf(Act.BACK, Act.CLICK, Act.LONG_PRESS, Act.CURSOR_CENTER, Act.MODE2, Act.ROTATE, Act.NIGHT, Act.NONE)

    /** Действие пульта (плитка, жест, голосовая команда), которое требует Pro; null — бесплатное. */
    fun actFeature(a: Act): F? = when (a) {
        Act.VOICE -> F.PAD_VOICE
        Act.KEYBOARD -> F.PAD_KEYBOARD
        Act.MODE1 -> F.PAD_SCREEN
        Act.TIKTOK -> F.PAD_FEED
        in FREE_ACTS -> null
        else -> F.PAD_BUTTONS
    }

    /** Режим пульта ("touch", "mouse", "feed", "voice", "zones") → функция; бесплатен только «mouse». */
    fun modeFeature(mode: String): F = when (mode) {
        "touch" -> F.PAD_SCREEN
        "feed" -> F.PAD_FEED
        "voice" -> F.PAD_VOICE
        "zones" -> F.PAD_ZONES
        else -> F.PAD_MOUSE
    }

    /** Режим, который реально работает: выбранный, если он доступен, иначе ② «Мышь». */
    fun padMode(chosen: String, pro: Boolean): String = if (allowed(modeFeature(chosen), pro)) chosen else "mouse"

    fun actAllowed(a: Act, pro: Boolean): Boolean = actFeature(a)?.let { allowed(it, pro) } ?: true

    /** Основные клавиши (Esc, Enter, Tab, удаление, стрелки) — BASIC_KEYS (08.12: Pro); остальные — быстрые клавиши. */
    val BASIC_KEY_SET: Set<Computer.Key> = setOf(Computer.Key.ESC, Computer.Key.ENTER, Computer.Key.TAB, Computer.Key.BACKSPACE,
        Computer.Key.DELETE, Computer.Key.UP, Computer.Key.DOWN, Computer.Key.LEFT, Computer.Key.RIGHT)

    fun keyFeature(k: Computer.Key): F = if (k in BASIC_KEY_SET) F.BASIC_KEYS else F.SHORTCUTS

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
