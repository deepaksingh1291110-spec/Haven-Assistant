package com.haven.assistant.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color

/** Haven's palette. The app is dark only. */
object HavenColors {
    // Surfaces
    val Background = Color(0xFF0A0A0A)
    val Inner = Color(0xFF101012)
    val ThinkingBox = Color(0xFF111113)
    val Card = Color(0xFF161618)
    val InputBar = Color(0xFF1C1C1E)

    // Lines
    val Divider = Color(0xFF1F1F24)
    val Border = Color(0xFF2A2A30)

    // Text
    val Title = Color(0xFFECECF0)
    val Body = Color(0xFFEEEEEE)
    val Muted = Color(0xFFA8A8B2)
    val Soft = Color(0xFF8E8E94)

    // Accents
    val Green = Color(0xFF6EDC8C)
    val GreenFill = Color(0xFF122218)
    val UserBubble = Color(0xFF1264E3)

    // Warnings and delete
    val Danger = Color(0xFFF28A84)
    val WarningFill = Color(0xFF3A1818)
    val WarningBorder = Color(0xFF702C2C)
    val WarningText = Color(0xFFF4B8B4)
}

val HavenColorScheme = darkColorScheme(
    primary = HavenColors.Green,
    onPrimary = HavenColors.Background,
    primaryContainer = HavenColors.GreenFill,
    onPrimaryContainer = HavenColors.Green,
    background = HavenColors.Background,
    onBackground = HavenColors.Title,
    surface = HavenColors.Card,
    onSurface = HavenColors.Body,
    surfaceVariant = HavenColors.Divider,
    onSurfaceVariant = HavenColors.Muted,
    outline = HavenColors.Border,
    outlineVariant = HavenColors.Divider,
    error = HavenColors.Danger,
    onError = HavenColors.Background,
    errorContainer = HavenColors.WarningFill,
    onErrorContainer = HavenColors.WarningText,
)
