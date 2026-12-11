package com.hsh.mytape

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.res.ResourcesCompat
import kotlin.math.min

/**
 * 3D 데크의 **앞면 텍스처** — 사진(deck_base) 위에 데크의 모든 글자와 표시를 한 장으로 굽는다.
 *
 * 이렇게 굽는 이유: 예전에는 글자·버튼을 GL 위에 Compose 층으로 따로 얹어 같은 원근으로 돌렸는데,
 * 두 겹이 조금만 어긋나도 "글자만 움직이고 기기는 가만히 있는" 것처럼 보였다.
 * 이제 글자는 본체와 **같은 비트맵, 같은 메쉬**의 일부라서 기울이면 100% 한 덩어리로 돈다.
 *
 * 그리는 것: 곡 제목(손글씨) · 검색 글자·커서 · 카운터 숫자판(플립) · 위 건반 4개(재생 방식·PORTRAIT LOCK 포함) ·
 *   재생 건반 5개(눌림·주황 불빛) · REPEAT 불 · B면 배지 · 카운터 불 · 마이크 불.
 *
 * 매 프레임 그리지 않는다 — 이 상태(FaceSpec)가 바뀔 때만 한 장을 다시 굽고 GL 텍스처로 올린다.
 * 플립 시계가 도는 0.32초 동안만 카운터 칸만 다시 굽고(GL 은 그 칸만 부분 업로드), 끝나면 다시 멈춘다.
 * 릴이 도는 것은 GL 안에서 따로 60fps 로 그린다.
 */
data class FaceSpec(
    val title: String,
    /** 카운터 네 자리 ("0084") */
    val counter: String,
    val query: String,
    val playing: Boolean,
    val searching: Boolean,
    val listening: Boolean,
    val sideB: Boolean,
    val remain: Boolean,
    val repeatOne: Boolean,
    val bgPlay: Boolean,
    val fullScreen: Boolean,
    /** 재생 방식 — S 셔플, A 전체 반복, O 한 번만(ONE WAY) */
    val mode: String,
    val portraitLock: Boolean,
    /** 검색창 커서가 지금 보이는 순간인지 (깜박임) */
    val cursor: Boolean,
    /** 지금 손가락이 닿아 있는 자리 */
    val pressed: Target? = null,
    /** PLAY·PAUSE 불빛 (2D 화면과 같은 규칙) */
    val litPlay: Boolean = false,
    val litPause: Boolean = false,
    /** 플립 시계 — 넘어가기 전 숫자 네 자리 (비었거나 t=1 이면 플립 없음) */
    val flipPrev: String = "",
    /** 플립 진행도 0..1 (0.32초 동안) */
    val flipT: Float = 1f,
)

/** GL 로 올릴 때의 범위 — full 이면 한 장 전부, 아니면 [rect] 만 */
class FaceDirty {
    /** 아직 올리지 않은 변화가 있는지 */
    var pending = false
    var full = false
    val rect = Rect()

    fun markAll() {
        pending = true
        full = true
        rect.setEmpty()
    }

    fun mark(r: Rect) {
        if (full) return
        pending = true
        if (rect.isEmpty) rect.set(r) else rect.union(r)
    }

    /** 올린 뒤 비운다 (GL 스레드, [DeckFace.lock] 안에서) */
    fun clear() {
        pending = false
        full = false
        rect.setEmpty()
    }
}

@Suppress("TooManyFunctions")
class DeckFace(ctx: Context) {

    /** GL 로 올릴 한 장. 그리는 동안에는 [lock] 을 잡는다 */
    val bitmap: Bitmap = Bitmap.createBitmap(PHOTO_W.toInt(), PHOTO_H.toInt(), Bitmap.Config.ARGB_8888)
    val lock = Any()

    private val app = ctx.applicationContext
    private val canvas = Canvas(bitmap)

    private fun img(id: Int): Bitmap? {
        val o = BitmapFactory.Options().apply {
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching { BitmapFactory.decodeResource(app.resources, id, o) }.getOrNull()
    }

    private val base = img(R.drawable.deck_base)
    private val badgeB = img(R.drawable.badge_b)
    private val lit = mapOf(
        KeyId.REW to img(R.drawable.lit_rew),
        KeyId.PLAY to img(R.drawable.lit_play),
        KeyId.PAUSE to img(R.drawable.lit_pause),
        KeyId.STOP to img(R.drawable.lit_stop),
        KeyId.FF to img(R.drawable.lit_ff),
    )

    private val handFace: Typeface? =
        runCatching { ResourcesCompat.getFont(app, R.font.nanum_pen) }.getOrNull()
    private val flipFace: Typeface =
        runCatching { ResourcesCompat.getFont(app, R.font.flip_digits) }.getOrNull()
            ?: Typeface.create("sans-serif-condensed", Typeface.BOLD)

    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = handFace
        textAlign = Paint.Align.CENTER
        color = 0xFF2A241D.toInt()
    }
    private val searchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        textAlign = Paint.Align.LEFT
    }
    private val digitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = flipFace
        textAlign = Paint.Align.CENTER
        color = 0xFFDAD8D2.toInt()
    }
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        textAlign = Paint.Align.LEFT
    }
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val imgPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val rect = RectF()
    private val bounds = Rect()

    private var last: FaceSpec? = null

    /** GL 이 어느 범위를 다시 올려야 하는지 ([lock] 안에서 함께 본다) */
    val dirty = FaceDirty()

    /** 바뀐 것이 없으면 그리지 않고 false */
    fun draw(spec: FaceSpec): Boolean {
        if (spec == last) return false
        val before = last
        last = spec
        // 카운터(숫자·플립 진행도)만 바뀐 경우 — 그 칸만 다시 굽는다 (전체를 매 프레임 굽지 않는다)
        val onlyFlip = before != null &&
            spec.copy(counter = before.counter, flipPrev = before.flipPrev, flipT = before.flipT) == before
        synchronized(lock) {
            if (onlyFlip) {
                paintCounterArea(spec)
                dirty.mark(COUNTER_DIRTY)
            } else {
                paint(spec)
                dirty.markAll()
            }
        }
        return true
    }

    /** 처음 한 장 (GL 텍스처가 아직 없을 때) */
    fun ensure(spec: FaceSpec) {
        if (last == null) draw(spec)
    }

    // ------------------------------------------------------------------ 한 장 굽기
    private fun paint(spec: FaceSpec) {
        canvas.drawColor(Color.BLACK)
        if (base != null) canvas.drawBitmap(base, null, RectF(0f, 0f, PHOTO_W, PHOTO_H), imgPaint)

        // B면 배지 — 왼쪽 네모
        if (spec.sideB) badgeB?.let { drawAt(it, SIDE_BADGE) }

        // 카운터 불 — 멈춰 있거나 숫자판이 남은 시간을 보이는 중이면 끈다
        if (!spec.playing || spec.remain) {
            solid.color = Color.argb(199, 0x1A, 0x17, 0x14)
            canvas.drawCircle(LED.x, LED.y, 11f, solid)
        }

        // 마이크 — 듣는 중
        if (spec.listening) {
            val cx = MIC.x + MIC.w / 2f
            val cy = MIC.y + MIC.h / 2f
            val r = min(MIC.w, MIC.h) * 0.62f
            solid.shader = RadialGradient(
                cx, cy, r,
                intArrayOf(
                    Palette.amber.copy(alpha = 0.75f).toArgb(),
                    Palette.amber.copy(alpha = 0.25f).toArgb(),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(cx, cy, r, solid)
            solid.shader = null
            stroke.color = Palette.amberHot.toArgb()
            stroke.strokeWidth = 2.2f
            canvas.drawCircle(cx, cy, r * 0.62f, stroke)
        }

        drawTitle(spec)
        drawSearch(spec)
        drawCounter(spec.counter, spec.flipPrev, spec.flipT)
        drawRepeat(spec)
        drawTopKeys(spec)
        drawKeys(spec)
    }

    /** 카운터 칸만 다시 굽기 — 플립 애니메이션 프레임 (사진 바탕부터 그 칸만 다시) */
    private fun paintCounterArea(spec: FaceSpec) {
        canvas.save()
        canvas.clipRect(COUNTER_DIRTY)
        if (base != null) {
            canvas.drawBitmap(base, Rect(COUNTER_DIRTY), RectF(COUNTER_DIRTY), imgPaint)
        } else {
            canvas.drawColor(Color.BLACK)
        }
        drawCounter(spec.counter, spec.flipPrev, spec.flipT)
        canvas.restore()
    }

    private fun drawAt(bmp: Bitmap, s: Spot) {
        canvas.drawBitmap(bmp, null, RectF(s.x, s.y, s.x + s.w, s.y + s.h), imgPaint)
    }

    // 곡 제목 — 손글씨, 라벨 폭에 맞춰 크기를 줄이고 넘치면 …
    private fun drawTitle(spec: FaceSpec) {
        val title = shortTitle(spec.title, 90)
        if (title.isEmpty()) return
        val size = when {
            title.length <= 18 -> 48f
            title.length <= 26 -> 42f
            title.length <= 34 -> 37f
            else -> 33f
        }
        titlePaint.textSize = size
        val text = fit(titlePaint, title, TITLE.w)
        val fm = titlePaint.fontMetrics
        val baseline = TITLE.y + TITLE.h - 4f - fm.descent
        canvas.drawText(text, TITLE.x + TITLE.w / 2f, baseline, titlePaint)
    }

    // 검색창 — 듣는 중/찾는 중 안내, 입력한 글자, 깜박이는 커서, 지우기 ✕
    private fun drawSearch(spec: FaceSpec) {
        val cy = SEARCH_TEXT.y + SEARCH_TEXT.h / 2f
        val fm = searchPaint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f
        searchPaint.textSize = 30f
        if (spec.query.isEmpty()) {
            val hint = when {
                spec.listening -> "듣고 있어요…"
                spec.searching -> "찾는 중…"
                else -> "Search music…"
            }
            searchPaint.color =
                if (spec.listening) Palette.amber.toArgb() else 0xFF77736D.toInt()
            canvas.drawText(hint, SEARCH_TEXT.x, baseline, searchPaint)
        } else {
            searchPaint.color = Palette.text.toArgb()
            val text = fit(searchPaint, spec.query, SEARCH_TEXT.w - 4f)
            canvas.drawText(text, SEARCH_TEXT.x, baseline, searchPaint)
            if (spec.cursor) {
                val w = min(searchPaint.measureText(text), SEARCH_TEXT.w - 6f)
                solid.color = Palette.amber.toArgb()
                canvas.drawRect(
                    SEARCH_TEXT.x + w + 2f, cy - 18f,
                    SEARCH_TEXT.x + w + 4.5f, cy + 18f, solid,
                )
            }
        }
        // 지우기 ✕ — 글자가 있을 때만
        if (spec.query.isNotEmpty()) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                textSize = 24f
                color = 0xFF8A857D.toInt()
            }
            canvas.drawText(
                "✕", CLEAR_X.x + CLEAR_X.w / 2f,
                CLEAR_X.y + CLEAR_X.h / 2f - (p.fontMetrics.ascent + p.fontMetrics.descent) / 2f,
                p,
            )
        }
    }

    // 카운터 숫자판 — 두 판(위/아래)의 그라데이션 바탕 + 이음매 + 숫자
    // 숫자가 바뀌는 칸은 2D 화면과 같이 위 반쪽이 접혀 내려오고 아래 반쪽이 다시 붙는다
    private fun drawCounter(text: String, prev: String, t: Float) {
        val top = COUNTER_TOP
        val bottom = COUNTER_BOTTOM
        val seam = top + (bottom - top) * FLIP_SEAM
        digitPaint.textSize = bottom - top
        digitPaint.getTextBounds("0", 0, 1, bounds)
        val baseline = seam + bounds.height() / 2f
        COUNTER_CELLS.forEachIndexed { i, (x0, x1) ->
            val w = x1 - x0
            val r = w * 0.06f
            plate(x0, x1, top, seam, r, upper = true)
            plate(x0, x1, seam, bottom, r, upper = false)
            val ch = text.getOrNull(i)?.toString() ?: "0"
            val old = prev.getOrNull(i)?.toString()
            if (t < 1f && old != null && old != ch) {
                flipCell(x0, x1, top, bottom, seam, r, baseline, old, ch, t)
            } else {
                clipDigit(ch, x0, x1, top, seam, baseline)
                clipDigit(ch, x0, x1, seam, bottom, baseline)
            }
            // 이음매
            solid.color = Color.argb(191, 0, 0, 0)
            canvas.drawRect(x0, seam - 0.8f, x1, seam + 0.8f, solid)
        }
    }

    /** 위·아래 판 바탕 (그라데이션 + 둥근 모서리) */
    private fun plate(x0: Float, x1: Float, y0: Float, y1: Float, r: Float, upper: Boolean) {
        solid.shader = LinearGradient(
            x0, y0, x0, y1,
            if (upper) intArrayOf(0xFF242423.toInt(), 0xFF1C1C1B.toInt())
            else intArrayOf(0xFF161615.toInt(), 0xFF1B1B1A.toInt()),
            null, Shader.TileMode.CLAMP,
        )
        rect.set(x0, y0, x1, y1)
        canvas.drawRoundRect(rect, r, r, solid)
        solid.shader = null
    }

    /** 숫자 반쪽만 — 판 위에 이음매 위(또는 아래)만 그린다 */
    private fun clipDigit(ch: String, x0: Float, x1: Float, y0: Float, y1: Float, baseline: Float) {
        canvas.save()
        canvas.clipRect(x0, y0, x1, y1)
        canvas.drawText(ch, (x0 + x1) / 2f, baseline, digitPaint)
        canvas.restore()
    }

    /**
     * 플립 한 칸 — 2D([PhotoDeck.kt] 의 FlipDigit)와 같은 두 단계:
     *  ① 위 판(옛 숫자 윗반)이 이음매를 축으로 앞으로 꺾여 내려온다 (0° → 90°)
     *  ② 아래 판(새 숫자 아랫반)이 내려와 탁 붙는다 (90° → 0°, 살짝 지나침)
     * 원근은 판을 이음매 쪽으로 세로로 납작하게 줄여(cos) 그리고 그늘로 깊이를 준다.
     */
    private fun flipCell(
        x0: Float, x1: Float, top: Float, bottom: Float, seam: Float, r: Float,
        baseline: Float, old: String, new: String, t: Float,
    ) {
        val upperH = seam - top
        val lowerH = bottom - seam
        if (t < 0.5f) {
            // 뒤판: 위 = 새 숫자, 아래 = 옛 숫자
            clipDigit(new, x0, x1, top, seam, baseline)
            clipDigit(old, x0, x1, seam, bottom, baseline)
            val a = (t / 0.5f).let { it * it }
            val ang = 90f * a
            val h = upperH * kotlin.math.cos(Math.toRadians(ang.toDouble())).toFloat()
            if (h > 0.5f) {
                canvas.save()
                canvas.clipRect(x0, seam - h, x1, seam)
                canvas.translate(0f, seam)
                canvas.scale(1f, h / upperH)
                canvas.translate(0f, -seam)
                plate(x0, x1, top, seam, r, upper = true)
                clipDigit(old, x0, x1, top, seam, baseline)
                canvas.restore()
                solid.color = Color.argb((150f * a).toInt().coerceIn(0, 255), 0, 0, 0)
                canvas.drawRect(x0, seam - h, x1, seam, solid)
            }
        } else {
            // 뒤판: 위 = 새 숫자, 아래 = 옛 숫자
            clipDigit(new, x0, x1, top, seam, baseline)
            clipDigit(old, x0, x1, seam, bottom, baseline)
            val q = (t - 0.5f) / 0.5f
            // 살짝 지나쳤다 돌아오는 곡선 (2D 와 같은 c1 = 1.9)
            val c1 = 1.9f
            val back = 1f + (c1 + 1f) * (q - 1f) * (q - 1f) * (q - 1f) + c1 * (q - 1f) * (q - 1f)
            val ang = 90f * (1f - back)
            val h = (lowerH * kotlin.math.cos(Math.toRadians(ang.toDouble())).toFloat()).coerceIn(0f, lowerH)
            if (h > 0.5f) {
                canvas.save()
                canvas.clipRect(x0, seam, x1, seam + h)
                canvas.translate(0f, seam)
                canvas.scale(1f, h / lowerH)
                canvas.translate(0f, -seam)
                plate(x0, x1, seam, bottom, r, upper = false)
                clipDigit(new, x0, x1, seam, bottom, baseline)
                canvas.restore()
            }
            val shade = (128f * (ang / 90f)).coerceIn(0f, 128f).toInt()
            if (shade > 0 && h > 0.5f) {
                solid.color = Color.argb(shade, 0, 0, 0)
                canvas.drawRect(x0, seam, x1, seam + h, solid)
            }
        }
    }

    // REPEAT 건반 — 가운데 LED
    private fun drawRepeat(spec: FaceSpec) {
        val pressed = spec.pressed == Target.REPEAT
        val c = REPEAT_LED
        if (pressed) {
            solid.color = Color.argb(89, 0, 0, 0)
            rect.set(c.x - 22f, c.y - 19f, c.x + 22f, c.y + 21f)
            canvas.drawRoundRect(rect, 6f, 6f, solid)
        }
        if (spec.repeatOne) {
            solid.shader = RadialGradient(
                c.x, c.y, 18f,
                intArrayOf(Palette.amber.copy(alpha = 0.6f).toArgb(), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(c.x, c.y, 18f, solid)
            solid.shader = null
        }
        solid.color = 0xFF0A0A0A.toInt()
        canvas.drawRoundRect(RectF(c.x - 7f, c.y - 7f, c.x + 7f, c.y + 7f), 3f, 3f, solid)
        solid.color = if (spec.repeatOne) 0xFFFFAA46.toInt() else 0xFF46281A.toInt()
        canvas.drawRoundRect(RectF(c.x - 5f, c.y - 5f, c.x + 5f, c.y + 5f), 2f, 2f, solid)
        if (spec.repeatOne) {
            solid.color = 0xFFFFE1AA.toInt()
            canvas.drawRoundRect(RectF(c.x - 2.5f, c.y - 3.5f, c.x + 1.5f, c.y - 1f), 1f, 1f, solid)
        }
    }

    // 맨 위 건반 4개 — LED + 글자 (같은 크기·같은 자간, 3번째 칸만 재생 방식)
    private fun drawTopKeys(spec: FaceSpec) {
        val label3 = when (spec.mode) {
            "S" -> "SHUFFLE"
            "O" -> "ONE WAY"
            else -> "REPEAT ALL"
        }
        // 3번째 칸의 기호 — 0 섞기, 1 전체 반복, 2 한 번만 (2D 화면과 같은 그림)
        val icon = when (spec.mode) {
            "S" -> 0
            "O" -> 2
            else -> 1
        }
        val labels = listOf("BACKGROUND", "FULL SCREEN", label3, "PORTRAIT LOCK")
        val lits = listOf(spec.bgPlay, spec.fullScreen, true, spec.portraitLock)
        val pressedAt = when (spec.pressed) {
            Target.TOP_BG -> 0
            Target.TOP_FS -> 1
            Target.TOP_SH -> 2
            Target.TOP_PL -> 3
            else -> -1
        }
        TOP_KEYS.forEachIndexed { i, s ->
            val lit = lits[i]
            val cy = s.y + s.h / 2f
            if (pressedAt == i) {
                solid.color = Color.argb(77, 0, 0, 0)
                rect.set(s.x, s.y, s.x + s.w, s.y + s.h)
                canvas.drawRoundRect(rect, 10f, 10f, solid)
            }
            val ledX = s.x + 22f
            if (lit) {
                solid.shader = RadialGradient(
                    ledX, cy, 20f,
                    intArrayOf(Palette.amber.copy(alpha = 0.55f).toArgb(), Color.TRANSPARENT),
                    null, Shader.TileMode.CLAMP,
                )
                canvas.drawCircle(ledX, cy, 20f, solid)
                solid.shader = null
            }
            solid.color = 0xFF0A0A0A.toInt()
            canvas.drawRoundRect(RectF(ledX - 8f, cy - 8f, ledX + 8f, cy + 8f), 3f, 3f, solid)
            solid.color = if (lit) 0xFFFFAA46.toInt() else 0xFF46281A.toInt()
            canvas.drawRoundRect(RectF(ledX - 6f, cy - 6f, ledX + 6f, cy + 6f), 2f, 2f, solid)
            if (lit) {
                solid.color = 0xFFFFE1AA.toInt()
                canvas.drawRoundRect(RectF(ledX - 3f, cy - 4f, ledX + 2f, cy - 1f), 1f, 1f, solid)
            }
            if (i == 2) {
                drawModeKey(s, cy, label3, icon)
            } else {
                // 글자 — LED 오른쪽 칸(38 ~ 폭-18)의 가운데. 버튼 폭을 넘치면 자간·크기를 줄여
                // `PORTRAIT LOCK` 이 1픽셀도 잘리지 않게 맞춘다
                val label = labels[i]
                keyPaint.color = if (lit) 0xFFE1AA5F.toInt() else 0xFFBEB8AE.toInt()
                val left = s.x + 38f
                val right = s.x + s.w - 18f
                val avail = right - left
                val (size, track) = fitTracked(label, avail, TOP_KEY_TEXT)
                keyPaint.textSize = size
                val widths = FloatArray(label.length) { keyPaint.measureText(label[it].toString()) }
                val total = widths.sum() + track * (label.length - 1)
                val fm = keyPaint.fontMetrics
                val baseline = cy - (fm.ascent + fm.descent) / 2f
                var x = left + (avail - total) / 2f
                label.forEachIndexed { k, ch ->
                    canvas.drawText(ch.toString(), x, baseline, keyPaint)
                    x += widths[k] + track
                }
            }
        }
    }

    /**
     * 재생 방식 건반 — 기호 자리는 고정, 글자는 가장 긴 REPEAT ALL 폭에 맞춰 펼친다.
     * ([PhotoDeck.kt] 의 modeKey 그림을 사진 좌표로 그대로 옮겼다 — 3D 와 2D 가 같은 모양)
     */
    private fun drawModeKey(s: Spot, cy: Float, label: String, kind: Int) {
        val col = 0xFFE1AA5F
        keyPaint.color = col.toInt()
        val iconW = 20f
        val iconGap = 9f
        val a0 = s.x + 38f
        val a1 = s.x + s.w - 18f
        // 가장 긴 `REPEAT ALL` 이 들어가는 폭에 맞춰 글자 크기·자간을 정한다 (버튼 밖으로 나가지 않게)
        val spanAvail = (a1 - a0) - (iconW + iconGap)
        val (size, track0) = fitTracked("REPEAT ALL", spanAvail, TOP_KEY_TEXT)
        keyPaint.textSize = size
        val span = "REPEAT ALL".sumOf { keyPaint.measureText(it.toString()).toDouble() }.toFloat() +
            track0 * ("REPEAT ALL".length - 1)
        val gx = a0 + ((a1 - a0) - (iconW + iconGap + span)) / 2f
        val sw = 2.2f
        fun ln(x1: Float, y1: Float, x2: Float, y2: Float) =
            canvas.drawLine(gx + x1, cy + y1, gx + x2, cy + y2, iconPaint)

        iconPaint.strokeWidth = sw
        iconPaint.color = col.toInt()
        when (kind) {
            0 -> { // ⤨ 섞기
                ln(0f, -6f, 5f, -6f); ln(5f, -6f, 12f, 6f); ln(12f, 6f, 15f, 6f)
                ln(0f, 6f, 5f, 6f); ln(5f, 6f, 12f, -6f); ln(12f, -6f, 15f, -6f)
                for (yy in listOf(-6f, 6f)) {
                    canvas.drawPath(
                        Path().apply {
                            moveTo(gx + 14f, cy + (yy - 4f)); lineTo(gx + 19f, cy + yy); lineTo(gx + 14f, cy + (yy + 4f)); close()
                        },
                        solid.apply { color = col.toInt() },
                    )
                }
            }
            1 -> { // ↻ 전체 반복
                val r = 6.5f
                val c = Offset(gx + 9f, cy)
                canvas.drawArc(
                    RectF(c.x - r, c.y - r, c.x + r, c.y + r), 70f, 270f, false, iconPaint,
                )
                val t = Math.toRadians(340.0)
                val px = c.x + r * kotlin.math.cos(t).toFloat()
                val py = c.y + r * kotlin.math.sin(t).toFloat()
                val tx = -kotlin.math.sin(t).toFloat()
                val ty = kotlin.math.cos(t).toFloat()
                val nx = kotlin.math.cos(t).toFloat()
                val ny = kotlin.math.sin(t).toFloat()
                canvas.drawPath(
                    Path().apply {
                        moveTo(px + tx * 5f, py + ty * 5f)
                        lineTo(px + nx * 4f, py + ny * 4f)
                        lineTo(px - nx * 4f, py - ny * 4f)
                        close()
                    },
                    solid.apply { color = col.toInt() },
                )
            }
            else -> { // →| 한 번만
                ln(0f, 0f, 13f, 0f)
                canvas.drawPath(
                    Path().apply { moveTo(gx + 12f, cy - 5f); lineTo(gx + 18f, cy); lineTo(gx + 12f, cy + 5f); close() },
                    solid.apply { color = col.toInt() },
                )
                ln(19.5f, -6f, 19.5f, 6f)
            }
        }
        val t0 = gx + iconW + iconGap
        val ws = label.map { keyPaint.measureText(it.toString()) }
        val used = ws.sum()
        val g = if (label.length > 1) (span - used) / (label.length - 1) else 0f
        val fm = keyPaint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f
        var x = t0
        label.forEachIndexed { k, ch ->
            canvas.drawText(ch.toString(), x, baseline, keyPaint)
            x += ws[k] + g
        }
    }

    // 재생 건반 5개 — 불빛 그림(lit_*.png)과 누른 그늘
    private fun drawKeys(spec: FaceSpec) {
        for (k in KEY_SPOTS) {
            val on = when (k.id) {
                KeyId.PLAY -> spec.litPlay
                KeyId.PAUSE -> spec.litPause
                else -> false
            }
            val pressed = when (k.id) {
                KeyId.REW -> spec.pressed == Target.PREV
                KeyId.PLAY -> spec.pressed == Target.PLAY
                KeyId.PAUSE -> spec.pressed == Target.PAUSE
                KeyId.STOP -> spec.pressed == Target.STOP
                KeyId.FF -> spec.pressed == Target.NEXT
            }
            if (pressed) {
                solid.color = Color.argb(77, 0, 0, 0)
                rect.set(k.key.x, k.key.y, k.key.x + k.key.w, k.key.y + k.key.h)
                canvas.drawRoundRect(rect, 12f, 12f, solid)
            }
            if (on || pressed) {
                lit[k.id]?.let { drawAt(it, k.lit) }
            }
        }
    }

    /** 카운터 칸만 다시 굽는 범위 — 플립 애니메이션 (사진 바탕부터 그 칸만) */
    private val COUNTER_DIRTY = Rect(340f.toInt(), 1032f.toInt(), 602f.toInt(), 1104f.toInt())

    /**
     * 자간이 있는 라벨을 주어진 폭에 꼭 맞춘다.
     *  · 넘치면 먼저 자간을 줄이고(글자 크기 유지), 그래도 넘치면 글자 크기까지 함께 줄인다
     *  · 글자가 버튼 밖으로 1픽셀도 나가지 않는다 (PORTRAIT LOCK · REPEAT ALL)
     * @return (글자 크기, 자간)
     */
    private fun fitTracked(label: String, avail: Float, size0: Float): Pair<Float, Float> {
        keyPaint.textSize = size0
        val widths = FloatArray(label.length) { keyPaint.measureText(label[it].toString()) }
        return fitLabel(widths, size0, size0 * 0.2f, avail)
    }

    companion object {
        /**
         * 자간이 있는 라벨을 폭에 꼭 맞추는 계산 — 자간을 먼저 줄이고, 그래도 넘치면 글자 크기까지 줄인다.
         * 글자 폭은 크기에 정비례하므로 한 번에 풀 수 있다. (글자가 버튼 밖으로 1픽셀도 나가지 않게)
         * @return (글자 크기, 자간)
         */
        internal fun fitLabel(
            widths: FloatArray, size0: Float, track0: Float, avail: Float,
        ): Pair<Float, Float> {
            val n = widths.size
            if (n <= 1) return size0 to track0
            val sumW = widths.sum()
            val room = avail * 0.995f          // 1픽셀 여유 — 가장자리 안티에일리어싱까지 안쪽으로
            if (sumW + track0 * (n - 1) <= room) return size0 to track0
            val minTrack = size0 * 0.02f
            if (sumW + minTrack * (n - 1) <= room) {
                return size0 to ((room - sumW) / (n - 1)).coerceIn(minTrack, track0)
            }
            val k = room / (sumW + minTrack * (n - 1))
            return size0 * k to minTrack * k
        }
    }

    /** 폭에 맞추기 — 넘치면 글자를 줄여 … 붙인다 (Compose 의 Ellipsis 와 같은 느낌) */
    private fun fit(p: Paint, text: String, maxW: Float): String {
        if (p.measureText(text) <= maxW) return text
        var cut = text.length
        while (cut > 1 && p.measureText(text.substring(0, cut) + "…") > maxW) cut--
        return text.substring(0, cut) + "…"
    }
}
