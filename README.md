# TV Remote

Android remote for an Apple TV, a Samsung TV (S95F, Tizen) and a Sonos soundbar, all over the home network.

- **Apple TV**: remote buttons, swipe pad, power, open apps, open shows by link (Companion protocol, paired once with a PIN).
- **Samsung TV**: power on/off, switch HDMI inputs, turn on straight to an input, TV menu keys.
- **Fire TV Stick / Cube**: remote buttons, play/pause and skipping, typing, opening apps, playing shows and movies,
  Now Playing, and the TV's power and volume through the Fire TV over HDMI-CEC (network ADB, approved once on the TV).
- **Sonos**: volume and mute (phone volume buttons work too while the app is open), and the music it plays on its own (Spotify, AirPlay, radio): the song and cover on the touchpad while the TV is off, with pause, next and previous.
- **Watch**: search a title across your services and play it on the Apple TV, or open any streaming app.
- **Always there**: a remote in the notification shade, plus Quick Settings tiles for the remote and for power.
  Connections live in a background service and reconnect on their own.

## Install

Each push to `main` builds an APK and attaches it to the [`latest` release](../../releases/tag/latest).
Open that page on the phone (signed in to GitHub), download `tv-remote.apk` and allow installing from your browser.
Updates install over the old version and keep all pairings.

## First-time setup (in the app's Settings tab)

1. **Apple TV**: tap *Find & pair*, pick the Apple TV, type the 4-digit code shown on the TV.
2. **Samsung TV**: tap *Find TV* (or type its IP), then press *Allow* on the TV.
   For direct power-on and input switching, turn on TV *Settings > All Settings > Connection > Network > Expert Settings > IP Remote*
   and tap *Pair IP Control*. Also make sure *Power On with Mobile* is on in the same Expert Settings.
   Pick which HDMI input the Apple TV uses.
3. **Sonos**: tap *Find Sonos* and pick the soundbar.
4. **Search**: paste a free Streaming Availability API key (movieofthenight.com or RapidAPI).

### Fire TV

Settings > Rooms > a room > Add a device > Fire TV Stick walks through it: unlock Developer options
(Settings > My Fire TV > About, press Select 7 times on the device name), turn on ADB debugging, pick the Fire TV,
tick "Always allow" and OK on the TV, turn on HDMI-CEC at both ends, then test power and volume. If the TV doesn't
take volume over CEC, the room remembers that and says to use the TV's remote. Amazon's Vega OS models
(Fire TV Stick 4K Select) have no ADB debugging and can't be controlled.

## Layout

- `core/`: plain Kotlin protocol code with unit tests (`./gradlew :core:test`). No Android SDK needed.
  - `atv/`: Apple TV Companion protocol (OPACK, TLV8, SRP pairing, ChaCha20 transport), ported from [pyatv](https://github.com/postlund/pyatv).
  - `samsung/`: remote WebSocket (port 8002), IP Control JSON-RPC (port 1516), Wake-on-LAN.
  - `sonos/`: UPnP volume control and what's playing (port 1400).
  - `adb/`, `firetv/`: network ADB client (RSA sign-in, shell streams) and Fire TV commands; `FakeFireTvTest` runs it against a pretend adbd.
  - `search/`: Streaming Availability API client and service → Apple TV app mapping.
- `app/`: Android app (Compose UI, foreground service, notification remote, Quick Settings tiles).

### Testing the Apple TV protocol without an Apple TV

`FakeAppleTvIntegrationTest` pairs with and controls pyatv's fake Apple TV:

```sh
pip install pyatv "srptools<2"
python scripts/fake_atv.py /path/to/pyatv-source   # prints PORT <n>
FAKE_ATV_PORT=<port> ./gradlew :core:test --tests '*FakeAppleTv*'
```

## Known limits

- Opening a specific show relies on the streaming app accepting the link on tvOS. Most open the title page; a few
  only open the app, in which case the app tells you and you pick the title there.
- Direct HDMI switching over IP Control depends on the TV firmware; if it's refused the app sends the HDMI remote key instead.
