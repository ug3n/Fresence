package app.fresence.card.media.dust

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES30
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.viewinterop.AndroidView
import app.fresence.media.LogError
import app.fresence.uikit.snapshot.snapshotFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

private const val GRAIN_FLOATS = 10
private const val FLOAT_BYTES = 4
private const val GLES_VERSION = 3
private const val CONTEXT_PRIORITY_EXTENSION = "EGL_IMG_context_priority"
private const val EGL_CONTEXT_PRIORITY_LEVEL_IMG = 0x3100
private const val EGL_CONTEXT_PRIORITY_LOW_IMG = 0x3103

private const val VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec4 rect;
layout(location = 1) in vec2 timing;
layout(location = 2) in vec4 motion;
uniform float progress;
uniform vec2 view;
uniform vec2 margin;
uniform vec2 image;
uniform float shrink;
flat out vec4 uv;
flat out vec2 extent;
flat out float side;
flat out float alpha;
void main() {
    float local = progress - timing.x;
    float fraction = local / timing.y;
    vec2 size = rect.zw - rect.xy;
    vec2 center = (rect.xy + rect.zw) * 0.5;
    uv = rect / image.xyxy;
    if (local <= 0.0) {
        extent = size * 0.5;
        alpha = 1.0;
    } else if (fraction >= 1.0) {
        extent = vec2(0.0);
        side = 1.0;
        alpha = 0.0;
        gl_PointSize = 1.0;
        gl_Position = vec4(-2.0, -2.0, 0.0, 1.0);
        return;
    } else {
        center += motion.xy * local + motion.zw * local * local * 0.5;
        extent = vec2(size.x * 0.5 * (1.0 - shrink * fraction));
        alpha = 1.0 - fraction * fraction;
    }
    side = max(2.0 * max(extent.x, extent.y), 1.0);
    vec2 at = center + margin;
    gl_PointSize = side;
    gl_Position = vec4(at.x / view.x * 2.0 - 1.0, 1.0 - at.y / view.y * 2.0, 0.0, 1.0);
}
"""

private const val FRAGMENT_SHADER = """#version 300 es
precision highp float;
uniform sampler2D photo;
flat in vec4 uv;
flat in vec2 extent;
flat in float side;
flat in float alpha;
out vec4 color;
void main() {
    vec2 q = (gl_PointCoord - 0.5) * side;
    if (abs(q.x) > extent.x || abs(q.y) > extent.y) discard;
    color = texture(photo, mix(uv.xy, uv.zw, q / (2.0 * extent) + 0.5)) * alpha;
}
"""

internal class DustGl(private val logWarn: LogError) : DustRenderer {
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("dust-gl").apply { start() }
    private val gl = Handler(thread.looper)
    private val drawQueued = AtomicBoolean(false)

    @Volatile private var progress = Float.NaN
    override var failed by mutableStateOf(false)
        private set

    private var display = EGL14.EGL_NO_DISPLAY
    private var context = EGL14.EGL_NO_CONTEXT
    private var config: EGLConfig? = null
    private var pbuffer = EGL14.EGL_NO_SURFACE
    private var window = EGL14.EGL_NO_SURFACE
    private var program = 0
    private var buffer = 0
    private var texture = 0
    private var grains = 0
    private var image = floatArrayOf(1f, 1f)
    private var margin = floatArrayOf(0f, 0f)
    private var view = intArrayOf(1, 1)
    private var uProgress = -1
    private var uView = -1
    private var uMargin = -1
    private var uImage = -1
    private var gone = false

    init {
        onGl("setup") { setup() }
    }

    override fun load(image: ImageBitmap, grains: DustGrains) {
        val bitmap = image.asAndroidBitmap()
        onGl("load") { upload(bitmap, grains) }
    }

    @Composable
    override fun Show(progress: () -> Float, onFirstFrame: () -> Unit, modifier: Modifier) {
        val firstFrame by rememberUpdatedState(onFirstFrame)
        val latest by rememberUpdatedState(progress)
        AndroidView(
            factory = { context ->
                TextureView(context).apply {
                    isOpaque = false
                    surfaceTextureListener = Surface { firstFrame() }
                }
            },
            modifier,
        )
        LaunchedEffect(Unit) { snapshotFlow { latest() }.collect { draw(it) } }
    }

    fun release() {
        if (!gl.post {
                teardown()
                thread.quitSafely()
            }
        ) {
            thread.quitSafely()
        }
    }

    private fun draw(at: Float) {
        progress = at
        if (drawQueued.compareAndSet(false, true)) {
            onGl("draw") {
                drawQueued.set(false)
                render()
            }
        }
    }

    private inner class Surface(private val onFirstFrame: () -> Unit) : TextureView.SurfaceTextureListener {
        private var announced = false

        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
            onGl("surface") {
                attach(surface, width, height)
                render()
            }
        }

        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
            onGl("resize") {
                view = intArrayOf(width, height)
                render()
            }
        }

        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
            if (!gl.post {
                    detach()
                    surface.release()
                }
            ) {
                surface.release()
            }
            return false
        }

        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
            if (announced) return
            announced = true
            onFirstFrame()
        }
    }

    private fun onGl(stage: String, block: () -> Unit) {
        gl.post {
            if (gone) return@post
            try {
                block()
            } catch (e: RuntimeException) {
                fail(stage, e)
            }
        }
    }

    private fun fail(stage: String, error: Throwable) {
        disabled = true
        teardown()
        main.post {
            failed = true
            logWarn("ui_dust_gl_failed", arrayOf("stage" to stage), error)
        }
    }

    private fun setup() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY) { "no egl display" }
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize ${EGL14.eglGetError()}" }
        val configs = arrayOfNulls<EGLConfig>(1)
        val found = IntArray(1)
        val wanted = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE,
        )
        check(EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, found, 0) && found[0] > 0) { "eglChooseConfig ${EGL14.eglGetError()}" }
        config = configs[0]
        val yields = EGL14.eglQueryString(display, EGL14.EGL_EXTENSIONS).orEmpty().contains(CONTEXT_PRIORITY_EXTENSION)
        val attributes = if (yields) {
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, GLES_VERSION, EGL_CONTEXT_PRIORITY_LEVEL_IMG, EGL_CONTEXT_PRIORITY_LOW_IMG, EGL14.EGL_NONE)
        } else {
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, GLES_VERSION, EGL14.EGL_NONE)
        }
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, attributes, 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext ${EGL14.eglGetError()}" }
        pbuffer = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        check(pbuffer != EGL14.EGL_NO_SURFACE) { "eglCreatePbufferSurface ${EGL14.eglGetError()}" }
        current(pbuffer)
        program = link(compile(GLES30.GL_VERTEX_SHADER, VERTEX_SHADER), compile(GLES30.GL_FRAGMENT_SHADER, FRAGMENT_SHADER))
        GLES30.glUseProgram(program)
        uProgress = GLES30.glGetUniformLocation(program, "progress")
        uView = GLES30.glGetUniformLocation(program, "view")
        uMargin = GLES30.glGetUniformLocation(program, "margin")
        uImage = GLES30.glGetUniformLocation(program, "image")
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "shrink"), DUST_SHRINK)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "photo"), 0)
        val names = IntArray(1)
        GLES30.glGenBuffers(1, names, 0)
        buffer = names[0]
        GLES30.glGenTextures(1, names, 0)
        texture = names[0]
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        checkGl("setup")
    }

    private fun upload(bitmap: Bitmap, dust: DustGrains) {
        val soft = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, false)
        checkNotNull(soft) { "bitmap copy failed" }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, soft, 0)
        if (soft !== bitmap) soft.recycle()
        val packed = ByteBuffer.allocateDirect(dust.count * GRAIN_FLOATS * FLOAT_BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (i in 0 until dust.count) {
            packed.put(dust.rects, i * 4, 4)
            packed.put(dust.start[i]).put(dust.life[i]).put(dust.vx[i]).put(dust.vy[i]).put(dust.ax[i]).put(dust.ay[i])
        }
        packed.flip()
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffer)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, packed.capacity() * FLOAT_BYTES, packed, GLES30.GL_STATIC_DRAW)
        val stride = GRAIN_FLOATS * FLOAT_BYTES
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 4, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, stride, 4 * FLOAT_BYTES)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 4, GLES30.GL_FLOAT, false, stride, 6 * FLOAT_BYTES)
        checkGl("upload")
        grains = dust.count
        image = floatArrayOf(dust.width.toFloat(), dust.height.toFloat())
        margin = floatArrayOf(dust.reach.left.toFloat(), dust.reach.top.toFloat())
        render()
    }

    private fun attach(surface: SurfaceTexture, width: Int, height: Int) {
        detach()
        window = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        check(window != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface ${EGL14.eglGetError()}" }
        view = intArrayOf(width, height)
        current(window)
    }

    private fun detach() {
        if (window == EGL14.EGL_NO_SURFACE) return
        if (pbuffer != EGL14.EGL_NO_SURFACE) current(pbuffer)
        EGL14.eglDestroySurface(display, window)
        window = EGL14.EGL_NO_SURFACE
    }

    private fun render() {
        val at = progress
        if (window == EGL14.EGL_NO_SURFACE || grains == 0 || at.isNaN()) return
        GLES30.glViewport(0, 0, view[0], view[1])
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glUniform1f(uProgress, at)
        GLES30.glUniform2f(uView, view[0].toFloat(), view[1].toFloat())
        GLES30.glUniform2f(uMargin, margin[0], margin[1])
        GLES30.glUniform2f(uImage, image[0], image[1])
        GLES30.glDrawArrays(GLES30.GL_POINTS, 0, grains)
        check(EGL14.eglSwapBuffers(display, window)) { "eglSwapBuffers ${EGL14.eglGetError()}" }
    }

    private fun teardown() {
        if (gone) return
        gone = true
        if (display == EGL14.EGL_NO_DISPLAY) return
        if (context != EGL14.EGL_NO_CONTEXT && pbuffer != EGL14.EGL_NO_SURFACE && EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)) {
            if (program != 0) GLES30.glDeleteProgram(program)
            if (buffer != 0) GLES30.glDeleteBuffers(1, intArrayOf(buffer), 0)
            if (texture != 0) GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
        }
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
        if (pbuffer != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, pbuffer)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
        window = EGL14.EGL_NO_SURFACE
        pbuffer = EGL14.EGL_NO_SURFACE
        context = EGL14.EGL_NO_CONTEXT
    }

    private fun current(surface: android.opengl.EGLSurface) {
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "eglMakeCurrent ${EGL14.eglGetError()}" }
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { "compile: ${GLES30.glGetShaderInfoLog(shader)}" }
        return shader
    }

    private fun link(vertex: Int, fragment: Int): Int {
        val linked = GLES30.glCreateProgram()
        GLES30.glAttachShader(linked, vertex)
        GLES30.glAttachShader(linked, fragment)
        GLES30.glLinkProgram(linked)
        GLES30.glDeleteShader(vertex)
        GLES30.glDeleteShader(fragment)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(linked, GLES30.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "link: ${GLES30.glGetProgramInfoLog(linked)}" }
        return linked
    }

    private fun checkGl(stage: String) {
        val error = GLES30.glGetError()
        check(error == GLES30.GL_NO_ERROR) { "$stage gl error $error" }
    }

    companion object {
        @Volatile var disabled = false
    }
}
