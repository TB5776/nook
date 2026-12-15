# Nook

An open-source voice assistant and smart display for Android. Say "Hey Nook".

It began as a replacement for Alexa on the Echo Show 8. Newer Fire OS updates block unlocking that, so Nook now runs on
Android 9 or later phones and tablets, best on a stand. It's tested on a Galaxy S10+ and Android 11 emulators.

What it does: clock faces with your own photos, an on-device wake word and dictation, local commands that work offline,
Gemini for everything else, control of whatever music app is playing plus internet radio, Google Home and Nest devices
including live doorbell video, alarms and a night mode, and updates that install themselves.

**To install it**, download `Nook.apk` from the [latest release](https://github.com/TB5776/nook/releases/latest). It keeps
itself up to date from there.

## Build

Needs JDK 21, the Android SDK (platform 36.1, build tools 36.1.0) and a `local.properties` with `sdk.dir=…`.

```sh
scripts/fetch-models.sh         # speech library and models, about 215 MB, needed once (uses Python 3)
./gradlew :app:assembleRelease
adb install -r -g app/build/outputs/apk/release/app-release.apk
adb shell cmd package set-home-activity app.nook/.MainActivity
adb shell cmd role add-role-holder android.app.role.ASSISTANT app.nook
adb shell appops set app.nook SYSTEM_ALERT_WINDOW allow
adb shell cmd notification allow_listener app.nook/app.nook.music.MusicListener
```

The last three make Nook the digital assistant, so it starts with the device and can listen while other apps are open,
let it show over them, and let it see what they're playing. All can also be set by hand from Nook settings.

A copy you build yourself is signed with your own key, so it can't update a copy installed from the releases, or be
updated by them. Uninstall one before installing the other.

To try it on a Mac, `scripts/simulator.sh` runs it on a simulated Echo Show. `scripts/simulator.sh play` uses one with
Google Play, for installing music apps.

On the device, swipe down and tap **Open settings** to add your own Gemini key and your town.

## Using it

| Do this | To |
| --- | --- |
| Say "Hey Nook", tap the clock, or use the assistant button | Talk |
| Just keep talking after a reply | Carry on the conversation. "That's all" ends it |
| Long press the clock | Change face, clock size and position, and photos |
| Swipe down | Quick settings: music, alarms and timers, calendar, brightness, volume, light or dark, full settings |
| Swipe in from the right | Smart home: every room and device. Tap a card to switch it, or its arrow for brightness, colour and temperature |
| Swipe up | Launcher. Add apps to it in settings |
| Tap the island at the top | Open up a song or timer. Tap it again for the whole screen, or the clock to fold it up |
| Tap the chosen Lyrics or Up next button in the player | Hide it and centre the song |
| Swipe the island up | Fold it away. Over other apps, hides it until you're next home |
| Long press the top of the screen | Mute or unmute the mic |

A timer fills the screen when it's set, with buttons to pause and cancel it, and again when it finishes, over whatever
app is open. "Pause the pasta timer" and "resume the timer" work too.

Handled on the device: alarms, timers, reminders, music, radio, volume, time, date, weather, opening apps, "stop".
"Turn off the kitchen lights", "set the heating to twenty", "make the lamp blue" and "is the fan on" control your home
through Google Home. Swipe in from the right for the same by touch, and to tell Nook which room it's in, so
"the lights" means the ones nearby. Locks, garage doors and burglar alarms are left out on purpose. The names of your devices,
and whether they're on, go to Gemini along with questions it answers.

Google's Home SDK can only be downloaded by signed-in developers, so it isn't included. Without it Nook still builds, with
smart home switched off. To add it:

1. Download the Home APIs SDK for Android (17.12.0) from developers.home.google.com and unzip it into `~/.m2/repository`.
2. In a Google Cloud project, set up the OAuth consent screen and add yourself as a test user.
3. In the same project, make an Android OAuth client for `app.nook` with the SHA-1 of the key you sign with. Nobody else's
   works for your build. `./gradlew :app:signingReport` prints it.
4. Build Nook, swipe in from the right and tap Connect Google Home.

It needs Android 10 and Google Play services. To try the controls without any of that, a debug build has a made-up home:
`adb shell "am broadcast -n app.nook/.SayReceiver --ez demo true"`

### Cameras and doorbells

"Show me the garden camera" and "who's at the door" put live video on the screen, as does tapping a camera on the home page.
When somebody rings, Nook says so and shows them for two minutes, over other apps if it's allowed on top of them. Settings,
under Assistant, can turn that down. Talk lets the other end hear you, and the microphone is only opened for that while it's on.
Nook stops watching when you close the picture or open another app, and after ten minutes regardless.

Google restricts cameras in its Home APIs: for an ordinary Google Cloud project they aren't on the list of devices to
share, so Nook never sees them. Nest cameras and doorbells connect through Device Access instead, which costs $5 once:

1. Make a project at console.nest.google.com/device-access, with a Web OAuth client and a Pub/Sub topic for events.
2. Add `http://localhost:8127` to that client's authorised redirect URIs.
3. In Nook's settings, under Assistant, fill in the project ID, client ID and client secret, then sign in.

Nook adds its own subscription to the topic, to hear the doorbell. Talk isn't available this way, and cameras that only offer
RTSP need moving to the Google Home app first. The made-up home has a working doorbell, pressed with `--ez ring true` in place of `--ez demo true`.

### Alarms and night

"Wake me up at seven on weekdays", "cancel my swimming alarm" and "what alarms do I have" all work, or swipe down and tap
Alarms and timers. A bare "seven" means the morning.

- The screen brightens like a sunrise for 20 minutes before a morning alarm, then the sound builds up over a minute.
- "Snooze" and "stop" work by voice or by touch. An alarm nobody stops gives up after half an hour.
- Stopping a morning alarm, or saying "good morning", shows the weather and today's events. Nook asks before it reads the
  calendars on the device, and never sends them anywhere.
- At night the clock turns dim and red, with the next alarm underneath. It follows set times, the sunset or how dark the room
  is, and "good night" switches to it early.

Alarms come back after a restart and go off even if Nook has been closed. To come up over another app, Nook needs
permission to appear on top of them. Snooze length, sunrise, volume and night brightness are in settings, under Alarms and night.

### Music and radio

- "Play Bohemian Rhapsody by Queen", "play some jazz on Spotify". Nook hands the request to a music app, which needs to
  be installed and signed in. Without "on …" it uses the default streaming service, picked in settings under Music or by
  saying "set my default music app to Spotify". On Automatic that's the first installed of Amazon Music, YouTube Music,
  Spotify and Apple Music. Spotify's free plan may shuffle instead of playing the exact song.
- YouTube Music only shows search results when another app asks for a song, so Nook presses play on the top result, behind
  a "Finding …" screen. This needs Nook switched on under Accessibility (settings, Music, "Press play in YouTube Music"),
  and YouTube Music in English. Amazon Music and Spotify are asked the standard Android way, which is untested with both.
- "Pause", "next song", "what's playing", "show me the lyrics" work with any app that Android shows as playing.
- "Play Capital FM", "play BBC Radio 2", "show me stations near me", then "play the first one". Nook plays these itself.
- The queue only appears for apps that share theirs, and lyrics only follow along when there are timings for a
  recording of the same length.

## How it fits together

`Microphone` → `SpeechPipeline` (wake word, then `Dictation`) → `Assistant` → `CommandParser` or `Gemini` → `Speaker` and the screen.

- `command/` turns sentences into commands. Plain Kotlin, no Android.
- `voice/` is the foreground service, microphone, speech and replies.
- `assist/` is what makes Android treat Nook as an assistant app.
- `music/` follows and controls other players (`Player`), plays the radio, and finds stations and lyrics.
- `brain/` is Gemini and wording. Its prompt is `res/raw/gemini_prompt.txt`; the fuller version it grows into is
  `docs/gemini-prompt-full.md`. `Handoff` lists the tasks Gemini can pass back to the device, which does them and
  words the reply.
- `data/` is settings, alarms, timers and reminders, night mode, weather and installed apps.
- `ui/` is the screen. To add a clock face, implement `Face` and list it in `Faces`.

## Web app

Nook's web app lets you change a Nook's settings, send it photos and leave messages from your phone, at home or away.
Open **[nook.tb5776.workers.dev](https://nook.tb5776.workers.dev)** on your phone and make an account.
It runs as a [Cloudflare Worker](https://developers.cloudflare.com/workers/) (`web/`), with one Durable Object per
account, per Nook, per user and per home connection.

- **Adding Nooks.** Sign in on a phone on the same Wi‑Fi as a Nook and it asks to join, with a card on the Nook's
  screen: nothing joins an account without a tap on the Nook itself. Or sign in on the Nook, in Settings, under Web app.
  "Same Wi‑Fi" means the same public internet address. Phones and Nooks on different kinds of address (IPv4 and
  IPv6) won't find each other, so sign in on the Nook instead.
- **Settings** for the clock, display, night, alarms and doorbell stay in step both ways; the last change wins.
  The Gemini key, Nest sign-in and other secrets never leave the Nook.
- **Photos** can be for every Nook or for one room. Nooks keep copies, so they show without the internet.
- **Messages** pop up on the chosen Nooks and can be read out. By voice: "announce dinner's ready in the kitchen",
  "tell the bedroom it's time to get up", or "set a timer for ten minutes in the kitchen" to have the Nook there do it.

To run it on your own computer: `cd web && npm install && npm run dev`, then point a debug build of Nook at it with
`adb shell "am broadcast -n app.nook/.SayReceiver --es cloud http://10.0.2.2:8787"` (from an emulator). `npm test`
plays a browser and two Nooks against it. `npm run deploy` puts it on your own Cloudflare account; set
`Cloud.DEFAULT_SERVER` to its address before building Nook.

Passwords are stored only as salted PBKDF2 hashes, and sign-in pauses after repeated wrong passwords. There's no
email yet, so a forgotten password can't be reset; delete the account and make a new one.

## Updates

Nook keeps itself up to date from GitHub Releases, so nobody has to reinstall by hand (`data/Updater.kt`). Each release
carries two files — the app (`Nook.apk`) and a one-line `latest.json` giving its version and checksum — and GitHub always
points the newest release's files at the same address. Nook checks on start and every twelve hours, downloads over Wi-Fi,
verifies the checksum and that the new file is signed with the same key as the running copy, then installs it. On Android
12 and newer this happens with no tap; on Android 9–11 Android shows a one-tap confirmation. Each device must allow Nook to
install apps once, and the switch and a "Check now" button live in Settings → Device → Updates.

To cut a release, set your repo once in `scripts/release.conf` (copy `scripts/release.conf.example`), then:

```sh
scripts/release.sh 0.2.0 "What changed"
```

That bumps the version, builds the release APK, writes `dist/latest.json`, and — if the GitHub CLI (`gh`) is installed and
signed in — publishes the release. Without `gh` it prints the two files to upload by hand. The first updater-capable build
has to be sideloaded once; everything after it updates itself. Builds are signed with the local debug key, so switch to a
real key before sharing them widely (same key across releases, or self-update stops working).

## Privacy

The wake word and speech-to-text run on the device, and audio never leaves it unless you press Talk on a camera. If Google's
speech app is installed Nook uses its voices, which sends Google the words Nook says; pick one under "On this device" in
settings to avoid that. Live video comes from Google, and Nook doesn't keep any of it. The text of open-ended questions goes
to Google; on Gemini's free tier Google may use it to improve its products. Weather and air-quality lookups send
your town's location to Open-Meteo. Looking for nearby stations sends it to radio-browser.info too, and opening the player sends the
song's title and artist to lrclib.net. Seeing what other apps play needs Android's notification access; Nook doesn't
read notifications.

With the web app, each Nook keeps a connection to it. The web app stores your email, a hash of your password, your
Nooks' names, models and rooms, the settings listed above, your photos and your last 100 messages. Deleting the
account erases all of it.

## Test

```sh
./gradlew :app:testDebugUnitTest
scripts/make-test-audio.sh && ./gradlew :app:connectedDebugAndroidTest   # real speech models; clips need macOS
```

Debug builds can be given commands as text:

```sh
adb shell "am broadcast -n app.nook/.SayReceiver --es text 'set a timer for five minutes'"
```

## Credits

Typeface: Variables, a modified version of Inter, under the [SIL Open Font License](licenses/Variables-OFL.txt).
Wake word: [Vosk](https://alphacephei.com/vosk/). Dictation: [Kroko](https://huggingface.co/Banafo/Kroko-ASR) community model
(CC-BY-SA), run by [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Apache 2.0).
Voices: [Piper](https://huggingface.co/rhasspy/piper-voices) models. Jenny is from the
[Jenny (Dioco) dataset](https://github.com/dioco-group/jenny-tts-dataset), Alba is CC-BY 4.0 and Northern is CC-BY-SA 4.0.
Weather data by [Open-Meteo.com](https://open-meteo.com/), stations from [Radio Browser](https://www.radio-browser.info/), lyrics from
[LRCLIB](https://lrclib.net/).

Live video: [WebRTC](https://webrtc.org/) (BSD 3-Clause), as [built by webrtc-sdk](https://github.com/webrtc-sdk/android).

The voices on the device use eSpeak NG, which is GPL-3 and built into the speech library. Anyone distributing Nook with it has to
release the whole app under GPL-3.

## Licence

Nook is free software under the [GNU General Public License, version 3](LICENSE). The typeface, models and voices keep
their own licences, listed above.
