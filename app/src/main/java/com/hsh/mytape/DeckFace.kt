package com.hsh.mytape

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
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
 * 그리는 것: 곡 제목(손글씨) · 검색 글자·커서 · 카운터 숫자판 · 위 건반 4개(PORTRAIT LOCK 포함) ·
 *   재생 건반 5개(눌림·주황 불빛) · REPEAT 불 · B면 배지 · 카운터 불 · 마이크 불 · 3D 배지.
 *
 * 매 프레임 그리지 않는다 — 이 상태(FaceSpec)가 바뀔 때만 한 장을 다시 굽고 GL 텍스처로 올린다.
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
    val shuffle: Boolean,
    val portraitLock: Boolean,
    val tiltOn: Boolean,
    val tiltReady: Boolean,
    /** 검색창 커서가 지금 보이는 순간인지 (깜박임) */
    val cursor: Boolean,
    /** 지금 손가락이 닿아 있는 자리 */
    val pressed: Target? = null,
    /** PLAY·PAUSE 불빛 (2D 화면과 같은 규칙) */
    val litPlay: Boolean = false,
    val litPause: Boolean = false,
)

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
    private val imgPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val rect = RectF()
    private val bounds = Rect()

    private var last: FaceSpec? = null

    /** 바뀐 것이 없으면 그리지 않고 false */
    fun draw(spec: FaceSpec): Boolean {
        if (spec == last) return false
        last = spec
        synchronized(lock) { paint(spec) }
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
        drawCounter(spec.counter)
        drawRepeat(spec)
        drawTopKeys(spec)
        drawKeys(spec)
        drawBadge(spec)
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
    private fun drawCounter(text: String) {
        val top = COUNTER_TOP
        val bottom = COUNTER_BOTTOM
        val seam = top + (bottom - top) * FLIP_SEAM
        digitPaint.textSize = bottom - top
        digitPaint.getTextBounds("0", 0, 1, bounds)
        val baseline = seam + bounds.height() / 2f
        COUNTER_CELLS.forEachIndexed { i, (x0, x1) ->
            val w = x1 - x0
            val r = w * 0.06f
            // 위쪽 판
            solid.shader = LinearGradient(
                x0, top, x0, seam,
                intArrayOf(0xFF242423.toInt(), 0xFF1C1C1B.toInt()),
                null, Shader.TileMode.CLAMP,
            )
            rect.set(x0, top, x1, seam)
            canvas.drawRoundRect(rect, r, r, solid)
            // 아래쪽 판
            solid.shader = LinearGradient(
                x0, seam, x0, bottom,
                intArrayOf(0xFF161615.toInt(), 0xFF1B1B1A.toInt()),
                null, Shader.TileMode.CLAMP,
            )
            rect.set(x0, seam, x1, bottom)
            canvas.drawRoundRect(rect, r, r, solid)
            solid.shader = null
            // 숫자 — 반쪽씩 잘라 그린다 (판 색이 위아래 다르므로)
            val ch = text.getOrNull(i)?.toString() ?: "0"
            canvas.save()
            canvas.clipRect(x0, top, x1, seam)
            canvas.drawText(ch, (x0 + x1) / 2f, baseline, digitPaint)
            canvas.restore()
            canvas.save()
            canvas.clipRect(x0, seam, x1, bottom)
            canvas.drawText(ch, (x0 + x1) / 2f, baseline, digitPaint)
            canvas.restore()
        }
        // 이음매
        solid.color = Color.argb(191, 0, 0, 0)
        canvas.drawRect(COUNTER_CELLS.first().first, seam - 0.8f, COUNTER_CELLS.last().second, seam + 0.8f, solid)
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

    // 맨 위 건반 4개 — LED + 글자 (1.9.2 의 같은 크기·같은 자간 그대로)
    private fun drawTopKeys(spec: FaceSpec) {
        val labels = listOf("BACKGROUND", "FULL SCREEN", "SHUFFLE", "PORTRAIT LOCK")
        val lits = listOf(spec.bgPlay, spec.fullScreen, spec.shuffle, spec.portraitLock)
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
            // 글자 — LED 오른쪽 칸(38 ~ 폭-18)의 가운데, 같은 자간
            val label = labels[i]
            keyPaint.textSize = TOP_KEY_TEXT
            keyPaint.color = if (lit) 0xFFE1AA5F.toInt() else 0xFFBEB8AE.toInt()
            val track = TOP_KEY_TEXT * 0.2f
            val widths = FloatArray(label.length) { keyPaint.measureText(label[it].toString()) }
            val total = widths.sum() + track * (label.length - 1)
            val left = s.x + 38f
            val right = s.x + s.w - 18f
            val fm = keyPaint.fontMetrics
            val baseline = cy - (fm.ascent + fm.descent) / 2f
            var x = left + ((right - left) - total) / 2f
            label.forEachIndexed { k, ch ->
                canvas.drawText(ch.toString(), x, baseline, keyPaint)
                x += widths[k] + track
            }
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

    // 3D 배지 — 한 번 누르면 지금 자세가 0°, 길게 누르면 3D 켜기/끄기
    private fun drawBadge(spec: FaceSpec) {
        val s = TILT_BADGE
        val pressed = spec.pressed == Target.BADGE
        solid.color = if (pressed) Color.argb(160, 0, 0, 0) else Color.argb(115, 0, 0, 0)
        rect.set(s.x, s.y, s.x + s.w, s.y + s.h)
        canvas.drawRoundRect(rect, 18f, 18f, solid)
        stroke.color = if (spec.tiltOn) Palette.amber.copy(alpha = 0.8f).toArgb() else 0xFF6E6A63.toInt()
        stroke.strokeWidth = 2.4f
        canvas.drawRoundRect(rect, 18f, 18f, stroke)

        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
            textSize = 40f
            color = if (spec.tiltOn) Palette.amber.toArgb() else 0xFF9C968C.toInt()
        }
        val cx = s.x + s.w / 2f - (if (spec.tiltOn && spec.tiltReady) 12f else 0f)
        val cy = s.y + s.h / 2f
        val fm = p.fontMetrics
        canvas.drawText("3D", cx, cy - (fm.ascent + fm.descent) / 2f, p)
        if (spec.tiltOn && spec.tiltReady) {
            solid.color = Palette.amberHot.toArgb()
            canvas.drawCircle(s.x + s.w / 2f + 38f, cy, 5.5f, solid)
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
