package app.tvremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

/**
 * The one way to draw a title's poster anywhere in the app. When there's no art, or it fails
 * to load, it draws a generated cover instead: a soft gradient picked from the title, with
 * the title set on it, so a missing poster still reads as that title and never as a hole.
 */
@Composable
fun PosterArt(url: String?, title: String, modifier: Modifier = Modifier, alpha: Float = 1f, track: Boolean = true) {
    // Remembers where it sits, so a title opened from it can grow out of it (TitleFlight).
    val placed = if (track && url != null) {
        modifier.then(Modifier.onGloballyPositioned { PosterSpots.put(url, it.boundsInWindow()) })
    } else {
        modifier
    }
    FadeImage(url, title, placed, alpha) { PosterFallback(title, Modifier.fillMaxSize().alpha(alpha)) }
}

/**
 * A picture that never pops: the shared loading shimmer holds its spot, then it fades in. Art
 * already in memory shows at once. [fallback] draws when there's no address or it fails.
 */
@Composable
fun FadeImage(url: String?, description: String?, modifier: Modifier = Modifier, alpha: Float = 1f, alignment: androidx.compose.ui.Alignment = androidx.compose.ui.Alignment.Center, fallback: @Composable () -> Unit) {
    var failed by remember(url) { mutableStateOf(url.isNullOrBlank()) }
    // 0 while loading, 1 once the art is in. Art from disk or the network fades in.
    val shown = remember(url) { androidx.compose.animation.core.Animatable(0f) }
    var loaded by remember(url) { mutableStateOf<Boolean?>(null) }
    androidx.compose.runtime.LaunchedEffect(url, loaded) {
        when (loaded) {
            true -> shown.animateTo(1f, androidx.compose.animation.core.tween(220))
            false -> shown.snapTo(1f)
            null -> Unit
        }
    }
    Box(modifier) {
        if (failed) fallback()
        else {
            if (shown.value < 1f) Shimmer(Modifier.fillMaxSize())
            AsyncImage(
                model = url, contentDescription = description, contentScale = ContentScale.Crop, alignment = alignment,
                modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha * shown.value },
                onSuccess = { s -> loaded = s.result.dataSource != coil.decode.DataSource.MEMORY_CACHE },
                onError = { failed = true },
            )
        }
    }
}

/** The loading shimmer over a picture's spot; sweeps in step with every other skeleton on screen. */
@Composable
fun Shimmer(modifier: Modifier) {
    Box(modifier.skeleton(androidx.compose.ui.graphics.RectangleShape))
}

@Composable
private fun PosterFallback(title: String, modifier: Modifier) {
    val (top, bottom) = remember(title) {
        val hue = ((title.lowercase().hashCode() and 0x7fffffff) % 360).toFloat()
        Color.hsv(hue, 0.55f, 0.42f) to Color.hsv((hue + 40f) % 360f, 0.65f, 0.16f)
    }
    BoxWithConstraints(modifier.background(Brush.linearGradient(listOf(top, bottom)))) {
        val w = maxWidth.value
        val small = w < 70f
        // Stand-in art for a poster that did not load, so a long title may end in "…" here.
        val words = Modifier.align(Alignment.Center).mayShorten().padding(horizontal = (w / 12f).dp)
        val white = Color.White.copy(alpha = 0.92f)
        // Initials are part of the picture: sized by it, not by the text size, which would leave only "…".
        val letters = with(androidx.compose.ui.platform.LocalDensity.current) { (w / 3.2f).dp.toSp() }
        if (small) androidx.compose.material3.Text(
            initials(title), color = white, fontWeight = FontWeight.Bold, fontSize = letters, lineHeight = letters * 1.07f,
            textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = words,
        )
        // Large text steps down rather than splitting a word, down to what a small poster can hold.
        else WordText(
            title, words, androidx.compose.material3.LocalTextStyle.current.copy(fontSize = if (w < 120f) 13.sp else 17.sp, lineHeight = if (w < 120f) 16.sp else 21.sp),
            color = white, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis, least = 0.7f,
        )
    }
}

private fun initials(title: String): String =
    title.removePrefix("The ").split(' ', '-', ':').filter { it.isNotBlank() && it[0].isLetterOrDigit() }
        .take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "?" }
