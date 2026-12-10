package com.hsh.mytape

import android.content.Context
import android.content.MutableContextWrapper
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.TimeZone

/**
 * 재생기(웹뷰)와 화면 상태를 앱 전체에 하나 둔다 — 폴드를 열고 닫아 화면이 새로 만들어져도 노래가 이어진다.
 *
 * 재생에 관한 판단·상태는 전부 Rust 데크 두뇌([Brain])가 한다.
 * 여기는 사건을 Rust 에 알리고, Rust 가 돌려준 할 일(장착·재생·멈춤·알림·폴링·전체 화면 …)을 그대로 할 뿐이다.
 * Kotlin 이 들고 있는 것은 랙(저장)·검색 결과·검색어 같은 화면 쪽 것뿐.
 */
class TapeController private constructor(private val app: Context) {

    /** 화면이 할 일 (권한·음성·창 모양은 화면이 있어야 한다) */
    interface Host {
        fun askMic()
        fun askNotificationPermission()
        fun goBackground()
        fun applyFullScreen(on: Boolean)
        /** 화면 돌리기 — true 면 폰을 기울이는 대로 (폰의 자동 회전이 꺼져 있어도), false 면 세로 고정 */
        fun applyRotation(allow: Boolean)
    }

    companion object {
        @Volatile
        private var instance: TapeController? = null

        fun get(context: Context): TapeController =
            instance ?: synchronized(this) {
                instance ?: TapeController(context.applicationContext).also { instance = it }
            }

        private const val PREFS = "mytape_screen"
    }

    /** 웹뷰가 쓰는 Context — 붙은 화면으로 갈아 끼우고, 화면이 없을 때는 앱으로 둔다 */
    private val webContext = MutableContextWrapper(app)
    val engine = PlayerEngine(webContext)
    private val store = TapeStore(app)
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())

    /** 회전하지 않는 고정 무대 — 재생기 웹뷰는 여기 올라간다 */
    private val stage = FixedStage(app)
    var stageOk = false
        private set

    var state by mutableStateOf(UiState())
    var query by mutableStateOf("")

    /** id → 테이프 (Rust 는 id 만 안다) */
    private val known = HashMap<String, Tape>()
    private var autoPlayFirst = false
    private var lastQuery = ""
    private var host: Host? = null

    /** ★ 빼기 애니메이션 예약 (곡마다) — 다시 누르면 취소 */
    private val fadeJobs = HashMap<String, List<Runnable>>()

    /**
     * 지금 화면 (null = 아직 모름) — true 앞면(폴드 접은 화면·일반 폰), false 안쪽(폴드 펼친 화면).
     * 안드로이드가 알려 주는 접힘선(FoldingFeature)이 있으면 안쪽이다
     */
    private var screenLong: Boolean? = null

    /** 유튜브 자동재생으로 낯선 영상이 걸린 것을 마지막으로 알린 때 */
    private var foreignAt = 0L

    /** 테이프 감긴 양 — 껐다 켜도 이어지게 가끔 저장 */
    private var savedTape = 0L
    private var savedSide = "A"

    init {
        val saved = store.load()
        saved.forEach { known[it.id] = it }
        val last = saved.firstOrNull { it.id == store.lastTapeId() }
            ?: store.lastTape()?.also { known[it.id] = it }
            ?: saved.firstOrNull()
        val offsetMin = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60000
        val bg = prefs.getBoolean("bg", true)
        PlaybackService.keepOnExit = bg
        val rep = prefs.getBoolean("repeat", false)
        // 재생 방식 — 예전 '셔플 켬' 설정이 있으면 이어받는다
        val mode = prefs.getString("mode", null) ?: if (prefs.getBoolean("shuffle", false)) "S" else "A"
        val shuf = mode == "S"
        savedTape = prefs.getLong("tape_ms", 0L)
        savedSide = prefs.getString("side", "A") ?: "A"
        run(Brain.send(
            "init", offsetMin.toString(), if (prefs.getBoolean("full", false)) "1" else "0",
            if (bg) "1" else "0", if (rep) "1" else "0", if (shuf) "1" else "0",
            savedTape.toString(), savedSide, if (prefs.getBoolean("remain", false)) "1" else "0",
            mode,
        ))
        last?.let { Brain.send("select", it.id) }
        state = UiState(
            rack = saved, tape = last, fullScreen = Brain.last.fullScreen, bgPlay = bg, repeatOne = rep, shuffle = shuf, mode = shufMode(mode),
            tapeMs = Brain.last.tapeMs, sideB = Brain.last.sideB,
            remain = Brain.last.remain, shownMs = Brain.last.shownMs,
        )
        if (!NativeEngine.available) {
            state = state.copy(message = "판단 엔진(.so)을 불러오지 못했어요: ${NativeEngine.loadError}")
        }

        engine.onUpdate = onUpdate@{ u ->
            // 재생기에 내가 꽂지 않은 영상이 걸렸다 (유튜브 자동재생) — Rust 가 재생 방식대로 되돌린다
            val mine = engine.currentTapeId
            val now = System.currentTimeMillis()
            if (mine != null && u.videoId.isNotEmpty() && u.videoId != mine && !u.ad) {
                if (now - foreignAt > 4000) {
                    foreignAt = now
                    DebugLog.add("낯선 영상 ${u.videoId} (내 곡 $mine)")
                    run(Brain.send("foreign", u.videoId))
                }
                return@onUpdate
            }
            run(Brain.send(
                "poll", u.positionMs.toString(), u.durationMs.toString(),
                b(u.playing), b(u.hasVideo), b(u.ad),
            ))
        }
        engine.onResults = { list -> onSearchResults(list) }
        engine.onEnded = { run(Brain.send("ended")) }
        engine.onPageStarted = { Brain.send("page") }
        engine.onRendererGone = {
            // 죽은 웹뷰는 무대에서 내리고, 다음에 화면이 붙을 때 새 웹뷰로 다시 올린다
            stage.release()
            stageOk = false
            run(Brain.send("renderer"))
            host?.let { if (it is MainActivity) mountStage() }
        }
        engine.onError = { msg -> state = state.copy(message = msg, searching = false) }
        MediaControls.onCommand = { cmd -> main.post { run(Brain.send("media", cmd, rackIds())) } }
    }

    private fun b(v: Boolean) = if (v) "1" else "0"

    /** 재생 방식 글자 — 알 수 없는 값이면 전체 반복 */
    private fun shufMode(m: String) = if (m == "S" || m == "O") m else "A"
    /** 지금 보고 있는 탭의 곡들 (전체면 내 테이프 전부) — 다음 곡·랜덤·반복은 이 안에서 */
    private fun shelf() = Tapes.filter(state.rack, state.tab)
    private fun rackIds() = shelf().joinToString(",") { it.id }

    /** 새로 꽂히는 곡의 글자 — 보고 있는 탭, 전체면 A */
    private fun newSide() = state.tab.ifEmpty { "A" }

    // ------------------------------------------------------------------ 화면 붙이기·떼기

    fun attach(activity: MainActivity) {
        host = activity
        webContext.baseContext = activity
        mountStage()
        // 무대에 올라갔으면 웹뷰는 앱에 붙여 둔다 (화면이 사라져도 상관없게)
        if (stageOk) webContext.baseContext = app
        MediaControls.onCommand = { cmd -> main.post { run(Brain.send("media", cmd, rackIds())) } }
        activity.applyFullScreen(Brain.last.fullScreen)
        // 새 화면이 붙었다 — 이미 아는 화면(앞면/안쪽)이면 그 저장값을 다시 건다
        applyPortraitLock(null)
    }

    private fun mountStage() {
        if (stageOk) return
        val player = engine.playerWeb ?: engine.createPlayerWeb()
        val search = engine.searchWeb ?: engine.createSearchWeb()
        stageOk = stage.mount(listOf(player, search))
    }

    // ------------------------------------------------------------------ 시뮬레이션 (자동 빌드의 가상 폰에서)

    private var simOn = false
    private var simLast = ""

    /** 가상 폰에서 곡 하나를 자동으로 틀고, 기록을 logcat 에 흘린다 */
    fun simPlay(id: String) {
        simOn = true
        DebugLog.add("SIM 시작 $id (무대=${if (stageOk) "고정" else "화면 뒤"})")
        actions.onPick(Tape(id, "SIM $id", "SIM", 0))
        main.postDelayed(simTick, 1000)
    }

    private val simTick = object : Runnable {
        override fun run() {
            if (!simOn) return
            val s = Brain.last
            val u = engine.lastState()
            DebugLog.add(
                "SIM 상태 pos=${u.positionMs / 1000}s 재생=${b(u.playing)} 듣는중=${b(s.want)} 영상=${b(u.hasVideo)} " +
                    "광고=${b(u.ad)} 음소거=${b(u.muted)} 무대=${if (stageOk) "고정" else "화면"}",
            )
            // Rust 쪽 기록까지 새 줄만 logcat 으로
            val lines = DebugLog.snapshot()
            val from = if (simLast.isEmpty()) 0 else (lines.indexOfLast { it == simLast } + 1).coerceAtLeast(0)
            for (i in from until lines.size) android.util.Log.i("MyTapeLog", lines[i])
            if (lines.isNotEmpty()) simLast = lines.last()
            main.postDelayed(this, 1000)
        }
    }

    /** 화면이 사라질 때 — 재생기는 그대로 두고 화면만 뗀다 */
    fun detach(activity: MainActivity, finishing: Boolean) {
        if (host === activity) {
            host = null
            webContext.baseContext = app
        }
        if (finishing && !Brain.last.want && !Brain.last.playing && stageOk) {
            stage.release()
            stageOk = false
        }
        DebugLog.add(if (finishing) "화면 닫힘 (앱 끝)" else "화면 다시 만들기")
        // 정말로 앱을 닫는데 듣고 있지도 않을 때만 재생기를 정리한다
        if (finishing && !Brain.last.want && !Brain.last.playing) {
            engine.release()
            Brain.send("unload")
        }
    }

    fun onScreenHidden() = run(Brain.send("hidden"))

    fun onScreenShown() = run(Brain.send("shown"))

    /** 앱 화면을 떠났다 — 백그라운드 재생이 꺼져 있으면 Rust 가 멈추라고 한다 */
    fun onScreenLeft() = run(Brain.send("left"))

    // ------------------------------------------------------------------ 화면 버튼 → Rust

    val actions = TapeActions(
        onQuery = { query = it },
        onSearch = { if (query.isNotBlank()) startSearch(query, autoPlayFirst = false) },
        onMic = { host?.askMic() },
        onPick = { tape ->
            val queue = when {
                state.results.any { it.id == tape.id } -> state.results
                state.rack.any { it.id == tape.id } -> shelf().ifEmpty { state.rack }
                else -> listOf(tape)
            }
            queue.forEach { known[it.id] = it }
            known[tape.id] = tape
            run(Brain.send("play", tape.id, queue.joinToString(",") { it.id }))
        },
        onMove = { id, to ->
            val rack = Tapes.move(state.rack, state.tab, id, to)
            store.save(rack)
            state = state.copy(rack = rack)
            // 지금 듣는 곡이 내 테이프에 있으면 앞뒤 곡도 이 순서로
            run(Brain.send("queue", shelf().joinToString(",") { it.id }))
        },
        onStar = { tape ->
            known[tape.id] = tape
            val inRack = state.rack.any { it.id == tape.id } && tape.id !in state.fading
            if (inRack) {
                // ★ 빼기: 별은 바로 ☆, 0.5초 동안 색이 빠진 뒤 줄이 접히며 빠진다
                state = state.copy(fading = state.fading + tape.id)
                val collapse = Runnable { state = state.copy(collapsing = state.collapsing + tape.id) }
                val drop = Runnable {
                    fadeJobs.remove(tape.id)
                    val rack = Tapes.remove(state.rack, tape.id)
                    store.save(rack)
                    state = state.copy(
                        rack = rack,
                        fading = state.fading - tape.id,
                        collapsing = state.collapsing - tape.id,
                        tab = if (state.tab.isNotEmpty() && state.tab !in Tapes.sides(rack)) "" else state.tab,
                    )
                }
                fadeJobs[tape.id] = listOf(collapse, drop)
                main.postDelayed(collapse, 500)
                main.postDelayed(drop, 820)
                DebugLog.add("★ 내 테이프에서 뺌: ${tape.title.take(30)}")
            } else if (tape.id in state.fading) {
                // 빠지는 중에 다시 누르면 되살린다
                state = state.copy(fading = state.fading - tape.id, collapsing = state.collapsing - tape.id)
                fadeJobs.remove(tape.id)?.forEach { main.removeCallbacks(it) }
            } else {
                val rack = Tapes.put(state.rack, tape.copy(side = newSide()))
                store.save(rack)
                state = state.copy(rack = rack)
                DebugLog.add("☆ 내 테이프(${newSide()})에 꽂음: ${tape.title.take(30)}")
            }
        },
        onTab = { t ->
            state = state.copy(tab = t, listOpen = true)
        },
        onSide = { tape, side ->
            known[tape.id] = tape
            val inRack = state.rack.any { it.id == tape.id }
            val rack = if (inRack) Tapes.setSide(state.rack, tape.id, side) else Tapes.put(state.rack, tape.copy(side = side))
            store.save(rack)
            state = state.copy(
                rack = rack,
                tab = if (state.tab.isNotEmpty() && state.tab !in Tapes.sides(rack)) "" else state.tab,
            )
            DebugLog.add("플레이리스트 $side: ${tape.title.take(30)}")
        },
        onRemove = { tape ->
            val rack = Tapes.remove(state.rack, tape.id)
            store.save(rack)
            state = state.copy(rack = rack)
        },
        onToggle = { run(Brain.send("toggle", rackIds())) },
        onRew = { run(Brain.send("rew")) },
        onPrev = { run(Brain.send("prev")) },
        onNext = { run(Brain.send("next")) },
        onFf = { run(Brain.send("ff")) },
        onStop = { run(Brain.send("stop")) },
        onReset = { run(Brain.send("reset")) },
        onRepeat = { run(Brain.send("repeat")) },
        onCounter = { run(Brain.send("remain")) },
        onPortraitLock = { togglePortraitLock() },
        onRefresh = { run(emptyList()) },
        onShuffle = { run(Brain.send("mode")) },
        onToggleList = { state = state.copy(listOpen = !state.listOpen) },
        onClearMessage = { state = state.copy(message = null) },
        // BACKGROUND 건반 = 백그라운드 재생 켜고 끄기 (홈으로 보내는 버튼이 아님)
        onBackground = { run(Brain.send("bgplay")) },
        onFullScreen = { run(Brain.send("fullscreen")) },
        onShowLog = { state = state.copy(logOpen = true, logLines = DebugLog.snapshot()) },
        onHideLog = { state = state.copy(logOpen = false) },
    )

    // ------------------------------------------------------------------ Rust 가 시킨 일 하기

    private fun run(todo: List<Pair<String, String>>) {
        for ((action, value) in todo) {
            when (action) {
                "LOAD" -> load(value)
                "JS" -> if (value == "play") engine.resume() else engine.pause()
                "SEEK" -> engine.seekBy(value.toIntOrNull() ?: 0)
                "SEEKTO" -> engine.seekTo(value.toIntOrNull() ?: 0)
                "SERVICE" -> state.tape?.let { PlaybackService.send(app, it.title, it.channel, value == "1") }
                "POLL" -> if (value == "1") engine.startPolling() else engine.stopPolling()
                "MIC" -> host?.askMic()
                "NOTIF" -> host?.askNotificationPermission()
                "MSG" -> state = state.copy(message = value)
                "RACK" -> state = state.copy(listOpen = value == "1")
                "FULLSCREEN" -> {
                    val on = value == "1"
                    prefs.edit().putBoolean("full", on).apply()
                    host?.applyFullScreen(on)
                }
                "BACKGROUND" -> host?.goBackground()
                "REPEAT" -> prefs.edit().putBoolean("repeat", value == "1").apply()
                "REMAIN" -> prefs.edit().putBoolean("remain", value == "1").apply()
                "MODE" -> prefs.edit().putString("mode", value).apply()
                "CUE" -> load(value, play = false)
                "DUR" -> {
                    // 곡 길이를 알았다 — 내 테이프·검색 결과에 적어 둔다
                    val id = value.substringBefore('\t')
                    val sec = value.substringAfter('\t').toIntOrNull() ?: 0
                    if (sec > 0) {
                        known[id]?.let { known[id] = it.copy(durationSec = sec) }
                        val rack = Tapes.setLength(state.rack, id, sec)
                        if (rack != state.rack) store.save(rack)
                        state = state.copy(
                            rack = rack,
                            results = Tapes.setLength(state.results, id, sec),
                            tape = state.tape?.let { if (it.id == id) it.copy(durationSec = sec) else it },
                        )
                    }
                }
                "SHUFFLE" -> prefs.edit().putBoolean("shuffle", value == "1").apply()
                "MODE" -> Unit // 위 "MODE" 에서 이미 저장한다
                "BGPLAY" -> {
                    val on = value == "1"
                    prefs.edit().putBoolean("bg", on).apply()
                    PlaybackService.keepOnExit = on
                }
            }
        }
        val s = Brain.last
        state = state.copy(
            playing = s.playing,
            loading = s.loading,
            positionMs = s.counterMs,
            durationMs = s.durationMs,
            fullScreen = s.fullScreen,
            bgPlay = s.bgPlay,
            repeatOne = s.repeat,
            shuffle = s.shuffle,
            tapeMs = s.tapeMs,
            sideB = s.sideB,
            remain = s.remain,
            shownMs = s.shownMs,
            mode = s.mode,
        )
        // 재생 방식 건반 글자 — Rust 상태가 늘 셋 중 하나다
        state = state.copy(shuffle = s.mode == "S")
        val side = if (s.sideB) "B" else "A"
        if (side != savedSide || kotlin.math.abs(s.tapeMs - savedTape) >= 10_000) {
            savedTape = s.tapeMs
            savedSide = side
            prefs.edit().putLong("tape_ms", s.tapeMs).putString("side", side).apply()
        }
    }

    /**
     * Rust 가 고른 테이프를 장착하고 재생기에 싣는다.
     * 듣기만 해서는 내 테이프에 꽂지 않는다 — 내 테이프는 ☆ 를 눌러 소장한 곡만.
     */
    private fun load(id: String, play: Boolean = true) {
        val tape = known[id] ?: state.rack.firstOrNull { it.id == id } ?: state.results.firstOrNull { it.id == id } ?: return
        store.rememberLast(tape)
        state = state.copy(tape = tape, listOpen = false, message = null)
        engine.play(tape, autoPlay = play)
        if (!play) return
        // 곡이 바뀌면 알림 제목도 바꾼다 (장착은 늘 '듣는 중')
        PlaybackService.send(app, tape.title, tape.channel, true)
    }

    // ------------------------------------------------------------------ 화면 돌리기 (PORTRAIT LOCK)

    /**
     * 폴드 앞면/안쪽 — 안드로이드가 접힘선(FoldingFeature)으로 알려 준다 (앱 켜기·접기·펴기마다).
     * 세로 고정 여부는 화면마다 따로 저장해 둔 값을 그대로 쓴다.
     *  · 앞면(접은 화면·일반 폰): 처음엔 고정
     *  · 안쪽(펼친 화면): 처음엔 돌아감
     */
    fun onFoldScreen(inner: Boolean) {
        val front = !inner
        val changed = front != screenLong
        screenLong = front
        applyPortraitLock(if (changed) "접힘선 ${if (inner) "있음" else "없음"}" else null)
    }

    private fun lockKey(long: Boolean) = if (long) "plock_front" else "plock_inner"

    private fun applyPortraitLock(why: String?) {
        val long = screenLong ?: return
        val locked = prefs.getBoolean(lockKey(long), long)
        state = state.copy(portraitLock = locked)
        host?.applyRotation(!locked)
        if (why != null) {
            DebugLog.add("$why · ${if (long) "앞면" else "안쪽"} · 저장값 ${if (locked) "세로 고정" else "회전"} → 적용")
        }
    }

    private fun togglePortraitLock() {
        val long = screenLong ?: return
        val now = !prefs.getBoolean(lockKey(long), long)
        prefs.edit().putBoolean(lockKey(long), now).apply()
        applyPortraitLock("PORTRAIT LOCK 누름")
    }

    // ------------------------------------------------------------------ 검색

    /** 마이크로 듣기 시작 — 노래가 나오고 있으면 Rust 가 잠깐 멈추라고 한다 */
    fun listenStart() = run(Brain.send("listen"))

    /** 듣기 끝 — 못 알아들었으면 Rust 가 멈췄던 노래를 다시 틀라고 한다 */
    fun listenEnd(found: Boolean) = run(Brain.send("listen_end", if (found) "1" else "0"))

    fun voiceText(text: String) {
        listenEnd(found = true)
        query = text
        startSearch(text, autoPlayFirst = true)
    }

    fun setListening(listening: Boolean) {
        state = state.copy(listening = listening)
    }

    fun showMessage(msg: String) {
        state = state.copy(message = msg, listening = false)
    }

    private fun startSearch(text: String, autoPlayFirst: Boolean) {
        if (text.isBlank()) return
        this.autoPlayFirst = autoPlayFirst
        // Rust 판단 엔진이 시키는 말("틀어줘·재생해줘")을 떼고 검색어만 남긴다
        val refined = Smart.refine(text)
        lastQuery = refined
        DebugLog.add("검색: $refined")
        state = state.copy(searching = true, message = null, results = emptyList(), listOpen = !autoPlayFirst)
        engine.search(refined)
    }

    private fun onSearchResults(list: List<Tape>) {
        // 후보를 Rust 엔진이 점수 매겨 가장 알맞은 원곡을 맨 앞에 둔다
        val ordered = Smart.reorder(list, lastQuery)
        ordered.forEach { known[it.id] = it }
        state = state.copy(searching = false, results = ordered)
        run(Brain.send(
            "results", if (autoPlayFirst) "1" else "0", ordered.size.toString(),
            ordered.firstOrNull()?.id ?: "", ordered.joinToString(",") { it.id },
        ))
    }
}
