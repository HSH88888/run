package com.hsh.mytape

import androidx.compose.ui.geometry.Offset
import kotlin.math.cos
import kotlin.math.sin

/*
 * 데크 사진(941×1672) 위의 자리들 — 화면 세 곳이 같은 숫자를 나눠 쓴다.
 *   · PhotoDeck.kt  : 센서가 없을 때의 2D 화면
 *   · DeckFace.kt   : 3D 앞면 텍스처(사진 위에 글자·버튼을 한 장으로 굽는다)
 *   · Deck3DView.kt : GL 메쉬와 터치 좌표
 * 좌표는 모두 사진 픽셀(가로 941 기준)이다.
 */

internal const val PHOTO_W = 941f
internal const val PHOTO_H = 1672f

internal class Spot(val x: Float, val y: Float, val w: Float, val h: Float) {
    /** 사진 좌표가 이 자리 안인지 */
    fun has(px: Float, py: Float): Boolean = px >= x && px <= x + w && py >= y && py <= y + h
}

// 라벨 제목 — 라벨 폭을 거의 다 쓴다 (긴 제목도 더 많이 보이게)
internal val TITLE = Spot(165f, 452f, 611f, 50f)
internal val SEARCH_PILL = Spot(56f, 146f, 724f, 98f)   // 돋보기~마이크 앞까지 — 어디를 눌러도 자판이 열린다
internal val SEARCH_TEXT = Spot(168f, 150f, 562f, 90f)
internal val SEARCH_ICON = Spot(78f, 150f, 82f, 90f)
internal val CLEAR_X = Spot(732f, 168f, 50f, 56f)
internal val MIC = Spot(782f, 146f, 76f, 98f)
internal val REPEAT_BTN = Spot(672f, 1036f, 140f, 60f)
internal val REPEAT_LED = Offset(701f, 1062f)
internal val COUNTER_LABEL = Spot(100f, 1036f, 170f, 60f)
// 맨 위 건반 4개 — 같은 폭(191.25)·같은 간격(22), 양끝 여백 그대로
internal val KEY_BG = Spot(55f, 38f, 191.25f, 76f)
internal val KEY_FS = Spot(268.25f, 38f, 191.25f, 76f)
internal val KEY_SH = Spot(481.5f, 38f, 191.25f, 76f)
internal val KEY_PL = Spot(694.75f, 38f, 191.25f, 76f)
internal val TOP_KEYS = listOf(KEY_BG, KEY_FS, KEY_SH, KEY_PL)
internal const val TOP_KEY_TEXT = 13.75f
internal val MADE_IN = Spot(736f, 1566f, 170f, 56f)
internal val COUNTER_WINDOW = Spot(340f, 1032f, 262f, 72f)
internal val LED = Offset(135f, 1066f)
internal val COUNTER_CELLS = listOf(349f to 397f, 404f to 452f, 483f to 532f, 537f to 586f)
internal const val COUNTER_TOP = 1040f
internal const val COUNTER_BOTTOM = 1097f
// 릴 — 가운데, 흰 바퀴(허브) 반지름, 감긴 테이프 최소·최대 반지름 (사진 단위)
internal val REEL_CENTERS = listOf(Offset(312.5f, 660f), Offset(627.5f, 660f))
internal const val HUB_R = 80f
internal const val PACK_MIN = 82f
internal const val PACK_MAX = 150f
/** 테이프 선속도 (사진 단위/초) — 진짜 카세트 4.76cm/s 를 사진 크기로 옮긴 값 */
internal const val TAPE_SPEED = 355f
/** 한 면 길이 — Rust 와 같다 */
internal const val SIDE_MS = 60f * 60f * 1000f
// 릴이 보이는 창 (감긴 테이프는 이 안에서만 보인다)
internal const val SLOT_L = 235f
internal const val SLOT_T = 583f
internal const val SLOT_R = 705f
internal const val SLOT_B = 737f
internal const val SLOT_CORNER = 76f
internal val GLASS = Spot(392f, 622f, 156f, 76f)
// B면일 때 덮는 자리 — 왼쪽 네모 배지
internal val SIDE_BADGE = Spot(146f, 600f, 52f, 54f)
/** 플립 숫자판 가운데 이음매 (칸 높이 비율) */
internal const val FLIP_SEAM = 0.47f

internal enum class KeyId { REW, PLAY, PAUSE, STOP, FF }

internal class KeySpot(val id: KeyId, val key: Spot, val lit: Spot)

internal val KEY_SPOTS = listOf(
    KeySpot(KeyId.REW, Spot(55f, 1232f, 160f, 210f), Spot(86f, 1299f, 104f, 71f)),     // PREV ⏮
    KeySpot(KeyId.PLAY, Spot(228f, 1232f, 162f, 210f), Spot(278f, 1296f, 73f, 75f)),
    KeySpot(KeyId.PAUSE, Spot(400f, 1232f, 160f, 210f), Spot(448f, 1297f, 70f, 73f)),
    KeySpot(KeyId.STOP, Spot(572f, 1232f, 156f, 210f), Spot(616f, 1299f, 69f, 70f)),
    KeySpot(KeyId.FF, Spot(740f, 1232f, 148f, 210f), Spot(764f, 1299f, 101f, 71f)),    // NEXT ⏭
)

/** 감긴 양 → 왼쪽·오른쪽 테이프 반지름. 넓이가 테이프 길이에 비례하니 반지름은 제곱근으로 */
internal fun packRadii(tapeMs: Long, sideB: Boolean): Pair<Float, Float> {
    val f = (tapeMs / SIDE_MS).coerceIn(0f, 1f)
    val span = PACK_MAX * PACK_MAX - PACK_MIN * PACK_MIN
    val supply = kotlin.math.sqrt(PACK_MIN * PACK_MIN + (1f - f) * span)
    val take = kotlin.math.sqrt(PACK_MIN * PACK_MIN + f * span)
    // A면: 왼쪽 → 오른쪽으로 감긴다. B면: 반대로
    return if (sideB) take to supply else supply to take
}

/** 데크 위에서 손가락이 닿은 곳 (터치 판정 결과) */
enum class Target {
    PREV, PLAY, PAUSE, STOP, NEXT,         // 재생 건반 5개
    TOP_BG, TOP_FS, TOP_SH, TOP_PL,        // 위 건반 4개
    SEARCH, SEARCH_ICON, CLEAR, MIC,
    REPEAT, COUNTER, LOG,
}

/**
 * 사진 좌표 → 사진이 놓인 자리에서의 터치 판정.
 * 겹치는 자리가 없게 위에서부터 좁은 것부터 본다 (clears 는 검색창 안에 있다).
 */
internal fun targetAt(px: Float, py: Float, queryNonEmpty: Boolean): Target? {
    for (k in KEY_SPOTS) if (k.key.has(px, py)) {
        return when (k.id) {
            KeyId.REW -> Target.PREV
            KeyId.PLAY -> Target.PLAY
            KeyId.PAUSE -> Target.PAUSE
            KeyId.STOP -> Target.STOP
            KeyId.FF -> Target.NEXT
        }
    }
    if (queryNonEmpty && CLEAR_X.has(px, py)) return Target.CLEAR
    if (MIC.has(px, py)) return Target.MIC
    if (SEARCH_ICON.has(px, py)) return Target.SEARCH_ICON
    if (SEARCH_PILL.has(px, py)) return Target.SEARCH
    if (REPEAT_BTN.has(px, py)) return Target.REPEAT
    if (TOP_KEYS[0].has(px, py)) return Target.TOP_BG
    if (TOP_KEYS[1].has(px, py)) return Target.TOP_FS
    if (TOP_KEYS[2].has(px, py)) return Target.TOP_SH
    if (TOP_KEYS[3].has(px, py)) return Target.TOP_PL
    if (COUNTER_WINDOW.has(px, py)) return Target.COUNTER
    if (MADE_IN.has(px, py) || COUNTER_LABEL.has(px, py)) return Target.LOG
    return null
}

/**
 * 데크 카메라 — GL 이 그리는 것과 **같은 행렬**을 여기서 만들어 터치 역투영에도 쓴다.
 *
 *  · 카메라: (0,0,3620) 에서 -z 를 봄, 세로 화각 26° → 거리 3620 에서 화면 높이가 정확히 1672
 *  · 데크는 원점(사진 한가운데)을 축으로 돈다: 위로 들면(pitch +) 윗변이 뒤로, 오른쪽을 들면(roll +) 오른변이 뒤로
 *  · 그래서 0° 에서는 사진이 화면을 꽉 채우고, 기울이면 본체·글자가 한 덩어리로 같은 원근을 받는다
 */
internal object DeckCam {
    const val CAMERA_Z = 3620f
    const val VIEW_DEG = 26f
    /** 데크가 도는 최대 각 — 손목 22° 에 11° (약 0.5배, 묵직하게) */
    const val MAX_DEG = 11f
    /** 데크가 화면을 채우는 최대 배율 — 1.0 이하라 0° 에서도 위 건반·좌우가 잘리지 않는다 */
    const val ZOOM = 0.98f
    const val NEAR = 100f
    const val FAR = 20000f

    /**
     * 이 화면 비율에서 데크가 넘치지 않는 배율.
     * 3D 뷰가 화면 영역을 꽉 채우므로, 세로(0° 에서 화면 높이의 [ZOOM] 배)와
     * 가로(그만큼*W/H)가 둘 다 화면 안에 들어오게 한다 — 세로 화면에서 좌우가 잘리지 않는다.
     * (가로가 넓은 화면은 세로 기준 그대로, 세로로 긴 화면은 가로가 맞는 만큼 줄어든다)
     */
    fun fitZoom(aspect: Float): Float =
        minOf(ZOOM, ZOOM * (PHOTO_H / PHOTO_W) * aspect.coerceAtLeast(0.01f))

    /** tan(반 화각) — 거리 3620 에서 사진 높이가 화면의 [fitZoom] 배가 되는 값 */
    private fun tanHalf(aspect: Float): Float = PHOTO_H / (2f * CAMERA_Z) / fitZoom(aspect)

    private fun rad(deg: Float) = (deg * Math.PI / 180.0).toFloat()

    /** 모델 행렬 (GL 열우선 4×4) — Rx(-pitch·20°)·Ry(roll·20°) */
    fun model(pitch: Float, roll: Float, out: FloatArray = FloatArray(16)): FloatArray {
        val a = rad(-pitch * MAX_DEG)
        val b = rad(roll * MAX_DEG)
        val sa = sin(a); val ca = cos(a); val sb = sin(b); val cb = cos(b)
        // R = Rx(a)·Ry(b) (행 기준)
        val r00 = cb;        val r01 = 0f;  val r02 = sb
        val r10 = sa * sb;   val r11 = ca;  val r12 = -sa * cb
        val r20 = -ca * sb;  val r21 = sa;  val r22 = ca * cb
        java.util.Arrays.fill(out, 0f)
        out[0] = r00; out[1] = r10; out[2] = r20         // 열 0
        out[4] = r01; out[5] = r11; out[6] = r21         // 열 1
        out[8] = r02; out[9] = r12; out[10] = r22        // 열 2
        out[15] = 1f
        return out
    }

    /** 원근 투영 행렬 (GL 열우선) */
    fun proj(aspect: Float, out: FloatArray = FloatArray(16)): FloatArray {
        val f = 1f / tanHalf(aspect)
        java.util.Arrays.fill(out, 0f)
        out[0] = f / aspect
        out[5] = f
        out[10] = (FAR + NEAR) / (NEAR - FAR)
        out[11] = -1f
        out[14] = 2f * NEAR * FAR / (NEAR - FAR)
        return out
    }

    /** 카메라 행렬 (GL 열우선) — 원점을 3620 뒤로 */
    fun view(out: FloatArray = FloatArray(16)): FloatArray {
        java.util.Arrays.fill(out, 0f)
        out[0] = 1f; out[5] = 1f; out[10] = 1f; out[15] = 1f
        out[14] = -CAMERA_Z
        return out
    }

    /**
     * 사진 좌표 (px,py) → 지금 화면 픽셀 (sx,sy).
     * 화면 크기 w×h 는 GL 뷰 크기 그대로.
     */
    fun project(px: Float, py: Float, pitch: Float, roll: Float, w: Float, h: Float): FloatArray {
        val a = rad(-pitch * MAX_DEG)
        val b = rad(roll * MAX_DEG)
        val sa = sin(a); val ca = cos(a); val sb = sin(b); val cb = cos(b)
        val x = px - PHOTO_W / 2f
        val y = PHOTO_H / 2f - py
        val wx = cb * x
        val wy = sa * sb * x + ca * y
        val wz = -ca * sb * x + sa * y
        val d = CAMERA_Z - wz
        val aspect = w / h
        val th = tanHalf(aspect)
        val nx = wx / (d * th * aspect)
        val ny = wy / (d * th)
        return floatArrayOf((nx * 0.5f + 0.5f) * w, (0.5f - ny * 0.5f) * h)
    }

    /**
     * 화면 픽셀 → 사진 좌표 (데크 앞면 z=0 평면과 만나는 곳). 못 만나면 null.
     * 글자·버튼이 본체와 함께 돌아가므로 터치도 같은 역투영으로 되돌려야 정확히 맞는다.
     */
    fun unproject(sx: Float, sy: Float, pitch: Float, roll: Float, w: Float, h: Float): FloatArray? {
        val a = rad(-pitch * MAX_DEG)
        val b = rad(roll * MAX_DEG)
        val sa = sin(a); val ca = cos(a); val sb = sin(b); val cb = cos(b)
        val aspect = w / h
        val th = tanHalf(aspect)
        val nx = (sx / w) * 2f - 1f
        val ny = 1f - (sy / h) * 2f
        // 화면 점을 지나는 광선 (월드 좌표, 카메라 (0,0,C) 에서 -z 쪽)
        val dx = nx * th * aspect
        val dy = ny * th
        val dz = -1f
        // 데크 앞면의 법선 n = R·(0,0,1)
        val nxx = sb
        val nyy = -sa * cb
        val nzz = ca * cb
        val denom = dx * nxx + dy * nyy + dz * nzz
        if (kotlin.math.abs(denom) < 1e-6f) return null
        // 원점(데크 한가운데)을 지나는 평면: dot(eye + t·d, n) = 0
        val t = -(CAMERA_Z * nzz) / denom
        if (t <= 0f) return null
        val wx = t * dx
        val wy = t * dy
        val wz = CAMERA_Z + t * dz
        // Rᵀ 로 데크 좌표로 되돌린다
        val xm = cb * wx + sa * sb * wy - ca * sb * wz
        val ym = ca * wy + sa * wz
        return floatArrayOf(xm + PHOTO_W / 2f, PHOTO_H / 2f - ym)
    }

    /** 지금 기울기에서 이 자리가 화면에서 차지하는 네 귀퉁이 (시험·미리보기용) */
    fun corners(spot: Spot, pitch: Float, roll: Float, w: Float, h: Float): List<FloatArray> =
        listOf(
            project(spot.x, spot.y, pitch, roll, w, h),
            project(spot.x + spot.w, spot.y, pitch, roll, w, h),
            project(spot.x + spot.w, spot.y + spot.h, pitch, roll, w, h),
            project(spot.x, spot.y + spot.h, pitch, roll, w, h),
        )

    /** 화각(세로, 도) — 시험에서 확인용 */
    fun fovDeg(): Float = VIEW_DEG
}
