package com.hsh.mytape

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 3D 데크의 카메라·터치 정렬 시험.
 *
 * 이 시험의 핵심은 **GL 이 그리는 행렬과 터치 역투영이 같은 행렬**이라는 것,
 * 그리고 데크를 ±11° 기울여도 버튼·검색창이 화면에서 옮겨 간 자리를 그대로 눌러도
 * 같은 자리로 되돌아온다는 것이다 (글자·버튼이 본체와 한 덩어리로 돌기 때문에).
 */
class DeckCamTest {

    private val w = 941f
    private val h = 1672f

    /** 0° 에서는 사진이 화면을 ZOOM 배로 채운다 — 글자와 본체가 1픽셀도 어긋나지 않는 기준 */
    @Test
    fun frontAtZeroFillsView() {
        val pts = listOf(
            0f to 0f, w to 0f, 0f to h, w to h,
            w / 2f to h / 2f,
            TITLE.x to TITLE.y, KEY_PL.x to KEY_PL.y,
        )
        for ((px, py) in pts) {
            val s = DeckCam.project(px, py, 0f, 0f, w, h)
            // 가운데를 기준으로 ZOOM 만큼 커진다 (기울여도 바깥에 빈 틈이 안 생기게)
            val ex = (px - w / 2f) * DeckCam.ZOOM + w / 2f
            val ey = (py - h / 2f) * DeckCam.ZOOM + h / 2f
            assertEquals("x of $px,$py", ex, s[0], 0.01f)
            assertEquals("y of $px,$py", ey, s[1], 0.01f)
        }
    }

    /** 기울인 화면의 점을 사진 좌표로 되돌리면 원래 자리 (투영↔역투영 왕복) */
    @Test
    fun roundTripAtEveryTilt() {
        val spots = listOf(TITLE, SEARCH_TEXT, MIC, REPEAT_BTN, KEY_BG, KEY_PL, COUNTER_WINDOW, MADE_IN)
        val centers = spots.map { it.x + it.w / 2f to it.y + it.h / 2f } +
            KEY_SPOTS.map { it.key.x + it.key.w / 2f to it.key.y + it.key.h / 2f } +
            listOf(0f to 0f, w to 0f, 0f to h, w to h)
        for (pitch in floatArrayOf(-1f, -0.5f, 0f, 0.5f, 1f)) {
            for (roll in floatArrayOf(-1f, -0.5f, 0f, 0.5f, 1f)) {
                for ((px, py) in centers) {
                    val s = DeckCam.project(px, py, pitch, roll, w, h)
                    val back = DeckCam.unproject(s[0], s[1], pitch, roll, w, h)
                    assertTrue("$px,$py @ $pitch/$roll", back != null)
                    assertEquals(px, back!![0], 1.0f)
                    assertEquals(py, back[1], 1.0f)
                }
            }
        }
    }

    /** GL 이 실제로 쓰는 세 행렬(proj·view·model)로 계산한 화면 좌표 = project() */
    @Test
    fun glMatricesMatchProjection() {
        val proj = DeckCam.proj(w / h)
        val view = DeckCam.view()
        for (pitch in floatArrayOf(-1f, -0.4f, 0f, 0.4f, 1f)) {
            for (roll in floatArrayOf(-1f, 0f, 1f)) {
                val model = DeckCam.model(pitch, roll)
                for ((px, py) in listOf(0f to 0f, w to 0f, w / 2f to h / 2f, TITLE.x to TITLE.y, w to h)) {
                    val x = px - w / 2f
                    val y = h / 2f - py
                    val mv = mul(model, floatArrayOf(x, y, 0f, 1f))
                    val vv = mul(view, mv)
                    val cv = mul(proj, vv)
                    val sx = (cv[0] / cv[3] * 0.5f + 0.5f) * w
                    val sy = (0.5f - cv[1] / cv[3] * 0.5f) * h
                    val p = DeckCam.project(px, py, pitch, roll, w, h)
                    assertEquals("sx $pitch/$roll $px,$py", p[0], sx, 0.05f)
                    assertEquals("sy $pitch/$roll $px,$py", p[1], sy, 0.05f)
                }
            }
        }
    }

    /** 기울인 데크에서도 손가락이 간 자리 = 그 버튼 */
    @Test
    fun buttonsStayHittableWhileTilted() {
        val cases = listOf(
            Target.PLAY to KEY_SPOTS[1].key,
            Target.NEXT to KEY_SPOTS[4].key,
            Target.SEARCH to SEARCH_TEXT,
            Target.MIC to MIC,
            Target.REPEAT to REPEAT_BTN,
            Target.TOP_PL to KEY_PL,
            Target.LOG to MADE_IN,
            Target.COUNTER to COUNTER_WINDOW,
        )
        for (pitch in floatArrayOf(-1f, -0.6f, 0f, 0.6f, 1f)) {
            for (roll in floatArrayOf(-1f, 0f, 1f)) {
                for ((want, spot) in cases) {
                    val cx = spot.x + spot.w / 2f
                    val cy = spot.y + spot.h / 2f
                    val s = DeckCam.project(cx, cy, pitch, roll, w, h)
                    val back = DeckCam.unproject(s[0], s[1], pitch, roll, w, h)!!
                    val got = targetAt(back[0], back[1], queryNonEmpty = true)
                    assertEquals("$want @ $pitch/$roll", want, got)
                }
            }
        }
    }

    /** 위로 들면(pitch +) 데크 윗변이 뒤로 간다 — 옆면 두께가 보이는 방향 */
    @Test
    fun pitchTiltsTopAway() {
        // 화면 위쪽 끝 가운데 점: 기울면 원근 때문에 화면 가운데 쪽으로 조금 내려온다
        val top = DeckCam.project(w / 2f, 0f, 0.5f, 0f, w, h)
        val top0 = DeckCam.project(w / 2f, 0f, 0f, 0f, w, h)
        assertTrue("위로 들면 윗변이 안쪽으로", top[1] > top0[1])
        // 아래 끝은 반대로 조금 내려간다 (멀어지며 원근 수축)
        val bot = DeckCam.project(w / 2f, h, 0.5f, 0f, w, h)
        val bot0 = DeckCam.project(w / 2f, h, 0f, 0f, w, h)
        assertTrue("아래 끝은 화면 밖으로 더", bot[1] > bot0[1])
    }

    private fun mul(m: FloatArray, v: FloatArray): FloatArray {
        val out = FloatArray(4)
        for (r in 0 until 4) {
            out[r] = m[r] * v[0] + m[4 + r] * v[1] + m[8 + r] * v[2] + m[12 + r] * v[3]
        }
        return out
    }
}
