package com.gamelingo.ai.games

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class InstalledApp(
    val packageName: String,
    val label: String,
    val icon: Bitmap?,
    val isGame: Boolean,
)

/**
 * Lists launchable apps through PackageManager (package visibility is limited to launcher apps via
 * the <queries> manifest element). Nothing inside other apps' private storage is ever read.
 */
class GameRepository(private val context: Context) {

    private val engineHints = listOf(
        "unity", "unreal", "ue4", "ue5", "renpy", "godot", "cocos", "game", "games", "rpg", "novel", "vn.",
        "nintendo", "square", "bandai", "sega", "capcom", "netease", "mihoyo", "hoyoverse", "supercell", "kakao", "nexon",
    )

    suspend fun load(): List<InstalledApp> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val infos = if (android.os.Build.VERSION.SDK_INT >= 33) pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        else @Suppress("DEPRECATION") pm.queryIntentActivities(intent, 0)
        val iconPx = (48 * context.resources.displayMetrics.density).toInt()
        infos.asSequence()
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != context.packageName }
            .map { ai ->
                val label = ai.loadLabel(pm).toString()
                val icon = runCatching { ai.loadIcon(pm).toBitmap(iconPx, iconPx) }.getOrNull()
                InstalledApp(ai.packageName, label, icon, isGame(ai))
            }
            .sortedWith(compareByDescending<InstalledApp> { it.isGame }.thenBy { it.label.lowercase() })
            .toList()
    }

    @Suppress("DEPRECATION")
    private fun isGame(ai: ApplicationInfo): Boolean {
        if (ai.category == ApplicationInfo.CATEGORY_GAME) return true
        if (ai.flags and ApplicationInfo.FLAG_IS_GAME != 0) return true
        val p = ai.packageName.lowercase()
        return engineHints.any { p.contains(it) }
    }

    fun launch(pkg: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }
}
