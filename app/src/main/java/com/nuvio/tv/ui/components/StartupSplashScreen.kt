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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.nuvio.tv.ui.theme.brandWordmarkResource
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioPrimitives
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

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

private enum class SplashGlyphKind {
    TOP_LEFT, TOP_THE, TOP_RIGHT, MONK, WORDMARK, FILM_TOP, FILM_SQ, FILM_BOT, TAGLINE
}

private data class SplashGlyph(
    val kind: SplashGlyphKind,
    val ax: Int,
    val ay: Int,
    val w: Int,
    val h: Int,
    val origX: Int,
    val origY: Int,
    val isOrange: Boolean
) {
    val cx: Float get() = origX + w * 0.5f
    val cy: Float get() = origY + h * 0.5f
}

private const val SPLASH_LOGO_SRC_W = 1000f
private const val SPLASH_LOGO_SRC_H = 376f
private const val SPLASH_DURATION_SEC = 2.80f

// Exact pixel-accurate sprite rectangles inside res/drawable-nodpi/themoviemonk_splash_atlas.png
private val SPLASH_ATLAS_GLYPHS: List<SplashGlyph> = listOf(
    SplashGlyph(SplashGlyphKind.TOP_LEFT, 6, 6, 447, 50, 0, 0, false),
    SplashGlyph(SplashGlyphKind.TOP_THE, 459, 6, 98, 50, 454, 0, false),
    SplashGlyph(SplashGlyphKind.TOP_RIGHT, 563, 6, 446, 50, 554, 0, false),
    SplashGlyph(SplashGlyphKind.WORDMARK, 6, 62, 112, 120, 0, 64, true),
    SplashGlyph(SplashGlyphKind.WORDMARK, 124, 62, 124, 122, 114, 63, true),
    SplashGlyph(SplashGlyphKind.WORDMARK, 254, 62, 106, 118, 232, 64, true),
    SplashGlyph(SplashGlyphKind.WORDMARK, 366, 62, 54, 119, 338, 64, true),
    SplashGlyph(SplashGlyphKind.WORDMARK, 426, 62, 86, 119, 394, 64, true),
    SplashGlyph(SplashGlyphKind.WORDMARK, 518, 62, 113, 119, 483, 64, false),
    SplashGlyph(SplashGlyphKind.MONK, 637, 62, 124, 123, 598, 63, false),
    SplashGlyph(SplashGlyphKind.WORDMARK, 767, 62, 90, 119, 724, 64, false),
    SplashGlyph(SplashGlyphKind.WORDMARK, 863, 62, 96, 119, 816, 64, false),
    SplashGlyph(SplashGlyphKind.WORDMARK, 965, 62, 27, 31, 912, 149, false),
    SplashGlyph(SplashGlyphKind.WORDMARK, 998, 62, 7, 41, 943, 139, false),
    SplashGlyph(SplashGlyphKind.WORDMARK, 6, 191, 31, 40, 956, 140, false),
    SplashGlyph(SplashGlyphKind.FILM_TOP, 6, 237, 1000, 13, 0, 199, false),
    SplashGlyph(SplashGlyphKind.FILM_SQ, 6, 256, 70, 68, 0, 221, false),
    SplashGlyph(SplashGlyphKind.FILM_SQ, 82, 256, 71, 68, 102, 221, false),
    SplashGlyph(SplashGlyphKind.FILM_SQ, 159, 256, 70, 68, 210, 221, false),
    SplashGlyph(SplashGlyphKind.FILM_SQ, 235, 256, 71, 68, 313, 221, false),
    SplashGlyph(SplashGlyphKind.FILM_SQ, 312, 256, 71, 68, 409, 221, false),
    SplashGlyph(SplashGlyphKind.FILM_SQ, 389, 256, 71, 68, 513, 221, false),
    SplashGlyph(SplashGlyphKind.FILM_SQ, 466, 256, 71, 68, 620, 221, false),
    SplashGlyph(SplashGlyphKind.FILM_SQ, 543, 256, 71, 68, 724, 221, false),
    SplashGlyph(SplashGlyphKind.FILM_SQ, 620, 256, 70, 68, 827, 221, false),
    SplashGlyph(SplashGlyphKind.FILM_SQ, 696, 256, 69, 68, 931, 221, false),
    SplashGlyph(SplashGlyphKind.FILM_BOT, 6, 330, 1000, 14, 0, 298, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 6, 350, 36, 43, 2, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 48, 350, 45, 43, 44, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 99, 350, 46, 43, 92, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 151, 350, 26, 43, 144, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 183, 350, 25, 43, 212, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 214, 350, 38, 43, 242, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 258, 350, 30, 43, 283, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 294, 350, 26, 43, 316, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 326, 350, 26, 43, 347, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 358, 350, 30, 43, 374, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 394, 350, 38, 43, 399, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 438, 350, 8, 43, 441, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 452, 350, 37, 43, 456, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 495, 350, 46, 43, 499, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 547, 350, 26, 43, 550, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 579, 350, 38, 43, 581, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 623, 350, 30, 43, 622, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 659, 350, 26, 43, 691, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 691, 350, 45, 43, 720, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 742, 350, 24, 43, 771, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 772, 350, 33, 43, 798, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 811, 350, 30, 43, 834, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 847, 350, 7, 43, 868, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 860, 350, 45, 43, 880, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 911, 350, 38, 43, 931, 323, false),
    SplashGlyph(SplashGlyphKind.TAGLINE, 955, 350, 27, 43, 973, 323, false)
)

private val SPLASH_TOP_LEFT = SPLASH_ATLAS_GLYPHS.first { it.kind == SplashGlyphKind.TOP_LEFT }
private val SPLASH_TOP_THE = SPLASH_ATLAS_GLYPHS.first { it.kind == SplashGlyphKind.TOP_THE }
private val SPLASH_TOP_RIGHT = SPLASH_ATLAS_GLYPHS.first { it.kind == SplashGlyphKind.TOP_RIGHT }
private val SPLASH_MONK = SPLASH_ATLAS_GLYPHS.first { it.kind == SplashGlyphKind.MONK }
private val SPLASH_WORDMARK = SPLASH_ATLAS_GLYPHS.filter { it.kind == SplashGlyphKind.WORDMARK }
private val SPLASH_FILM_TOP = SPLASH_ATLAS_GLYPHS.first { it.kind == SplashGlyphKind.FILM_TOP }
private val SPLASH_FILM_SQUARES = SPLASH_ATLAS_GLYPHS.filter { it.kind == SplashGlyphKind.FILM_SQ }
private val SPLASH_FILM_BOT = SPLASH_ATLAS_GLYPHS.first { it.kind == SplashGlyphKind.FILM_BOT }
private val SPLASH_TAGLINE = SPLASH_ATLAS_GLYPHS.filter { it.kind == SplashGlyphKind.TAGLINE }

private val RIBBON_OFFSETS = floatArrayOf(-58f, -38f, -20f, -8f, 0f, 10f, 24f, 40f, 60f)
private val RIBBON_WIDTHS = floatArrayOf(14f, 10f, 18f, 9f, 22f, 10f, 16f, 11f, 14f)
private val RIBBON_SPEEDS = floatArrayOf(0.85f, 1.15f, 0.95f, 1.25f, 1.0f, 1.2f, 0.9f, 1.1f, 0.8f)
private val RIBBON_COLORS = arrayOf(
    Color(0xFFF2551C), Color(0xFFFF9B38), Color(0xFFF76E24),
    Color(0xFFFFB24A), Color(0xFFFF8830), Color(0xFFFFAE44),
    Color(0xFFF56720), Color(0xFFFF9435), Color(0xFFEB4D18)
)

private fun clamp01(v: Float): Float = v.coerceIn(0f, 1f)
private fun lerpF(a: Float, b: Float, t: Float): Float = a + (b - a) * t
private fun easeOutCubic(t: Float): Float {
    val c = clamp01(t)
    val f = 1f - c
    return 1f - f * f * f
}
private fun easeOutQuint(t: Float): Float {
    val c = clamp01(t)
    val f = 1f - c
    return 1f - f * f * f * f * f
}
private fun easeInOutQuint(t: Float): Float {
    val c = clamp01(t)
    return if (c < 0.5f) 16f * c * c * c * c * c else 1f - (-2f * c + 2f).toDouble().pow(5.0).toFloat() * 0.5f
}
private fun easeOutBackSoft(t: Float): Float {
    val c = clamp01(t)
    val c1 = 1.15f
    val c3 = c1 + 1f
    val x = c - 1f
    return 1f + c3 * x * x * x + c1 * x * x
}
private fun gaussPeak(t: Float, center: Float, width: Float): Float {
    val d = (t - center) / width
    return exp((-d * d).toDouble()).toFloat()
}

private fun DrawScope.drawAtlasGlyph(
    atlas: ImageBitmap,
    g: SplashGlyph,
    dstCx: Float,
    dstCy: Float,
    scale: Float,
    alpha: Float
) {
    if (alpha <= 0.004f || scale <= 0.01f) return
    val dw = (g.w * scale).roundToInt().coerceAtLeast(1)
    val dh = (g.h * scale).roundToInt().coerceAtLeast(1)
    val dl = (dstCx - dw * 0.5f).roundToInt()
    val dt = (dstCy - dh * 0.5f).roundToInt()
    drawImage(
        image = atlas,
        srcOffset = IntOffset(g.ax, g.ay),
        srcSize = IntSize(g.w, g.h),
        dstOffset = IntOffset(dl, dt),
        dstSize = IntSize(dw, dh),
        alpha = alpha.coerceIn(0f, 1f),
        // Hardware single-tap bilinear filtering: smooth, razor-sharp, 8-10x faster on TV GPUs
        // than FilterQuality.High (16-tap cubic shader).
        filterQuality = FilterQuality.Low
    )
}

/**
 * Unified full-screen TheMovieMonk Netflix-style native 60fps 32-bit GPU startup splash:
 * - Zero GIF quantization, zero full-screen offscreen FBOs, and zero per-frame shader allocations.
 * - Pre-caches all radial/ribbon gradient brushes once in drawWithCache and renders the lossless
 *   ARGB_8888 sprite atlas on a single GPU Canvas while Home composition is deferred until settled.
 * - Locked 1:1 to startup_chime.wav (2.80s): Beat-1 Monk hero intro, Beat-2 golden glow pulse,
 *   smooth glide into the 'O' position, organic letter-by-letter reveal, filmstrip ripple,
 *   tagline wave, and final cinema sheen.
 */
@Composable
fun TheMovieMonkIntroSplash(
    isAppReady: Boolean,
    onAnimationSettled: () -> Unit = {},
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current.applicationContext
    val latestIsAppReadyState = rememberUpdatedState(isAppReady)
    val latestOnAnimationSettled = rememberUpdatedState(onAnimationSettled)
    val timelineSec = remember { androidx.compose.animation.core.Animatable(0f) }
    val exitScale = remember { androidx.compose.animation.core.Animatable(1.0f) }
    val spinnerAlpha = remember { androidx.compose.animation.core.Animatable(0f) }
    val screenAlpha = remember { androidx.compose.animation.core.Animatable(1f) }

    // Decode lossless ARGB_8888 sprite atlas at exact 1:1 pixel dimensions (never RGB565).
    val atlasBitmap = remember(context) {
        runCatching {
            val opts = android.graphics.BitmapFactory.Options().apply {
                inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
                inScaled = false
            }
            android.graphics.BitmapFactory.decodeResource(
                context.resources,
                R.drawable.themoviemonk_splash_atlas,
                opts
            )?.asImageBitmap()
        }.getOrNull()
    }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        var preparedChime: android.media.MediaPlayer? = null
        try {
            val chimeDeferred = async(Dispatchers.IO) {
                StartupChimeAudio.prepare(context)
            }
            // Let Fire TV / Android TV's window launch transition finish cleanly on pure black
            // before frame 0 begins so the Monk intro starts at a rock-solid 60fps.
            delay(220L)
            preparedChime = chimeDeferred.await()

            // Align audio start to the exact VSYNC boundary of frame 0.
            withFrameNanos { }
            if (preparedChime != null) {
                StartupChimeAudio.startPrepared(preparedChime)
                preparedChime = null
            } else {
                launch(Dispatchers.IO) { StartupChimeAudio.play(context) }
            }

            // Drive the entire 60fps GPU animation strictly 1:1 with the 2.80s chime waveform.
            timelineSec.animateTo(
                targetValue = SPLASH_DURATION_SEC,
                animationSpec = androidx.compose.animation.core.tween(
                    durationMillis = 2_800,
                    easing = androidx.compose.animation.core.LinearEasing
                )
            )

            // Animation has reached its crisp static finale — now let MainActivity mount Home
            // underneath the motionless logo so zero frame drops are ever visible!
            latestOnAnimationSettled.value.invoke()

            // Give Home a brief moment to compose underneath before showing a spinner (fast devices
            // finish seamlessly without ever needing the spinner).
            if (!latestIsAppReadyState.value) {
                val readyQuickly = withTimeoutOrNull(550L) {
                    snapshotFlow { latestIsAppReadyState.value }.first { it }
                } != null
                if (!readyQuickly && !latestIsAppReadyState.value) {
                    launch {
                        spinnerAlpha.animateTo(
                            targetValue = 1f,
                            animationSpec = androidx.compose.animation.core.tween(durationMillis = 260)
                        )
                    }
                    withTimeoutOrNull(8_000L) {
                        snapshotFlow { latestIsAppReadyState.value }.first { it }
                    }
                }
            }

            // Signature Netflix-style final push-in while crossfading straight into Home.
            coroutineScope {
                launch {
                    exitScale.animateTo(
                        targetValue = 1.09f,
                        animationSpec = androidx.compose.animation.core.tween(
                            durationMillis = 360,
                            easing = androidx.compose.animation.core.FastOutSlowInEasing
                        )
                    )
                }
                launch {
                    screenAlpha.animateTo(
                        targetValue = 0f,
                        animationSpec = androidx.compose.animation.core.tween(durationMillis = 360)
                    )
                }
            }
        } finally {
            preparedChime?.let { runCatching { it.release() } }
            latestOnAnimationSettled.value.invoke()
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
        if (atlasBitmap == null) {
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(id = R.drawable.livetv_wordmark_iptv),
                contentDescription = com.nuvio.tv.livetv.branding.LiveTvBranding.APP_NAME,
                modifier = Modifier
                    .height(148.dp)
                    .graphicsLayer {
                        scaleX = exitScale.value
                        scaleY = exitScale.value
                    },
                contentScale = ContentScale.Fit
            )
        } else {
            // Single zero-FBO, zero-allocation GPU canvas with pre-cached gradient shaders.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = exitScale.value
                        scaleY = exitScale.value
                    }
                    .drawWithCache {
                        val cw = size.width
                        val ch = size.height
                        val screenCx = cw * 0.5f
                        val screenCy = ch * 0.5f
                        val baseScale = minOf((cw * 0.78f) / SPLASH_LOGO_SRC_W, (ch * 0.56f) / SPLASH_LOGO_SRC_H)
                        val logoLeft = (cw - SPLASH_LOGO_SRC_W * baseScale) * 0.5f
                        val logoTop = (ch - SPLASH_LOGO_SRC_H * baseScale) * 0.5f
                        val unit = cw / 800f

                        // Pre-build reusable GPU shaders ONCE per screen size (zero per-frame allocs!)
                        val outerGlowRadius = cw * 0.30f
                        val outerGlowBrush = Brush.radialGradient(
                            colorStops = arrayOf(
                                0f to Color(0xFFE44812),
                                0.45f to Color(0x6BE44812),
                                1f to Color.Transparent
                            ),
                            center = Offset.Zero,
                            radius = outerGlowRadius
                        )
                        val coreGlowRadius = cw * 0.14f
                        val coreGlowBrush = Brush.radialGradient(
                            colorStops = arrayOf(
                                0f to Color(0xFFFF8A30),
                                0.45f to Color(0x6BFF8A30),
                                1f to Color.Transparent
                            ),
                            center = Offset.Zero,
                            radius = coreGlowRadius
                        )
                        val wideGlowRadius = cw * 0.44f
                        val wideGlowBrush = Brush.radialGradient(
                            colorStops = arrayOf(
                                0f to Color(0xFFD74112),
                                0.45f to Color(0x66D74112),
                                1f to Color.Transparent
                            ),
                            center = Offset.Zero,
                            radius = wideGlowRadius
                        )
                        val ribbonBaseHalfH = 172f * unit
                        val ribbonBrushes = Array(RIBBON_COLORS.size) { k ->
                            val c = RIBBON_COLORS[k]
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0f to Color.Transparent,
                                    0.32f to c.copy(alpha = 0.65f),
                                    0.50f to c,
                                    0.68f to c.copy(alpha = 0.65f),
                                    1f to Color.Transparent
                                ),
                                startY = -ribbonBaseHalfH,
                                endY = ribbonBaseHalfH
                            )
                        }
                        val sheenHalfW = cw * 0.13f
                        val sheenBrush = Brush.linearGradient(
                            colorStops = arrayOf(
                                0f to Color.Transparent,
                                0.38f to Color(0x45FFA855),
                                0.50f to Color(0x68FFF4E0),
                                0.62f to Color(0x45FFA855),
                                1f to Color.Transparent
                            ),
                            start = Offset(-sheenHalfW, -ch * 0.28f),
                            end = Offset(sheenHalfW, ch * 0.28f)
                        )

                        onDrawBehind {
                            val t = timelineSec.value
                            val camZoom = 1f + 0.032f * easeInOutQuint(clamp01((t - 1.00f) / 1.80f))
                            fun zx(x: Float): Float = screenCx + (x - screenCx) * camZoom
                            fun zy(y: Float): Float = screenCy + (y - screenCy) * camZoom

                            val beat2Hit = gaussPeak(t, 0.36f, 0.16f)

                            // 1. Hero orange radial spotlight on Beat 1 & Beat-2 pulse
                            val introBloom = easeOutCubic(clamp01(t / 0.24f)) *
                                (1f - 0.65f * easeInOutQuint(clamp01((t - 0.60f) / 0.60f)))
                            if (introBloom > 0.005f) {
                                val hitBoost = 1f + beat2Hit * 0.36f
                                withTransform({
                                    translate(screenCx, screenCy)
                                    scale(hitBoost, hitBoost, Offset.Zero)
                                }) {
                                    drawCircle(
                                        brush = outerGlowBrush,
                                        radius = outerGlowRadius,
                                        center = Offset.Zero,
                                        alpha = (introBloom * 0.40f).coerceIn(0f, 1f)
                                    )
                                    drawCircle(
                                        brush = coreGlowBrush,
                                        radius = coreGlowRadius,
                                        center = Offset.Zero,
                                        alpha = (introBloom * (0.30f + beat2Hit * 0.24f)).coerceIn(0f, 1f)
                                    )
                                }
                            }

                            // 2. Netflix-style vertical orange-to-gold light ribbons behind Monk intro
                            val ribProg = clamp01(t / 0.56f)
                            val ribFade = easeOutCubic(clamp01(t / 0.14f)) *
                                (1f - easeInOutQuint(clamp01((t - 0.56f) / 0.38f)))
                            if (ribFade > 0.005f) {
                                val ribAlpha = (ribFade * (0.24f + beat2Hit * 0.14f)).coerceIn(0f, 1f)
                                for (k in RIBBON_OFFSETS.indices) {
                                    val rx = screenCx + RIBBON_OFFSETS[k] * unit * (0.72f + 0.42f * ribProg)
                                    val halfW = RIBBON_WIDTHS[k] * unit * (1f + beat2Hit * 0.22f)
                                    val scaleY = lerpF(0.18f, 1.0f, easeOutCubic(clamp01(ribProg * RIBBON_SPEEDS[k]))) *
                                        (1f + beat2Hit * 0.20f)
                                    withTransform({
                                        translate(rx, screenCy)
                                        scale(1f, scaleY, Offset.Zero)
                                    }) {
                                        drawOval(
                                            brush = ribbonBrushes[k],
                                            topLeft = Offset(-halfW, -ribbonBaseHalfH),
                                            size = Size(halfW * 2f, ribbonBaseHalfH * 2f),
                                            alpha = ribAlpha
                                        )
                                    }
                                }
                            }

                            // 3. Soft wide studio glow behind assembled wordmark
                            val wideGlow = easeOutCubic(clamp01((t - 0.90f) / 0.70f)) *
                                (1f - 0.35f * clamp01((t - 2.25f) / 0.55f))
                            if (wideGlow > 0.005f) {
                                withTransform({ translate(screenCx, screenCy - ch * 0.03f) }) {
                                    drawCircle(
                                        brush = wideGlowBrush,
                                        radius = wideGlowRadius,
                                        center = Offset.Zero,
                                        alpha = (wideGlow * 0.18f).coerceIn(0f, 1f)
                                    )
                                }
                            }

                            // 4. Monk Emblem: center-stage hero intro -> Beat-2 pulse -> smooth glide to 'O'
                            val monkAppear = easeOutQuint(clamp01(t / 0.26f))
                            val monkSlide = easeInOutQuint(clamp01((t - 0.56f) / 0.48f))
                            val monkHomeX = zx(logoLeft + SPLASH_MONK.cx * baseScale)
                            val monkHomeY = zy(logoTop + SPLASH_MONK.cy * baseScale)

                            if (monkSlide in 0.02f..0.98f) {
                                val trailAlpha = (sin(monkSlide * PI).toFloat() * 0.32f).coerceIn(0f, 1f)
                                val prevSlide = clamp01(monkSlide - 0.14f)
                                val tx = lerpF(screenCx, monkHomeX, prevSlide)
                                val ty = lerpF(screenCy, monkHomeY, prevSlide)
                                withTransform({
                                    translate(tx, ty)
                                    scale(0.82f, 0.82f, Offset.Zero)
                                }) {
                                    drawCircle(coreGlowBrush, coreGlowRadius, Offset.Zero, alpha = trailAlpha)
                                }
                            }
                            val lockSpark = gaussPeak(t, 1.04f, 0.11f)
                            if (lockSpark > 0.01f) {
                                withTransform({
                                    translate(monkHomeX, monkHomeY)
                                    scale(0.85f, 0.85f, Offset.Zero)
                                }) {
                                    drawCircle(coreGlowBrush, coreGlowRadius, Offset.Zero, alpha = (lockSpark * 0.38f).coerceIn(0f, 1f))
                                }
                            }

                            if (monkAppear > 0.004f) {
                                val monkScaleIntro = lerpF(2.12f, 1.72f, easeOutCubic(clamp01(t / 0.30f))) + beat2Hit * 0.11f
                                val monkScale = lerpF(monkScaleIntro, 1.0f, monkSlide) * baseScale * camZoom
                                val monkX = lerpF(screenCx, monkHomeX, monkSlide)
                                val monkY = lerpF(screenCy, monkHomeY, monkSlide)
                                drawAtlasGlyph(atlasBitmap, SPLASH_MONK, monkX, monkY, monkScale, monkAppear)
                            }

                            // 5. Wordmark letters one-by-one organic reveal (M O V I E M [Monk] N K @ I D)
                            val floatPx = ch * 0.038f
                            for (i in SPLASH_WORDMARK.indices) {
                                val g = SPLASH_WORDMARK[i]
                                val orderSlot = if (i < 6) i.toFloat() else (i + 0.50f)
                                val startT = 0.82f + orderSlot * 0.058f
                                val localT = clamp01((t - startT) / 0.28f)
                                if (localT <= 0.001f) continue

                                val alpha = easeOutCubic(localT)
                                val pos = easeOutQuint(localT)
                                val scaleEase = easeOutBackSoft(localT)
                                val homeX = zx(logoLeft + g.cx * baseScale)
                                val homeY = zy(logoTop + g.cy * baseScale)
                                val yOff = lerpF(floatPx, 0f, pos)
                                val xPull = (homeX - screenCx) * lerpF(-0.042f, 0f, pos)
                                val s = lerpF(0.68f, 1.0f, scaleEase) * baseScale * camZoom
                                drawAtlasGlyph(atlasBitmap, g, homeX + xPull, homeY + yOff, s, alpha)
                            }

                            // 6. Top "the" + outward-drawing accent bars
                            val theT = clamp01((t - 1.22f) / 0.34f)
                            if (theT > 0.001f) {
                                val a = easeOutCubic(theT)
                                val s = lerpF(0.80f, 1.0f, easeOutBackSoft(theT)) * baseScale * camZoom
                                val yOff = lerpF(ch * 0.018f, 0f, easeOutQuint(theT))
                                drawAtlasGlyph(
                                    atlasBitmap, SPLASH_TOP_THE,
                                    zx(logoLeft + SPLASH_TOP_THE.cx * baseScale),
                                    zy(logoTop + SPLASH_TOP_THE.cy * baseScale) + yOff,
                                    s, a
                                )
                            }
                            val topLineT = easeOutQuint(clamp01((t - 1.32f) / 0.44f))
                            if (topLineT > 0.002f) {
                                val s = baseScale * camZoom
                                val lineA = clamp01(topLineT * 1.6f)
                                val leftCx = zx(logoLeft + SPLASH_TOP_LEFT.cx * baseScale)
                                val leftCy = zy(logoTop + SPLASH_TOP_LEFT.cy * baseScale)
                                val leftW = SPLASH_TOP_LEFT.w * s
                                val leftRight = leftCx + leftW * 0.5f
                                clipRect(left = leftRight - leftW * topLineT, top = 0f, right = leftRight + 2f, bottom = ch) {
                                    drawAtlasGlyph(atlasBitmap, SPLASH_TOP_LEFT, leftCx, leftCy, s, lineA)
                                }
                                val rightCx = zx(logoLeft + SPLASH_TOP_RIGHT.cx * baseScale)
                                val rightCy = zy(logoTop + SPLASH_TOP_RIGHT.cy * baseScale)
                                val rightW = SPLASH_TOP_RIGHT.w * s
                                val rightLeft = rightCx - rightW * 0.5f
                                clipRect(left = rightLeft - 2f, top = 0f, right = rightLeft + rightW * topLineT, bottom = ch) {
                                    drawAtlasGlyph(atlasBitmap, SPLASH_TOP_RIGHT, rightCx, rightCy, s, lineA)
                                }
                            }

                            // 7. Filmstrip rails + 10 sprocket squares rippling L->R
                            val railT = easeOutQuint(clamp01((t - 1.38f) / 0.44f))
                            if (railT > 0.002f) {
                                val s = baseScale * camZoom
                                val railA = clamp01(railT * 1.6f)
                                val halfSpan = (SPLASH_LOGO_SRC_W * s * 0.5f) * railT + 2f
                                clipRect(left = screenCx - halfSpan, top = 0f, right = screenCx + halfSpan, bottom = ch) {
                                    drawAtlasGlyph(
                                        atlasBitmap, SPLASH_FILM_TOP,
                                        zx(logoLeft + SPLASH_FILM_TOP.cx * baseScale),
                                        zy(logoTop + SPLASH_FILM_TOP.cy * baseScale),
                                        s, railA
                                    )
                                    drawAtlasGlyph(
                                        atlasBitmap, SPLASH_FILM_BOT,
                                        zx(logoLeft + SPLASH_FILM_BOT.cx * baseScale),
                                        zy(logoTop + SPLASH_FILM_BOT.cy * baseScale),
                                        s, railA
                                    )
                                }
                            }
                            for (i in SPLASH_FILM_SQUARES.indices) {
                                val sq = SPLASH_FILM_SQUARES[i]
                                val sqT = clamp01((t - (1.44f + i * 0.028f)) / 0.25f)
                                if (sqT <= 0.001f) continue
                                val a = easeOutCubic(sqT)
                                val s = lerpF(0.62f, 1.0f, easeOutBackSoft(sqT)) * baseScale * camZoom
                                drawAtlasGlyph(
                                    atlasBitmap, sq,
                                    zx(logoLeft + sq.cx * baseScale),
                                    zy(logoTop + sq.cy * baseScale),
                                    s, a
                                )
                            }

                            // 8. "HOME ENTERTAINMENT SOLUTIONS" letter-by-letter wave
                            val tagFloatPx = ch * 0.020f
                            for (i in SPLASH_TAGLINE.indices) {
                                val tg = SPLASH_TAGLINE[i]
                                val tgT = clamp01((t - (1.64f + i * 0.015f)) / 0.24f)
                                if (tgT <= 0.001f) continue
                                val a = easeOutCubic(tgT)
                                val yOff = lerpF(tagFloatPx, 0f, easeOutQuint(tgT))
                                val s = lerpF(0.84f, 1.0f, easeOutCubic(tgT)) * baseScale * camZoom
                                drawAtlasGlyph(
                                    atlasBitmap, tg,
                                    zx(logoLeft + tg.cx * baseScale),
                                    zy(logoTop + tg.cy * baseScale) + yOff,
                                    s, a
                                )
                            }

                            // 9. Finale lightweight diagonal sheen across the completed logo (no FBO!)
                            val sheenT = clamp01((t - 2.10f) / 0.56f)
                            if (sheenT in 0.005f..0.995f) {
                                val sheenEnv = sin(sheenT * PI).toFloat()
                                val sx = lerpF(logoLeft - sheenHalfW, logoLeft + SPLASH_LOGO_SRC_W * baseScale + sheenHalfW, easeInOutQuint(sheenT))
                                clipRect(
                                    left = zx(logoLeft),
                                    top = zy(logoTop),
                                    right = zx(logoLeft + SPLASH_LOGO_SRC_W * baseScale),
                                    bottom = zy(logoTop + SPLASH_LOGO_SRC_H * baseScale)
                                ) {
                                    withTransform({ translate(sx, screenCy) }) {
                                        drawRect(
                                            brush = sheenBrush,
                                            topLeft = Offset(-sheenHalfW, -ch * 0.30f),
                                            size = Size(sheenHalfW * 2f, ch * 0.60f),
                                            alpha = sheenEnv * 0.62f
                                        )
                                    }
                                }
                            }
                        }
                    }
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
