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
        shuffle = false,
        portraitLock = true,
        tiltOn = true,
        tiltReady = true,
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
                repeatOne = false, portraitLock = false, pressed = Target.MIC, title = "MY TAPE",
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
