package com.gongfen.wallet.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFFB5DFBD),
    onPrimary = Color(0xFF233610),
    primaryContainer = Color(0xFFE3F1E6),
    onPrimaryContainer = Color(0xFF1F3A32),
    secondary = Color(0xFFFFC881),
    onSecondary = Color(0xFF302700),
    secondaryContainer = Color(0xFFFFE9CB),
    onSecondaryContainer = Color(0xFF4A3000),
    background = Color(0xFFFAF7F0),
    onBackground = Color(0xFF1D2925),
    surface = Color(0xFFFFFEFA),
    onSurface = Color(0xFF1D2925),
    surfaceVariant = Color(0xFFF3F0E8),
    onSurfaceVariant = Color(0xFF5F6F67),
    outline = Color(0xFFD5DFD8),
    error = Color(0xFFC43D32),
    onError = Color.White,
    errorContainer = Color(0xFFFFEDEA),
    onErrorContainer = Color(0xFF7A1E16)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFB2EA87),
    onPrimary = Color(0xFF0F241C),
    primaryContainer = Color(0xFF293F28),
    onPrimaryContainer = Color(0xFFC8EAB5),
    secondary = Color(0xFFFFDE43),
    onSecondary = Color(0xFF2A2110),
    secondaryContainer = Color(0xFF3A2C12),
    onSecondaryContainer = Color(0xFFFFE2A8),
    background = Color(0xFF0F1412),
    onBackground = Color(0xFFE7F2EC),
    surface = Color(0xFF171F1B),
    onSurface = Color(0xFFE7F2EC),
    surfaceVariant = Color(0xFF222B26),
    onSurfaceVariant = Color(0xFFA8BAB0),
    outline = Color(0xFF3A4A42),
    error = Color(0xFFFFB4A8),
    onError = Color(0xFF3A0A06),
    errorContainer = Color(0xFF5C1A14),
    onErrorContainer = Color(0xFFFFDAD4)
)

/** 深色标记，由 GongfenTheme 提供。 */
val LocalIsDark = staticCompositionLocalOf { false }

/** 统一语义色；页面不再直接写死浅色。 */
object AppColors {
    val bg: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.background
    val card: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surface
    val ink: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onBackground
    val inkSoft: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onSurface
    val muted: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onSurfaceVariant
    val border: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.outline
    val surfaceVariant: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surfaceVariant
    val green: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primary
    val greenDeep: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onPrimaryContainer
    val greenSoft: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primaryContainer
    val gold: Color @Composable @ReadOnlyComposable get() = if (isDark) MaterialTheme.colorScheme.secondary else Color(0xFF795600)
    val goldSoft: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.secondaryContainer
    val danger: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.error
    val dangerSoft: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.errorContainer

    /** hero / 计时页的浅绿顶渐变起点，深色下自动换成深底，不再写死浅色。 */
    val mintWash: Color @Composable @ReadOnlyComposable
        get() = if (isDark) Color(0xFF202B19) else Color(0xFFF3F9E9)

    /** 计时圆环的底槽色。 */
    val ringTrack: Color @Composable @ReadOnlyComposable
        get() = if (isDark) Color(0xFF25332C) else Color(0xFFE3EEE7)

    /** 社区 hero 的深绿渐变（两种主题共用，本来就是深色）。 */
    val heroGradient: List<Color>
        @Composable @ReadOnlyComposable
        get() = listOf(Color(0xFF427A3D), Color(0xFF32613A), Color(0xFF496B32))

    /** 图标块的“禁用”底色，浅色是灰，深色是深灰。 */
    val tileOff: Color @Composable @ReadOnlyComposable
        get() = if (isDark) Color(0xFF2A322D) else Color(0xFFF1F2F4)
}

/** 当前是不是深色主题；只给 AppColors 内部和需要按主题分叉的少数页面用。 */
val isDark: Boolean
    @Composable @ReadOnlyComposable
    get() = LocalIsDark.current

@Composable
fun GongfenTheme(darkTheme: Boolean = false, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalIsDark provides darkTheme) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = WalletTypography,
            content = content
        )
    }
}
