package com.mita.ai.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object Palette {
    val names = listOf("black", "white", "pistachio", "purple")
}

@Composable
fun MitaTheme(theme: String, content: @Composable () -> Unit) {
    val scheme = when (theme) {
        "white" -> lightColorScheme(
            primary = Color(0xFF1B1B1F), onPrimary = Color.White, secondary = Color(0xFF5E5E66),
            background = Color(0xFFF7F7F9), onBackground = Color(0xFF111114), surface = Color.White, onSurface = Color(0xFF111114),
            surfaceVariant = Color(0xFFE9E9EE), onSurfaceVariant = Color(0xFF45464F), primaryContainer = Color(0xFFE2E2E9), onPrimaryContainer = Color(0xFF111114)
        )
        "pistachio" -> lightColorScheme(
            primary = Color(0xFF5E8F3A), onPrimary = Color.White, secondary = Color(0xFF8DB664),
            background = Color(0xFFF2F8E6), onBackground = Color(0xFF1B2412), surface = Color(0xFFFAFDF2), onSurface = Color(0xFF1B2412),
            surfaceVariant = Color(0xFFDDEBC6), onSurfaceVariant = Color(0xFF3F4A2F), primaryContainer = Color(0xFFC9E3A5), onPrimaryContainer = Color(0xFF16200B)
        )
        "purple" -> darkColorScheme(
            primary = Color(0xFFC49BFF), onPrimary = Color(0xFF2A0B55), secondary = Color(0xFFE56BFF),
            background = Color(0xFF120A1F), onBackground = Color(0xFFEFE6FF), surface = Color(0xFF1D1230), onSurface = Color(0xFFEFE6FF),
            surfaceVariant = Color(0xFF2B1B47), onSurfaceVariant = Color(0xFFCDBBEA), primaryContainer = Color(0xFF3F2670), onPrimaryContainer = Color(0xFFEBDDFF)
        )
        else -> darkColorScheme(
            primary = Color(0xFFEDEDF2), onPrimary = Color(0xFF111114), secondary = Color(0xFF9C9CAA),
            background = Color(0xFF0B0B0F), onBackground = Color(0xFFEDEDF2), surface = Color(0xFF16161D), onSurface = Color(0xFFEDEDF2),
            surfaceVariant = Color(0xFF22222C), onSurfaceVariant = Color(0xFFB4B4C2), primaryContainer = Color(0xFF2C2C38), onPrimaryContainer = Color(0xFFEDEDF2)
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
