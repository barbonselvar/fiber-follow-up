package com.gamelingo.ai

import com.gamelingo.ai.data.Behavior
import com.gamelingo.ai.data.TranslationMode
import com.gamelingo.ai.pipeline.Timings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Live state of the translator session, shown in Diagnostics and the floating controls. */
data class SessionInfo(
    val running: Boolean = false,
    val packageName: String? = null,
    val capturing: Boolean = false,
    val captureIncludesOverlays: Boolean? = null,
    val mode: TranslationMode = TranslationMode.OCR_BLACK,
    val behavior: Behavior = Behavior.MANUAL,
    val lastModeBadge: String = "",
    val lastTimings: Timings? = null,
    val lastRegions: Int = 0,
    val lastError: String? = null,
    val trustedOverlay: Boolean = false,
    val translations: Int = 0,
)

object SessionState {
    private val _state = MutableStateFlow(SessionInfo())
    val state: StateFlow<SessionInfo> = _state.asStateFlow()
    fun update(f: (SessionInfo) -> SessionInfo) = _state.update(f)
}

/** Small in-memory log shown on the Diagnostics screen. */
object DiagnosticsLog {
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines.asStateFlow()
    fun add(msg: String) {
        android.util.Log.i("GameLingo", msg)
        _lines.update { (it + "${fmt.format(Date())}  $msg").takeLast(200) }
    }
}
