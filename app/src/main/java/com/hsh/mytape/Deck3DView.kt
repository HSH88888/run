package com.hsh.mytape

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * 카세트 데크를 진짜 3D 로 그린다 (OpenGL ES 3.0).
 *
 * 좌표는 사진 픽셀 그대로다: 941×1672, 가운데가 원점, +z 가 화면 쪽.
 *  · 앞면은 **DeckFace 가 구운 한 장**(사진 + 글자 + 버튼 + 배지) — 빛을 받지 않는다
 *  · 사진 위·아래로는 같은 금속을 이어 붙여, 화면 맨 위부터 `내 테이프` 바 바로 위까지
 *    하나의 통 3D 메탈 데크로 채운다 (사진 끝 경계선이 보이지 않는다)
 *  · 본체 옆·위·아래는 `metal_even` 브러시드 메탈에 실시간 조명
 *  · 카세트는 앞면에서 10단위 들어간 홈 안에 5mm 두께로 통째로 앉고, 테이프 창은 다시 파인 우물
 *  · 테이프 팩·허브는 우물 안 실제 깊이에서 60fps 로 돈다, 유리창은 스페큘러 반사
 *
 * 회전은 [TiltMath] 가 만든 pitch/roll(-1..1)로 들어오고, 행렬은 [DeckCam] 한 곳에서 만든다 —
 * 터치 역투영도 같은 행렬을 쓰므로 글자·버튼이 화면에서 어디에 있든 손가락과 정확히 맞는다.
 */
class Deck3DView(context: Context) : GLSurfaceView(context) {

    private val renderer = DeckRenderer(context.applicationContext)

    /** 위/아래·좌/우 기울기 (-1..1) */
    @Volatile private var pitch = 0f
    @Volatile private var roll = 0f
    @Volatile private var spinLeft = 0f
    @Volatile private var spinRight = 0f
    @Volatile private var radiusLeft = 120f
    @Volatile private var radiusRight = 120f

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        // 기울면 화면 귀퉁이에 데크 바깥이 보인다 — 검정 대신 앱의 금속 바탕이 비치게
        holder.setFormat(android.graphics.PixelFormat.TRANSLUCENT)
        preserveEGLContextOnPause = true
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    /**
     * 화면 층(자이로·릴)이 매 프레임 넘긴다. 값이 실제로 바뀐 때만 다시 그린다 —
     * 가만히 있는 화면에서 60fps 로 배터리를 쓰지 않게.
     */
    fun update(p: Float, r: Float, sl: Float, sr: Float, rl: Float, rr: Float) {
        val changed = p != pitch || r != roll || sl != spinLeft || sr != spinRight ||
            rl != radiusLeft || rr != radiusRight
        if (!changed) return
        pitch = p
        roll = r
        spinLeft = sl
        spinRight = sr
        radiusLeft = rl
        radiusRight = rr
        renderer.setState(p, r, sl, sr, rl, rr)
        requestRender()
    }

    /** 글자·버튼을 구운 앞면 한 장을 텍스처로 올린다 (바뀔 때만) */
    fun postFace(face: DeckFace) {
        renderer.setFace(face)
        requestRender()
    }

    // ------------------------------------------------------------------ 그리기
    private class Group(
        var first: Int, var count: Int, var tex: Int, var lit: Boolean,
        var color: FloatArray, var blend: Boolean,
        /** 0 없음 · 1 왼릴 · 2 오른릴 */
        var reel: Int = 0,
        /** 원판 중심 (확대용) */
        var center: FloatArray? = null,
        /** 투명 플라스틱 창 — 0 아니면 유리(1 안쪽 아크릴, 2 바깥 유리) */
        var glass: Int = 0,
        /** 화면을 꽉 채우는 바탕판 (모델 행렬을 타지 않는다) */
        var screenSpace: Boolean = false,
        /** 0 없음 · 1 사진 위쪽 연장 · 2 사진 아래쪽 연장 (사진 첫 줄/끝 줄을 늘려 잇는다) */
        var skirt: Int = 0,
        /** 알약 창(테이프 창) 안쪽만 그린다 — 릴이 창 밖으로 새지 않게 */
        var clip: Boolean = false,
    )

    private class DeckRenderer(private val app: Context) : GLSurfaceView.Renderer {

        // ---- 셰이더 ----
        private val vs = """
            #version 300 es
            uniform mat4 uProj;
            uniform mat4 uView;
            uniform mat4 uModel;
            uniform float uUvRot;
            uniform vec3 uCenter;
            uniform float uScaleK;
            uniform int uScreen;
            in vec3 aPos;
            in vec2 aUv;
            in vec3 aNrm;
            out vec2 vUv;
            out vec3 vNrm;
            out vec3 vWorld;
            // 지금 조각이 앞면 사진(941×1672)의 어느 자리인지 — 창 클리핑이 이 좌표로 판단한다
            out vec2 vPhoto;
            void main() {
                vec3 pos = aPos;
                if (uScaleK > 0.0) pos = uCenter + (pos - uCenter) * uScaleK;
                vPhoto = vec2(pos.x + 470.5, 836.0 - pos.y);
                if (uScreen == 1) {
                    // 화면을 꽉 채우는 바탕판 (데크 뒤) — 모델 행렬을 타지 않는다
                    vUv = aUv * vec2(1.0, 2.6);
                    vNrm = vec3(0.0, 0.0, 1.0);
                    vWorld = vec3(aPos.xy * 1200.0, 0.0);
                    gl_Position = vec4(aPos.xy, 0.9995, 1.0);
                    return;
                }
                vec4 w = uModel * vec4(pos, 1.0);
                vWorld = w.xyz;
                vNrm = mat3(uModel) * aNrm;
                vec2 uv = aUv;
                if (uUvRot != 0.0) {
                    float c = cos(uUvRot), s2 = sin(uUvRot);
                    vec2 d = uv - vec2(0.5);
                    uv = vec2(d.x * c - d.y * s2, d.x * s2 + d.y * c) + vec2(0.5);
                }
                vUv = uv;
                gl_Position = uProj * uView * w;
            }
        """.trimIndent()

        private val fs = """
            #version 300 es
            precision mediump float;
            uniform sampler2D uTex;
            uniform int uUseTex;
            uniform int uLit;
            uniform vec4 uColor;
            uniform vec3 uEye;

            uniform vec3 uKd[3];
            uniform vec3 uKc[3];
            uniform vec3 uKs[3];

            // 투명 플라스틱 창 — 0 아니면 유리(1 안쪽 아크릴판, 2 바깥 유리)
            uniform int uGlass;
            // 데크 뒤 바탕 (브러시드 메탈 + 데크 아래 은은한 그림자)
            uniform int uBackdrop;
            // 기울면 반사 띠가 창 위를 지나간다 (-0.6..0.6)
            uniform float uSheen;
            // 창 자리 (사진 픽셀 x0,y0,x1,y1)
            uniform vec4 uWin;

            // 사진 밖으로 이어 붙인 금속 (0 없음 · 1 위 · 2 아래)
            uniform int uSkirt;
            // 알약 창 안쪽만 그리기 — 1이면 창 밖은 discard
            uniform int uClip;
            uniform vec4 uClipCapsule;   // 창 자리 (사진 픽셀 x0,y0,x1,y1)
            uniform float uClipR;        // 창 끝 반지름

            in vec2 vUv;
            in vec3 vNrm;
            in vec3 vWorld;
            in vec2 vPhoto;
            out vec4 frag;

            void main() {
                if (uBackdrop == 1) {
                    vec3 c = uColor.rgb * texture(uTex, vUv).rgb;
                    vec2 q = vWorld.xy / vec2(941.0, 1672.0);
                    float d = length(q * vec2(0.70, 0.55));
                    // 데크 가까이는 살짝 어둡게(그림자), 멀수록 조금 밝게 — 이음매 없이 이어지는 차콜 바탕
                    c *= mix(0.78, 1.45, smoothstep(0.45, 1.55, d));
                    frag = vec4(c, 1.0);
                    return;
                }
                if (uSkirt > 0) {
                    // 사진 위·아래로 이어 붙이는 금속 — 사진 가장자리 줄을 되풀이해 만든 한 장
                    // (이음매 없이 같은 톤·같은 가로 결, 멀어질수록 어둡게 구워 두었다)
                    frag = vec4(texture(uTex, vUv).rgb, 1.0);
                    return;
                }
                if (uGlass > 0) {
                    // 창 안쪽 좌표 0..1 — 가장자리(캡슐) 쪽일수록 반사가 세다 (Fresnel 느낌)
                    vec2 p = vec2(vUv.x * 941.0, (1.0 - vUv.y) * 1672.0);
                    vec2 q = (p - uWin.xy) / max(uWin.zw - uWin.xy, vec2(1.0));
                    float ex = smoothstep(0.0, 0.055, q.x) * (1.0 - smoothstep(0.945, 1.0, q.x));
                    float ey = smoothstep(0.0, 0.055, q.y) * (1.0 - smoothstep(0.945, 1.0, q.y));
                    float fres = 1.0 - ex * ey;
                    // 대각 반사 띠 두 줄 (좁고 밝은 줄 + 넓고 은은한 줄) — pow 대신 곱으로 (음수 밑 금지)
                    float t = q.x * 0.80 + (1.0 - q.y) * 0.50;
                    float d1 = (t - (0.40 + uSheen)) * 9.5;
                    float d2 = (t - (0.58 + uSheen * 0.85)) * 26.0;
                    float band = clamp(exp(-d1 * d1) + 0.55 * exp(-d2 * d2), 0.0, 1.0);
                    // 창 위쪽에 카세트 조명이 비치는 밝은 띠
                    float top = 1.0 - smoothstep(0.0, 0.30, q.y);
                    float a = uColor.w;
                    if (uGlass == 1) {
                        a *= 0.6 + fres * 1.4 + band * 0.9 + top * 0.6;
                    } else {
                        a *= 1.0 + fres * 1.6 + band * 2.2 + top * 0.7;
                    }
                    vec3 tint = mix(vec3(0.66, 0.70, 0.78), vec3(1.0, 0.95, 0.86), band * 0.85);
                    float lum = 0.55 + 0.55 * band + 0.30 * top + 0.20 * fres;
                    frag = vec4(tint * lum, clamp(a, 0.0, 0.34));
                    return;
                }
                // 테이프 창 클리핑 — 릴(pack·hub)은 알약 창 안쪽에서만 그려진다
                if (uClip == 1) {
                    float r = uClipR;
                    vec2 q = vec2(
                        clamp(vPhoto.x, uClipCapsule.x + r, uClipCapsule.z - r),
                        (uClipCapsule.y + uClipCapsule.w) * 0.5
                    );
                    if (distance(vPhoto, q) > r) discard;
                }
                vec4 base = uColor;
                if (uUseTex == 1) base *= texture(uTex, vUv);
                if (uLit == 1) {
                    vec3 n = normalize(vNrm);
                    vec3 v = normalize(uEye - vWorld);
                    vec3 col = base.rgb * 0.42;                    // 주변광
                    for (int i = 0; i < 3; i++) {
                        vec3 l = normalize(uKd[i]);
                        float ndl = max(dot(n, l), 0.0);
                        col += base.rgb * uKc[i] * ndl;
                        vec3 h = normalize(l + v);
                        float spec = pow(max(dot(n, h), 0.0), 42.0);
                        col += uKs[i] * spec * uKc[i];
                    }
                    frag = vec4(col, base.a);
                } else {
                    frag = base;
                }
            }
        """.trimIndent()

        private var prog = 0
        private var aPos = 0
        private var aUv = 0
        private var aNrm = 0
        private var uProj = 0
        private var uView = 0
        private var uModel = 0
        private var uTex = 0
        private var uUseTex = 0
        private var uLit = 0
        private var uColor = 0
        private var uEye = 0
        private var uKd = 0
        private var uKc = 0
        private var uKs = 0
        private var uUvRot = 0
        private var uCenter = 0
        private var uScaleK = 0
        private var uGlass = 0
        private var uScreen = 0
        private var uBackdrop = 0
        private var uSheen = 0
        private var uWin = 0
        private var uSkirt = 0
        private var uClip = 0
        private var uClipCapsule = 0
        private var uClipR = 0

        private var vbo = 0
        /** 연장 금속의 가로 결을 옮겨 올 원본 (metal_even) */
        private var metalBmp: Bitmap? = null
        private val groups = ArrayList<Group>()
        private val tex = IntArray(8)
        private val TEX_FACE = 0
        private val TEX_METAL = 1
        private val TEX_PACK = 2
        private val TEX_HUB_L = 3
        private val TEX_HUB_R = 4
        private val TEX_GLASS = 5
        /** 사진 위·아래로 이어 붙이는 금속 — 사진 가장자리 줄을 되풀이해 가로 결을 이어 간다 */
        private val TEX_SKIRT_T = 6
        private val TEX_SKIRT_B = 7

        private val proj = FloatArray(16)
        private val view = FloatArray(16)
        private val model = FloatArray(16)
        private val eye = floatArrayOf(0f, 0f, DeckCam.CAMERA_Z)

        private var w = 1
        private var h = 1
        private var sheen = 0f
        private var ready = false

        // 매 프레임 바뀌는 값 (뷰에서 넘겨받는다)
        private var pitch = 0f
        private var roll = 0f
        private var spinL = 0f
        private var spinR = 0f
        private var rL = 120f
        private var rR = 120f

        // 앞면 한 장 — 바뀔 때만 다시 올린다
        @Volatile private var face: DeckFace? = null
        @Volatile private var faceDirty = false
        @Volatile private var faceError = 0

        fun setState(p: Float, r: Float, sl: Float, sr: Float, rl: Float, rr: Float) {
            pitch = p
            roll = r
            spinL = sl
            spinR = sr
            rL = rl
            rR = rr
        }

        fun setFace(f: DeckFace) {
            face = f
            faceDirty = true
        }

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            prog = glInit()
            vbo = buildGeometry()
            tex[TEX_FACE] = 0      // 컨텍스트가 새로 만들어졌다 — 앞면은 다시 올린다
            loadStaticTextures()
            faceDirty = true
            ready = true
            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
            GLES30.glDepthFunc(GLES30.GL_LEQUAL)
            GLES30.glClearColor(0.055f, 0.057f, 0.062f, 1f)
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            w = width
            h = height
            GLES30.glViewport(0, 0, width, height)
        }

        override fun onDrawFrame(gl: GL10?) {
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
            if (!ready) return

            if (faceDirty) {
                faceDirty = false
                uploadFace()
            }

            DeckCam.model(pitch, roll, model)
            DeckCam.proj(w.toFloat() / h.toFloat(), proj)
            DeckCam.view(view)

            GLES30.glUseProgram(prog)
            GLES30.glUniformMatrix4fv(uProj, 1, false, proj, 0)
            GLES30.glUniformMatrix4fv(uView, 1, false, view, 0)
            GLES30.glUniformMatrix4fv(uModel, 1, false, model, 0)
            GLES30.glUniform3fv(uEye, 1, eye, 0)
            GLES30.glUniform3fv(uKd, 3, LIGHTS_DIR, 0)
            GLES30.glUniform3fv(uKc, 3, LIGHTS_COL, 0)
            GLES30.glUniform3fv(uKs, 3, SPEC, 0)
            // 기울면 플라스틱 창의 반사 띠가 지나간다
            sheen = (pitch * 0.52f + roll * 0.38f).coerceIn(-0.85f, 0.85f)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glUniform1i(uTex, 0)

            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
            GLES30.glEnableVertexAttribArray(aPos)
            GLES30.glEnableVertexAttribArray(aUv)
            GLES30.glEnableVertexAttribArray(aNrm)
            val stride = 8 * 4
            GLES30.glVertexAttribPointer(aPos, 3, GLES30.GL_FLOAT, false, stride, 0)
            GLES30.glVertexAttribPointer(aUv, 2, GLES30.GL_FLOAT, false, stride, 12)
            GLES30.glVertexAttribPointer(aNrm, 3, GLES30.GL_FLOAT, false, stride, 20)

            for (g in groups) {
                if (g.count == 0) continue
                if (g.tex >= 0 && tex[g.tex] == 0) continue   // 아직 그 텍스처가 안 왔다 (앞면·연장 금속)
                GLES30.glUniform1i(uLit, if (g.lit) 1 else 0)
                // UV 를 +θ 돌리면 그림은 −θ 로 도는 셈이다 — 2D 화면(rotate(+θ))과 같게 부호를 뒤집는다
                var rot = 0f
                if (g.reel == 1) rot = uvRot(spinL)
                if (g.reel == 2) rot = uvRot(spinR)
                GLES30.glUniform1f(uUvRot, rot)
                GLES30.glUniform1i(uGlass, g.glass)
                GLES30.glUniform1i(uScreen, if (g.screenSpace) 1 else 0)
                GLES30.glUniform1i(uBackdrop, if (g.screenSpace) 1 else 0)
                GLES30.glUniform1f(uSheen, sheen)
                GLES30.glUniform4fv(uWin, 1, WINDOW_RECT, 0)
                GLES30.glUniform1i(uSkirt, g.skirt)
                GLES30.glUniform1i(uClip, if (g.clip) 1 else 0)
                GLES30.glUniform4fv(uClipCapsule, 1, WINDOW_RECT, 0)
                GLES30.glUniform1f(uClipR, WIN_R)
                val c = g.center
                if (c != null) {
                    GLES30.glUniform3fv(uCenter, 1, c, 0)
                    val r = if (g.reel == 1) rL else rR
                    GLES30.glUniform1f(uScaleK, (r / 120f).coerceIn(0.35f, 1.35f))
                } else {
                    GLES30.glUniform1f(uScaleK, 0f)
                }
                GLES30.glUniform4fv(uColor, 1, g.color, 0)
                if (g.tex >= 0) {
                    GLES30.glUniform1i(uUseTex, 1)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[g.tex])
                } else {
                    GLES30.glUniform1i(uUseTex, 0)
                }
                if (g.blend) {
                    GLES30.glEnable(GLES30.GL_BLEND)
                    GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
                } else {
                    GLES30.glDisable(GLES30.GL_BLEND)
                }
                GLES30.glDrawArrays(GLES30.GL_TRIANGLES, g.first, g.count)
            }
            GLES30.glDisable(GLES30.GL_BLEND)
        }

        // 앞면 텍스처 올리기/갱신 — 그리는 쪽과 같은 잠금을 잡아 찢긴 그림이 올라가지 않게
        //  · 한 장 전부 (상태가 바뀜) / 카운터 칸만 (플립 시계가 도는 0.32초)
        private fun uploadFace() {
            val f = face ?: return
            synchronized(f.lock) {
                val d = f.dirty
                if (!d.pending && tex[TEX_FACE] != 0) return
                try {
                    val bind = tex[TEX_FACE]
                    if (bind == 0) {
                        val ids = IntArray(1)
                        GLES30.glGenTextures(1, ids, 0)
                        tex[TEX_FACE] = ids[0]
                        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
                        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
                        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
                        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
                        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
                        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, f.bitmap, 0)
                    } else {
                        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bind)
                        val r = d.rect
                        if (d.full || r.isEmpty || r.width() <= 0 || r.height() <= 0) {
                            GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, f.bitmap)
                        } else {
                            // 카운터 칸만 다시 올린다 — 0.32초 동안만 도는 플립 시계
                            val sub = android.graphics.Bitmap.createBitmap(f.bitmap, r.left, r.top, r.width(), r.height())
                            GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, r.left, r.top, sub)
                            sub.recycle()
                        }
                    }
                    // 사진 위·아래 연장 금속은 한 장을 굽을 때 함께 다시 굽는다 (앞면과 같은 톤·결)
                    if (d.full || tex[TEX_SKIRT_T] == 0) uploadSkirt(f.bitmap)
                    d.clear()
                } catch (t: Throwable) {
                    faceError++
                    DebugLog.add("3D 앞면 텍스처 올리기 실패: ${t.message}")
                }
            }
        }

        /**
         * 사진 위·아래로 이어 붙이는 금속 한 장을 굽는다.
         * 가장자리 줄(0..GRAIN_ROWS-1)의 가로 결을 되풀이해 이음매가 없고, 멀어질수록 어둡게 가라앉는다.
         */
        private fun skirtBitmap(src: Bitmap, top: Boolean): Bitmap {
            val w = src.width
            val bmp = Bitmap.createBitmap(w, SKIRT_ROWS, Bitmap.Config.ARGB_8888)
            val line = IntArray(w)
            val out = IntArray(w)
            // 가로 결은 metal_even 의 브러시드 메탈에서 가져온다 (세로 줄무늬가 생기지 않게)
            val metal = metalBmp?.let { Bitmap.createScaledBitmap(it, w, SKIRT_ROWS, true) }
            val grain = IntArray(w * SKIRT_ROWS)
            var sum = 0.0
            if (metal != null) {
                metal.getPixels(grain, 0, w, 0, 0, w, SKIRT_ROWS)
                for (c in grain) sum += (((c ushr 16) and 0xFF) + ((c ushr 8) and 0xFF) + (c and 0xFF)) / 3.0
            }
            val mean = if (metal != null) (sum / grain.size).coerceAtLeast(1.0) else 1.0
            src.getPixels(line, 0, w, 0, if (top) 0 else src.height - 1, w, 1)
            // 가로로 살짝 풀어 둔다 — 한 줄 색을 그대로 세우면 세로 줄무늬가 생긴다
            val band = IntArray(w)
            val rad = 6
            for (i in 0 until w) {
                var sr = 0L; var sg = 0L; var sb = 0L; var n = 0
                for (j in (i - rad).coerceAtLeast(0)..(i + rad).coerceAtMost(w - 1)) {
                    val c = line[j]
                    sr += (c ushr 16) and 0xFF; sg += (c ushr 8) and 0xFF; sb += c and 0xFF; n++
                }
                band[i] = (255 shl 24) or ((sr / n).toInt() shl 16) or ((sg / n).toInt() shl 8) or (sb / n).toInt()
            }
            for (r in 0 until SKIRT_ROWS) {
                val dist = (r + 0.5f) / SKIRT_ROWS * SKIRT_LEN
                // 이음매에서는 사진 가장자리 줄 그대로(결 0), 떨어질수록 결이 스며들고 어두워진다
                val gx = (dist / 36f).coerceIn(0f, 1f)
                val grainK = gx * gx * (3f - 2f * gx)
                val fx = (dist / 300f).coerceIn(0f, 1f)
                val fade = 1f - 0.66f * (fx * fx * (3f - 2f * fx))
                for (i in 0 until w) {
                    val c = band[i]
                    val a = (c ushr 24) and 0xFF
                    val g = if (metal != null) {
                        val gc = grain[r * w + i]
                        (((gc ushr 16) and 0xFF) + ((gc ushr 8) and 0xFF) + (gc and 0xFF)) / 3.0 / mean
                    } else 1.0
                    val k = fade * (1.0 + (g - 1.0) * grainK)
                    val red = (((c ushr 16) and 0xFF) * k).toInt().coerceIn(0, 255)
                    val grn = (((c ushr 8) and 0xFF) * k).toInt().coerceIn(0, 255)
                    val blu = ((c and 0xFF) * k).toInt().coerceIn(0, 255)
                    out[i] = (a shl 24) or (red shl 16) or (grn shl 8) or blu
                }
                bmp.setPixels(out, 0, w, 0, r, w, 1)
            }
            metal?.recycle()
            return bmp
        }

        private fun uploadSkirt(src: Bitmap) {
            for (top in booleanArrayOf(true, false)) {
                val id = if (top) TEX_SKIRT_T else TEX_SKIRT_B
                val bmp = skirtBitmap(src, top)
                if (tex[id] == 0) {
                    val ids = IntArray(1)
                    GLES30.glGenTextures(1, ids, 0)
                    tex[id] = ids[0]
                }
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[id])
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
                GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
                bmp.recycle()
            }
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        }

        /** 이번에 실패한 횟수 (시험에서 확인) */
        fun faceErrors(): Int = faceError

        // -------------------------------------------------------------- 초기화
        private fun glInit(): Int {
            val v = compile(GLES30.GL_VERTEX_SHADER, vs)
            val f = compile(GLES30.GL_FRAGMENT_SHADER, fs)
            val p = GLES30.glCreateProgram()
            GLES30.glAttachShader(p, v)
            GLES30.glAttachShader(p, f)
            GLES30.glLinkProgram(p)
            GLES30.glDeleteShader(v)
            GLES30.glDeleteShader(f)
            aPos = GLES30.glGetAttribLocation(p, "aPos")
            aUv = GLES30.glGetAttribLocation(p, "aUv")
            aNrm = GLES30.glGetAttribLocation(p, "aNrm")
            uProj = GLES30.glGetUniformLocation(p, "uProj")
            uView = GLES30.glGetUniformLocation(p, "uView")
            uModel = GLES30.glGetUniformLocation(p, "uModel")
            uTex = GLES30.glGetUniformLocation(p, "uTex")
            uUseTex = GLES30.glGetUniformLocation(p, "uUseTex")
            uLit = GLES30.glGetUniformLocation(p, "uLit")
            uColor = GLES30.glGetUniformLocation(p, "uColor")
            uEye = GLES30.glGetUniformLocation(p, "uEye")
            uKd = GLES30.glGetUniformLocation(p, "uKd[0]")
            uKc = GLES30.glGetUniformLocation(p, "uKc[0]")
            uKs = GLES30.glGetUniformLocation(p, "uKs[0]")
            uUvRot = GLES30.glGetUniformLocation(p, "uUvRot")
            uCenter = GLES30.glGetUniformLocation(p, "uCenter")
            uScaleK = GLES30.glGetUniformLocation(p, "uScaleK")
            uGlass = GLES30.glGetUniformLocation(p, "uGlass")
            uScreen = GLES30.glGetUniformLocation(p, "uScreen")
            uBackdrop = GLES30.glGetUniformLocation(p, "uBackdrop")
            uSheen = GLES30.glGetUniformLocation(p, "uSheen")
            uWin = GLES30.glGetUniformLocation(p, "uWin")
            uSkirt = GLES30.glGetUniformLocation(p, "uSkirt")
            uClip = GLES30.glGetUniformLocation(p, "uClip")
            uClipCapsule = GLES30.glGetUniformLocation(p, "uClipCapsule")
            uClipR = GLES30.glGetUniformLocation(p, "uClipR")
            return p
        }

        private fun compile(type: Int, src: String): Int {
            val s = GLES30.glCreateShader(type)
            GLES30.glShaderSource(s, src)
            GLES30.glCompileShader(s)
            return s
        }

        private fun loadStaticTextures() {
            val ids = intArrayOf(TEX_METAL, TEX_PACK, TEX_HUB_L, TEX_HUB_R, TEX_GLASS)
            val res = intArrayOf(
                R.drawable.metal_even, R.drawable.pack,
                R.drawable.hub_l, R.drawable.hub_r, R.drawable.glass,
            )
            for (i in ids.indices) {
                tex[ids[i]] = GL.load(app, res[i])
            }
            // 사진 위·아래 연장 금속의 가로 결로 쓸 브러시드 메탈 (한 번만 뜬다)
            if (metalBmp == null) {
                val o = android.graphics.BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                metalBmp = runCatching {
                    android.graphics.BitmapFactory.decodeResource(app.resources, R.drawable.metal_even, o)
                }.getOrNull()
            }
        }

        // -------------------------------------------------------------- 지오메트리
        private fun buildGeometry(): Int {
            val v = ArrayList<Float>(20000)

            fun quad(
                p0: FloatArray, p1: FloatArray, p2: FloatArray, p3: FloatArray,
                uv0: FloatArray, uv1: FloatArray, uv2: FloatArray, uv3: FloatArray,
                n: FloatArray,
            ) {
                // 두 삼각형 (반시계)
                for (idx in intArrayOf(0, 1, 2, 0, 2, 3)) {
                    val p = arrayOf(p0, p1, p2, p3)[idx]
                    val t = arrayOf(uv0, uv1, uv2, uv3)[idx]
                    v.add(p[0]); v.add(p[1]); v.add(p[2])
                    v.add(t[0]); v.add(t[1])
                    v.add(n[0]); v.add(n[1]); v.add(n[2])
                }
            }

            fun add(g: Group, block: () -> Unit) {
                g.first = v.size / 8
                block()
                g.count = v.size / 8 - g.first
                groups.add(g)
            }

            // 사진 좌표 → 3D
            fun x(px: Float) = px - W / 2f
            fun y(py: Float) = H / 2f - py
            fun u(px: Float) = px / W
            fun tv(py: Float) = py / H

            // 앞면 조각 하나 (구운 한 장의 일부를 그대로)
            fun photoQuad(
                g: Group, x0: Float, x1: Float, y0: Float, y1: Float, z: Float,
            ) {
                add(g) {
                    val p00 = floatArrayOf(x(x0), y(y0), z)
                    val p10 = floatArrayOf(x(x1), y(y0), z)
                    val p11 = floatArrayOf(x(x1), y(y1), z)
                    val p01 = floatArrayOf(x(x0), y(y1), z)
                    quad(
                        p00, p10, p11, p01,
                        floatArrayOf(u(x0), tv(y0)), floatArrayOf(u(x1), tv(y0)),
                        floatArrayOf(u(x1), tv(y1)), floatArrayOf(u(x0), tv(y1)),
                        floatArrayOf(0f, 0f, 1f),
                    )
                }
            }

            // 창 모양(둘레 점들) 안쪽을 중심에서 부채꼴로 채운다 — UV 는 사진 좌표 그대로
            fun fan(list: List<FloatArray>, cx: Float, cy: Float, z: Float) {
                val n = floatArrayOf(0f, 0f, 1f)
                for (i in list.indices) {
                    val a = list[i]
                    val b = list[(i + 1) % list.size]
                    val p = arrayOf(
                        floatArrayOf(x(cx), y(cy), z),
                        floatArrayOf(x(a[0]), y(a[1]), z),
                        floatArrayOf(x(b[0]), y(b[1]), z),
                    )
                    val t = arrayOf(
                        floatArrayOf(u(cx), tv(cy)),
                        floatArrayOf(u(a[0]), tv(a[1])),
                        floatArrayOf(u(b[0]), tv(b[1])),
                    )
                    for (idx in intArrayOf(0, 1, 2)) {
                        v.add(p[idx][0]); v.add(p[idx][1]); v.add(p[idx][2])
                        v.add(t[idx][0]); v.add(t[idx][1])
                        v.add(n[0]); v.add(n[1]); v.add(n[2])
                    }
                }
            }

            val front = { Group(0, 0, TEX_FACE, false, floatArrayOf(1f, 1f, 1f, 1f), false) }
            val metalCol = floatArrayOf(1f, 1f, 1f, 1f)

            // ---- 바탕판 — 화면을 꽉 채우는 어두운 차콜 (데크가 기울어도 밝은 테두리 띠가 안 보인다) ----
            // 화면 좌표(-1..1) 그대로 그리므로 데크가 돌아도 가만히 있고, 데크 뒤에는 은은한 그림자가 진다.
            add(Group(0, 0, TEX_METAL, false, floatArrayOf(0.055f, 0.055f, 0.055f, 1f), false, screenSpace = true)) {
                quad(
                    floatArrayOf(-1f, -1f, 0f), floatArrayOf(1f, -1f, 0f),
                    floatArrayOf(1f, 1f, 0f), floatArrayOf(-1f, 1f, 0f),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 1f), floatArrayOf(0f, 1f),
                    floatArrayOf(0f, 0f, 1f),
                )
            }

            // ---- 앞면 (카세트가 들어갈 홈을 뺀 네 조각) ----
            photoQuad(front(), 0f, W, 0f, CASS_Y0, 0f)
            photoQuad(front(), 0f, W, CASS_Y1, H, 0f)
            photoQuad(front(), 0f, CASS_X0, CASS_Y0, CASS_Y1, 0f)
            photoQuad(front(), CASS_X1, W, CASS_Y0, CASS_Y1, 0f)

            // ---- 사진 위·아래로 이어 붙인 금속 ----
            // 사진 가장자리 줄을 되풀이해 만든 한 장(SKIRT)을 붙여, 화면 맨 위부터 `내 테이프` 바
            // 바로 위까지 하나의 통 3D 메탈 데크로 보인다. 본체와 같은 행렬을 타므로 기울여도 경계선이 없다.
            fun skirtQuad(g: Group, ySeam: Float, yFar: Float) {
                add(g) {
                    val p0 = floatArrayOf(x(0f), y(ySeam), 0f)
                    val p1 = floatArrayOf(x(W), y(ySeam), 0f)
                    val p2 = floatArrayOf(x(W), y(yFar), 0f)
                    val p3 = floatArrayOf(x(0f), y(yFar), 0f)
                    quad(
                        p0, p1, p2, p3,
                        floatArrayOf(0f, 0f), floatArrayOf(1f, 0f),
                        floatArrayOf(1f, 1f), floatArrayOf(0f, 1f),
                        floatArrayOf(0f, 0f, 1f),
                    )
                }
            }
            skirtQuad(Group(0, 0, TEX_SKIRT_T, false, floatArrayOf(1f, 1f, 1f, 1f), false, skirt = 1), 0f, DECK_Y0)
            skirtQuad(Group(0, 0, TEX_SKIRT_B, false, floatArrayOf(1f, 1f, 1f, 1f), false, skirt = 2), H, DECK_Y1)

            // ---- 본체 옆·위·아래 (금속, 두께 DEPTH) — 사진 밖으로 연장된 높이 그대로 ----
            val zf = 0f
            val zb = -DEPTH
            // 위
            add(Group(0, 0, TEX_METAL, true, metalCol, false)) {
                quad(
                    floatArrayOf(x(0f), y(DECK_Y0), zf), floatArrayOf(x(W), y(DECK_Y0), zf),
                    floatArrayOf(x(W), y(DECK_Y0), zb), floatArrayOf(x(0f), y(DECK_Y0), zb),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 0.2f), floatArrayOf(0f, 0.2f),
                    floatArrayOf(0f, 1f, 0f),
                )
            }
            // 아래
            add(Group(0, 0, TEX_METAL, true, metalCol, false)) {
                quad(
                    floatArrayOf(x(0f), y(DECK_Y1), zb), floatArrayOf(x(W), y(DECK_Y1), zb),
                    floatArrayOf(x(W), y(DECK_Y1), zf), floatArrayOf(x(0f), y(DECK_Y1), zf),
                    floatArrayOf(0f, 0.2f), floatArrayOf(1f, 0.2f), floatArrayOf(1f, 0f), floatArrayOf(0f, 0f),
                    floatArrayOf(0f, -1f, 0f),
                )
            }
            // 왼
            add(Group(0, 0, TEX_METAL, true, metalCol, false)) {
                quad(
                    floatArrayOf(x(0f), y(DECK_Y0), zb), floatArrayOf(x(0f), y(DECK_Y1), zb),
                    floatArrayOf(x(0f), y(DECK_Y1), zf), floatArrayOf(x(0f), y(DECK_Y0), zf),
                    floatArrayOf(0f, 0.2f), floatArrayOf(1f, 0.2f), floatArrayOf(1f, 0f), floatArrayOf(0f, 0f),
                    floatArrayOf(-1f, 0f, 0f),
                )
            }
            // 오른
            add(Group(0, 0, TEX_METAL, true, metalCol, false)) {
                quad(
                    floatArrayOf(x(W), y(DECK_Y0), zf), floatArrayOf(x(W), y(DECK_Y1), zf),
                    floatArrayOf(x(W), y(DECK_Y1), zb), floatArrayOf(x(W), y(DECK_Y0), zb),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 0.2f), floatArrayOf(0f, 0.2f),
                    floatArrayOf(1f, 0f, 0f),
                )
            }
            // 뒤
            add(Group(0, 0, -1, true, floatArrayOf(0.03f, 0.03f, 0.03f, 1f), false)) {
                quad(
                    floatArrayOf(x(W), y(DECK_Y0), zb), floatArrayOf(x(0f), y(DECK_Y0), zb),
                    floatArrayOf(x(0f), y(DECK_Y1), zb), floatArrayOf(x(W), y(DECK_Y1), zb),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 1f), floatArrayOf(0f, 1f),
                    floatArrayOf(0f, 0f, -1f),
                )
            }

            // ---- 카세트 홈 — 데크 앞면(z=0)에서 홈 바닥(z=CZ0)으로 들어가는 네 벽 ----
            // 어두운 건메탈 한 겹. 라벨 앞을 가로지르는 벽이 없어, 어떤 각도에서도 글자를 가리지 않는다.
            val homeCol = floatArrayOf(0.09f, 0.085f, 0.08f, 1f)
            add(Group(0, 0, TEX_METAL, true, homeCol, false)) {   // 위 (홈 안쪽을 내려다보는 면)
                quad(
                    floatArrayOf(x(CASS_X0), y(CASS_Y0), 0f), floatArrayOf(x(CASS_X1), y(CASS_Y0), 0f),
                    floatArrayOf(x(CASS_X1), y(CASS_Y0), CZ0), floatArrayOf(x(CASS_X0), y(CASS_Y0), CZ0),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 1f), floatArrayOf(0f, 1f),
                    floatArrayOf(0f, -1f, 0f),
                )
            }
            add(Group(0, 0, TEX_METAL, true, homeCol, false)) {   // 아래
                quad(
                    floatArrayOf(x(CASS_X0), y(CASS_Y1), CZ0), floatArrayOf(x(CASS_X1), y(CASS_Y1), CZ0),
                    floatArrayOf(x(CASS_X1), y(CASS_Y1), 0f), floatArrayOf(x(CASS_X0), y(CASS_Y1), 0f),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 1f), floatArrayOf(0f, 1f),
                    floatArrayOf(0f, 1f, 0f),
                )
            }
            add(Group(0, 0, TEX_METAL, true, homeCol, false)) {   // 왼
                quad(
                    floatArrayOf(x(CASS_X0), y(CASS_Y0), CZ0), floatArrayOf(x(CASS_X0), y(CASS_Y1), CZ0),
                    floatArrayOf(x(CASS_X0), y(CASS_Y1), 0f), floatArrayOf(x(CASS_X0), y(CASS_Y0), 0f),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 1f), floatArrayOf(0f, 1f),
                    floatArrayOf(1f, 0f, 0f),
                )
            }
            add(Group(0, 0, TEX_METAL, true, homeCol, false)) {   // 오른
                quad(
                    floatArrayOf(x(CASS_X1), y(CASS_Y0), 0f), floatArrayOf(x(CASS_X1), y(CASS_Y1), 0f),
                    floatArrayOf(x(CASS_X1), y(CASS_Y1), CZ0), floatArrayOf(x(CASS_X1), y(CASS_Y0), CZ0),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 1f), floatArrayOf(0f, 1f),
                    floatArrayOf(-1f, 0f, 0f),
                )
            }

            // ---- 카세트 몸체 — 홈 안에 통째로 앉은 실제 테이프, 50단위(약 5mm) 두께 ----
            // 앞면(라벨 포함)이 데크 앞면보다 10단위 들어가 있고, 기울이면 껍질 옆면까지 함께 보인다.
            val cz = CZ0
            val cassetteBack = cz - THICK
            val plastic = floatArrayOf(0.215f, 0.185f, 0.160f, 1f)   // 연기빛 반투명 껍질
            // 위·아래 옆면 (두께가 드러나는 면 — 조명을 받아 밝은 띠)
            add(Group(0, 0, -1, true, plastic, false)) {   // 위
                quad(
                    floatArrayOf(x(CASS_X0), y(CASS_Y0), cz), floatArrayOf(x(CASS_X1), y(CASS_Y0), cz),
                    floatArrayOf(x(CASS_X1), y(CASS_Y0), cassetteBack), floatArrayOf(x(CASS_X0), y(CASS_Y0), cassetteBack),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 0.2f), floatArrayOf(0f, 0.2f),
                    floatArrayOf(0f, 1f, 0f),
                )
            }
            add(Group(0, 0, -1, true, floatArrayOf(0.20f, 0.175f, 0.155f, 1f), false)) {   // 아래
                quad(
                    floatArrayOf(x(CASS_X0), y(CASS_Y1), cassetteBack), floatArrayOf(x(CASS_X1), y(CASS_Y1), cassetteBack),
                    floatArrayOf(x(CASS_X1), y(CASS_Y1), cz), floatArrayOf(x(CASS_X0), y(CASS_Y1), cz),
                    floatArrayOf(0f, 0.2f), floatArrayOf(1f, 0.2f), floatArrayOf(1f, 0f), floatArrayOf(0f, 0f),
                    floatArrayOf(0f, -1f, 0f),
                )
            }
            // 왼·오른 옆면
            add(Group(0, 0, -1, true, floatArrayOf(0.19f, 0.165f, 0.145f, 1f), false)) {   // 왼
                quad(
                    floatArrayOf(x(CASS_X0), y(CASS_Y0), cassetteBack), floatArrayOf(x(CASS_X0), y(CASS_Y1), cassetteBack),
                    floatArrayOf(x(CASS_X0), y(CASS_Y1), cz), floatArrayOf(x(CASS_X0), y(CASS_Y0), cz),
                    floatArrayOf(0f, 0.2f), floatArrayOf(1f, 0.2f), floatArrayOf(1f, 0f), floatArrayOf(0f, 0f),
                    floatArrayOf(-1f, 0f, 0f),
                )
            }
            add(Group(0, 0, -1, true, floatArrayOf(0.19f, 0.165f, 0.145f, 1f), false)) {   // 오른
                quad(
                    floatArrayOf(x(CASS_X1), y(CASS_Y0), cz), floatArrayOf(x(CASS_X1), y(CASS_Y1), cz),
                    floatArrayOf(x(CASS_X1), y(CASS_Y1), cassetteBack), floatArrayOf(x(CASS_X1), y(CASS_Y0), cassetteBack),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 0.2f), floatArrayOf(0f, 0.2f),
                    floatArrayOf(1f, 0f, 0f),
                )
            }
            // 카세트 뒤판 — 빈 곳이 검게 뚫려 보이지 않게 어두운 플라스틱 판
            add(Group(0, 0, TEX_METAL, true, floatArrayOf(0.10f, 0.095f, 0.088f, 1f), false)) {
                quad(
                    floatArrayOf(x(CASS_X0), y(CASS_Y0), cassetteBack), floatArrayOf(x(CASS_X1), y(CASS_Y0), cassetteBack),
                    floatArrayOf(x(CASS_X1), y(CASS_Y1), cassetteBack), floatArrayOf(x(CASS_X0), y(CASS_Y1), cassetteBack),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 1f), floatArrayOf(0f, 1f),
                    floatArrayOf(0f, 0f, 1f),
                )
            }

            // ---- 카세트 앞면 — 창 구멍(양끝 둥근 알약 모양)을 뺀 한 겹 ----
            // 사진(deck_base.jpg)의 창 모양 그대로: 끝 반지름 = 창 높이의 절반, 반원 두 개가
            // 릴 중심(312.5·627.5)에 앉는다. 네 귀퉁이가 원본 라벨 곡선과 정확히 맞는다.
            val openOuter = capsulePts(WIN_X0, WIN_X1, WIN_Y0, WIN_Y1, WIN_R, ARC_SEG)
            val openInner = capsulePts(WIN_X0 + CHAMFER, WIN_X1 - CHAMFER, WIN_Y0 + CHAMFER, WIN_Y1 - CHAMFER, (WIN_R - CHAMFER).coerceAtLeast(1f), ARC_SEG)
            val openGlass = capsulePts(WIN_X0 + 1.5f, WIN_X1 - 1.5f, WIN_Y0 + 1.5f, WIN_Y1 - 1.5f, (WIN_R - 1.5f).coerceAtLeast(1f), ARC_SEG)

            // 바깥 테두리(카세트 사각)까지 — 사진을 그대로 샘플링하는 고리
            add(front()) {
                val cx = (WIN_X0 + WIN_X1) / 2f
                val cy = (WIN_Y0 + WIN_Y1) / 2f
                for (i in openOuter.indices) {
                    val a = openOuter[i]
                    val b = openOuter[(i + 1) % openOuter.size]
                    val ao = rectRay(cx, cy, a[0], a[1], CASS_X0, CASS_X1, CASS_Y0, CASS_Y1)
                    val bo = rectRay(cx, cy, b[0], b[1], CASS_X0, CASS_X1, CASS_Y0, CASS_Y1)
                    quad(
                        floatArrayOf(x(a[0]), y(a[1]), cz), floatArrayOf(x(b[0]), y(b[1]), cz),
                        floatArrayOf(x(bo[0]), y(bo[1]), cz), floatArrayOf(x(ao[0]), y(ao[1]), cz),
                        floatArrayOf(u(a[0]), tv(a[1])), floatArrayOf(u(b[0]), tv(b[1])),
                        floatArrayOf(u(bo[0]), tv(bo[1])), floatArrayOf(u(ao[0]), tv(ao[1])),
                        floatArrayOf(0f, 0f, 1f),
                    )
                }
            }

            // 창 테두리 안쪽 면 — 실제 플라스틱 두께(비스듬한 턱). 빛을 받아 위는 밝고 아래는 어둡다
            val chamferZ = cz - CHAMFER_Z
            add(Group(0, 0, -1, true, floatArrayOf(0.155f, 0.120f, 0.085f, 1f), false)) {
                for (i in openOuter.indices) {
                    val a = openOuter[i]
                    val b = openOuter[(i + 1) % openOuter.size]
                    val ai = openInner[i]
                    val bi = openInner[(i + 1) % openInner.size]
                    quad(
                        floatArrayOf(x(a[0]), y(a[1]), cz), floatArrayOf(x(b[0]), y(b[1]), cz),
                        floatArrayOf(x(bi[0]), y(bi[1]), chamferZ), floatArrayOf(x(ai[0]), y(ai[1]), chamferZ),
                        floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 1f), floatArrayOf(0f, 1f),
                        edgeNormal(a[0], a[1], b[0], b[1]),
                    )
                }
            }

            // ---- 테이프 창 우물 — 창 테두리를 따라 내려간 벽 ----
            val wellBack = cz - WIN_Z
            add(Group(0, 0, TEX_METAL, true, floatArrayOf(0.15f, 0.14f, 0.13f, 1f), false)) {
                for (i in openInner.indices) {
                    val a = openInner[i]
                    val b = openInner[(i + 1) % openInner.size]
                    quad(
                        floatArrayOf(x(a[0]), y(a[1]), chamferZ), floatArrayOf(x(b[0]), y(b[1]), chamferZ),
                        floatArrayOf(x(b[0]), y(b[1]), wellBack), floatArrayOf(x(a[0]), y(a[1]), wellBack),
                        floatArrayOf(u(a[0]), 0f), floatArrayOf(u(b[0]), 0f),
                        floatArrayOf(u(b[0]), 0.3f), floatArrayOf(u(a[0]), 0.3f),
                        edgeNormal(a[0], a[1], b[0], b[1]),
                    )
                }
            }
            // 우물 바닥 — 창 모양 그대로의 부채꼴
            add(Group(0, 0, TEX_METAL, true, floatArrayOf(0.10f, 0.095f, 0.09f, 1f), false)) {
                fan(openInner, (WIN_X0 + WIN_X1) / 2f, (WIN_Y0 + WIN_Y1) / 2f, wellBack)
            }

            // ---- 테이프 (우물 안 실제 깊이) ----
            // 릴은 알약 창 안쪽에서만 그린다 (clip) — 창 밖으로 삐져나와 깨지는 일이 없다
            add(Group(0, 0, TEX_PACK, false, floatArrayOf(1f, 1f, 1f, 1f), true, 1,
                floatArrayOf(x(REEL_X0), y(REEL_Y), wellBack + 10f), clip = true)) {
                discQuad(v, x(REEL_X0), y(REEL_Y), wellBack + 10f, 120f)
            }
            add(Group(0, 0, TEX_PACK, false, floatArrayOf(1f, 1f, 1f, 1f), true, 2,
                floatArrayOf(x(REEL_X1), y(REEL_Y), wellBack + 10f), clip = true)) {
                discQuad(v, x(REEL_X1), y(REEL_Y), wellBack + 10f, 120f)
            }
            add(Group(0, 0, TEX_HUB_L, false, floatArrayOf(1f, 1f, 1f, 1f), true, 1, clip = true)) {
                discQuad(v, x(REEL_X0), y(REEL_Y), wellBack + 10.6f, HUB_R)
            }
            add(Group(0, 0, TEX_HUB_R, false, floatArrayOf(1f, 1f, 1f, 1f), true, 2, clip = true)) {
                discQuad(v, x(REEL_X1), y(REEL_Y), wellBack + 10.6f, HUB_R)
            }

            // ---- 투명 플라스틱 창 — 안쪽 아크릴판 + 바깥 유리(반사 띠가 기울면 지나간다) ----
            add(Group(0, 0, -1, false, floatArrayOf(1f, 1f, 1f, 0.055f), true, glass = 1)) {
                fan(openGlass, (WIN_X0 + WIN_X1) / 2f, (WIN_Y0 + WIN_Y1) / 2f, cz + 1.5f)
            }
            add(Group(0, 0, -1, false, floatArrayOf(1f, 1f, 1f, 0.16f), true, glass = 2)) {
                fan(openGlass, (WIN_X0 + WIN_X1) / 2f, (WIN_Y0 + WIN_Y1) / 2f, cz + 3.6f)
            }

            val data = FloatArray(v.size)
            for (i in v.indices) data[i] = v[i]
            val buf: FloatBuffer = ByteBuffer.allocateDirect(data.size * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer()
            buf.put(data).position(0)
            val ids = IntArray(1)
            GLES30.glGenBuffers(1, ids, 0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, ids[0])
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, buf, GLES30.GL_STATIC_DRAW)
            return ids[0]
        }

        /**
         * 양끝이 반원인 알약(스타디움) 둘레 점들 — 사진 좌표(px). 반지름 r 이 창 높이의 절반이면
         * 양끝이 꽉 찬 반원이 되어, 사진 속 카세트 창 곡선과 그대로 겹친다.
         * 오른쪽 반원(위→아래) → 왼쪽 반원(위→아래) 순서로 한 바퀀 돈다.
         */
        private fun capsulePts(
            x0: Float, x1: Float, y0: Float, y1: Float, r: Float, perArc: Int,
        ): List<FloatArray> {
            val cy = (y0 + y1) / 2f
            val rr = minOf(r, (y1 - y0) / 2f, (x1 - x0) / 2f)
            val out = ArrayList<FloatArray>(perArc * 2 + 4)
            for (i in 0..perArc) {
                val a = Math.toRadians(-90.0 + 180.0 * i / perArc)
                out.add(
                    floatArrayOf(
                        (x1 - rr + rr * kotlin.math.cos(a)).toFloat(),
                        (cy + rr * kotlin.math.sin(a)).toFloat(),
                    ),
                )
            }
            if (rr < (y1 - y0) / 2f - 0.01f) {
                out.add(floatArrayOf(x1 - rr, y1))
                out.add(floatArrayOf(x0 + rr, y1))
            }
            for (i in 0..perArc) {
                val a = Math.toRadians(90.0 + 180.0 * i / perArc)
                out.add(
                    floatArrayOf(
                        (x0 + rr + rr * kotlin.math.cos(a)).toFloat(),
                        (cy + rr * kotlin.math.sin(a)).toFloat(),
                    ),
                )
            }
            if (rr < (y1 - y0) / 2f - 0.01f) {
                out.add(floatArrayOf(x0 + rr, y0))
                out.add(floatArrayOf(x1 - rr, y0))
            }
            return out
        }

        /** 중심에서 그 점 방향으로 쏜 광선이 사각 테두리와 만나는 점 (사진 좌표) */
        private fun rectRay(
            cx: Float, cy: Float, px: Float, py: Float,
            x0: Float, x1: Float, y0: Float, y1: Float,
        ): FloatArray {
            val dx = px - cx
            val dy = py - cy
            if (kotlin.math.abs(dx) < 1e-4f && kotlin.math.abs(dy) < 1e-4f) return floatArrayOf(px, py)
            var t = Float.MAX_VALUE
            if (kotlin.math.abs(dx) > 1e-4f) {
                val tx = (if (dx > 0f) x1 - cx else x0 - cx) / dx
                if (tx > 0f) t = minOf(t, tx)
            }
            if (kotlin.math.abs(dy) > 1e-4f) {
                val ty = (if (dy > 0f) y1 - cy else y0 - cy) / dy
                if (ty > 0f) t = minOf(t, ty)
            }
            if (t == Float.MAX_VALUE) return floatArrayOf(px, py)
            return floatArrayOf(cx + dx * t, cy + dy * t)
        }

        /** 창 둘레 조각의 바깥쪽 법선 (벽·턱이 빛을 받는 방향) */
        private fun edgeNormal(ax: Float, ay: Float, bx: Float, by: Float): FloatArray {
            val dx = bx - ax
            val dy = by - ay
            var nx = dy
            var ny = -dx
            val cx = (WIN_X0 + WIN_X1) / 2f
            val cy = (WIN_Y0 + WIN_Y1) / 2f
            val mx = (ax + bx) / 2f - cx
            val my = (ay + by) / 2f - cy
            if (nx * mx + ny * my < 0f) {
                nx = -nx
                ny = -ny
            }
            val len = kotlin.math.sqrt(nx * nx + ny * ny).coerceAtLeast(1e-4f)
            return floatArrayOf(nx / len, -ny / len, 0f)
        }

        private fun discQuad(v: ArrayList<Float>, cx: Float, cy: Float, z: Float, r: Float) {
            val p00 = floatArrayOf(cx - r, cy + r, z)
            val p10 = floatArrayOf(cx + r, cy + r, z)
            val p11 = floatArrayOf(cx + r, cy - r, z)
            val p01 = floatArrayOf(cx - r, cy - r, z)
            val t00 = floatArrayOf(0f, 0f)
            val t10 = floatArrayOf(1f, 0f)
            val t11 = floatArrayOf(1f, 1f)
            val t01 = floatArrayOf(0f, 1f)
            val n = floatArrayOf(0f, 0f, 1f)
            for (idx in intArrayOf(0, 1, 2, 0, 2, 3)) {
                val p = arrayOf(p00, p10, p11, p01)[idx]
                val t = arrayOf(t00, t10, t11, t01)[idx]
                v.add(p[0]); v.add(p[1]); v.add(p[2])
                v.add(t[0]); v.add(t[1])
                v.add(n[0]); v.add(n[1]); v.add(n[2])
            }
        }
    }

    companion object {
        const val W = 941f
        const val H = 1672f

        /** 사진(941×1672) 위·아래로 더 이어 붙이는 금속 — 화면 끝까지 하나의 데크로 채운다 */
        const val DECK_Y0 = -260f
        const val DECK_Y1 = H + 260f
        /** 연장 금속 길이(사진 단위)와 그 텍스처 줄 수 */
        const val SKIRT_LEN = 260f
        const val SKIRT_ROWS = 96

        // 카세트 몸체 — 라벨까지 통째로 홈 안에 앉는다 (사진 실측: 도어·라벨 포함 영역)
        const val CASS_X0 = 88f
        const val CASS_X1 = 852f
        const val CASS_Y0 = 395f
        const val CASS_Y1 = 820f
        /** 카세트 앞면의 z — 데크 앞면(z=0)보다 10단위 들어간 홈 안 (라벨 글자를 가리는 벽이 없다) */
        const val CZ0 = -10f
        /** 카세트 껍질 두께 — 사진 단위 50 ≈ 실제 5mm */
        const val THICK = 50f
        // 테이프 창 — 사진(deck_base.jpg)에서 잰 값. 끝 반지름 = 높이의 절반(알약 모양)
        const val WIN_X0 = 237f
        const val WIN_X1 = 705f
        const val WIN_Y0 = 585f
        const val WIN_Y1 = 736f
        const val WIN_R = 75.5f
        /** 창 테두리 안쪽 플라스틱 턱의 폭과 깊이 (사진 단위) */
        const val CHAMFER = 6f
        const val CHAMFER_Z = 3.5f
        /** 반원 하나를 나누는 조각 수 — 26 이면 곡선이 눈에 매끈하다 */
        const val ARC_SEG = 26
        val WINDOW_RECT = floatArrayOf(WIN_X0, WIN_Y0, WIN_X1, WIN_Y1)
        const val REEL_X0 = 312.5f
        const val REEL_X1 = 627.5f
        const val REEL_Y = 660f
        const val HUB_R = 80f

        /** 테이프 창 우물 깊이 — 카세트 두께 안쪽 */
        const val WIN_Z = 26f
        const val DEPTH = 120f

        /**
         * 릴 회전 — 셰이더가 텍스처 UV 를 돌리는 각(라디안).
         * GL 셰이더는 uv' = R(rot)·(uv-0.5)+0.5 로 샘플링하므로, 그림은 정확히 반대(−rot)로 돈다.
         * 2D 화면은 Compose rotate(+각) = 시계 방향이므로, 같은 방향이 되도록 부호를 뒤집는다.
         */
        fun uvRot(deg: Float): Float = -Math.toRadians(deg.toDouble()).toFloat()

        private val LIGHTS_DIR = floatArrayOf(
            -0.5f, 0.8f, 1.0f,
            0.95f, -0.3f, 0.5f,
            0.1f, 1.0f, 0.25f,
        )
        private val LIGHTS_COL = floatArrayOf(
            0.95f, 0.90f, 0.82f,
            0.16f, 0.20f, 0.26f,
            0.22f, 0.22f, 0.24f,
        )
        private val SPEC = floatArrayOf(
            0.55f, 0.52f, 0.46f,
            0.10f, 0.12f, 0.14f,
            0.14f, 0.14f, 0.14f,
        )
    }
}

/** 그림 파일을 GL 텍스처로 */
object GL {
    fun load(app: Context, resId: Int): Int {
        val opts = android.graphics.BitmapFactory.Options()
        opts.inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        val bmp = android.graphics.BitmapFactory.decodeResource(app.resources, resId, opts)
            ?: return 0
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_REPEAT)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        bmp.recycle()
        return ids[0]
    }
}
