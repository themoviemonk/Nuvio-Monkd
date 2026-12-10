@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.drawable.Drawable
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Glow
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.nuvio.tv.LocalOpenSidebar
import com.nuvio.tv.ui.components.LoadingIndicator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val PillSurface = Color(0xFF17171B)
private val PillFocusedSurface = Color(0xFF282830)
private val PillBorder = Color.White.copy(alpha = 0.10f)
private val PillFocusedBorder = Color.White.copy(alpha = 0.90f)
private val DefaultCardTint = Color(0xFF263042)

private data class RenderedTvApp(
    val app: InstalledTvApp,
    val bannerBitmap: ImageBitmap?,
    val iconBitmap: ImageBitmap?,
    val accentColor: Color
)

@Composable
fun TvAppsScreen() {
    val context = LocalContext.current
    val openSidebar = LocalOpenSidebar.current
    var apps by remember { mutableStateOf<List<RenderedTvApp>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    val firstAppFocus = remember { FocusRequester() }
    val firstShortcutFocus = remember { FocusRequester() }

    BackHandler {
        openSidebar()
    }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            HomeLauncherManager.loadInstalledTvApps(context).map { app ->
                val bannerRaw = app.banner?.toBitmapBounded(maxWidth = 320, maxHeight = 180)
                val iconRaw = if (bannerRaw == null) {
                    app.icon?.toBitmapBounded(maxWidth = 128, maxHeight = 128)
                } else {
                    null
                }
                val accent = (bannerRaw ?: iconRaw)?.extractDominantAccent() ?: DefaultCardTint
                RenderedTvApp(
                    app = app,
                    bannerBitmap = bannerRaw?.asImageBitmap(),
                    iconBitmap = iconRaw?.asImageBitmap(),
                    accentColor = accent
                )
            }
        }
        apps = loaded
        isLoading = false
        runCatching {
            if (loaded.isNotEmpty()) {
                firstAppFocus.requestFocus()
            } else {
                firstShortcutFocus.requestFocus()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(start = 76.dp, end = 52.dp, top = 28.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Header + compact Apple TV glass system pills on a single clean row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Apps",
                color = Color.White,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold
            )

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
            ) {
                item(key = "sys_settings") {
                    SystemShortcutPill(
                        label = "Settings",
                        icon = Icons.Default.Settings,
                        modifier = Modifier.focusRequester(firstShortcutFocus),
                        onClick = { HomeLauncherManager.openDeviceSettings(context) }
                    )
                }
                item(key = "sys_wifi") {
                    SystemShortcutPill(
                        label = "Wi-Fi",
                        icon = Icons.Default.Wifi,
                        onClick = {
                            HomeLauncherManager.openSettingsAction(context, Settings.ACTION_WIFI_SETTINGS)
                        }
                    )
                }
                item(key = "sys_display") {
                    SystemShortcutPill(
                        label = "Display & Sound",
                        icon = Icons.Default.Tv,
                        onClick = {
                            HomeLauncherManager.openSettingsAction(context, Settings.ACTION_DISPLAY_SETTINGS)
                        }
                    )
                }
                item(key = "sys_manage_apps") {
                    SystemShortcutPill(
                        label = "Manage Apps",
                        icon = Icons.Default.Apps,
                        onClick = {
                            HomeLauncherManager.openSettingsAction(
                                context,
                                Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS
                            )
                        }
                    )
                }
            }
        }

        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                LoadingIndicator()
            }
        } else if (apps.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No other apps found on this device.",
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = 15.sp
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 180.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(
                    start = 6.dp,
                    end = 6.dp,
                    top = 8.dp,
                    bottom = 32.dp
                ),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp)
            ) {
                itemsIndexed(
                    items = apps,
                    key = { _, item -> item.app.packageName }
                ) { index, item ->
                    AppleTvAppCard(
                        item = item,
                        modifier = if (index == 0) {
                            Modifier.focusRequester(firstAppFocus)
                        } else {
                            Modifier
                        },
                        onClick = {
                            runCatching { context.startActivity(item.app.launchIntent) }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun SystemShortcutPill(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(50)
    Card(
        onClick = onClick,
        modifier = modifier.height(40.dp),
        shape = CardDefaults.shape(shape = shape),
        colors = CardDefaults.colors(
            containerColor = PillSurface,
            focusedContainerColor = PillFocusedSurface
        ),
        border = CardDefaults.border(
            border = Border(BorderStroke(1.dp, PillBorder), shape = shape),
            focusedBorder = Border(BorderStroke(1.75.dp, PillFocusedBorder), shape = shape)
        ),
        scale = CardDefaults.scale(focusedScale = 1.05f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = Color.White.copy(alpha = 0.88f),
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

/**
 * Clean Apple TV / Monet-style 16:9 rounded-rectangular app tile:
 * - Uses full-bleed Android TV banners when the app provides one.
 * - For apps with only a square icon, renders a Monet tonal gradient card derived
 *   from the icon's own brand color with the icon centered cleanly inside.
 * - Places the app label neatly below the card so the tile itself stays uncluttered.
 */
@Composable
private fun AppleTvAppCard(
    item: RenderedTvApp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }
    val cardShape = RoundedCornerShape(18.dp)
    val labelColor by animateColorAsState(
        targetValue = if (isFocused) Color.White else Color.White.copy(alpha = 0.68f),
        animationSpec = tween(durationMillis = 150),
        label = "appCardLabelColor"
    )
    val darkSurface = remember(item.accentColor) {
        Color(
            red = (item.accentColor.red * 0.28f).coerceIn(0.05f, 0.26f),
            green = (item.accentColor.green * 0.28f).coerceIn(0.05f, 0.26f),
            blue = (item.accentColor.blue * 0.28f).coerceIn(0.06f, 0.28f),
            alpha = 1f
        )
    }
    val brightSurface = remember(item.accentColor) {
        Color(
            red = (item.accentColor.red * 0.62f).coerceIn(0.12f, 0.58f),
            green = (item.accentColor.green * 0.62f).coerceIn(0.12f, 0.58f),
            blue = (item.accentColor.blue * 0.62f).coerceIn(0.14f, 0.62f),
            alpha = 1f
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Card(
            onClick = onClick,
            modifier = modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .onFocusChanged { isFocused = it.isFocused },
            shape = CardDefaults.shape(shape = cardShape),
            colors = CardDefaults.colors(
                containerColor = darkSurface,
                focusedContainerColor = darkSurface
            ),
            border = CardDefaults.border(
                border = Border(
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                    shape = cardShape
                ),
                focusedBorder = Border(
                    border = BorderStroke(2.5.dp, Color.White.copy(alpha = 0.95f)),
                    shape = cardShape
                )
            ),
            glow = CardDefaults.glow(
                focusedGlow = Glow(
                    elevationColor = item.accentColor.copy(alpha = 0.55f),
                    elevation = 16.dp
                )
            ),
            scale = CardDefaults.scale(focusedScale = 1.07f)
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (item.bannerBitmap != null) {
                    Image(
                        bitmap = item.bannerBitmap,
                        contentDescription = item.app.label,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    // Monet-style tonal surface gradient extracted from the app's own icon
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(brightSurface, darkSurface)
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (item.iconBitmap != null) {
                            Image(
                                bitmap = item.iconBitmap,
                                contentDescription = item.app.label,
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(RoundedCornerShape(14.dp)),
                                contentScale = ContentScale.Fit
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.White.copy(alpha = 0.10f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Apps,
                                    contentDescription = item.app.label,
                                    tint = Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                    }
                }

                // Subtle Apple TV top glass highlight sheen
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0f to Color.White.copy(alpha = if (isFocused) 0.16f else 0.08f),
                                    0.42f to Color.Transparent,
                                    1f to Color.Black.copy(alpha = 0.12f)
                                )
                            )
                        )
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = item.app.label,
            color = labelColor,
            fontSize = 13.sp,
            fontWeight = if (isFocused) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
        )
    }
}

private fun Drawable.toBitmapBounded(maxWidth: Int, maxHeight: Int): Bitmap? = runCatching {
    val rawW = intrinsicWidth.takeIf { it > 0 } ?: maxWidth
    val rawH = intrinsicHeight.takeIf { it > 0 } ?: maxHeight
    val scale = minOf(maxWidth.toFloat() / rawW.toFloat(), maxHeight.toFloat() / rawH.toFloat(), 1f)
    val targetW = (rawW * scale).toInt().coerceAtLeast(1)
    val targetH = (rawH * scale).toInt().coerceAtLeast(1)
    val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    setBounds(0, 0, targetW, targetH)
    draw(canvas)
    bitmap
}.getOrNull()

/**
 * Lightweight brand-color sampler for Monet-style card gradients and focus glow.
 * Samples an 8x8 grid of pixels on IO so it takes < 0.2ms per app and needs zero extra libraries.
 */
private fun Bitmap.extractDominantAccent(): Color {
    val stepX = (width / 8).coerceAtLeast(1)
    val stepY = (height / 8).coerceAtLeast(1)
    var rSum = 0L
    var gSum = 0L
    var bSum = 0L
    var count = 0L
    var fallbackR = 0L
    var fallbackG = 0L
    var fallbackB = 0L
    var fallbackCount = 0L
    val hsv = FloatArray(3)

    var y = stepY / 2
    while (y < height) {
        var x = stepX / 2
        while (x < width) {
            val pixel = getPixel(x, y)
            val a = AndroidColor.alpha(pixel)
            if (a >= 140) {
                val r = AndroidColor.red(pixel)
                val g = AndroidColor.green(pixel)
                val b = AndroidColor.blue(pixel)
                fallbackR += r
                fallbackG += g
                fallbackB += b
                fallbackCount++
                AndroidColor.RGBToHSV(r, g, b, hsv)
                // Prefer colorful, non-black/non-white brand pixels for rich Monet tinting
                if (hsv[1] >= 0.22f && hsv[2] in 0.18f..0.95f) {
                    rSum += r
                    gSum += g
                    bSum += b
                    count++
                }
            }
            x += stepX
        }
        y += stepY
    }

    return when {
        count > 0L -> Color(
            red = (rSum / count).toInt().coerceIn(0, 255),
            green = (gSum / count).toInt().coerceIn(0, 255),
            blue = (bSum / count).toInt().coerceIn(0, 255)
        )
        fallbackCount > 0L -> Color(
            red = (fallbackR / fallbackCount).toInt().coerceIn(36, 200),
            green = (fallbackG / fallbackCount).toInt().coerceIn(36, 200),
            blue = (fallbackB / fallbackCount).toInt().coerceIn(42, 210)
        )
        else -> DefaultCardTint
    }
}
