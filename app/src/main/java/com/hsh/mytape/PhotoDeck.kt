package com.hsh.mytape

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.animation.core.LinearEasing
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * 사진 데크 — 사용자가 고른 카세트 플레이어 사진(res/drawable-nodpi/deck_base.jpg, 941×1672)을
 * 그대로 화면으로 쓰고, 그 위에 움직이는 것만 얹는다:
 *   라벨의 곡 제목(손글씨) · 도는 두 릴 · 카운터 숫자 · 버튼(눌림·주황 불빛) · 검색창 · 마이크.
 *
 * 좌표는 모두 사진 픽셀(가로 941) 기준이다. 사진에서 미리 지운 것:
 *   "MIDNIGHT DRIVE" 제목, 카운터 숫자, "Search music…" 글자, PLAY 의 주황 불빛(회색으로),
 *   PLAY 위 주황 줄. 오른쪽 아래 글자는 "MADE IN HSH".
 */

/** 사진의 가로 띠 — 펼친 세로 화면에서는 띠별로 나눠 쌓는다 */
private class Band(val top: Float, val bottom: Float) {
    val height get() = bottom - top
}

// 사진 위의 자리(Spot)·건반·릴 좌표는 DeckLayout.kt 에 있다 — 3D 텍스처·터치와 같은 숫자를 쓴다.

/** 사진 그림들 — 한 번만 읽는다 */
private class DeckImages(
    val base: ImageBitmap,
    val metal: ImageBitmap,
    /** 펼친 가로 바탕 — 데크와 같은 밝기의 고른 금속 결 */
    val metalEven: ImageBitmap,
    val hubs: List<ImageBitmap>,
    val pack: ImageBitmap,
    val glass: ImageBitmap,
    val sideBadge: ImageBitmap,
    val lit: Map<KeyId, ImageBitmap>,
)

@Composable
private fun rememberDeckImages(): DeckImages {
    val base = ImageBitmap.imageResource(R.drawable.deck_base)
    val metal = ImageBitmap.imageResource(R.drawable.metal_tile)
    val metalEven = ImageBitmap.imageResource(R.drawable.metal_even)
    val hubL = ImageBitmap.imageResource(R.drawable.hub_l)
    val hubR = ImageBitmap.imageResource(R.drawable.hub_r)
    val pack = ImageBitmap.imageResource(R.drawable.pack)
    val glass = ImageBitmap.imageResource(R.drawable.glass)
    val badgeB = ImageBitmap.imageResource(R.drawable.badge_b)
    val rew = ImageBitmap.imageResource(R.drawable.lit_rew)
    val play = ImageBitmap.imageResource(R.drawable.lit_play)
    val pause = ImageBitmap.imageResource(R.drawable.lit_pause)
    val stop = ImageBitmap.imageResource(R.drawable.lit_stop)
    val ff = ImageBitmap.imageResource(R.drawable.lit_ff)
    return remember(base) {
        DeckImages(
            base, metal, metalEven, listOf(hubL, hubR), pack, glass, badgeB,
            mapOf(KeyId.REW to rew, KeyId.PLAY to play, KeyId.PAUSE to pause, KeyId.STOP to stop, KeyId.FF to ff),
        )
    }
}

/** 사진과 같은 브러시드 메탈로 빈 곳을 채운다 — 사진 맨 위 결을 화면 폭에 맞춰 늘이고, 위아래로 뒤집어 가며 잇는다 */
private fun Modifier.photoMetal(images: DeckImages, even: Boolean = false): Modifier = this
    .background(Color(0xFF151619))
    .drawBehind {
        val img = if (even) images.metalEven else images.metal
        val w = size.width
        val h = img.height * w / img.width
        var y = 0f
        var flip = false
        while (y < size.height) {
            withTransform({ if (flip) scale(1f, -1f, pivot = Offset(w / 2, y + h / 2)) }) {
                drawImage(
                    img,
                    dstOffset = IntOffset(0, y.roundToInt()),
                    dstSize = IntSize(w.roundToInt(), h.roundToInt() + 1),
                    filterQuality = FilterQuality.High,
                )
            }
            y += h
            flip = !flip
        }
    }

// ------------------------------------------------------------------ 화면 배치

/**
 * 세 가지 배치:
 *  · 접은 화면(폭 < 560dp) — 사진 한 장 + 아래에서 끌어 올리는 랙
 *  · 펼친 세로 — 위는 테이프(검색+데크), 아래는 버튼, 폭을 크게 + 아래에서 끌어 올리는 랙
 *  · 펼친 가로 — 왼쪽 사진, 오른쪽 랙
 */
@Composable
fun PhotoTapeScreen(state: UiState, actions: TapeActions, query: String, live: Boolean, tilt: Tilt3D? = null) {
    val images = rememberDeckImages()
    val spin = rememberSpin(state.playing && live, state)
    BoxWithConstraints(Modifier.fillMaxSize().photoMetal(images)) {
        // 화면 비율에 맞는 배치는 Rust 판단 엔진이 고른다 (사진 한 장 / 띠 쌓기 / 오른쪽 랙 …)
        val plan = remember(maxWidth, maxHeight) { Brain.layout(maxWidth.value, maxHeight.value) }
        // 3D 데크는 사진 전체를 한 덩어리로(글자까지 구워서) 돌려야 하므로 띠를 나누지 않는다
        val gl3d = tilt != null && tilt.supported
        val bands = if (gl3d) listOf(Band(0f, PHOTO_H)) else plan.bands.map { Band(it.first, it.second) }
        val units = bands.sumOf { it.height.toDouble() }.toFloat()
        // 위 시계줄·아래 버튼줄은 FULL SCREEN 건반만 정한다 (가로에서도 억지로 숨기지 않는다)
        SystemBars(hidden = state.fullScreen, fullScreenKey = state.fullScreen)
        if (plan.side) {
            // 데크(사진)를 화면 높이에 딱 맞추고, 바로 옆에 접은 화면과 같은 랙(금속 판 + 목록)을 붙인다.
            // 바탕은 전부 데크와 같은 금속 결 — 이음매·빈 곳이 보이지 않게
            val w = min(maxHeight.value * PHOTO_W / units, maxWidth.value * 0.62f).dp
            Row(Modifier.fillMaxSize().photoMetal(images, even = true)) {
                Column(
                    Modifier.fillMaxHeight().width(w),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    bands.forEach { PhotoBand(it, w, images, state, actions, query, spin, tilt) }
                }
                Column(
                    Modifier
                        .fillMaxHeight()
                        .weight(1f)
                        .padding(start = 6.dp),
                ) {
                    Box(
                        Modifier.fillMaxWidth().height(54.dp).drawBehind { metalPlate(images, even = true) },
                        contentAlignment = Alignment.Center,
                    ) {
                        // 가로에서는 랙이 늘 펼쳐져 있으니 ▲▼ 없이
                        RackTabs(state, actions, arrow = null)
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(Brush.horizontalGradient(listOf(Color.Transparent, Palette.amberDeep.copy(alpha = 0.5f), Color.Transparent))),
                    )
                    RackPanel(state, actions, Modifier.weight(1f).padding(8.dp), showTabs = false)
                    MessageLine(state, actions)
                }
            }
        } else {
            val peek = 54.dp
            Column(Modifier.fillMaxSize()) {
                BoxWithConstraints(
                    // 3D 는 화면을 꽉 채운다 (바깥 여백이 있으면 기울 때 그 틈이 검게 보인다)
                    Modifier.fillMaxWidth().weight(1f).padding(horizontal = if (gl3d) 0.dp else 10.dp, vertical = 0.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (gl3d) {
                        // 3D 는 이 영역을 통째로 채운다 — 사진 위·아래로 이어 붙인 금속 메쉬까지 같은
                        // 행렬로 돌아, 화면 맨 위부터 `내 테이프` 바 바로 위까지 하나의 데크로 보인다.
                        Deck3D(state, tilt!!, spin, actions, query, Modifier.fillMaxSize())
                    } else {
                        val w = min(min(maxWidth.value, plan.photoW + 1f), maxHeight.value * PHOTO_W / units).dp
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            bands.forEach { PhotoBand(it, w, images, state, actions, query, spin, tilt) }
                        }
                    }
                }
                MessageLine(state, actions)
                Spacer(Modifier.height(peek))
            }
            BottomRack(state, actions, peek, images)
        }
        LogOverlay(state, actions)
    }
}

/** 상태바·내비게이션 바 숨기기 — 가로 펼침이거나 FULL SCREEN 이 켜져 있을 때 */
@Composable
private fun SystemBars(hidden: Boolean, fullScreenKey: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(hidden, fullScreenKey) {
        var ctx = view.context
        while (ctx is android.content.ContextWrapper && ctx !is android.app.Activity) ctx = ctx.baseContext
        val window = (ctx as? android.app.Activity)?.window
        if (window != null) {
            val c = androidx.core.view.WindowCompat.getInsetsController(window, view)
            if (hidden) {
                c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                c.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            } else {
                c.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose { }
    }
}

@Composable
private fun MessageLine(state: UiState, actions: TapeActions) {
    val msg = state.message ?: return
    // 안내 글은 4초 뒤 저절로 사라진다
    LaunchedEffect(msg) {
        kotlinx.coroutines.delay(4000)
        actions.onClearMessage()
    }
    Text(
        msg,
        color = Palette.amber,
        fontSize = 12.sp,
        maxLines = 2,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

/** 재생 중 릴 각도 (도) — 왼쪽·오른쪽 */
private class Spin {
    var left by mutableFloatStateOf(0f)
    var right by mutableFloatStateOf(0f)
}

/**
 * 진짜 카세트처럼 — 테이프는 같은 빠르기로 지나가니 얇게 감긴 릴은 빨리, 두껍게 감긴 릴은 천천히 돈다.
 * (각속도 = 선속도 ÷ 반지름) A면은 시계 반대, B면은 시계 방향
 */
@Composable
private fun rememberSpin(running: Boolean, state: UiState): Spin {
    val spin = remember { Spin() }
    val now by androidx.compose.runtime.rememberUpdatedState(state)
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        var last = 0L
        while (true) {
            withFrameNanos { t ->
                if (last != 0L) {
                    val dt = ((t - last) / 1_000_000_000.0).toFloat().coerceAtMost(0.1f)
                    val (rl, rr) = packRadii(now.tapeMs, now.sideB)
                    val dir = if (now.sideB) 1f else -1f
                    val deg = (180f / Math.PI.toFloat()) * TAPE_SPEED * dt
                    spin.left = (spin.left + dir * deg / rl) % 360f
                    spin.right = (spin.right + dir * deg / rr) % 360f
                }
                last = t
            }
        }
    }
    return spin
}

// ------------------------------------------------------------------ 사진 띠 하나

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PhotoBand(
    band: Band,
    width: Dp,
    images: DeckImages,
    state: UiState,
    actions: TapeActions,
    query: String,
    spin: Spin,
    tilt: Tilt3D? = null,
) {
    val density = LocalDensity.current
    val pxPerUnit = with(density) { width.toPx() } / PHOTO_W
    val height = with(density) { (band.height * pxPerUnit).toDp() }

    fun inBand(s: Spot) = s.y >= band.top && s.y + s.h <= band.bottom
    fun Modifier.at(s: Spot): Modifier = this
        .offset { IntOffset((s.x * pxPerUnit).roundToInt(), ((s.y - band.top) * pxPerUnit).roundToInt()) }
        .size(with(density) { (s.w * pxPerUnit).toDp() }, with(density) { (s.h * pxPerUnit).toDp() })
    fun units(u: Float) = with(density) { (u * pxPerUnit).toSp() }

    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    fun openKeyboard() {
        runCatching { focus.requestFocus() }
        keyboard?.show()
    }
    fun submit() {
        actions.onSearch()
        // 자판을 닫아야 아래에서 올라오는 검색 결과가 가려지지 않는다
        keyboard?.hide()
        focusManager.clearFocus()
    }

    val gl3d = tilt != null && tilt.supported

    Box(Modifier.width(width).height(height)) {
        if (gl3d) {
            // 진짜 3D — 앞면 한 장에 글자까지 구워서 본체와 함께 돈다 (Deck3D)
            Deck3D(state, tilt!!, spin, actions, query, Modifier.fillMaxSize())
        } else {
        // 바탕 사진 + 릴 + LED
        Canvas(Modifier.fillMaxSize()) {
            val s = size.width / PHOTO_W
            drawImage(
                images.base,
                srcOffset = IntOffset(0, band.top.roundToInt()),
                srcSize = IntSize(PHOTO_W.toInt(), band.height.roundToInt()),
                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                filterQuality = FilterQuality.High,
            )
            if (SLOT_T >= band.top && SLOT_B <= band.bottom) {
                val top = band.top
                val (rl, rr) = packRadii(state.tapeMs, state.sideB)
                val angles = listOf(spin.left, spin.right)
                fun disc(img: ImageBitmap, c: Offset, r: Float, angle: Float) {
                    val center = Offset(c.x * s, (c.y - top) * s)
                    rotate(angle, pivot = center) {
                        drawImage(
                            img,
                            dstOffset = IntOffset(((c.x - r) * s).roundToInt(), ((c.y - top - r) * s).roundToInt()),
                            dstSize = IntSize((2 * r * s).roundToInt(), (2 * r * s).roundToInt()),
                            filterQuality = FilterQuality.High,
                        )
                    }
                }
                // 1) 감긴 테이프 — 창 안에서만 보인다
                val slot = Path().apply {
                    addRoundRect(
                        androidx.compose.ui.geometry.RoundRect(
                            SLOT_L * s, (SLOT_T - top) * s, SLOT_R * s, (SLOT_B - top) * s,
                            CornerRadius(SLOT_CORNER * s),
                        ),
                    )
                }
                clipPath(slot) {
                    disc(images.pack, REEL_CENTERS[0], rl, angles[0])
                    disc(images.pack, REEL_CENTERS[1], rr, angles[1])
                }
                // 2) 흰 바퀴(허브)
                disc(images.hubs[0], REEL_CENTERS[0], HUB_R, angles[0])
                disc(images.hubs[1], REEL_CENTERS[1], HUB_R, angles[1])
                // 3) 가운데 유리 창
                drawImage(
                    images.glass,
                    dstOffset = IntOffset((GLASS.x * s).roundToInt(), ((GLASS.y - top) * s).roundToInt()),
                    dstSize = IntSize((GLASS.w * s).roundToInt(), (GLASS.h * s).roundToInt()),
                    filterQuality = FilterQuality.High,
                )
            }
            // B면 — 왼쪽 배지를 B 로
            if (state.sideB) {
                for ((spot, img) in listOf(SIDE_BADGE to images.sideBadge)) {
                    if (spot.y >= band.top && spot.y + spot.h <= band.bottom) {
                        drawImage(
                            img,
                            dstOffset = IntOffset((spot.x * s).roundToInt(), ((spot.y - band.top) * s).roundToInt()),
                            dstSize = IntSize((spot.w * s).roundToInt(), (spot.h * s).roundToInt()),
                            filterQuality = FilterQuality.High,
                        )
                    }
                }
            }
            if (LED.y in band.top..band.bottom && (!state.playing || state.remain)) {
                // 멈춰 있거나 숫자판이 남은 시간을 보이는 중이면 카운터 옆 불을 끈다
                drawCircle(Color(0xFF1A1714).copy(alpha = 0.78f), radius = 11f * s, center = Offset(LED.x * s, (LED.y - band.top) * s))
            }
        }

        // 라벨 제목 (손글씨)
        if (inBand(TITLE)) {
            val title = when {
                state.tape != null -> state.tape.title
                state.searching -> "찾는 중…"
                else -> "MY TAPE"
            }
            val size = when {
                title.length <= 18 -> 48f
                title.length <= 26 -> 42f
                title.length <= 34 -> 37f
                else -> 33f
            }
            Box(Modifier.at(TITLE), contentAlignment = Alignment.BottomCenter) {
                Text(
                    shortTitle(title, 90),
                    color = Color(0xFF2A241D),
                    fontFamily = Palette.hand,
                    fontSize = units(size),
                    lineHeight = units(size),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = with(density) { (4 * pxPerUnit).toDp() }),
                )
            }
        }

        // 검색창
        if (inBand(SEARCH_TEXT)) {
            // 검색창 전체(글자 줄 바깥 여백 포함)를 누르면 자판이 열린다
            Box(Modifier.at(SEARCH_PILL).tap { openKeyboard() })
            Box(Modifier.at(SEARCH_TEXT), contentAlignment = Alignment.CenterStart) {
                BasicTextField(
                    value = query,
                    onValueChange = actions.onQuery,
                    singleLine = true,
                    textStyle = TextStyle(color = Palette.text, fontSize = units(30f)),
                    cursorBrush = SolidColor(Palette.amber),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                    modifier = Modifier.fillMaxSize().focusRequester(focus),
                    decorationBox = { inner ->
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text(
                                    when {
                                        state.listening -> "듣고 있어요…"
                                        state.searching -> "찾는 중…"
                                        else -> "Search music…"
                                    },
                                    color = if (state.listening) Palette.amber else Color(0xFF77736D),
                                    fontSize = units(30f),
                                    maxLines = 1,
                                )
                            }
                            inner()
                        }
                    },
                )
            }
            // 돋보기: 비어 있으면 자판 열기, 글자가 있으면 검색
            Box(Modifier.at(SEARCH_ICON).tap { if (query.isBlank()) openKeyboard() else submit() })
            if (query.isNotEmpty()) {
                Box(Modifier.at(CLEAR_X).tap { actions.onQuery("") }, contentAlignment = Alignment.Center) {
                    Text("✕", color = Color(0xFF8A857D), fontSize = units(24f))
                }
            }
            Box(
                Modifier.at(MIC).drawBehind {
                    // 듣는 중 — 마이크에 주황 불 (다시 누르면 멈춤)
                    if (state.listening) {
                        val r = size.minDimension * 0.62f
                        drawCircle(
                            Brush.radialGradient(
                                listOf(Palette.amber.copy(alpha = 0.75f), Palette.amber.copy(alpha = 0.25f), Color.Transparent),
                                center = center, radius = r,
                            ),
                            radius = r,
                        )
                        drawCircle(Palette.amberHot, radius = r * 0.62f, style = Stroke(2.2f * pxPerUnit))
                    }
                }.tap { actions.onMic() },
            )
        }

        // 카운터 숫자 + RESET
        if (COUNTER_TOP >= band.top && COUNTER_BOTTOM <= band.bottom) {
            val text = Tapes.counter(state.shownMs).replace(":", "")
            COUNTER_CELLS.forEachIndexed { i, (x0, x1) ->
                val cell = Spot(x0, COUNTER_TOP, x1 - x0, COUNTER_BOTTOM - COUNTER_TOP)
                FlipDigit(text.getOrNull(i) ?: '0', pxPerUnit, Modifier.at(cell))
            }
            LedButton(Modifier.at(REPEAT_BTN), REPEAT_LED, REPEAT_BTN, state.repeatOne, pxPerUnit) { actions.onRepeat() }
        }

        // 맨 위 건반 2개 — [LED] [기호] [글자]
        TopKey(Modifier.at(KEY_BG), inBand(KEY_BG), 0, "BACKGROUND", state.bgPlay, pxPerUnit, { units(it) }) { actions.onBackground() }
        TopKey(Modifier.at(KEY_FS), inBand(KEY_FS), 1, "FULL SCREEN", state.fullScreen, pxPerUnit, { units(it) }) { actions.onFullScreen() }
        // 재생 방식 건반 — 누를 때마다 SHUFFLE → REPEAT ALL → ONE WAY (늘 셋 중 하나라 불은 늘 켜짐)
        val (modeLabel, modeIcon) = when (state.mode) {
            "S" -> "SHUFFLE" to 0
            "O" -> "ONE WAY" to 2
            else -> "REPEAT ALL" to 1
        }
        TopKey(Modifier.at(KEY_SH), inBand(KEY_SH), modeIcon, modeLabel, true, pxPerUnit, { units(it) }, modeKey = true) { actions.onShuffle() }
        TopKey(Modifier.at(KEY_PL), inBand(KEY_PL), 3, "PORTRAIT LOCK", state.portraitLock, pxPerUnit, { units(it) }) { actions.onPortraitLock() }

        // 카운터 숫자 창을 길게 누르면 카운터 0 (예전 RESET)
        if (inBand(COUNTER_WINDOW)) {
            // 숫자판: 한 번 누르면 지난 시간 ↔ 남은 시간 (남은 시간일 때는 카운터 불이 꺼진다), 길게 누르면 0 으로
            Box(
                Modifier.at(COUNTER_WINDOW).pointerInput(Unit) {
                    detectTapGestures(onTap = { actions.onCounter() }, onLongPress = { actions.onReset() })
                },
            )
        }
        // MADE IN HSH · COUNTER 글자를 길게 누르면 끊김 기록
        listOf(MADE_IN, COUNTER_LABEL).filter { inBand(it) }.forEach { spot ->
            Box(Modifier.at(spot).pointerInput(Unit) { detectTapGestures(onLongPress = { actions.onShowLog() }) })
        }

        // 버튼 5개
        KEY_SPOTS.filter { inBand(it.key) }.forEach { k ->
            val source = remember { MutableInteractionSource() }
            val pressed by source.collectIsPressedAsState()
            val on = when (k.id) {
                KeyId.PLAY -> state.playing
                KeyId.PAUSE -> state.tape != null && !state.playing && state.positionMs > 0
                else -> false
            }
            val lit = on || pressed
            // 주황 불빛 (글자 위 줄 + 버튼 기호)
            Box(
                Modifier.at(Spot(k.key.x, k.key.y - 8f, k.key.w, 10f)).drawBehind {
                    if (lit) {
                        val cx = size.width / 2
                        val half = 26f * pxPerUnit
                        drawLine(
                            Palette.amberDeep.copy(alpha = 0.55f), Offset(cx - half, size.height * 0.4f),
                            Offset(cx + half, size.height * 0.4f), 9f * pxPerUnit, StrokeCap.Round,
                        )
                        drawLine(
                            Palette.amberHot, Offset(cx - half, size.height * 0.4f),
                            Offset(cx + half, size.height * 0.4f), 4f * pxPerUnit, StrokeCap.Round,
                        )
                    }
                },
            )
            Box(
                Modifier
                    .at(k.key)
                    .graphicsLayer {
                        // 누르면 살짝 들어간다
                        translationY = if (pressed) 4f * pxPerUnit else 0f
                    }
                    .drawBehind {
                        if (pressed) {
                            drawRoundRect(Color.Black.copy(alpha = 0.30f), cornerRadius = CornerRadius(12f * pxPerUnit))
                        }
                        if (lit) {
                            val g = images.lit.getValue(k.id)
                            drawImage(
                                g,
                                dstOffset = IntOffset(
                                    ((k.lit.x - k.key.x) * pxPerUnit).roundToInt(),
                                    ((k.lit.y - k.key.y) * pxPerUnit).roundToInt(),
                                ),
                                dstSize = IntSize((k.lit.w * pxPerUnit).roundToInt(), (k.lit.h * pxPerUnit).roundToInt()),
                                filterQuality = FilterQuality.High,
                            )
                        }
                    }
                    .combinedClickable(
                        interactionSource = source,
                        indication = null,
                        // 길게 누르면 10초 되감기·빨리감기
                        onLongClick = when (k.id) {
                            KeyId.REW -> actions.onRew
                            KeyId.FF -> actions.onFf
                            else -> null
                        },
                    ) {
                        when (k.id) {
                            KeyId.REW -> actions.onPrev()
                            KeyId.PLAY -> if (!state.playing) actions.onToggle()
                            KeyId.PAUSE -> if (state.playing) actions.onToggle()
                            KeyId.STOP -> actions.onStop()
                            KeyId.FF -> actions.onNext()
                        }
                    },
            )
        }
        }
    }
}

/** 플립 시계 한 프레임 — 넘어가기 전 숫자와 진행도(0..1) */
private data class FlipState(val target: String = "", val prev: String = "", val t: Float = 1f)

/**
 * 3D 데크 — 글자·버튼·불빛까지 **한 장으로 구운 앞면**을 GL 이 본체와 함께 그린다.
 * 여기서 하는 일은 셋뿐이다:
 *  · 자이로·릴 값을 매 프레임 GL 로 넘긴다 (값이 바뀔 때만 다시 그린다)
 *  · 화면 상태가 바뀔 때만 앞면 한 장을 다시 굽는다 (곡·재생·글자·버튼·카운터 초)
 *  · 데크가 기울어 있어도 손가락이 닿은 자리를 3D 역투영으로 되돌려 정확히 맞춘다
 */
@Composable
private fun Deck3D(
    state: UiState,
    tilt: Tilt3D,
    spin: Spin,
    actions: TapeActions,
    query: String,
    modifier: Modifier,
) {
    val ctx = LocalContext.current
    val view = remember { Deck3DView(ctx) }
    val face = remember { DeckFace(ctx) }
    var pressed by remember { mutableStateOf<Target?>(null) }
    var typing by remember { mutableStateOf(false) }
    var cursorOn by remember { mutableStateOf(true) }
    // 플립 시계 — 숫자가 바뀌면 0.32초 동안만 카운터 칸을 다시 굽는다 (끝나면 멈춤)
    var flip by remember { mutableStateOf(FlipState()) }
    val counterNow = Tapes.counter(state.shownMs).replace(":", "")
    LaunchedEffect(counterNow) {
        val from = flip.target
        if (from == counterNow) return@LaunchedEffect
        val prev = if (from.isEmpty()) counterNow else from
        flip = FlipState(target = counterNow, prev = prev, t = 0f)
        var t = 0f
        val t0 = withFrameNanos { it }
        while (t < 1f) {
            val now = withFrameNanos { it }
            t = ((now - t0) / 320_000_000f).coerceIn(0f, 1f)
            flip = FlipState(target = counterNow, prev = prev, t = t)
        }
    }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    // 프레임 루프·터치 처리처럼 오래 사는 곳에서 지금 값을 읽는다 (처음 값이 굳지 않게)
    val now by androidx.compose.runtime.rememberUpdatedState(state)
    val act by androidx.compose.runtime.rememberUpdatedState(actions)

    fun submit() {
        act.onSearch()
        keyboard?.hide()
        focusManager.clearFocus()
    }

    val title = when {
        state.tape != null -> state.tape.title
        state.searching -> "찾는 중…"
        else -> "MY TAPE"
    }
    // 이 상태가 바뀔 때만 한 장을 다시 굽는다 — 매 프레임 비트맵을 그리지 않는다
    val spec = FaceSpec(
        title = title,
        counter = counterNow,
        query = query,
        playing = state.playing,
        searching = state.searching,
        listening = state.listening,
        sideB = state.sideB,
        remain = state.remain,
        repeatOne = state.repeatOne,
        bgPlay = state.bgPlay,
        fullScreen = state.fullScreen,
        mode = state.mode,
        portraitLock = state.portraitLock,
        cursor = typing && cursorOn,
        flipPrev = flip.prev,
        flipT = flip.t,
        pressed = pressed,
        litPlay = state.playing,
        litPause = state.tape != null && !state.playing && state.positionMs > 0,
    )

    AndroidView(factory = { view }, modifier = modifier)

    // 화면이 뒤로 가면 GL 스레드도 쉰다 (배터리)
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(view, lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            when (e) {
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> view.onResume()
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> view.onPause()
                else -> Unit
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    // 1) 자이로·릴 — 매 프레임 넘기되, 실제로 움직였을 때만 GL 이 다시 그린다
    LaunchedEffect(view) {
        while (true) {
            withFrameNanos {
                val (rl, rr) = packRadii(now.tapeMs, now.sideB)
                view.update(tilt.pitchOrZero(), tilt.rollOrZero(), spin.left, spin.right, rl, rr)
            }
        }
    }

    // 2) 앞면 굽기 — 상태가 바뀔 때만 (카운터는 초가 바뀔 때 한 번)
    LaunchedEffect(spec) {
        face.draw(spec)
        view.postFace(face)
    }

    // 3) 검색창 커서 깜박임 — 자판이 열려 있을 때만
    LaunchedEffect(typing) {
        cursorOn = true
        while (typing) {
            kotlinx.coroutines.delay(520)
            cursorOn = !cursorOn
        }
    }

    Box(Modifier.fillMaxSize()) {
        // 데크 위 터치 — 화면 점을 3D 역투영해 사진 좌표로 되돌린 뒤 자리를 찾는다
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(tilt, query) {
                    fun hit(pos: Offset): Target? {
                        val p = DeckCam.unproject(
                            pos.x, pos.y, tilt.pitchOrZero(), tilt.rollOrZero(),
                            size.width.toFloat(), size.height.toFloat(),
                        ) ?: return null
                        return targetAt(p[0], p[1], query.isNotEmpty())
                    }
                    detectTapGestures(
                        onPress = { pos ->
                            pressed = hit(pos)
                            tryAwaitRelease()
                            pressed = null
                        },
                        onTap = { pos ->
                            when (hit(pos)) {
                                Target.PREV -> act.onPrev()
                                Target.PLAY -> if (!now.playing) act.onToggle()
                                Target.PAUSE -> if (now.playing) act.onToggle()
                                Target.STOP -> act.onStop()
                                Target.NEXT -> act.onNext()
                                Target.TOP_BG -> act.onBackground()
                                Target.TOP_FS -> act.onFullScreen()
                                Target.TOP_SH -> act.onShuffle()
                                Target.TOP_PL -> act.onPortraitLock()
                                Target.SEARCH -> {
                                    runCatching { focus.requestFocus() }
                                    keyboard?.show()
                                }
                                Target.SEARCH_ICON -> {
                                    if (query.isBlank()) {
                                        runCatching { focus.requestFocus() }
                                        keyboard?.show()
                                    } else {
                                        submit()
                                    }
                                }
                                Target.CLEAR -> act.onQuery("")
                                Target.MIC -> act.onMic()
                                Target.REPEAT -> act.onRepeat()
                                Target.COUNTER -> act.onCounter()
                                Target.LOG, null -> Unit
                            }
                        },
                        onLongPress = { pos ->
                            when (hit(pos)) {
                                Target.PREV -> act.onRew()
                                Target.NEXT -> act.onFf()
                                Target.COUNTER -> act.onReset()
                                Target.LOG -> act.onShowLog()
                                else -> Unit
                            }
                        },
                    )
                },
        )
        // 자판 입력만 받는 투명한 한 칸 — 글자·커서는 앞면 텍스처에 그려진다
        BasicTextField(
            value = query,
            onValueChange = { act.onQuery(it) },
            singleLine = true,
            textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
            cursorBrush = SolidColor(Color.Transparent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit() }),
            modifier = Modifier
                .size(1.dp)
                .alpha(0f)
                .focusRequester(focus)
                .onFocusChanged { typing = it.isFocused },
        )
    }
}

/**
 * 맨 위 작은 건반 — [LED] [기호] [글자]. 세 건반 모두 LED·기호는 같은 자리,
 * 글자는 같은 폭에 고르게 펼친다(짧은 SHUFFLE 는 글자 사이가 넓어진다). 켜지면 셋 다 주황.
 */
@Composable
private fun TopKey(
    modifier: Modifier,
    show: Boolean,
    kind: Int,
    label: String,
    lit: Boolean,
    pxPerUnit: Float,
    @Suppress("UNUSED_PARAMETER") units: (Float) -> androidx.compose.ui.unit.TextUnit,
    modeKey: Boolean = false,
    onTap: () -> Unit,
) {
    if (!show) return
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val paint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.NORMAL)
        }
    }
    Box(
        modifier
            .graphicsLayer { translationY = if (pressed) 3f * pxPerUnit else 0f }
            .drawBehind {
                if (pressed) drawRoundRect(Color.Black.copy(alpha = 0.30f), cornerRadius = CornerRadius(10f * pxPerUnit))
            }
            .clickable(interactionSource = source, indication = null) { onTap() },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val s = pxPerUnit
            val cy = size.height / 2f
            // LED — 네 건반 모두 같은 자리
            val led = Offset(22f * s, cy)
            if (lit) {
                drawCircle(
                    Brush.radialGradient(listOf(Palette.amber.copy(alpha = 0.55f), Color.Transparent), center = led, radius = 20f * s),
                    radius = 20f * s, center = led,
                )
            }
            drawRoundRect(Color(0xFF0A0A0A), topLeft = Offset(led.x - 8f * s, led.y - 8f * s), size = Size(16f * s, 16f * s), cornerRadius = CornerRadius(3f * s))
            drawRoundRect(
                if (lit) Color(0xFFFFAA46) else Color(0xFF46281A),
                topLeft = Offset(led.x - 6f * s, led.y - 6f * s), size = Size(12f * s, 12f * s), cornerRadius = CornerRadius(2f * s),
            )
            if (lit) {
                drawRoundRect(Color(0xFFFFE1AA), topLeft = Offset(led.x - 3f * s, led.y - 4f * s), size = Size(5f * s, 3f * s), cornerRadius = CornerRadius(1f * s))
            }
            if (modeKey) {
                // 재생 방식 건반 — 기호 자리는 고정, 글자는 가장 긴 REPEAT ALL 폭에 맞춰 펼친다
                paint.textSize = TOP_KEY_TEXT * s
                paint.color = Color(0xFFE1AA5F).toArgb()
                val track0 = TOP_KEY_TEXT * 0.2f * s
                val longest = "REPEAT ALL"
                val span = longest.sumOf { paint.measureText(it.toString()).toDouble() }.toFloat() + track0 * (longest.length - 1)
                val iconW = 20f * s
                val iconGap = 9f * s
                val a0 = 38f * s
                val a1 = size.width - 18f * s
                val gx = a0 + ((a1 - a0) - (iconW + iconGap + span)) / 2f
                val col = Color(0xFFE1AA5F)
                val sw = 2.2f * s
                fun ln(x1: Float, y1: Float, x2: Float, y2: Float) =
                    drawLine(col, Offset(gx + x1 * s, cy + y1 * s), Offset(gx + x2 * s, cy + y2 * s), sw)
                when (kind) {
                    0 -> { // ⤨ 섞기
                        ln(0f, -6f, 5f, -6f); ln(5f, -6f, 12f, 6f); ln(12f, 6f, 15f, 6f)
                        ln(0f, 6f, 5f, 6f); ln(5f, 6f, 12f, -6f); ln(12f, -6f, 15f, -6f)
                        for (yy in listOf(-6f, 6f)) drawPath(
                            Path().apply {
                                moveTo(gx + 14f * s, cy + (yy - 4) * s); lineTo(gx + 19f * s, cy + yy * s); lineTo(gx + 14f * s, cy + (yy + 4) * s); close()
                            },
                            col,
                        )
                    }
                    1 -> { // ↻ 전체 반복
                        val r = 6.5f * s
                        val c = Offset(gx + 9f * s, cy)
                        drawArc(col, 70f, 270f, false, topLeft = Offset(c.x - r, c.y - r), size = Size(2 * r, 2 * r), style = Stroke(sw))
                        val t = Math.toRadians(340.0)
                        val px = c.x + r * kotlin.math.cos(t).toFloat()
                        val py = c.y + r * kotlin.math.sin(t).toFloat()
                        val tx = -kotlin.math.sin(t).toFloat()
                        val ty = kotlin.math.cos(t).toFloat()
                        val nx = kotlin.math.cos(t).toFloat()
                        val ny = kotlin.math.sin(t).toFloat()
                        drawPath(
                            Path().apply {
                                moveTo(px + tx * 5f * s, py + ty * 5f * s)
                                lineTo(px + nx * 4f * s, py + ny * 4f * s)
                                lineTo(px - nx * 4f * s, py - ny * 4f * s)
                                close()
                            },
                            col,
                        )
                    }
                    else -> { // →| 한 번만
                        ln(0f, 0f, 13f, 0f)
                        drawPath(
                            Path().apply { moveTo(gx + 12f * s, cy - 5f * s); lineTo(gx + 18f * s, cy); lineTo(gx + 12f * s, cy + 5f * s); close() },
                            col,
                        )
                        ln(19.5f, -6f, 19.5f, 6f)
                    }
                }
                val t0 = gx + iconW + iconGap
                val ws = label.map { paint.measureText(it.toString()) }
                val g = if (label.length > 1) (span - ws.sum()) / (label.length - 1) else 0f
                val fm = paint.fontMetrics
                val baseline = cy - (fm.ascent + fm.descent) / 2f
                var x = t0
                label.forEachIndexed { i, ch ->
                    drawContext.canvas.nativeCanvas.drawText(ch.toString(), x, baseline, paint)
                    x += ws[i] + g
                }
                return@Canvas
            }
            // 글자 — 네 건반 모두 같은 크기·같은 자간, LED 오른쪽 칸(38 ~ 폭-18)의 가운데
            paint.textSize = TOP_KEY_TEXT * s
            paint.color = (if (lit) Color(0xFFE1AA5F) else Color(0xFFBEB8AE)).toArgb()
            val track = TOP_KEY_TEXT * 0.2f * s
            val widths = label.map { paint.measureText(it.toString()) }
            val total = widths.sum() + track * (label.length - 1)
            val left = 38f * s
            val right = size.width - 18f * s
            val fm = paint.fontMetrics
            val baseline = cy - (fm.ascent + fm.descent) / 2f
            var x = left + ((right - left) - total) / 2f
            label.forEachIndexed { i, ch ->
                drawContext.canvas.nativeCanvas.drawText(ch.toString(), x, baseline, paint)
                x += widths[i] + track
            }
        }
    }
}

/** 끊김 기록 창 — 최근 기록을 그대로 보여 준다 (화면을 찍어 보내면 원인을 찾을 수 있다) */
@Composable
private fun LogOverlay(state: UiState, actions: TapeActions) {
    if (!state.logOpen) return
    BackHandler { actions.onHideLog() }
    val scroll = rememberScrollState()
    LaunchedEffect(state.logLines.size) { scroll.scrollTo(scroll.maxValue) }
    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xF00B0B0C))
            .padding(horizontal = 12.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("끊김 기록 · 최근 ${state.logLines.size}줄", color = Palette.amber, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text(
                "닫기",
                color = Palette.text,
                fontSize = 14.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFF2A2B2F))
                    .clickable { actions.onHideLog() }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text("끊겼을 때 이 화면을 찍어 보내 주세요", color = Palette.textFaint, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)) {
            if (state.logLines.isEmpty()) {
                Text("아직 기록이 없어요", color = Palette.textDim, fontSize = 12.sp)
            }
            state.logLines.forEach { line ->
                Text(
                    line,
                    color = if (line.contains("멈춤") || line.contains("무시") || line.contains("새로") || line.contains("렌더러") || line.contains("못"))
                        Color(0xFFFFB866) else Color(0xFFD6D2C8),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 15.sp,
                )
            }
        }
    }
}

@Composable
private fun Modifier.tap(onTap: () -> Unit): Modifier =
    this.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onTap() }

/** 카운터 줄의 작은 버튼(REPEAT·SHUFFLE) — 가운데 LED, 누르면 살짝 어둡게 */
@Composable
private fun LedButton(modifier: Modifier, led: Offset, spot: Spot, lit: Boolean, pxPerUnit: Float, onTap: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Box(
        modifier
            .drawBehind {
                val s = pxPerUnit
                val c = Offset((led.x - spot.x) * s, (led.y - spot.y) * s)
                if (pressed) {
                    drawRoundRect(
                        Color.Black.copy(alpha = 0.35f),
                        topLeft = Offset(c.x - 22f * s, c.y - 19f * s), size = Size(44f * s, 40f * s),
                        cornerRadius = CornerRadius(6f * s),
                    )
                }
                if (lit) {
                    drawCircle(
                        Brush.radialGradient(listOf(Palette.amber.copy(alpha = 0.6f), Color.Transparent), center = c, radius = 18f * s),
                        radius = 18f * s, center = c,
                    )
                }
                drawRoundRect(Color(0xFF0A0A0A), topLeft = Offset(c.x - 7f * s, c.y - 7f * s), size = Size(14f * s, 14f * s), cornerRadius = CornerRadius(3f * s))
                drawRoundRect(
                    if (lit) Color(0xFFFFAA46) else Color(0xFF46281A),
                    topLeft = Offset(c.x - 5f * s, c.y - 5f * s), size = Size(10f * s, 10f * s), cornerRadius = CornerRadius(2f * s),
                )
                if (lit) {
                    drawRoundRect(Color(0xFFFFE1AA), topLeft = Offset(c.x - 2.5f * s, c.y - 3.5f * s), size = Size(4f * s, 2.5f * s), cornerRadius = CornerRadius(1f * s))
                }
            }
            .clickable(interactionSource = source, indication = null) { onTap() },
    )
}

/** 사진 속 작은 버튼(RESET) — 누르면 어둡게 */
@Composable
private fun PressKey(modifier: Modifier, radiusUnits: Float, pxPerUnit: Float, onTap: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Box(
        modifier
            .drawBehind {
                if (pressed) drawRoundRect(Color.Black.copy(alpha = 0.4f), cornerRadius = CornerRadius(radiusUnits * pxPerUnit))
            }
            .clickable(interactionSource = source, indication = null) { onTap() },
    )
}

/** 랙 머리의 금속 판 — 카세트 바탕과 같은 브러시드 금속 + 안쪽 홈 테두리 + 양쪽 나사 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.metalPlate(images: DeckImages, even: Boolean = false) {
    // even: 펼친 가로 — 양끝이 검지 않은 고른 금속 결, 맨 위 밝은 선 없이
    val img = if (even) images.metalEven else images.metal
    val w = size.width
    val th = img.height * w / img.width
    // 판 밖으로 넘쳐 그려지지 않게 판 안만
    clipRect(0f, 0f, size.width, size.height) {
        var y = 0f
        var flip = false
        while (y < size.height) {
            withTransform({ if (flip) scale(1f, -1f, pivot = Offset(w / 2, y + th / 2)) }) {
                drawImage(img, dstOffset = IntOffset(0, y.roundToInt()), dstSize = IntSize(w.roundToInt(), th.roundToInt() + 1), filterQuality = FilterQuality.High)
            }
            y += th
            flip = !flip
        }
    }
    drawRect(Color.Black.copy(alpha = 0.15f))
    // 윗모서리 빛 (접은 화면의 끌어 올리는 랙 모서리)
    if (!even) drawLine(Color(0xFF78736C), Offset(0f, 0.5f), Offset(w, 0.5f), 1.dp.toPx())
    // 안쪽 홈 테두리 (위아래 여백 같게)
    val inset = 6.dp.toPx()
    val side = 4.dp.toPx()
    drawRoundRect(
        Color(0xFF0A0A0A), topLeft = Offset(side, inset), size = Size(w - 2 * side, size.height - 2 * inset),
        cornerRadius = CornerRadius(8.dp.toPx()), style = Stroke(2.dp.toPx()),
    )
    drawRoundRect(
        Color(0xFF5F5C56), topLeft = Offset(side + 1.5.dp.toPx(), inset + 1.5.dp.toPx()),
        size = Size(w - 2 * side - 3.dp.toPx(), size.height - 2 * inset - 3.dp.toPx()),
        cornerRadius = CornerRadius(7.dp.toPx()), style = Stroke(1.dp.toPx()),
    )
    // 양쪽 나사
    val cy = size.height / 2
    val r = 6.dp.toPx()
    for (sx in listOf(16.dp.toPx(), w - 16.dp.toPx())) {
        val c = Offset(sx, cy)
        drawCircle(Color(0xFF28282A), radius = r, center = c)
        drawCircle(Color(0xFF6E6C68), radius = r, center = c, style = Stroke(1.dp.toPx()))
        val k = r * 0.66f
        drawLine(Color(0xFF0F0F0F), Offset(c.x - k, c.y), Offset(c.x + k, c.y), 2.dp.toPx())
        drawLine(Color(0xFF0F0F0F), Offset(c.x, c.y - k), Offset(c.x, c.y + k), 2.dp.toPx())
    }
}

// ------------------------------------------------------------------ 아래에서 올리는 랙

/**
 * 접은 화면·펼친 세로 화면의 랙. 닫혀 있을 때는 손잡이(46dp)만 아래에 보이고,
 * 위로 밀거나 누르면 올라오고, 아래로 내리거나 바깥·뒤로가기를 누르면 들어간다.
 */
@Composable
private fun BottomRack(state: UiState, actions: TapeActions, peek: Dp, images: DeckImages) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val sheetH = maxHeight * 0.8f
        val travel = with(density) { (sheetH - peek).toPx() }
        val offset = remember { Animatable(if (state.listOpen) 0f else travel) }
        val scope = rememberCoroutineScope()

        LaunchedEffect(state.listOpen, travel) {
            offset.animateTo(if (state.listOpen) 0f else travel, tween(280))
        }
        BackHandler(enabled = state.listOpen) { actions.onToggleList() }

        val open = 1f - (offset.value / travel).coerceIn(0f, 1f)
        if (open > 0.01f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.5f * open))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        if (state.listOpen) actions.onToggleList()
                    },
            )
        }

        val drag = rememberDraggableState { d ->
            scope.launch { offset.snapTo((offset.value + d).coerceIn(0f, travel)) }
        }
        fun settle(velocity: Float) {
            val wantOpen = if (abs(velocity) > 900f) velocity < 0f else offset.value < travel / 2f
            if (wantOpen != state.listOpen) {
                actions.onToggleList()
            } else {
                scope.launch { offset.animateTo(if (wantOpen) 0f else travel, tween(220)) }
            }
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(sheetH)
                .offset { IntOffset(0, offset.value.roundToInt()) }
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFF26231F), Color(0xFF15120E)))),
        ) {
            // 금속 판 (손잡이 대신) — 판 전체를 밀어 올리고 내리거나 눌러서 열고 닫는다
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(peek)
                    .drawBehind { metalPlate(images) }
                    .draggable(drag, Orientation.Vertical, onDragStopped = { v -> settle(v) })
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        actions.onToggleList()
                    },
                contentAlignment = Alignment.Center,
            ) {
                // "▼ 내 테이프 · 44 [전체] [A] [B]…" — 판 가운데 (위아래 여백 같게)
                RackTabs(state, actions, arrow = if (state.listOpen) "▼" else "▲", onTitle = { actions.onToggleList() })
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Brush.horizontalGradient(listOf(Color.Transparent, Palette.amberDeep.copy(alpha = 0.5f), Color.Transparent))),
            )
            RackPanel(state, actions, Modifier.weight(1f).padding(8.dp), showTabs = false)
        }
    }
}

// ------------------------------------------------------------------ 플립 숫자판

/** 플립 시계 글꼴 (Roboto Condensed SemiBold 숫자만) */
private var flipTypeface: android.graphics.Typeface? = null

private fun flipFace(ctx: android.content.Context): android.graphics.Typeface =
    flipTypeface ?: (runCatching { androidx.core.content.res.ResourcesCompat.getFont(ctx, R.font.flip_digits) }.getOrNull()
        ?: android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD)).also { flipTypeface = it }

/**
 * 플립 시계 숫자 한 칸 — 숫자가 바뀌면
 *  ① 위쪽 판(옛 숫자 윗반)이 이음매를 축으로 앞으로 꺾여 내려오고
 *  ② 이어서 아래쪽 판(새 숫자 아랫반)이 내려와 탁 붙는다 (살짝 튕김)
 */
@Composable
private fun FlipDigit(ch: Char, pxPerUnit: Float, modifier: Modifier) {
    val ctx = LocalContext.current
    val paint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = flipFace(ctx)
            textAlign = android.graphics.Paint.Align.CENTER
            color = 0xFFDAD8D2.toInt()
        }
    }
    var shown by remember { mutableStateOf(ch) }
    var prev by remember { mutableStateOf(ch) }
    val p = remember { Animatable(1f) }
    LaunchedEffect(ch) {
        if (ch == shown) return@LaunchedEffect
        prev = shown
        shown = ch
        p.snapTo(0f)
        p.animateTo(1f, tween(320, easing = LinearEasing))
    }
    val t = p.value
    val density = LocalDensity.current.density

    Box(modifier) {
        // 뒤판: 위는 새 숫자, 아래는 (넘어가는 동안) 옛 숫자
        FlipHalf(shown, top = true, shade = 0f, paint = paint)
        FlipHalf(if (t < 1f) prev else shown, top = false, shade = 0f, paint = paint)
        if (t < 0.5f) {
            // ① 위쪽 판이 앞으로 꺾여 내려온다 (0° → -90°)
            val a = (t / 0.5f).let { it * it }
            FlipHalf(
                prev, top = true, shade = 0.55f * a, paint = paint,
                modifier = Modifier.graphicsLayer {
                    transformOrigin = TransformOrigin(0.5f, FLIP_SEAM)
                    rotationX = -90f * a
                    cameraDistance = 14f * density
                },
            )
        } else if (t < 1f) {
            // ② 아래쪽 판이 내려와 붙는다 (90° → 0°, 살짝 지나쳤다 돌아옴)
            val q = (t - 0.5f) / 0.5f
            val c1 = 1.9f
            val back = 1f + (c1 + 1f) * (q - 1f) * (q - 1f) * (q - 1f) + c1 * (q - 1f) * (q - 1f)
            val angle = 90f * (1f - back)
            FlipHalf(
                shown, top = false, shade = 0.5f * (angle / 90f).coerceIn(0f, 1f), paint = paint,
                modifier = Modifier.graphicsLayer {
                    transformOrigin = TransformOrigin(0.5f, FLIP_SEAM)
                    rotationX = angle
                    cameraDistance = 14f * density
                },
            )
        }
        // 이음매와 위아래 그늘
        Canvas(Modifier.fillMaxSize()) {
            val y = size.height * FLIP_SEAM
            drawLine(Color.Black.copy(alpha = 0.75f), Offset(0f, y), Offset(size.width, y), 1.6f * pxPerUnit)
            drawRect(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.30f), 0.22f to Color.Transparent,
                    0.78f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.35f),
                ),
            )
        }
    }
}

/** 숫자판 반쪽 — 판 바탕 + 숫자를 이음매 위(또는 아래)만 그린다 */
@Composable
private fun FlipHalf(ch: Char, top: Boolean, shade: Float, paint: android.graphics.Paint, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxSize()) {
        val seam = size.height * FLIP_SEAM
        val y0 = if (top) 0f else seam
        val y1 = if (top) seam else size.height
        clipRect(0f, y0, size.width, y1) {
            drawRoundRect(
                Brush.verticalGradient(
                    if (top) listOf(Color(0xFF242423), Color(0xFF1C1C1B)) else listOf(Color(0xFF161615), Color(0xFF1B1B1A)),
                    startY = y0, endY = y1,
                ),
                topLeft = Offset(0f, y0),
                size = Size(size.width, y1 - y0),
                cornerRadius = CornerRadius(size.width * 0.06f),
            )
            paint.textSize = size.height * 1.0f
            val bounds = android.graphics.Rect()
            paint.getTextBounds("0", 0, 1, bounds)
            val baseline = seam + bounds.height() / 2f
            drawContext.canvas.nativeCanvas.drawText(ch.toString(), size.width / 2f, baseline, paint)
            if (shade > 0f) drawRect(Color.Black.copy(alpha = shade), Offset(0f, y0), Size(size.width, y1 - y0))
        }
    }
}
