package com.hsh.mytape

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** 재생 엔진이 화면에 알려 주는 것 */
data class PlayUpdate(
    val title: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playing: Boolean = false,
    val hasVideo: Boolean = false,
    val ad: Boolean = false,
    val muted: Boolean = false,
    /** 재생기에 지금 걸린 영상 id (유튜브가 자동재생으로 다른 영상을 틀었는지 보려고) */
    val videoId: String = "",
)

/**
 * 유튜브를 부리는 부분.
 *
 * 화면에는 보이지 않는 작은 WebView 두 개를 쓴다 —
 *  · playerWeb : 지금 테이프(영상)를 트는 곳. 앱이 뒤로 가도 소리가 나야 해서 살아 있어야 한다.
 *  · searchWeb : 검색 결과를 받아 오는 곳.
 * 유튜브 광고는 player.js 가 감지해 그 자리에서 건너뛴다(음소거 + 끝으로 + 16배속).
 */
class PlayerEngine(private val context: Context) {

    var playerWeb: WebView? = null
        private set
    var searchWeb: WebView? = null
        private set

    var onUpdate: ((PlayUpdate) -> Unit)? = null
    var onResults: ((List<Tape>) -> Unit)? = null
    var onEnded: (() -> Unit)? = null
    var onError: ((String) -> Unit)? = null
    var onPageStarted: (() -> Unit)? = null
    var onRendererGone: (() -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())
    private var polling = false
    private var currentId: String? = null
    private var lastUpdate = PlayUpdate()
    private var loadedAt = 0L
    private var autoplay = false
    private var searchToken = 0

    val currentTapeId: String? get() = currentId

    fun lastState(): PlayUpdate = lastUpdate

    // ------------------------------------------------------------------ 생성

    @SuppressLint("SetJavaScriptEnabled")
    private fun baseWeb(): WebView {
        // 화면이 꺼지거나 홈으로 나가도 웹뷰가 '보이는 중'이라고 여기게 한다 —
        // 안 그러면 크롬 엔진이 숨은 페이지의 소리를 멈춰 백그라운드 재생이 끊긴다
        val web = object : WebView(context) {
            override fun onWindowVisibilityChanged(visibility: Int) {
                super.onWindowVisibilityChanged(android.view.View.VISIBLE)
            }
        }
        web.setBackgroundColor(0x00000000)
        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.loadsImagesAutomatically = true
        s.javaScriptCanOpenWindowsAutomatically = false
        s.setSupportMultipleWindows(false)
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        // '웹뷰(wv)' 표시를 빼서 유튜브가 일반 브라우저로 보게 한다
        val ua = s.userAgentString
            .replace("; wv)", ")")
            .replace(Regex("Version/\\d+(\\.\\d+)* "), "")
        s.userAgentString = ua
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.addJavascriptInterface(Bridge(), "MyTape")
        web.setWebChromeClient(WebChromeClient())
        // 유튜브 스크립트보다 먼저: 화면 가림·전체 화면·화면 방향을 우리가 정한다 (폴드를 펼쳐도 안 끊기게)
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(
                    web, asset("js/early.js"), setOf("https://m.youtube.com", "https://www.youtube.com"),
                )
            } else {
                DebugLog.add("이 폰 웹뷰는 먼저 심기를 못 함 — 페이지 끝에 심음")
            }
        } catch (e: Exception) {
            DebugLog.add("먼저 심기 실패: " + e.message)
        }
        return web
    }

    private fun asset(path: String): String =
        context.assets.open(path).bufferedReader().use { it.readText() }

    /** 렌더러가 죽어도 앱이 꺼지지 않게 하고 기록을 남긴다 */
    private fun rendererGone(which: String, detail: RenderProcessGoneDetail?): Boolean {
        DebugLog.add("$which 렌더러 멈춤 (crash=${detail?.didCrash()})")
        if (which == "재생기") {
            playerWeb = null
            currentId = null
            onRendererGone?.invoke()
        } else {
            searchWeb = null
        }
        return true
    }

    fun createPlayerWeb(): WebView {
        val web = baseWeb().also { playerWeb = it }
        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                DebugLog.add("페이지 시작 " + (url ?: "").take(70))
                if (url?.contains("/watch") == true) {
                    onPageStarted?.invoke()
                    loadedAt = System.currentTimeMillis()
                    lastUpdate = PlayUpdate(playing = autoplay, hasVideo = false)
                    onUpdate?.invoke(lastUpdate)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (url?.contains("/watch") != true) return
                DebugLog.add("페이지 다 뜸")
                injectAsset(view, "js/early.js", null)
                injectAsset(view, "js/player.js") {
                    if (autoplay) view?.evaluateJavascript("window.__mt&&__mt('play');", null)
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url?.toString() ?: return false
                // 유튜브 밖으로 새지 않게 (앱 안의 재생기 하나만 유지)
                return !u.contains("youtube.com")
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    DebugLog.add("유튜브 못 엶: " + error?.description)
                    onError?.invoke("인터넷에서 유튜브를 열지 못했어요")
                }
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean =
                rendererGone("재생기", detail)
        }
        return web
    }

    fun createSearchWeb(): WebView {
        val web = baseWeb().also { searchWeb = it }
        web.settings.javaScriptEnabled = true
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (url?.contains("/results") != true) return
                injectAsset(view, "js/search.js", null)
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url?.toString() ?: return false
                return !u.contains("youtube.com")
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) onError?.invoke("검색을 하지 못했어요 (인터넷 확인)")
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean =
                rendererGone("검색", detail)
        }
        return web
    }

    private fun injectAsset(web: WebView?, path: String, then: (() -> Unit)?) {
        val w = web ?: return
        try {
            val js = context.assets.open(path).bufferedReader().use { it.readText() }
            w.evaluateJavascript(js, null)
            then?.invoke()
        } catch (e: Exception) {
            onError?.invoke("앱 파일을 읽지 못했어요")
        }
    }

    // ------------------------------------------------------------------ 재생

    fun play(tape: Tape, autoPlay: Boolean = true) {
        currentId = tape.id
        autoplay = autoPlay
        loadedAt = System.currentTimeMillis()
        lastUpdate = PlayUpdate(title = tape.title, playing = false, hasVideo = false)
        onUpdate?.invoke(lastUpdate)
        val url = "https://m.youtube.com/watch?v=${tape.id}&playsinline=1"
        playerWeb?.loadUrl(url)
        startPolling()
    }

    // 판단은 Rust 데크 두뇌가 한다 — 여기는 재생기에 그대로 전할 뿐
    fun pause() = cmd("pause")

    fun resume() = cmd("play")

    fun seekBy(seconds: Int) = cmd("seek", seconds.toString())

    fun seekTo(seconds: Int) = cmd("seekTo", seconds.toString())

    private fun cmd(name: String, arg: String? = null) {
        val js = if (arg == null) "window.__mt&&__mt('$name');" else "window.__mt&&__mt('$name',$arg);"
        playerWeb?.evaluateJavascript(js, null)
    }

    // ------------------------------------------------------------------ 검색

    fun search(query: String) {
        val q = URLEncoder.encode(query, "UTF-8")
        searchToken++
        searchWeb?.loadUrl("https://m.youtube.com/results?search_query=$q")
    }

    // ------------------------------------------------------------------ 상태 받기

    fun startPolling() {
        if (polling) return
        polling = true
        handler.postDelayed(poll, 400)
    }

    fun stopPolling() {
        polling = false
        handler.removeCallbacks(poll)
    }

    private val poll = object : Runnable {
        override fun run() {
            if (!polling) return
            playerWeb?.evaluateJavascript("(window.__mtState?window.__mtState():'')") { raw ->
                parseState(raw)
            }
            handler.postDelayed(this, 500)
        }
    }

    private fun parseState(raw: String?) {
        val json = unquote(raw) ?: return
        if (json.isBlank()) return
        try {
            val o = JSONObject(json)
            val v = PlayUpdate(
                title = o.optString("title", lastUpdate.title),
                positionMs = (o.optDouble("t", 0.0) * 1000).toLong(),
                durationMs = (o.optDouble("d", 0.0) * 1000).toLong(),
                playing = !o.optBoolean("paused", true) && o.optBoolean("ok", false),
                hasVideo = o.optBoolean("ok", false),
                ad = o.optBoolean("ad", false),
                muted = o.optBoolean("muted", false),
                videoId = o.optString("id", ""),
            )
            lastUpdate = v
            onUpdate?.invoke(v)
        } catch (e: Exception) {
            // 무시 — 다음 폴링에서 다시 받는다
        }
    }

    /** WebView 가 돌려주는 JS 문자열은 따옴표로 감싸여 온다 → 벗긴다 */
    private fun unquote(raw: String?): String? {
        if (raw == null) return null
        var s = raw.trim()
        if (s.length >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            s = s.substring(1, s.length - 1)
            s = s.replace("\\\"", "\"")
                .replace("\\n", "\n")
                .replace("\\\\", "\\")
                .replace("\\/", "/")
                .replace("\\u003c", "<")
                .replace("\\u003e", ">")
                .replace("\\u0026", "&")
        }
        return s
    }

    private fun parseResults(json: String?) {
        val clean = unquote(json) ?: return
        if (clean.isBlank()) return
        try {
            val arr: JSONArray = JSONArray(clean)
            val out = ArrayList<Tape>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                val title = o.optString("title", "").trim()
                if (id.length < 6 || title.isEmpty()) continue
                out.add(
                    Tape(
                        id = id,
                        title = title,
                        channel = o.optString("channel", "").trim(),
                        durationSec = o.optInt("dur", 0),
                        short = o.optBoolean("short", false),
                    )
                )
            }
            onResults?.invoke(out)
        } catch (e: Exception) {
            onError?.invoke("검색 결과를 읽지 못했어요")
        }
    }

    fun release() {
        stopPolling()
        currentId = null
        playerWeb?.destroy()
        searchWeb?.destroy()
        playerWeb = null
        searchWeb = null
    }

    // ------------------------------------------------------------------ 자바스크립트 → 앱

    inner class Bridge {
        @JavascriptInterface
        fun onSearch(json: String?) = handler.post { parseResults(json) }

        @JavascriptInterface
        fun onEnded() = handler.post { onEnded?.invoke() }

        @JavascriptInterface
        fun log(message: String?) {
            DebugLog.add(message ?: "")
        }

        @JavascriptInterface
        fun onProblem(message: String?) = handler.post {
            onError?.invoke(message?.take(80) ?: "유튜브에서 문제가 생겼어요")
        }

        @JavascriptInterface
        fun onReady() = handler.post {
            if (autoplay) cmd("play")
        }
    }
}
