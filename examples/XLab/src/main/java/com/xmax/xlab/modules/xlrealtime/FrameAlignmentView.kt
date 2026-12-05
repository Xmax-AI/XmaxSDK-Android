//
//  FrameAlignmentView.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package com.xmax.xlab.modules.xlrealtime

import ai.xmax.sdk.VideoContentMode
import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Draws the generated video and an optional matched camera inset in one GPU pass.
 *
 * @param context The Android view context.
 * @property frames The generated frames and their optional camera thumbnails.
 */
internal class FrameAlignmentView(
    context: Context,
    private val frames: FrameAlignmentFrames,
) : GLSurfaceView(context) {

    private val videoRenderer = VideoRenderer(frames, (12 * resources.displayMetrics.density).toInt(), ::requestRender)

    init {
        setEGLContextClientVersion(2)
        setRenderer(videoRenderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    /**
     * Updates the generated video's scaling when the camera layout changes.
     *
     * @param mode The camera page's fit or fill scaling.
     */
    fun updateContentMode(mode: VideoContentMode) {
        if (videoRenderer.contentMode != mode) {
            videoRenderer.contentMode = mode
            requestRender()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        frames.setRenderer(::requestRender)
    }

    override fun onDetachedFromWindow() {
        frames.setRenderer(null)
        super.onDetachedFromWindow()
    }

    /**
     * Uploads successive I420 results into reusable textures and draws complete output events.
     *
     * @property frames The display queue.
     * @property margin The inset margin in screen pixels.
     * @property wake Requests another render pass.
     */
    private class VideoRenderer(
        private val frames: FrameAlignmentFrames,
        private val margin: Int,
        private val wake: () -> Unit,
    ) : Renderer {
        @Volatile var contentMode = VideoContentMode.FIT

        private val vertices = vertices(-1f, -1f, -1f, 1f, 1f, -1f, 1f, 1f)
        private val coordinates = arrayOf(
            vertices(0f, 1f, 0f, 0f, 1f, 1f, 1f, 0f),
            vertices(1f, 1f, 0f, 1f, 1f, 0f, 0f, 0f),
            vertices(1f, 0f, 1f, 1f, 0f, 0f, 0f, 1f),
            vertices(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f),
        )
        private lateinit var result: VideoTextures
        private lateinit var inset: VideoTextures
        private var current: FrameAlignmentFrames.Output? = null
        private var position = 0
        private var uv = 0
        private var width = 0
        private var height = 0

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            val program = createProgram()
            GLES20.glUseProgram(program)
            position = GLES20.glGetAttribLocation(program, "position")
            uv = GLES20.glGetAttribLocation(program, "uv")
            GLES20.glEnableVertexAttribArray(position)
            GLES20.glEnableVertexAttribArray(uv)
            GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, vertices)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "planeY"), 0)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "planeU"), 1)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "planeV"), 2)
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)

            val textures = IntArray(6)
            GLES20.glGenTextures(textures.size, textures, 0)
            result = VideoTextures(textures[0], textures[1], textures[2])
            inset = VideoTextures(textures[3], textures[4], textures[5])
            current?.let(::upload)
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            this.width = width
            this.height = height
        }

        override fun onDrawFrame(gl: GL10?) {
            val next = frames.takeOutput()
            if (next != null) {
                upload(next)
                current = next
            }
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            val output = current ?: return

            val picture = output.result
            val mainSize = picture.scaledSize(width, height, contentMode)
            draw(result, picture, (width - mainSize.first) / 2, (height - mainSize.second) / 2, mainSize)
            output.input?.let { input ->
                val size = input.scaledSize((width * 0.32f).toInt(), (height * 0.42f).toInt(), VideoContentMode.FIT)
                val left = width - size.first - margin
                val bottom = margin
                drawBorder(left, bottom, size)
                draw(inset, input, left, bottom, size)
            }
            if (next != null) frames.frameDrawn(next.frameId)
            if (frames.hasPending()) wake()
        }

        private fun upload(
            output: FrameAlignmentFrames.Output,
        ) {
            result.upload(output.result)
            output.input?.let(inset::upload)
        }

        private fun draw(
            textures: VideoTextures,
            image: AlignmentVideo,
            left: Int,
            bottom: Int,
            size: Pair<Int, Int>,
        ) {
            GLES20.glViewport(left, bottom, size.first, size.second)
            textures.bind()
            val rotation = image.rotation / 90
            GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 0, coordinates[rotation and 3])
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        private fun drawBorder(
            left: Int,
            bottom: Int,
            size: Pair<Int, Int>,
        ) {
            GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
            GLES20.glScissor(left - 2, bottom - 2, size.first + 4, size.second + 4)
            GLES20.glClearColor(1f, 1f, 1f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        }

        private fun AlignmentVideo.scaledSize(
            availableWidth: Int,
            availableHeight: Int,
            mode: VideoContentMode,
        ): Pair<Int, Int> {
            val rotated = rotation % 180 != 0
            val displayWidth = if (rotated) height else width
            val displayHeight = if (rotated) width else height
            val widthScale = availableWidth.toFloat() / displayWidth
            val heightScale = availableHeight.toFloat() / displayHeight
            val scale = if (mode == VideoContentMode.FILL) maxOf(widthScale, heightScale) else minOf(widthScale, heightScale)
            return (displayWidth * scale).toInt() to (displayHeight * scale).toInt()
        }
    }

    /**
     * The three GLES textures of one video stream.
     *
     * @param y The luma texture handle.
     * @param u The U chroma texture handle.
     * @param v The V chroma texture handle.
     */
    private class VideoTextures(y: Int, u: Int, v: Int) {
        private val luma = PlaneTexture(y, 0)
        private val chromaU = PlaneTexture(u, 1)
        private val chromaV = PlaneTexture(v, 2)

        fun upload(
            image: AlignmentVideo,
        ) {
            val chromaWidth = (image.width + 1) / 2
            val chromaHeight = (image.height + 1) / 2
            luma.upload(image.y, image.width, image.height)
            chromaU.upload(image.u, chromaWidth, chromaHeight)
            chromaV.upload(image.v, chromaWidth, chromaHeight)
        }

        fun bind() {
            luma.bind()
            chromaU.bind()
            chromaV.bind()
        }
    }

    /**
     * A luminance texture with reusable direct storage for uploading the SDK's plane.
     *
     * @property texture The GLES texture handle.
     * @property unit The shader texture unit.
     */
    private class PlaneTexture(
        private val texture: Int,
        private val unit: Int,
    ) {
        private var width = 0
        private var height = 0
        private var staging: ByteBuffer? = null

        fun bind() {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        }

        fun upload(
            source: ByteBuffer,
            width: Int,
            height: Int,
        ) {
            val length = width * height
            val buffer = staging?.takeIf { it.capacity() >= length }
                ?: ByteBuffer.allocateDirect(length).also { staging = it }
            buffer.clear()
            buffer.put(source.duplicate())
            buffer.flip()
            bind()
            if (width != this.width || height != this.height) {
                this.width = width
                this.height = height
                val target = GLES20.GL_TEXTURE_2D
                GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexImage2D(target, 0, GLES20.GL_LUMINANCE, width, height, 0, GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, buffer)
            } else {
                GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, width, height, GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, buffer)
            }
        }
    }

    private companion object {
        fun vertices(vararg values: Float): FloatBuffer =
            ByteBuffer.allocateDirect(values.size * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
                .asFloatBuffer().apply { put(values); position(0) }

        fun createProgram(): Int {
            val vertex = compile(GLES20.GL_VERTEX_SHADER, """
                attribute vec2 position;
                attribute vec2 uv;
                varying vec2 sampleAt;
                void main() {
                    gl_Position = vec4(position, 0.0, 1.0);
                    sampleAt = uv;
                }
            """)
            val fragment = compile(GLES20.GL_FRAGMENT_SHADER, """
                precision mediump float;
                varying vec2 sampleAt;
                uniform sampler2D planeY;
                uniform sampler2D planeU;
                uniform sampler2D planeV;
                void main() {
                    float y = 1.164 * (texture2D(planeY, sampleAt).r - 16.0 / 255.0);
                    float u = texture2D(planeU, sampleAt).r - 128.0 / 255.0;
                    float v = texture2D(planeV, sampleAt).r - 128.0 / 255.0;
                    gl_FragColor = vec4(y + 1.596 * v, y - 0.392 * u - 0.813 * v, y + 2.017 * u, 1.0);
                }
            """)
            val program = GLES20.glCreateProgram()
            GLES20.glAttachShader(program, vertex)
            GLES20.glAttachShader(program, fragment)
            GLES20.glLinkProgram(program)
            GLES20.glDeleteShader(vertex)
            GLES20.glDeleteShader(fragment)
            val status = IntArray(1)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
            check(status[0] == GLES20.GL_TRUE) { GLES20.glGetProgramInfoLog(program) }
            return program
        }

        fun compile(type: Int, source: String): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
            val status = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
            check(status[0] == GLES20.GL_TRUE) { GLES20.glGetShaderInfoLog(shader) }
            return shader
        }
    }
}
