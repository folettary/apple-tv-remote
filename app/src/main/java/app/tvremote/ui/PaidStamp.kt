package app.tvremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.devices.DeviceHub

/**
 * The gold "$" coin on dark glass, in a poster's top-right corner, everywhere a poster shows
 * (My List, Discover, search, actor pages, the title page). One rule decides it:
 * [DeviceHub.isPaid] — paying is a way to watch it now, or the only way it's coming, and none
 * of your apps has it yet.
 */
@Composable
fun PaidStamp(compact: Boolean = false, modifier: Modifier = Modifier, inFoot: Boolean = false) {
    // In a poster's foot it matches the 16dp logos beside it.
    val size = if (inFoot) (if (compact) 14.dp else 16.dp) else if (compact) 18.dp else 24.dp
    Box(
        modifier.size(size).clip(CircleShape).background(Color.Black.copy(alpha = 0.62f))
            .border(1.dp, Palette.Amber.copy(alpha = 0.85f), CircleShape)
            .semantics { contentDescription = "Rent or buy" },
        contentAlignment = Alignment.Center,
    ) {
        // A symbol, not text: it keeps its size with large text so it stays inside its coin.
        val sp = with(androidx.compose.ui.platform.LocalDensity.current) { (if (inFoot) size * 0.62f else if (compact) 11.dp else 14.dp).toSp() }
        Text("$", color = Palette.Amber, fontWeight = FontWeight.Bold, fontSize = sp, lineHeight = sp, maxLines = 1, softWrap = false)
    }
}

/**
 * [PaidStamp] for a title whose answer may not be loaded yet: the saved answer draws at once,
 * otherwise it's looked up (TMDB, cached for hours). [known] = false skips the lookup (one of
 * your apps already has it).
 */
@Composable
fun PaidStampFor(hub: DeviceHub, showId: String, imdbId: String? = null, known: Boolean? = null, compact: Boolean = false, modifier: Modifier = Modifier, inFoot: Boolean = false) {
    val paid by produceState(known ?: hub.knownAvailability(showId)?.let(DeviceHub::isPaid) ?: false, showId, known) {
        if (known == null && hub.knownAvailability(showId) == null) {
            value = runCatching { hub.availability(showId, imdbId) }.getOrNull()?.let(DeviceHub::isPaid) ?: false
        }
    }
    // Fades in when its answer comes in after the page is up (a known answer shows at once).
    androidx.compose.animation.AnimatedVisibility(
        paid, modifier,
        enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)),
        exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150)),
    ) { PaidStamp(compact, inFoot = inFoot) }
}
