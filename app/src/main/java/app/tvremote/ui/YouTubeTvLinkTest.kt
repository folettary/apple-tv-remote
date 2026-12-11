package app.tvremote.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvremote.core.firetv.FireTv
import app.tvremote.devices.DeviceHub
import kotlinx.coroutines.launch

/*
 * TEST BUILD ONLY (draft PR, never merged). Sends a YouTube TV link to each device in the
 * current room in every form we know, so a real try settles which devices open a show page,
 * a live channel or a recording. The log says what was sent; what the TV did, you tell Claude.
 */

private const val YTTV_ROKU = "195316"
private const val YTTV_PHONE = "com.google.android.apps.youtube.unplugged"

/** https://tv.youtube.com/watch/abc -> youtubetv://watch/abc, the custom-scheme form some apps take. */
internal fun yttvSchemeLink(url: String): String {
    val rest = url.trim().substringAfter("tv.youtube.com", "").trimStart('/')
    return "youtubetv://$rest"
}

/** The id in a YouTube TV link: the last path part (watch/<id>, browse/<id>), for Roku's contentId. */
internal fun yttvId(url: String): String? =
    runCatching { Uri.parse(url.trim()).pathSegments.lastOrNull { it.isNotBlank() } }.getOrNull()

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun YouTubeTvLinkTest(hub: DeviceHub, onBack: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val activeId by hub.activeTvId.collectAsState()
    val devices = hub.devicesIn(activeId)
    var link by rememberSaveable { mutableStateOf("https://tv.youtube.com") }
    val log = remember { mutableStateListOf<String>() }

    fun note(line: String) {
        val t = java.text.SimpleDateFormat("h:mm:ss", java.util.Locale.US).format(java.util.Date())
        log.add(0, "$t  $line")
    }
    fun attempt(label: String, block: suspend () -> String?) {
        val sent = link.trim()
        scope.launch {
            note("$label  <- $sent")
            val r = runCatching { block() }
            note("$label: " + r.fold({ it ?: "sent" }, { "failed: ${it.message}" }))
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.padding(top = 10.dp)) {
            AppButton("Back", style = ButtonStyle.Quiet, small = true, icon = Icons.AutoMirrored.Rounded.ArrowBack, onClick = onBack)
        }
        Text("YouTube TV link test", style = MaterialTheme.typography.headlineMedium, fontSize = 26.sp)
        Text(
            "Test build only. On your phone, open tv.youtube.com in the browser (desktop site works best). " +
                "Open SNL's show page, a live channel (NBC) and a recording in your Library, and copy each address. " +
                "Paste one here, try each button below, and note what the TV did: opened the show page, the channel, " +
                "the recording, only the app, or nothing. Then tap Copy log and send it with your notes.",
            style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
        )

        Text("ROOM", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            hub.allTvs().forEach { (id, name) ->
                AppButton(name, small = true, style = if (id == activeId) ButtonStyle.Primary else ButtonStyle.Secondary) { hub.switchTo(id) }
            }
        }
        Text(
            "Devices here: " + devices.joinToString(", ").ifEmpty { "none" } + ". Make sure this room's TV is on.",
            style = MaterialTheme.typography.bodySmall, color = Palette.TextDim,
        )

        Text("LINK", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim)
        OutlinedTextField(link, { link = it }, Modifier.fillMaxWidth(), singleLine = false, label = { Text("YouTube TV address") })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton("Paste", small = true, style = ButtonStyle.Secondary) {
                val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                clip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { link = it }
            }
            // Guesses at YouTube TV's own pages, for a quick try without copying anything.
            listOf(
                "App" to "https://tv.youtube.com",
                "Library" to "https://tv.youtube.com/library",
                "Live" to "https://tv.youtube.com/live",
                "Search SNL" to "https://tv.youtube.com/search?q=saturday%20night%20live",
            ).forEach { (label, url) -> AppButton(label, small = true, style = ButtonStyle.Quiet) { link = url } }
        }

        if ("appletv" in devices) Section("Apple TV") {
            AppButton("Open link", small = true) { attempt("Apple TV link") { hub.appleTv.withClient { it.openUrl(link.trim()) }; null } }
            AppButton("As youtubetv://", small = true, style = ButtonStyle.Secondary) {
                attempt("Apple TV scheme") { val u = yttvSchemeLink(link); hub.appleTv.withClient { it.openUrl(u) }; "sent $u" }
            }
        }

        if ("googletv" in devices) Section("Google TV") {
            AppButton("Open link", small = true) { attempt("Google TV link") { hub.googleTv.openLink(link.trim()); null } }
            AppButton("As youtubetv://", small = true, style = ButtonStyle.Secondary) {
                attempt("Google TV scheme") { val u = yttvSchemeLink(link); hub.googleTv.openLink(u); "sent $u" }
            }
        }

        if ("firetv" in devices) Section("Fire TV") {
            AppButton("Open link", small = true) {
                attempt("Fire TV link") {
                    val pkgs = hub.fireTv.packagesFor("youtubetv")
                    if (pkgs.isEmpty()) return@attempt "YouTube TV isn't installed"
                    pkgs.map { pkg -> "$pkg came to front: ${hub.fireTv.openLink(link.trim(), pkg)}" }.joinToString("; ")
                }
            }
            AppButton("As youtubetv://", small = true, style = ButtonStyle.Secondary) {
                attempt("Fire TV scheme") {
                    val u = yttvSchemeLink(link)
                    val pkg = hub.fireTv.packageFor("youtubetv") ?: return@attempt "YouTube TV isn't installed"
                    "$u in $pkg came to front: ${hub.fireTv.openLink(u, pkg)}"
                }
            }
            AppButton("What links the app takes", small = true, style = ButtonStyle.Quiet) {
                attempt("Fire TV app filters") {
                    hub.fireTv.packagesFor("youtubetv").map { pkg ->
                        val which = hub.fireTv.shell(FireTv.resolveViewCommand(link.trim(), pkg)).trim()
                        val filters = hub.fireTv.shell(
                            "dumpsys package $pkg | grep -E 'Action:|Category:|Scheme:|Authority:|Path:|PathPrefix|PathPattern' | sort | uniq -c",
                            timeoutMs = 20_000,
                        ).trim()
                        "$pkg\nScreen for this link: $which\n$filters".take(6000)
                    }.joinToString("\n\n").ifEmpty { "YouTube TV isn't installed" }
                }
            }
        }

        if ("roku" in devices) Section("Roku") {
            AppButton("Open app", small = true, style = ButtonStyle.Secondary) { attempt("Roku app") { hub.roku.launch(YTTV_ROKU); null } }
            listOf("series", "episode", "movie", "live").forEach { type ->
                AppButton("Id as $type", small = true) {
                    attempt("Roku $type") {
                        val id = yttvId(link) ?: return@attempt "no id in that link"
                        hub.roku.launch(YTTV_ROKU, id, type); "contentId=$id mediaType=$type"
                    }
                }
            }
        }

        Section("This phone") {
            AppButton("Open link", small = true) {
                attempt("Phone link") {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link.trim())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); null
                }
            }
            AppButton("In YouTube TV app", small = true, style = ButtonStyle.Secondary) {
                attempt("Phone app") {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(link.trim())).setPackage(YTTV_PHONE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    ); null
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("LOG", style = MaterialTheme.typography.labelMedium, color = Palette.TextDim, modifier = Modifier.weight(1f).padding(top = 10.dp))
            AppButton("Copy log", small = true, style = ButtonStyle.Secondary) {
                context.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("YouTube TV link test", log.reversed().joinToString("\n")))
            }
            AppButton("Clear", small = true, style = ButtonStyle.Quiet) { log.clear() }
        }
        SelectionContainer {
            Text(
                log.joinToString("\n").ifEmpty { "Nothing sent yet." },
                fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Palette.Text,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.Surface).padding(12.dp),
            )
        }
        Spacer(Modifier.height(28.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Section(title: String, buttons: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Palette.Surface).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
    }
}
