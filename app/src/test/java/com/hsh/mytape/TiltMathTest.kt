package com.hsh.mytape

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 자이로 상대 기울기 시험 — 기기 없이 자세만 수치로 만들어 확인한다.
 *
 * 핵심: **폰을 켠 자세가 무엇이든 그 자세가 0°** 이고, 거기서 더 기울인 만큼만 나온다.
 * 45° 세워 든 자세, 75° 눕힌 자세, 89.9° 거의 수평인 자세에서 모두 확인한다.
 * (폰에 실린 Rust 엔진과 같은 계산 — rust/engine/src/tilt.rs 의 같은 시험과 짝을 이룬다)
 */
class TiltMathTest {

    private fun rot(deg: Float) = TiltMath.fromAxisAngle(floatArrayOf(1f, 0f, 0f), deg)
    private fun rotY(deg: Float) = TiltMath.fromAxisAngle(floatArrayOf(0f, 1f, 0f), deg)

    private fun close(a: Float, b: Float, tol: Float = 0.05f) = assertTrue("$a ≠ $b", kotlin.math.abs(a - b) <= tol)

    @Test
    fun startsAtZeroForAnyPose() {
        for (deg in listOf(0f, 45f, 75f, 89f)) {
            val r = rot(deg)
            val a = TiltMath.tilt(r, r)
            close(a[0], 0f, 0.001f)
            close(a[1], 0f, 0.001f)
            // 두 축이 같이 기울어진 자세도 그 자세가 0°
            val r2 = TiltMath.mul(rot(deg), rotY(30f))
            val b = TiltMath.tilt(r2, r2)
            close(b[0], 0f, 0.001f)
            close(b[1], 0f, 0.001f)
        }
    }

    @Test
    fun sameDeltaFromAnyPose() {
        for (base in listOf(0f, 45f, 75f)) {
            val r = rot(base)
            // 폰을 자기 x축 둘레로 10° 더 — 윗변이 뒤로 가면 pitch +
            val c = TiltMath.mul(r, rot(-10f))
            val a = TiltMath.tilt(r, c)
            close(a[0], 10f)
            close(a[1], 0f)
        }
    }

    @Test
    fun rollSign() {
        val r = rot(60f)
        val c = TiltMath.mul(r, rotY(8f))
        val a = TiltMath.tilt(r, c)
        close(a[1], 8f)
        close(a[0], 0f)
    }

    @Test
    fun pitchBothWays() {
        val r = rot(20f)
        assertTrue(TiltMath.tilt(r, TiltMath.mul(r, rot(-6f)))[0] > 5.9f)
        assertTrue(TiltMath.tilt(r, TiltMath.mul(r, rot(6f)))[0] < -5.9f)
    }

    @Test
    fun noGimbalBlowup() {
        // 거의 눕힌 자세에서 옆으로 기울여도 값이 튀지 않는다 (오일러 각이었다면 여기서 터진다)
        val r = rot(89.9f)
        val a = TiltMath.tilt(r, TiltMath.mul(r, rotY(5f)))
        close(a[1], 5f, 0.1f)
        close(a[0], 0f, 0.2f)
    }

    @Test
    fun degenerateInputDoesNotCrash() {
        val a = TiltMath.angles(floatArrayOf(0f, 0f, 0f, 0f))
        assertTrue(a[0].isFinite() && a[1].isFinite())
        val b = TiltMath.tilt(floatArrayOf(0f, 0f, 0f, 0f), floatArrayOf(0f, 0f, 0f, 0f))
        assertTrue(b[0].isFinite() && b[1].isFinite())
    }

    @Test
    fun deadzoneAndRange() {
        assertEquals(0f, TiltMath.shaped(0.4f), 0f)
        assertEquals(0f, TiltMath.shaped(-0.6f), 0f)
        assertTrue(TiltMath.shaped(3f) > 0.09f)
        assertEquals(1f, TiltMath.shaped(TiltMath.FULL_DEG), 0.0001f)
        // 손목 22° → 데크 11° (약 0.5배) — 최대 기울기가 과하지 않은지
        assertEquals(11f, Tilt3DLook.MAX_DEG, 0.0001f)
        assertEquals(-1f, TiltMath.shaped(-90f), 0.0001f)
        assertEquals(0f, TiltMath.shaped(0f), 0f)
    }

    @Test
    fun smoothingIsGentleAndSettles() {
        // 목표에 다가가되 지나치지 않고, 0.5초면 사실상 붙는다
        var v = 0f
        repeat(25) { v = TiltMath.smooth(v, 1f, 20f) }
        assertTrue("$v", v > 0.95f && v <= 1.0001f)
        assertEquals(v, TiltMath.smooth(v, 1f, 0f), 0f) // 간격이 없으면 그대로
        // 가만히 있을 때는 정확히 0 으로 붙어 미세 흔들림이 없다
        var z = 0.4f
        repeat(40) { z = TiltMath.smooth(z, 0f, 20f) }
        assertEquals(0f, z, 0f)
    }

    /** 폰에 실린 Rust 엔진이 있으면 같은 답을 내는지 (같은 계산을 두 곳에 두었으므로) */
    @Test
    fun rustEngineAgreesWithKotlin() {
        val ref = rot(45f)
        val poses = listOf(
            TiltMath.mul(ref, rot(-7f)),
            TiltMath.mul(ref, rot(11f)),
            TiltMath.mul(ref, rotY(9f)),
            TiltMath.mul(ref, TiltMath.mul(rot(5f), rotY(-4f))),
        )
        for (cur in poses) {
            val mine = TiltMath.angles(TiltMath.relative(ref, cur))
            val out = FloatArray(2)
            val viaRust = try {
                NativeEngine.tilt(ref, cur, out)
                out
            } catch (t: Throwable) {
                null // 이 .so 에는 아직 그 함수가 없다 (예전 빌드)
            } ?: continue
            close(viaRust[0], mine[0], 0.01f)
            close(viaRust[1], mine[1], 0.01f)
        }
    }
}
