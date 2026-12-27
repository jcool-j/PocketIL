package io.github.jcool_j.pocketil.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color

/** Shared roles for the offline map overlays, full-screen panels and dialogs. */
internal class Palette(
    val surface: Int,
    val menuSurface: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val hairline: Int,
    val handle: Int,
    val accent: Int,
    val onAccent: Int,
    val accentSurface: Int,
    val destructive: Int,
    val ripple: Int,
)

private val day = Palette(
    surface = Color.WHITE,
    menuSurface = 0xFFF1F5F7.toInt(),
    textPrimary = 0xFF19282E.toInt(),
    textSecondary = 0xFF4C5D63.toInt(),
    hairline = 0xFFDBE3E6.toInt(),
    handle = 0xFF79898F.toInt(),
    accent = 0xFF006273.toInt(),
    onAccent = Color.WHITE,
    accentSurface = 0xFFC8EFF5.toInt(),
    destructive = 0xFFB3261E.toInt(),
    ripple = 0x28006273,
)

private val night = Palette(
    surface = 0xFF1C252B.toInt(),
    menuSurface = 0xFF27333A.toInt(),
    textPrimary = 0xFFE9F1F4.toInt(),
    textSecondary = 0xFFBBCBD1.toInt(),
    hairline = 0xFF414E55.toInt(),
    handle = 0xFF93A5AD.toInt(),
    accent = 0xFF85DAE9.toInt(),
    onAccent = 0xFF00363F.toInt(),
    accentSurface = 0xFF104650.toInt(),
    destructive = 0xFFFFB4AB.toInt(),
    ripple = 0x3385DAE9,
)

internal val Context.isNight: Boolean
    get() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

internal val Context.palette: Palette
    get() = if (isNight) night else day
