package com.nuvio.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.async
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.nuvio.tv.ui.theme.brandWordmarkResource
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.gif.repeatCount
import coil3.request.CachePolicy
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

    fun prepare(context: android.content.Context): android.media.MediaPlayer? {
        return runCatching {
            val afd = context.resources.openRawResourceFd(R.raw.startup_chime)
            android.media.MediaPlayer().apply {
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
        }.getOrNull()
    }

    fun startPrepared(mp: android.media.MediaPlayer?) {
        if (mp == null) return
        runCatching {
            activePlayers.add(mp)
            mp.start()
        }.onFailure {
            activePlayers.remove(mp)
            runCatching { mp.release() }
        }
    }

    fun play(context: android.content.Context) {
        startPrepared(prepare(context))
    }
}

private const val SPLASH_GIF_ASSET_URI = "file:///android_asset/splash/themoviemonk_splash.gif"

/**
 * Unified full-screen TheMovieMonk Netflix-style cinematic startup splash:
 * - Pre-warms startup_chime.wav (2.80s) and fires it on the exact frame the Monk
 *   intro GIF begins playing so every beat (Monk intro, Beat-2 glint, glide into 'O',
 *   letter-by-letter reveal, filmstrip ripple, and finale sheen) stays tightly locked
 *   to the audio with zero drift.
 * - Crossfades with a subtle theatrical push-in into Home once ready, or gently reveals
 *   a bottom spinner on the same screen if an older device is still loading.
 */
@Composable
fun TheMovieMonkIntroSplash(
    isAppReady: Boolean,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current.applicationContext
    val latestIsAppReadyState = rememberUpdatedState(isAppReady)
    val logoScale = remember { androidx.compose.animation.core.Animatable(1.0f) }
    val spinnerAlpha = remember { androidx.compose.animation.core.Animatable(0f) }
    val screenAlpha = remember { androidx.compose.animation.core.Animatable(1f) }

    val splashRequest = remember(context) {
        ImageRequest.Builder(context)
            .data(SPLASH_GIF_ASSET_URI)
            .repeatCount(0) // Play once cleanly in sync with startup_chime.wav, hold final frame
            .crossfade(false)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .diskCachePolicy(CachePolicy.DISABLED)
            .build()
    }
    val splashPainter = rememberAsyncImagePainter(model = splashRequest)
    val painterState by splashPainter.state.collectAsState()

    androidx.compose.runtime.LaunchedEffect(Unit) {
        var preparedChime: android.media.MediaPlayer? = null
        try {
            // Pre-prepare the chime WAV on IO in parallel with GIF decoding so start() has 0ms latency.
            val chimeDeferred = async(Dispatchers.IO) {
                StartupChimeAudio.prepare(context)
            }

            // Wait for frame 0 of the animated GIF to be ready (capped so startup can never hang).
            withTimeoutOrNull(1_500L) {
                splashPainter.state.first {
                    it is AsyncImagePainter.State.Success || it is AsyncImagePainter.State.Error
                }
            }

            // Fire the chime right as frame 0 begins rendering; detached so the tail never clips.
            preparedChime = chimeDeferred.await()
            if (preparedChime != null) {
                StartupChimeAudio.startPrepared(preparedChime)
                preparedChime = null // ownership transferred to StartupChimeAudio
            } else {
                launch(Dispatchers.IO) { StartupChimeAudio.play(context) }
            }

            // Exact 2.80s GIF/chime duration: hold through the finale light sweep (ends at 2.66s)
            // so the final ~150ms chime tail blends naturally across the exit crossfade.
            delay(2_700L)

            // If an older device is still loading Home, softly show a subtle spinner at the
            // bottom while holding cleanly on the completed logo (capped so it can never hang).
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

            // Signature Netflix-style final push-in while crossfading straight into Home.
            coroutineScope {
                launch {
                    logoScale.animateTo(
                        targetValue = 1.09f,
                        animationSpec = androidx.compose.animation.core.tween(
                            durationMillis = 380,
                            easing = androidx.compose.animation.core.FastOutSlowInEasing
                        )
                    )
                }
                launch {
                    screenAlpha.animateTo(
                        targetValue = 0f,
                        animationSpec = androidx.compose.animation.core.tween(durationMillis = 380)
                    )
                }
            }
        } finally {
            preparedChime?.let { runCatching { it.release() } }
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
        if (painterState is AsyncImagePainter.State.Error) {
            // Safe static fallback if an unusual ROM fails to decode the GIF asset.
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(id = R.drawable.livetv_wordmark_iptv),
                contentDescription = com.nuvio.tv.livetv.branding.LiveTvBranding.APP_NAME,
                modifier = Modifier
                    .height(148.dp)
                    .graphicsLayer {
                        scaleX = logoScale.value
                        scaleY = logoScale.value
                    },
                contentScale = ContentScale.Fit
            )
        } else {
            androidx.compose.foundation.Image(
                painter = splashPainter,
                contentDescription = com.nuvio.tv.livetv.branding.LiveTvBranding.APP_NAME,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = logoScale.value
                        scaleY = logoScale.value
                    },
                contentScale = ContentScale.Fit
            )
        }

        if (spinnerAlpha.value > 0f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 44.dp)
                    .size(NuvioTheme.spacing.xxxl)
                    .graphicsLayer { alpha = spinnerAlpha.value },
                contentAlignment = Alignment.Center
            ) {
                LoadingIndicator(modifier = Modifier.size(NuvioTheme.spacing.xxxl))
            }
        }
    }
}
