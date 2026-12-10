package com.hsh.mytape

/**
 * 폰 안의 Rust 판단 엔진(libmytape.so) 다리.
 *
 *  · refine : "아이유 좋은날 틀어줘" → "아이유 좋은날"
 *  · pick   : 검색 결과 중 지금 들을 만한 원곡 하나의 자리
 *
 * .so 가 없는 곳(컴퓨터 시험·다른 CPU)에서는 available=false 가 되고 [Smart] 가 대신한다.
 */
object NativeEngine {

    var available: Boolean = false
        private set
    var loadError: String? = null
        private set

    init {
        try {
            System.loadLibrary("mytape")
            available = true
        } catch (t: Throwable) {
            available = false
            loadError = t.javaClass.simpleName
        }
    }

    external fun refine(text: String): String?

    external fun pick(packed: String, query: String?): Int

    external fun version(): Int

    /** 데크 두뇌 — 사건 한 줄을 넘기고 할 일 여러 줄을 받는다 */
    external fun deck(line: String): String

    /** 자이로 상대 기울기 — 기준·지금 쿼터니언(w,x,y,z) → out=[pitch, roll] (도) */
    external fun tilt(ref: FloatArray, cur: FloatArray, out: FloatArray)
}

/**
 * 앱이 실제로 쓰는 입구 — Rust 엔진이 있으면 그 판단을, 없으면 단순한 대신을 쓴다.
 * 검색어 다듬기와 '가장 알맞은 한 곡 고르기'가 여기 한 곳에 모여 있다.
 */
object Smart {

    private val filler = listOf(
        "틀어줘", "틀어", "재생해줘", "재생해", "재생", "플레이", "play", "please",
        "들려줘", "들려", "켜줘", "찾아줘", "검색해줘", "유튜브", "유튜브에서", "좀", "제발",
    )
    private val shell = listOf("노래", "음악", "곡", "동영상", "영상", "music", "song", "video")

    /** 검색어 다듬기 */
    fun refine(input: String): String {
        val text = input.trim()
        if (text.isEmpty()) return text
        if (NativeEngine.available) {
            try {
                val out = NativeEngine.refine(text)
                if (!out.isNullOrBlank()) return out
            } catch (t: Throwable) {
                // .so 가 망가져도 검색은 계속돼야 한다
            }
        }
        return fallbackRefine(text)
    }

    /** 검색 결과에서 가장 알맞은 한 곡. 없으면 null */
    fun best(list: List<Tape>, query: String): Tape? {
        if (list.isEmpty()) return null
        if (NativeEngine.available) {
            try {
                val i = NativeEngine.pick(pack(list), query)
                if (i in list.indices) return list[i]
            } catch (t: Throwable) {
            }
        }
        return list.firstOrNull()
    }

    /** 가장 알맞은 곡을 목록 맨 앞으로 — 말로 시켰을 때 바로 그 곡이 꽂힌다 */
    fun reorder(list: List<Tape>, query: String): List<Tape> {
        val pick = best(list, query) ?: return list
        if (list.firstOrNull()?.id == pick.id) return list
        return listOf(pick) + list.filterNot { it.id == pick.id }
    }

    /** Rust 엔진에 넘길 글자 — 한 줄에 한 후보: 제목 \t 채널 \t 길이(초) \t 쇼츠(0/1) */
    fun pack(list: List<Tape>): String = list.joinToString("\n") { t ->
        val title = t.title.replace('\t', ' ').replace('\n', ' ')
        val channel = t.channel.replace('\t', ' ').replace('\n', ' ')
        "$title\t$channel\t${t.durationSec}\t${if (t.short) 1 else 0}"
    }

    /**
     * .so 가 없을 때의 최소한의 정리 — 따옴표를 떼고 시키는 말만 지운다.
     * (정확한 판단은 Rust 가 한다. 여기서는 검색이 되게만 만든다)
     */
    fun fallbackRefine(input: String): String {
        val cleaned = input
            .replace(Regex("[\"'`“”‘’]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trimEnd('.', ',', '!', '?', '~', '…')
        val tokens = cleaned.split(" ").filter { it.isNotEmpty() }
        val kept = tokens.filter { t ->
            val low = t.lowercase()
            filler.none { low == it }
        }
        if (kept.isEmpty()) return cleaned
        val withoutShell = kept.filter { it.lowercase() !in shell }
        val usable = withoutShell.isNotEmpty() && withoutShell.any { it.length >= 2 }
        return (if (usable) withoutShell else kept).joinToString(" ")
    }
}
