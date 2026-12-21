package app.tvremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import app.tvremote.core.search.WatchOption
import coil.compose.AsyncImage

/** How tall a poster's foot is at least (it grows with large text, so its tag is never cut). */
val PosterFootHeight = 26.dp
val PosterFootHeightCompact = 20.dp

/**
 * The band attached under a poster, on Discover and My List alike: a soft blur of the poster's
 * own bottom edge (mirrored, so it reads as the art running on), with a text tag on the left
 * ([tag], on solid color so it's always easy to read) and the app logos on the right, with the
 * $ for rent or buy ([paid]) just before them. Outside My List, a title you've already added
 * gets a green check at the very start ([inList]), the same check as the actor page. Nothing ever
 * covers the art.
 */
@Composable
fun PosterFoot(
    poster: String?,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    tag: String? = null,
    tagColor: Color = Palette.Accent,
    options: List<WatchOption> = emptyList(),
    paid: (@Composable () -> Unit)? = null,
    inList: Boolean = false,
    /** A second, white tag after [tag]: "S2" for a new season, "NEW" for a new show (Coming soon). */
    badge: String? = null,
) {
    val blurs = android.os.Build.VERSION.SDK_INT >= 31
    Box(
        modifier.fillMaxWidth().heightIn(min = if (compact) PosterFootHeightCompact else PosterFootHeight)
            .clipToBounds().background(Palette.SurfaceHigh),
    ) {
        if (!poster.isNullOrBlank()) AsyncImage(
            model = poster, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.BottomCenter,
            modifier = Modifier.matchParentSize().graphicsLayer { scaleY = -1f; scaleX = 1.15f }
                .then(if (blurs) Modifier.blur(9.dp, BlurredEdgeTreatment.Rectangle) else Modifier),
        )
        // Dims the blur so the logos stand out; without a blur (old Android) it's darker still.
        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = if (blurs) 0.36f else 0.68f)))
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            val pad = if (compact) 4.dp else 5.dp
            // The words come first: logos only take the room the words can spare at their
            // smallest (short form, smallest size), so a count or date is never cut short.
            val measurer = androidx.compose.ui.text.rememberTextMeasurer()
            val density = androidx.compose.ui.platform.LocalDensity.current
            val logo = (if (compact) 14 else 16).dp
            val most = if (compact) 1 else 3
            val check = if (inList) logo + 4.dp else 0.dp
            val paidW = if (paid != null) logo + 3.dp else 0.dp
            // The badge's real width: dp-sized text plus its padding and gap.
            val badgeW = if (badge.isNullOrBlank()) 0.dp else with(density) {
                measurer.measure(badge, TagText.copy(fontSize = (if (compact) 9.5.dp else 10.5.dp).toSp()), softWrap = false, maxLines = 1).size.width.toDp() +
                    (if (compact) 6.dp else 8.dp) + 3.dp + 1.dp
            }
            // The date or count at its smallest (short form, smallest size).
            val tagW = if (tag.isNullOrBlank()) 0.dp else with(density) {
                val base = if (compact) 9.5f else 10.5f
                val small = (base * 0.85f / density.fontScale.coerceAtLeast(1f)).sp
                val words = shorterTag(tag) ?: tag
                measurer.measure(words, TagText.copy(fontSize = small), softWrap = false, maxLines = 1).size.width.toDp() +
                    (if (compact) 8.dp else 12.dp) + 2.dp
            }
            val free = maxWidth - pad * 2 - check - paidW - tagW
            // The date matters more: with very large text on a narrow poster, the badge gives way.
            val showBadge = badgeW > 0.dp && free >= badgeW
            val shown = if (tag.isNullOrBlank() && !inList && !showBadge) most else
                ((free - (if (showBadge) badgeW else 0.dp)) / (logo + 3.dp)).toInt().coerceIn(0, most)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = pad, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (inList) { InListCheck(logo); Spacer(Modifier.width(4.dp)) }
                // The tag takes what the logos leave; a long one shortens ("FRI · 4 DAYS" to "FRI").
                // A season or NEW tag comes first, sized in dp like the logos so large text never
                // pushes it out; the date takes what's left and shortens to fit.
                if (showBadge && badge != null) {
                    Box(Modifier.clip(Corners.Tag).background(Palette.Text).padding(horizontal = if (compact) 3.dp else 4.dp, vertical = 2.dp)) {
                        Text(
                            badge, style = TagText, fontSize = with(density) { (if (compact) 9.5.dp else 10.5.dp).toSp() },
                            color = Palette.Background, maxLines = 1, softWrap = false,
                        )
                    }
                    Spacer(Modifier.width(3.dp))
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (tag != null && tag.isNotBlank()) FootTag(tag, tagColor, compact = compact)
                }
                if (paid != null) { Spacer(Modifier.width(3.dp)); paid() }
                options.distinctBy { it.serviceName }.take(shown).forEach { o ->
                    Spacer(Modifier.width(3.dp))
                    ServiceBadge(o, if (compact) 14 else 16)
                }
            }
        }
    }
}

/**
 * "Already in My List": a green dot with a black check, sized like the foot's app logos. Its size
 * is in dp, like the logos, so large text never pushes it out of the foot.
 */
@Composable
fun InListCheck(size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(androidx.compose.foundation.shape.CircleShape).background(Palette.Green),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Icon(AppIcons.Check, "In My List", tint = Color.Black, modifier = Modifier.size(size * 0.7f))
    }
}

/**
 * "Already in My List" on a poster's top corner (Discover, actor pages): the same green check,
 * a little larger and ringed in black so it reads on any art. It sits on the art so the foot's
 * room stays for the date and the app logos.
 */
@Composable
fun androidx.compose.foundation.layout.BoxScope.InListCorner() {
    Box(
        Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp)
            .clip(androidx.compose.foundation.shape.CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(2.dp),
    ) { InListCheck(20.dp) }
}

/** "S2" or "NEW" on a poster's top-left corner (Coming soon): white tag, sized in dp like the logos. */
@Composable
fun androidx.compose.foundation.layout.BoxScope.PosterCornerTag(text: String) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    Box(
        Modifier.align(Alignment.TopStart).padding(7.dp).clip(Corners.Tag).background(Palette.Text)
            .padding(horizontal = 5.dp, vertical = 2.dp),
    ) {
        Text(text, style = TagText, fontSize = with(density) { 11.dp.toSp() }, color = Palette.Background, maxLines = 1, softWrap = false)
    }
}

/** The words in a foot, on a small solid tag: blue for arriving soon, dark for everything else. */
@Composable
fun FootTag(text: String, color: Color, modifier: Modifier = Modifier, compact: Boolean = false) {
    Box(
        modifier.clip(Corners.Tag).background(if (color == Palette.Accent) color else FootTagDark)
            .padding(horizontal = if (compact) 4.dp else 6.dp, vertical = 2.dp),
    ) {
        val tags = LocalRowTags.current
        val row = LocalRowKey.current
        val widest = LocalRowWidest.current?.takeIf { w -> shorterTag(w) != null && w.substringAfter(' ') == text.substringAfter(' ') }
        FitText(
            text, style = TagText, fontSize = if (compact) 9.5.sp else 10.5.sp, color = Color.White, shorter = shorterTag(text),
            forceShort = tags != null && row != null && tags.short[row] == true, alsoFit = widest,
            onShort = if (tags != null && row != null) ({ tags.short[row] = true }) else null,
        )
    }
}

private val FootTagDark = Color(0xE60B0B0E)
