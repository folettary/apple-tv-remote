package app.tvremote.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.tvremote.devices.DeviceHub
import app.tvremote.devices.Launches
import app.tvremote.devices.Shuffle
import kotlinx.coroutines.delay
import kotlin.random.Random

/**
 * The shuffle opening an episode, while there's nothing for you to do. Once it stops on a page
 * (Play, a profile, the app not opening) the Starting card takes over with its buttons.
 */
@Composable
internal fun dealing(hub: DeviceHub, s: Starting): PadState.Deal? {
    val run by hub.shuffle.run.collectAsState()
    val room by hub.activeTvId.collectAsState()
    val r = run?.takeIf { it.room == room } ?: return null
    val l = s.launch ?: return null
    if (s.assist != null || l.title != r.title) return null
    return when (l.stage) {
        Launches.Stage.STARTING, Launches.Stage.WATCHING, Launches.Stage.PLAYING -> PadState.Deal(r, l.status)
        else -> null
    }
}

/** How long each picture shows clear, and how long the static hides the change to the next. */
private const val CLEAR_MS = 250L
private const val SNOW_MS = 200L

/**
 * Static: like flipping channels on an old TV. A few others from the mix flick by through the
 * snow, it lands on the one you get, and a little snow stays until the TV really plays it.
 */
@Composable
internal fun BoxScope.PadDeal(d: PadState.Deal, touch: Float, compact: Boolean, room: PadRoom) {
    val r = d.run
    val motion = rememberMotionOn()
    val stops = remember(r.deal) { r.flipped + Shuffle.Pick(r.show, r.episode) }
    var at by remember(r.deal) { mutableIntStateOf(if (motion) -1 else stops.lastIndex) }
    val snow = remember(r.deal) { Animatable(if (motion) 0.92f else 0f) }
    // Each picture rolls into place, the way a channel used to.
    val roll = remember(r.deal) { Animatable(0f) }
    LaunchedEffect(r.deal) {
        if (!motion) return@LaunchedEffect
        delay(SNOW_MS)
        for (i in stops.indices) {
            at = i
            Haptics.tick()
            val last = i == stops.lastIndex
            roll.snapTo(1f)
            if (last) { snow.animateTo(0.42f, tween(300)); break }
            snow.animateTo(0.5f, tween(90))
            roll.animateTo(0f, tween(110))
            delay(CLEAR_MS - 200)
            snow.animateTo(0.92f, tween(90, easing = LinearEasing))
            delay(SNOW_MS - 90)
        }
        roll.animateTo(0f, tween(500, easing = Motion.Glide))
    }
    val shown = stops.getOrNull(at)
    val landed = at == stops.lastIndex
    Box(Modifier.matchParentSize().clipToBounds().background(Color.Black).testTag("pad-deal")) {
        if (shown != null) FadeImage(
            shown.episode.still ?: shown.show.poster, null,
            Modifier.fillMaxSize().graphicsLayer { translationY = -0.09f * size.height * roll.value; val s = 1.04f + 0.17f * roll.value; scaleX = s; scaleY = s; alpha = 1f - 0.5f * touch },
        ) { Box(Modifier.fillMaxSize().brandWash(nowService(r.service))) }
        if (motion) Snow(Modifier.fillMaxSize()) { snow.value * (1f - 0.5f * touch) }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.10f), 0.45f to Color.Black.copy(alpha = 0.20f),
                    0.78f to Palette.Background.copy(alpha = 0.88f), 1f to Palette.Background.copy(alpha = 0.95f),
                ),
            ),
        )
    }
    PadWords(
        kicker = "SHUFFLING", title = shown?.show?.title ?: r.mix.name,
        line = if (landed) "${r.episode.code} · ${r.episode.title}\n${d.status}" else "Finding a random episode…",
        touch = touch, compact = compact, room = room,
    )
}

/** A few frames of snow, made once: showing them in a random order looks like endless static. */
private val snowFrames: List<ImageBitmap> by lazy {
    val rnd = Random(7)
    List(6) {
        val w = 117; val h = 120
        val px = IntArray(w * h) { val v = 26 + rnd.nextInt(105); (0xFF shl 24) or (v shl 16) or ((v + 2) shl 8) or (v + 10) }
        android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}

@Composable
private fun Snow(modifier: Modifier, level: () -> Float) {
    var tick by remember { mutableLongStateOf(0L) }
    var frame by remember { mutableStateOf(snowFrames[0]) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameMillis { tick = it }
            frame = snowFrames[Random.nextInt(snowFrames.size)]
            // About eighteen pictures a second is plenty for snow.
            delay(50)
        }
    }
    Box(
        modifier.graphicsLayer { alpha = level() }.drawBehind {
            drawImage(frame, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.None)
            // The brighter band that rolls down an untuned picture.
            val band = 34.dp.toPx()
            val y = (tick % 1700L) / 1700f * (size.height + band * 2) - band
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.13f), Color.Transparent), startY = y - band, endY = y + band))
        },
    )
}
