package com.hsh.mytape

import android.content.Context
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
 *  · 본체 옆·위·아래는 `metal_even` 브러시드 메탈에 실시간 조명
 *  · 카세트는 앞면에서 40단위 들어간 홈 안에 앉고, 테이프 창은 다시 60단위 파인 우물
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
            in vec3 aPos;
            in vec2 aUv;
            in vec3 aNrm;
            out vec2 vUv;
            out vec3 vNrm;
            out vec3 vWorld;
            void main() {
                vec3 pos = aPos;
                if (uScaleK > 0.0) pos = uCenter + (pos - uCenter) * uScaleK;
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

            in vec2 vUv;
            in vec3 vNrm;
            in vec3 vWorld;
            out vec4 frag;

            void main() {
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

        private var vbo = 0
        private val groups = ArrayList<Group>()
        private val tex = IntArray(6)
        private val TEX_FACE = 0
        private val TEX_METAL = 1
        private val TEX_PACK = 2
        private val TEX_HUB_L = 3
        private val TEX_HUB_R = 4
        private val TEX_GLASS = 5

        private val proj = FloatArray(16)
        private val view = FloatArray(16)
        private val model = FloatArray(16)
        private val eye = floatArrayOf(0f, 0f, DeckCam.CAMERA_Z)

        private var w = 1
        private var h = 1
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
            GLES30.glClearColor(0f, 0f, 0f, 0f)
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
                if (g.tex == TEX_FACE && tex[TEX_FACE] == 0) continue   // 아직 앞면이 안 왔다
                GLES30.glUniform1i(uLit, if (g.lit) 1 else 0)
                var rot = 0f
                if (g.reel == 1) rot = Math.toRadians(spinL.toDouble()).toFloat()
                if (g.reel == 2) rot = Math.toRadians(spinR.toDouble()).toFloat()
                GLES30.glUniform1f(uUvRot, rot)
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
        private fun uploadFace() {
            val f = face ?: return
            synchronized(f.lock) {
                try {
                    if (tex[TEX_FACE] == 0) {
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
                        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[TEX_FACE])
                        GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, f.bitmap)
                    }
                } catch (t: Throwable) {
                    faceError++
                    DebugLog.add("3D 앞면 텍스처 올리기 실패: ${t.message}")
                }
            }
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

            val front = { Group(0, 0, TEX_FACE, false, floatArrayOf(1f, 1f, 1f, 1f), false) }
            val metalCol = floatArrayOf(1f, 1f, 1f, 1f)

            // ---- 앞면 (카세트 홈 BAY 를 뺀 네 조각) ----
            photoQuad(front(), 0f, W, 0f, BAY_Y0, 0f)
            photoQuad(front(), 0f, W, BAY_Y1, H, 0f)
            photoQuad(front(), 0f, BAY_X0, BAY_Y0, BAY_Y1, 0f)
            photoQuad(front(), BAY_X1, W, BAY_Y0, BAY_Y1, 0f)

            // ---- 본체 옆·위·아래 (금속, 두께 DEPTH) ----
            val zf = 0f
            val zb = -DEPTH
            // 위
            add(Group(0, 0, TEX_METAL, true, metalCol, false)) {
                quad(
                    floatArrayOf(x(0f), y(0f), zf), floatArrayOf(x(W), y(0f), zf),
                    floatArrayOf(x(W), y(0f), zb), floatArrayOf(x(0f), y(0f), zb),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 0.2f), floatArrayOf(0f, 0.2f),
                    floatArrayOf(0f, 1f, 0f),
                )
            }
            // 아래
            add(Group(0, 0, TEX_METAL, true, metalCol, false)) {
                quad(
                    floatArrayOf(x(0f), y(H), zb), floatArrayOf(x(W), y(H), zb),
                    floatArrayOf(x(W), y(H), zf), floatArrayOf(x(0f), y(H), zf),
                    floatArrayOf(0f, 0.2f), floatArrayOf(1f, 0.2f), floatArrayOf(1f, 0f), floatArrayOf(0f, 0f),
                    floatArrayOf(0f, -1f, 0f),
                )
            }
            // 왼
            add(Group(0, 0, TEX_METAL, true, metalCol, false)) {
                quad(
                    floatArrayOf(x(0f), y(0f), zb), floatArrayOf(x(0f), y(H), zb),
                    floatArrayOf(x(0f), y(H), zf), floatArrayOf(x(0f), y(0f), zf),
                    floatArrayOf(0f, 0.2f), floatArrayOf(1f, 0.2f), floatArrayOf(1f, 0f), floatArrayOf(0f, 0f),
                    floatArrayOf(-1f, 0f, 0f),
                )
            }
            // 오른
            add(Group(0, 0, TEX_METAL, true, metalCol, false)) {
                quad(
                    floatArrayOf(x(W), y(0f), zf), floatArrayOf(x(W), y(H), zf),
                    floatArrayOf(x(W), y(H), zb), floatArrayOf(x(W), y(0f), zb),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 0.2f), floatArrayOf(0f, 0.2f),
                    floatArrayOf(1f, 0f, 0f),
                )
            }
            // 뒤
            add(Group(0, 0, -1, true, floatArrayOf(0.03f, 0.03f, 0.03f, 1f), false)) {
                quad(
                    floatArrayOf(x(W), y(0f), zb), floatArrayOf(x(0f), y(0f), zb),
                    floatArrayOf(x(0f), y(H), zb), floatArrayOf(x(W), y(H), zb),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 1f), floatArrayOf(0f, 1f),
                    floatArrayOf(0f, 0f, -1f),
                )
            }

            // ---- 홈 벽 (앞면 → 카세트 앞면) ----
            val cassetteZ = -BAY_Z
            // 천장 (아래를 봄)
            add(Group(0, 0, TEX_METAL, true, floatArrayOf(0.30f, 0.28f, 0.25f, 1f), false)) {
                quad(
                    floatArrayOf(x(BAY_X0), y(BAY_Y0), zf), floatArrayOf(x(BAY_X1), y(BAY_Y0), zf),
                    floatArrayOf(x(BAY_X1), y(BAY_Y0), cassetteZ), floatArrayOf(x(BAY_X0), y(BAY_Y0), cassetteZ),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 0.2f), floatArrayOf(0f, 0.2f),
                    floatArrayOf(0f, -1f, 0f),
                )
            }
            // 바닥
            add(Group(0, 0, TEX_METAL, true, floatArrayOf(0.30f, 0.28f, 0.25f, 1f), false)) {
                quad(
                    floatArrayOf(x(BAY_X0), y(BAY_Y1), cassetteZ), floatArrayOf(x(BAY_X1), y(BAY_Y1), cassetteZ),
                    floatArrayOf(x(BAY_X1), y(BAY_Y1), zf), floatArrayOf(x(BAY_X0), y(BAY_Y1), zf),
                    floatArrayOf(0f, 0.2f), floatArrayOf(1f, 0.2f), floatArrayOf(1f, 0f), floatArrayOf(0f, 0f),
                    floatArrayOf(0f, 1f, 0f),
                )
            }
            // 왼벽
            add(Group(0, 0, TEX_METAL, true, floatArrayOf(0.26f, 0.24f, 0.22f, 1f), false)) {
                quad(
                    floatArrayOf(x(BAY_X0), y(BAY_Y0), cassetteZ), floatArrayOf(x(BAY_X0), y(BAY_Y1), cassetteZ),
                    floatArrayOf(x(BAY_X0), y(BAY_Y1), zf), floatArrayOf(x(BAY_X0), y(BAY_Y0), zf),
                    floatArrayOf(0f, 0.2f), floatArrayOf(1f, 0.2f), floatArrayOf(1f, 0f), floatArrayOf(0f, 0f),
                    floatArrayOf(1f, 0f, 0f),
                )
            }
            // 오른벽
            add(Group(0, 0, TEX_METAL, true, floatArrayOf(0.26f, 0.24f, 0.22f, 1f), false)) {
                quad(
                    floatArrayOf(x(BAY_X1), y(BAY_Y0), zf), floatArrayOf(x(BAY_X1), y(BAY_Y1), zf),
                    floatArrayOf(x(BAY_X1), y(BAY_Y1), cassetteZ), floatArrayOf(x(BAY_X1), y(BAY_Y0), cassetteZ),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 0.2f), floatArrayOf(0f, 0.2f),
                    floatArrayOf(-1f, 0f, 0f),
                )
            }

            // ---- 카세트 앞면 (창 WIN 을 뺀 네 조각, 조금 더 들어가 있다) ----
            val cz = cassetteZ - 1f
            photoQuad(front(), CASS_X0, CASS_X1, CASS_Y0, WIN_Y0, cz)
            photoQuad(front(), CASS_X0, CASS_X1, WIN_Y1, CASS_Y1, cz)
            photoQuad(front(), CASS_X0, WIN_X0, WIN_Y0, WIN_Y1, cz)
            photoQuad(front(), WIN_X1, CASS_X1, WIN_Y0, WIN_Y1, cz)

            // ---- 테이프 창 우물 ----
            val wellBack = cz - WIN_Z
            add(Group(0, 0, TEX_METAL, true, floatArrayOf(0.16f, 0.15f, 0.14f, 1f), false)) {   // 천장
                quad(
                    floatArrayOf(x(WIN_X0), y(WIN_Y0), cz), floatArrayOf(x(WIN_X1), y(WIN_Y0), cz),
                    floatArrayOf(x(WIN_X1), y(WIN_Y0), wellBack), floatArrayOf(x(WIN_X0), y(WIN_Y0), wellBack),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 0.2f), floatArrayOf(0f, 0.2f),
                    floatArrayOf(0f, -1f, 0f),
                )
            }
            add(Group(0, 0, TEX_METAL, true, floatArrayOf(0.16f, 0.15f, 0.14f, 1f), false)) {   // 바닥
                quad(
                    floatArrayOf(x(WIN_X0), y(WIN_Y1), wellBack), floatArrayOf(x(WIN_X1), y(WIN_Y1), wellBack),
                    floatArrayOf(x(WIN_X1), y(WIN_Y1), cz), floatArrayOf(x(WIN_X0), y(WIN_Y1), cz),
                    floatArrayOf(0f, 0.2f), floatArrayOf(1f, 0.2f), floatArrayOf(1f, 0f), floatArrayOf(0f, 0f),
                    floatArrayOf(0f, 1f, 0f),
                )
            }
            add(Group(0, 0, TEX_METAL, true, floatArrayOf(0.14f, 0.13f, 0.12f, 1f), false)) {   // 왼벽
                quad(
                    floatArrayOf(x(WIN_X0), y(WIN_Y0), wellBack), floatArrayOf(x(WIN_X0), y(WIN_Y1), wellBack),
                    floatArrayOf(x(WIN_X0), y(WIN_Y1), cz), floatArrayOf(x(WIN_X0), y(WIN_Y0), cz),
                    floatArrayOf(0f, 0.2f), floatArrayOf(1f, 0.2f), floatArrayOf(1f, 0f), floatArrayOf(0f, 0f),
                    floatArrayOf(1f, 0f, 0f),
                )
            }
            add(Group(0, 0, TEX_METAL, true, floatArrayOf(0.14f, 0.13f, 0.12f, 1f), false)) {   // 오른벽
                quad(
                    floatArrayOf(x(WIN_X1), y(WIN_Y0), cz), floatArrayOf(x(WIN_X1), y(WIN_Y1), cz),
                    floatArrayOf(x(WIN_X1), y(WIN_Y1), wellBack), floatArrayOf(x(WIN_X1), y(WIN_Y0), wellBack),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 0.2f), floatArrayOf(0f, 0.2f),
                    floatArrayOf(-1f, 0f, 0f),
                )
            }
            // 창 바닥
            add(Group(0, 0, -1, false, floatArrayOf(0.06f, 0.05f, 0.05f, 1f), false)) {
                quad(
                    floatArrayOf(x(WIN_X0), y(WIN_Y0), wellBack), floatArrayOf(x(WIN_X1), y(WIN_Y0), wellBack),
                    floatArrayOf(x(WIN_X1), y(WIN_Y1), wellBack), floatArrayOf(x(WIN_X0), y(WIN_Y1), wellBack),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 1f), floatArrayOf(0f, 1f),
                    floatArrayOf(0f, 0f, 1f),
                )
            }

            // ---- 테이프 (우물 안 실제 깊이) ----
            add(Group(0, 0, TEX_PACK, false, floatArrayOf(1f, 1f, 1f, 1f), true, 1,
                floatArrayOf(x(REEL_X0), y(REEL_Y), wellBack + 14f))) {
                discQuad(v, x(REEL_X0), y(REEL_Y), wellBack + 14f, 120f)
            }
            add(Group(0, 0, TEX_PACK, false, floatArrayOf(1f, 1f, 1f, 1f), true, 2,
                floatArrayOf(x(REEL_X1), y(REEL_Y), wellBack + 14f))) {
                discQuad(v, x(REEL_X1), y(REEL_Y), wellBack + 14f, 120f)
            }
            add(Group(0, 0, TEX_HUB_L, false, floatArrayOf(1f, 1f, 1f, 1f), true, 1)) {
                discQuad(v, x(REEL_X0), y(REEL_Y), wellBack + 14.6f, HUB_R)
            }
            add(Group(0, 0, TEX_HUB_R, false, floatArrayOf(1f, 1f, 1f, 1f), true, 2)) {
                discQuad(v, x(REEL_X1), y(REEL_Y), wellBack + 14.6f, HUB_R)
            }

            // ---- 유리 ----
            add(Group(0, 0, -1, false, floatArrayOf(1f, 1f, 1f, 0.05f), true)) {
                quad(
                    floatArrayOf(x(WIN_X0), y(WIN_Y0), cz + 1.5f), floatArrayOf(x(WIN_X1), y(WIN_Y0), cz + 1.5f),
                    floatArrayOf(x(WIN_X1), y(WIN_Y1), cz + 1.5f), floatArrayOf(x(WIN_X0), y(WIN_Y1), cz + 1.5f),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 1f), floatArrayOf(0f, 1f),
                    floatArrayOf(0f, 0f, 1f),
                )
            }
            add(Group(0, 0, TEX_GLASS, false, floatArrayOf(1f, 1f, 1f, 0.75f), true)) {
                quad(
                    floatArrayOf(x(GLASS_X0), y(GLASS_Y0), cz + 2f), floatArrayOf(x(GLASS_X1), y(GLASS_Y0), cz + 2f),
                    floatArrayOf(x(GLASS_X1), y(GLASS_Y1), cz + 2f), floatArrayOf(x(GLASS_X0), y(GLASS_Y1), cz + 2f),
                    floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 1f), floatArrayOf(0f, 1f),
                    floatArrayOf(0f, 0f, 1f),
                )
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

        const val BAY_X0 = 86f
        const val BAY_X1 = 858f
        const val BAY_Y0 = 516f
        const val BAY_Y1 = 822f
        const val CASS_X0 = 90f
        const val CASS_X1 = 854f
        const val CASS_Y0 = 520f
        const val CASS_Y1 = 818f
        const val WIN_X0 = 235f
        const val WIN_X1 = 705f
        const val WIN_Y0 = 583f
        const val WIN_Y1 = 737f
        const val GLASS_X0 = 392f
        const val GLASS_X1 = 548f
        const val GLASS_Y0 = 622f
        const val GLASS_Y1 = 698f
        const val REEL_X0 = 312.5f
        const val REEL_X1 = 627.5f
        const val REEL_Y = 660f
        const val HUB_R = 80f

        const val BAY_Z = 40f
        const val WIN_Z = 60f
        const val DEPTH = 120f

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
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        bmp.recycle()
        return ids[0]
    }
}
