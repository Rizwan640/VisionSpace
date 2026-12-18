package com.rizwan.visionspace

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Session
import com.google.ar.core.exceptions.*

class MainActivity : Activity() {
    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: ArRenderer
    private lateinit var status: TextView
    private var session: Session? = null
    private var installRequested = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = FrameLayout(this)
        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2)
            preserveEGLContextOnPause = true
        }
        renderer = ArRenderer { message ->
            runOnUiThread { if (::status.isInitialized) status.text = message }
        }
        glView.setRenderer(renderer)
        glView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        root.addView(glView, FrameLayout.LayoutParams(-1, -1))

        val overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

        status = TextView(this).apply {
            text = "VISIONSPACE  •  INITIALIZING"
            textSize = 13f
            letterSpacing = 0.025f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(11), dp(16), dp(11))
            background = rounded(Color.argb(205, 18, 20, 23), dp(18), Color.argb(70, 255, 255, 255))
            elevation = dp(4).toFloat()
        }
        overlay.addView(status, LinearLayout.LayoutParams(-2, -2))

        overlay.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = rounded(Color.argb(225, 17, 19, 22), dp(22), Color.argb(65, 255, 255, 255))
            elevation = dp(12).toFloat()
        }

        val heading = TextView(this).apply {
            text = "YOUR SPACE"
            textSize = 11f
            letterSpacing = 0.16f
            setTextColor(Color.rgb(180, 185, 192))
            setPadding(dp(4), 0, 0, dp(10))
        }
        controls.addView(heading)

        val place = actionView(
            "PLACE SCREEN IN FRONT",
            Color.rgb(238, 240, 242),
            Color.rgb(24, 27, 31),
            15f,
            dp(54)
        ) { renderer.requestPlacement() }
        controls.addView(place, LinearLayout.LayoutParams(-1, dp(54)))

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val rowParams = LinearLayout.LayoutParams(-1, dp(52)).apply {
            topMargin = dp(10)
        }
        val small = actionView("−", Color.rgb(42, 46, 52), Color.WHITE, 25f, dp(50)) {
            renderer.changeWidth(-0.15f)
        }
        val large = actionView("+", Color.rgb(42, 46, 52), Color.WHITE, 25f, dp(50)) {
            renderer.changeWidth(0.15f)
        }
        val reset = actionView("RESET", Color.rgb(42, 46, 52), Color.WHITE, 12f, dp(50)) {
            renderer.requestPlacement()
        }
        listOf(small, large, reset).forEachIndexed { index, view ->
            val params = LinearLayout.LayoutParams(0, dp(50), 1f)
            if (index > 0) params.leftMargin = dp(8)
            row.addView(view, params)
        }
        controls.addView(row, rowParams)
        overlay.addView(controls, LinearLayout.LayoutParams(-1, -2))

        root.addView(overlay, FrameLayout.LayoutParams(-1, -1, Gravity.BOTTOM))
        setContentView(root)
    }

    private fun actionView(
        label: String,
        backgroundColor: Int,
        textColor: Int,
        size: Float,
        height: Int,
        onClick: () -> Unit
    ): TextView = TextView(this).apply {
        text = label
        textSize = size
        gravity = Gravity.CENTER
        setTextColor(textColor)
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        background = rounded(backgroundColor, dp(12), Color.argb(25, 255, 255, 255))
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
        minimumHeight = height
    }

    private fun rounded(color: Int, radius: Int, stroke: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius.toFloat()
            setStroke(dp(1), stroke)
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), CAMERA_PERMISSION_REQUEST)
            return
        }
        renderer.setDisplayRotation(windowManager.defaultDisplay.rotation)
        resumeArSession()
    }

    private fun resumeArSession() {
        try {
            val installStatus = ArCoreApk.getInstance().requestInstall(this, !installRequested)
            if (installStatus == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                installRequested = true
                return
            }

            if (session == null) {
                session = Session(this)
                val config = com.google.ar.core.Config(session)
                config.planeFindingMode = com.google.ar.core.Config.PlaneFindingMode.HORIZONTAL
                config.updateMode = com.google.ar.core.Config.UpdateMode.LATEST_CAMERA_IMAGE
                session!!.configure(config)
                renderer.setSession(session!!)
            }
            session!!.resume()
            glView.onResume()
            status.text = "VISIONSPACE  •  MOVE PHONE SLOWLY"
        } catch (e: UnavailableArcoreNotInstalledException) {
            showError("Google Play Services for AR is not installed.")
        } catch (e: UnavailableUserDeclinedInstallationException) {
            showError("AR Services installation was declined.")
        } catch (e: UnavailableApkTooOldException) {
            showError("Please update Google Play Services for AR.")
        } catch (e: UnavailableSdkTooOldException) {
            showError("Please update VisionSpace.")
        } catch (e: Exception) {
            Log.e(TAG, "Unable to start AR session", e)
            showError("Could not start AR: ${e.localizedMessage ?: "unknown error"}")
        }
    }

    override fun onPause() {
        super.onPause()
        glView.onPause()
        try {
            session?.pause()
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        session?.close()
        session = null
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CAMERA_PERMISSION_REQUEST &&
            grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        ) {
            resumeArSession()
        } else if (requestCode == CAMERA_PERMISSION_REQUEST) {
            showError("Camera permission is required for Mixed Reality.")
        }
    }

    private fun showError(message: String) {
        status.text = message
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val TAG = "VisionSpace"
        private const val CAMERA_PERMISSION_REQUEST = 101
    }
}
