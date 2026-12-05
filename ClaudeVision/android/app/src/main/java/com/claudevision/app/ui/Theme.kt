package com.claudevision.app.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Handyman
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MedicalServices
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

val ClaudeOrange = Color(0xFFE87B35)
val SpeakingBlue = Color(0xFF4D8DFF)
val ListeningRed = Color(0xFFFF453A)
val ReadyGreen = Color(0xFF30D158)
val ThinkingYellow = Color(0xFFFFD60A)

/** Translucent backing for controls over the camera picture. */
val Glass = Color.Black.copy(alpha = 0.42f)

@Composable
fun VisionClaudeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = ClaudeOrange,
            onPrimary = Color.White,
            secondary = ClaudeOrange,
            onSecondary = Color.White,
            background = Color.Black,
            surface = Color(0xFF121212),
            surfaceVariant = Color(0xFF1C1C1E),
        ),
    ) {
        // Nothing here sits inside a Surface that would set the text colour, and the
        // default is black: make white the default, whatever the phone's light/dark mode.
        CompositionLocalProvider(LocalContentColor provides Color.White, content = content)
    }
}

fun parseHexColor(hex: String, fallback: Color = ClaudeOrange): Color {
    val clean = hex.removePrefix("#")
    if (clean.length != 6) return fallback
    val value = clean.toLongOrNull(16) ?: return fallback
    return Color(0xFF000000 or value)
}

/** Material icons standing in for the SF Symbols of the iOS modes. */
object ModeIcons {
    val options: List<Pair<String, ImageVector>> = listOf(
        "visibility" to Icons.Filled.Visibility,
        "build" to Icons.Filled.Build,
        "thermostat" to Icons.Filled.Thermostat,
        "water_drop" to Icons.Filled.WaterDrop,
        "bolt" to Icons.Filled.Bolt,
        "qr_code_scanner" to Icons.Filled.QrCodeScanner,
        "inventory" to Icons.Filled.Inventory2,
        "shield" to Icons.Filled.Shield,
        "document_scanner" to Icons.Filled.DocumentScanner,
        "star" to Icons.Filled.Star,
        "favorite" to Icons.Filled.Favorite,
        "fire" to Icons.Filled.LocalFireDepartment,
        "eco" to Icons.Filled.Eco,
        "handyman" to Icons.Filled.Handyman,
        "brush" to Icons.Filled.Brush,
        "content_cut" to Icons.Filled.ContentCut,
        "shopping_cart" to Icons.Filled.ShoppingCart,
        "home" to Icons.Filled.Home,
        "car" to Icons.Filled.DirectionsCar,
        "flight" to Icons.Filled.Flight,
        "medical" to Icons.Filled.MedicalServices,
        "book" to Icons.AutoMirrored.Filled.MenuBook,
        "school" to Icons.Filled.School,
        "edit" to Icons.Filled.Edit,
        "music" to Icons.Filled.MusicNote,
        "movie" to Icons.Filled.Movie,
        "camera" to Icons.Filled.PhotoCamera,
        "games" to Icons.Filled.SportsEsports,
        "restaurant" to Icons.Filled.Restaurant,
        "cafe" to Icons.Filled.LocalCafe,
        "pets" to Icons.Filled.Pets,
        "public" to Icons.Filled.Public,
        "map" to Icons.Filled.Map,
        "lightbulb" to Icons.Filled.Lightbulb,
        "lock" to Icons.Filled.Lock,
        "key" to Icons.Filled.Key,
        "bar_chart" to Icons.Filled.BarChart,
        "calculate" to Icons.Filled.Calculate,
    )

    private val byName = options.toMap()

    fun forName(name: String): ImageVector = byName[name] ?: Icons.Filled.Star

    /** Icons offered for custom modes: everything but the built-in modes' own. */
    val customChoices: List<Pair<String, ImageVector>> = options.drop(9)
}

val ModeColors = listOf(
    "#E87B35", "#EF4444", "#F59E0B", "#EAB308",
    "#22C55E", "#06B6D4", "#3B82F6", "#6366F1",
    "#A855F7", "#EC4899", "#F43F5E", "#84CC16",
)
