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
    LaunchedEffect(service.apiId) {
        if (url == null) runCatching { TvRemoteApp.instance.hub.serviceLogo(service.apiId) }.getOrNull()
            ?.let { url = it; prefs.setIconUrl(service.apiId, it) }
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
        if (url == null) fallback()
        else SubcomposeAsyncImage(
            model = url,
            contentDescription = service.displayName,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
            loading = { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { fallback() } },
            error = { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { fallback() } },
        )
    }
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
        else SubcomposeAsyncImage(
            model = url,
            contentDescription = name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
            loading = { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { fallback() } },
            error = { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { fallback() } },
        )
    }
}
