package com.hsh.mytape

/**
 * Rust 데크 두뇌(libmytape.so 의 deck)와 이야기하는 곳.
 *
 * 사건 한 줄(`이름\t값…\t지금ms`)을 보내면 할 일 여러 줄(`할일\t값`)과 마지막 `STATE` 한 줄이 온다.
 * 재생에 관한 판단(듣는 중인지·곡 끝이 진짜인지·다음 곡·카운터·잠금·폴링·전체 화면)은 전부 Rust 가 한다.
 */
object Brain {

    /** Rust 가 알려 준 지금 상태 */
    data class State(
        val counterMs: Long = 0,
        val durationMs: Long = 0,
        val playing: Boolean = false,
        val want: Boolean = false,
        val loading: Boolean = false,
        val fullScreen: Boolean = false,
        val currentId: String = "",
        val loaded: Boolean = false,
        /** 백그라운드 재생 켜짐 (앱을 나가도 계속) */
        val bgPlay: Boolean = true,
        /** 한 곡 반복 */
        val repeat: Boolean = false,
        /** 랜덤 */
        val shuffle: Boolean = false,
        /** 지금 면에서 감긴 양 (0 ~ 60분) */
        val tapeMs: Long = 0,
        /** B면인지 */
        val sideB: Boolean = false,
        /** 숫자판에 남은 시간을 보이는지 */
        val remain: Boolean = false,
        /** 숫자판에 보일 시간 (지난 시간 또는 남은 시간) */
        val shownMs: Long = 0,
        /** 재생 방식 — S 셔플, A 전체 반복, O 한 번만(ONE WAY) */
        val mode: String = "A",
    )

    @Volatile
    var last = State()
        private set

    /** 사건을 보내고 (할일, 값) 목록을 받는다. .so 가 없으면 빈 목록 */
    fun send(name: String, vararg args: String): List<Pair<String, String>> {
        if (!NativeEngine.available) return emptyList()
        val line = buildString {
            append(name)
            for (a in args) append('\t').append(a.replace('\t', ' ').replace('\n', ' '))
            append('\t').append(System.currentTimeMillis())
        }
        val reply = try {
            NativeEngine.deck(line)
        } catch (t: Throwable) {
            return emptyList()
        }
        val out = ArrayList<Pair<String, String>>()
        for (raw in reply.split('\n')) {
            if (raw.isEmpty()) continue
            val tab = raw.indexOf('\t')
            val action = if (tab < 0) raw else raw.substring(0, tab)
            val value = if (tab < 0) "" else raw.substring(tab + 1)
            if (action == "STATE") last = parseState(value) else out.add(action to value)
        }
        return out
    }

    /** Rust 가 고른 화면 배치 */
    data class Plan(
        val mode: String,
        val side: Boolean,
        val photoW: Float,
        val bands: List<Pair<Float, Float>>,
        /** 화면 돌리기 허락 (길쭉한 폰 화면이면 false — 세로 고정) */
        val rotate: Boolean = true,
    )

    private val FULL = listOf(0f to 1672f)
    private val STACK = listOf(24f to 268f, 290f to 1142f, 1168f to 1482f)

    /** Rust 가 판단한 화면 종류 — true 면 길쭉한 화면(폰·폴드 앞면), false 면 넓은 화면(폴드 안쪽·태블릿) */
    fun screenLong(widthDp: Int, heightDp: Int): Boolean =
        screenLong(send("layout", widthDp.toString(), heightDp.toString()), widthDp.toFloat(), heightDp.toFloat())

    private fun screenLong(reply: List<Pair<String, String>>, w: Float, h: Float): Boolean =
        reply.firstOrNull { it.first == "KIND" }?.second?.let { it == "long" }
            ?: (maxOf(w, h) / minOf(w, h).coerceAtLeast(1f) > 1.6f)

    /** 화면 폭·높이(dp)에 맞는 배치 — Rust 판단 엔진. .so 가 없으면(컴퓨터 시험) 같은 규칙의 단순판 */
    fun layout(widthDp: Float, heightDp: Float): Plan {
        val reply = send("layout", widthDp.toInt().toString(), heightDp.toInt().toString())
        val rotate = !screenLong(reply, widthDp, heightDp)
        val v = reply.firstOrNull { it.first == "LAYOUT" }?.second
        if (v != null) {
            val p = v.split('\t')
            val bands = p.getOrNull(3)?.split(';')?.mapNotNull { seg ->
                val ab = seg.split('-')
                val a = ab.getOrNull(0)?.toFloatOrNull()
                val b = ab.getOrNull(1)?.toFloatOrNull()
                if (a != null && b != null && b > a) a to b else null
            }.orEmpty()
            if (bands.isNotEmpty()) {
                return Plan(p[0], p.getOrNull(1) == "1", p.getOrNull(2)?.toFloatOrNull() ?: widthDp, bands, rotate)
            }
        }
        val wide = widthDp >= 560f
        return when {
            wide && widthDp > heightDp -> Plan("side", true, heightDp * 941f / 1672f, FULL, rotate)
            wide -> Plan("stack", false, widthDp, STACK, rotate)
            else -> Plan("full", false, widthDp, FULL, rotate)
        }
    }

    private fun parseState(v: String): State {
        val p = v.split('\t')
        fun l(i: Int) = p.getOrNull(i)?.toLongOrNull() ?: 0L
        fun b(i: Int) = p.getOrNull(i) == "1"
        return State(
            counterMs = l(0), durationMs = l(1), playing = b(2), want = b(3),
            loading = b(4), fullScreen = b(5), currentId = p.getOrNull(6) ?: "", loaded = b(7),
            bgPlay = p.getOrNull(8)?.let { it == "1" } ?: true,
            repeat = b(9),
            shuffle = b(10),
            tapeMs = l(11),
            sideB = p.getOrNull(12) == "B",
            remain = b(13),
            shownMs = p.getOrNull(14)?.toLongOrNull() ?: l(0),
            mode = p.getOrNull(15)?.takeIf { it == "S" || it == "A" || it == "O" } ?: "A",
        )
    }
}
