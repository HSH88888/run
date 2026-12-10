package com.hsh.mytape

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.exp
import kotlin.math.sign

/**
 * 자이로 상대 기울기 — 순수 수학 (안드로이드 없이 그대로 시험한다).
 *
 * 폰을 켠 순간(또는 3D 배지를 누른 순간)의 자세 [ref] 를 정면 0° 로 잡고,
 * 지금 자세 [cur] 와의 **상대 회전**만 본다:  q_rel = conj(q_ref) · q_cur
 *
 *  · 지평선(중력)을 기준으로 삼지 않는다 — 누워서 보든 책상에 두고 보든 처음엔 똑같이 0°.
 *  · 오일러 각을 뽑지 않고 화면 법선 (0,0,1) 을 돌린 벡터만 쓴다 — 짐벌락이 없다.
 *
 * 내보내는 값(도): pitch 는 폰 위쪽을 들면(윗변이 뒤로) +, roll 은 오른쪽을 들면 +.
 * 폰에 실린 Rust 엔진(mytape_tilt)이 있으면 그 판단을 그대로 쓰고, 없으면 같은 계산을 여기서 한다.
 */
object TiltMath {

    /** 이보다 작게 기울면 0 — 가만히 들고 있을 때 화면이 미세하게 흔들리지 않게 */
    const val DEAD_DEG = 0.7f

    /** 이만큼 기울이면 화면 기울기가 최대(1.0) — 데크는 11°([Tilt3DLook.MAX_DEG]) 만 돈다 */
    const val FULL_DEG = 22f

    /** 손 떨림을 눌러 주는 시간 상수 (ms) */
    const val SMOOTH_MS = 90f

    /** 쿼터니언은 [w, x, y, z] 순서로 다룬다 (센서 values 는 x,y,z,w 순서라 순서를 바꿔 넣는다) */
    fun normalize(q: FloatArray): FloatArray {
        val n = kotlin.math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3])
        if (n < 1e-9f) return floatArrayOf(1f, 0f, 0f, 0f)
        return floatArrayOf(q[0] / n, q[1] / n, q[2] / n, q[3] / n)
    }

    fun conj(q: FloatArray) = floatArrayOf(q[0], -q[1], -q[2], -q[3])

    fun mul(a: FloatArray, b: FloatArray) = floatArrayOf(
        a[0] * b[0] - a[1] * b[1] - a[2] * b[2] - a[3] * b[3],
        a[0] * b[1] + a[1] * b[0] + a[2] * b[3] - a[3] * b[2],
        a[0] * b[2] - a[1] * b[3] + a[2] * b[0] + a[3] * b[1],
        a[0] * b[3] + a[1] * b[2] - a[2] * b[1] + a[3] * b[0],
    )

    /** 기준 자세 대비 상대 회전 */
    fun relative(ref: FloatArray, cur: FloatArray): FloatArray =
        normalize(mul(conj(normalize(ref)), normalize(cur)))

    /** 상대 회전 → [pitch, roll] (도) */
    fun angles(rel: FloatArray): FloatArray {
        val q = normalize(rel)
        val w = q[0]
        val x = q[1]
        val y = q[2]
        val z = q[3]
        // 화면 법선 (0,0,1) 을 돌린 벡터
        val nx = 2f * (x * z + w * y)
        val ny = 2f * (y * z - w * x)
        val pitch = Math.toDegrees(asin(ny.coerceIn(-1f, 1f).toDouble())).toFloat()
        val roll = Math.toDegrees(asin(nx.coerceIn(-1f, 1f).toDouble())).toFloat()
        return floatArrayOf(pitch, roll)
    }

    private val out = FloatArray(2)
    private var nativeOk = NativeEngine.available

    /** 기준 → 지금 자세의 상대 기울기. Rust 엔진이 있으면 그 판단, 없으면 같은 계산을 여기서 */
    fun tilt(ref: FloatArray, cur: FloatArray): FloatArray {
        if (nativeOk) {
            try {
                NativeEngine.tilt(ref, cur, out)
                if (out[0].isFinite() && out[1].isFinite()) return floatArrayOf(out[0], out[1])
            } catch (t: Throwable) {
                // 예전에 빌드된 .so 에는 이 함수가 없을 수 있다 — 그때부터는 Kotlin 이 맡는다
                nativeOk = false
            }
        }
        return angles(relative(ref, cur))
    }

    /** 축 하나를 중심으로 한 회전 — 시험에서 '폰을 45° 세워 든 자세' 같은 것을 만든다 */
    fun fromAxisAngle(axis: FloatArray, deg: Float): FloatArray {
        val h = Math.toRadians(deg.toDouble()) / 2.0
        val s = kotlin.math.sin(h).toFloat()
        return normalize(floatArrayOf(kotlin.math.cos(h).toFloat(), axis[0] * s, axis[1] * s, axis[2] * s))
    }

    /** 각도(도) → 화면에 쓸 -1..1 (데드존 빼고, 최대에서 자름) */
    fun shaped(deg: Float): Float {
        val a = abs(deg)
        if (a <= DEAD_DEG) return 0f
        val v = ((a - DEAD_DEG) / (FULL_DEG - DEAD_DEG)).coerceAtMost(1f)
        return v * sign(deg)
    }

    /** 손 떨림 눌러 주기 — 지난 값에서 목표까지 시간 상수에 맞춰 부드럽게 (프레임 간격 무관) */
    fun smooth(prev: Float, target: Float, dtMs: Float, tauMs: Float = SMOOTH_MS): Float {
        if (dtMs <= 0f) return prev
        val k = 1f - exp((-dtMs / tauMs).toDouble()).toFloat()
        val next = prev + (target - prev) * k
        // 아주 작으면 딱 0 으로 붙여 미세한 떨림을 없앤다
        return if (abs(next) < 0.002f && abs(target) < 0.002f) 0f else next
    }
}

/** 화면에 넣을 3D 모양 값 — 시안(downloads/mytape-3d-preview.png)과 같은 수치 */
object Tilt3DLook {
    /** 최대 원근 기울기 (도) — 3D 데크가 이만큼 돈다.
     *  손목을 22° 기울이면(=[TiltMath.FULL_DEG]) 데크는 11° — 손 각도의 약 0.5배로 묵직하게 */
    const val MAX_DEG = 11.0f

    /** 카세트·릴이 밀리는 최대 시차 (사진 단위, 941 기준) — 폰에서 약 3dp */
    const val MAX_SHIFT = 8.0f

    /** 유리창은 그 1/3 만 따라온다 */
    const val GLASS_SHIFT = 0.34f

    /** 카메라 거리 = 데크 높이의 몇 배 — GL(거리 3620 사진단위)와 같게 맞춘 값 */
    const val CAMERA = 3620f / 1672f

    /** GL 데크와 같은 확대 — 기울여도 바깥에 빈 틈이 안 생기게 살짝 크게 (GL 의 ZOOM 과 같은 값) */
    const val SCALE = 1.045f

    /** 유리 반사광 최대 밝기 (0..1) */
    const val SHEEN = 0.10f
}
