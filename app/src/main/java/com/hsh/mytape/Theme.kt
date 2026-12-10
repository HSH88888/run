package com.hsh.mytape

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * MyTape 의 색과 글자.
 *
 * 검정 브러시드 메탈 · 따뜻한 오렌지 백라이트 — downloads/cassette-player-mockup.png 의 색을 그대로 옮겼다.
 * 다른 회사 상표(소니·워크맨·삼성·유튜브 로고)는 쓰지 않고 MYTAPE 이름만 쓴다.
 */
object Palette {
    // 바탕·패널 (브러시드 메탈)
    val bgTop = Color(0xFF1A1B1E)
    val bgBottom = Color(0xFF0B0C0E)
    val panelTop = Color(0xFF2A2C31)
    val panelBottom = Color(0xFF1A1B1F)
    val panelEdge = Color(0xFF3A3D43)
    val panelInner = Color(0xFF111214)

    // 키(물리 버튼)
    val keyTop = Color(0xFF34373D)
    val keyBottom = Color(0xFF141518)
    val keyEdge = Color(0xFF45484F)
    val keyPressedTop = Color(0xFF202226)
    val keyPressedBottom = Color(0xFF0E0F11)

    // 불빛
    val amber = Color(0xFFF0A03C)
    val amberHot = Color(0xFFFFC063)
    val amberDeep = Color(0xFFD87A1E)
    val led = Color(0xFFFF9A2E)

    // 카세트
    val shell = Color(0xFF26211B)
    val shellEdge = Color(0xFF6D5C42)
    val labelCream = Color(0xFFDCCCAC)
    val labelCreamDark = Color(0xFFC9B994)
    val ink = Color(0xFF3B3327)
    val inkSoft = Color(0xFF6A5E48)
    val tapeBrown = Color(0xFF3E2C1B)
    val reelHub = Color(0xFFE6DCC6)

    // 글자
    val text = Color(0xFFE6E0D4)
    val textDim = Color(0xFF9C958A)
    val textFaint = Color(0xFF6B665E)

    /** 카세트 라벨의 손글씨 (나눔손글씨 펜, OFL) */
    val hand = FontFamily(Font(R.font.nanum_pen, FontWeight.Normal))
}

/** CAPS 라벨용 — 좁고 또렷한 글자 */
val capsStyle = TextStyle(
    fontSize = 9.sp,
    letterSpacing = 2.sp,
    color = Palette.textDim,
)

@Composable
fun MyTapeTheme(content: @Composable () -> Unit) {
    val dark = darkColorScheme(
        background = Palette.bgBottom,
        surface = Palette.panelTop,
        primary = Palette.amber,
        onPrimary = Color(0xFF20160A),
        onBackground = Palette.text,
        onSurface = Palette.text,
    )
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme() || true) dark else dark,
        typography = Typography(
            bodyLarge = TextStyle(fontSize = 15.sp, color = Palette.text),
            bodyMedium = TextStyle(fontSize = 13.sp, color = Palette.text),
        ),
        content = content,
    )
}
