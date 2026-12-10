package com.hsh.mytape

import android.content.Context
import java.util.Locale

/**
 * 내 테이프 랙에 꽂힌 한 장 — 유튜브 영상 한 곡.
 * [durationSec]·[short] 는 Rust 판단 엔진이 '지금 들을 만한 곡'을 고르는 데 쓴다.
 */
data class Tape(
    val id: String,
    val title: String,
    val channel: String = "",
    val durationSec: Int = 0,
    val short: Boolean = false,
    /** 플레이리스트 글자 A~G (카세트 A면 표시처럼 한 곡에 하나) */
    val side: String = "A",
)

/**
 * 화면 없이 확인할 수 있는 계산들 (카운터·테이프 감김·목록 차례·저장 형식).
 * 여러 개를 섞지 않고 여기에 모아 두면 시험에서 그대로 부를 수 있다.
 */
object Tapes {

    /** 카운터 글자 — "MM:SS" (99분 59초에서 멈춤) */
    fun counter(ms: Long): String {
        val safe = if (ms < 0) 0L else ms
        // 카운터 창은 네 자리 — 99분 59초에서 멈춘다
        val total = (safe / 1000).coerceAtMost(99L * 60L + 59L)
        val mm = total / 60
        val ss = total % 60
        return two(mm) + ":" + two(ss)
    }

    fun two(v: Long): String = if (v < 10) "0$v" else v.toString()

    /** 재생 위치 비율 (0~1). 길이를 모르면 0 */
    fun progress(positionMs: Long, durationMs: Long): Float {
        if (durationMs <= 0L || positionMs <= 0L) return 0f
        return (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }

    /**
     * 테이프 감김 반지름 두 개 (왼쪽 릴, 오른쪽 릴).
     * 테이프는 한쪽에서 풀려 다른 쪽에 감기므로 면적이 일정하다 → 반지름은 √ 비율로 줄고 는다.
     */
    fun spoolRadii(p: Float, rMin: Float, rMax: Float): Pair<Float, Float> {
        val t = p.coerceIn(0f, 1f)
        val left = rMin + (rMax - rMin) * kotlin.math.sqrt(1f - t)
        val right = rMin + (rMax - rMin) * kotlin.math.sqrt(t)
        return left to right
    }

    /** 곡 길이 — 3:05, 25:00, 1:02:30 (모르면 빈칸) */
    fun length(sec: Int): String {
        if (sec <= 0) return ""
        val h = sec / 3600
        val m = sec % 3600 / 60
        val s = sec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }

    /** 곡 길이를 알게 되면 목록에 적어 둔다 */
    fun setLength(list: List<Tape>, id: String, sec: Int): List<Tape> =
        list.map { if (it.id == id) it.copy(durationSec = sec) else it }

    /** 라벨 오른쪽에 찍히는 테이프 종류 (우리 것 — 다른 회사 상표를 쓰지 않는다) */
    fun labelCode(index: Int): String = when (index.mod(4)) {
        0 -> "MT-90"
        1 -> "MT-60"
        2 -> "MT-90"
        else -> "MT-120"
    }

    /** 다음 곡 — 목록 끝이면 처음으로 (카세트가 되감겨 다시 도는 것처럼) */
    fun next(list: List<Tape>, currentId: String?): Tape? {
        if (list.isEmpty()) return null
        if (list.size == 1) return list.first()
        val i = list.indexOfFirst { it.id == currentId }
        if (i < 0) return list.first()
        return list[(i + 1) % list.size]
    }

    fun indexOf(list: List<Tape>, id: String?): Int = list.indexOfFirst { it.id == id }

    /** 랙 맨 앞에 꽂기 — 같은 영상은 하나만, 최대 [max] 장 */
    fun put(list: List<Tape>, tape: Tape, max: Int = 200): List<Tape> {
        // 이미 꽂혀 있던 곡이면 원래 글자(플레이리스트)를 지킨다
        val old = list.firstOrNull { it.id == tape.id }
        val t = if (old != null) tape.copy(side = old.side) else tape
        val rest = list.filterNot { it.id == tape.id }
        return (listOf(t) + rest).take(max)
    }

    /**
     * 내 테이프 순서 바꾸기 — [tab] 으로 거른 목록에서 [id] 를 [to] 번째로 옮긴다.
     * 탭을 보고 있으면 그 탭 곡들끼리만 자리를 바꾸고, 다른 곡들의 자리는 그대로 둔다.
     */
    fun move(list: List<Tape>, tab: String, id: String, to: Int): List<Tape> {
        val shown = filter(list, tab).toMutableList()
        val from = shown.indexOfFirst { it.id == id }
        if (from < 0) return list
        val t = shown.removeAt(from)
        shown.add(to.coerceIn(0, shown.size), t)
        if (tab.isEmpty()) return shown
        val next = shown.iterator()
        return list.map { if (it.side == tab) next.next() else it }
    }

    /** 곡의 플레이리스트 글자 바꾸기 (자리는 그대로) */
    fun setSide(list: List<Tape>, id: String, side: String): List<Tape> =
        list.map { if (it.id == id) it.copy(side = side) else it }

    /** 쓰고 있는 글자들 (A~G 순서) */
    fun sides(list: List<Tape>): List<String> = list.map { it.side }.distinct().sorted()

    /** 탭으로 거르기 — "" 이면 전체 */
    fun filter(list: List<Tape>, tab: String): List<Tape> =
        if (tab.isEmpty()) list else list.filter { it.side == tab }

    val LETTERS = listOf("A", "B", "C", "D", "E", "F", "G")

    fun remove(list: List<Tape>, id: String): List<Tape> = list.filterNot { it.id == id }

    // ---------------------------------------------------------------- 저장 형식
    // SharedPreferences 에는 한 줄에 한 장, 칸은 탭으로 나눈다. 탭·줄바꿈·역슬래시만 피한다.

    fun encode(list: List<Tape>): String = list.joinToString("\n") { t ->
        escape(t.id) + "\t" + escape(t.title) + "\t" + escape(t.channel) +
            "\t" + t.durationSec + "\t" + (if (t.short) "1" else "0") + "\t" + t.side
    }

    fun decode(raw: String?): List<Tape> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = ArrayList<Tape>()
        for (line in raw.split("\n")) {
            if (line.isBlank()) continue
            val parts = line.split("\t")
            if (parts.size < 2) continue
            val id = unescape(parts[0])
            if (id.isEmpty()) continue
            val duration = if (parts.size > 3) parts[3].toIntOrNull() ?: 0 else 0
            val short = parts.size > 4 && parts[4] == "1"
            val side = parts.getOrNull(5)?.takeIf { it in LETTERS } ?: "A"
            out.add(
                Tape(
                    id = id,
                    title = unescape(parts[1]),
                    channel = if (parts.size > 2) unescape(parts[2]) else "",
                    durationSec = duration,
                    short = short,
                    side = side,
                )
            )
        }
        return out
    }

    private fun escape(s: String): String =
        s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")

    private fun unescape(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    't' -> { sb.append('\t'); i += 2 }
                    'n' -> { sb.append('\n'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    else -> { sb.append(c); i++ }
                }
            } else {
                sb.append(c); i++
            }
        }
        return sb.toString()
    }
}

/** 랙 저장소 — 폰 안 SharedPreferences 에만 둔다 (계정·서버 없음) */
class TapeStore(context: Context) {
    private val prefs = context.getSharedPreferences("mytape", Context.MODE_PRIVATE)

    fun load(): List<Tape> = Tapes.decode(prefs.getString(KEY, null))

    fun save(list: List<Tape>) {
        prefs.edit().putString(KEY, Tapes.encode(list)).apply()
    }

    fun lastTapeId(): String? = prefs.getString(KEY_LAST, null)

    /** 마지막에 듣던 곡 — 내 테이프(★)에 없어도 다시 켤 때 데크에 걸어 둔다 */
    fun rememberLast(tape: Tape) {
        prefs.edit().putString(KEY_LAST, tape.id).putString(KEY_LAST_TAPE, Tapes.encode(listOf(tape))).apply()
    }

    fun lastTape(): Tape? = Tapes.decode(prefs.getString(KEY_LAST_TAPE, null)).firstOrNull()

    private companion object {
        const val KEY = "rack"
        const val KEY_LAST = "last"
        const val KEY_LAST_TAPE = "last_tape"
    }
}
