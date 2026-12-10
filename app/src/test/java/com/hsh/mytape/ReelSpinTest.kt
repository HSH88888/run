package com.hsh.mytape

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 릴 회전 방향 시험 — 3D(GL) 릴이 2D 화면과 **같은 방향**으로 도는지.
 *
 * GL 셰이더는 텍스처를 `uv' = R(rot)·(uv-0.5)+0.5` 로 샘플링한다.
 * 샘플 좌표를 +rot 돌리면 그림은 반대로 −rot 돌아 보이므로, 그림이 +θ(시계)로 돌려면
 * 셰이더에는 −θ 를 넣어야 한다. 이 시험은 그 부호를 고정한다 (예전에 역방향이던 버그).
 *
 * 사진 좌표는 y 가 아래로 향하므로, R(+θ) 는 화면에서 시계 방향이다 (2D 의 Compose rotate(+θ) 와 같다).
 */
class ReelSpinTest {

    /** 셰이더가 하는 일 그대로: 샘플 좌표 uv 를 rot 만큼 돌린다 */
    private fun sampleUv(marker: FloatArray, rot: Float): FloatArray {
        val c = kotlin.math.cos(rot.toDouble())
        val s = kotlin.math.sin(rot.toDouble())
        val dx = marker[0] - 0.5f
        val dy = marker[1] - 0.5f
        return floatArrayOf((dx * c - dy * s + 0.5).toFloat(), (dx * s + dy * c + 0.5).toFloat())
    }

    /** 그림(텍스처)의 한 점이 화면 어디로 가는지 — 샘플 회전의 역 */
    private fun imagePoint(marker: FloatArray, rot: Float): FloatArray {
        val c = kotlin.math.cos(rot.toDouble())
        val s = kotlin.math.sin(rot.toDouble())
        val dx = marker[0] - 0.5f
        val dy = marker[1] - 0.5f
        // uv' = R(rot)·(uv-0.5)+0.5 에서 uv 를 풀면 R(-rot)
        return floatArrayOf((dx * c + dy * s + 0.5).toFloat(), (-dx * s + dy * c + 0.5).toFloat())
    }

    /** 3시 방향 표시가 화면에서 도는 각 (도, 시계 방향 +) */
    private fun imageAngle(rot: Float): Float {
        val p = imagePoint(floatArrayOf(0.9f, 0.5f), rot)
        val dx = p[0] - 0.5f
        val dy = p[1] - 0.5f
        return Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble())).toFloat()
    }

    @Test
    fun shaderUvRotationIsNegatedForSpin() {
        // 부호를 뒤집지 않으면(예전 버그) 그림은 반대로 돈다
        assertTrue("uvRot 는 −각", Deck3DView.uvRot(30f) < 0f)
        assertTrue("uvRot 는 −각", Deck3DView.uvRot(-30f) > 0f)
        assertEquals(0f, Deck3DView.uvRot(0f), 1e-6f)
    }

    @Test
    fun reelTurnsSameWayAs2d() {
        // 2D 는 Compose rotate(+각) = 시계 방향. 3D 도 같은 방향이어야 한다
        for (deg in floatArrayOf(15f, 45f, 90f, 180f, 270f, -30f, -120f)) {
            val shown = imageAngle(Deck3DView.uvRot(deg))
            // 각도는 360° 로 감아 비교한다 (180° 는 +180 과 −180 이 같은 방향)
            var diff = (shown - deg) % 360f
            if (diff > 180f) diff -= 360f
            if (diff < -180f) diff += 360f
            assertEquals("스핀 ${deg}° — 3D 그림이 2D 와 같은 방향", 0f, diff, 0.5f)
        }
    }

    @Test
    fun bothReelsUseTheSameSignAsTheOldRendering() {
        // 왼·오른 릴 모두 같은 규칙(음수 부호)으로 그린다 — 실제 그리는 값과 그림 방향이 일치
        val left = Deck3DView.uvRot(37f)
        val right = Deck3DView.uvRot(-37f)
        assertTrue(left < 0f && right > 0f)
        assertEquals(37f, imageAngle(left), 0.5f)
        assertEquals(-37f, imageAngle(right), 0.5f)
    }
}
