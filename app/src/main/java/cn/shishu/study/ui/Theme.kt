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
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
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
    val inspection = LocalInspectionMode.current
    var animatorScale by remember { mutableFloatStateOf(if (inspection) 1f else Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)) }
    DisposableEffect(context, inspection) {
        if (inspection) return@DisposableEffect onDispose {}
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
        MaterialTheme(colorScheme = if (dark) Dark else Light,
            shapes = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(28.dp)),
            typography = Typography(
                headlineLarge = TextStyle(fontSize = 32.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold),
                headlineMedium = TextStyle(fontSize = 28.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold),
                headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),
                titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
                titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
                titleSmall = TextStyle(fontSize = 15.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
                bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 27.sp),
                bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 25.sp),
                bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 20.sp),
                labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium),
                labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium),
                labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 17.sp)), content = content)
    }
}
