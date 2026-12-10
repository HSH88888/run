package com.hsh.mytape

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 카운터·테이프 감김·목록 차례·저장 형식 — 화면 없이 확인한다. */
class TapesTest {

    @Test fun counterFormatsMinutesAndSeconds() {
        assertEquals("00:00", Tapes.counter(0))
        assertEquals("00:07", Tapes.counter(7_400))
        assertEquals("01:24", Tapes.counter(84_000))
        assertEquals("09:59", Tapes.counter(599_000))
        assertEquals("00:00", Tapes.counter(-5_000))
        // 99분을 넘으면 99:59에서 멈춘다 (카운터 창이 네 자리)
        assertEquals("99:59", Tapes.counter(100 * 60 * 1000))
    }

    @Test fun lengthLooksLikeAClock() {
        assertEquals("", Tapes.length(0))
        assertEquals("3:05", Tapes.length(185))
        assertEquals("25:00", Tapes.length(1500))
        assertEquals("1:02:30", Tapes.length(3750))
    }

    @Test fun moveReordersAllOrOnlyInsideTab() {
        fun t(id: String, side: String) = Tape(id, id, "", 0, side = side)
        val rack = listOf(t("a", "A"), t("b", "B"), t("c", "A"), t("d", "B"), t("e", "A"))
        // 전체: e 를 맨 위로
        assertEquals("eabcd", Tapes.move(rack, "", "e", 0).joinToString("") { it.id })
        // A 탭: e 를 A 곡들 중 맨 위로 — B 곡(b, d)의 자리는 그대로
        assertEquals("ebadc", Tapes.move(rack, "A", "e", 0).joinToString("") { it.id })
        // 없는 곡은 그대로
        assertEquals(rack, Tapes.move(rack, "", "zz", 0))
    }

    @Test fun progressIsClamped() {
        assertEquals(0f, Tapes.progress(0, 1000), 0.001f)
        assertEquals(0.5f, Tapes.progress(500, 1000), 0.001f)
        assertEquals(1f, Tapes.progress(1500, 1000), 0.001f)
        assertEquals(0f, Tapes.progress(500, 0), 0.001f)
        assertEquals(0f, Tapes.progress(-100, 1000), 0.001f)
    }

    @Test fun spoolRadiiFollowSquareRootOfArea() {
        val (l0, r0) = Tapes.spoolRadii(0f, 10f, 20f)
        assertEquals(20f, l0, 0.01f)   // 처음엔 왼쪽에 테이프가 다 감겨 있다
        assertEquals(10f, r0, 0.01f)
        val (l1, r1) = Tapes.spoolRadii(1f, 10f, 20f)
        assertEquals(10f, l1, 0.01f)
        assertEquals(20f, r1, 0.01f)
        val (l, r) = Tapes.spoolRadii(0.5f, 10f, 20f)
        assertEquals(17.07f, l, 0.05f)  // 10 + 10*√0.5
        assertEquals(17.07f, r, 0.05f)
    }

    @Test fun nextWrapsAround() {
        val a = Tape("aaaaaaaaaaa", "A")
        val b = Tape("bbbbbbbbbbb", "B")
        val c = Tape("ccccccccccc", "C")
        val list = listOf(a, b, c)
        assertEquals(b, Tapes.next(list, a.id))
        assertEquals(c, Tapes.next(list, b.id))
        assertEquals(a, Tapes.next(list, c.id))   // 끝에서 처음으로 (되감김)
        assertEquals(a, Tapes.next(list, "모르는-id"))
        assertEquals(a, Tapes.next(listOf(a), a.id))
        assertNull(Tapes.next(emptyList(), a.id))
    }

    @Test fun putMovesTapeToFrontWithoutDuplicates() {
        val a = Tape("aaaaaaaaaaa", "A")
        val b = Tape("bbbbbbbbbbb", "B")
        var rack = Tapes.put(emptyList(), a)
        rack = Tapes.put(rack, b)
        assertEquals(listOf(b, a), rack)
        rack = Tapes.put(rack, a)                 // 다시 들으면 맨 앞으로 (중복 없이)
        assertEquals(listOf(a, b), rack)
        assertEquals(1, rack.count { it.id == a.id })
    }

    @Test fun putKeepsRackBounded() {
        var rack = emptyList<Tape>()
        for (i in 0 until 70) rack = Tapes.put(rack, Tape("id%011d".format(i), "곡 $i"), max = 60)
        assertEquals(60, rack.size)
        assertEquals("곡 69", rack.first().title)
    }

    @Test fun removeDropsOnlyThatTape() {
        val a = Tape("aaaaaaaaaaa", "A")
        val b = Tape("bbbbbbbbbbb", "B")
        assertEquals(listOf(b), Tapes.remove(listOf(a, b), a.id))
    }

    @Test fun encodeDecodeRoundTrip() {
        val list = listOf(
            Tape("dQw4w9WgXcQ", "Never Gonna Give You Up"),
            Tape("abcdefghijk", "탭\t과 줄\n바꿈 \\ 도 그대로"),
        )
        val back = Tapes.decode(Tapes.encode(list))
        assertEquals(list, back)
    }

    @Test fun decodeIgnoresBrokenLines() {
        val raw = "dQw4w9WgXcQ\t제목\n깨진줄\nabcdefghijk\t제목2\t채널"
        val list = Tapes.decode(raw)
        assertEquals(2, list.size)
        assertEquals("dQw4w9WgXcQ", list[0].id)
        assertEquals("채널", list[1].channel)
        assertTrue(Tapes.decode(null).isEmpty())
        assertTrue(Tapes.decode("").isEmpty())
    }

    @Test fun labelCodeStaysWithinOurOwnNames() {
        val codes = (0..7).map { Tapes.labelCode(it) }
        assertTrue(codes.all { it.startsWith("MT-") })
    }
}
