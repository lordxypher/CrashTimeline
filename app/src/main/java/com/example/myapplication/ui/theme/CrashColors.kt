package com.example.myapplication.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.example.myapplication.data.CrashType

val LocalIsDarkTheme = staticCompositionLocalOf { false }

data class CrashTypeStyle(
    val accent: Color,
    val container: Color,
    val onContainer: Color,
)

@Composable
fun CrashType.style(darkTheme: Boolean = LocalIsDarkTheme.current): CrashTypeStyle {
    return if (darkTheme) {
        when (this) {
            CrashType.JAVA_CRASH -> CrashTypeStyle(
                accent = Color(0xFFF87171),
                container = Color(0xFF451A1A),
                onContainer = Color(0xFFFECACA),
            )
            CrashType.ANR -> CrashTypeStyle(
                accent = Color(0xFFFBBF24),
                container = Color(0xFF422C06),
                onContainer = Color(0xFFFDE68A),
            )
            CrashType.NATIVE_CRASH -> CrashTypeStyle(
                accent = Color(0xFFC084FC),
                container = Color(0xFF341A4B),
                onContainer = Color(0xFFE9D5FF),
            )
            CrashType.TOMBSTONE -> CrashTypeStyle(
                accent = Color(0xFFFB7185),
                container = Color(0xFF4A1626),
                onContainer = Color(0xFFFECDD3),
            )
            CrashType.WATCHDOG -> CrashTypeStyle(
                accent = Color(0xFF818CF8),
                container = Color(0xFF1F234D),
                onContainer = Color(0xFFC7D2FE),
            )
            CrashType.LOW_MEMORY -> CrashTypeStyle(
                accent = Color(0xFF2DD4BF),
                container = Color(0xFF0E3432),
                onContainer = Color(0xFF99F6E4),
            )
            CrashType.WTF -> CrashTypeStyle(
                accent = Color(0xFF38BDF8),
                container = Color(0xFF0D2F45),
                onContainer = Color(0xFFBAE6FD),
            )
            CrashType.OTHER -> CrashTypeStyle(
                accent = Color(0xFF94A3B8),
                container = Color(0xFF1E293B),
                onContainer = Color(0xFFE2E8F0),
            )
        }
    } else {
        when (this) {
            CrashType.JAVA_CRASH -> CrashTypeStyle(
                accent = Color(0xFFDC2626),
                container = Color(0xFFFEE2E2),
                onContainer = Color(0xFF991B1B),
            )
            CrashType.ANR -> CrashTypeStyle(
                accent = Color(0xFFB45309),
                container = Color(0xFFFEF3C7),
                onContainer = Color(0xFF78350F),
            )
            CrashType.NATIVE_CRASH -> CrashTypeStyle(
                accent = Color(0xFF9333EA),
                container = Color(0xFFF3E8FF),
                onContainer = Color(0xFF6B21A8),
            )
            CrashType.TOMBSTONE -> CrashTypeStyle(
                accent = Color(0xFFBE123C),
                container = Color(0xFFFFE4E6),
                onContainer = Color(0xFF9F1239),
            )
            CrashType.WATCHDOG -> CrashTypeStyle(
                accent = Color(0xFF4F46E5),
                container = Color(0xFFE0E7FF),
                onContainer = Color(0xFF3730A3),
            )
            CrashType.LOW_MEMORY -> CrashTypeStyle(
                accent = Color(0xFF0F766E),
                container = Color(0xFFCCFBF1),
                onContainer = Color(0xFF115E59),
            )
            CrashType.WTF -> CrashTypeStyle(
                accent = Color(0xFF0369A1),
                container = Color(0xFFE0F2FE),
                onContainer = Color(0xFF075985),
            )
            CrashType.OTHER -> CrashTypeStyle(
                accent = Color(0xFF475569),
                container = Color(0xFFF1F5F9),
                onContainer = Color(0xFF334155),
            )
        }
    }
}

val StatusGrantedGreen = Color(0xFF16A34A)
val StatusWarningAmber = Color(0xFFD97706)
