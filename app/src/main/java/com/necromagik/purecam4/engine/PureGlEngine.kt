package com.necromagik.purecam4.engine

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean

class PureGlEngine(
    private val onCameraSurfaceReady: (SurfaceTexture) -> Unit
) {
    private val glThread = HandlerThread("PureGlThread").apply { start() }
    private val glHandler = Handler(glThread.looper)

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var programId = 0
    private var oesTextureId = 0
    private var uTexMatrixLoc = -1
    private var uScaleLoc = -1

    private var cameraSurfaceTexture: SurfaceTexture? = null
    private val texMatrix = FloatArray(16)
    private val hasNewFrame = AtomicBoolean(false)

    @Volatile private var isRunning = false
    @Volatile private var viewWidth = 0
    @Volatile private var viewHeight = 0
    @Volatile private var bufferWidth = 1440
    @Volatile private var bufferHeight = 1080
    @Volatile private var gpuZoom = 1.0f
    @Volatile private var hasSurface = false

    private val quadVertices: FloatBuffer = ByteBuffer
        .allocateDirect(4 * 4 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            // X, Y, U, V
            put(
                floatArrayOf(
                    -1f, -1f, 0f, 0f,
                    1f, -1f, 1f, 0f,
                    -1f,  1f, 0f, 1f,
                    1f,  1f, 1f, 1f
                )
            )
            position(0)
        }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isRunning) return
            renderFrame()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun setCameraBufferSize(width: Int, height: Int) {
        bufferWidth = width
        bufferHeight = height
        glHandler.post {
            cameraSurfaceTexture?.setDefaultBufferSize(width, height)
        }
    }

    fun setGpuZoom(zoom: Float) {
        gpuZoom = zoom.coerceAtLeast(1.0f)
    }

    fun attachSurface(surface: Surface, width: Int, height: Int) {
        glHandler.post {
            viewWidth = width
            viewHeight = height
            if (eglDisplay == EGL14.EGL_NO_DISPLAY) {
                initEglCore()
                initGlPipeline()
            }
            destroyWindowSurface()
            val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, surface, surfaceAttribs, 0)
            hasSurface = true
            EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)

            if (cameraSurfaceTexture == null) {
                cameraSurfaceTexture = SurfaceTexture(oesTextureId).apply {
                    setDefaultBufferSize(bufferWidth, bufferHeight)
                    setOnFrameAvailableListener({ hasNewFrame.set(true) }, glHandler)
                }
                onCameraSurfaceReady(cameraSurfaceTexture!!)
            }

            if (!isRunning) {
                isRunning = true
                Choreographer.getInstance().postFrameCallback(frameCallback)
            }
        }
    }

    fun resize(width: Int, height: Int) {
        glHandler.post {
            viewWidth = width
            viewHeight = height
        }
    }

    fun detachSurface() {
        glHandler.post {
            hasSurface = false
            isRunning = false
            Choreographer.getInstance().removeFrameCallback(frameCallback)
            destroyWindowSurface()
        }
    }

    fun release() {
        glHandler.post {
            isRunning = false
            Choreographer.getInstance().removeFrameCallback(frameCallback)
            cameraSurfaceTexture?.release()
            cameraSurfaceTexture = null
            destroyWindowSurface()
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (eglContext != EGL14.EGL_NO_CONTEXT) {
                    EGL14.eglDestroyContext(eglDisplay, eglContext)
                }
                EGL14.eglTerminate(eglDisplay)
            }
            eglDisplay = EGL14.EGL_NO_DISPLAY
            eglContext = EGL14.EGL_NO_CONTEXT
            glThread.quitSafely()
        }
    }

    private fun renderFrame() {
        if (!hasSurface || !isRunning || eglSurface == EGL14.EGL_NO_SURFACE || viewWidth <= 0 || viewHeight <= 0) return

        val st = cameraSurfaceTexture ?: return
        if (hasNewFrame.compareAndSet(true, false)) {
            try {
                st.updateTexImage()
                st.getTransformMatrix(texMatrix)
            } catch (e: Exception) {
                Log.w("PureGlEngine", "updateTexImage skipped: ${e.message}")
                return
            }
        }

        GLES30.glViewport(0, 0, viewWidth, viewHeight)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        GLES30.glUseProgram(programId)

        val bufferRatio = bufferHeight.toFloat() / bufferWidth.toFloat()
        val viewRatio = viewWidth.toFloat() / viewHeight.toFloat()
        var scaleX = 1f
        var scaleY = 1f
        if (viewRatio > bufferRatio) {
            scaleY = viewRatio / bufferRatio
        } else {
            scaleX = bufferRatio / viewRatio
        }
        scaleX *= gpuZoom
        scaleY *= gpuZoom

        GLES30.glUniformMatrix4fv(uTexMatrixLoc, 1, false, texMatrix, 0)
        GLES30.glUniform2f(uScaleLoc, scaleX, scaleY)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)

        quadVertices.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, quadVertices)

        quadVertices.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, quadVertices)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        // Единственный корректный вызов eglSwapBuffers в конце кадра
        if (!EGL14.eglSwapBuffers(eglDisplay, eglSurface)) {
            hasSurface = false
        }
    }

    private fun initEglCore() {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        EGL14.eglInitialize(eglDisplay, version, 0, version, 1)

        val attribList = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, 0x0040, // EGL_OPENGL_ES3_BIT_KHR
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, 1, numConfigs, 0)
        eglConfig = configs[0]

        val contextAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 3,
            EGL14.EGL_NONE
        )
        eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
    }

    private fun initGlPipeline() {
        val dummyPbuffer = EGL14.eglCreatePbufferSurface(
            eglDisplay, eglConfig, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0
        )
        EGL14.eglMakeCurrent(eglDisplay, dummyPbuffer, dummyPbuffer, eglContext)

        val vs = compileShader(GLES30.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        programId = GLES30.glCreateProgram().also {
            GLES30.glAttachShader(it, vs)
            GLES30.glAttachShader(it, fs)
            GLES30.glLinkProgram(it)
        }
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)

        uTexMatrixLoc = GLES30.glGetUniformLocation(programId, "uTexMatrix")
        uScaleLoc = GLES30.glGetUniformLocation(programId, "uScale")

        val texIds = IntArray(1)
        GLES30.glGenTextures(1, texIds, 0)
        oesTextureId = texIds[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(eglDisplay, dummyPbuffer)
    }

    private fun destroyWindowSurface() {
        if (eglSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(eglDisplay, eglSurface)
            eglSurface = EGL14.EGL_NO_SURFACE
        }
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        return shader
    }

    companion object {
        private const val VERTEX_SHADER = """#version 300 es
            layout(location = 0) in vec2 aPosition;
            layout(location = 1) in vec2 aTexCoord;
            uniform mat4 uTexMatrix;
            uniform vec2 uScale;
            out vec2 vTexCoord;
            void main() {
                gl_Position = vec4(aPosition * uScale, 0.0, 1.0);
                vTexCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
            }
        """

        private const val FRAGMENT_SHADER = """#version 300 es
            #extension GL_OES_EGL_image_external_essl3 : require
            precision mediump float;
            in vec2 vTexCoord;
            uniform samplerExternalOES sTexture;
            out vec4 fragColor;
            void main() {
                fragColor = texture(sTexture, vTexCoord);
            }
        """
    }
}