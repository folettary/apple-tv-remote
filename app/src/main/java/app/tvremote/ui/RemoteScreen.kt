package app.tvremote.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.core.atv.AtvButton
import app.tvremote.devices.DeviceHub
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * The remote, laid out like the Siri Remote: a big touch surface, then Back / TV,
 * Play-Pause / Mute, and a volume rocker on the right. [compact] is the floating quick remote.
 */
@Composable
fun RemoteScreen(hub: DeviceHub, compact: Boolean = false, modifier: Modifier = Modifier) {
    val pad = padState(hub, PadKind.REMOTE)
    // While the whole room is off, the inputs and buttons step away and the pad takes their room;
    // they rise back into view as it turns on. The quick remote keeps its buttons.
    val away = !compact && controlsAway(hub, pad, PadKind.REMOTE)
    val animate = powerMotion(hub, PadKind.REMOTE)
    val gap = if (compact) 14.dp else 18.dp
    LitRemote(
        (if (compact) modifier.fillMaxWidth() else modifier.fillMaxSize())
            .padding(horizontal = 20.dp, vertical = if (compact) 16.dp else 12.dp),
    ) {
        Header(hub, compact, away, animate)
        SourceBar(hub, away, gap, animate)
        Spacer(Modifier.height(gap))
        // Now Playing, the Starting card and the device's state live inside the pad, so the pad
        // never shrinks for them (the quick remote's smaller pad too).
        Touchpad(
            hub, PadKind.REMOTE,
            if (compact) Modifier.fillMaxWidth().aspectRatio(1.45f)
            else Modifier.fillMaxWidth().weight(1f).heightIn(min = 220.dp),
            compact = compact, state = pad,
        )
        ArriveBlock(away, animate) {
            val a = List(6) { arrival(it, 6, animate) }
            Column(Modifier.padding(top = gap), verticalArrangement = Arrangement.spacedBy(gap)) {
                if (!compact) DeviceKeys(hub, a[0])
                Controls(hub, if (compact) 60.dp else 68.dp, a.drop(1))
            }
        }
    }
}

/**
 * The keys a device's own remote has that the swipe pad and the buttons below don't cover,
 * in one small row under the pad: Roku's ✱ options and instant replay, the Fire TV's menu,
 * rewind and fast forward, and a keyboard for typing into either one's search. Nothing on an
 * Apple TV or Google TV page, so those remotes stay exactly as they are.
 */
@Composable
private fun DeviceKeys(hub: DeviceHub, modifier: Modifier = Modifier) {
    val activeId by hub.activeTvId.collectAsState()
    val st = remember(activeId) { hub.smart.takeIf { hub.isSmart } } ?: return
    val keys: List<Triple<androidx.compose.ui.graphics.vector.ImageVector, String, String?>> = when (st) {
        hub.roku -> listOf(
            Triple(AppIcons.Asterisk, "Options", "KEY_MENU"),
            Triple(AppIcons.Replay, "Instant replay", "KEY_REPLAY"),
            Triple(AppIcons.Keyboard, "Type", null),
        )
        hub.fireTv -> listOf(
            Triple(AppIcons.Menu, "Menu", "KEY_MENU"),
            Triple(AppIcons.FastRewind, "Rewind", "KEY_REWIND"),
            Triple(AppIcons.FastForward, "Fast forward", "KEY_FF"),
            Triple(AppIcons.Keyboard, "Type", null),
        )
        else -> return
    }
    var typing by remember { mutableStateOf(false) }
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally)) {
        keys.forEach { (icon, label, key) ->
            RemoteButton(icon, label, size = 46.dp) { if (key != null) hub.tvKey(key) else typing = true }
        }
    }
    Leaving(typing) {
        TypeDialog("Type on the TV", "Open a search box on the TV first. What you type here goes into it.", onSend = { hub.typeOnTv(it) }) { typing = false }
    }
}

// ------------------------------------------------------------------------ now playing

/**
 * What's on right now, or null while nothing is (or while the Starting card speaks for a launch).
 * The same live answer the notification shows.
 */
@Composable
internal fun shownNowPlaying(hub: DeviceHub): DeviceHub.NowPlaying? {
    val now by hub.nowPlaying.collectAsState()
    // The Starting card speaks for a launch until the device names what's on.
    return now.takeIf { startingNow(hub) == null }
}

/** Where the show is now: keeps moving between updates while it plays, so bars glide and times count. */
@Composable
internal fun livePosition(n: DeviceHub.NowPlaying): Long? {
    var tick by remember { mutableStateOf(0L) }
    LaunchedEffect(n) { while (!n.paused && n.positionMs != null) { delay(500); tick = System.currentTimeMillis() } }
    return n.positionNow(maxOf(tick, System.currentTimeMillis()))
}

/** The show's picture: a TV-sent image or an address (shimmer-free fade either way). */
@Composable
internal fun NowArt(art: Any?, modifier: Modifier, alpha: Float = 1f) {
    when (art) {
        null -> Unit
        is String -> FadeImage(art, null, modifier, alpha = alpha) {}
        else -> androidx.compose.animation.AnimatedVisibility(
            remember { androidx.compose.animation.core.MutableTransitionState(false) }.apply { targetState = true },
            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)),
        ) {
            coil.compose.AsyncImage(
                model = art, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = modifier, alpha = alpha,
            )
        }
    }
}

/** The picture of what's on that fills the pad, or null when only the app is known (logo instead). */
internal fun padArt(n: DeviceHub.NowPlaying): Any? = when {
    nowNamed(n) -> n.wideArtUrl ?: n.artwork ?: n.artworkUrl
    n.contentArt -> n.artwork ?: n.artworkUrl
    else -> null
}

/**
 * Now Playing inside the touchpad, so the pad keeps its full size: the art fills the pad, with
 * the title, details and progress at the bottom over a dark fade, like a phone's lock screen
 * player. With no title and no picture of what's on (a Roku names only the app), the pad takes
 * the app's color and logo.
 * It is only a picture (nothing here takes touches), so every swipe and tap still goes to the
 * TV. While a finger is down ([touch] 0..1) the art dims so the light under it shows.
 */
@Composable
internal fun androidx.compose.foundation.layout.BoxScope.PadNowPlaying(n: DeviceHub.NowPlaying, touch: Float, reserveTop: androidx.compose.ui.unit.Dp = 0.dp, room: PadRoom = PadRoom.None) {
    val pos = livePosition(n)
    val named = nowNamed(n)
    val svc = remember(n.app) { nowService(n.app) }
    // The device's own picture of what's on (Apple TV) fills the pad even when the app names
    // nothing; a Roku's channel icon is only a logo.
    val art: Any? = padArt(n)
    // Only for an app whose logo isn't built in: the icon its device sent.
    val icon = remember(n.artwork, svc, art == null) { if (art == null && padLogo(svc) == null) padIcon(n.artwork) else null }
    // Paused: the art steps back a little and loses some color. A finger on the pad: it steps back further.
    val dim by animateFloatAsState(if (n.paused) 0.55f else 1f, label = "padDim")
    val artAlpha = dim * (1f - 0.65f * touch)
    val saturation by animateFloatAsState(if (n.paused) 0.45f else 1f, androidx.compose.animation.core.tween(450), label = "padSat")
    // While it plays, the picture drifts slowly; pausing freezes it in place.
    val drift = rememberDrift(running = art != null && !n.paused)
    Box(Modifier.matchParentSize()) {
        // A small picture with no name to look up a sharp one (HBO Max mid-movie sends a
        // thumbnail): stretched, it looks blurry. A soft blur of it fills the pad instead, with
        // the picture crisp at its own size in the middle.
        val small = !named && art is ByteArray && remember(art) { smallArt(art) }
        if (art != null && small) {
            Box(Modifier.fillMaxSize().brandWash(svc))
            Box(Modifier.fillMaxSize().testTag("pad-art")) {
                NowArt(art, Modifier.fillMaxSize().livingArt(drift, saturation).graphicsLayer { scaleX = 1.2f; scaleY = 1.2f }.blur(28.dp), alpha = artAlpha * 0.55f)
            }
            Box(
                Modifier.align(Alignment.TopCenter).padding(top = 34.dp).height(200.dp).aspectRatio(artRatio(art))
                    .clip(Corners.Large).testTag("pad-poster"),
            ) { NowArt(art, Modifier.fillMaxSize(), alpha = 1f - 0.6f * touch) }
        } else if (art != null) {
            // Under the art until it loads: the app's color, so the pad never flashes empty.
            Box(Modifier.fillMaxSize().brandWash(svc))
            Box(Modifier.fillMaxSize().testTag("pad-art")) { NowArt(art, Modifier.fillMaxSize().livingArt(drift, saturation), alpha = artAlpha) }
        } else {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - 0.5f * touch }.brandWash(svc, icon?.edge))
        }
        // The fade the words sit on.
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.15f),
                    0.45f to Color.Black.copy(alpha = 0.25f),
                    0.78f to Palette.Background.copy(alpha = 0.88f),
                    1f to Palette.Background.copy(alpha = 0.95f),
                ),
            ),
        )
        // The app's logo, lit, over the fade.
        if (art == null) PadLitLogo(n.app, svc, touch, "pad-logo", icon, reserveTop)
    }
    Column(
        Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 22.dp, end = 22.dp + room.end, bottom = 20.dp + room.bottom, top = reserveTop + 8.dp)
            .graphicsLayer { alpha = 1f - 0.55f * touch },
    ) {
        // The PAUSED tag pops in with a little spring, and tucks away again on Play.
        androidx.compose.animation.AnimatedVisibility(
            visible = n.paused && named,
            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(160)) +
                androidx.compose.animation.scaleIn(Motion.pop(), initialScale = 0.7f, transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)) +
                androidx.compose.animation.expandVertically(androidx.compose.animation.core.tween(200, easing = Motion.Glide), expandFrom = Alignment.Bottom),
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(140)) +
                androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.tween(200, easing = Motion.Glide), shrinkTowards = Alignment.Bottom),
        ) {
            Column {
                PausedTag()
                Spacer(Modifier.height(8.dp))
            }
        }
        val title = if (named) n.title.orEmpty() else if (n.paused) "Paused" else "Playing"
        // A new title rises into place while the old one fades.
        androidx.compose.animation.AnimatedContent(
            title,
            transitionSpec = {
                (androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(320, easing = Motion.Glide)) { it / 2 } +
                    androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(240, delayMillis = 60))) togetherWith
                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(140))
            },
            label = "padTitle",
        ) { t ->
            Text(
                t, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Palette.Text,
                maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.mayShorten(),
            )
        }
        // "S2 E7 · Chikhai Bardo · Apple TV+", or just the app.
        listOfNotNull(n.subtitle?.takeIf { named }, n.app?.takeIf { it != n.title || !named })
            .joinToString(" · ").ifBlank { null }?.let {
                Text(
                    it, style = MaterialTheme.typography.bodyMedium, color = Palette.Text.copy(alpha = 0.85f), maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.mayShorten().padding(top = 2.dp),
                )
            }
        val dur = n.durationMs
        when {
            // A live channel reports its clock, not a place in a show.
            n.live -> { Spacer(Modifier.height(12.dp)); LiveTag() }
            pos != null && dur != null && dur > 0 -> {
                Spacer(Modifier.height(12.dp))
                val frac = (pos.toFloat() / dur).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(4.dp).clip(Corners.Pill).background(Color.White.copy(alpha = 0.18f))) {
                    Box(Modifier.fillMaxWidth(frac).height(4.dp).clip(Corners.Pill).background(Color.White))
                }
                Row(Modifier.padding(top = 6.dp)) {
                    Text(clockText(pos), style = MaterialTheme.typography.labelSmall, color = Palette.Text.copy(alpha = 0.8f), modifier = Modifier.weight(1f))
                    Text("-" + clockText((dur - pos).coerceAtLeast(0)), style = MaterialTheme.typography.labelSmall, color = Palette.Text.copy(alpha = 0.8f))
                }
            }
            // No length to draw a bar against (Netflix on a Roku sends only the position).
            pos != null && n.device != "Apple TV" -> Text(
                "${clockText(pos)} in", style = MaterialTheme.typography.labelSmall, color = Palette.Text.copy(alpha = 0.8f),
                modifier = Modifier.padding(top = 10.dp),
            )
        }
    }
}

/** Width and height of a picture the device sent, without decoding it. */
private fun artSize(bytes: ByteArray): Pair<Int, Int>? {
    val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
    return if (o.outWidth > 0 && o.outHeight > 0) o.outWidth to o.outHeight else null
}

/** Too small to fill the pad sharply (the pad is about 1080 px wide on a phone). */
internal fun smallArt(bytes: ByteArray): Boolean = (artSize(bytes)?.first ?: 0) < SMALL_ART_PX

internal const val SMALL_ART_PX = 600

private fun artRatio(bytes: ByteArray): Float = artSize(bytes)?.let { (w, h) -> (w.toFloat() / h).coerceIn(0.5f, 1.8f) } ?: (2f / 3f)

/** Whether the device named what's on (a Roku or an app that names nothing gives only the app). */
internal fun nowNamed(n: DeviceHub.NowPlaying): Boolean = !n.title.isNullOrBlank() && n.title != n.app

/** The streaming app behind an app or package name, for its color and logo. */
internal fun nowService(appName: String?): app.tvremote.core.search.StreamingService? =
    // Hulu counts as Disney+ for opening titles, but on the pad an open Hulu looks like Hulu.
    (if (appName?.contains("hulu", ignoreCase = true) == true) "hulu" else app.tvremote.core.search.AppMatch.serviceId(appName))
        ?.let { app.tvremote.core.search.Services.byApiId(it) }

/** The app's color glowing from the upper middle into the pad's dark; [other] for an app without one, or a quiet grey. */
internal fun Modifier.brandWash(svc: app.tvremote.core.search.StreamingService?, other: Color? = null): Modifier {
    if (svc?.apiId == "peacock") return peacockWash()
    val c = if (svc == null && other != null) other else washColor(svc)
    return drawBehind {
        drawRect(Color(0xFF151518))
        drawRect(
            Brush.radialGradient(
                0f to c.copy(alpha = 0.75f), 0.5f to c.copy(alpha = 0.30f), 1f to Color.Transparent,
                center = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height * 0.28f), radius = size.maxDimension,
            ),
        )
    }
}

/** "❚❚ PAUSED" over the title while paused. */
@Composable
private fun PausedTag() {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(Palette.Amber.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.Pause, null, tint = Palette.Amber, modifier = Modifier.size(10.dp))
        Spacer(Modifier.width(5.dp))
        Text("PAUSED", style = TagText, color = Palette.Amber)
    }
}

/**
 * The show's picture in the top row while something plays (a status dot until the art comes in).
 * Tap it for the full player: big art, drag-to-seek, the 10 second skips and Play/Pause.
 */
@Composable
private fun NowPlayingButton(hub: DeviceHub) {
    val n = shownNowPlaying(hub)
    var open by remember { mutableStateOf(false) }
    androidx.compose.animation.AnimatedVisibility(
        visible = n != null,
        enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.expandHorizontally(),
        exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.shrinkHorizontally(),
    ) {
        val shown = n ?: return@AnimatedVisibility
        val shape = RoundedCornerShape(12.dp)
        Row {
            Box(
                Modifier.size(40.dp).clip(shape).background(Palette.SurfaceHigh)
                    .border(1.5.dp, (if (shown.paused) Palette.Amber else Palette.Green).copy(alpha = 0.8f), shape)
                    .clickable { Haptics.click(); open = true }
                    .semantics { contentDescription = "Now playing"; role = androidx.compose.ui.semantics.Role.Button },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (shown.paused) Palette.Amber else Palette.Green))
                val svc = remember(shown.app) { nowService(shown.app) }
                // Only the app is known: its own square icon, not the Roku's wide one with its sides cut off.
                val thumb = (shown.artwork ?: shown.artworkUrl).takeIf { padArt(shown) != null || svc == null }
                // No picture: the app's logo, so the button never sits empty.
                if (thumb != null) NowArt(thumb, Modifier.fillMaxSize())
                else if (svc != null) AppIconImage(svc, shape, Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(8.dp))
        }
    }
    // When the show ends, the player closes with it.
    LaunchedEffect(n == null) { if (n == null) open = false }
    Leaving(n.takeIf { open }) { NowPlayingSheet(hub, it) { open = false } }
}

/** The full player, from the picture in the top row. */
@Composable
private fun NowPlayingSheet(hub: DeviceHub, n: DeviceHub.NowPlaying, onClose: () -> Unit) {
    val pos = livePosition(n)
    AppSheet(null, onDismiss = onClose) {
        val art: Any? = n.wideArtUrl ?: n.artwork ?: n.artworkUrl
        val svc = remember(n.app) { nowService(n.app) }
        // Only the app is known: its lit logo, like the pad, instead of a stretched channel icon.
        val lit = padArt(n) == null && padLogo(svc) != null
        if (lit) Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(Corners.Card).brandWash(svc)) {
            PadLitLogo(n.app, svc, 0f, "sheet-logo", centered = true)
        } else if (art != null) Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(Corners.Card).background(Palette.SurfaceHigh)) {
            NowArt(art, Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(4.dp))
        androidx.compose.animation.Crossfade(n.title ?: if (n.paused) "Paused" else "Playing", animationSpec = androidx.compose.animation.core.tween(220), label = "sheetTitle") { t ->
            Text(
                t, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Palette.Text, maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.mayShorten(),
            )
        }
        n.subtitle?.let {
            Text(
                it, style = MaterialTheme.typography.bodyMedium, color = Palette.Text, maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.mayShorten(),
            )
        }
        listOfNotNull(if (n.title != null && n.paused) "Paused" else null, n.app?.takeIf { it != n.title }, hub.activeName)
            .joinToString(" · ").let { Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.TextDim) }
        val dur = n.durationMs
        Spacer(Modifier.height(6.dp))
        if (n.live) LiveTag()
        else if (pos != null && dur != null && dur > 0) SeekBar(pos, dur, n.canSeek) { hub.seekTo(it) }
        // No length to draw a bar against (Netflix on a Roku sends only the position): say how far in.
        else if (pos != null && n.device != "Apple TV") Text("${clockText(pos)} in", style = MaterialTheme.typography.bodySmall, color = Palette.TextDim)
        val skips = pos != null && n.canSkip
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (skips) SkipKey(AppIcons.Replay10, "Back") { hub.skip(-10) }
            AppIconButton(
                if (n.paused) AppIcons.PlayArrow else AppIcons.Pause, if (n.paused) "Play" else "Pause",
                size = 64.dp, iconSize = 26.dp, tint = Palette.Background, background = Palette.Text,
                glyph = { PlayPauseGlyph(n.paused, 26.dp, Palette.Background) },
            ) { hub.playPause() }
            if (skips) SkipKey(AppIcons.Forward10, "Forward") { hub.skip(10) }
        }
        val ap by hub.airplay.status.collectAsState()
        if (n.device == "Apple TV" && n.title == null && ap == app.tvremote.devices.AirPlayStatus.NEEDS_PAIRING) Text(
            "For the title and drag-to-seek, pair Now Playing once in Settings > Rooms > ${hub.activeName}.",
            style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
        )
    }
}

/** "● LIVE TV" in place of the seek bar, for a live channel. */
@Composable
private fun LiveTag() {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(Palette.Red.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(Palette.Red))
        Spacer(Modifier.width(5.dp))
        Text("LIVE TV", style = TagText, color = Palette.Red)
    }
}

/**
 * Progress, and on the Apple TV a bar you drag to jump: a time bubble follows your finger and
 * the jump happens only when you let go. A tap does nothing, so a brush can't move the show.
 */
@Composable
private fun SeekBar(pos: Long, dur: Long, canSeek: Boolean, onSeek: (Long) -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val frac = drag ?: (pos.toFloat() / dur).coerceIn(0f, 1f)
    val shown = drag?.let { (it * dur).toLong() } ?: pos
    val thick by androidx.compose.animation.core.animateDpAsState(if (drag != null) 8.dp else 4.dp, label = "bar")
    Column {
        Box(
            Modifier.fillMaxWidth().height(22.dp).then(
                if (!canSeek) Modifier else Modifier.pointerInput(dur) {
                    detectHorizontalDragGestures(
                        onDragStart = { o -> drag = (o.x / size.width).coerceIn(0f, 1f); Haptics.tick() },
                        onDragEnd = { drag?.let { onSeek((it * dur).toLong()) }; Haptics.click(); drag = null },
                        onDragCancel = { drag = null },
                    ) { change, _ ->
                        change.consume()
                        drag = (change.position.x / size.width).coerceIn(0f, 1f)
                    }
                },
            ),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(thick).clip(Corners.Pill).background(Palette.SurfaceHighest)) {
                Box(Modifier.fillMaxWidth(frac).height(thick).background(if (drag != null) Palette.Accent else Palette.Text))
            }
            if (canSeek) androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                val x = maxWidth * frac - 7.dp
                Box(Modifier.padding(start = x.coerceAtLeast(0.dp)).size(14.dp).clip(CircleShape).background(if (drag != null) Palette.Accent else Palette.Text))
            }
        }
        Row {
            Text(
                clockText(shown),
                style = MaterialTheme.typography.labelSmall,
                color = if (drag != null) Palette.Accent else Palette.TextDim,
                fontWeight = if (drag != null) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.weight(1f),
            )
            Text("-" + clockText((dur - shown).coerceAtLeast(0)), style = MaterialTheme.typography.labelSmall, color = Palette.TextDim)
        }
    }
}

internal fun clockText(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

// ----------------------------------------------------------------------------- header

@Composable
private fun Header(hub: DeviceHub, compact: Boolean, away: Boolean = false, animate: Boolean = false) {
    val activeId by hub.activeTvId.collectAsState()
    val isOn by hub.activeOn.collectAsState()
    val smartTv = hub.smart
    val rokuControl by hub.roku.controlAllowed.collectAsState()
    val roku = activeId.isNotEmpty() && hub.isSmart
    val smartName = smartTv?.kindName ?: "TV"

    // Each device says what it's doing in the same words (see DeviceStatus.kt): "On · Netflix",
    // "Asleep", "Standby", "Can't reach". Connection problems replace the state, so a quiet
    // device never just reads "Off" when the app can't reach it.
    val atvState = if (roku) null else appleTvState(hub)
    val tvLabel = if (smartTv != null) smartName else "TV"
    val tvState = if (!hub.hasTv) null else if (smartTv != null) smartState(hub) else samsungState(hub)
    // Beside a stick, the Vizio or LG says whether the TV itself is on.
    val panelTvState = panelState(hub)
    @Composable fun chips() {
        if (tvState == null && atvState == null) DeviceChip("Not set up", Palette.TextDim, "")
        // In an Apple TV room the TV comes first, as before; on its own a smart TV is the only chip.
        tvState?.let { DeviceStatusChip(hub, tvLabel, it) }
        panelTvState?.let { DeviceStatusChip(hub, hub.tvPanel?.brand ?: "TV", it) }
        atvState?.let { DeviceStatusChip(hub, "Apple TV", it) }
        if (smartTv != null && hub.isRoku && !rokuControl) DeviceChip("Buttons", Palette.Red, "Blocked on TV")
    }

    // Full screen: one status row (device states, Apps, power). The room and which remote this is
    // live in the big titles above the pages. The compact quick remote keeps its own name row.
    if (!compact) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val chipScroll = rememberScrollState()
            Row(Modifier.weight(1f).keepsSideSwipes(chipScroll).horizontalScroll(chipScroll), horizontalArrangement = Arrangement.spacedBy(6.dp)) { chips() }
            Spacer(Modifier.width(8.dp))
            NowPlayingButton(hub)
            AppsButton(hub)
            // While the room is off the pad is the power button, so this one steps aside.
            AwayPower(away, animate) {
                Spacer(Modifier.width(8.dp))
                PowerButton(on = isOn == true) { if (isOn == true) Guard.check(hub, "Turn off") { hub.allOff() } else hub.allOn() }
            }
        }
        return
    }
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TvSwitcher(hub, compact, Modifier.weight(1f))
            if (!compact) { AppsButton(hub); Spacer(Modifier.width(8.dp)) }
            PowerButton(on = isOn == true) { if (isOn == true) Guard.check(hub, "Turn off") { hub.allOff() } else hub.allOn() }
        }
        Spacer(Modifier.height(8.dp))
        val chipScroll = rememberScrollState()
        Row(Modifier.keepsSideSwipes(chipScroll).horizontalScroll(chipScroll), horizontalArrangement = Arrangement.spacedBy(6.dp)) { chips() }
    }
}

/** The room, small, at the top right of the Remote tab: tap to pick another TV or add one. */
@Composable
internal fun RoomPicker(hub: DeviceHub, open: androidx.compose.runtime.MutableState<Boolean>? = null) =
    TvSwitcher(hub, compact = true, modifier = Modifier, small = true, iconOnly = true, shared = open, sheet = open == null)

/** The Remote tab's room sheet on its own: it stays up, sliding away, while the page under it changes rooms. */
@Composable
internal fun RoomPickerSheet(hub: DeviceHub, open: androidx.compose.runtime.MutableState<Boolean>) =
    TvSwitcher(hub, compact = true, modifier = Modifier, small = true, iconOnly = true, shared = open, button = false)

/**
 * The house pill's look: the house whose Wi-Fi you're on (green), or grey "No house". It says
 * nothing about the TV: the check/cross on the TV button does that. Null while the first check runs.
 */
@Composable
private fun houseState(hub: DeviceHub): Pair<String, Color>? {
    val here by hub.hereHouse.collectAsState()
    val ready by hub.playReady.collectAsState()
    val changes by hub.prefs.changes.collectAsState()
    val name = remember(here, changes) { hub.houseName(here) }
    return when {
        name != null -> name to Palette.Green
        ready == false -> "No house" to Palette.TextDim
        else -> null
    }
}

/**
 * The top-right button of every page with the house you're at under it in small type: "Home",
 * "Dad's House", or a dim "No house". In the row it takes the button's width plus a little on
 * its left, so the button stays where it always was; the name is centered under the button and
 * may use a little of the space either side before it ends in "…". It never pushes the page
 * titles or anything else.
 */
@Composable
internal fun HouseUnder(hub: DeviceHub, onClick: () -> Unit, button: @Composable () -> Unit) {
    val house = houseState(hub)
    androidx.compose.ui.layout.Layout(
        content = {
            button()
            if (house != null) Text(
                house.first,
                style = MaterialTheme.typography.labelSmall, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                color = if (house.second == Palette.Green) Palette.Text else Palette.TextDim,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.mayShorten().clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                ) { Haptics.click(); onClick() },
            )
        },
    ) { parts, _ ->
        val b = parts[0].measure(androidx.compose.ui.unit.Constraints())
        val left = 8.dp.roundToPx()
        val slot = left + b.width
        val t = parts.getOrNull(1)?.measure(androidx.compose.ui.unit.Constraints(maxWidth = 70.dp.roundToPx()))
        val gap = 3.dp.roundToPx()
        layout(slot, b.height + (t?.let { gap + it.height } ?: 0)) {
            b.place(left, 0)
            // Centered on the button, but never more than 16 dp past its right edge (the pages keep 20 dp there).
            t?.place(minOf(left + (b.width - t.width) / 2, slot + 16.dp.roundToPx() - t.width), b.height + gap)
        }
    }
}

/**
 * On the TV button's corner: can the app reach any of your devices right now (on or off doesn't
 * matter)? Green check: yes. Red cross: nothing answers. Nothing while the first check runs.
 */
@Composable
internal fun androidx.compose.foundation.layout.BoxScope.ReachBadge(hub: DeviceHub) {
    val ready by hub.playReady.collectAsState()
    ready?.let { ok ->
        Box(
            Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 3.dp).size(18.dp).clip(CircleShape).background(Palette.Background).padding(2.dp)
                .clip(CircleShape).background(animateColorAsState(if (ok) Palette.Green else Palette.Red, label = "reach").value),
            contentAlignment = Alignment.Center,
        ) {
            PopSwap(ok) { yes ->
                Icon(
                    if (yes) AppIcons.Check else AppIcons.Close,
                    if (yes) "Connected to your devices" else "Can't reach any of your devices",
                    tint = Color.White, modifier = Modifier.size(10.dp),
                )
            }
        }
    }
}

/**
 * Where Play will go: "▶ Living Room · Apple TV", tap to play somewhere else. Shown on Discover,
 * My List and title pages. It's the same room switch as the Remote tab's.
 */
@Composable
internal fun PlayTarget(hub: DeviceHub, modifier: Modifier = Modifier, roomOnly: Boolean = false, bare: Boolean = false) =
    TvSwitcher(hub, compact = roomOnly, modifier = if (roomOnly) modifier.widthIn(max = 130.dp) else modifier, small = true, playTarget = true, bare = bare)

/**
 * Where Play goes, as a round TV button for the top bar of Discover and My List: a green dot
 * when that room's TV is on. Tap for the rooms, each with the device it plays on.
 */
@Composable
internal fun PlayTargetButton(hub: DeviceHub, modifier: Modifier = Modifier) =
    TvSwitcher(hub, compact = true, modifier = modifier, small = true, playTarget = true, iconOnly = true)

/** The device in the active room that Play goes to: the Apple TV if there is one, else the smart TV. */
internal fun playerName(hub: DeviceHub): String? = when {
    hub.hasAppleTv -> "Apple TV"
    hub.smart != null -> hub.smart?.kindName
    hub.hasTv -> "Samsung TV"
    else -> null
}

/** The same for any room, from what's set up in it (for the room list). */
internal fun roomPlayerName(hub: DeviceHub, roomId: String): String? {
    val d = hub.devicesIn(roomId)
    return when {
        "appletv" in d -> "Apple TV"
        "roku" in d -> "Roku"
        "googletv" in d -> "Google TV"
        "firetv" in d -> "Fire TV"
        "samsung" in d -> "Samsung TV"
        else -> null
    }
}

/**
 * The TV's name, which doubles as the switcher: tap it to pick another TV or add one.
 * Everything (remote, Apps, Play, notification) follows the TV picked here.
 */
@Composable
private fun TvSwitcher(
    hub: DeviceHub, compact: Boolean, modifier: Modifier, small: Boolean = false, playTarget: Boolean = false, bare: Boolean = false, iconOnly: Boolean = false,
    /** Whether the sheet is open, kept by the caller (the Remote tab, whose room line opens it too). */
    shared: androidx.compose.runtime.MutableState<Boolean>? = null,
    /** Only the button, or only its sheet, when the two live in different places. */
    button: Boolean = true, sheet: Boolean = true,
) {
    val activeId by hub.activeTvId.collectAsState()
    val changes by hub.prefs.changes.collectAsState()
    val own = remember { mutableStateOf(false) }
    var open by shared ?: own
    val tvs = remember(changes, activeId) { hub.allTvs() }
    val here by hub.hereHouse.collectAsState()
    // With more than one house: rooms grouped under their house, the house you're at first.
    // A room at a house you're not at says so.
    val groups = remember(changes, activeId, here) {
        if (!hub.hasHouses) listOf(null to tvs.map { it to false })
        else hub.housesWithRooms().filter { it.second.isNotEmpty() }
            .map { (h, rooms) -> h.name to rooms.map { it to (here != null && h.id != here) } }
    }
    val name = remember(changes, activeId) {
        if (!playTarget || compact) hub.activeName else listOfNotNull(hub.activeName, playerName(hub) ?: "not set up").joinToString(" · ")
    }
    val on by hub.activeOn.collectAsState()
    Box(modifier) {
        // The same corner on every page: the TV button, with the house you're at under it.
        if (!button) Unit
        else if (iconOnly) HouseUnder(hub, onClick = { open = true }) {
            Box(Modifier.size(40.dp)) {
            Box(
                Modifier.tactile(CircleShape) { open = true }.size(40.dp).background(Palette.SurfaceHigh),
                contentAlignment = Alignment.Center,
            ) { Icon(AppIcons.Tv, "Play in $name", tint = Palette.Text, modifier = Modifier.size(20.dp)) }
            ReachBadge(hub)
            }
        } else Row(
            Modifier.clip(Corners.Control).clickable { Haptics.click(); open = true }
                .then(if (playTarget && !bare) Modifier.background(Palette.SurfaceHigh).padding(start = 8.dp, end = 6.dp, top = 4.dp, bottom = 4.dp) else Modifier)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (playTarget) {
                Icon(AppIcons.PlayArrow, null, tint = Palette.Accent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(
                name,
                style = when { small -> MaterialTheme.typography.labelLarge; compact -> MaterialTheme.typography.titleLarge; else -> MaterialTheme.typography.headlineSmall },
                fontWeight = if (small) FontWeight.Medium else FontWeight.Bold,
                color = if (small) Palette.TextDim else Palette.Text,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).mayShorten(),
            )
            Icon(AppIcons.ExpandMore, if (playTarget) "Play on another TV" else "Switch TV", tint = Palette.TextDim, modifier = if (small) Modifier.size(18.dp) else Modifier)
        }
        if (!sheet) return@Box
        // The rooms as an app-style sheet: each room a card with the device it plays on, the
        // current one outlined and checked. Grouped by house when there's more than one.
        // While something plays here: Move here on the other rooms of this house (and the switch
        // for whether this room turns off). From the notification's Move, the sheet opens by itself.
        val moveAsked by MoveSheet.request
        if (iconOnly && !playTarget) LaunchedEffect(moveAsked) { if (moveAsked) { open = true; MoveSheet.request.value = false } }
        val now by hub.nowPlaying.collectAsState()
        val moving by hub.moves.busy.collectAsState()
        val moveTo = remember(changes, activeId, here, now != null) { if (now != null) hub.moves.targets().map { it.first }.toSet() else emptySet() }
        var asking by remember { mutableStateOf<app.tvremote.devices.RoomMove.Plan?>(null) }
        val scope = rememberCoroutineScope()
        fun move(to: String) {
            open = false
            scope.launch {
                val plan = runCatching { hub.moves.plan(to) }.getOrNull() ?: return@launch
                if (plan.guessed) asking = plan else hub.moves.run(plan)
            }
        }
        Leaving(asking) { plan -> MoveChoicesDialog(hub, plan, onDismiss = { asking = null }) { asking = null; hub.moves.run(it) } }
        Leaving(open) {
        AppSheet(if (playTarget) "Play in" else "Rooms", onDismiss = { open = false }) {
            val currentState = (if (hub.hasTv) (if (hub.smart != null) smartState(hub) else samsungState(hub)) else null) ?: appleTvState(hub)
            groups.forEach { (house, rooms) ->
                if (house != null) SheetLabel(house)
                rooms.forEach { (room, away) ->
                    val (id, label) = room
                    val player = roomPlayerName(hub, id) ?: "Nothing set up"
                    val current = id == activeId
                    // The room you're in says what its main device is doing, in the remote's own words.
                    val (state, dot) = when {
                        away -> "Not on this Wi-Fi" to Palette.Red
                        current -> currentState?.let { it.text to it.color } ?: (null to null)
                        else -> null to null
                    }
                    val canMove = !current && !away && id in moveTo
                    SheetRow(
                        title = label,
                        subtitle = listOfNotNull(player, state).joinToString(" · "),
                        subtitleDot = dot,
                        selected = current,
                        icon = AppIcons.Tv,
                        dim = away,
                        trailing = if (canMove) ({
                            AppButton("Move here", small = true, pill = true, icon = AppIcons.Move, enabled = !moving) { Haptics.click(); move(id) }
                        }) else null,
                    ) { open = false; if (!current) { Haptics.click(); hub.switchTo(id) } }
                }
            }
            if (moveTo.isNotEmpty()) {
                var off by remember { mutableStateOf(hub.moves.turnOff) }
                Toggle("Turn off ${hub.activeName} when moving", off, inset = false) { off = it; hub.moves.turnOff = it }
            }
            Row(
                Modifier.fillMaxWidth().clip(Corners.Card).clickable { open = false; AddTv.open(hub) }.padding(horizontal = 4.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(AppIcons.Add, null, tint = Palette.Accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Add a room", color = Palette.Accent, fontWeight = FontWeight.SemiBold)
            }
            // Settings lives here, one tap from every page (the quick remote's sheet doesn't have it).
            if (iconOnly) SheetRow("Settings", "Rooms, devices, apps and alerts", icon = AppIcons.Settings) { open = false; OpenSettings.request.value = true }
        }
        }
    }
}

/** Asks the notification's Move to open the room sheet (with Move here) on the Remote tab. */
object MoveSheet {
    val request = mutableStateOf(false)
}

/**
 * The room's TV doesn't say what's on (a Roku or Google TV started with its own remote): the
 * shows and movies you watched last on that app, to pick one. Something else opens the same app
 * in the new room, to pick it from the app's own Continue Watching.
 */
@Composable
internal fun MoveChoicesDialog(
    hub: DeviceHub, plan: app.tvremote.devices.RoomMove.Plan, onDismiss: () -> Unit,
    /** Picked: the plan to run. */
    onPick: (app.tvremote.devices.RoomMove.Plan) -> Unit,
) {
    val service = plan.serviceName ?: "the app"
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("What's playing?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${hub.roomName(plan.from)} doesn't say. Your latest on $service:")
                plan.choices.forEach { c ->
                    SheetRow(
                        title = c.title, subtitle = c.detail,
                        leading = {
                            Box(Modifier.size(width = 34.dp, height = 48.dp).clip(Corners.Small).background(Palette.SurfaceHighest)) {
                                c.poster?.let { FadeImage(it, null, Modifier.fillMaxSize()) {} }
                            }
                        },
                    ) { onPick(plan.with(c)) }
                }
            }
        },
        confirmButton = { AppButton("Something else", onClick = { onPick(plan.appOnly()) }) },
        dismissButton = { AppButton("Cancel", onClick = onDismiss) },
    )
}

/** "● TV  On" with the dot and state in the state's color. */
@Composable
internal fun DeviceChip(device: String, color: Color, state: String) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(Palette.Surface).padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(device, style = MaterialTheme.typography.labelMedium, color = Palette.Text)
        if (state.isNotEmpty()) {
            Spacer(Modifier.width(5.dp))
            Text(state, style = MaterialTheme.typography.labelMedium, color = color)
        }
    }
}

@Composable
/**
 * The power button: a round key like Apps beside it, so the status chips keep the room to say
 * "Apple TV Asleep" in full. Whether things are on is shown by the status chips, never by this
 * button; its spoken label says what it will do ("Turn on" / "Turn off").
 */
internal fun PowerButton(on: Boolean, onClick: () -> Unit) {
    RemoteButton(AppIcons.PowerSettingsNew, if (on) "Turn off" else "Turn on", size = 40.dp, iconSize = 19.dp, background = Palette.SurfaceHigh, glow = Palette.Green) { if (on) Haptics.powerOff() else Haptics.powerOn(); onClick() }
}

// ------------------------------------------------------------------------------ inputs

/** One segmented strip of inputs. Tapping one turns the TV on to it if it's off. */
/** The Samsung TV's inputs. Their names belong to the room (Settings > Rooms). */
val INPUTS = listOf("HDMI1", "HDMI2", "HDMI3", "HDMI4")

@Composable
private fun SourceBar(hub: DeviceHub, away: Boolean, gap: Dp, animate: Boolean) {
    val changes by hub.prefs.changes.collectAsState()
    val inputs = remember(changes, hub.activeTvId.collectAsState().value) { hub.roomInputs() }
    if (inputs.isNotEmpty()) AwayBar(away, animate) { Column { Spacer(Modifier.height(gap)); InputBar(hub, inputs) } }
}

/** The input bar steps away while the room is off: it fades and folds up into the status row, and comes back down. */
@Composable
internal fun AwayBar(away: Boolean, animate: Boolean, content: @Composable () -> Unit) {
    val motionOn = rememberMotionOn() && animate
    androidx.compose.animation.AnimatedVisibility(
        !away,
        enter = if (!motionOn) androidx.compose.animation.EnterTransition.None else
            androidx.compose.animation.expandVertically(androidx.compose.animation.core.tween(420, easing = Motion.Glide), expandFrom = Alignment.Top) +
                androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(300, delayMillis = 100)),
        exit = if (!motionOn) androidx.compose.animation.ExitTransition.None else
            androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200, delayMillis = 100)) +
                androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.tween(380, delayMillis = 240, easing = Motion.Glide), shrinkTowards = Alignment.Top),
        label = "awayBar",
    ) { content() }
}

/** The status row's power button, fading out sideways while the room is off. */
@Composable
internal fun AwayPower(away: Boolean, animate: Boolean, content: @Composable () -> Unit) {
    val motionOn = rememberMotionOn() && animate
    androidx.compose.animation.AnimatedVisibility(
        !away,
        enter = if (!motionOn) androidx.compose.animation.EnterTransition.None else
            androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(300, delayMillis = 150)) +
                androidx.compose.animation.expandHorizontally(androidx.compose.animation.core.tween(380, easing = Motion.Glide), expandFrom = Alignment.Start),
        exit = if (!motionOn) androidx.compose.animation.ExitTransition.None else
            androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200)) +
                androidx.compose.animation.shrinkHorizontally(androidx.compose.animation.core.tween(380, delayMillis = 150, easing = Motion.Glide), shrinkTowards = Alignment.Start),
        label = "awayPower",
    ) { Row(verticalAlignment = Alignment.CenterVertically) { content() } }
}

/**
 * The input bar, identical on every remote: a pill of inputs that scrolls sideways, the last one
 * picked lit up. [pinned] sits at the right edge outside the scroll, so it's never cut off.
 */
@Composable
internal fun InputBar(hub: DeviceHub, inputs: List<Pair<String, String>>, pinned: (@Composable () -> Unit)? = null) {
    val activeId by hub.activeTvId.collectAsState()
    val roomInput by hub.roomInput.collectAsState()
    Row(
        Modifier.fillMaxWidth().clip(Corners.Card).background(Palette.Surface).padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val inputScroll = rememberScrollState()
        // One lit patch slides to the input you pick.
        val glide = remember(activeId) { GlideState() }
        Row(
            Modifier.weight(1f).clip(Corners.Small).keepsSideSwipes(inputScroll).horizontalScroll(inputScroll)
                .glideGround(glide, on = Palette.SurfaceHighest, off = Color.Transparent, radius = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            inputs.forEach { (input, label) ->
                val active = roomInput[activeId] == input
                val fg by animateColorAsState(if (active) Palette.Text else Palette.TextDim, label = "src")
                Text(
                    label,
                    color = fg,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    modifier = Modifier.glideItem(glide, input, active).clip(Corners.Small)
                        .clickable {
                            Haptics.tick()
                            if (roomInput[activeId] == input) hub.tvOnTo(input) else Guard.check(hub, "Switch to $label") { hub.tvOnTo(input) }
                        }
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                )
            }
        }
        if (pinned != null) {
            Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(22.dp).background(Palette.Outline))
            pinned()
        }
    }
}

/** The TV's own input menu, as a solid button so it reads as a button, not another input. */
@Composable
internal fun InputMenuButton(onClick: () -> Unit) {
    Row(
        Modifier.clip(Corners.Small).background(Palette.SurfaceHighest).clickable { Haptics.click(); onClick() }
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.Input, null, tint = Palette.Text, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text("Input", color = Palette.Text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

// ---------------------------------------------------------------------------- touchpad

/**
 * The pad every remote shares. On the Apple TV, Roku, Fire TV and Google TV remotes
 * ([PadKind.REMOTE]) it's a Siri-remote-style touch surface: swipe to move (keeps moving while you
 * keep dragging), tap the middle to select, tap near an edge to click that way, long-press to
 * hold select, with a soft light under your finger. On the TV remote ([PadKind.TV]) it's the same
 * pad working as a big d-pad: each side of the pad is that arrow (held, it repeats), the middle is
 * OK, a swipe counts as presses, and the side you press lights up.
 *
 * Whatever is going on shows inside it (see [padState]), so the pad never shrinks: the Starting
 * card after Play, a problem to fix, the device being off (then a tap anywhere turns it on), a
 * search box on the Apple TV, or what's playing. [compact] is the quick remote's smaller pad.
 */
/** How long you hold the off pad to turn things on. */
private const val HOLD_MS = 650

/** How long a finger's trail lingers on the swipe pad. */
private const val TRAIL_MS = 220L

/** The trail, edge chevron and tap ring: a lighter blue than the accent, so it reads on art too. */
private val TrailBlue = Color(0xFF5AB0FF)

@Composable
internal fun Touchpad(hub: DeviceHub, kind: PadKind, modifier: Modifier, compact: Boolean = false, state: PadState = padState(hub, kind)) {
    val haptics = hub.prefs.haptics
    fun tick() { if (haptics) Haptics.tick() }
    var touch by remember { mutableStateOf<Offset?>(null) }
    val glow by animateFloatAsState(if (touch != null) 1f else 0f, label = "glow")
    var lastTouch by remember { mutableStateOf(Offset.Zero) }
    // The TV pad: the side (key) under the finger, lit while it's down.
    var lit by remember { mutableStateOf<String?>(null) }
    val litAlpha by animateFloatAsState(if (lit != null && lit != "KEY_ENTER") 1f else 0f, label = "lit")
    var litShown by remember { mutableStateOf<String?>(null) }
    if (lit != null) litShown = lit
    val shape = RoundedCornerShape(36.dp)
    val scope = rememberCoroutineScope()
    val motionOn = rememberMotionOn()
    // The finger's last moments on the swipe pad: a short comet trail that fades out behind it.
    val trail = remember { androidx.compose.runtime.mutableStateListOf<Pair<Offset, Long>>() }
    var trailNow by remember { mutableStateOf(0L) }
    val trailing = trail.isNotEmpty()
    LaunchedEffect(trailing) {
        while (trail.isNotEmpty()) {
            androidx.compose.runtime.withFrameMillis { }
            val now = android.os.SystemClock.uptimeMillis()
            trailNow = now
            trail.removeAll { now - it.second > TRAIL_MS }
        }
    }
    // The edge a swipe heads to lights up with a chevron; a tap sends a soft ring out from the finger.
    val edge = remember { androidx.compose.animation.core.Animatable(1f) }
    var edgeKey by remember { mutableStateOf<String?>(null) }
    val ring = remember { androidx.compose.animation.core.Animatable(1f) }
    var ringAt by remember { mutableStateOf(Offset.Zero) }
    // Tipping toward a side (or straight down for OK), and springing level again.
    val board = LocalLightBoard.current
    val leanX = remember { androidx.compose.animation.core.Animatable(0f) }
    val leanY = remember { androidx.compose.animation.core.Animatable(0f) }
    val leanDip = remember { androidx.compose.animation.core.Animatable(0f) }
    fun lean(key: String, hold: Boolean = false) {
        if (!motionOn) return
        val (axis, to) = when (key) { "KEY_UP" -> leanY to -1f; "KEY_DOWN" -> leanY to 1f; "KEY_LEFT" -> leanX to -1f; "KEY_RIGHT" -> leanX to 1f; else -> leanDip to 1f }
        scope.launch {
            axis.animateTo(to, androidx.compose.animation.core.tween(110, easing = androidx.compose.animation.core.LinearOutSlowInEasing))
            if (!hold) axis.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = 0.5f, stiffness = 300f))
        }
    }
    fun level() {
        if (motionOn) listOf(leanX, leanY, leanDip).forEach { scope.launch { it.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = 0.5f, stiffness = 300f)) } }
    }
    fun flashEdge(key: String) {
        if (!motionOn) return
        edgeKey = key
        lean(key)
        scope.launch { edge.snapTo(0f); edge.animateTo(1f, androidx.compose.animation.core.tween(420, easing = androidx.compose.animation.core.LinearEasing)) }
    }
    fun sendRing(p: Offset) {
        if (!motionOn) return
        ringAt = p
        scope.launch { ring.snapTo(0f); ring.animateTo(1f, androidx.compose.animation.core.tween(560, easing = Motion.Glide)) }
    }

    val current by androidx.compose.runtime.rememberUpdatedState(state)
    // What's playing glows softly around the pad in the art's own colors (dimmer while paused).
    val playing = state as? PadState.Playing
    val glowColors = rememberArtGlow(playing?.n?.let { padArt(it) }.takeIf { motionOn })
    val glowLevel by animateFloatAsState(
        when { playing == null || glowColors == null -> 0f; playing.n.paused -> 0.3f; else -> 1f },
        androidx.compose.animation.core.tween(600), label = "padGlow",
    )
    var shownGlow by remember { mutableStateOf<List<Color>?>(null) }
    if (glowColors != null) shownGlow = glowColors
    // The keys are lit in the color of what's playing, or of the app that's open (Backlit.kt).
    val light = when {
        playing != null && glowColors != null -> glowColors[1]
        playing != null -> padLogo(nowService(playing.n.app))?.glowColor
        state is PadState.InApp -> padLogo(nowService(state.app))?.glowColor
        else -> null
    }
    androidx.compose.runtime.SideEffect { board?.color = light?.let { asLight(it) } ?: RestingLight }
    fun off() = current is PadState.Off
    fun powerOn(landed: Boolean = false) {
        if (landed) Haptics.holdLanded() else Haptics.powerOn()
        if (kind == PadKind.TV) hub.tvPower(true) else hub.allOn()
    }
    // Off: hold the pad to turn on. The button charges up while you hold ([hold] 0..1) and the
    // room turns on when it's full; let go early and it drains back. A quick tap only nudges it.
    val hold = remember { androidx.compose.animation.core.Animatable(0f) }
    val busyOff = (state as? PadState.Off)?.busy == true
    LaunchedEffect(busyOff, state is PadState.Off) {
        // Full, then turning on: the button keeps its lit rim by itself (see PowerOrb).
        if (state !is PadState.Off || busyOff) hold.snapTo(0f)
    }
    // Power animations (the tube opening and closing, the buttons leaving and arriving) only
    // when you turned something on or off from here, never when you just open or switch to a
    // remote that's off.
    val powerMotion = motionOn && powerIntentFor(hub, kind, 30_000L) != null
    fun arrow(key: String) {
        if (kind == PadKind.TV) hub.tvKey(key) else hub.press(
            when (key) { "KEY_UP" -> AtvButton.UP; "KEY_DOWN" -> AtvButton.DOWN; "KEY_LEFT" -> AtvButton.LEFT; "KEY_RIGHT" -> AtvButton.RIGHT; else -> AtvButton.SELECT },
        )
    }
    /** Which key a spot on the pad is: OK in the middle, else the side it's on. */
    fun keyAt(p: Offset, w: Float, h: Float): String {
        val dx = p.x - w / 2f
        val dy = p.y - h / 2f
        val inner = minOf(w, h) * (if (kind == PadKind.TV) 0.22f else 0.30f)
        if (hypot(dx, dy) < inner) return "KEY_ENTER"
        val angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
        return when {
            angle in -45.0..45.0 -> "KEY_RIGHT"
            angle > 45 && angle < 135 -> "KEY_DOWN"
            angle < -45 && angle > -135 -> "KEY_UP"
            else -> "KEY_LEFT"
        }
    }
    val house = LocalHouse.current
    // A held side repeats on the TV pad; its release mustn't add one more press.
    var heldRepeat by remember { mutableStateOf(false) }

    Box(
        modifier
            .testTag("touchpad")
            // Watches the finger without consuming anything, just to place the light.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        val c = e.changes.firstOrNull() ?: continue
                        if (c.pressed) {
                            touch = c.position; lastTouch = c.position
                            if (kind == PadKind.REMOTE && motionOn && !off()) {
                                trail.add(c.position to android.os.SystemClock.uptimeMillis())
                                if (trail.size > 28) trail.removeAt(0)
                            }
                        } else touch = null
                    }
                }
            }
            .pointerInput(kind) {
                val step = 44.dp.toPx()
                var accX = 0f
                var accY = 0f
                detectDragGestures(
                    onDragStart = { accX = 0f; accY = 0f },
                    onDrag = { change, amount ->
                        change.consume()
                        // Off: swipes do nothing, so nothing wakes it by accident.
                        if (off()) return@detectDragGestures
                        accX += amount.x
                        accY += amount.y
                        if (abs(accX) > step && abs(accX) > abs(accY)) {
                            val key = if (accX > 0) "KEY_RIGHT" else "KEY_LEFT"
                            arrow(key); tick(); flashEdge(key)
                            accX = 0f; accY = 0f
                        } else if (abs(accY) > step) {
                            val key = if (accY > 0) "KEY_DOWN" else "KEY_UP"
                            arrow(key); tick(); flashEdge(key)
                            accX = 0f; accY = 0f
                        }
                    },
                )
            }
            .pointerInput(kind, house) {
                detectTapGestures(
                    onPress = { p ->
                        heldRepeat = false
                        if (off()) {
                            if ((current as? PadState.Off)?.busy == true) return@detectTapGestures
                            var done = false
                            val charging = scope.launch {
                                // Felt as well as seen: soft ticks from the first moment, closer
                                // together and firmer as it fills, then one solid thunk as it turns on.
                                val feel = launch {
                                    while (true) {
                                        val p = hold.value
                                        Haptics.holdStep(p)
                                        delay((110f - 70f * p).toLong())
                                    }
                                }
                                hold.animateTo(1f, androidx.compose.animation.core.tween(((1f - hold.value) * HOLD_MS).toInt(), easing = androidx.compose.animation.core.LinearEasing))
                                feel.cancel()
                                done = true
                                powerOn(landed = true)
                            }
                            val startedAt = android.os.SystemClock.uptimeMillis()
                            tryAwaitRelease()
                            if (!done) {
                                charging.cancel()
                                val quick = android.os.SystemClock.uptimeMillis() - startedAt < 200
                                scope.launch {
                                    // A tap: a small nudge, so it's clear the button wants a hold.
                                    if (quick) hold.animateTo(0.14f, androidx.compose.animation.core.tween(120))
                                    hold.animateTo(0f, androidx.compose.animation.core.tween(260, easing = Motion.Glide))
                                }
                            }
                            return@detectTapGestures
                        }
                        if (kind != PadKind.TV) return@detectTapGestures
                        val key = keyAt(p, size.width.toFloat(), size.height.toFloat())
                        lit = key
                        lean(key, hold = true)
                        val repeater = if (key == "KEY_ENTER") null else scope.launch {
                            delay(420)
                            while (true) { heldRepeat = true; hub.tvKey(key); tick(); delay(130) }
                        }
                        tryAwaitRelease()
                        repeater?.cancel()
                        level()
                        lit = null
                    },
                    onTap = { p ->
                        if (off()) return@detectTapGestures
                        if (heldRepeat) return@detectTapGestures
                        Haptics.click()
                        arrow(keyAt(p, size.width.toFloat(), size.height.toFloat()))
                        if (kind == PadKind.REMOTE) { sendRing(p); lean(keyAt(p, size.width.toFloat(), size.height.toFloat())) }
                    },
                    onLongPress = if (kind == PadKind.REMOTE) ({ _: Offset ->
                        // A finger that just picked the picture up (CarryHandle) isn't holding OK.
                        if (!off() && house?.carrying == null) { Haptics.heavy(); hub.longPress(AtvButton.SELECT) }
                    }) else null,
                )
            }
            // The whole pad tips toward the side you press, like a real d-pad. (After the touches,
            // so a tipping pad never bends the finger's path.)
            .graphicsLayer {
                val dip = 1f - 0.03f * (leanDip.value + (board?.dip?.value ?: 0f))
                rotationX = -6f * leanY.value
                rotationY = 6f * leanX.value
                scaleX = dip; scaleY = dip
                cameraDistance = 12f * density
            }
            .onGloballyPositioned { board?.padAt = it }
            .drawBehind {
                val g = shownGlow ?: return@drawBehind
                if (glowLevel <= 0f) return@drawBehind
                val r = size.maxDimension * 0.5f
                listOf(g[0] to Offset(size.width * 0.18f, size.height * 0.22f), g[1] to Offset(size.width * 0.82f, size.height * 0.78f)).forEach { (c, at) ->
                    drawCircle(Brush.radialGradient(listOf(c.copy(alpha = 0.30f * glowLevel), Color.Transparent), center = at, radius = r), radius = r, center = at)
                }
            }
            // Its picture goes along when the pad shrinks into the bar (OtherHalf.kt).
            .padPort(LocalPadPort.current)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0xFF222227), Color(0xFF151518))))
            .border(1.dp, Color.White.copy(alpha = 0.06f), shape)
            .drawWithContent {
                drawContent()
                // Over the content, so the light shows on the art too. The TV pad lights the side
                // being pressed; the swipe pad follows the finger.
                if (kind == PadKind.TV && litAlpha > 0f) {
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val (a, b, glowAt) = when (litShown) {
                        "KEY_UP" -> Triple(Offset(0f, 0f), Offset(size.width, 0f), Offset(size.width / 2f, 0f))
                        "KEY_DOWN" -> Triple(Offset(0f, size.height), Offset(size.width, size.height), Offset(size.width / 2f, size.height))
                        "KEY_LEFT" -> Triple(Offset(0f, 0f), Offset(0f, size.height), Offset(0f, size.height / 2f))
                        else -> Triple(Offset(size.width, 0f), Offset(size.width, size.height), Offset(size.width, size.height / 2f))
                    }
                    val wedge = androidx.compose.ui.graphics.Path().apply { moveTo(c.x, c.y); lineTo(a.x, a.y); lineTo(b.x, b.y); close() }
                    drawPath(
                        wedge,
                        Brush.radialGradient(listOf(Color.White.copy(alpha = 0.16f * litAlpha), Color.Transparent), center = glowAt, radius = maxOf(size.width, size.height) * 0.6f),
                    )
                } else if (kind == PadKind.REMOTE && glow > 0f) {
                    drawCircle(
                        Brush.radialGradient(
                            listOf(Color.White.copy(alpha = 0.10f * glow), Color.Transparent),
                            center = lastTouch, radius = 150.dp.toPx(),
                        ),
                        radius = 150.dp.toPx(), center = lastTouch,
                    )
                }
                // Light from the keys pools at the edge they're under.
                if (board != null) keyPool(board)
                // The trail: newest dots biggest and brightest.
                if (trail.isNotEmpty()) {
                    val now = trailNow
                    for ((p, t) in trail) {
                        val fresh = 1f - ((now - t).toFloat() / TRAIL_MS).coerceIn(0f, 1f)
                        drawCircle(TrailBlue.copy(alpha = 0.30f * fresh), radius = 3.dp.toPx() + 10.dp.toPx() * fresh, center = p)
                    }
                }
                // The swiped-to edge: a blue glow and a chevron that flash and fade.
                val ev = edge.value
                val ek = edgeKey
                if (ek != null && ev < 1f) {
                    val k = if (ev < 0.22f) ev / 0.22f else (1f - ev) / 0.78f
                    val (at, turn) = when (ek) {
                        "KEY_UP" -> Offset(size.width / 2f, 0f) to -90f
                        "KEY_DOWN" -> Offset(size.width / 2f, size.height) to 90f
                        "KEY_LEFT" -> Offset(0f, size.height / 2f) to 180f
                        else -> Offset(size.width, size.height / 2f) to 0f
                    }
                    val r = 150.dp.toPx()
                    drawCircle(Brush.radialGradient(listOf(Palette.Accent.copy(alpha = 0.42f * k), Color.Transparent), center = at, radius = r), radius = r, center = at)
                    rotate(turn, pivot = at) {
                        val cx = at.x - 24.dp.toPx() + 6.dp.toPx() * k
                        val s = 9.dp.toPx()
                        val chevron = androidx.compose.ui.graphics.Path().apply { moveTo(cx - s / 2f, at.y - s); lineTo(cx + s / 2f, at.y); lineTo(cx - s / 2f, at.y + s) }
                        drawPath(
                            chevron, TrailBlue.copy(alpha = k),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                width = 2.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round,
                            ),
                        )
                    }
                }
                // A tap: one ring spreading out from the finger.
                val rv = ring.value
                if (rv < 1f) {
                    drawCircle(
                        TrailBlue.copy(alpha = 0.75f * (1f - rv)), radius = 18.dp.toPx() + 70.dp.toPx() * rv, center = ringAt,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()),
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // One state at a time, crossfading between kinds (not on every update of the same kind).
        val latest = remember { mutableMapOf<Int, PadState>() }
        latest[state.slot] = state
        val covered = state.slot > 0
        // On the TV pad the small arrows sit in the top corner while something fills the pad.
        val reserve = if (kind == PadKind.TV) MINI_ARROWS + 12.dp else 0.dp
        // Shuffling: the words make way for its button.
        val shuffleRun = if (kind == PadKind.REMOTE) shuffleHere(hub) else null
        val shuffleRoom = shuffleRun?.let { padRoomFor(it) } ?: PadRoom.None
        // The Starting card after Play grows up into the pad from its bottom edge; every other
        // change of kind crossfades.
        androidx.compose.animation.AnimatedContent(
            state.slot,
            Modifier.matchParentSize().graphicsLayer {
                // The picture shifts along with Back, Rewind and Fast forward (a touch bigger, so no edge shows).
                val x = board?.slide?.value ?: 0f
                translationX = x * 6.dp.toPx()
                val s = 1f + abs(x) * 12.dp.toPx() / size.width.coerceAtLeast(1f)
                scaleX = s; scaleY = s
            },
            transitionSpec = {
                val wasOff = powerMotion && latest[initialState] is PadState.Off
                val goesOff = powerMotion && latest[targetState] is PadState.Off
                if (wasOff && !goesOff) {
                    // Turning on: the picture opens out of a line across the middle, like a tube TV warming up.
                    (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(120, delayMillis = 140)) +
                        androidx.compose.animation.expandVertically(
                            androidx.compose.animation.core.tween(460, delayMillis = 140, easing = Motion.Glide),
                            expandFrom = Alignment.CenterVertically,
                        )) togetherWith androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120))
                } else if (goesOff && !wasOff) {
                    // Turning off: the picture squeezes to a line, then to a dot, then the power button fades in.
                    androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(300, delayMillis = 520)) togetherWith
                        (androidx.compose.animation.shrinkVertically(
                            androidx.compose.animation.core.tween(240, easing = androidx.compose.animation.core.FastOutLinearInEasing),
                            shrinkTowards = Alignment.CenterVertically,
                        ) + androidx.compose.animation.shrinkHorizontally(
                            androidx.compose.animation.core.tween(220, delayMillis = 220, easing = androidx.compose.animation.core.FastOutLinearInEasing),
                            shrinkTowards = Alignment.CenterHorizontally,
                        ) + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120, delayMillis = 420)))
                } else if (latest[targetState] is PadState.Start) {
                    (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)) +
                        androidx.compose.animation.scaleIn(
                            androidx.compose.animation.core.tween(420, easing = Motion.Glide), initialScale = 0.86f,
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f),
                        )) togetherWith androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160))
                } else {
                    androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(260)) togetherWith
                        androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(260))
                }
            },
            label = "padMode",
        ) { slot ->
            Box(Modifier.fillMaxSize()) {
                when (val m = latest[slot]) {
                    is PadState.Start -> PadStarting(hub, m.s, glow, compact = compact, reserveTop = reserve)
                    is PadState.Problem -> PadProblem(hub, m, glow, compact, reserve)
                    is PadState.Off -> PadOff(hub, m, glow, compact, hold = hold.value)
                    is PadState.Keyboard -> PadKeyboard(hub, m, glow, compact)
                    is PadState.Playing -> PadNowPlaying(m.n, glow, reserveTop = reserve, room = shuffleRoom)
                    is PadState.InApp -> PadApp(m, glow, compact, reserve, shuffleRoom)
                    else -> Unit
                }
            }
        }
        TubeLight(state is PadState.Off, powerMotion)
        // Something on it to carry: a handle at the top of the picture (RoomHouse.kt). The TV pad's Up arrow is there.
        if (house != null && kind == PadKind.REMOTE && (state is PadState.Playing || state is PadState.InApp)) CarryHandle(house)
        // Random episodes on: the next one, a press away (ShuffleUi.kt).
        if (shuffleRun != null && (state is PadState.Playing || state is PadState.InApp || state is PadState.Empty)) PadShuffle(hub, shuffleRun)
        // The hints fade with the states too, so nothing pops: the dots only on an empty pad, the
        // ring whenever the pad takes taps as OK (not while off or still waiting for the device).
        val pending = state is PadState.Pending
        val dotsAlpha by animateFloatAsState(if (state is PadState.Empty) 1f else 0f, androidx.compose.animation.core.tween(260), label = "dots")
        val ringAlpha by animateFloatAsState(if (pending || state is PadState.Off) 0f else 1f, androidx.compose.animation.core.tween(260), label = "ring")
        if (kind == PadKind.TV) {
            Box(Modifier.matchParentSize().graphicsLayer { alpha = ringAlpha }) {
                when {
                    state is PadState.Off || pending -> Unit
                    covered -> TvMiniArrows(lit)
                    else -> { TvArrows(lit); TvOkRing(lit == "KEY_ENTER") }
                }
            }
        } else {
            // Quiet hints only: four edge dots and a center ring, no help text. The whole surface is live.
            // (The art carries the pad while something plays or starts, so the dots step aside.)
            val hint = Color.White.copy(alpha = 0.18f)
            if (dotsAlpha > 0f) listOf(Alignment.TopCenter, Alignment.BottomCenter, Alignment.CenterStart, Alignment.CenterEnd).forEach { a ->
                Box(Modifier.align(a).padding(18.dp).size(5.dp).graphicsLayer { alpha = dotsAlpha }.clip(CircleShape).background(hint))
            }
            // Off: the power button in the pad takes the ring's place.
            // A problem: its sentence runs through the middle, so the ring would cross the words.
            val centerAlpha by animateFloatAsState(if (state is PadState.Problem) 0f else ringAlpha, androidx.compose.animation.core.tween(260), label = "center")
            if (centerAlpha > 0f) Box(
                Modifier.testTag("pad-ring").size(76.dp).graphicsLayer { alpha = centerAlpha }.clip(CircleShape)
                    .border(1.5.dp, Color.White.copy(alpha = (if (covered) 0.22f else 0.08f) + 0.10f * glow), CircleShape),
            )
        }
    }
}

/**
 * The light of an old tube TV over the pad when the TV turns on or off. On: a bright line opens
 * across the middle, then a soft band of light spreads up and down and fades as the picture
 * opens. Off: a bright band squeezes to a line, the line to a dot, and the dot fades. Plays only
 * on a change seen while the pad is on screen (never when the remote first opens), and never with
 * Remove animations on.
 */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.TubeLight(off: Boolean, motionOn: Boolean) {
    val t = remember { androidx.compose.animation.core.Animatable(0f) }
    var turningOn by remember { mutableStateOf(true) }
    var seen by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(off) {
        val before = seen
        seen = off
        if (before == null || before == off || !motionOn) return@LaunchedEffect
        turningOn = !off
        t.snapTo(0f)
        t.animateTo(1f, androidx.compose.animation.core.tween(if (turningOn) 760 else 640, easing = androidx.compose.animation.core.LinearEasing))
        t.snapTo(0f)
    }
    val p = t.value
    if (p <= 0f || p >= 1f) return
    androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
        val w = size.width
        val h = size.height
        val cy = h / 2f
        val line = 2.dp.toPx()
        val tint = Color(0xFFDDEBFF)
        fun seg(a: Float, b: Float) = ((p - a) / (b - a)).coerceIn(0f, 1f)
        fun band(height: Float, alpha: Float) {
            if (alpha <= 0f || height <= 0f) return
            val half = height / 2f
            drawRect(
                Brush.verticalGradient(
                    listOf(Color.Transparent, tint.copy(alpha = alpha * 0.55f), Color.White.copy(alpha = alpha), tint.copy(alpha = alpha * 0.55f), Color.Transparent),
                    startY = cy - half, endY = cy + half,
                ),
                topLeft = Offset(0f, cy - half), size = androidx.compose.ui.geometry.Size(w, height),
            )
        }
        if (turningOn) {
            // 0-0.25: the line grows out from the middle. 0.25-0.65: the band opens. Then it fades.
            val grow = seg(0f, 0.25f)
            val open = seg(0.22f, 0.65f)
            val fade = 1f - seg(0.55f, 1f)
            if (open <= 0f) {
                val lw = w * grow
                drawRect(Color.White.copy(alpha = 0.95f), Offset((w - lw) / 2f, cy - line / 2f), androidx.compose.ui.geometry.Size(lw, line))
                drawRect(tint.copy(alpha = 0.35f), Offset((w - lw) / 2f, cy - line * 3f), androidx.compose.ui.geometry.Size(lw, line * 6f))
            } else {
                band(line * 6f + (h * 1.1f) * open, 0.55f * fade)
                drawRect(Color.White.copy(alpha = 0.9f * fade * (1f - open)), Offset(0f, cy - line / 2f), androidx.compose.ui.geometry.Size(w, line))
            }
        } else {
            // 0-0.4: a bright band squeezes to a line. 0.4-0.7: the line shrinks to a dot. Then the dot fades.
            val squeeze = seg(0f, 0.4f)
            val narrow = seg(0.38f, 0.7f)
            val fade = 1f - seg(0.7f, 1f)
            if (narrow <= 0f) {
                band(h * (1f - squeeze) + line * 4f, 0.25f + 0.6f * squeeze)
            } else {
                val lw = (w * (1f - narrow)).coerceAtLeast(line * 3f)
                drawRect(Color.White.copy(alpha = 0.95f * fade), Offset((w - lw) / 2f, cy - line / 2f), androidx.compose.ui.geometry.Size(lw, line))
                drawCircle(
                    Brush.radialGradient(listOf(Color.White.copy(alpha = 0.9f * fade), tint.copy(alpha = 0.3f * fade), Color.Transparent), center = Offset(w / 2f, cy), radius = 26.dp.toPx()),
                    radius = 26.dp.toPx(), center = Offset(w / 2f, cy),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------- buttons

@Composable
private fun Controls(hub: DeviceHub, size: Dp, arrive: List<Modifier> = emptyList()) {
    fun at(i: Int) = arrive.getOrElse(i) { Modifier }
    val sonosMuted by hub.sonos.muted.collectAsState()
    val activeId by hub.activeTvId.collectAsState()
    // Any room with a Sonos shows its mute state (hub.sonos is the active room's).
    val muted = sonosMuted && hub.dp.sonosIp != null && activeId.isNotEmpty()
    val gap = 14.dp
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            Box(at(0)) {
                RemoteButton(AppIcons.ArrowBackIos, "Back", size = size, onLongClick = { hub.press(AtvButton.HOME) }) {
                    hub.press(AtvButton.MENU)
                }
            }
            Box(at(2)) { PlayPauseButton(size, hub) { hub.playPause() } }
        }
        Spacer(Modifier.width(gap + 6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            Box(at(1)) {
                RemoteButton(AppIcons.Tv, "Home", size = size, onLongClick = { hub.longPress(AtvButton.HOME) }) {
                    hub.press(AtvButton.HOME)
                }
            }
            Box(at(3)) {
                RemoteButtonContent(if (muted) "Unmute" else "Mute", size, onClick = { hub.toggleMute() }) { MuteGlyph(muted) }
            }
        }
        Spacer(Modifier.width(gap + 6.dp))
        Box(at(4)) { VolumeRocker(hub, width = size, height = size * 2 + gap) }
    }
}

@Composable
private fun PlayPauseButton(size: Dp, hub: DeviceHub, onClick: () -> Unit) {
    // Pause while something plays, Play while it's paused (from Now Playing). Both glyphs only
    // when the state isn't known, like the Siri remote's button.
    val now by hub.nowPlaying.collectAsState()
    val paused = now?.paused
    RemoteButtonContent(if (paused == false) "Pause" else if (paused == true) "Play" else "Play/Pause", size, onClick = onClick) {
        // The bars turn into the triangle and back; going to or from "not known" they pop.
        PopSwap(paused != null) { known ->
            if (known) PlayPauseGlyph(paused ?: true, 25.dp, Palette.Text)
            else Row(verticalAlignment = Alignment.CenterVertically) {
                ActingIcon(AppIcons.PlayArrow, null, size = 20.dp)
                ActingIcon(AppIcons.Pause, null, size = 18.dp)
            }
        }
    }
}

// ----------------------------------------------------------------------------- volume

/** Tall +/− pill like the Siri Remote's. Hold to keep changing, or, with a Sonos, to slide to a level. */
@Composable
private fun VolumeRocker(hub: DeviceHub, width: Dp, height: Dp) {
    val volume by hub.sonos.volume.collectAsState()
    val activeId by hub.activeTvId.collectAsState()
    val hasSonos = hub.dp.sonosIp != null && activeId.isNotEmpty()
    // The exact level is known: hold it and it's a slider (VolumeGlass.kt).
    val known = volume
    if (hasSonos && known != null) {
        VolumeGlass(known, width, height, onStep = { hub.volume(it) }, onLevel = { hub.volumeTo(it) })
        return
    }
    // Each step feels like a detent.
    Rocker("Volume", width, height, { hub.volume(+1) }, { hub.volume(-1) }) { RockerLabel("VOL") }
}

/** Back or forward 10 seconds in the Now Playing sheet: skips as you press, and keeps skipping while held. */
@Composable
private fun SkipKey(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onSkip: () -> Unit) {
    val k = rememberKeyLight(icon.name)
    Box(Modifier.size(52.dp).keyUnder(k)) {
        androidx.compose.runtime.CompositionLocalProvider(LocalKeyLight provides k) {
            RepeatHalf(k, 0, { Haptics.click() }, onSkip, Modifier.fillMaxSize().keyCap(k).keyGround().keyFace(k)) { ActingIcon(icon, label) }
        }
    }
}

// ------------------------------------------------------------------------------- apps

/** "Apps" pill beside power: opens your streaming apps as a big icon grid, plus every Apple TV app. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun AppsButton(hub: DeviceHub) {
    var open by remember { mutableStateOf(false) }
    // Just the icon: the status chips beside it need the room.
    RemoteButton(AppIcons.Apps, "Apps", size = 40.dp, iconSize = 19.dp, background = Palette.SurfaceHigh) { open = true }
    Leaving(open) { AppsSheet(hub) { open = false } }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun AppsSheet(hub: DeviceHub, onClose: () -> Unit) {
    // Your apps in your order.
    val mine = hub.myApps.ranked.mapNotNull { app.tvremote.core.search.Services.byApiId(it) }
    var showAll by remember { mutableStateOf(false) }
    AppSheet("Open on ${hub.activeName}", onDismiss = onClose) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            // The icons come up in a quick wave.
            mine.chunked(4).forEachIndexed { y, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    row.forEachIndexed { x, svc ->
                        Column(
                            Modifier.weight(1f).arrives(x + y).clip(Corners.Card).clickable { Haptics.click(); onClose(); Guard.check(hub, "Open ${svc.displayName}") { hub.launchService(svc) } },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            AppIconImage(svc, Corners.Large, Modifier.fillMaxWidth().aspectRatio(1f))
                            Spacer(Modifier.height(6.dp))
                            Text(svc.displayName, style = MaterialTheme.typography.labelSmall, color = Palette.TextDim, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            AppButton(
                if (showAll) "Hide other apps" else if (hub.isRoku) "All Roku apps" else if (hub.isGoogleTv) "All Google TV apps" else if (hub.isFireTv) "All Fire TV apps" else "All Apple TV apps",
                style = ButtonStyle.Secondary, small = true,
            ) { showAll = !showAll }
            androidx.compose.animation.AnimatedVisibility(showAll, enter = UnfoldIn, exit = FoldOut) {
                val apps by androidx.compose.runtime.produceState<Map<String, String>?>(null) {
                    value = runCatching { hub.installedApps(refresh = true) }.getOrDefault(emptyMap())
                }
                val list = apps
                // Loading: a few placeholder rows shaped like the list, not a spinner.
                if (list == null) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Shaped like the app rows below (icon and name), on the same shimmer as the rest of the app.
                    repeat(5) { i ->
                        Row(
                            Modifier.fillMaxWidth().clip(Corners.Card).background(Palette.SurfaceHigh).padding(horizontal = 12.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(34.dp).skeleton(Corners.Small))
                            Spacer(Modifier.width(12.dp))
                            SkeletonLines(MaterialTheme.typography.bodyLarge, Modifier.weight(1f), width = listOf(0.45f, 0.3f, 0.55f, 0.38f, 0.5f)[i])
                        }
                    }
                }
                else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    list.entries.sortedBy { it.value.lowercase() }.forEach { (bundle, name) ->
                        // One of the known streaming apps gets its real icon; anything else its first letter.
                        val svc = app.tvremote.core.search.Services.all.firstOrNull { s ->
                            bundle in s.bundleIds || bundle == "gtv:${s.apiId}" || s.displayName.equals(name, ignoreCase = true)
                        }
                        SheetRow(
                            name,
                            leading = {
                                if (svc != null) AppIconImage(svc, Corners.Small, Modifier.size(34.dp), fallbackText = 14.sp)
                                else Box(Modifier.size(34.dp).clip(Corners.Small).background(Palette.SurfaceHighest), contentAlignment = Alignment.Center) {
                                    Text(name.take(1).uppercase(), fontWeight = FontWeight.Bold, color = Palette.Text)
                                }
                            },
                        ) { onClose(); Guard.check(hub, "Open $name") { hub.launchBundle(bundle) } }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
