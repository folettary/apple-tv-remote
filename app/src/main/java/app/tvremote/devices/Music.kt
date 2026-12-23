package app.tvremote.devices

import app.tvremote.core.sonos.SonosMusic

/**
 * The music in the same shape as anything else that's on, for the places that show what's on:
 * the house, the round button, the bar and the notification. The song's cover is its picture,
 * the artist its second line and "Spotify" its app.
 */
internal fun SonosMusic.asPlaying(): DeviceHub.NowPlaying = DeviceHub.NowPlaying(
    device = DeviceHub.MUSIC_DEVICE, paused = paused, app = source, positionMs = positionMs, durationMs = durationMs,
    positionAtMs = atMs, title = title, subtitle = artist, artworkUrl = artUrl,
)
