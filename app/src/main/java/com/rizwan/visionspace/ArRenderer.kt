package com.rizwan.visionspace

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.Surface
import com.google.ar.core.Camera
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.Pose
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Phase 1 renderer:
 * - ARCore owns the camera stream and world tracking.
 * - A world-locked rectangular panel is anchored 1.5 m in front of the camera.
 * - The panel is a placeholder surface; YouTube texture rendering is a later phase.
 */
class ArRenderer(
    private val statusCallback: (String) -> Unit
) : GLSurfaceView.Renderer {

    @Volatile private var session: Session? = null
    @Volatile private var placementRequested = false
    @Volatile private var screenWidth = 0.8f
    @Volatile private var displayRotation = Surface.ROTATION_0

    private var cameraTextureId = -1
    private var cameraTextureConfigured = false
    private var backgroundProgram = 0
    private var screenProgram = 0
    private var anchor: com.google.ar.core.Anchor? = null
    // Keep the last valid world pose so a brief ARCore anchor pause does not make the panel vanish.
    private var placedPose: Pose? = null
    private var surfaceWidth = 1
    private var surfaceHeight = 1
    private var lastStatus = ""

    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val model = FloatArray(16)
    private val viewModel = FloatArray(16)
    private val mvp = FloatArray(16)

    private val quadVertices = floatBuffer(floatArrayOf(
        -1f, -1f, 0f, 0f,
         1f, -1f, 1f, 0f,
        -1f,  1f, 0f, 1f,
         1f,  1f, 1f, 1f
    ))
    private val transformedUv = FloatArray(8)
    private val uvInput = floatBuffer(floatArrayOf(
        0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f
    ))
    private val uvOutput = floatBuffer(FloatArray(8))

    private val screenIndices = shortBuffer(shortArrayOf(0, 1, 2, 0, 2, 3))

    fun setSession(value: Session) {
        session = value
    }

    fun requestPlacement() {
        placementRequested = true
    }

    fun changeWidth(delta: Float) {
        screenWidth = (screenWidth + delta).coerceIn(0.4f, 2.0f)
    }

    fun setDisplayRotation(rotation: Int) {
        displayRotation = rotation
        try {
            session?.setDisplayGeometry(rotation, surfaceWidth, surfaceHeight)
        } catch (_: Exception) {
        }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        cameraTextureId = createExternalTexture()
        backgroundProgram = createProgram(BACKGROUND_VERTEX, BACKGROUND_FRAGMENT)
        screenProgram = createProgram(SCREEN_VERTEX, SCREEN_FRAGMENT)
        cameraTextureConfigured = false
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceWidth = width
        surfaceHeight = height
        GLES20.glViewport(0, 0, width, height)
        try {
            session?.setDisplayGeometry(displayRotation, width, height)
        } catch (_: Exception) {
        }
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val activeSession = session ?: return

        try {
            if (!cameraTextureConfigured && cameraTextureId != -1) {
                activeSession.setCameraTextureNames(intArrayOf(cameraTextureId))
                cameraTextureConfigured = true
            }
            val frame = activeSession.update()
            if (frame.hasDisplayGeometryChanged()) {
                activeSession.setDisplayGeometry(displayRotation, surfaceWidth, surfaceHeight)
            }

            drawCameraBackground(frame)

            val camera = frame.camera
            if (camera.trackingState != TrackingState.TRACKING) {
                // Never render with stale camera matrices: that makes a world-locked panel
                // appear to slide or change size while the camera pose is no longer valid.
                // Keep the anchor and last world pose; ARCore will resume it when tracking returns.
                if (placedPose != null) {
                    publishStatus("Tracking paused • Keep screen still and move phone slowly")
                } else {
                    publishStatus("Searching for tracking • Move phone slowly")
                }
                return
            }

            camera.getProjectionMatrix(projection, 0, 0.1f, 100f)
            camera.getViewMatrix(view, 0)

            if (placementRequested) {
                // Place in the camera's local forward direction, then preserve that pose in world space.
                val screenPose = camera.pose.compose(Pose.makeTranslation(0f, 0f, -1.5f))
                anchor?.detach()
                anchor = activeSession.createAnchor(screenPose)
                placedPose = screenPose
                placementRequested = false
                publishStatus("Screen placed • Keep moving slowly to stabilize")
            }

            val currentAnchor = anchor
            if (currentAnchor?.trackingState == TrackingState.STOPPED) {
                // STOPPED means this anchor is permanently invalid. Recreating it from
                // an old pose after ARCore has relocalized can place the panel in a
                // different coordinate map, making it jump or grow across the view.
                currentAnchor.detach()
                anchor = null
                placedPose = null
                publishStatus("Tracking reset • Place screen again")
            } else if (currentAnchor?.trackingState == TrackingState.TRACKING) {
                // Draw only from ARCore's currently tracked world anchor.
                placedPose = currentAnchor.pose
                drawVirtualScreen(currentAnchor.pose)
                publishStatus("Screen placed • World locked")
            } else if (currentAnchor?.trackingState == TrackingState.PAUSED) {
                // Keep the last world pose internally, but never draw it with uncertain tracking.
                publishStatus("Anchor paused • Move phone slowly to relocalize")
            } else {
                publishStatus("Tracking active • Tap PLACE SCREEN")
            }
        } catch (e: Exception) {
            publishStatus("AR frame error • ${e.localizedMessage ?: "retrying"}")
        }
    }

    private fun drawCameraBackground(frame: com.google.ar.core.Frame) {
        frame.transformDisplayUvCoords(uvInput, uvOutput)
        uvOutput.position(0)
        for (i in 0 until 8) transformedUv[i] = uvOutput.get(i)

        val program = backgroundProgram
        GLES20.glUseProgram(program)
        val position = GLES20.glGetAttribLocation(program, "a_Position")
        val texCoord = GLES20.glGetAttribLocation(program, "a_TexCoord")
        val texture = GLES20.glGetUniformLocation(program, "u_Texture")

        quadVertices.position(0)
        GLES20.glEnableVertexAttribArray(position)
        GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 16, quadVertices)
        quadVertices.position(2)
        val uvBuffer = floatBuffer(transformedUv)
        GLES20.glEnableVertexAttribArray(texCoord)
        // UVs are tightly packed (two floats per vertex), unlike the interleaved position buffer.
        GLES20.glVertexAttribPointer(texCoord, 2, GLES20.GL_FLOAT, false, 8, uvBuffer)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext_GL_TEXTURE_EXTERNAL_OES, cameraTextureId)
        GLES20.glUniform1i(texture, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(position)
        GLES20.glDisableVertexAttribArray(texCoord)
    }

    private fun drawVirtualScreen(screenPose: Pose) {
        screenPose.toMatrix(model, 0)
        Matrix.multiplyMM(viewModel, 0, view, 0, model, 0)
        Matrix.multiplyMM(mvp, 0, projection, 0, viewModel, 0)

        val width = screenWidth
        val height = width * 9f / 16f
        val vertices = floatBuffer(floatArrayOf(
            -width / 2f, -height / 2f, 0f,
             width / 2f, -height / 2f, 0f,
             width / 2f,  height / 2f, 0f,
            -width / 2f,  height / 2f, 0f
        ))

        GLES20.glUseProgram(screenProgram)
        val position = GLES20.glGetAttribLocation(screenProgram, "a_Position")
        val matrix = GLES20.glGetUniformLocation(screenProgram, "u_Mvp")
        val color = GLES20.glGetUniformLocation(screenProgram, "u_Color")

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)

        GLES20.glUniformMatrix4fv(matrix, 1, false, mvp, 0)
        GLES20.glUniform4f(color, 0.035f, 0.045f, 0.06f, 0.78f)
        vertices.position(0)
        GLES20.glEnableVertexAttribArray(position)
        GLES20.glVertexAttribPointer(position, 3, GLES20.GL_FLOAT, false, 12, vertices)
        screenIndices.position(0)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, 6, GLES20.GL_UNSIGNED_SHORT, screenIndices)
        GLES20.glDisableVertexAttribArray(position)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun publishStatus(message: String) {
        if (message != lastStatus) {
            lastStatus = message
            statusCallback(message)
        }
    }

    private fun createExternalTexture(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES11Ext_GL_TEXTURE_EXTERNAL_OES, ids[0])
        GLES20.glTexParameteri(GLES11Ext_GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext_GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext_GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext_GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return ids[0]
    }

    private fun createProgram(vertex: String, fragment: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertex)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragment)
        return GLES20.glCreateProgram().also { program ->
            GLES20.glAttachShader(program, vs)
            GLES20.glAttachShader(program, fs)
            GLES20.glLinkProgram(program)
            val status = IntArray(1)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
            if (status[0] == 0) {
                val log = GLES20.glGetProgramInfoLog(program)
                GLES20.glDeleteProgram(program)
                error("OpenGL program link failed: $log")
            }
        }
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            error("OpenGL shader compile failed: $log")
        }
        return shader
    }

    private fun floatBuffer(values: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(values)
            position(0)
        }

    private fun shortBuffer(values: ShortArray): ShortBuffer =
        ByteBuffer.allocateDirect(values.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().apply {
            put(values)
            position(0)
        }

    companion object {
        private const val GLES11Ext_GL_TEXTURE_EXTERNAL_OES = 0x8D65

        private const val BACKGROUND_VERTEX = """
            attribute vec4 a_Position;
            attribute vec2 a_TexCoord;
            varying vec2 v_TexCoord;
            void main() {
                gl_Position = a_Position;
                v_TexCoord = a_TexCoord;
            }
        """
        private const val BACKGROUND_FRAGMENT = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES u_Texture;
            varying vec2 v_TexCoord;
            void main() {
                gl_FragColor = texture2D(u_Texture, v_TexCoord);
            }
        """
        private const val SCREEN_VERTEX = """
            attribute vec4 a_Position;
            uniform mat4 u_Mvp;
            void main() {
                gl_Position = u_Mvp * a_Position;
            }
        """
        private const val SCREEN_FRAGMENT = """
            precision mediump float;
            uniform vec4 u_Color;
            void main() {
                gl_FragColor = u_Color;
            }
        """
    }
}
