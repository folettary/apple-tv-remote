package app.tvremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.sp
import app.tvremote.TvRemoteApp
import app.tvremote.core.search.StreamingService
import coil.compose.SubcomposeAsyncImage

/** The service's app icon (TMDB's logo, looked up once, then cached); a branded letter tile until it loads. */
@Composable
fun AppIconImage(service: StreamingService, shape: Shape, modifier: Modifier = Modifier, fallbackText: TextUnit = 18.sp) {
    val prefs = TvRemoteApp.instance.prefs
    var url by remember(service.apiId) { mutableStateOf(prefs.iconUrl(service.apiId)) }
    // While the logo's address is looked up, the tile shows its brand color alone (no letter that
    // then turns into the logo); the letter is only for an app with no logo.
    var lookedUp by remember(service.apiId) { mutableStateOf(url != null) }
    LaunchedEffect(service.apiId) {
        if (url == null) runCatching { TvRemoteApp.instance.hub.serviceLogo(service.apiId) }.getOrNull()
            ?.let { url = it; prefs.setIconUrl(service.apiId, it) }
        lookedUp = true
    }
    val brand = remember(service.colorHex) {
        runCatching { Color(android.graphics.Color.parseColor(service.colorHex)) }.getOrDefault(Color.DarkGray)
            .let { if (it == Color.Black) Palette.SurfaceHighest else it }
    }
    Box(modifier.clip(shape).background(brand), contentAlignment = Alignment.Center) {
        // A small badge can't hold "Paramount+": it shows the first letter, sized to the badge.
        val fallback = @Composable {
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (maxWidth < 48.dp) {
                    val px = with(androidx.compose.ui.platform.LocalDensity.current) { (maxWidth * 0.55f).toSp() }
                    Text(service.displayName.take(1), color = Color.White, fontWeight = FontWeight.Bold, fontSize = px, lineHeight = px, maxLines = 1, softWrap = false)
                } else Text(service.displayName, color = Color.White, fontWeight = FontWeight.Bold, fontSize = fallbackText, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        if (url == null) { if (lookedUp) fallback() }
        else LogoImage(url, service.displayName, fallback)
    }
}

/**
 * A logo that fades in over its tile once loaded (at once from memory); [fallback] only if it
 * fails. Never the letter first and then the logo.
 */
@Composable
private fun LogoImage(url: String?, description: String, fallback: @Composable () -> Unit) {
    var failed by remember(url) { mutableStateOf(false) }
    val shown = remember(url) { androidx.compose.animation.core.Animatable(0f) }
    var fade by remember(url) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(url, fade) {
        when (fade) {
            true -> shown.animateTo(1f, androidx.compose.animation.core.tween(200))
            false -> shown.snapTo(1f)
            null -> Unit
        }
    }
    if (failed) fallback()
    else coil.compose.AsyncImage(
        model = url, contentDescription = description, contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = shown.value },
        onSuccess = { r -> fade = r.result.dataSource != coil.decode.DataSource.MEMORY_CACHE },
        onError = { failed = true },
    )
}

/** A channel's logo (MGM+), from TMDB like the apps' logos; its first letter on a tile until it loads. */
@Composable
fun ChannelIconImage(name: String, logo: String?, shape: Shape, modifier: Modifier = Modifier, fallbackText: TextUnit = 13.sp) {
    val prefs = TvRemoteApp.instance.prefs
    val key = TvRemoteApp.instance.hub.channelIconKey(name)
    val url = logo ?: prefs.iconUrl(key)
    Box(modifier.clip(shape).background(Palette.SurfaceHighest), contentAlignment = Alignment.Center) {
        val fallback = @Composable { FitText(name.take(3), color = Color.White, style = androidx.compose.ui.text.TextStyle(fontWeight = FontWeight.Bold), fontSize = fallbackText, modifier = Modifier.padding(horizontal = 2.dp)) }
        if (url == null) fallback()
        else LogoImage(url, name, fallback)
    }
}
