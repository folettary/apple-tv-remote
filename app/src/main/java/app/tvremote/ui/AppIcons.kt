package app.tvremote.ui

import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The app's own icon set: one line weight, round ends, drawn on a 24 grid (paths from the
 * open-source Lucide set, plus a few of our own: the remote, My List's play stack and the 10 s
 * skips). Names match the Material icons they replaced, so call sites read the same. Filled
 * ones (Play, Pause) are solid so the main transport buttons keep their weight.
 */
object AppIcons {
    private fun icon(name: String, filled: Boolean, vararg paths: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            paths.forEach { d ->
                addPath(
                    pathData = addPathNodes(d),
                    fill = if (filled) SolidColor(Color.Black) else null,
                    stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f,
                    strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()

    val Add: ImageVector by lazy { icon("Add", false, "M5 12h14", "M12 5v14") }
    val Apps: ImageVector by lazy { icon("Apps", false, "M4 3h5a1 1 0 0 1 1 1v5a1 1 0 0 1 -1 1h-5a1 1 0 0 1 -1 -1v-5a1 1 0 0 1 1 -1Z", "M15 3h5a1 1 0 0 1 1 1v5a1 1 0 0 1 -1 1h-5a1 1 0 0 1 -1 -1v-5a1 1 0 0 1 1 -1Z", "M15 14h5a1 1 0 0 1 1 1v5a1 1 0 0 1 -1 1h-5a1 1 0 0 1 -1 -1v-5a1 1 0 0 1 1 -1Z", "M4 14h5a1 1 0 0 1 1 1v5a1 1 0 0 1 -1 1h-5a1 1 0 0 1 -1 -1v-5a1 1 0 0 1 1 -1Z") }
    val ArrowBack: ImageVector by lazy { icon("ArrowBack", false, "m12 19-7-7 7-7", "M19 12H5") }
    val ArrowForward: ImageVector by lazy { icon("ArrowForward", false, "m12 5 7 7-7 7", "M5 12h14") }
    val ArrowBackIos: ImageVector by lazy { icon("ArrowBackIos", false, "m15 18-6-6 6-6") }
    val BookmarkAdd: ImageVector by lazy { icon("BookmarkAdd", false, "M12 7v6", "M15 10H9", "M17 3a2 2 0 0 1 2 2v15a1 1 0 0 1-1.496.868l-4.512-2.578a2 2 0 0 0-1.984 0l-4.512 2.578A1 1 0 0 1 5 20V5a2 2 0 0 1 2-2z") }
    val BookmarkAdded: ImageVector by lazy { icon("BookmarkAdded", false, "M17 3a2 2 0 0 1 2 2v15a1 1 0 0 1-1.496.868l-4.512-2.578a2 2 0 0 0-1.984 0l-4.512 2.578A1 1 0 0 1 5 20V5a2 2 0 0 1 2-2z", "m9 10 2 2 4-4") }
    val Check: ImageVector by lazy { icon("Check", false, "M20 6 9 17l-5-5") }
    val CheckCircle: ImageVector by lazy { icon("CheckCircle", false, "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0Z", "m16 9-5.5 5.5L8 12") }
    val ChevronRight: ImageVector by lazy { icon("ChevronRight", false, "m9 18 6-6-6-6") }
    val Clear: ImageVector by lazy { icon("Clear", false, "M18 6 6 18", "m6 6 12 12") }
    val Close: ImageVector by lazy { icon("Close", false, "M18 6 6 18", "m6 6 12 12") }
    /** Lucide grip-vertical: the handle you drag a row by. */
    val DragHandle: ImageVector by lazy {
        icon(
            "DragHandle", true,
            "M9 5m-1 0a1 1 0 1 0 2 0a1 1 0 1 0 -2 0", "M9 12m-1 0a1 1 0 1 0 2 0a1 1 0 1 0 -2 0", "M9 19m-1 0a1 1 0 1 0 2 0a1 1 0 1 0 -2 0",
            "M15 5m-1 0a1 1 0 1 0 2 0a1 1 0 1 0 -2 0", "M15 12m-1 0a1 1 0 1 0 2 0a1 1 0 1 0 -2 0", "M15 19m-1 0a1 1 0 1 0 2 0a1 1 0 1 0 -2 0",
        )
    }
    val Delete: ImageVector by lazy { icon("Delete", false, "M10 11v6", "M14 11v6", "M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6", "M3 6h18", "M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2") }
    val Edit: ImageVector by lazy { icon("Edit", false, "M21.174 6.812a1 1 0 0 0-3.986-3.987L3.842 16.174a2 2 0 0 0-.5.83l-1.321 4.352a.5.5 0 0 0 .623.622l4.353-1.32a2 2 0 0 0 .83-.497z", "m15 5 4 4") }
    val ExpandLess: ImageVector by lazy { icon("ExpandLess", false, "m18 15-6-6-6 6") }
    val ExpandMore: ImageVector by lazy { icon("ExpandMore", false, "m6 9 6 6 6-6") }
    val FastForward: ImageVector by lazy { icon("FastForward", false, "M12 6a2 2 0 0 1 3.414-1.414l6 6a2 2 0 0 1 0 2.828l-6 6A2 2 0 0 1 12 18z", "M2 6a2 2 0 0 1 3.414-1.414l6 6a2 2 0 0 1 0 2.828l-6 6A2 2 0 0 1 2 18z") }
    val FastRewind: ImageVector by lazy { icon("FastRewind", false, "M12 6a2 2 0 0 0-3.414-1.414l-6 6a2 2 0 0 0 0 2.828l6 6A2 2 0 0 0 12 18z", "M22 6a2 2 0 0 0-3.414-1.414l-6 6a2 2 0 0 0 0 2.828l6 6A2 2 0 0 0 22 18z") }
    val Home: ImageVector by lazy { icon("Home", false, "M15 21v-8a1 1 0 0 0-1-1h-4a1 1 0 0 0-1 1v8", "M3 10a2 2 0 0 1 .709-1.528l7-6a2 2 0 0 1 2.582 0l7 6A2 2 0 0 1 21 10v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z") }
    val Moon: ImageVector by lazy { icon("Moon", false, "M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z") }
    val Keyboard: ImageVector by lazy { icon("Keyboard", false, "M10 8h.01", "M12 12h.01", "M14 8h.01", "M16 12h.01", "M18 8h.01", "M6 8h.01", "M7 16h10", "M8 12h.01", "M4 4h16a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2Z") }
    val Menu: ImageVector by lazy { icon("Menu", false, "M4 12h16", "M4 18h16", "M4 6h16") }
    val Asterisk: ImageVector by lazy { icon("Asterisk", false, "M12 6v12", "M17.196 9 6.804 15", "m6.804 9 10.392 6") }
    val Shuffle: ImageVector by lazy { icon("Shuffle", false, "m18 14 4 4-4 4", "m18 2 4 4-4 4", "M2 18h1.973a4 4 0 0 0 3.3-1.7l5.454-8.6a4 4 0 0 1 3.3-1.7H22", "M2 6h1.972a4 4 0 0 1 3.6 2.2", "M22 18h-6.041a4 4 0 0 1-3.3-1.8l-.359-.45") }
    val Replay: ImageVector by lazy { icon("Replay", false, "M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8", "M3 3v5h5") }
    /** A die showing five: pick something for me. */
    val Dice: ImageVector by lazy { icon("Dice", false, "M7 3h10a4 4 0 0 1 4 4v10a4 4 0 0 1-4 4H7a4 4 0 0 1-4-4V7a4 4 0 0 1 4-4Z", "M8.3 8.3h.01", "M15.7 8.3h.01", "M12 12h.01", "M8.3 15.7h.01", "M15.7 15.7h.01") }
    val Info: ImageVector by lazy { icon("Info", false, "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0Z", "M12 16v-4", "M12 8h.01") }
    val Input: ImageVector by lazy { icon("Input", false, "m10 17 5-5-5-5", "M15 12H3", "M15 3h4a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-4") }
    val KeyboardArrowDown: ImageVector by lazy { icon("KeyboardArrowDown", false, "m6 9 6 6 6-6") }
    val KeyboardArrowLeft: ImageVector by lazy { icon("KeyboardArrowLeft", false, "m15 18-6-6 6-6") }
    val KeyboardArrowRight: ImageVector by lazy { icon("KeyboardArrowRight", false, "m9 18 6-6-6-6") }
    val KeyboardArrowUp: ImageVector by lazy { icon("KeyboardArrowUp", false, "m18 15-6-6-6 6") }
    val Mic: ImageVector by lazy { icon("Mic", false, "M12 19v3", "M19 10v2a7 7 0 0 1-14 0v-2", "M12 2h0a3 3 0 0 1 3 3v7a3 3 0 0 1 -3 3h-0a3 3 0 0 1 -3 -3v-7a3 3 0 0 1 3 -3Z") }
    val Movie: ImageVector by lazy { icon("Movie", false, "m12.296 3.464 3.02 3.956", "M20.2 6 3 11l-.9-2.4c-.3-1.1.3-2.2 1.3-2.5l13.5-4c1.1-.3 2.2.3 2.5 1.3z", "M3 11h18v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z", "m6.18 5.276 3.1 3.899") }
    /** Two reels and a lens: in theaters. */
    val Projector: ImageVector by lazy { icon("Projector", false, "M3.5 6.5a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0 -7 0Z", "M11.5 6.5a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0 -7 0Z", "M5 11.5h9a2 2 0 0 1 2 2v5a2 2 0 0 1 -2 2h-9a2 2 0 0 1 -2 -2v-5a2 2 0 0 1 2 -2Z", "m16 15 5-2.5v7L16 17") }
    val Pause: ImageVector by lazy { icon("Pause", true, "M15 3h3a1 1 0 0 1 1 1v16a1 1 0 0 1 -1 1h-3a1 1 0 0 1 -1 -1v-16a1 1 0 0 1 1 -1Z", "M6 3h3a1 1 0 0 1 1 1v16a1 1 0 0 1 -1 1h-3a1 1 0 0 1 -1 -1v-16a1 1 0 0 1 1 -1Z") }
    val SkipNext: ImageVector by lazy { icon("SkipNext", true, "M6 5.5a1 1 0 0 1 1.55-.83l9.4 6.5a1 1 0 0 1 0 1.66l-9.4 6.5A1 1 0 0 1 6 18.5z", "M20 5v14") }
    val SkipPrevious: ImageVector by lazy { icon("SkipPrevious", true, "M18 5.5a1 1 0 0 0-1.55-.83l-9.4 6.5a1 1 0 0 0 0 1.66l9.4 6.5A1 1 0 0 0 18 18.5z", "M4 5v14") }
    val MusicNote: ImageVector by lazy { icon("MusicNote", false, "M9 18V5l12-2v13", "M3 18a3 3 0 1 0 6 0a3 3 0 1 0 -6 0Z", "M15 16a3 3 0 1 0 6 0a3 3 0 1 0 -6 0Z") }
    val PlayArrow: ImageVector by lazy { icon("PlayArrow", true, "M5 5a2 2 0 0 1 3.008-1.728l11.997 6.998a2 2 0 0 1 .003 3.458l-12 7A2 2 0 0 1 5 19z") }
    val PowerSettingsNew: ImageVector by lazy { icon("PowerSettingsNew", false, "M12 2v10", "M18.4 6.6a9 9 0 1 1-12.77.04") }
    val RadioButtonUnchecked: ImageVector by lazy { icon("RadioButtonUnchecked", false, "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0Z") }
    val Refresh: ImageVector by lazy { icon("Refresh", false, "M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8", "M21 3v5h-5", "M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16", "M8 16H3v5") }
    val Remove: ImageVector by lazy { icon("Remove", false, "M5 12h14") }
    val Schedule: ImageVector by lazy { icon("Schedule", false, "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0Z", "M12 6v6l4 2") }
    val Search: ImageVector by lazy { icon("Search", false, "m21 21-4.34-4.34", "M3 11a8 8 0 1 0 16 0a8 8 0 1 0 -16 0Z") }
    val Settings: ImageVector by lazy { icon("Settings", false, "M9.671 4.136a2.34 2.34 0 0 1 4.659 0 2.34 2.34 0 0 0 3.319 1.915 2.34 2.34 0 0 1 2.33 4.033 2.34 2.34 0 0 0 0 3.831 2.34 2.34 0 0 1-2.33 4.033 2.34 2.34 0 0 0-3.319 1.915 2.34 2.34 0 0 1-4.659 0 2.34 2.34 0 0 0-3.32-1.915 2.34 2.34 0 0 1-2.33-4.033 2.34 2.34 0 0 0 0-3.831A2.34 2.34 0 0 1 6.35 6.051a2.34 2.34 0 0 0 3.319-1.915", "M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0Z") }
    val Sort: ImageVector by lazy { icon("Sort", false, "m3 16 4 4 4-4", "M7 20V4", "M11 4h10", "M11 8h7", "M11 12h4") }
    val Speaker: ImageVector by lazy { icon("Speaker", false, "M6 2h12a2 2 0 0 1 2 2v16a2 2 0 0 1 -2 2h-12a2 2 0 0 1 -2 -2v-16a2 2 0 0 1 2 -2Z", "M12 6h.01", "M8 14a4 4 0 1 0 8 0a4 4 0 1 0 -8 0Z", "M12 14h.01") }
    val Tune: ImageVector by lazy { icon("Tune", false, "M10 5H3", "M12 19H3", "M14 3v4", "M16 17v4", "M21 12h-9", "M21 19h-5", "M21 5h-7", "M8 10v4", "M8 12H3") }
    val Tv: ImageVector by lazy { icon("Tv", false, "M7 21h10", "M4 3h16a2 2 0 0 1 2 2v10a2 2 0 0 1 -2 2h-16a2 2 0 0 1 -2 -2v-10a2 2 0 0 1 2 -2Z") }
    val VolumeDown: ImageVector by lazy { icon("VolumeDown", false, "M11 4.702a.705.705 0 0 0-1.203-.498L6.413 7.587A1.4 1.4 0 0 1 5.416 8H3a1 1 0 0 0-1 1v6a1 1 0 0 0 1 1h2.416a1.4 1.4 0 0 1 .997.413l3.383 3.384A.705.705 0 0 0 11 19.298z", "M16 9a5 5 0 0 1 0 6") }
    val VolumeOff: ImageVector by lazy { icon("VolumeOff", false, "M11 4.702a.7.7 0 0 0-1.203-.498L6.413 7.587A1.4 1.4 0 0 1 5.416 8H3a1 1 0 0 0-1 1v6a1 1 0 0 0 1 1h2.416a1.4 1.4 0 0 1 .997.413l3.383 3.384A.7.7 0 0 0 11 19.298z", "m16.5 14.5 5-5", "m16.5 9.5 5 5") }
    val VolumeUp: ImageVector by lazy { icon("VolumeUp", false, "M11 4.702a.705.705 0 0 0-1.203-.498L6.413 7.587A1.4 1.4 0 0 1 5.416 8H3a1 1 0 0 0-1 1v6a1 1 0 0 0 1 1h2.416a1.4 1.4 0 0 1 .997.413l3.383 3.384A.705.705 0 0 0 11 19.298z", "M16 9a5 5 0 0 1 0 6", "M19.364 18.364a9 9 0 0 0 0-12.728") }
    val StreamBox: ImageVector by lazy { icon("StreamBox", false, "M5 8.5h14a2.5 2.5 0 0 1 2.5 2.5v3a2.5 2.5 0 0 1-2.5 2.5H5A2.5 2.5 0 0 1 2.5 14v-3A2.5 2.5 0 0 1 5 8.5Z", "M17 12.5h.01") }
    val Stick: ImageVector by lazy { icon("Stick", false, "M9.5 2.5h5a1 1 0 0 1 1 1v13a4 4 0 0 1-4 4h-.0a3.5 3.5 0 0 1-3-3.5V3.5a1 1 0 0 1 1-1Z", "M12 6.5h.01") }
    val SettingsRemote: ImageVector by lazy { icon("SettingsRemote", false, "M10 2.5h4a3 3 0 0 1 3 3v13a3 3 0 0 1-3 3h-4a3 3 0 0 1-3-3v-13a3 3 0 0 1 3-3Z", "M9.8 8.5a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0-4.4 0Z", "M10.5 14.5h3", "M10.5 17.5h3") }
    val VideoLibrary: ImageVector by lazy { icon("VideoLibrary", false, "M6 3h12", "M4 6.5h16", "M6 10h12a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2v-7a2 2 0 0 1 2-2Z", "M10.5 13.2v4.6l3.8-2.3Z") }
    /** Two arrows, one each way: move what's playing to another room. */
    val Move: ImageVector by lazy { icon("Move", false, "m16 3 4 4-4 4", "M20 7H4", "m8 21-4-4 4-4", "M4 17h16") }
    val Replay10: ImageVector by lazy { icon("Replay10", false, "M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8", "M3 3v5h5", "M8.8 10.2l1.4-.9v6", "M12.6 12.3a1.6 2.9 0 1 0 3.2 0a1.6 2.9 0 1 0-3.2 0Z") }
    val Forward10: ImageVector by lazy { icon("Forward10", false, "M21 12a9 9 0 1 1-9-9c2.52 0 4.93 1 6.74 2.74L21 8", "M21 3v5h-5", "M8.2 10.2l1.4-.9v6", "M12 12.3a1.6 2.9 0 1 0 3.2 0a1.6 2.9 0 1 0-3.2 0Z") }
}
