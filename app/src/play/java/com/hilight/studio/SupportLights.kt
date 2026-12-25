package com.hilight.studio

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One line of the update news, and the light that plays for it. */
internal class NewsItem(@param:StringRes val text: Int, val pattern: Pattern, color: Long, speedMs: Int, val playMs: Long) {
    val color = Color(color)
    val look = Ambient(color = color.toInt(), speedMs = speedMs, brightness = 1f)
}

internal val news = listOf(
    // Three red blinks, as the warning itself.
    NewsItem(R.string.whats_new_low_battery, Pattern.BLINK, 0xFFFF2D2D, speedMs = 900, playMs = 2_700),
    NewsItem(R.string.whats_new_inspector, Pattern.PULSE, 0xFF4682FF, speedMs = 1_300, playMs = 2_600),
    NewsItem(R.string.whats_new_motion, Pattern.COMET, 0xFFBE5AFF, speedMs = 1_000, playMs = 3_000),
    NewsItem(R.string.whats_new_quality, Pattern.BREATHE, 0xFF3CE18C, speedMs = 3_000, playMs = 3_000),
)

/** What the light plays for a lifetime supporter: three heartbeats. */
internal val HEARTBEAT =
    NewsItem(R.string.supporter_badge_body, Pattern.PULSE, 0xFFFF4F8B, speedMs = HEARTBEAT_MS, playMs = 3L * HEARTBEAT_MS)
private const val HEARTBEAT_MS = 1_000

private val RESTING_LOOK = Ambient(speedMs = 4_200, rainbowSpread = true, brightness = 1f)
private const val OPENING_MS = 2_400L

/**
 * The opening, on one clock: the card comes up dark, the camera bar slides in, its LEDs come on one
 * by one, and the text and the choices rise in their light. Read it only while drawing.
 */
internal class Opening(private val ms: () -> Float) {
    /** How far the part that starts at [from] and takes [length] milliseconds is, 0 to 1. */
    fun part(from: Int, length: Int): Float =
        ARRIVE.transform(((ms() - from) / length).coerceIn(0f, 1f))

    companion object {
        const val CARD = 0
        const val BAR = 120
        const val LAMP = 760
        const val TITLE = 900
        const val LINES = 1_020
        const val CHOICES = 1_460
        const val END = 2_100
        private val ARRIVE = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    }
}

@Composable
internal fun rememberOpening(animate: Boolean): Opening {
    val ms = remember { Animatable(if (animate) 0f else Opening.END.toFloat()) }
    LaunchedEffect(Unit) { ms.animateTo(Opening.END.toFloat(), tween((Opening.END - ms.value).toInt(), easing = LinearEasing)) }
    return remember { Opening { ms.value } }
}

/** Fades in while it rises to its place. */
internal fun Modifier.rise(opening: Opening, from: Int): Modifier = graphicsLayer {
    val part = opening.part(from, 560)
    alpha = part
    translationY = (1f - part) * 28.dp.toPx()
}

/** The pop-up is the dark back of the phone, whatever the wallpaper and the system theme are. */
internal val LightsColors = darkColorScheme(
    primary = Color.White,
    onPrimary = Color(0xFF0C0D10),
    surface = Color(0xFF0C0D10),
    onSurface = Color.White,
    onSurfaceVariant = Color(0xFFB9BBC2),
)

/** Which news line the light is playing; none of them while it rests on the rainbow. */
internal class NewsPlayer {
    var playing by mutableStateOf<NewsItem?>(null)
        private set
    private var tapped: NewsItem? = null
    var taps by mutableIntStateOf(0)
        private set

    /** Grows each time the light has said everything and goes back to rest. */
    var rests by mutableIntStateOf(0)
        private set

    fun play(item: NewsItem) {
        tapped = item
        taps++
    }

    /** Every line once, in order, then rest. A tap replays only its own line. */
    suspend fun run(all: List<NewsItem>) {
        val items = tapped?.let(::listOf) ?: all
        if (tapped == null) delay(OPENING_MS)
        items.forEach {
            playing = it
            delay(it.playMs)
        }
        playing = null
        if (tapped == null) rests++
    }
}

@Composable
internal fun rememberNewsPlayer(items: List<NewsItem>, animate: Boolean): NewsPlayer {
    val player = remember { NewsPlayer() }
    LaunchedEffect(player.taps) { player.run(if (animate) items else emptyList()) }
    return player
}

@Composable
internal fun rememberNewsFrame(player: NewsPlayer, animate: Boolean): State<IntArray> {
    val item = player.playing
    return rememberLedFrame(
        item?.pattern ?: Pattern.RAINBOW, item?.look ?: RESTING_LOOK, animate = animate,
    )
}

/** A close-up of this phone's camera bar. Its light falls on everything below it. */
@Composable
internal fun LightStage(frame: State<IntArray>, barTop: Dp, opening: Opening, modifier: Modifier = Modifier) {
    val profile = rememberDeviceProfile()
    Canvas(modifier) {
        // Once round the ring, each LED comes on after the one before it.
        val colors = IntArray(frame.value.size) {
            Renderer.scale(frame.value[it], opening.part(Opening.LAMP + it * 60, 200).toDouble())
        }
        // The last LED on: the whole card flares, then settles.
        val on = opening.part(Opening.LAMP + 380, 160)
        val flare = 1f + 0.9f * on * (1f - opening.part(Opening.LAMP + 540, 700))
        drawRect(Brush.verticalGradient(listOf(Color(0xFF24272D), Color(0xFF191B20), LightsColors.surface)))
        val barH = STAGE_BAR.toPx()
        val top = barTop.toPx()
        val end = size.width - 14.dp.toPx() - (1f - opening.part(Opening.BAR, 800)) * size.width
        val cy = top + barH / 2f
        if (profile.foldStyle) {
            val phoneW = barH / 0.165f
            val left = end - phoneW * 0.445f
            val lamp = Offset(left + phoneW * 0.373f, cy)
            drawLightFall(colors, lamp, flare)
            drawFoldCameraBlock(colors, left, top, phoneW, phoneH = 0f, bloom = 1f)
            drawLamp(colors, lamp, barH * 0.30f)
            drawGlint(colors, Offset(left + phoneW * 0.265f, cy), barH * 0.28f)
        } else {
            val phoneW = barH / 0.245f
            val left = end - phoneW * 0.95f
            val lamp = Offset(left + phoneW * 0.77f, cy)
            drawLightFall(colors, lamp, flare)
            drawVisorBar(colors, left, top, phoneW, phoneH = 0f, DeviceProfile.PRO, bloom = 1f)
            drawLamp(colors, lamp, barH * 0.335f)
            drawGlint(colors, Offset(left + phoneW * 0.50f, cy), barH * 0.31f)
        }
    }
}

/** Up close the lamp is brighter than in the small Live preview: stronger colours, a white core. */
private fun DrawScope.drawLamp(colors: IntArray, center: Offset, radius: Float) {
    clipPath(Path().apply { addOval(Rect(center, radius)) }) {
        eachLed(colors) { angle, color, level ->
            val led = center + Offset(cos(angle), sin(angle)) * (radius * 0.62f)
            drawCircle(
                Brush.radialGradient(
                    listOf(color.copy(alpha = 0.95f * level), Color.Transparent), led, radius,
                ),
                radius, led,
            )
        }
        val level = colors.map(::brightest).average().toFloat()
        drawCircle(
            Brush.radialGradient(
                listOf(Color.White.copy(alpha = 0.55f * level), Color.Transparent), center, radius * 0.8f,
            ),
            radius * 0.8f, center,
        )
    }
}

/** The lamp caught on the edge of the lens beside it. */
private fun DrawScope.drawGlint(colors: IntArray, lens: Offset, radius: Float) {
    val r = colors.sumOf { it shr 16 and 0xFF }
    val g = colors.sumOf { it shr 8 and 0xFF }
    val b = colors.sumOf { it and 0xFF }
    val peak = maxOf(r, g, b).coerceAtLeast(1)
    val level = colors.map(::brightest).average().toFloat()
    drawArc(
        Color(r * 255 / peak, g * 255 / peak, b * 255 / peak).copy(alpha = 0.8f * level),
        startAngle = -42f, sweepAngle = 84f, useCenter = false,
        topLeft = lens - Offset(radius, radius), size = Size(radius * 2, radius * 2),
        style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round),
    )
}

/** Each LED throws its own colour, so a rainbow lands as a rainbow. */
private fun DrawScope.drawLightFall(colors: IntArray, from: Offset, flare: Float) {
    val reach = 200.dp.toPx()
    eachLed(colors) { angle, color, level ->
        val center = from + Offset(cos(angle), sin(angle)) * 60.dp.toPx()
        drawCircle(
            Brush.radialGradient(
                0f to color.copy(alpha = 0.17f * level * flare),
                0.5f to color.copy(alpha = 0.055f * level * flare),
                1f to Color.Transparent,
                center = center,
                radius = reach,
            ),
            reach, center,
        )
    }
}

/** The lit LEDs at their places on the ring, first one at the top. */
private inline fun eachLed(colors: IntArray, draw: (angle: Float, color: Color, level: Float) -> Unit) {
    colors.forEachIndexed { i, argb ->
        val level = brightest(argb)
        if (level > 0.02f) draw((i.toFloat() / colors.size - 0.25f) * 2f * PI.toFloat(), Color(argb), level)
    }
}

private fun brightest(argb: Int): Float =
    maxOf(argb shr 16 and 0xFF, argb shr 8 and 0xFF, argb and 0xFF) / 255f

internal val STAGE_BAR = 96.dp

/** The news. Each line has its own LED, which follows the light; a tap plays the line again. */
@Composable
internal fun NewsLines(player: NewsPlayer, frame: State<IntArray>, opening: Opening, animate: Boolean) {
    Column(Modifier.fillMaxWidth()) {
        news.forEachIndexed { i, item ->
            val playing = player.playing
            val from = Opening.LINES + i * 110
            val step by animateFloatAsState(if (playing === item) 1f else 0f, Motion.touch, label = "step")
            val alpha by animateFloatAsState(
                if (playing == null || playing === item) 1f else 0.55f, tween(Motion.COLOUR_MS), label = "line",
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(role = Role.Button) { player.play(item) }
                    // Outside the padding: a faded layer is cut at its edge, and the glow needs the room.
                    .rise(opening, from)
                    .graphicsLayer {
                        this.alpha = alpha
                        translationX = step * 6.dp.toPx()
                    }
                    .heightIn(min = 40.dp)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Canvas(Modifier.size(10.dp)) {
                    val lit = opening.part(from + 200, 300)
                    val level = lit * if (playing === item) frame.value.maxOf(::brightest).coerceAtLeast(0.2f) else 1f
                    val glow = size.width * (1.4f + 0.5f * step * level)
                    // A ring runs out from the LED as it comes on.
                    val ring = opening.part(from + 200, 700)
                    if (ring > 0f && ring < 1f) {
                        drawCircle(item.color.copy(alpha = 1f - ring), size.width * (0.5f + 1.1f * ring), style = Stroke(1.5.dp.toPx()))
                    }
                    drawCircle(
                        Brush.radialGradient(
                            listOf(item.color.copy(alpha = 0.6f * level), Color.Transparent), radius = glow,
                        ),
                        radius = glow,
                    )
                    drawCircle(Color(Renderer.scale(item.look.color, level.toDouble())))
                }
                Text(
                    stringResource(item.text),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.sweep(
                        if (playing === item) player.taps + 1 else 0, animate, listOf(item.color),
                    ),
                )
            }
        }
    }
}

/** Light passes once over what is drawn, each time [pass] changes to a new number above 0. */
@Composable
internal fun Modifier.sweep(pass: Int, animate: Boolean, colors: List<Color>): Modifier {
    val at = remember { Animatable(1f) }
    LaunchedEffect(pass) {
        if (pass == 0 || !animate) return@LaunchedEffect
        at.snapTo(0f)
        at.animateTo(1f, tween(900))
    }
    // Its own layer, so that the light stays on the letters or the button.
    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        if (at.value < 1f) {
            val band = 90.dp.toPx()
            val x = -band + at.value * (size.width + band)
            drawRect(
                Brush.linearGradient(
                    listOf(Color.Transparent) + colors + Color.Transparent,
                    start = Offset(x, 0f), end = Offset(x + band, size.height * 0.4f),
                ),
                blendMode = BlendMode.SrcAtop,
            )
        }
    }
}

/** The pop-up of a lifetime supporter: their light ring, large, its heart beating with the lamp. */
@Composable
internal fun LifetimeThanks(player: NewsPlayer, opening: Opening, animate: Boolean, onClose: () -> Unit) {
    var beats by remember { mutableIntStateOf(0) }
    val burst = remember { Animatable(1f) }
    LaunchedEffect(player.playing) {
        if (player.playing !== HEARTBEAT) return@LaunchedEffect
        launch {
            burst.snapTo(0f)
            burst.animateTo(1f, tween(1_100, easing = LinearOutSlowInEasing))
        }
        repeat(3) {
            beats++
            delay(HEARTBEAT_MS.toLong())
        }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.rise(opening, Opening.TITLE), contentAlignment = Alignment.Center) {
            // The first beat throws sparks of every colour off the ring.
            Canvas(Modifier.size(128.dp)) {
                val out = burst.value
                if (out < 1f) repeat(12) {
                    val angle = it * PI.toFloat() / 6f
                    val at = center + Offset(cos(angle), sin(angle)) * (size.width * (0.26f + 0.22f * out))
                    drawCircle(Color(Renderer.hsv(it * 30f)), 3.dp.toPx() * (1f - out), at)
                }
            }
            LightRing(88.dp, turning = true, animate = animate, beats = beats)
        }
        Text(
            stringResource(R.string.supporter_badge_body),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.rise(opening, Opening.LINES + 110).padding(horizontal = 12.dp),
        )
        Button(
            onClick = onClose,
            modifier = Modifier.rise(opening, Opening.CHOICES).padding(top = 16.dp).fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(stringResource(R.string.common_close)) }
    }
}

/** Every colour of the lamp, pale enough to read a price through. */
internal val PALE_RAINBOW = List(6) { Color(Renderer.hsv(it * 60f)).copy(alpha = 0.45f) }

/**
 * The lifetime supporter's badge: a ring of light around a heart. It keeps turning while [turning];
 * otherwise it turns once when it appears and then rests. The heart beats when [beats] grows.
 */
@Composable
internal fun LightRing(size: Dp, turning: Boolean, animate: Boolean, beats: Int = 0) {
    val heart = remember { Animatable(1f) }
    LaunchedEffect(beats) {
        if (beats > 0 && animate) heart.animateTo(1f, keyframes {
            durationMillis = 900
            1.3f at 140
            1f at 320
            1.2f at 460
        })
    }
    val angle = remember { Animatable(0f) }
    LaunchedEffect(turning, animate) {
        when {
            !animate -> Unit
            turning -> angle.animateTo(360f, infiniteRepeatable(tween(6_000, easing = LinearEasing)))
            else -> angle.animateTo(360f, tween(1_800))
        }
    }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val width = this.size.width
            val radius = width * 0.38f
            drawCircle(Color(0xFF101216), radius = radius)
            rotate(angle.value) {
                drawCircle(RING, radius = radius, alpha = 0.18f, style = Stroke(width * 0.22f))
                drawCircle(RING, radius = radius, style = Stroke(width * 0.08f))
            }
        }
        Icon(
            Icons.Rounded.Favorite, contentDescription = null, tint = Color.White,
            modifier = Modifier.size(size * 0.4f).graphicsLayer {
                scaleX = heart.value
                scaleY = heart.value
            },
        )
    }
}

private val RING = Brush.sweepGradient(List(13) { Color(Renderer.hsv(it * 30f)) })
