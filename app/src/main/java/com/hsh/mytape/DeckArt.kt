package com.hsh.mytape

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/**
 * 카세트 데크 그림 — 사진이 아니라 Canvas 로 그린다 (어떤 화면 크기에서도 또렷하게).
 * 브러시드 메탈 결, 나사, 아크릴 반사, 돌아가는 릴, 기계식 카운터를 여기서 그린다.
 */

/** 검정 브러시드 메탈 바탕 (결이 가로로 흐른다) */
fun Modifier.brushedMetal(): Modifier = drawBehind {
    drawRect(Brush.verticalGradient(listOf(Palette.bgTop, Palette.bgBottom)))
    // 가로 결 — 위에서 아래로 아주 얇은 밝고 어두운 줄
    var seed = 20261210L
    fun rnd(): Float {
        seed = (seed * 6364136223846793005L + 1442695040888963407L)
        return ((seed ushr 33).toFloat() / 2147483648f)   // 0~1 (1 shl 31 은 Int 에서 음수라 쓰지 않는다)
    }
    var y = 0f
    var guard = 0
    while (y < size.height && guard < 6000) {
        guard++
        val h = (0.4f + rnd() * 1.1f) * density
        val light = rnd() > 0.45f
        val a = 0.006f + rnd() * 0.016f
        drawRect(
            if (light) Color.White.copy(alpha = a) else Color.Black.copy(alpha = a * 1.5f),
            topLeft = Offset(0f, y),
            size = Size(size.width, h),
        )
        y += h + rnd() * 3.4f * density
    }
    // 위쪽 은은한 빛과 가장자리 어둡게
    drawRect(
        Brush.radialGradient(
            listOf(Color.White.copy(alpha = 0.055f), Color.Transparent),
            center = Offset(size.width * 0.5f, size.height * 0.05f),
            radius = size.height * 0.75f,
        )
    )
    drawRect(
        Brush.verticalGradient(
            listOf(Color.Black.copy(alpha = 0.35f), Color.Transparent, Color.Black.copy(alpha = 0.45f)),
        )
    )
}

/** 패널 위 나사 머리 */
fun DrawScope.screw(center: Offset, r: Float, turn: Float = 0f) {
    drawCircle(
        Brush.radialGradient(
            listOf(Color(0xFF55595F), Color(0xFF2A2C31), Color(0xFF101113)),
            center = Offset(center.x - r * 0.35f, center.y - r * 0.35f),
            radius = r * 2.1f,
        ),
        radius = r, center = center,
    )
    drawCircle(Color.Black.copy(alpha = 0.55f), radius = r, center = center, style = Stroke(r * 0.18f))
    rotate(turn, center) {
        drawLine(
            Color(0xFF0B0C0D).copy(alpha = 0.9f),
            center - Offset(r * 0.78f, 0f),
            center + Offset(r * 0.78f, 0f),
            strokeWidth = r * 0.3f,
        )
        drawLine(
            Color.White.copy(alpha = 0.18f),
            center - Offset(r * 0.78f, r * 0.16f),
            center + Offset(r * 0.78f, r * 0.16f),
            strokeWidth = r * 0.08f,
        )
    }
}

/** 물리 버튼 키 — 눌리면 아래로 내려앉고 그림자가 줄어든다 */
fun DrawScope.physicalKey(pressed: Boolean, lit: Boolean, icon: KeyIcon, iconTint: Color) {
    val w = size.width
    val h = size.height
    val corner = 5.dp.toPx()
    val sink = if (pressed) 2.dp.toPx() else 0f

    // 바닥 그림자 (키가 떠 있는 느낌)
    if (!pressed) {
        drawRoundRect(
            Color.Black.copy(alpha = 0.55f),
            topLeft = Offset(0f, 3.dp.toPx()),
            size = Size(w, h - 3.dp.toPx()),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner),
        )
    }
    val bodyTop = if (pressed) Palette.keyPressedTop else Palette.keyTop
    val bodyBottom = if (pressed) Palette.keyPressedBottom else Palette.keyBottom
    val top = sink
    drawRoundRect(
        Brush.verticalGradient(listOf(bodyTop, bodyBottom)),
        topLeft = Offset(0f, top),
        size = Size(w, h - sink - 1.dp.toPx()),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner),
    )
    // 모서리
    drawRoundRect(
        Palette.keyEdge.copy(alpha = if (pressed) 0.55f else 0.9f),
        topLeft = Offset(0f, top),
        size = Size(w, h - sink - 1.dp.toPx()),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner),
        style = Stroke(1.dp.toPx()),
    )
    // 윗면 하이라이트
    drawRoundRect(
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent)),
        topLeft = Offset(1.dp.toPx(), top + 1.dp.toPx()),
        size = Size(w - 2.dp.toPx(), (h - sink) * 0.42f),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner),
    )
    if (!pressed) {
        drawLine(
            Color.Black.copy(alpha = 0.45f),
            Offset(1.dp.toPx(), top + (h - sink) * 0.62f),
            Offset(w - 1.dp.toPx(), top + (h - sink) * 0.62f),
            strokeWidth = 1.dp.toPx(),
        )
    }
    drawKeyIcon(icon, iconTint, Offset(w / 2f, top + (h - sink) / 2f), minOf(w, h) * 0.26f)
    if (lit) {
        drawRect(
            Brush.verticalGradient(listOf(Palette.amber.copy(alpha = 0.0f), Palette.amber.copy(alpha = 0.75f), Palette.amber.copy(alpha = 0.0f))),
            topLeft = Offset(w * 0.28f, top + 1.dp.toPx()),
            size = Size(w * 0.44f, 2.5.dp.toPx()),
        )
    }
}

enum class KeyIcon { REW, PLAY, PAUSE, STOP, FF }

fun DrawScope.drawKeyIcon(icon: KeyIcon, tint: Color, c: Offset, s: Float) {
    when (icon) {
        KeyIcon.REW, KeyIcon.FF -> {
            val dir = if (icon == KeyIcon.REW) -1f else 1f
            for (k in 0..1) {
                val dx = (-0.55f + k * 0.62f) * s * dir
                val p = Path().apply {
                    moveTo(c.x + dx, c.y - 0.62f * s)
                    lineTo(c.x + dx + 0.55f * s * dir, c.y)
                    lineTo(c.x + dx, c.y + 0.62f * s)
                    close()
                }
                drawPath(p, tint)
            }
        }
        KeyIcon.PLAY -> {
            val p = Path().apply {
                moveTo(c.x - 0.46f * s, c.y - 0.66f * s)
                lineTo(c.x + 0.62f * s, c.y)
                lineTo(c.x - 0.46f * s, c.y + 0.66f * s)
                close()
            }
            drawPath(p, tint)
        }
        KeyIcon.PAUSE -> {
            drawRect(tint, Offset(c.x - 0.42f * s, c.y - 0.62f * s), Size(0.28f * s, 1.24f * s))
            drawRect(tint, Offset(c.x + 0.14f * s, c.y - 0.62f * s), Size(0.28f * s, 1.24f * s))
        }
        KeyIcon.STOP -> {
            drawRect(tint, Offset(c.x - 0.48f * s, c.y - 0.48f * s), Size(0.96f * s, 0.96f * s))
        }
    }
}

/** 카세트 한 장 (라벨·릴·테이프 감김). progress 0~1, angle 은 릴 회전(라디안) */
fun DrawScope.drawCassette(
    title: String,
    progress: Float,
    angle: Float,
    handPaint: Paint,
    printPaint: Paint,
    codePaint: Paint,
    side: String = "A",
    code: String = "MT-90",
) {
    val w = size.width
    val h = size.height
    val corner = androidx.compose.ui.geometry.CornerRadius(w * 0.03f, w * 0.03f)

    // 껍데기 (연기색 플라스틱)
    drawRoundRect(
        Brush.verticalGradient(listOf(Color(0xFF3F372E), Color(0xFF221D18), Color(0xFF2E271C))),
        cornerRadius = corner,
    )
    drawRoundRect(
        Color(0xFF9A845F).copy(alpha = 0.5f),
        cornerRadius = corner,
        style = Stroke(1.dp.toPx()),
    )
    drawRoundRect(
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.12f), Color.Transparent)),
        topLeft = Offset(1.dp.toPx(), 1.dp.toPx()),
        size = Size(w - 2.dp.toPx(), h * 0.12f),
        cornerRadius = corner,
    )

    // 라벨 (크림색 종이)
    val lx = w * 0.048f
    val ly = h * 0.05f
    val lw = w * 0.904f
    val lh = h * 0.745f
    drawRoundRect(
        Brush.verticalGradient(listOf(Palette.labelCream, Palette.labelCreamDark)),
        topLeft = Offset(lx, ly),
        size = Size(lw, lh),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.012f, w * 0.012f),
    )
    // 종이 결
    var s2 = 77L
    fun r2(): Float {
        s2 = (s2 * 6364136223846793005L + 1442695040888963407L)
        return ((s2 ushr 33).toFloat() / 2147483648f)
    }
    for (i in 0 until 22) {
        val yy = ly + r2() * lh
        drawLine(
            Color(0xFF7A6A4C).copy(alpha = 0.04f + r2() * 0.04f),
            Offset(lx, yy), Offset(lx + lw, yy), strokeWidth = 0.6.dp.toPx(),
        )
    }

    val cx = w / 2f
    val rule = Color(0xFF6B5B41).copy(alpha = 0.5f)

    // 제목 (손글씨)
    handPaint.textSize = h * 0.155f
    handPaint.color = Palette.ink.toArgb()
    val shown = fitText(handPaint, title, lw * 0.80f)
    drawContext.canvas.nativeCanvas.drawText(shown, cx, ly + lh * 0.205f, handPaint)

    drawLine(rule, Offset(lx + lw * 0.08f, ly + lh * 0.275f), Offset(lx + lw * 0.92f, ly + lh * 0.275f), 0.9.dp.toPx())
    printPaint.textSize = h * 0.066f
    printPaint.color = Palette.inkSoft.toArgb()
    drawContext.canvas.nativeCanvas.drawText("A / SIDE", cx, ly + lh * 0.370f, printPaint)
    drawLine(rule, Offset(lx + lw * 0.08f, ly + lh * 0.425f), Offset(lx + lw * 0.92f, ly + lh * 0.425f), 0.9.dp.toPx())

    // 릴 두 개 — 테이프는 흰 스풀 바깥에 감긴다
    val reelY = ly + lh * 0.625f
    val leftCx = w * 0.315f
    val rightCx = w * 0.685f
    val spoolR = w * 0.052f
    val radii = Tapes.spoolRadii(progress, w * 0.070f, w * 0.112f)

    // 두 릴 사이의 테이프가 지나가는 창 (실제 카세트의 그 구멍)
    drawRoundRect(
        Color(0xFF17110B).copy(alpha = 0.75f),
        topLeft = Offset(leftCx + radii.first * 0.55f, reelY - h * 0.045f),
        size = Size((rightCx - radii.second * 0.55f) - (leftCx + radii.first * 0.55f), h * 0.09f),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(h * 0.02f, h * 0.02f),
    )
    drawReel(leftCx, reelY, radii.first, spoolR, angle)
    drawReel(rightCx, reelY, radii.second, spoolR, angle * 1.13f + 0.4f)
    // 두 릴을 잇는 테이프
    drawRect(
        Brush.verticalGradient(listOf(Color(0xFF4A3421), Color(0xFF241809), Color(0xFF3E2C1B))),
        topLeft = Offset(leftCx + radii.first * 0.6f, reelY - h * 0.011f),
        size = Size((rightCx - radii.second * 0.6f) - (leftCx + radii.first * 0.6f), h * 0.022f),
    )

    // 아래 작은 인쇄
    printPaint.textSize = h * 0.040f
    printPaint.color = Palette.inkSoft.toArgb()
    printPaint.textAlign = Paint.Align.LEFT
    drawContext.canvas.nativeCanvas.drawText("TYPE I (NORMAL) POSITION", lx + lw * 0.035f, ly + lh * 0.885f, printPaint)
    drawContext.canvas.nativeCanvas.drawText("NORMAL BIAS 120µs EQ", lx + lw * 0.035f, ly + lh * 0.965f, printPaint)
    printPaint.textAlign = Paint.Align.CENTER

    codePaint.textSize = h * 0.105f
    codePaint.color = Palette.ink.toArgb()
    drawContext.canvas.nativeCanvas.drawText(code, lx + lw * 0.885f, ly + lh * 0.955f, codePaint)

    // A 면 표시
    val badgeW = lw * 0.072f
    val badgeH = lh * 0.145f
    drawRect(
        Color(0xFF2E2820).copy(alpha = 0.92f),
        topLeft = Offset(lx + lw * 0.03f, ly + lh * 0.03f),
        size = Size(badgeW, badgeH),
    )
    printPaint.textSize = badgeH * 0.8f
    printPaint.color = Palette.labelCream.toArgb()
    drawContext.canvas.nativeCanvas.drawText(
        side, lx + lw * 0.03f + badgeW / 2f, ly + lh * 0.03f + badgeH * 0.82f, printPaint,
    )

    // 껍데기 아래쪽 — 안내 롤러·나사·구멍
    val bottomTop = h * 0.805f
    clipRect(0f, bottomTop, w, h) {
        drawRect(
            Brush.verticalGradient(listOf(Color(0xFF322C23), Color(0xFF14110C))),
            topLeft = Offset(0f, bottomTop), size = Size(w, h - bottomTop),
        )
        drawLine(Color.White.copy(alpha = 0.08f), Offset(0f, bottomTop), Offset(w, bottomTop), 1.dp.toPx())
        for (i in 0 until 2) {
            val rx = if (i == 0) w * 0.20f else w * 0.80f
            drawCircle(Color(0xFF12100B), radius = w * 0.034f, center = Offset(rx, h * 0.885f))
            drawCircle(Color(0xFF5A4F3D).copy(alpha = 0.75f), radius = w * 0.034f, center = Offset(rx, h * 0.885f), style = Stroke(1.dp.toPx()))
            drawCircle(Color(0xFF0C0A07), radius = w * 0.013f, center = Offset(rx, h * 0.885f))
        }
        screw(Offset(w * 0.5f, h * 0.875f), w * 0.014f)
        for (i in 0..4) {
            val gx = w * (0.33f + i * 0.085f)
            drawRect(Color(0xFF0A0806).copy(alpha = 0.85f), Offset(gx, h * 0.935f), Size(w * 0.032f, h * 0.045f))
        }
    }
}

private fun DrawScope.drawReel(cx: Float, cy: Float, tapeR: Float, spoolR: Float, angle: Float) {
    val c = Offset(cx, cy)
    // 감긴 테이프 (스풀 바깥 고리)
    drawCircle(
        Brush.radialGradient(
            listOf(Color(0xFF6B4C2E), Color(0xFF3A2716), Color(0xFF1B1109)),
            center = Offset(cx - tapeR * 0.3f, cy - tapeR * 0.3f),
            radius = tapeR * 1.6f,
        ),
        radius = tapeR, center = c,
    )
    // 테이프 층 결
    for (k in 1..4) {
        val rr = spoolR + (tapeR - spoolR) * (k / 5f)
        drawCircle(Color(0xFF7A5836).copy(alpha = 0.12f), radius = rr, center = c, style = Stroke(0.7.dp.toPx()))
    }
    drawCircle(Color.Black.copy(alpha = 0.4f), radius = tapeR, center = c, style = Stroke(0.9.dp.toPx()))

    // 흰 스풀
    drawCircle(
        Brush.radialGradient(
            listOf(Color(0xFFF6EFDD), Color(0xFFD6CAAE)),
            center = Offset(cx - spoolR * 0.35f, cy - spoolR * 0.35f), radius = spoolR * 1.8f,
        ),
        radius = spoolR, center = c,
    )
    // 돌아가는 이 (스풀에 뚫린 6개의 구멍)
    rotate(Math.toDegrees(angle.toDouble()).toFloat(), c) {
        for (i in 0 until 6) {
            val a = (Math.PI * 2.0 * i / 6).toFloat()
            val r0 = spoolR * 0.30f
            val r1 = spoolR * 0.82f
            val half = (Math.PI / 6 * 0.34f).toFloat()
            val p = Path().apply {
                moveTo(cx + cos(a - half) * r0, cy + sin(a - half) * r0)
                lineTo(cx + cos(a - half * 0.7f) * r1, cy + sin(a - half * 0.7f) * r1)
                lineTo(cx + cos(a + half * 0.7f) * r1, cy + sin(a + half * 0.7f) * r1)
                lineTo(cx + cos(a + half) * r0, cy + sin(a + half) * r0)
                close()
            }
            drawPath(p, Color(0xFF241D14))
        }
    }
    // 가운데 구멍 + 축
    drawCircle(
        Brush.radialGradient(listOf(Color(0xFF3A3024), Color(0xFF0D0A07)), center = c, radius = spoolR * 0.34f),
        radius = spoolR * 0.26f, center = c,
    )
    drawCircle(Color(0xFFEDE4CE).copy(alpha = 0.75f), radius = spoolR * 0.10f, center = Offset(cx - spoolR * 0.05f, cy - spoolR * 0.05f))
}

/** 라벨 폭에 맞게 줄인다 (넘치면 말줄임) */
fun fitText(paint: Paint, text: String, maxWidth: Float): String {
    if (paint.measureText(text) <= maxWidth) return text
    var s = text
    while (s.length > 1 && paint.measureText("$s…") > maxWidth) s = s.substring(0, s.length - 1)
    return "$s…"
}

/** 기본 인쇄용 Paint */
fun printPaint(): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
    textAlign = Paint.Align.CENTER
    isSubpixelText = true
}

fun codePaint(): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    typeface = Typeface.create("sans-serif", Typeface.BOLD)
    textAlign = Paint.Align.CENTER
    isSubpixelText = true
}
