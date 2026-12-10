package com.nuvio.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.nuvio.tv.ui.theme.brandWordmarkResource
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioPrimitives
import com.nuvio.tv.ui.theme.NuvioTheme

@Composable
fun StartupSplashScreen(
    profileColorHex: String?,
    profileBackgroundUrl: String?,
    backgroundCacheKey: String? = null,
    skipGradient: Boolean = false,
    brandWordmarkRes: Int? = null,
    modifier: Modifier = Modifier
) {
    val avatarColor = remember(profileColorHex) {
        profileColorHex?.let {
            runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull()
        } ?: NuvioPrimitives.blue500
    }

    Box(modifier = modifier.fillMaxSize().background(Color.Black)) {
        if (!profileBackgroundUrl.isNullOrBlank()) {
            val imageData: Any = if (profileBackgroundUrl.startsWith("file:")) {
                java.io.File(java.net.URI(profileBackgroundUrl))
            } else {
                profileBackgroundUrl
            }
            val request = ImageRequest.Builder(LocalContext.current)
                .data(imageData)
                .crossfade(false)
            if (backgroundCacheKey != null) {
                request.memoryCacheKey(backgroundCacheKey)
                    .diskCacheKey(backgroundCacheKey)
                    .placeholderMemoryCacheKey(backgroundCacheKey)
            }
            AsyncImage(
                model = request.build(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else if (!skipGradient) {
            val baseBg = Color(0xFF121212)
            val baseBgElevated = NuvioPrimitives.neutral875
            val gradientTop = lerp(baseBgElevated, avatarColor, 0.3f)
            val gradientMid = lerp(baseBg, avatarColor, 0.14f)
            val halfFadeStrong = avatarColor.copy(alpha = 0.26f)
            val halfFadeSoft = avatarColor.copy(alpha = 0.08f)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                    .background(
                        brush = Brush.verticalGradient(
                            colorStops = arrayOf(
                                0f to gradientTop,
                                0.42f to gradientMid,
                                1f to baseBg
                            )
                        )
                    )
                    .background(
                        brush = Brush.horizontalGradient(
                            colorStops = arrayOf(
                                0f to halfFadeStrong,
                                0.45f to halfFadeSoft,
                                0.72f to Color.Transparent,
                                1f to Color.Transparent
                            )
                        )
                    )
            )
        }

        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Live TV fork: Nuvio One logo (in the theme's colors) and what the app does.
            BrandWordmark(
                modifier = Modifier.height(88.dp),
                contentDescription = com.nuvio.tv.livetv.branding.LiveTvBranding.APP_NAME,
                drawableOverride = com.nuvio.tv.livetv.branding.LiveTvBranding.iptvWordmark(
                    brandWordmarkRes ?: NuvioTheme.currentTheme.brandWordmarkResource
                )
            )
            androidx.compose.foundation.layout.Spacer(modifier = Modifier.height(14.dp))
            androidx.tv.material3.Text(
                text = com.nuvio.tv.livetv.branding.LiveTvBranding.TAGLINE,
                color = Color(0xFFC8CDD7).copy(alpha = 0.85f),
                fontSize = 16.sp
            )
            // Clear room between the tagline and the loading circle (they never overlap: they're
            // stacked, and this gap keeps them visually apart too).
            Spacer(modifier = Modifier.height(56.dp))
            LoadingIndicator(modifier = Modifier.size(NuvioTheme.spacing.xxxl))
        }
    }
}

// Retains active intro MediaPlayers until natural completion so unmounting the splash
// never abruptly cuts off the tail of the startup chime.
private object StartupChimeAudio {
    private val activePlayers = java.util.Collections.synchronizedSet(mutableSetOf<android.media.MediaPlayer>())

    fun play(context: android.content.Context) {
        runCatching {
            val afd = context.resources.openRawResourceFd(R.raw.startup_chime)
            val mp = android.media.MediaPlayer().apply {
                setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
                setVolume(1f, 1f)
                setOnCompletionListener { done ->
                    activePlayers.remove(done)
                    runCatching { done.release() }
                }
                setOnErrorListener { failed, _, _ ->
                    activePlayers.remove(failed)
                    runCatching { failed.release() }
                    true
                }
                prepare()
            }
            activePlayers.add(mp)
            mp.start()
        }
    }
}

/**
 * Unified full-screen TheMovieMonk cinematic startup splash:
 * - Plays the full startup chime uninterrupted (never clipped on exit).
 * - Smoothly reveals the logo + softly fading tagline underneath.
 * - Crossfades straight into Home once ready, or gently reveals a spinner on the same
 *   screen if an older device is still loading past the intro animation.
 */
@Composable
fun TheMovieMonkIntroSplash(
    isAppReady: Boolean,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current.applicationContext
    val latestIsAppReadyState = rememberUpdatedState(isAppReady)
    val logoAlpha = remember { androidx.compose.animation.core.Animatable(0f) }
    val logoScale = remember { androidx.compose.animation.core.Animatable(0.88f) }
    val taglineAlpha = remember { androidx.compose.animation.core.Animatable(0f) }
    val taglineOffsetY = remember { androidx.compose.animation.core.Animatable(10f) }
    val spinnerAlpha = remember { androidx.compose.animation.core.Animatable(0f) }
    val screenAlpha = remember { androidx.compose.animation.core.Animatable(1f) }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        try {
            // Brief settle so cold-start Activity inflation doesn't stutter the first audio buffer
            delay(160L)

            // Play the full 2.80s chime on IO; detached from composition disposal so the tail
            // rings out smoothly across the crossfade into Home.
            launch(Dispatchers.IO) {
                StartupChimeAudio.play(context)
            }

            // Smooth GPU-only reveal: logo fades/zooms in while tagline softly fades in underneath.
            coroutineScope {
                launch {
                    logoAlpha.animateTo(
                        targetValue = 1f,
                        animationSpec = androidx.compose.animation.core.tween(durationMillis = 550)
                    )
                }
                launch {
                    logoScale.animateTo(
                        targetValue = 1.04f,
                        animationSpec = androidx.compose.animation.core.tween(
                            durationMillis = 1800,
                            easing = androidx.compose.animation.core.FastOutSlowInEasing
                        )
                    )
                }
                launch {
                    delay(360L)
                    coroutineScope {
                        launch {
                            taglineAlpha.animateTo(
                                targetValue = 0.85f,
                                animationSpec = androidx.compose.animation.core.tween(durationMillis = 700)
                            )
                        }
                        launch {
                            taglineOffsetY.animateTo(
                                targetValue = 0f,
                                animationSpec = androidx.compose.animation.core.tween(
                                    durationMillis = 700,
                                    easing = androidx.compose.animation.core.FastOutSlowInEasing
                                )
                            )
                        }
                    }
                }
            }

            // Let the chime resolve naturally before fading into Home (160 + 1800 + 750 = ~2.71s,
            // so the final ~250ms chime tail blends right over the 400ms crossfade).
            delay(750L)

            // If an older device is still loading Home, softly show a subtle spinner on the
            // same unified screen until Home is ready (capped so it can never hang).
            if (!latestIsAppReadyState.value) {
                launch {
                    spinnerAlpha.animateTo(
                        targetValue = 1f,
                        animationSpec = androidx.compose.animation.core.tween(durationMillis = 300)
                    )
                }
                withTimeoutOrNull(8_000L) {
                    snapshotFlow { latestIsAppReadyState.value }.first { it }
                }
            }

            screenAlpha.animateTo(
                targetValue = 0f,
                animationSpec = androidx.compose.animation.core.tween(durationMillis = 400)
            )
        } finally {
            onFinished()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = screenAlpha.value }
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(id = R.drawable.livetv_wordmark_iptv),
                contentDescription = com.nuvio.tv.livetv.branding.LiveTvBranding.APP_NAME,
                modifier = Modifier
                    .height(110.dp)
                    .graphicsLayer {
                        alpha = logoAlpha.value
                        scaleX = logoScale.value
                        scaleY = logoScale.value
                    },
                contentScale = ContentScale.Fit
            )
            Spacer(modifier = Modifier.height(14.dp))
            androidx.tv.material3.Text(
                text = com.nuvio.tv.livetv.branding.LiveTvBranding.TAGLINE,
                color = Color(0xFFC8CDD7),
                fontSize = 16.sp,
                modifier = Modifier.graphicsLayer {
                    alpha = taglineAlpha.value
                    translationY = taglineOffsetY.value
                }
            )
            Spacer(modifier = Modifier.height(48.dp))
            Box(
                modifier = Modifier
                    .size(NuvioTheme.spacing.xxxl)
                    .graphicsLayer { alpha = spinnerAlpha.value },
                contentAlignment = Alignment.Center
            ) {
                if (spinnerAlpha.value > 0f) {
                    LoadingIndicator(modifier = Modifier.size(NuvioTheme.spacing.xxxl))
                }
            }
        }
    }
}
