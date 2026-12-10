package com.hsh.mytape

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * 폴드8 화면 크기에서 앱 화면을 실제로 그려 사진으로 남긴다 (Robolectric 가상 폰의 Skia 렌더러).
 *  · 접은 화면 : 411dp × 915dp  (xxhdpi → 1233 × 2745 px)
 *  · 펼친 화면 : 700dp × 777dp  (xxhdpi → 2100 × 2331 px)
 *
 * Compose 시험 규칙을 쓰지 않고 화면을 직접 만들어 그린다 — 규칙의 '한가할 때까지 기다리기'가
 * 그림 그리기와 얽히면 끝나지 않기 때문.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PreviewTest {

    private val rack = listOf(
        Tape("dQw4w9WgXcQ", "Midnight Drive", "City Pop", 228),
        Tape("jfKfPfyJRdk", "lofi hip hop radio", "Lofi Girl", 3600),
        Tape("5qap5aO4i9A", "새벽 감성 플레이리스트", "새벽방", 2400),
        Tape("36YnV9STBqc", "The Greatest Hits", "Retro", 210, side = "B"),
        Tape("kJQP7kiw5Fk", "Acoustic Covers", "Cover Club", 195, side = "B"),
        Tape("9bZkp7q19f0", "Road Trip Mix", "Drive", 260, side = "C"),
        Tape("OPf0YbXqDm0", "Love Songs", "Oldies", 230),
        Tape("3JZ_D3ELwOQ", "90s Alternative", "Grunge", 245),
        Tape("fJ9rUzIMcZQ", "Saturday Night", "Disco", 220),
    )

    private fun statePlaying(results: List<Tape> = emptyList()) = UiState(
        tape = rack[1],
        playing = true,
        loading = false,
        positionMs = 84_000,
        shownMs = 84_000,
        durationMs = 228_000,
        results = results,
        rack = rack,
    )

    private fun render(state: UiState, query: String, path: String) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val composeView = ComposeView(activity)
        activity.setContentView(composeView)
        composeView.setContent {
            MyTapeTheme { MyTapeScreen(state, TapeActions(), query, live = false) }
        }

        // Compose 가 화면을 다 그릴 때까지 (Robolectric 메인 루프를 여러 번 돌린다)
        val dm = activity.resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        for (i in 0 until 6) {
            shadowOf(Looper.getMainLooper()).idle()
            composeView.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
            )
            composeView.layout(0, 0, w, h)
        }

        composeView.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        composeView.draw(canvas)
        shadowOf(Looper.getMainLooper()).idle()

        val out = File(path)
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        controller.pause().stop().destroy()
        println("SHOT=" + path + " SIZE=" + w + "x" + h + " BYTES=" + out.length())
    }

    // 사진은 MYTAPE_PREVIEW_DIR(없으면 /workspace/downloads)에 남는다 — 자동 빌드가 Releases 에 붙인다
    private val dir = System.getenv("MYTAPE_PREVIEW_DIR") ?: "/workspace/downloads"

    @Test
    fun coverScreen() {
        render(statePlaying(), "", "$dir/mytape-cover-preview.png")
    }

    @Test
    fun coverSideB() {
        // B면, 30분쯤 감긴 상태 — 양쪽 테이프 두께가 같아야 한다
        render(statePlaying().copy(sideB = true, tapeMs = 30L * 60_000), "", "$dir/mytape-cover-sideb-preview.png")
    }

    @Test
    fun coverRackOpen() {
        render(statePlaying(listOf(rack[0], Tape("newTapeId01", "새로 찾은 곡 (별 안 누름)", "x", 200))).copy(listOpen = true, tab = "B"), "lofi", "$dir/mytape-cover-rack-preview.png")
    }

    @Test
    @Config(qualifiers = "w750dp-h832dp-xxhdpi")
    fun unfoldedPortrait() {
        render(statePlaying(), "", "$dir/mytape-unfolded-portrait-preview.png")
    }

    @Test
    @Config(qualifiers = "w832dp-h750dp-xxhdpi")
    fun unfoldedLandscape() {
        render(statePlaying(rack.take(3)), "", "$dir/mytape-unfolded-landscape-preview.png")
    }
}
