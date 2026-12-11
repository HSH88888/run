package com.hsh.mytape

import android.graphics.Bitmap
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * 3D 앞면 텍스처(사진 + 글자 + 버튼)를 **진짜 안드로이드 Canvas** 로 구워 사진으로 남긴다.
 * 눈으로 확인하는 용도이자, "상태가 바뀔 때만 다시 굽는다"를 확인하는 시험.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeckFaceTest {

    private fun spec(): FaceSpec = FaceSpec(
        title = "Midnight Drive",
        counter = "0084",
        query = "",
        playing = true,
        searching = false,
        listening = false,
        sideB = false,
        remain = false,
        repeatOne = true,
        bgPlay = true,
        fullScreen = false,
        mode = "A",
        portraitLock = true,
        cursor = false,
        pressed = Target.PLAY,
        litPlay = true,
        litPause = false,
    )

    private fun outDir(): File {
        val d = File(System.getProperty("mytape.out") ?: "build/face")
        d.mkdirs()
        return d
    }

    @Test
    fun bakesOneSheet() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val face = DeckFace(ctx)
        assertTrue(face.draw(spec()))
        // 같은 상태면 다시 굽지 않는다 (매 프레임 비트맵을 그리지 않는다는 약속)
        assertFalse(face.draw(spec()))

        val dir = outDir()
        FileOutputStream(File(dir, "face-playing.png")).use { fos ->
            face.bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }

        // 글자가 실제로 구워졌는지 — 제목 자리 픽셀이 사진과 달라야 한다
        val bmp = face.bitmap
        var changed = 0
        for (y in TITLE.y.toInt() until (TITLE.y + TITLE.h).toInt()) {
            for (x in TITLE.x.toInt() until (TITLE.x + TITLE.w).toInt()) {
                val c = bmp.getPixel(x, y)
                if (android.graphics.Color.red(c) < 120 && android.graphics.Color.green(c) < 120) changed++
            }
        }
        assertTrue("제목 글자가 구워져야 한다 ($changed)", changed > 500)
    }

    /** 플립 시계 중간 프레임 — 01:39 에서 01:40 으로 반쯤 넘어가는 모습을 구워 남긴다 */
    @Test
    fun bakesMidFlipCounter() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val face = DeckFace(ctx)
        assertTrue(face.draw(spec().copy(counter = "0139", flipPrev = "0139", flipT = 1f)))
        // GL 스레드가 한 장을 다 올린 뒤라고 치고 (그래야 다음 프레임이 부분 갱신이 된다)
        face.dirty.clear()
        val dir = outDir()
        FileOutputStream(File(dir, "face-flip-0.png")).use { fos ->
            face.bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        // 숫자가 0→1 로 바뀌는 순간, 진행도 0.35 (위 판이 반쯤 접힘)
        assertTrue(face.draw(spec().copy(counter = "0140", flipPrev = "0139", flipT = 0.35f)))
        FileOutputStream(File(dir, "face-flip.png")).use { fos ->
            face.bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        // 0.72 (아래 판이 내려와 붙는 중)
        assertTrue(face.draw(spec().copy(counter = "0140", flipPrev = "0139", flipT = 0.72f)))
        FileOutputStream(File(dir, "face-flip-2.png")).use { fos ->
            face.bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        // 마지막 칸(분)만 바뀌었으니 그 칸만 다시 구워야 한다 — 부분 갱신 범위가 카운터 칸 안인지
        assertTrue(face.dirty.pending)
        assertTrue("부분 갱신: ${face.dirty.full} ${face.dirty.rect}", !face.dirty.full)
        val r = face.dirty.rect
        assertTrue("카운터 칸만: $r", r.left >= 330 && r.right <= 612 && r.top >= 1020 && r.bottom <= 1112)
    }

    /**
     * 위 건반 글자가 버튼 폭 안에 100% 들어간다 — `PORTRAIT LOCK` 의 K 가 잘리지 않는다.
     * (예전에는 고정 크기·고정 자간으로 그려 버튼 오른쪽 밖으로 나갔다)
     */
    @Test
    fun topKeyLabelsFitInsideTheirButton() {
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.NORMAL)
        }
        val avail = KEY_PL.w - 38f - 18f          // LED 오른쪽 ~ 버튼 오른쪽 여백
        for (label in listOf("PORTRAIT LOCK", "BACKGROUND", "FULL SCREEN", "REPEAT ALL")) {
            paint.textSize = TOP_KEY_TEXT
            val widths = FloatArray(label.length) { paint.measureText(label[it].toString()) }
            val (size, track) = DeckFace.fitLabel(widths, TOP_KEY_TEXT, TOP_KEY_TEXT * 0.2f, avail)
            paint.textSize = size
            val ws = FloatArray(label.length) { paint.measureText(label[it].toString()) }
            val total = ws.sum() + track * (label.length - 1)
            assertTrue("$label 폭 $total > $avail", total <= avail * 0.995f + 0.01f)
        }
    }

    @Test
    fun bakesOtherStates() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val face = DeckFace(ctx)
        val dir = outDir()
        val states = listOf(
            "face-search" to spec().copy(
                query = "아이유 좋은날", cursor = true, playing = false, litPlay = false,
                sideB = true, title = "좋은 날 (IU)", counter = "0312",
            ),
            "face-listening" to spec().copy(
                listening = true, searching = true, query = "", playing = false, litPlay = false,
                repeatOne = false, portraitLock = false, pressed = Target.MIC, title = "MY TAPE", mode = "S",
            ),
        )
        for ((name, s) in states) {
            assertTrue(face.draw(s))
            FileOutputStream(File(dir, "$name.png")).use { fos ->
                face.bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
        }
    }
}
