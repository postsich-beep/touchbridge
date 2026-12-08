package ua.touchbridge.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import ua.touchbridge.pad.GestureEngine
import ua.touchbridge.pad.GestureLog
import ua.touchbridge.pad.Ptr
import kotlin.math.hypot

/**
 * Поверхность тачпада: чёрное поле, уголки по краям рабочей области, рисунок режима, кружки под пальцами,
 * «мини-экран» на фоне (если включён) и надпись о связи.
 *
 * Режим узнаётся с одного взгляда, без текста:
 *  · LOOK_MOUSE — ② белые уголки, в центре стрелка-курсор, под ней «два пальца ↕»;
 *  · LOOK_TOUCH — ① голубая рамка со скруглёнными углами (это сам экран), в центре палец с кругом касания;
 *  · LOOK_FEED — ③ крупные ▲ сверху и ▼ снизу: любое движение — шаг ленты;
 *  · LOOK_VOICE — ④ микрофон в кольце (кольцо дышит с громкостью), над ним — последняя команда; касания — как в ③.
 * Номер режима — крупно в углу. Текст подсказки — только по кнопке «?» (showHintNow).
 */
class TouchpadView(ctx: Context) : View(ctx) {
    var engine: GestureEngine? = null
    /** Начало и конец обработки одного события сенсора (и его время) — чтобы склеить отсчёты в одну команду. */
    var onBatch: ((Boolean, Long) -> Unit)? = null
    /** Номер зоны для записи жестов (0 — основная, 1 — зона свайпов в «двух зонах»). */
    var zoneId = 0
    var hint: String = ""
    var showHints = true
        set(v) { field = v; invalidate() }
    var night = false
        set(v) { field = v; invalidate() }
    /**
     * Скрытый экран (1.8): поверхность — весь экран пульта. Рисуются только тусклые уголки по краям — видно,
     * что панель на весь экран; ни рамки, ни номера, ни следов, ни вспышек, ни подсказок. Касания — как обычно.
     */
    var stealth = false
        set(v) { field = v; invalidate() }
    /** Первый палец лёг (до движка) — в «двух зонах» соседняя зона отпускает своё. */
    var onFirstDown: (() -> Unit)? = null

    /** Отменить жест извне (смена режима, поворот, пауза) — с отметкой в «чёрном ящике». */
    fun cancel() {
        val eng = engine ?: return
        if (!eng.isIdle) log(eng, SystemClock.uptimeMillis(), 'C', emptyList())
        eng.onCancel()
    }

    /** Палец сейчас на поверхности. */
    val touching: Boolean get() = fingers.isNotEmpty()
    /** Когда последний палец ушёл с поверхности (uptime). */
    var touchEndAt = 0L
        private set
    /** Крупный номер режима (①②③) и короткое имя рядом. */
    var modeNumber = ""
        set(v) { field = v; invalidate() }
    /**
     * Имя режима рядом с номером — обычным регистром (без КАПСА). Заглавными пришло — переводим в обычный
     * регистр; уже обычным («Zwei Zonen», «Две зоны») — оставляем как есть, иначе немецкие существительные
     * потеряли бы заглавную букву.
     */
    var modeLabel = ""
        set(v) {
            val loc = ua.touchbridge.core.L.locale
            field = if (v.isNotEmpty() && v == v.uppercase(loc) && v != v.lowercase(loc)) ua.touchbridge.core.L.sentence(v) else v
            invalidate()
        }
    var message: String? = null
        set(v) { field = v; invalidate() }
    var preview: Bitmap? = null
        set(v) { field = v; invalidate() }
    var look = LOOK_MOUSE
        set(v) { if (field != v) { field = v; trCount = 0; demoAt = 0L; invalidate() } }
    var cursorNx = -1f
    var cursorNy = -1f
    /** Где нарисован мини-экран (в режиме «Экран» касания попадают прямо в картинку). */
    val previewRect = RectF()

    private val d = resources.displayMetrics.density
    private val corner = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val glyphFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.ACCENT }
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val hintPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TEXT; textSize = 13f * d; typeface = Ui.regular }
    private val numPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 28f * d; typeface = Ui.bold }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f * d; typeface = Ui.bold }
    private val msgPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TEXT; textSize = 16f * d; typeface = Ui.bold }
    private val path = Path()
    private val proj = RectF()
    private val fingers = HashMap<Int, FloatArray>()
    private var tapX = 0f
    private var tapY = 0f
    private var tapAt = 0L
    private var hintLayout: StaticLayout? = null
    private var hintFor = ""
    private var hintWidth = 0
    /** До какого момента показывать текст подсказки (0 — не показывать). */
    private var hintUntil = 0L

    // один палец: где и когда коснулся, стоит ли на месте (для круга «зажато»)
    private var downAt = 0L
    private var downPx = 0f
    private var downPy = 0f
    private var single = false
    private var still = false

    // след пальца: кольцевой буфер последних точек
    private val trX = FloatArray(TRAIL)
    private val trY = FloatArray(TRAIL)
    private val trT = LongArray(TRAIL)
    private var trHead = 0
    private var trCount = 0

    /** Когда начался показ «вот так свайпают» (0 — не показываем). */
    private var demoAt = 0L
    /** Шаг ленты: какая стрелка вспыхнула и когда. */
    private var flashDir = -1
    private var flashAt = 0L

    // ④ Голос (1.9)
    /** Микрофон слушает. */
    var voiceOn = false
        set(v) { if (field != v) { field = v; invalidate() } }
    /** Громкость 0..1 — кольцо вокруг микрофона. */
    var voiceLevel = 0f
        set(v) { field = v; if (look == LOOK_VOICE && !stealth) invalidate() }
    /** Строка под микрофоном: «Слушаю», ошибка… */
    var voiceNote = ""
        set(v) { if (field != v) { field = v; invalidate() } }
    private var voiceSaid = ""
    private var voiceSaidAt = 0L
    private var voiceSaidOk = true
    private val micIcon by lazy { IconDrawable(context, "mic", C.BG, 28f) }
    private val voicePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 20f * d; typeface = Ui.bold }
    private val notePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 13f * d; typeface = Ui.regular }

    /** Услышанное — крупно над микрофоном на 2,5 с (ok = false — не команда, серым). */
    fun voiceHeard(text: String, ok: Boolean) {
        voiceSaid = text; voiceSaidOk = ok; voiceSaidAt = SystemClock.uptimeMillis()
        invalidate()
    }

    private fun pointers(e: MotionEvent, skip: Int = -1): List<Ptr> {
        val out = ArrayList<Ptr>(e.pointerCount)
        for (i in 0 until e.pointerCount) if (i != skip) out.add(Ptr(e.getPointerId(i), e.getX(i) / d, e.getY(i) / d))
        return out
    }

    private fun historical(e: MotionEvent, h: Int): List<Ptr> {
        val out = ArrayList<Ptr>(e.pointerCount)
        for (i in 0 until e.pointerCount) out.add(Ptr(e.getPointerId(i), e.getHistoricalX(i, h) / d, e.getHistoricalY(i, h) / d))
        return out
    }

    private fun trailAdd(x: Float, y: Float, t: Long) {
        trX[trHead] = x; trY[trHead] = y; trT[trHead] = t
        trHead = (trHead + 1) % TRAIL
        if (trCount < TRAIL) trCount++
    }

    // всё, что уходит в движок, при включённой записи попадает и в «чёрный ящик»
    private fun log(eng: GestureEngine, t: Long, kind: Char, ptrs: List<Ptr>) {
        if (GestureLog.enabled) GestureLog.record(zoneId, eng.mode, t, kind, ptrs)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val eng = engine ?: return true
        val t = e.eventTime
        onBatch?.invoke(true, t)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                onFirstDown?.invoke()
                demoAt = 0L
                hintUntil = 0L
                downAt = t; downPx = e.x; downPy = e.y
                single = true; still = true
                trCount = 0
                if (look != LOOK_MOUSE) trailAdd(e.x, e.y, t)
                log(eng, t, 'D', listOf(Ptr(e.getPointerId(0), e.x / d, e.y / d)))
                eng.onDown(t, e.x / d, e.y / d)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                single = false
                trCount = 0
                val all = pointers(e)
                log(eng, t, 'P', all)
                eng.onPointerDown(t, all)
            }
            MotionEvent.ACTION_MOVE -> {
                // промежуточные отсчёты сенсора — и для одного, и для нескольких пальцев: мазок не теряет начало
                for (h in 0 until e.historySize) {
                    val ht = e.getHistoricalEventTime(h)
                    val ps = historical(e, h)
                    if (single && look != LOOK_MOUSE && ps.size == 1) trailAdd(ps[0].x * d, ps[0].y * d, ht)
                    log(eng, ht, 'M', ps)
                    eng.onMove(ht, ps)
                }
                if (single) {
                    if (hypot(e.x - downPx, e.y - downPy) > 9 * d) still = false
                    if (look != LOOK_MOUSE) trailAdd(e.x, e.y, t)
                }
                val all = pointers(e)
                log(eng, t, 'M', all)
                eng.onMove(t, all)
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // сначала последняя точка всех пальцев (включая поднятый), потом — кто остался
                val all = pointers(e)
                log(eng, t, 'M', all)
                eng.onMove(t, all)
                val rest = pointers(e, e.actionIndex)
                log(eng, t, 'U', rest)
                eng.onPointerUp(t, rest)
            }
            MotionEvent.ACTION_UP -> {
                if (t - e.downTime < 260) { tapX = e.x; tapY = e.y; tapAt = SystemClock.uptimeMillis() }
                val p = listOf(Ptr(e.getPointerId(0), e.x / d, e.y / d))
                log(eng, t, 'M', p)
                eng.onMove(t, p)
                log(eng, t, 'E', p)
                eng.onUp(t, e.x / d, e.y / d)
            }
            MotionEvent.ACTION_CANCEL -> { log(eng, t, 'C', emptyList()); eng.onCancel() }
        }
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) touchEndAt = SystemClock.uptimeMillis()
        onBatch?.invoke(false, t)
        fingers.clear()
        if (e.actionMasked != MotionEvent.ACTION_UP && e.actionMasked != MotionEvent.ACTION_CANCEL) {
            for (i in 0 until e.pointerCount) {
                if (e.actionMasked == MotionEvent.ACTION_POINTER_UP && i == e.actionIndex) continue
                fingers[e.getPointerId(i)] = floatArrayOf(e.getX(i), e.getY(i))
            }
        }
        invalidate()
        return true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (Build.VERSION.SDK_INT >= 29) {
            // жест «назад» системы не должен срабатывать у краёв тачпада
            val edge = (32 * d).toInt()
            systemGestureExclusionRects = listOf(Rect(0, 0, edge, h), Rect(w - edge, 0, w, h))
        }
    }

    /** Показать текст подсказки на несколько секунд (кнопка «?»); в «Экране» и «Ленте» сначала сам свайп. */
    fun showHintNow() {
        val now = SystemClock.uptimeMillis()
        demoAt = if (look != LOOK_MOUSE && showHints) now else 0L
        hintUntil = now + (if (demoAt != 0L) 2 * DEMO_MS else 0L) + HINT_MS
        invalidate()
    }

    /** Шаг ленты: на четверть секунды крупная стрелка в его сторону. */
    fun flashStep(dir: Int) {
        flashDir = dir
        flashAt = SystemClock.uptimeMillis()
        invalidate()
    }

    /**
     * Какая часть поверхности изображает экран: мини-экран, если он показан, иначе всё поле между уголками.
     * Уголки рамки — это углы экрана.
     */
    private fun projection(): RectF {
        if (preview != null && previewRect.width() > 0) return previewRect
        val i = INSET * d
        proj.set(i, i, (width - i).coerceAtLeast(i + 1f), (height - i).coerceAtLeast(i + 1f))
        return proj
    }

    /** Точка тачпада (dp) → доли управляемого экрана для режима «Экран». */
    fun mapDirect(xDp: Float, yDp: Float): FloatArray {
        val r = projection()
        return floatArrayOf((xDp * d - r.left) / r.width(), (yDp * d - r.top) / r.height())
    }

    /** Уголок рабочей области: вершина в (x, y), стороны уходят в направлениях sx и sy. */
    private fun bracket(c: Canvas, x: Float, y: Float, sx: Int, sy: Int, len: Float, rad: Float) {
        path.rewind()
        path.moveTo(x, y + sy * len)
        if (rad > 0f) { path.lineTo(x, y + sy * rad); path.quadTo(x, y, x + sx * rad, y) } else path.lineTo(x, y)
        path.lineTo(x + sx * len, y)
        c.drawPath(path, corner)
    }

    /** Треугольник остриём в сторону (dx, dy), с центром в (x, y). */
    private fun triangle(c: Canvas, x: Float, y: Float, dx: Int, dy: Int, s: Float, p: Paint) {
        path.rewind()
        if (dy != 0) {
            path.moveTo(x, y + dy * s * 0.6f); path.lineTo(x - s, y - dy * s * 0.5f); path.lineTo(x + s, y - dy * s * 0.5f)
        } else {
            path.moveTo(x + dx * s * 0.6f, y); path.lineTo(x - dx * s * 0.5f, y - s); path.lineTo(x - dx * s * 0.5f, y + s)
        }
        path.close()
        c.drawPath(path, p)
    }

    /** ②: стрелка-курсор и под ней «два пальца ↕». */
    private fun drawMouseGlyph(c: Canvas, cx: Float, cy: Float, tint: Int, a: Float) {
        val s = 1.6f * d
        path.rewind()
        path.moveTo(cx - 6 * s, cy - 22 * s)
        path.lineTo(cx - 6 * s, cy + 2 * s)
        path.lineTo(cx, cy - 4 * s)
        path.lineTo(cx + 4 * s, cy + 5 * s)
        path.lineTo(cx + 7.5f * s, cy + 3.5f * s)
        path.lineTo(cx + 3.5f * s, cy - 5.5f * s)
        path.lineTo(cx + 11 * s, cy - 6 * s)
        path.close()
        glyph.color = tint; glyph.alpha = (110 * a).toInt(); glyph.strokeWidth = 1.6f * d
        c.drawPath(path, glyph)
        // два пальца и стрелки вверх-вниз
        val fy = cy + 46 * d
        glyphFill.color = tint; glyphFill.alpha = (70 * a).toInt()
        c.drawCircle(cx - 9 * d, fy, 7 * d, glyphFill)
        c.drawCircle(cx + 9 * d, fy, 7 * d, glyphFill)
        glyphFill.alpha = (95 * a).toInt()
        triangle(c, cx, fy - 19 * d, 0, -1, 6 * d, glyphFill)
        triangle(c, cx, fy + 19 * d, 0, 1, 6 * d, glyphFill)
    }

    /**
     * Скрытый экран: четыре тусклых уголка у краёв — «панель на весь экран». Раз в минуту чуть сдвигаются
     * (как ☀ и 👁), чтобы не выжигать экран.
     */
    private fun drawStealthMarks(c: Canvas) {
        val minute = SystemClock.uptimeMillis() / 60_000L
        val sx = ((minute % 3) - 1) * 1.5f * d
        val sy = (((minute / 3) % 3) - 1) * 1.5f * d
        val i = STEALTH_INSET * d
        val l = i + sx; val t = i + sy
        val r = width - i + sx; val b = height - i + sy
        val len = STEALTH_LEN * d
        corner.color = C.TEXT
        corner.strokeWidth = 2f * d
        corner.alpha = STEALTH_ALPHA
        bracket(c, l, t, 1, 1, len, 0f); bracket(c, r, t, -1, 1, len, 0f)
        bracket(c, l, b, 1, -1, len, 0f); bracket(c, r, b, -1, -1, len, 0f)
        // одна перерисовка к началу следующей минуты (не цепочка от каждого кадра — касания тоже перерисовывают)
        removeCallbacks(stealthTick)
        postDelayed(stealthTick, 60_000L - SystemClock.uptimeMillis() % 60_000L + 50L)
    }

    private val stealthTick = Runnable { invalidate() }

    override fun onDraw(c: Canvas) {
        if (stealth) { drawStealthMarks(c); return }
        val w = width.toFloat()
        val h = height.toFloat()
        val dim = if (night) 0.3f else 1f
        val now = SystemClock.uptimeMillis()
        val touch = look == LOOK_TOUCH
        val tint = if (touch) C.ACCENT else C.TEXT
        var anim = false

        // мини-экран
        val bmp = preview
        if (bmp != null) {
            val s = minOf((w - 24 * d) / bmp.width, (h - 24 * d) / bmp.height)
            val bw = bmp.width * s
            val bh = bmp.height * s
            previewRect.set((w - bw) / 2, (h - bh) / 2, (w + bw) / 2, (h + bh) / 2)
            bmpPaint.alpha = (if (night) 70 else 170)
            c.drawBitmap(bmp, null, previewRect, bmpPaint)
            if (touch) {
                frame.color = C.ACCENT; frame.alpha = (120 * dim).toInt(); frame.strokeWidth = 1.2f * d
                c.drawRect(previewRect, frame)
            }
            if (cursorNx >= 0) {
                dotPaint.alpha = (255 * dim).toInt()
                c.drawCircle(previewRect.left + cursorNx * bw, previewRect.top + cursorNy * bh, 5 * d, dotPaint)
            }
        } else previewRect.setEmpty()

        // рабочая область: уголки (у «Экрана» — рамка со скруглёнными углами)
        val inset = INSET * d
        val l = inset; val t = inset; val r = w - inset; val b = h - inset
        val rad = if (touch) 16 * d else 0f
        val len = (if (touch) 30 else 26) * d
        if (touch && bmp == null) {
            frame.color = C.ACCENT; frame.alpha = (46 * dim).toInt(); frame.strokeWidth = 1f * d
            c.drawRoundRect(l, t, r, b, rad, rad, frame)
        }
        corner.color = tint
        corner.strokeWidth = 2.2f * d
        corner.alpha = (210 * dim).toInt()
        bracket(c, l, t, 1, 1, len, rad); bracket(c, r, t, -1, 1, len, rad)
        bracket(c, l, b, 1, -1, len, rad); bracket(c, r, b, -1, -1, len, rad)

        // рисунок режима: виден, пока поверхность свободна
        val calm = bmp == null && message == null && fingers.isEmpty() && h > 140 * d && w > 140 * d
        if (calm) when (look) {
            LOOK_MOUSE -> drawMouseGlyph(c, w / 2, h / 2 - 22 * d, tint, dim)
            LOOK_FEED, LOOK_VOICE -> {
                glyphFill.color = tint
                glyphFill.alpha = ((if (look == LOOK_VOICE) 30 else 55) * dim).toInt()
                val s = minOf(w, h) * (if (look == LOOK_VOICE) 0.06f else 0.09f)
                triangle(c, w / 2, t + 22 * d + s, 0, -1, s, glyphFill)
                triangle(c, w / 2, b - 22 * d - s, 0, 1, s, glyphFill)
            }
            else -> {
                ring.color = C.ACCENT; ring.strokeWidth = 1.6f * d; ring.alpha = (70 * dim).toInt()
                c.drawCircle(w / 2, h / 2, 26 * d, ring)
                fillPaint.color = C.ACCENT; fillPaint.alpha = (40 * dim).toInt()
                c.drawCircle(w / 2, h / 2, 14 * d, fillPaint)
            }
        }

        if (look == LOOK_VOICE && bmp == null && message == null && h > 140 * d) anim = drawVoice(c, w, h, dim, now) || anim

        // номер режима — крупно; рядом короткое имя
        if (modeNumber.isNotEmpty() || modeLabel.isNotEmpty()) {
            numPaint.color = tint
            numPaint.alpha = (150 * dim).toInt()
            val nx = l + 10 * d
            val ny = b - 10 * d
            c.drawText(modeNumber, nx, ny, numPaint)
            // имя режима мелкое (11) — второстепенным серым, а не прозрачным синим: читается (WCAG AA), не отвлекает
            labelPaint.color = C.DIM
            labelPaint.alpha = (255 * dim).toInt()
            val lx = nx + (if (modeNumber.isNotEmpty()) numPaint.measureText(modeNumber) + 8 * d else 0f)
            c.drawText(modeLabel, lx, ny - 4 * d, labelPaint)
        }

        // вспышка шага ленты
        val fa = now - flashAt
        if (flashDir >= 0 && fa < FLASH_MS) {
            val k = 1f - fa / FLASH_MS.toFloat()
            glyphFill.color = tint
            glyphFill.alpha = (200 * k * dim).toInt()
            val s = minOf(w, h) * 0.16f
            when (flashDir) {
                GestureEngine.A_UP -> triangle(c, w / 2, h / 2, 0, -1, s, glyphFill)
                GestureEngine.A_DOWN -> triangle(c, w / 2, h / 2, 0, 1, s, glyphFill)
                GestureEngine.A_LEFT -> triangle(c, w / 2, h / 2, -1, 0, s, glyphFill)
                else -> triangle(c, w / 2, h / 2, 1, 0, s, glyphFill)
            }
            anim = true
        }

        // показ свайпа: палец ведёт вверх, потом вниз — потом текст подсказки
        val demoT = now - demoAt
        val demo = demoAt != 0L && demoT < 2 * DEMO_MS && showHints && message == null && bmp == null && fingers.isEmpty()
        if (demo) {
            val up = demoT < DEMO_MS
            val cyc = (demoT % DEMO_MS) / DEMO_MS.toFloat()
            val k = ((cyc - 0.15f) / 0.5f).coerceIn(0f, 1f)
            val ease = k * k * (3f - 2f * k)
            val a = (if (cyc < 0.15f) cyc / 0.15f else if (cyc > 0.7f) (1f - cyc) / 0.3f else 1f).coerceIn(0f, 1f) * dim
            val span = minOf(h * 0.2f, 64 * d) * (if (up) 1f else -1f)
            val y0 = h / 2 + span
            val y = y0 - 2 * span * ease
            trailPaint.color = tint
            trailPaint.strokeWidth = 5f * d
            trailPaint.alpha = (70 * a).toInt()
            c.drawLine(w / 2, y0, w / 2, y, trailPaint)
            fillPaint.color = tint; fillPaint.alpha = (55 * a).toInt()
            c.drawCircle(w / 2, y, 15 * d, fillPaint)
            ring.color = tint; ring.strokeWidth = 1.6f * d; ring.alpha = (210 * a).toInt()
            c.drawCircle(w / 2, y, 15 * d, ring)
            anim = true
        }

        // текст подсказки — только по «?», на несколько секунд
        if (!demo && showHints && hint.isNotEmpty() && message == null && bmp == null && fingers.isEmpty() && now < hintUntil) {
            val left = hintUntil - now
            val a = if (left < 800) left / 800f else 1f
            val side = 28 * d
            val lw = (w - 2 * side).toInt().coerceAtLeast(10)
            if (hintFor != hint || hintWidth != lw) {
                hintLayout = makeLayout(hint, hintPaint, lw)
                hintFor = hint; hintWidth = lw
            }
            // подложка, чтобы текст читался поверх рисунка режима
            hintLayout?.let {
                val top = (h - it.height) / 2
                fillPaint.color = C.BG; fillPaint.alpha = (215 * a).toInt()
                c.drawRoundRect(side - 10 * d, top - 10 * d, w - side + 10 * d, top + it.height + 10 * d, 14 * d, 14 * d, fillPaint)
                hintPaint.alpha = (200 * a * dim).toInt()
                c.save(); c.translate(side, top); it.draw(c); c.restore()
            }
            anim = true
        }

        // след пальца
        if (trCount > 1) {
            var alive = false
            trailPaint.color = tint
            for (i in 1 until trCount) {
                val p0 = (trHead - trCount + i - 1 + 2 * TRAIL) % TRAIL
                val p1 = (p0 + 1) % TRAIL
                val age = now - trT[p1]
                if (age >= TRAIL_MS) continue
                alive = true
                val k = 1f - age / TRAIL_MS.toFloat()
                trailPaint.alpha = (150 * k * dim).toInt()
                trailPaint.strokeWidth = (2f + 5f * k) * d
                c.drawLine(trX[p0], trY[p0], trX[p1], trY[p1], trailPaint)
            }
            if (alive) anim = true else trCount = 0
        }

        // пальцы
        ring.color = tint
        ring.strokeWidth = 1.5f * d
        ring.alpha = (90 * dim).toInt()
        for (p in fingers.values) c.drawCircle(p[0], p[1], 26 * d, ring)

        // палец стоит на месте — касание удерживается: круг «зажато»
        if (look != LOOK_MOUSE && single && still && fingers.size == 1) {
            // время события и uptimeMillis идут от одних часов
            // в «Ленте» ×2 включается позже (feedHoldMs) — круг «зажато» тогда же
            val from = if (look == LOOK_FEED || look == LOOK_VOICE) engine?.feedHoldMs ?: 600L else 350L
            val hold = now - downAt
            if (hold > from) {
                val k = ((hold - from) / 260f).coerceAtMost(1f)
                val p = fingers.values.first()
                fillPaint.color = tint; fillPaint.alpha = (60 * k * dim).toInt()
                c.drawCircle(p[0], p[1], (26 + 12 * k) * d, fillPaint)
                ring.strokeWidth = 2.2f * d
                ring.alpha = (230 * k * dim).toInt()
                c.drawCircle(p[0], p[1], (26 + 12 * k) * d, ring)
            }
            if (hold < from + 300) anim = true
        }

        // короткий тап
        val ta = now - tapAt
        if (ta < 300) {
            ring.strokeWidth = 1.5f * d
            ring.alpha = ((1 - ta / 300f) * 160 * dim).toInt()
            c.drawCircle(tapX, tapY, (10 + 26 * ta / 300f) * d, ring)
            anim = true
        }

        // нет связи
        message?.let {
            val lay = makeLayout(it, msgPaint, (w - 64 * d).toInt().coerceAtLeast(10))
            msgPaint.alpha = if (night) 90 else 230
            c.save(); c.translate(32 * d, (h - lay.height) / 2); lay.draw(c); c.restore()
        }

        if (anim) postInvalidateOnAnimation()
    }

    /** ④: микрофон в кольце, под ним состояние, над ним — последнее услышанное. true — ещё анимируется. */
    private fun drawVoice(c: Canvas, w: Float, h: Float, dim: Float, now: Long): Boolean {
        val cx = w / 2
        val cy = h / 2
        val r0 = 30 * d
        if (voiceOn) {
            fillPaint.color = C.ACCENT
            fillPaint.alpha = (50 * dim).toInt()
            c.drawCircle(cx, cy, r0 * (1.05f + 0.55f * voiceLevel), fillPaint)
            fillPaint.alpha = (255 * dim).toInt()
            c.drawCircle(cx, cy, r0 * 0.8f, fillPaint)
            micIcon.color = C.BG
        } else {
            ring.color = C.DIM; ring.strokeWidth = 1.6f * d; ring.alpha = (160 * dim).toInt()
            c.drawCircle(cx, cy, r0 * 0.8f, ring)
            micIcon.color = C.DIM
        }
        val s = (14 * d).toInt()
        micIcon.alpha = (255 * dim).toInt()
        micIcon.setBounds((cx - s).toInt(), (cy - s).toInt(), (cx + s).toInt(), (cy + s).toInt())
        micIcon.draw(c)
        if (voiceNote.isNotEmpty()) {
            notePaint.color = C.DIM
            notePaint.alpha = (255 * dim).toInt()
            val line = TextUtils.ellipsize(voiceNote, notePaint, w - 40 * d, TextUtils.TruncateAt.END).toString()
            c.drawText(line, cx, cy + r0 * 1.6f + 14 * d, notePaint)
        }
        val age = now - voiceSaidAt
        if (voiceSaid.isNotEmpty() && age < SAID_MS) {
            val k = if (age > SAID_MS - 600) (SAID_MS - age) / 600f else 1f
            voicePaint.color = if (voiceSaidOk) C.TEXT else C.DIM
            voicePaint.alpha = (255 * k * dim).toInt()
            val line = TextUtils.ellipsize(voiceSaid, voicePaint, w - 40 * d, TextUtils.TruncateAt.END).toString()
            c.drawText(line, cx, cy - r0 * 1.6f - 6 * d, voicePaint)
            return true
        }
        return false
    }

    @Suppress("DEPRECATION")
    private fun makeLayout(s: String, p: TextPaint, w: Int): StaticLayout =
        if (Build.VERSION.SDK_INT >= 23) StaticLayout.Builder.obtain(s, 0, s.length, p, w)
            .setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(0f, 1.35f).build()
        else StaticLayout(s, p, w, Layout.Alignment.ALIGN_CENTER, 1.35f, 0f, false)

    companion object {
        const val LOOK_MOUSE = 0
        const val LOOK_TOUCH = 1
        const val LOOK_FEED = 2
        const val LOOK_VOICE = 3
        /** Сколько показывать услышанную команду. */
        private const val SAID_MS = 2500L

        private const val INSET = 10f
        /** Уголки скрытого экрана: отступ от края и длина стороны (dp), яркость (из 255; экран на 5 %). */
        private const val STEALTH_INSET = 8f
        private const val STEALTH_LEN = 20f
        private const val STEALTH_ALPHA = 120
        private const val TRAIL = 48
        private const val TRAIL_MS = 240L
        private const val DEMO_MS = 1500L
        private const val HINT_MS = 6000L
        private const val FLASH_MS = 250L
    }
}
