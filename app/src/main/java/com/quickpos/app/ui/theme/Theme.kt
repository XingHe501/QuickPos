package com.quickpos.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val BrandGreen = Color(0xff006C53)

@Composable
fun quickPosColorScheme(themeMode: Int): ColorScheme {
    val dark = when (themeMode) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
    return if (dark) {
        darkColorScheme(
            primary = Color(0xff72DEB8),
            onPrimary = Color(0xff00382A),
            primaryContainer = Color(0xff064D3D),
            onPrimaryContainer = Color(0xffC2FFE9),
            surface = Color(0xff14201D),
            background = Color(0xff101916),
            secondaryContainer = Color(0xff245747)
        )
    } else {
        lightColorScheme(
            primary = BrandGreen,
            onPrimary = Color.White,
            primaryContainer = Color(0xffDAF6EA),
            onPrimaryContainer = Color(0xff004D3C),
            surface = Color.White,
            background = Color(0xffF4F7F6),
            onSurface = Color(0xff172C25),
            secondaryContainer = Color(0xffDCF5EB),
            onSecondaryContainer = BrandGreen,
            surfaceVariant = Color(0xffEEF3F0),
            onSurfaceVariant = Color(0xff56665F)
        )
    }
}
