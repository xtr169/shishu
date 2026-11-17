package cn.shishu.study.ui

import android.provider.Settings
import android.app.Activity
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import cn.shishu.core.Preferences
import androidx.core.view.WindowCompat

val LocalReduceMotion = staticCompositionLocalOf { false }
private val Light = lightColorScheme(primary = Color(0xFF3264DC), secondary = Color(0xFF148D91),
    background = Color(0xFFF5F7FC), surface = Color.White, surfaceVariant = Color(0xFFEAF0FA), onSurface = Color(0xFF1C2B43))
private val Dark = darkColorScheme(primary = Color(0xFFAAC6FF), secondary = Color(0xFF79D7D4),
    background = Color(0xFF111722), surface = Color(0xFF1A2332), surfaceVariant = Color(0xFF29354A), onSurface = Color(0xFFE3EAF6))

@Composable fun StudyTheme(prefs: Preferences, content: @Composable () -> Unit) {
    val dark = when (prefs.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val context = LocalContext.current
    var animatorScale by remember { mutableFloatStateOf(Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)) }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { animatorScale = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }
        }
        context.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    SideEffect { (context as? Activity)?.window?.let { window ->
        window.statusBarColor = (if (dark) Dark else Light).background.toArgb()
        window.navigationBarColor = (if (dark) Dark else Light).background.toArgb()
        WindowCompat.getInsetsController(window, window.decorView).apply { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
    } }
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * prefs.fontScale),
        LocalReduceMotion provides (prefs.motion == "reduce" || animatorScale == 0f)) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
    }
}
