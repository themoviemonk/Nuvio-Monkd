@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.nuvio.tv.LocalOpenSidebar
import com.nuvio.tv.ui.components.LoadingIndicator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val MonkOrange = Color(0xFFF24E1E)
private val MonkCardBg = Color(0xFF141416)
private val MonkCardFocusedBg = Color(0xFF23130D)
private val MonkBorder = Color(0xFF28282E)

private data class RenderedTvApp(
    val app: InstalledTvApp,
    val iconBitmap: ImageBitmap?
)

@Composable
fun TvAppsScreen() {
    val context = LocalContext.current
    val openSidebar = LocalOpenSidebar.current
    var apps by remember { mutableStateOf<List<RenderedTvApp>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    val firstShortcutFocus = remember { FocusRequester() }

    BackHandler {
        openSidebar()
    }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            HomeLauncherManager.loadInstalledTvApps(context).map { app ->
                RenderedTvApp(
                    app = app,
                    iconBitmap = app.icon?.toSafeImageBitmap(96)
                )
            }
        }
        apps = loaded
        isLoading = false
        runCatching { firstShortcutFocus.requestFocus() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(start = 72.dp, end = 48.dp, top = 28.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Text(
            text = "Apps & System",
            color = Color.White,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold
        )

        // Quick shortcuts to Fire TV / Android TV system settings
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(vertical = 2.dp)
        ) {
            item(key = "sys_settings") {
                SystemShortcutPill(
                    label = "System Settings",
                    icon = Icons.Default.Settings,
                    modifier = Modifier.focusRequester(firstShortcutFocus),
                    onClick = { HomeLauncherManager.openDeviceSettings(context) }
                )
            }
            item(key = "sys_wifi") {
                SystemShortcutPill(
                    label = "Wi-Fi & Network",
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

        Text(
            text = "Installed TV Apps",
            color = Color.White.copy(alpha = 0.72f),
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )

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
                columns = GridCells.Adaptive(minSize = 152.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(bottom = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(items = apps, key = { it.app.packageName }) { item ->
                    TvAppTile(
                        item = item,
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
    val shape = RoundedCornerShape(14.dp)
    Card(
        onClick = onClick,
        modifier = modifier.height(50.dp),
        shape = CardDefaults.shape(shape = shape),
        colors = CardDefaults.colors(
            containerColor = MonkCardBg,
            focusedContainerColor = MonkCardFocusedBg
        ),
        border = CardDefaults.border(
            border = Border(BorderStroke(1.dp, MonkBorder), shape = shape),
            focusedBorder = Border(BorderStroke(2.dp, MonkOrange), shape = shape)
        ),
        scale = CardDefaults.scale(focusedScale = 1.04f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = MonkOrange,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = label,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun TvAppTile(
    item: RenderedTvApp,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(126.dp),
        shape = CardDefaults.shape(shape = shape),
        colors = CardDefaults.colors(
            containerColor = MonkCardBg,
            focusedContainerColor = MonkCardFocusedBg
        ),
        border = CardDefaults.border(
            border = Border(BorderStroke(1.dp, MonkBorder), shape = shape),
            focusedBorder = Border(BorderStroke(2.dp, MonkOrange), shape = shape)
        ),
        scale = CardDefaults.scale(focusedScale = 1.05f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (item.iconBitmap != null) {
                Image(
                    bitmap = item.iconBitmap,
                    contentDescription = item.app.label,
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(12.dp)),
                    contentScale = ContentScale.Fit
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF222228)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Apps,
                        contentDescription = item.app.label,
                        tint = MonkOrange,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = item.app.label,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

private fun Drawable.toSafeImageBitmap(sizePx: Int): ImageBitmap? = runCatching {
    val w = intrinsicWidth.takeIf { it > 0 }?.coerceAtMost(sizePx * 2) ?: sizePx
    val h = intrinsicHeight.takeIf { it > 0 }?.coerceAtMost(sizePx * 2) ?: sizePx
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    setBounds(0, 0, canvas.width, canvas.height)
    draw(canvas)
    bitmap.asImageBitmap()
}.getOrNull()
