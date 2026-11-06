package com.gamelingo.ai.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.gamelingo.ai.DiagnosticsLog
import com.gamelingo.ai.GameLingoApp
import com.gamelingo.ai.R
import com.gamelingo.ai.SessionState
import com.gamelingo.ai.access.GameLingoAccessibilityService
import com.gamelingo.ai.capture.ScreenCaptureManager
import com.gamelingo.ai.data.AppSettings
import com.gamelingo.ai.data.Behavior
import com.gamelingo.ai.data.GameProfile
import com.gamelingo.ai.data.TranslationMode
import com.gamelingo.ai.pipeline.AdaptiveInterval
import com.gamelingo.ai.pipeline.FrameSignature
import com.gamelingo.ai.pipeline.PipelineRequest
import com.gamelingo.ai.pipeline.TranslationPipeline
import com.gamelingo.ai.ui.MainActivity
import com.gamelingo.ai.ui.ProjectionActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * Hosts the whole in-game experience: floating button, translation windows, screen capture and the
 * manual / automatic / dialogue-focus translation loops.
 */
class OverlayService : Service(), ScreenCaptureManager.Listener, ControlPanel.Actions {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app get() = application as GameLingoApp
    private lateinit var capture: ScreenCaptureManager
    private lateinit var pipeline: TranslationPipeline
    private lateinit var layer: TranslationLayer
    private lateinit var bubble: FloatingBubble
    private lateinit var panel: ControlPanel
    private lateinit var selector: RegionSelector

    private var settings = AppSettings()
    private var profile: GameProfile? = null
    private var mode = TranslationMode.OCR_BLACK
    private var behavior = Behavior.MANUAL
    private var paused = false
    private var awayFromGame = false
    private var pendingTranslate = false
    /** null = not measured yet, true = full-screen capture (our windows appear in frames), false = single-app capture. */
    private var captureIncludesOverlays: Boolean? = null

    private val busy = Mutex()
    private var loopJob: Job? = null
    private var lastSignature: FrameSignature? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        capture = ScreenCaptureManager(this).also { it.listener = this }
        pipeline = app.newPipeline()
        layer = TranslationLayer(this)
        bubble = FloatingBubble(this, onTap = ::onBubbleTap, onLongPress = ::openPanel)
        panel = ControlPanel(this, this)
        selector = RegionSelector(this)
        createChannel()
        scope.launch { app.settings.flow.collect { s -> settings = s; if (bubble.attached) bubble.show(s.bubbleSizeDp, s.bubbleOpacity) } }
        scope.launch {
            GameLingoAccessibilityService.foregroundPackage.collect { pkg -> onForegroundChanged(pkg) }
        }
    }

    // ------------------------------------------------------------------ lifecycle / intents

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                goForeground(withProjection = capture.isActive)
                val pkg = intent.getStringExtra(EXTRA_PACKAGE)
                startSession(pkg)
            }
            ACTION_PROJECTION_GRANTED -> {
                goForeground(withProjection = true)
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                @Suppress("DEPRECATION")
                val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                else intent.getParcelableExtra(EXTRA_RESULT_DATA)
                if (data != null) onProjectionGranted(code, data)
            }
            ACTION_PROJECTION_DENIED -> {
                bubble.setState(FloatingBubble.State.NEED_CAPTURE)
                toast(getString(R.string.toast_capture_denied))
            }
            ACTION_TRANSLATE -> onBubbleTap()
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            else -> if (!bubble.attached) { goForeground(false); startSession(null) }
        }
        return START_NOT_STICKY
    }

    private fun goForeground(withProjection: Boolean) {
        val type = if (Build.VERSION.SDK_INT >= 34) {
            if (withProjection) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else if (withProjection) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), type)
    }

    private fun startSession(pkg: String?) {
        val p = pkg?.let { app.db.profile(it) }
        profile = p ?: pkg?.let {
            GameProfile(it, settings.defaultSource, settings.defaultTarget, settings.defaultMode, settings.defaultBehavior)
        }
        mode = profile?.mode ?: settings.defaultMode
        behavior = profile?.behavior ?: settings.defaultBehavior
        paused = false
        awayFromGame = false
        layer.clear()
        pipeline.resetTemporal()
        bubble.show(settings.bubbleSizeDp, settings.bubbleOpacity)
        bubble.setVisible(true)
        bubble.setBadge(badgeFor(mode))
        bubble.setState(if (capture.isActive) FloatingBubble.State.IDLE else FloatingBubble.State.NEED_CAPTURE)
        SessionState.update { it.copy(running = true, packageName = pkg, mode = mode, behavior = behavior, capturing = capture.isActive) }
        DiagnosticsLog.add("Session started for ${pkg ?: "(no game)"}; mode=$mode behavior=$behavior")
        restartLoop()
    }

    override fun onDestroy() {
        loopJob?.cancel()
        panel.dismiss(); selector.dismiss()
        layer.clear(); bubble.remove()
        capture.shutdown()
        scope.cancel()
        SessionState.update { it.copy(running = false, capturing = false) }
        DiagnosticsLog.add("Translator stopped")
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Rotation: old boxes no longer line up with the game.
        layer.clear()
        lastSignature = null
        pipeline.resetTemporal()
        capture.onScreenChanged()
    }

    // ------------------------------------------------------------------ capture

    private fun requestProjection() {
        val i = Intent(this, ProjectionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(i) }.onFailure {
            DiagnosticsLog.add("Could not open capture consent: ${it.message}")
            toast(getString(R.string.toast_open_app_for_capture))
        }
    }

    private fun onProjectionGranted(code: Int, data: Intent) {
        runCatching { capture.start(code, data, settings.captureScale) }.onFailure {
            DiagnosticsLog.add("Capture start failed: ${it.message}")
            bubble.setState(FloatingBubble.State.ERROR)
            toast(getString(R.string.toast_capture_failed))
            return
        }
        bubble.setState(FloatingBubble.State.IDLE)
        SessionState.update { it.copy(capturing = true) }
        DiagnosticsLog.add("Screen capture started")
        scope.launch {
            delay(500) // let the consent dialog disappear and the game redraw
            captureIncludesOverlays = calibrate()
            SessionState.update { it.copy(captureIncludesOverlays = captureIncludesOverlays) }
            DiagnosticsLog.add(
                when (captureIncludesOverlays) {
                    false -> "Single-app capture detected: overlays are not captured (flicker-free auto mode)"
                    true -> "Full-screen capture: overlays are briefly hidden while a frame is grabbed"
                    null -> "Capture calibration inconclusive; hiding overlays during capture to be safe"
                }
            )
            if (pendingTranslate) { pendingTranslate = false; translateOnce() }
            restartLoop()
        }
    }

    override fun onProjectionStopped() {
        scope.launch {
            layer.clear()
            captureIncludesOverlays = null
            bubble.setState(FloatingBubble.State.NEED_CAPTURE)
            SessionState.update { it.copy(capturing = false) }
            DiagnosticsLog.add("Screen capture ended (tap the button to allow it again)")
        }
    }

    /**
     * Shows a tiny magenta marker for one frame and checks whether it appears in the capture.
     * If it does not, the user shared only the game window (Android 14+), so our overlays never end up
     * in captured frames and nothing has to be hidden before OCR.
     */
    private suspend fun calibrate(): Boolean? {
        val wm = getSystemService(WindowManager::class.java)
        val screen = wm.maximumWindowMetrics.bounds
        val size = (24 * resources.displayMetrics.density).toInt()
        val sx = screen.width() / 2 - size / 2; val sy = screen.height() / 2 - size / 2
        val marker = View(this).apply { setBackgroundColor(Color.MAGENTA) }
        val p = OverlayWindows.params(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, sx, sy, size, size, touchable = false)
        if (runCatching { wm.addView(marker, p) }.isFailure) return null
        val shownAt = SystemClock.uptimeMillis()
        delay(150)
        val frame = capture.freshBitmap(shownAt + 60, 600)
        OverlayWindows.safeRemove(wm, marker)
        frame ?: return null
        val geo = capture.geometry()
        val c = geo.toImage(Rect(sx + size / 3, sy + size / 3, sx + 2 * size / 3, sy + 2 * size / 3))
        if (c.left < 0 || c.top < 0 || c.right >= frame.width || c.bottom >= frame.height) { frame.recycle(); return null }
        var magenta = 0; var total = 0
        for (y in c.top until c.bottom) for (x in c.left until c.right) {
            val px = frame.getPixel(x, y); total++
            if (Color.red(px) > 200 && Color.green(px) < 70 && Color.blue(px) > 200) magenta++
        }
        frame.recycle()
        return if (total == 0) null else magenta > total / 2
    }

    /** Grabs a frame without our own windows in it. */
    private suspend fun grabCleanFrame(): Bitmap? {
        if (captureIncludesOverlays == false) return capture.latestBitmap()
        layer.setCaptureHidden(true)
        bubble.setCaptureHidden(true)
        val hiddenAt = SystemClock.uptimeMillis()
        try {
            delay(34)
            return capture.freshBitmap(hiddenAt + 30, 350)
        } finally {
            layer.setCaptureHidden(false)
            bubble.setCaptureHidden(false)
        }
    }

    // ------------------------------------------------------------------ translation

    private fun onBubbleTap() {
        panel.dismiss()
        if (!capture.isActive) { pendingTranslate = true; requestProjection(); return }
        if (paused) { paused = false; restartLoop() }
        scope.launch { translateOnce() }
    }

    private fun currentRequest(): PipelineRequest {
        val geo = capture.geometry()
        val p = profile
        val roi = if (behavior == Behavior.DIALOGUE_FOCUS) dialogueRegionScreen()?.let { geo.toImage(it) } else null
        val exclude = if (captureIncludesOverlays != false) listOfNotNull(bubble.screenRect()?.let { geo.toImage(it) }) else emptyList()
        return PipelineRequest(
            sourceLang = p?.sourceLang ?: settings.defaultSource,
            targetLang = p?.targetLang ?: settings.defaultTarget,
            mode = mode,
            settings = settings,
            geometry = geo,
            packageName = p?.packageName,
            roi = roi,
            exclude = exclude,
        )
    }

    private suspend fun translateOnce(): Boolean {
        if (!busy.tryLock()) return false
        try {
            bubble.setState(FloatingBubble.State.BUSY)
            val frame = grabCleanFrame()
            if (frame == null) {
                bubble.setState(FloatingBubble.State.ERROR)
                toast(getString(R.string.toast_no_frame))
                return false
            }
            val req = currentRequest()
            val result = runCatching { pipeline.process(frame, req) }.getOrElse {
                DiagnosticsLog.add("Pipeline error: ${it.message}")
                frame.recycle()
                bubble.setState(FloatingBubble.State.ERROR)
                return false
            }
            lastSignature = signatureOf(frame)
            frame.recycle()
            layer.show(result.items, settings.tapThroughBoxes)

            val badge = result.items.map { it.mode.badge }.distinct().let { b ->
                when {
                    b.isEmpty() -> badgeFor(mode)
                    b.size == 1 -> b.first()
                    else -> b.joinToString("+")
                }
            }
            bubble.setBadge(badge)
            bubble.setState(if (paused) FloatingBubble.State.PAUSED else FloatingBubble.State.IDLE)
            SessionState.update {
                it.copy(
                    lastModeBadge = badge, lastTimings = result.timings, lastRegions = result.regions.size,
                    lastError = result.translationError, trustedOverlay = layer.trusted,
                    translations = it.translations + result.items.size,
                )
            }
            DiagnosticsLog.add(
                "Frame: ${result.regions.size} region(s), ${result.items.size} shown [$badge] " +
                    "ocr=${result.timings.ocrMs}ms tr=${result.timings.translateMs}ms vis=${result.timings.visualMs}ms total=${result.timings.totalMs}ms" +
                    (if (result.notes.isNotEmpty()) " · " + result.notes.joinToString("; ") else "")
            )
            if (result.items.isEmpty()) {
                when {
                    result.translationError != null && result.regions.isNotEmpty() -> toast(getString(R.string.toast_translation_failed))
                    result.lowConfidence -> toast(getString(R.string.toast_low_confidence))
                    behavior == Behavior.MANUAL && result.regions.isEmpty() -> toast(getString(R.string.toast_no_text))
                }
            }
            return true
        } finally {
            busy.unlock()
        }
    }

    private fun signatureOf(frame: Bitmap): FrameSignature {
        val roi = if (behavior == Behavior.DIALOGUE_FOCUS) dialogueRegionScreen()?.let { capture.geometry().toImage(it) } else null
        return if (roi != null) FrameSignature.of(frame, roi, 32, 8) else FrameSignature.of(frame)
    }

    /**
     * Automatic and Dialogue Focus loops.
     * A cheap signature of each sampled frame is compared with the last one; OCR + translation only run
     * when the image changed and then stayed still for one more sample (typewriter text has finished).
     */
    private fun restartLoop() {
        loopJob?.cancel()
        SessionState.update { it.copy(behavior = behavior, mode = mode) }
        if (behavior == Behavior.MANUAL || !capture.isActive || paused) return
        loopJob = scope.launch {
            val interval = AdaptiveInterval(settings.refreshMs.toLong().coerceAtLeast(250))
            val power = getSystemService(PowerManager::class.java)
            var pending = false
            var lastPeek = SystemClock.uptimeMillis()
            if (layer.isEmpty) translateOnce()
            while (isActive) {
                delay(interval.withThermal(power.currentThermalStatus))
                if (paused || awayFromGame || !capture.isActive || selector.isShowing || panel.isShowing) continue
                if (power.currentThermalStatus >= PowerManager.THERMAL_STATUS_CRITICAL) continue

                val overlaysInFrame = captureIncludesOverlays != false
                val now = SystemClock.uptimeMillis()
                val peek = overlaysInFrame && now - lastPeek > settings.peekIntervalMs
                val frame = (if (peek) grabCleanFrame() else capture.latestBitmap()) ?: continue
                if (peek) lastPeek = now
                val sig = withContext(Dispatchers.Default) { signatureOf(frame) }
                frame.recycle()
                val ignore = if (overlaysInFrame && !peek) {
                    val geo = capture.geometry()
                    sig.cellsCovering(layer.screenRects().map { geo.toImage(it) } + listOfNotNull(bubble.screenRect()?.let { geo.toImage(it) }))
                } else null
                val d = sig.diff(lastSignature, ignore)
                when {
                    d > CHANGE_THRESHOLD -> { pending = true; interval.onChange(); lastSignature = sig }
                    pending -> { pending = false; translateOnce(); lastPeek = SystemClock.uptimeMillis() }
                    else -> interval.onIdle()
                }
            }
        }
    }

    // ------------------------------------------------------------------ dialogue region

    private fun dialogueRegionScreen(): Rect? {
        val p = profile ?: return null
        val screen = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        val landscape = screen.width() > screen.height()
        val n = (if (landscape) p.dialogueRegionLandscape else p.dialogueRegionPortrait) ?: return null
        return Rect(
            (n.left * screen.width()).toInt(), (n.top * screen.height()).toInt(),
            (n.right * screen.width()).toInt(), (n.bottom * screen.height()).toInt()
        )
    }

    override fun selectRegion() {
        layer.setUserHidden(true)
        selector.show(dialogueRegionScreen()) { rect ->
            layer.setUserHidden(false)
            val p = profile ?: run { toast(getString(R.string.toast_region_needs_game)); return@show }
            val screen = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
            val landscape = screen.width() > screen.height()
            val norm = rect?.let {
                RectF(it.left / screen.width().toFloat(), it.top / screen.height().toFloat(),
                    it.right / screen.width().toFloat(), it.bottom / screen.height().toFloat())
            }
            val updated = if (landscape) p.copy(dialogueRegionLandscape = norm) else p.copy(dialogueRegionPortrait = norm)
            profile = updated
            app.db.saveProfile(updated)
            if (norm != null) {
                behavior = Behavior.DIALOGUE_FOCUS
                saveProfileBehavior()
                lastSignature = null
                restartLoop()
                toast(getString(R.string.toast_region_saved))
            }
        }
    }

    // ------------------------------------------------------------------ control panel actions

    private fun openPanel() {
        val st = SessionState.state.value
        val capLine = when {
            !capture.isActive -> getString(R.string.status_capture_off)
            captureIncludesOverlays == false -> getString(R.string.status_capture_app)
            else -> getString(R.string.status_capture_screen)
        }
        val modeLine = if (st.lastModeBadge.isNotEmpty()) " · ${st.lastModeBadge}" else ""
        panel.show(ControlPanel.Status(mode, behavior, layer.userHidden, paused, capLine + modeLine))
    }

    override fun translateNow() { onBubbleTap() }

    override fun setMode(mode: TranslationMode) {
        this.mode = mode
        profile = profile?.copy(mode = mode)?.also { app.db.saveProfile(it) }
        bubble.setBadge(badgeFor(mode))
        pipeline.resetTemporal()
        SessionState.update { it.copy(mode = mode) }
        if (capture.isActive) scope.launch { layer.clear(); translateOnce() }
    }

    override fun setBehavior(behavior: Behavior) {
        if (behavior == Behavior.DIALOGUE_FOCUS && dialogueRegionScreen() == null) {
            toast(getString(R.string.toast_select_region_first))
            selectRegion()
            return
        }
        this.behavior = behavior
        saveProfileBehavior()
        lastSignature = null
        if (!capture.isActive && behavior != Behavior.MANUAL) { pendingTranslate = true; requestProjection() }
        restartLoop()
    }

    private fun saveProfileBehavior() {
        profile = profile?.copy(behavior = behavior)?.also { app.db.saveProfile(it) }
    }

    override fun toggleHidden() { layer.setUserHidden(!layer.userHidden) }

    override fun togglePaused() {
        paused = !paused
        bubble.setState(if (paused) FloatingBubble.State.PAUSED else FloatingBubble.State.IDLE)
        restartLoop()
    }

    override fun openApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    override fun stop() { stopSelf() }

    private fun onForegroundChanged(pkg: String?) {
        val game = profile?.packageName ?: return
        if (pkg == null) return
        val away = pkg != game
        if (away == awayFromGame) return
        awayFromGame = away
        // Hide everything while another app is in front; restore when the game comes back.
        bubble.setVisible(!away)
        layer.setUserHidden(away)
        if (away) panel.dismiss()
    }

    // ------------------------------------------------------------------ helpers

    private fun badgeFor(m: TranslationMode) = if (m == TranslationMode.ADVANCED_AI) "AI" else "OCR"

    private fun toast(msg: String) {
        Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW))
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, OverlayService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val translate = PendingIntent.getService(
            this, 2, Intent(this, OverlayService::class.java).setAction(ACTION_TRANSLATE), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_translate)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.panel_translate_now), translate)
            .addAction(0, getString(R.string.panel_stop), stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        const val ACTION_START = "com.gamelingo.ai.START"
        const val ACTION_PROJECTION_GRANTED = "com.gamelingo.ai.PROJECTION_GRANTED"
        const val ACTION_PROJECTION_DENIED = "com.gamelingo.ai.PROJECTION_DENIED"
        const val ACTION_TRANSLATE = "com.gamelingo.ai.TRANSLATE"
        const val ACTION_STOP = "com.gamelingo.ai.STOP"
        const val EXTRA_PACKAGE = "pkg"
        const val EXTRA_RESULT_CODE = "code"
        const val EXTRA_RESULT_DATA = "data"
        private const val CHANNEL = "translator"
        private const val NOTIF_ID = 42
        private const val CHANGE_THRESHOLD = 4.5f

        fun start(ctx: Context, pkg: String?) {
            ctx.startForegroundService(Intent(ctx, OverlayService::class.java).setAction(ACTION_START).putExtra(EXTRA_PACKAGE, pkg))
        }
    }
}
