package com.hsh.mytape

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs

/**
 * 자이로 3D — 폰을 켠 자세를 정면 0° 로 잡고, 그로부터의 기울기만 화면에 옮긴다.
 *
 *  · [onResume] 마다 기준 자세(q_ref)를 새로 잡는다 — 앱을 다시 열면 들고 있는 그 자세가 0°.
 *  · 센서 값은 [TiltMath] 가 상대 쿼터니언으로 풀고(Rust 엔진이 있으면 엔진이), 여기서는
 *    데드존·최대값·손 떨림 완화만 한다.
 *  · 화면은 [pitch] / [roll] (-1~1) 만 읽는다. 값이 바뀌면 그리는 층만 다시 그린다.
 *
 * 센서는 GAME_ROTATION_VECTOR(자이로+가속도, 자기장 안 씀 — 금속 책상에서도 안 흔들림)를 쓰고,
 * 없는 폰은 ROTATION_VECTOR 로 대신한다. 권한은 필요 없다.
 */
class Tilt3D private constructor(private val app: Context?) {

    /** 3D 효과 켜짐 (기본 ON) */
    var enabled by mutableStateOf(true)
        private set

    /** 위/아래 기울기 -1..1 (위로 들면 +) */
    var pitch by mutableFloatStateOf(0f)
        private set

    /** 좌/우 기울기 -1..1 (오른쪽을 들면 +) */
    var roll by mutableFloatStateOf(0f)
        private set

    /** 기준 자세가 잡혔는지 — 잡히기 전에는 화면이 0° 그대로 */
    var ready by mutableStateOf(false)
        private set

    val supported: Boolean

    private val sensors = app?.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = sensors?.let {
        it.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) ?: it.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    }

    private var ref: FloatArray? = null
    private var lastQ: FloatArray? = null
    private var lastAt = 0L
    private var registered = false

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (event.sensor.type != Sensor.TYPE_GAME_ROTATION_VECTOR &&
                event.sensor.type != Sensor.TYPE_ROTATION_VECTOR
            ) return
            val v = event.values
            if (v.size < 4) return
            // 센서는 x,y,z,w 순서 — 우리는 w,x,y,z 로 쓴다
            val cur = TiltMath.normalize(floatArrayOf(v[3], v[0], v[1], v[2]))
            lastQ = cur
            val r = ref
            if (r == null) {
                // 켠 순간(또는 배지를 누른 순간)의 자세가 곧 정면 0°
                ref = cur
                pitch = 0f
                roll = 0f
                ready = true
                lastAt = event.timestamp
                return
            }
            val a = TiltMath.tilt(r, cur)
            val targetPitch = TiltMath.shaped(a[0])
            val targetRoll = TiltMath.shaped(a[1])
            val dt = if (lastAt == 0L) 20f else ((event.timestamp - lastAt) / 1_000_000f).coerceIn(1f, 200f)
            lastAt = event.timestamp
            pitch = TiltMath.smooth(pitch, targetPitch, dt)
            roll = TiltMath.smooth(roll, targetRoll, dt)
            ready = true
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    init {
        supported = sensor != null
    }

    /** 화면이 앞에 나올 때 — 기준 자세를 지금 자세로 새로 잡는다 */
    fun onResume() {
        resetPose()
        val sm = sensors ?: return
        val s = sensor ?: return
        if (registered) return
        try {
            sm.registerListener(listener, s, SensorManager.SENSOR_DELAY_GAME)
            registered = true
        } catch (t: Throwable) {
            // 센서를 못 열면 3D 없이 그대로 (2D 화면)
        }
    }

    /** 화면을 떠날 때 — 센서를 놓아 배터리를 아낀다 */
    fun onPause() {
        val sm = sensors ?: return
        if (!registered) return
        try {
            sm.unregisterListener(listener)
        } catch (t: Throwable) {
        }
        registered = false
        ref = null
        ready = false
    }

    /** 지금 자세를 새 정면 0° 로 */
    fun zero() {
        ref = lastQ
        pitch = 0f
        roll = 0f
        ready = lastQ != null
    }

    fun enable(on: Boolean) {
        enabled = on
        if (!on) {
            pitch = 0f
            roll = 0f
        } else {
            zero()
        }
    }

    fun toggle() = enable(!enabled)

    private fun resetPose() {
        ref = null
        lastQ = null
        lastAt = 0L
        pitch = 0f
        roll = 0f
        ready = false
    }

    companion object {
        /** 폰에 붙는 진짜 자이로 3D */
        fun attach(context: Context) = Tilt3D(context.applicationContext)

        /** 시험·미리보기 — 센서 없이 정해진 기울기로 */
        fun preview(pitch: Float, roll: Float) = Tilt3D(null).also {
            it.pitch = pitch
            it.roll = roll
            it.ready = true
        }
    }
}

/** 화면이 읽기 좋은 이름 */
fun Tilt3D.pitchOrZero(): Float = if (enabled && ready) pitch else 0f

fun Tilt3D.rollOrZero(): Float = if (enabled && ready) roll else 0f

/** 손떨림 없이 가만히 있는지 (배지 불빛을 흔들리지 않게) */
fun Tilt3D.steady(): Boolean = abs(pitch) < 0.02f && abs(roll) < 0.02f
