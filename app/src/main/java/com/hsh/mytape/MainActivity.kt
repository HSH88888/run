package com.hsh.mytape

import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * MyTape — 카세트 테이프 모양의 유튜브 오디오 플레이어.
 *
 * 흐름은 하나뿐이다: 검색(마이크/글자) → 테이프 장착 → 재생·제어.
 * 재생기와 재생 상태는 [TapeController] 가 앱 전체에 들고 있고, 이 화면은 붙었다 떨어질 뿐이다 —
 * 폴드를 열고 닫아 화면이 새로 만들어져도 노래가 끊기지 않는다.
 */
class MainActivity : ComponentActivity(), TapeController.Host {

    private lateinit var tapes: TapeController
    private lateinit var voice: VoiceSearch
    /** 자이로 3D — 폰을 켠 자세가 정면 기준 */
    private lateinit var tilt: Tilt3D
    private var permissionAsked = false

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) voice.start() else tapes.showMessage("마이크 권한을 허용해야 말로 검색할 수 있어요")
    }

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val voiceUi = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
        if (!text.isNullOrBlank()) tapes.voiceText(text) else tapes.setListening(false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tapes = TapeController.get(this)
        tapes.attach(this)
        tilt = Tilt3D.attach(this)
        DebugLog.add("화면 만들어짐 (${resources.configuration.screenWidthDp}dp, 무대=${if (tapes.stageOk) "고정" else "화면 뒤"})")
        handleSim(intent)

        voice = VoiceSearch(
            activity = this,
            onText = { text -> tapes.voiceText(text) },
            onState = { listening -> tapes.setListening(listening) },
            onError = { msg -> tapes.showMessage(msg) },
            onPartial = { text -> tapes.query = text },
            onStart = { tapes.listenStart() },
            onNothing = { tapes.listenEnd(found = false) },
        )

        // 폴드 앞면/안쪽 — 접힘선(FoldingFeature)이 보이면 안쪽 화면. 접고 펼 때마다 다시 알려 준다
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                WindowInfoTracker.getOrCreate(this@MainActivity)
                    .windowLayoutInfo(this@MainActivity)
                    .collect { info ->
                        val inner = info.displayFeatures.any { it is FoldingFeature }
                        tapes.onFoldScreen(inner)
                    }
            }
        }

        setContent {
            MyTapeTheme {
                Box(Modifier.fillMaxSize()) {
                    // 재생기는 보통 회전하지 않는 고정 무대(FixedStage)에 있다.
                    // 무대를 못 만드는 폰이면 예전처럼 화면 뒤에 숨겨 둔다
                    if (!tapes.stageOk) Box(Modifier.size(240.dp, 135.dp).alpha(0.01f).align(Alignment.BottomStart)) {
                        AndroidView(
                            factory = { reuse(tapes.engine.playerWeb) ?: tapes.engine.createPlayerWeb() },
                            modifier = Modifier.size(240.dp, 135.dp),
                        )
                        AndroidView(
                            factory = { reuse(tapes.engine.searchWeb) ?: tapes.engine.createSearchWeb() },
                            modifier = Modifier.size(240.dp, 135.dp),
                        )
                    }
                    MyTapeScreen(tapes.state, tapes.actions, tapes.query, tilt = tilt)
                }
            }
        }
    }

    /** 예전 화면에 붙어 있던 웹뷰를 떼어 와서 다시 쓴다 */
    private fun reuse(web: WebView?): WebView? {
        web ?: return null
        (web.parent as? ViewGroup)?.removeView(web)
        return web
    }

    // ------------------------------------------------------------------ 화면이 해 주는 일

    override fun askMic() {
        // 듣는 중에 다시 누르면 멈추고 그때까지 들은 말로 검색
        if (voice.running) {
            voice.finish()
            return
        }
        val granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (voice.available) {
            voice.start()
        } else {
            try {
                voiceUi.launch(voice.fallbackIntent())
            } catch (e: Exception) {
                tapes.showMessage("이 폰에는 음성 인식기가 없어요. 글로 검색해 주세요")
            }
        }
    }

    /** 홈 화면으로 — 노래는 계속 (재생기는 앱 전체에 있다) */
    override fun goBackground() {
        moveTaskToBack(true)
    }

    /** 화면 돌리기 — 허락이면 폰을 기울이는 대로(폰의 자동 회전 잠금도 무시), 아니면 세로 고정 */
    override fun applyRotation(allow: Boolean) {
        val want = if (allow) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        if (requestedOrientation != want) requestedOrientation = want
    }

    /** 상태바·내비게이션 바 숨기기/보이기 (가장자리를 밀면 잠깐 보인다) */
    override fun applyFullScreen(on: Boolean) {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        if (on) {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            c.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        DebugLog.add(
            "화면 바뀜 ${newConfig.screenWidthDp}x${newConfig.screenHeightDp}dp " +
                (if (newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE) "가로" else "세로"),
        )
    }

    override fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33 || permissionAsked) return
        permissionAsked = true
        if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            notifPermission.launch("android.permission.POST_NOTIFICATIONS")
        }
    }

    // ------------------------------------------------------------------ 생명주기

    override fun onResume() {
        super.onResume()
        tapes.attach(this)
        tapes.onScreenShown()
        // 앱을 다시 켤 때마다 지금 들고 있는 자세를 정면 0° 로 새로 잡는다
        if (::tilt.isInitialized) tilt.onResume()
    }

    override fun onPause() {
        super.onPause()
        if (::tilt.isInitialized) tilt.onPause()
        tapes.onScreenHidden()
        voice.stop()
    }

    /** 자동 빌드의 가상 폰이 곡을 바로 틀게 할 때: am start --es sim_play <영상id> */
    private fun handleSim(intent: Intent?) {
        val id = intent?.getStringExtra("sim_play") ?: return
        intent.removeExtra("sim_play")
        window.decorView.postDelayed({ tapes.simPlay(id) }, 3000)
    }

    override fun onStop() {
        super.onStop()
        // 앱을 떠남 (홈·다른 앱·화면 끔) — 백그라운드 재생이 꺼져 있으면 멈춘다
        if (!isChangingConfigurations) tapes.onScreenLeft()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleSim(intent)
        if (intent.action == Intent.ACTION_MAIN) tapes.onScreenShown()
    }

    override fun onDestroy() {
        voice.destroy()
        // 화면만 뗀다 — 폴드를 열고 닫느라 다시 만들어지는 중이면 재생기는 그대로 둔다
        tapes.detach(this, finishing = isFinishing && !isChangingConfigurations)
        super.onDestroy()
    }
}
