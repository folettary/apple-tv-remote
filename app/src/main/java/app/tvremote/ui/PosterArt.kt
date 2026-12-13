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
fun PosterArt(url: String?, title: String, modifier: Modifier = Modifier, alpha: Float = 1f) {
    var failed by remember(url) { mutableStateOf(url.isNullOrBlank()) }
    // 0 while loading (a dark shimmer holds the spot), 1 once the art is in. Art straight from the
    // memory cache shows at once; art from disk or the network fades in, instead of popping.
    val shown = remember(url) { androidx.compose.animation.core.Animatable(0f) }
    var loaded by remember(url) { mutableStateOf<Boolean?>(null) }
    androidx.compose.runtime.LaunchedEffect(url, loaded) {
        when (loaded) {
            true -> shown.animateTo(1f, androidx.compose.animation.core.tween(180))
            false -> shown.snapTo(1f)
            null -> Unit
        }
    }
    Box(modifier) {
        if (failed) PosterFallback(title, Modifier.fillMaxSize().alpha(alpha))
        else {
            if (shown.value < 1f) Shimmer(Modifier.fillMaxSize())
            AsyncImage(
                model = url, contentDescription = title, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha * shown.value },
                onSuccess = { s -> loaded = s.result.dataSource != coil.decode.DataSource.MEMORY_CACHE },
                onError = { failed = true },
            )
        }
    }
}

/** A dark sweep across an empty spot while its picture loads. */
@Composable
fun Shimmer(modifier: Modifier) {
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "shimmer")
    val x by t.animateFloat(
        -1f, 2f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1300, easing = androidx.compose.animation.core.LinearEasing)),
        label = "x",
    )
    Box(
        modifier.drawBehind {
            val w = size.width
            drawRect(Color(0xFF1A1A1E))
            drawRect(
                Brush.linearGradient(
                    listOf(Color(0x001A1A1E), Color(0xFF26262C), Color(0x001A1A1E)),
                    start = androidx.compose.ui.geometry.Offset(w * x - w * 0.5f, 0f),
                    end = androidx.compose.ui.geometry.Offset(w * x + w * 0.5f, size.height * 0.4f),
                ),
            )
        },
    )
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
        androidx.compose.material3.Text(
            if (small) initials(title) else title,
            color = Color.White.copy(alpha = 0.92f),
            fontWeight = FontWeight.Bold,
            fontSize = when { small -> (w / 3.2f).sp; w < 120f -> 13.sp; else -> 17.sp },
            lineHeight = when { small -> (w / 3f).sp; w < 120f -> 16.sp; else -> 21.sp },
            textAlign = TextAlign.Center,
            maxLines = if (small) 1 else 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = (w / 12f).dp),
        )
    }
}

private fun initials(title: String): String =
    title.removePrefix("The ").split(' ', '-', ':').filter { it.isNotBlank() && it[0].isLetterOrDigit() }
        .take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "?" }
