package com.lumenforge.elk

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.lumenforge.elk.service.LumenForegroundService
import com.lumenforge.elk.ui.LumenApp
import com.lumenforge.elk.ui.LumenViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: LumenViewModel by viewModels()
    private var pendingPermAction: (() -> Unit)? = null
    private var pendingProjectionForScreen = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) {
            pendingPermAction?.invoke()
        }
        pendingPermAction = null
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val intent = Intent(this, LumenForegroundService::class.java).apply {
                action = LumenForegroundService.ACTION_START_PROJECTION
                putExtra(LumenForegroundService.EXTRA_PROJ_CODE, result.resultCode)
                putExtra(LumenForegroundService.EXTRA_PROJ_DATA, data)
                putExtra(LumenForegroundService.EXTRA_PROJ_FOR_SCREEN, pendingProjectionForScreen)
            }
            ContextCompat.startForegroundService(this, intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            LumenApp(
                viewModel = viewModel,
                onRequestBlePermissions = { onGranted ->
                    val perms = buildList {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            add(Manifest.permission.BLUETOOTH_SCAN)
                            add(Manifest.permission.BLUETOOTH_CONNECT)
                        } else {
                            add(Manifest.permission.ACCESS_FINE_LOCATION)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                    ensurePermissions(perms, onGranted)
                },
                onRequestMicPermission = { onGranted ->
                    ensurePermissions(listOf(Manifest.permission.RECORD_AUDIO), onGranted)
                },
                onRequestCameraPermission = { onGranted ->
                    ensurePermissions(listOf(Manifest.permission.CAMERA), onGranted)
                },
                onRequestSystemAudioProjection = { launchSingleUseMediaProjection(forScreen = false) },
                onRequestScreenSyncProjection = { launchSingleUseMediaProjection(forScreen = true) }
            )
        }
    }

    private fun ensurePermissions(perms: List<String>, onGranted: () -> Unit) {
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            onGranted()
        } else {
            pendingPermAction = onGranted
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun launchSingleUseMediaProjection(forScreen: Boolean) {
        pendingProjectionForScreen = forScreen
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        projectionLauncher.launch(captureIntent)
    }
}
