package com.necromagik.purecam4

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.necromagik.purecam4.camera.CameraTransport
import com.necromagik.purecam4.engine.PureGlEngine

class MainActivity : ComponentActivity() {

    private lateinit var glEngine: PureGlEngine
    private lateinit var cameraTransport: CameraTransport
    private var currentZoom by mutableFloatStateOf(1.0f)

    private var cameraSurfaceTexture: SurfaceTexture? = null
    private var statusText by mutableStateOf("Initializing...")

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                cameraSurfaceTexture?.let { cameraTransport.open(it) }
            } else {
                statusText = "No CAMERA permission"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        cameraTransport = CameraTransport(
            context = this,
            onPreviewSizeSelected = { w, h -> glEngine.setCameraBufferSize(w, h) },
            onStatusChanged = { msg -> runOnUiThread { statusText = msg } }
        )

        glEngine = PureGlEngine(
            onCameraSurfaceReady = { st ->
                cameraSurfaceTexture = st
                runOnUiThread { tryOpenCamera(st) }
            }
        )

        setContent {
            val view = androidx.compose.ui.platform.LocalView.current
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .statusBarsPadding()
                    .navigationBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(3f / 4f)
                        .clip(RoundedCornerShape(16.dp))
                ) {
                    AndroidView(
                        factory = { ctx ->
                            SurfaceView(ctx).apply {
                                holder.addCallback(object : SurfaceHolder.Callback {
                                    override fun surfaceCreated(holder: SurfaceHolder) {}
                                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
                                        glEngine.attachSurface(holder.surface, w, h)
                                    }
                                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                                        glEngine.detachSurface()
                                    }
                                })
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    Text(
                        text = statusText,
                        color = Color(0xFF00E676),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(12.dp)
                            .background(Color(0x99000000), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Spacer(modifier = Modifier.height(24.dp))

                com.necromagik.purecam4.ui.components.PureZoomBar(
                    currentZoom = currentZoom,
                    onZoomChange = { z, continuous, force ->
                        currentZoom = z
                        cameraTransport.applyZoom(z, continuous, force)
                    },
                    onHapticTick = {
                        view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    }
                )
            }
        }
    }

    private fun tryOpenCamera(st: SurfaceTexture) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            cameraTransport.open(st)
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onResume() {
        super.onResume()
        cameraSurfaceTexture?.let { tryOpenCamera(it) }
    }

    override fun onPause() {
        cameraTransport.close()
        super.onPause()
    }

    override fun onDestroy() {
        cameraTransport.release()
        glEngine.release()
        super.onDestroy()
    }
}