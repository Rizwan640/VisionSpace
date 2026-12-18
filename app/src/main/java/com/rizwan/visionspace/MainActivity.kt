package com.rizwan.visionspace

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Session
import com.google.ar.core.exceptions.*
import android.util.Log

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
            runOnUiThread { status.text = message }
        }
        glView.setRenderer(renderer)
        glView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        root.addView(glView, FrameLayout.LayoutParams(-1, -1))

        val overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 24, 20, 20)
        }
        status = TextView(this).apply {
            text = "VisionSpace • Initializing AR"
            textSize = 14f
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(16, 12, 16, 12)
            setBackgroundColor(0x99000000.toInt())
        }
        overlay.addView(status)

        val spacer = View(this)
        overlay.addView(spacer, LinearLayout.LayoutParams(1, 0, 1f))

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 12, 12, 12)
            setBackgroundColor(0xAA101010.toInt())
        }
        val place = Button(this).apply {
            text = "PLACE SCREEN IN FRONT"
            setOnClickListener { renderer.requestPlacement() }
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val smaller = Button(this).apply {
            text = "−"
            setOnClickListener { renderer.changeWidth(-0.15f) }
        }
        val larger = Button(this).apply {
            text = "+"
            setOnClickListener { renderer.changeWidth(0.15f) }
        }
        val reset = Button(this).apply {
            text = "RESET"
            setOnClickListener { renderer.requestPlacement() }
        }
        row.addView(smaller, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(larger, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(reset, LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(place)
        controls.addView(row)
        overlay.addView(controls)

        root.addView(overlay, FrameLayout.LayoutParams(-1, -1, Gravity.BOTTOM))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), CAMERA_PERMISSION_REQUEST)
            return
        }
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
            status.text = "AR session ready • Move phone slowly to initialize tracking"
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
