package com.hsh.mytape

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import androidx.compose.foundation.gestures.scrollBy
import kotlinx.coroutines.launch
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.min

/** 화면이 보여 줄 것 — 재생 엔진이 채운다 */
data class UiState(
    val tape: Tape? = null,
    val playing: Boolean = false,
    val loading: Boolean = false,
    val positionMs: Long = 0L,
    /** 카세트 한 면(60분)에서 감긴 양 — 릴 두께를 정한다 */
    val tapeMs: Long = 0L,
    /** B면 (A면이 다 감기면 뒤집혀 반대로 감긴다) */
    val sideB: Boolean = false,
    /** 숫자판이 남은 시간을 보이는 중 (카운터 불이 꺼진다) */
    val remain: Boolean = false,
    /** 숫자판에 보일 시간 */
    val shownMs: Long = 0L,
    /** PORTRAIT LOCK 불 (지금 화면이 세로 고정) */
    val portraitLock: Boolean = false,
    val durationMs: Long = 0L,
    val searching: Boolean = false,
    val listening: Boolean = false,
    val results: List<Tape> = emptyList(),
    val rack: List<Tape> = emptyList(),
    val listOpen: Boolean = false,
    val message: String? = null,
    /** 상태바·내비게이션 바를 숨긴 전체 화면인지 */
    val fullScreen: Boolean = false,
    /** 백그라운드 재생 켜짐 — BACKGROUND 건반 LED */
    val bgPlay: Boolean = true,
    /** 한 곡 반복 — REPEAT 버튼 LED */
    val repeatOne: Boolean = false,
    /** 랜덤 — SHUFFLE 버튼 LED */
    val shuffle: Boolean = false,
    /** 재생 방식 — S 셔플, A 전체 반복, O 한 번만(ONE WAY) */
    val mode: String = "A",
    /** 끊김 기록 창이 열렸는지 (MADE IN HSH·카운터를 길게 누르면) */
    val logOpen: Boolean = false,
    /** 내 테이프 탭 — "" 이면 전체, 아니면 A~G */
    val tab: String = "",
    /** ★ 를 빼는 중인 곡 — 0.5초 동안 색이 빠진다 */
    val fading: Set<String> = emptySet(),
    /** 색이 다 빠져 줄이 접히는 중인 곡 */
    val collapsing: Set<String> = emptySet(),
    val logLines: List<String> = emptyList(),
)

/** 화면의 버튼들이 하는 일 (미리보기에서는 비워 둔다) */
data class TapeActions(
    val onQuery: (String) -> Unit = {},
    val onSearch: () -> Unit = {},
    val onMic: () -> Unit = {},
    val onPick: (Tape) -> Unit = {},
    val onRemove: (Tape) -> Unit = {},
    val onToggle: () -> Unit = {},
    val onRew: () -> Unit = {},
    val onFf: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onReset: () -> Unit = {},
    val onToggleList: () -> Unit = {},
    /** 안내 글 지우기 (4초 뒤 저절로) */
    val onClearMessage: () -> Unit = {},
    /** 별 — 내 테이프에 꽂기/빼기 */
    val onStar: (Tape) -> Unit = {},
    /** PORTRAIT LOCK 건반 */
    val onPortraitLock: () -> Unit = {},
    /** 화면 배치가 바뀌었다 — Rust 상태(고정 불 등)를 화면에 다시 옮긴다 */
    val onRefresh: () -> Unit = {},
    /** 숫자판을 눌렀다 — 지난 시간 ↔ 남은 시간 */
    val onCounter: () -> Unit = {},
    /** 내 테이프 순서 바꾸기 — (곡 id, 지금 보이는 목록에서 옮길 자리) */
    val onMove: (String, Int) -> Unit = { _, _ -> },
    /** 내 테이프 탭 고르기 ("" = 전체) */
    val onTab: (String) -> Unit = {},
    /** 곡의 플레이리스트 글자 정하기 (A~G) */
    val onSide: (Tape, String) -> Unit = { _, _ -> },
    val onBackground: () -> Unit = {},
    val onPrev: () -> Unit = {},
    val onRepeat: () -> Unit = {},
    val onShuffle: () -> Unit = {},
    val onNext: () -> Unit = {},
    val onFullScreen: () -> Unit = {},
    val onShowLog: () -> Unit = {},
    val onHideLog: () -> Unit = {},
)

/*
 * 화면은 딱 세 가지 일만 한다: 검색(음성/글자) → 테이프 장착 → 재생·제어.
 * 펼친 화면(폭 560dp 이상)은 왼쪽 데크 / 오른쪽 랙, 접은 화면은 데크 한 장.
 */
@Composable
fun MyTapeScreen(state: UiState, actions: TapeActions, query: String, live: Boolean = true, tilt: Tilt3D? = null) {
    // 사용자가 고른 카세트 플레이어 사진을 그대로 화면으로 쓴다 (PhotoDeck.kt)
    PhotoTapeScreen(state, actions, query, live, tilt)
}

@Composable
private fun CompactLayout(state: UiState, actions: TapeActions, query: String, live: Boolean) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        SearchPill(
            query = query,
            searching = state.searching,
            listening = state.listening,
            listOpen = state.listOpen,
            onQuery = actions.onQuery,
            onSearch = actions.onSearch,
            onMic = actions.onMic,
            onToggleList = actions.onToggleList,
        )
        Spacer(Modifier.height(10.dp))
        if (state.listOpen) {
            RackPanel(state, actions, Modifier.weight(1f))
        } else {
            Column(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.Center,
            ) {
                // 데크 높이는 창 비율(1.55:1)에서 정한다 — 세로로 늘어나지 않는다
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val deckH = (maxWidth - 20.dp) / 1.55f + 95.dp
                    DeckCard(state, actions, Modifier.fillMaxWidth().height(minOf(deckH, maxHeight)), live)
                }
                Spacer(Modifier.height(12.dp))
                KeyRow(state, actions, height = 58.dp)
            }
            Spacer(Modifier.height(8.dp))
            FooterLine(state, actions, showRackButton = true)
        }
    }
}

@Composable
private fun WideLayout(state: UiState, actions: TapeActions, query: String, live: Boolean) {
    Row(
        Modifier
            .fillMaxSize()
            .padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val deckH = (maxWidth - 20.dp) / 1.55f + 95.dp
                    DeckCard(state, actions, Modifier.fillMaxWidth().height(minOf(deckH, maxHeight)), live)
                }
                Spacer(Modifier.height(12.dp))
                KeyRow(state, actions, height = 64.dp)
            }
            Spacer(Modifier.height(10.dp))
            FooterLine(state, actions, showRackButton = false)
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            SearchPill(
                query = query,
                searching = state.searching,
                listening = state.listening,
                listOpen = false,
                onQuery = actions.onQuery,
                onSearch = actions.onSearch,
                onMic = actions.onMic,
                onToggleList = actions.onToggleList,
            )
            Spacer(Modifier.height(12.dp))
            RackPanel(state, actions, Modifier.weight(1f))
        }
    }
}

// ------------------------------------------------------------------ 검색

@Composable
private fun SearchPill(
    query: String,
    searching: Boolean,
    listening: Boolean,
    listOpen: Boolean,
    onQuery: (String) -> Unit,
    onSearch: () -> Unit,
    onMic: () -> Unit,
    onToggleList: () -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0xFF1E2025), Color(0xFF131418))))
            .border(1.dp, Brush.verticalGradient(listOf(Color(0xFF3C3F46), Color(0xFF23252A))), shape)
            .padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SearchGlyph(Modifier.size(17.dp), Palette.textDim)
        Spacer(Modifier.width(11.dp))
        BasicTextField(
            value = query,
            onValueChange = onQuery,
            singleLine = true,
            textStyle = TextStyle(color = Palette.text, fontSize = 15.sp),
            cursorBrush = SolidColor(Palette.amber),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = if (searching) "찾는 중…" else "Search music…",
                            color = Palette.textFaint,
                            fontSize = 15.sp,
                        )
                    }
                    inner()
                }
            },
        )
        if (query.isNotEmpty()) {
            Box(
                Modifier
                    .size(26.dp)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        onQuery("")
                    },
                contentAlignment = Alignment.Center,
            ) {
                ClearGlyph(Modifier.size(11.dp), Palette.textFaint)
            }
        }
        if (listOpen) {
            Box(
                Modifier.size(40.dp).clickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null,
                ) { onToggleList() },
                contentAlignment = Alignment.Center,
            ) {
                ChevronGlyph(Modifier.size(14.dp), Palette.amber, up = true)
            }
        }
        Box(
            Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(19.dp))
                .background(
                    if (listening) SolidColor(Palette.amber.copy(alpha = 0.18f))
                    else SolidColor(Color.Transparent)
                )
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onMic() },
            contentAlignment = Alignment.Center,
        ) {
            MicGlyph(Modifier.size(20.dp), if (listening) Palette.amberHot else Palette.textDim)
        }
    }
}

@Composable
private fun SearchGlyph(modifier: Modifier, color: Color) {
    Box(modifier.drawBehind {
        val sw = 1.9.dp.toPx()
        drawCircle(color, radius = size.minDimension * 0.32f, center = Offset(size.width * 0.42f, size.height * 0.42f), style = Stroke(sw))
        drawLine(
            color,
            Offset(size.width * 0.63f, size.height * 0.63f),
            Offset(size.width * 0.92f, size.height * 0.92f),
            strokeWidth = sw, cap = StrokeCap.Round,
        )
    })
}

@Composable
private fun MicGlyph(modifier: Modifier, color: Color) {
    Box(modifier.drawBehind {
        val w = size.width
        val h = size.height
        val sw = 1.9.dp.toPx()
        // 마이크 몸통
        drawRoundRect(
            color,
            topLeft = Offset(w * 0.38f, h * 0.10f),
            size = Size(w * 0.24f, h * 0.46f),
            cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
        )
        // 받침 호
        drawArc(
            color, startAngle = 0f, sweepAngle = 180f, useCenter = false,
            topLeft = Offset(w * 0.24f, h * 0.34f),
            size = Size(w * 0.52f, h * 0.42f),
            style = Stroke(sw, cap = StrokeCap.Round),
        )
        drawLine(color, Offset(w * 0.5f, h * 0.76f), Offset(w * 0.5f, h * 0.92f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.34f, h * 0.92f), Offset(w * 0.66f, h * 0.92f), sw, StrokeCap.Round)
    })
}

@Composable
private fun ClearGlyph(modifier: Modifier, color: Color) {
    Box(modifier.drawBehind {
        val sw = 1.7.dp.toPx()
        drawLine(color, Offset(0f, 0f), Offset(size.width, size.height), sw, StrokeCap.Round)
        drawLine(color, Offset(size.width, 0f), Offset(0f, size.height), sw, StrokeCap.Round)
    })
}

@Composable
private fun ChevronGlyph(modifier: Modifier, color: Color, up: Boolean) {
    Box(modifier.drawBehind {
        val sw = 1.9.dp.toPx()
        val y0 = if (up) size.height * 0.68f else size.height * 0.32f
        val y1 = if (up) size.height * 0.32f else size.height * 0.68f
        drawLine(color, Offset(size.width * 0.1f, y0), Offset(size.width * 0.5f, y1), sw, StrokeCap.Round)
        drawLine(color, Offset(size.width * 0.9f, y0), Offset(size.width * 0.5f, y1), sw, StrokeCap.Round)
    })
}

// ------------------------------------------------------------------ 데크

@Composable
private fun DeckCard(state: UiState, actions: TapeActions, modifier: Modifier, live: Boolean) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Palette.panelTop, Palette.panelBottom)))
            .border(1.dp, Palette.panelEdge.copy(alpha = 0.85f), shape)
            .drawBehind {
                // 패널 위 가장자리 하이라이트
                drawLine(Color.White.copy(alpha = 0.10f), Offset(0f, 1.dp.toPx()), Offset(size.width, 1.dp.toPx()), 1.dp.toPx())
            },
    ) {
        Column(Modifier.fillMaxWidth().padding(10.dp)) {
            TapeWindow(state, Modifier.fillMaxWidth().weight(1f), live)
            Spacer(Modifier.height(9.dp))
            CounterBar(state, actions, Modifier.fillMaxWidth().height(42.dp))
            Spacer(Modifier.height(14.dp))
        }
        // 나사 네 개 (부모 크기에만 맞춘다 — 패널 높이를 늘리지 않게)
        Box(
            Modifier
                .matchParentSize()
                .drawBehind {
                    val r = 4.2.dp.toPx()
                    val inset = 9.dp.toPx()
                    screw(Offset(inset, inset), r, 18f)
                    screw(Offset(size.width - inset, inset), r, -22f)
                    screw(Offset(inset, size.height - inset), r, 62f)
                    screw(Offset(size.width - inset, size.height - inset), r, 8f)
                },
        )
    }
}

/** 투명 창 안의 카세트 — 재생 중이면 릴이 실제로 돈다 */
@Composable
private fun TapeWindow(state: UiState, modifier: Modifier, live: Boolean) {
    val density = LocalDensity.current
    val handPaint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textAlign = android.graphics.Paint.Align.CENTER } }
    val printP = remember { printPaint() }
    val codeP = remember { codePaint() }
    val handTypeface = rememberHandTypeface()

    // 릴 회전 — 화면에 있는 동안만 돈다 (사진을 찍는 시험에서는 멈춘 각도로 그린다)
    var angle by remember { mutableFloatStateOf(0.9f) }
    LaunchedEffect(state.playing, state.tape?.id, live) {
        if (!state.playing || !live) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.1f)
            last = now
            angle += dt * (Math.PI.toFloat() * 2f / 3.4f)
        }
    }

    Box(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF0B0906), Color(0xFF16100A), Color(0xFF0A0806))))
            .border(
                1.dp,
                Brush.verticalGradient(listOf(Color(0xFF6E6049).copy(alpha = 0.55f), Color(0xFF2A241C))),
                RoundedCornerShape(6.dp),
            ),
    ) {
        // 따뜻한 백라이트
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(
                        Brush.radialGradient(
                            listOf(Palette.amber.copy(alpha = 0.46f), Palette.amber.copy(alpha = 0.12f), Color.Transparent),
                            center = Offset(size.width * 0.5f, -size.height * 0.05f),
                            radius = size.height * 0.85f,
                        )
                    )
                    drawRect(
                        Brush.radialGradient(
                            listOf(Palette.amberDeep.copy(alpha = 0.20f), Color.Transparent),
                            center = Offset(size.width * 0.5f, size.height * 1.05f),
                            radius = size.height * 0.8f,
                        )
                    )
                },
        )
        // 백라이트 필라멘트
        Box(
            Modifier
                .fillMaxWidth()
                .height(18.dp)
                .align(Alignment.TopCenter)
                .drawBehind {
                    drawRect(
                        Brush.verticalGradient(
                            listOf(Palette.amberHot.copy(alpha = 0.85f), Palette.amber.copy(alpha = 0.22f), Color.Transparent),
                            startY = 0f, endY = size.height,
                        )
                    )
                },
        )
        BoxWithConstraints(Modifier.fillMaxSize().padding(7.dp), contentAlignment = Alignment.Center) {
            val maxW = with(density) { maxWidth.toPx() }
            val maxH = with(density) { maxHeight.toPx() }
            val cassetteW = min(maxW * 0.99f, maxH * 0.99f * 1.586f)
            val cassetteH = cassetteW / 1.586f
            // 카세트를 창의 위쪽에 살짝 붙여 놓는다 (실제 데크처럼)
            Box(
                Modifier
                    .width(with(density) { cassetteW.toDp() })
                    .height(with(density) { cassetteH.toDp() })
                    .align(Alignment.Center),
            ) {
                androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                    handPaint.typeface = handTypeface
                    drawCassette(
                        title = state.tape?.title ?: "MY TAPE",
                        progress = Tapes.progress(state.positionMs, state.durationMs),
                        angle = angle,
                        handPaint = handPaint,
                        printPaint = printP,
                        codePaint = codeP,
                        side = if (state.tape == null) "A" else "A",
                        code = Tapes.labelCode(state.rack.indexOfFirst { it.id == state.tape?.id }.coerceAtLeast(0)),
                    )
                }
            }
            // 아크릴 유리 반사
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val h = size.height
                val w = size.width
                val p = Path().apply {
                    moveTo(w * 0.02f, h * 0.02f)
                    lineTo(w * 0.55f, h * 0.02f)
                    lineTo(w * 0.20f, h * 0.72f)
                    lineTo(w * 0.02f, h * 0.72f)
                    close()
                }
                drawPath(p, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.055f), Color.Transparent)))
                val p2 = Path().apply {
                    moveTo(w * 0.72f, h * 0.02f)
                    lineTo(w * 0.86f, h * 0.02f)
                    lineTo(w * 0.55f, h * 0.55f)
                    lineTo(w * 0.45f, h * 0.55f)
                    close()
                }
                drawPath(p2, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.04f), Color.Transparent)))
                // 유리 테두리 안쪽 그림자
                drawRect(
                    Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent, Color.Black.copy(alpha = 0.35f))),
                    style = Stroke(3.dp.toPx()),
                )
            }
        }
        if (state.loading) {
            LoadingBar(Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun LoadingBar(modifier: Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(2.dp)
            .padding(horizontal = 24.dp)
            .drawBehind {
                drawRect(Palette.amber.copy(alpha = 0.25f))
            },
    )
}

@Composable
private fun rememberHandTypeface(): android.graphics.Typeface? {
    val context = androidx.compose.ui.platform.LocalContext.current
    return remember {
        try {
            androidx.core.content.res.ResourcesCompat.getFont(context, R.font.nanum_pen)
        } catch (e: Exception) {
            null
        }
    }
}

// ------------------------------------------------------------------ 카운터

@Composable
private fun CounterBar(state: UiState, actions: TapeActions, modifier: Modifier) {
    val shape = RoundedCornerShape(5.dp)
    Row(
        modifier
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0xFF141518), Color(0xFF1B1D21))))
            .border(1.dp, Color(0xFF31343A), shape)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // LED
        Box(
            Modifier
                .size(14.dp)
                .drawBehind {
                    val lit = state.playing || state.loading
                    if (lit) {
                        drawCircle(
                            Brush.radialGradient(
                                listOf(Palette.led.copy(alpha = 0.85f), Palette.led.copy(alpha = 0f)),
                                center = center, radius = size.minDimension * 0.9f,
                            ),
                            radius = size.minDimension * 0.9f,
                        )
                    }
                    drawCircle(
                        if (lit) Palette.amberHot else Color(0xFF4A3A22),
                        radius = size.minDimension * 0.22f,
                        center = center,
                    )
                    if (lit) drawCircle(Color.White.copy(alpha = 0.75f), radius = size.minDimension * 0.07f, center = Offset(center.x - 1.5f, center.y - 1.5f))
                },
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "COUNTER",
            color = Palette.textFaint,
            fontSize = 8.sp,
            letterSpacing = 1.6.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.width(58.dp),
        )
        // 기계식 숫자
        CounterDigits(state.shownMs, Modifier.weight(1f).height(30.dp))
        // 리셋
        Box(
            Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Brush.verticalGradient(listOf(Palette.keyTop, Palette.keyBottom)))
                .border(1.dp, Color(0xFF3E4147), RoundedCornerShape(3.dp))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { actions.onReset() },
        )
        Spacer(Modifier.width(7.dp))
        Text("RESET", color = Palette.textFaint, fontSize = 8.sp, letterSpacing = 1.2.sp)
    }
}

@Composable
private fun CounterDigits(positionMs: Long, modifier: Modifier) {
    val text = Tapes.counter(positionMs)
    val chars = text.toCharArray()
    Box(modifier.drawBehind {
        val h = size.height
        val tileW = h * 0.62f
        val gap = 2.dp.toPx()
        val totalW = tileW * 4 + gap * 3 + h * 0.30f
        var x = (size.width - totalW) / 2f
        val top = h * 0.06f
        val bodyH = h * 0.88f
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = android.graphics.Typeface.create("monospace", android.graphics.Typeface.BOLD)
            textAlign = android.graphics.Paint.Align.CENTER
            textSize = bodyH * 0.80f
        }
        var digitIndex = 0
        for (c in chars) {
            if (c == ':') {
                paint.color = Palette.textDim.toArgbInt()
                drawContext.canvas.nativeCanvas.drawText(":", x + h * 0.15f, top + bodyH * 0.76f, paint)
                x += h * 0.30f
                continue
            }
            drawRoundRect(
                Brush.verticalGradient(listOf(Color(0xFF23262B), Color(0xFF0C0D0F))),
                topLeft = Offset(x, top), size = Size(tileW, bodyH),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            )
            drawRoundRect(
                Color.Black.copy(alpha = 0.6f),
                topLeft = Offset(x, top), size = Size(tileW, bodyH),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                style = Stroke(0.8.dp.toPx()),
            )
            // 숫자 그림자 + 숫자
            paint.color = 0x66000000
            drawContext.canvas.nativeCanvas.drawText(c.toString(), x + tileW / 2f + 0.8f, top + bodyH * 0.76f + 0.8f, paint)
            paint.color = Palette.labelCream.toArgbInt()
            drawContext.canvas.nativeCanvas.drawText(c.toString(), x + tileW / 2f, top + bodyH * 0.76f, paint)
            x += tileW + gap
            digitIndex++
        }
    })
}

private fun Color.toArgbInt(): Int = android.graphics.Color.argb(
    (alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt(),
)

// ------------------------------------------------------------------ 물리 버튼

@Composable
private fun KeyRow(state: UiState, actions: TapeActions, height: Dp) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Key(KeyIcon.REW, "REW", height, false, Palette.textDim, Modifier.weight(1f)) { actions.onRew() }
        Key(KeyIcon.PLAY, "PLAY", height, state.playing, Palette.amberHot, Modifier.weight(1f)) { actions.onToggle() }
        Key(KeyIcon.PAUSE, "PAUSE", height, false, Palette.textDim, Modifier.weight(1f)) { actions.onToggle() }
        Key(KeyIcon.STOP, "STOP", height, false, Palette.textDim, Modifier.weight(1f)) { actions.onStop() }
        Key(KeyIcon.FF, "FF", height, false, Palette.textDim, Modifier.weight(1f)) { actions.onFf() }
    }
}

@Composable
private fun Key(icon: KeyIcon, label: String, height: Dp, lit: Boolean, tint: Color, modifier: Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            label,
            color = if (lit) Palette.amber else Palette.textFaint,
            fontSize = 8.sp,
            letterSpacing = 1.4.sp,
            fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Normal,
        )
        Spacer(Modifier.height(5.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(height)
                .clickable(interactionSource = source, indication = null) { onClick() },
        ) {
            val sink by animateDpAsState(if (pressed) 2.dp else 0.dp, label = "sink")
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(top = sink)
                    .drawBehind {
                        physicalKey(pressed, lit, icon, tint)
                    },
            )
        }
    }
}

// ------------------------------------------------------------------ 아래 줄

@Composable
private fun FooterLine(state: UiState, actions: TapeActions, showRackButton: Boolean) {
    Column {
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(Color.Transparent, Palette.amberDeep.copy(alpha = 0.65f), Color.Transparent),
                    )
                ),
        )
        Spacer(Modifier.height(9.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(13.dp)
                    .drawBehind {
                        drawCircle(Color(0xFF0B0C0D), radius = size.minDimension * 0.5f, center = center)
                        drawCircle(Color(0xFF3A3D43), radius = size.minDimension * 0.5f, center = center, style = Stroke(1.dp.toPx()))
                        drawCircle(Color(0xFF050506), radius = size.minDimension * 0.18f, center = center)
                    },
            )
            Spacer(Modifier.width(7.dp))
            Text("PHONES", color = Palette.textFaint, fontSize = 8.sp, letterSpacing = 1.3.sp)
            Spacer(Modifier.weight(1f))
            val msg = state.message
            Text(
                text = when {
                    msg != null -> msg
                    state.tape == null -> "마이크를 누르고 곡 이름을 말해 보세요"
                    else -> state.tape.channel.ifEmpty { "MYTAPE" }
                },
                color = if (msg != null) Palette.amber else Palette.textFaint,
                fontSize = if (msg != null) 11.sp else 8.sp,
                letterSpacing = if (msg != null) 0.sp else 1.3.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = if (msg == null) TextStyle(letterSpacing = 1.3.sp) else TextStyle(),
            )
            if (showRackButton) {
                Spacer(Modifier.width(10.dp))
                Text(
                    text = if (state.listOpen) "◂ DECK" else "RACK ▸",
                    color = Palette.textDim,
                    fontSize = 9.sp,
                    letterSpacing = 1.6.sp,
                    modifier = Modifier
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                            actions.onToggleList()
                        }
                        .padding(vertical = 6.dp, horizontal = 2.dp),
                )
            }
        }
    }
}

// ------------------------------------------------------------------ 테이프 랙

private val labelColors = listOf(
    Color(0xFFD8CDB2), // 크림
    Color(0xFFA6482C), // 붉은 주황
    Color(0xFFC9C6BC), // 회색
    Color(0xFFD2A02A), // 겨자
    Color(0xFF9E4A3A), // 벽돌
    Color(0xFFD9D2BD), // 크림2
    Color(0xFF7C8A5B), // 세이지
    Color(0xFFE0DAC6), // 흰 크림
    Color(0xFFB9B3A2), // 베이지 그레이
    Color(0xFFC6A98A), // 탄
)

@Composable
internal fun RackPanel(state: UiState, actions: TapeActions, modifier: Modifier, showTabs: Boolean = true) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.verticalGradient(listOf(Color(0xFF2A2117), Color(0xFF171209), Color(0xFF201810)))
            )
            .border(1.dp, Color(0xFF3B3126), shape)
            .drawBehind {
                // 나무 결
                var s = 991L
                fun r(): Float {
                    s = (s * 6364136223846793005L + 1442695040888963407L)
                    return ((s ushr 33).toFloat() / 2147483648f)
                }
                for (i in 0 until 9) {
                    val y = r() * size.height
                    drawLine(
                        Color(0xFF6B5334).copy(alpha = 0.06f + r() * 0.05f),
                        Offset(0f, y), Offset(size.width, y), (1 + r() * 3).dp.toPx(),
                    )
                }
            },
    ) {
        val scroll = rememberScrollState()
        val density = LocalDensity.current
        val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        // 꾹 눌러 옮기기 — 줄 한 칸(테이프 46dp + 선반 9dp)
        val pitch = with(density) { 55.dp.toPx() }
        val drag = remember { RackDrag() }
        val shelfNow by androidx.compose.runtime.rememberUpdatedState(Tapes.filter(state.rack, state.tab))
        // 끌다가 목록 위·아래 끝에 가까이 가면 저절로 넘긴다
        LaunchedEffect(drag.id) {
            if (drag.id == null) return@LaunchedEffect
            val edge = with(density) { 56.dp.toPx() }
            while (drag.id != null) {
                val y = drag.fingerY
                val speed = when {
                    y < drag.viewTop + edge -> -14f * (1f - ((y - drag.viewTop) / edge).coerceIn(0f, 1f))
                    y > drag.viewBottom - edge -> 14f * (1f - ((drag.viewBottom - y) / edge).coerceIn(0f, 1f))
                    else -> 0f
                }
                if (speed != 0f) drag.offset += scroll.scrollBy(speed)
                withFrameNanos { }
            }
        }
        Column(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { c ->
                    val r = c.boundsInRoot()
                    drag.viewTop = r.top
                    drag.viewBottom = r.bottom
                }
                .verticalScroll(scroll)
                .padding(10.dp),
        ) {
            if (state.searching) {
                ShelfLabel("검색 중…")
                Spacer(Modifier.height(8.dp))
            } else if (state.results.isNotEmpty()) {
                ShelfLabel("검색 결과 · TAP TO PLAY")
                Spacer(Modifier.height(7.dp))
                state.results.forEachIndexed { i, t ->
                    val inRack = state.rack.firstOrNull { it.id == t.id }
                    TapeRow(
                        t, i, selected = t.id == state.tape?.id, onTap = { actions.onPick(t) }, onLong = { actions.onRemove(t) },
                        starred = inRack != null && t.id !in state.fading, onStar = { actions.onStar(t) },
                        side = inRack?.side ?: state.tab.ifEmpty { "A" }, sideActive = inRack != null,
                        onSide = { L -> actions.onSide(t, L) },
                    )
                    ShelfBar()
                }
                Spacer(Modifier.height(10.dp))
            }
            if (state.rack.isNotEmpty()) {
                if (showTabs) {
                    RackTabs(state, actions, arrow = null)
                } else {
                    val shown = Tapes.filter(state.rack, state.tab).size
                    ShelfLabel(if (state.tab.isEmpty()) "내 테이프 · ${state.rack.size}" else "내 테이프 ${state.tab} · $shown")
                }
                Spacer(Modifier.height(7.dp))
                val shelf = Tapes.filter(state.rack, state.tab)
                val from = shelf.indexOfFirst { it.id == drag.id }
                val target = if (from < 0) -1 else (from + (drag.offset / pitch).let { kotlin.math.round(it).toInt() }).coerceIn(0, shelf.size - 1)
                shelf.forEachIndexed { i, t ->
                    key(t.id) {
                        val dragging = t.id == drag.id
                        // 끌고 있는 테이프가 지나가면 다른 테이프들이 한 칸씩 비켜 준다
                        val shift = when {
                            from < 0 || dragging -> 0f
                            from < target && i in (from + 1)..target -> -pitch
                            from > target && i in target until from -> pitch
                            else -> 0f
                        }
                        val shiftAnim by animateFloatAsState(
                            shift,
                            if (drag.id == null) androidx.compose.animation.core.snap<Float>() else tween<Float>(160),
                            label = "shift",
                        )
                        val lift by animateFloatAsState(if (dragging) 1f else 0f, tween(if (dragging) 180 else 140), label = "lift")
                        // ★ 를 빼면: 0.5초 동안 색이 빠지고 → 줄이 접히며 아래 줄이 올라온다
                        AnimatedVisibility(
                            visible = t.id !in state.collapsing,
                            enter = EnterTransition.None,
                            exit = shrinkVertically(tween(300)) + fadeOut(tween(300)),
                            modifier = Modifier.zIndex(if (dragging || lift > 0f) 1f else 0f),
                        ) {
                            Column(
                                Modifier
                                    .graphicsLayer {
                                        translationY = when {
                                            dragging -> drag.offset - with(density) { 4.dp.toPx() } * lift
                                            t.id == drag.settleId -> drag.settle.value
                                            else -> shiftAnim
                                        }
                                        val s = 1f + 0.04f * lift
                                        scaleX = s
                                        scaleY = s
                                        shadowElevation = with(density) { 16.dp.toPx() } * lift
                                        this.shape = RoundedCornerShape(4.dp)
                                    }
                                    .drawWithContent {
                                        drawContent()
                                        // 꾹 누르는 동안 손가락 둘레에 주황 고리가 1초 동안 찬다
                                        if (drag.pressId == t.id && drag.press.value > 0.12f) {
                                            val r = 24.dp.toPx()
                                            drawArc(
                                                Palette.amber,
                                                -90f, 360f * drag.press.value, false,
                                                topLeft = Offset(drag.pressAt.x - r, drag.pressAt.y - r),
                                                size = Size(2 * r, 2 * r),
                                                style = Stroke(4.dp.toPx(), cap = StrokeCap.Round),
                                            )
                                        }
                                    }
                                    .onGloballyPositioned { c ->
                                        if (!dragging) drag.rowTops[t.id] = c.positionInRoot().y
                                    }
                                    .pointerInput(t.id) {
                                        reorderGesture(t.id, drag, scope, haptic) { id ->
                                            // 놓은 자리로 — 지금 보이는 목록에서 몇 번째인지
                                            val list = shelfNow
                                            val f = list.indexOfFirst { it.id == id }
                                            if (f >= 0) {
                                                val to = (f + kotlin.math.round(drag.offset / pitch).toInt()).coerceIn(0, list.size - 1)
                                                // 놓은 곳과 새 칸 사이 차이만큼 부드럽게 붙인다
                                                val rest = drag.offset - (to - f) * pitch
                                                drag.settleId = id
                                                scope.launch {
                                                    drag.settle.snapTo(rest)
                                                    drag.settle.animateTo(0f, tween(150))
                                                    drag.settleId = null
                                                }
                                                if (to != f) actions.onMove(id, to)
                                            }
                                        }
                                    },
                            ) {
                                TapeRow(
                                    t, i + 1, selected = t.id == state.tape?.id, onTap = { actions.onPick(t) }, onLong = { actions.onRemove(t) },
                                    starred = t.id !in state.fading, onStar = { actions.onStar(t) },
                                    side = t.side, sideActive = true, onSide = { L -> actions.onSide(t, L) },
                                    fading = t.id in state.fading,
                                )
                                ShelfBar()
                            }
                        }
                    }
                }
            } else if (!state.searching && state.results.isEmpty()) {
                Spacer(Modifier.height(14.dp))
                Text(
                    "아직 꽂힌 테이프가 없어요.\n위에서 검색하거나 마이크에 대고\n곡 이름을 말해 보세요.",
                    color = Palette.textFaint,
                    fontSize = 12.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

/** 테이프 한 장 밑의 나무 선반 턱 */
@Composable
private fun ShelfBar() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(9.dp)
            .padding(horizontal = 2.dp)
            .drawBehind {
                drawRect(
                    Brush.verticalGradient(
                        listOf(Color(0xFF6B5334).copy(alpha = 0.55f), Color(0xFF3A2C1B).copy(alpha = 0.25f), Color.Transparent),
                    ),
                    topLeft = Offset(0f, 0f),
                    size = Size(size.width, size.height * 0.75f),
                )
                drawLine(
                    Color(0xFF9C7B4C).copy(alpha = 0.30f),
                    Offset(0f, 0.5.dp.toPx()), Offset(size.width, 0.5.dp.toPx()), 1.dp.toPx(),
                )
            },
    )
}

@Composable
private fun ShelfLabel(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = Palette.amber.copy(alpha = 0.8f), fontSize = 8.sp, letterSpacing = 1.8.sp)
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .weight(1f)
                .height(1.dp)
                .background(Brush.horizontalGradient(listOf(Palette.amberDeep.copy(alpha = 0.30f), Color.Transparent))),
        )
    }
}

@Composable
private fun TapeRow(
    tape: Tape,
    index: Int,
    selected: Boolean,
    onTap: () -> Unit,
    onLong: () -> Unit,
    starred: Boolean = false,
    onStar: () -> Unit = {},
    side: String = "A",
    sideActive: Boolean = true,
    onSide: (String) -> Unit = {},
    fading: Boolean = false,
) {
    // ★ 를 빼는 중 — 0.5초 동안 라벨 색이 빠진다
    val fade by animateFloatAsState(if (fading) 1f else 0f, tween(500), label = "fade")
    // 라벨 색은 곡마다 정해진 색 — 순서를 바꿔도 그 테이프 색 그대로
    val colorKey = tape.id.hashCode() and 0x7fffffff
    val label = lerp(labelColors[colorKey.mod(labelColors.size)], Color(0xFF2C2925), fade * 0.85f)
    val dark = label.red * 0.299f + label.green * 0.587f + label.blue * 0.114f < 0.55f
    val ink = if (dark) Color(0xFFF2E9D4) else Palette.ink
    Row(
        Modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(
                if (selected) Brush.horizontalGradient(listOf(Color(0xFF3A3226), Color(0xFF221D16)))
                else Brush.verticalGradient(listOf(Color(0xFF1B1A18), Color(0xFF141312)))
            )
            .border(
                // 고른(듣는) 곡 — 잘 보이게 굵고 진한 주황 테두리
                if (selected) 3.dp else 1.dp,
                if (selected) Palette.amber else Color(0xFF0A0A0A),
                RoundedCornerShape(4.dp),
            )
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onTap() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(4.dp))
        Row(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(vertical = 5.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Brush.verticalGradient(listOf(label, label.copy(alpha = 0.86f))))
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 플레이리스트 글자 판 (A~G) — 누르면 고르는 창
            SideBadge(side, sideActive, onSide)
            Spacer(Modifier.width(8.dp))
            Text(
                text = tape.title,
                color = ink,
                fontFamily = Palette.hand,
                fontSize = 17.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(4.dp))
            // 별 — ☆ 누르면 내 테이프에 꽂고, ★ 누르면 뺀다
            StarButton(starred, onStar)
            Spacer(Modifier.width(4.dp))
            // 테이프 종류 판
            Box(
                Modifier
                    .width(46.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(0xFF14120F).copy(alpha = 0.92f)),
                contentAlignment = Alignment.Center,
            ) {
                // 곡 길이 (예전 MT-60 자리) — 모르면 한 번 재생할 때 채워진다
                val len = Tapes.length(tape.durationSec)
                Text(
                    len,
                    color = Palette.labelCream.copy(alpha = 0.92f),
                    fontSize = if (len.length > 5) 8.sp else 10.sp,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(4.dp))
    }
}

/** 줄 왼쪽 글자 판 — 누르면 A~G 고르는 창이 뜬다 */
@Composable
private fun SideBadge(side: String, active: Boolean, onSide: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    Box {
        Box(
            Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color(0xFF2A251E).copy(alpha = 0.9f))
                .border(1.dp, if (open) Palette.amber else Color.Transparent, RoundedCornerShape(3.dp))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { open = true },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                side,
                color = if (open) Color(0xFFF0C478) else Palette.labelCream.copy(alpha = if (active) 1f else 0.55f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        if (open) {
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(with(density) { (-4).dp.roundToPx() }, with(density) { 26.dp.roundToPx() }),
                onDismissRequest = { open = false },
                properties = PopupProperties(focusable = true),
            ) {
                Row(
                    Modifier
                        .shadow(10.dp, RoundedCornerShape(8.dp))
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF1E1B17))
                        .border(1.dp, Palette.amber, RoundedCornerShape(8.dp))
                        .padding(5.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Tapes.LETTERS.forEach { L ->
                        val on = L == side && active
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (on) Palette.amber else Color(0xFF302B25))
                                .clickable {
                                    open = false
                                    onSide(L)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(L, color = if (on) Color(0xFF1E160E) else Color(0xFFE1D2B4), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

/**
 * "▼ 내 테이프 · 44  [전체] [A] [B] …" — 한 줄 전체를 가운데 정렬.
 * 숫자는 내 테이프 전체 곡 수, 글자 탭은 쓰고 있는 것만.
 */
@Composable
internal fun RackTabs(state: UiState, actions: TapeActions, arrow: String?, onTitle: () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            (if (arrow != null) "$arrow  " else "") + "내 테이프 · ${state.rack.size}",
            color = Palette.amber.copy(alpha = 0.9f),
            fontSize = 12.sp,
            letterSpacing = 1.2.sp,
            modifier = Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onTitle() },
        )
        Spacer(Modifier.width(12.dp))
        val letters = Tapes.sides(state.rack)
        (listOf("") + letters).forEach { t ->
            val on = state.tab == t
            Box(
                Modifier
                    .padding(horizontal = 3.dp)
                    .height(24.dp)
                    .widthIn(min = 28.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(if (on) Palette.amber else Color(0xFF221E1A))
                    .border(1.dp, if (on) Palette.amber else Color(0xFF50422F), RoundedCornerShape(5.dp))
                    .clickable { actions.onTab(t) }
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (t.isEmpty()) "전체" else t,
                    color = if (on) Color(0xFF1E160E) else Color(0xFFDCCCAC),
                    fontSize = if (t.isEmpty()) 11.sp else 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

/** 테이프 줄의 별 — 어두운 동그란 받침 위에 ☆(빈 별) / ★(주황, 은은한 빛) */
@Composable
private fun StarButton(starred: Boolean, onStar: () -> Unit) {
    Box(
        Modifier
            .size(30.dp)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onStar() }
            .drawBehind {
                val c = center
                val r = size.minDimension / 2f
                if (starred) {
                    drawCircle(
                        Brush.radialGradient(listOf(Palette.amber.copy(alpha = 0.55f), Color.Transparent), center = c, radius = r * 1.15f),
                        radius = r * 1.15f, center = c,
                    )
                }
                drawCircle(Color(0xFF181511), radius = r * 0.86f, center = c)
                drawCircle(Color(0xFF463C30), radius = r * 0.86f, center = c, style = Stroke(1.dp.toPx()))
                val star = Path().apply {
                    for (k in 0 until 10) {
                        val a = (-Math.PI / 2 + k * Math.PI / 5).toFloat()
                        val rr = if (k % 2 == 0) r * 0.58f else r * 0.26f
                        val x = c.x + rr * kotlin.math.cos(a)
                        val y = c.y + rr * kotlin.math.sin(a)
                        if (k == 0) moveTo(x, y) else lineTo(x, y)
                    }
                    close()
                }
                if (starred) drawPath(star, Color(0xFFFFB040))
                else drawPath(star, Color(0xFFAAA091), style = Stroke(1.4.dp.toPx()))
            },
    )
}

/** 긴 제목 줄이기 (랙·알림에서 쓴다) */
fun shortTitle(title: String, max: Int = 60): String {
    val flat = title.replace(Regex("\\s+"), " ").trim()
    return if (flat.length <= max) flat else flat.substring(0, max - 1) + "…"
}

/** 오늘 날짜 — 확인용 (미리보기에서만 씀) */
fun todayStamp(): String = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(java.util.Date())


// ------------------------------------------------------------------ 내 테이프 순서 바꾸기

/** 꾹 눌러 옮기는 중인 상태 (목록 하나에 하나) */
internal class RackDrag {
    /** 들어 올려 끌고 있는 곡 */
    var id by mutableStateOf<String?>(null)
    /** 처음 자리에서 얼마나 내려갔는지 (px) */
    var offset by mutableFloatStateOf(0f)
    /** 손가락 화면 높이 (끝에서 저절로 넘기기용) */
    var fingerY by mutableFloatStateOf(0f)
    var viewTop = 0f
    var viewBottom = Float.MAX_VALUE
    /** 꾹 누르고 있는 곡과 손가락 자리, 고리 차오름 (0~1) */
    var pressId by mutableStateOf<String?>(null)
    var pressAt by mutableStateOf(Offset.Zero)
    val press = Animatable(0f)
    /** 놓은 뒤 새 칸에 부드럽게 붙는 곡 */
    var settleId by mutableStateOf<String?>(null)
    val settle = Animatable(0f)
    val rowTops = HashMap<String, Float>()
}

/** 꾹 누르기까지 걸리는 시간 */
private const val HOLD_MS = 1000L

/**
 * 한 번 누르면 재생(원래 누르기), 1초 꾹 누르면 테이프가 살짝 튀어나오고 끌어서 자리를 옮긴다.
 * 1초 안에 손가락을 움직이면 목록 넘기기로 보고 그만둔다.
 */
private suspend fun PointerInputScope.reorderGesture(
    id: String,
    drag: RackDrag,
    scope: CoroutineScope,
    haptic: HapticFeedback,
    onDrop: (String) -> Unit,
) {
    val slop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        drag.pressId = id
        drag.pressAt = down.position
        val fill = scope.launch {
            drag.press.snapTo(0f)
            drag.press.animateTo(1f, tween(HOLD_MS.toInt(), easing = LinearEasing))
        }
        val gaveUp: Boolean? = withTimeoutOrNull(HOLD_MS) {
            var stop = false
            while (!stop) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                val c = ev.changes.firstOrNull { it.id == down.id }
                if (c == null || !c.pressed || c.isConsumed || (c.position - down.position).getDistance() > slop) stop = true
            }
            true
        }
        fill.cancel()
        if (gaveUp == true) {
            drag.pressId = null
            scope.launch { drag.press.snapTo(0f) }
            return@awaitEachGesture
        }
        // 1초 — 테이프를 들어 올린다
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        drag.pressId = null
        scope.launch { drag.press.snapTo(0f) }
        val top = drag.rowTops[id] ?: 0f
        var moved = 0f
        drag.offset = 0f
        drag.fingerY = top + down.position.y
        drag.id = id
        try {
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (!c.pressed) {
                    c.consume()
                    break
                }
                val dy = c.positionChange().y
                moved += dy
                drag.offset += dy
                drag.fingerY = top + down.position.y + moved
                c.consume()
            }
        } finally {
            onDrop(id)
            drag.id = null
            drag.offset = 0f
        }
    }
}
