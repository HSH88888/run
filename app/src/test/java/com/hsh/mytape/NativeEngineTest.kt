package com.hsh.mytape

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Rust 판단 엔진을 JNI 로 그대로 부른다 (컴퓨터용 .so).
 * 폰에 싣는 .so 와 같은 C 다리·같은 Rust 코드라, 여기서 통과하면 다리까지 맞는 것이다.
 */
class NativeEngineTest {

    @Test
    fun libraryLoads() {
        assumeTrue("컴퓨터용 .so 가 없어 건너뜀", NativeEngine.available)
        assertTrue(NativeEngine.version() >= 10000)
    }

    @Test
    fun refinesCommandThroughJni() {
        assumeTrue(NativeEngine.available)
        assertEquals("아이유 좋은날", NativeEngine.refine("아이유 좋은날 틀어줘"))
        assertEquals("dynamite", NativeEngine.refine("유튜브에서 play dynamite please"))
    }

    @Test
    fun picksOriginalOverReactionThroughJni() {
        assumeTrue(NativeEngine.available)
        val list = listOf(
            Tape("aaaaaaaaaaa", "좋은날 리액션 (reaction)", "리액션맨", 400),
            Tape("bbbbbbbbbbb", "좋은날 1시간 반복", "루프맨", 3600),
            Tape("ccccccccccc", "IU - 좋은날 Official MV", "1thek", 221),
            Tape("ddddddddddd", "좋은날 #shorts", "숏츠맨", 20, short = true),
        )
        assertEquals(2, NativeEngine.pick(Smart.pack(list), "아이유 좋은날"))
        assertEquals("IU - 좋은날 Official MV", Smart.best(list, "아이유 좋은날")?.title)
        assertEquals("IU - 좋은날 Official MV", Smart.reorder(list, "아이유 좋은날").first().title)
    }

    @Test
    fun fallbackRefineWorksWithoutLibrary() {
        // .so 가 없어도 검색은 된다
        assertEquals("아이유 좋은날", Smart.fallbackRefine("아이유 좋은날 틀어줘"))
        assertEquals("밤편지", Smart.fallbackRefine("\"밤편지\" 들려줘"))
    }
}
