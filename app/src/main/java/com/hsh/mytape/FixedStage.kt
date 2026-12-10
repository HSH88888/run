package com.hsh.mytape

import android.app.Presentation
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout

/**
 * 고정 무대 — 뒤에서 노래를 트는 웹뷰를 '보이지 않는 가상 화면' 위에 따로 올려 둔다.
 *
 * 이 가상 화면은 앱이 직접 만든 360×640 세로 화면이라
 *  · 폰을 돌려도(세로↔가로) 돌지 않고,
 *  · 폴드를 열고 닫아도 바뀌지 않고,
 *  · 카세트 화면(액티비티)이 새로 만들어지거나 사라져도 그대로 남는다.
 * 겉의 카세트 화면만 회전한다. 웹뷰가 보는 화면은 늘 같다.
 *
 * 만들 수 없는 폰이면 false 를 돌려주고, 예전처럼 카세트 화면 뒤에 숨겨 둔다.
 */
class FixedStage(private val app: Context) {

    private var thread: HandlerThread? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var root: FrameLayout? = null

    val mounted: Boolean get() = presentation?.isShowing == true

    /** 웹뷰들을 무대에 올린다 */
    fun mount(views: List<View>): Boolean {
        if (mounted) return true
        return try {
            val t = HandlerThread("MyTapeStage").also { it.start() }
            thread = t
            val r = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 2)
            // 그려진 화면은 아무도 안 본다 — 받는 즉시 버려야 그리기가 막히지 않는다
            r.setOnImageAvailableListener({ ir ->
                try {
                    ir.acquireLatestImage()?.close()
                } catch (_: Throwable) {
                }
            }, Handler(t.looper))
            reader = r
            val dm = app.getSystemService(DisplayManager::class.java)
            val vd = dm.createVirtualDisplay("MyTapeStage", W, H, DPI, r.surface, 0)
            display = vd
            val ctx = app.createDisplayContext(vd.display)
            val box = FrameLayout(ctx)
            for (v in views) {
                (v.parent as? ViewGroup)?.removeView(v)
                box.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
            root = box
            val p = Presentation(ctx, vd.display)
            p.setContentView(box)
            p.show()
            presentation = p
            DebugLog.add("고정 무대 준비 (${W}x$H, 회전 안 함)")
            true
        } catch (t: Throwable) {
            DebugLog.add("고정 무대 실패: ${t.javaClass.simpleName} ${t.message?.take(80)}")
            release()
            false
        }
    }

    /** 무대에서 내리고 정리 (웹뷰는 버리지 않는다) */
    fun release() {
        try {
            root?.removeAllViews()
        } catch (_: Throwable) {
        }
        try {
            presentation?.dismiss()
        } catch (_: Throwable) {
        }
        try {
            display?.release()
        } catch (_: Throwable) {
        }
        try {
            reader?.close()
        } catch (_: Throwable) {
        }
        thread?.quitSafely()
        presentation = null
        display = null
        reader = null
        thread = null
        root = null
    }

    companion object {
        /** 흔한 세로 폰 화면 (CSS 360×640) */
        const val W = 360
        const val H = 640
        const val DPI = 160
    }
}
