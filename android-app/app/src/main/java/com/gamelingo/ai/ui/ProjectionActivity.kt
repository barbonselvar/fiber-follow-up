package com.gamelingo.ai.ui

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.gamelingo.ai.R
import com.gamelingo.ai.overlay.OverlayService

/**
 * Invisible activity that shows Android's own screen-capture consent dialog.
 * On Android 14+ the user may share "A single app" (recommended: pick the game) or the entire screen.
 */
class ProjectionActivity : ComponentActivity() {

    private val launcher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val svc = Intent(this, OverlayService::class.java)
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            svc.action = OverlayService.ACTION_PROJECTION_GRANTED
            svc.putExtra(OverlayService.EXTRA_RESULT_CODE, res.resultCode)
            svc.putExtra(OverlayService.EXTRA_RESULT_DATA, res.data)
            // Must be started while this activity is in the foreground (Android 14 media-projection rules).
            startForegroundService(svc)
        } else {
            svc.action = OverlayService.ACTION_PROJECTION_DENIED
            runCatching { startService(svc) }
        }
        finish()
        overrideActivityTransitionCompat()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForUserChoice())
        } else {
            mpm.createScreenCaptureIntent()
        }
        runCatching { launcher.launch(intent) }.onFailure {
            Toast.makeText(this, getString(R.string.toast_capture_failed), Toast.LENGTH_LONG).show()
            finish()
        }
    }

    @Suppress("DEPRECATION")
    private fun overrideActivityTransitionCompat() {
        if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        else overridePendingTransition(0, 0)
    }
}
