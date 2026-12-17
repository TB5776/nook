# Nook

A free and open-source voice assistant and smart display for Android. Just say "Hey Nook".

This whole thing began as a replacement for Alexa on the Echo Show 8. Newer Fire OS updates blocked it though... so now Nook runs on
Android 9 or later phones and tablets, best on a stand. It's tested on a Galaxy S10+ and Android 11 emulators. It should work on
1st gen Echo Show 5 and 8 devices already running LineageOS.

Here's what it does: clock faces (with your own photos), a wake word and dictation, local commands that work offline,
it hands off to Gemini for everything else, control of whatever music app is playing plus internet radio, Google Home and Nest devices
including live doorbell video, alarms and a night mode, a web app for your phone, and updates that install themselves. Pretty cool, right?

**To install it**, download `Nook.apk` from the [latest release](https://github.com/TB5776/nook/releases/latest). It updates itself whenever a new version is out.

## Setting it up

On the device, swipe down and tap **Open settings** to add your own Gemini key and your town. Nook asks for the permissions it
needs as you go. To make it the digital assistant, so it starts with the device and can listen while other apps are open, pick it
in Android's settings under Default apps → Digital assistant app.

## Using it

| Do this | To |
| --- | --- |
| Say "Hey Nook", tap anywhere on the clock screen, or use the assistant button on your phone (if set as default assistant in Android) | Talk |
| Keep talking after a reply | Carry on the conversation. "That's all" ends the convo |
| Long press the clock | Change and customise your clock face. |
| Swipe down | Brings up the quick settings menu which has music, alarms and timers, calendar, brightness, volume and light or dark mode button |
| Say "Hey Nook" and watch the corner | The little robot in the bottom corner grows, waves, listens, thinks, talks, and looks pleased (or sorry) with how it went. It sleeps at night |
| Swipe in from the right | Your smart home, pulled from your Google Home (home assistant coming soon!). Open a light for a brightness dial and colours, or the heating for a thermostat dial |
| Swipe up | The launcher, shows your audio and video apps as well as any other apps you want to add |
| Tap the island at the top | Open up a song or timer, with controls |
| Tap the chosen Lyrics or Up next button in the player | Self-explanatory... |
| Swipe the island up | Get rid of it. Over other apps hidden until you're next in Nook on the clock screen |
| Long press the top of the screen | Mute or unmute the mic |

A timer fills the screen when it's set, with buttons to pause and cancel it, and again when it finishes, over whatever
app is open. You can use voice commands like "Pause the pasta timer" and "resume the timer".

Alarms, timers, reminders, music, radio, volume, time, date, weather, opening apps, "stop" commands are all done on device, so it's private.
"Turn off the kitchen lights", "set the heating to twenty", "make the lamp blue" and "is the fan on" control your home
through Google Home. Locks, garage doors and burglar alarms aren't currently controllable in Nook and won't show up.

### Cameras and doorbells

"Show me the garden camera" and "who's at the door" put live video on the screen from a doorbell camera or any other camera.
When somebody rings the doorbell, Nook announces it and shows the camera for two minutes, over other apps if it's turned on in Android. Settings,
then Assistant, can turn that off. Talk lets the other end hear you, and the microphone is only opened for that while it's on.
Nook stops watching when you close the picture or open another app, and after ten minutes regardless.

### Alarms and night

"Wake me up at seven on weekdays", "cancel my swimming alarm" and "what alarms do I have" all work (on device), or swipe down and tap
Alarms and timers. Just saying "seven" means the morning.

- The screen brightens like a sunrise for 20 minutes before a morning alarm, then the sound builds up over a minute.
- "Snooze" and "stop" work by voice or by touch. If the alarm isn't stopped after 30 mins, it'll stop itself
- Stopping a morning alarm, or saying "good morning", shows the weather and today's events.
- At night the clock turns dim and red, with the next alarm underneath. It follows set times, the sunset or how dark the room
  is, and saying "good night" will switch to the night clock at any time.

Alarms come back after a restart and go off even if Nook has been closed. Snooze length, sunrise, volume and night brightness
are in settings, under Alarms and night.

### Music and radio

- "Play Bohemian Rhapsody by Queen", "play some jazz on Spotify". Nook gives the request to a music app, which needs to
  be installed and signed in. Without "on …" it uses your default, picked in settings under Music or by saying
  "set my default music app to Spotify". Spotify's free plan may shuffle instead of playing the exact song.
- For YouTube Music, switch Nook on under Accessibility (settings, Music, "Press play in YouTube Music") so it can press play
  on the top result... this is a YT Music thing
- "Pause", "next song", "what's playing", "show me the lyrics" work with any app that Android shows as playing.
- "Play Capital FM", "play BBC Radio 2", "show me stations near me", then "play the first one". Nook plays these itself.

## Web app

Open **[nook.tb5776.workers.dev](https://nook.tb5776.workers.dev)** on your phone to change your Nooks' settings, send them
photos and leave messages, even if you're outside your home network.

- **Adding Nooks.** Make an account on a phone on the same Wi‑Fi as your Nook, and the Nook asks on its own screen to join.
  Nothing will join without a tap on the Nook itself. Or sign in on the Nook: Settings → Web app.
- **Settings** for the clock, display, night, alarms and doorbell.
- **Photos** can be for every Nook or just one room, and still show without the internet.
- **Music.** Search songs, albums and artists, or type a station, playlist or genre, and play it on one Nook, a room or
  every Nook, with any music app. See what each Nook is playing, and pause, skip or change its volume from your phone.
- **Messages** pop up on the Nooks you pick and can be read out. By voice: "announce dinner's ready in the kitchen",
  "tell the bedroom it's time to get up", or "set a timer for ten minutes in the kitchen".

There's no email yet, so a forgotten password can't be reset; delete the account and make a new one.

## Updates

Nook checks for a new version when it starts and every twelve hours, downloads it over Wi‑Fi, verifies it
and installs it. On Android 12 and newer it can automatically update itself, but on Android 9–11 there's a one-tap confirmation. Allow Nook to
install apps once when it asks. The switch and a **Check now** button are in Settings → Device → Updates, to check updates manually.

## Privacy

The wake word and speech-to-text run on the device, and audio never leaves it unless you press Talk on a camera. If Google's
speech app is installed Nook uses its voices, which sends Google the words Nook says; pick one under "On this device" in
settings to avoid that. Live video comes from Google, and Nook doesn't keep any of it. The text of open-ended questions goes
to Google; on Gemini's free tier Google may use it to improve its products. The names of your smart home devices, and whether
they're on, go along with those questions. Weather and air-quality lookups send your town's location to Open-Meteo. Looking for
nearby stations sends it to radio-browser.info too, and opening the player sends the song's title and artist to lrclib.net.
Seeing what other apps play needs Android's notification access; Nook doesn't read notifications.

With the web app, each Nook keeps a connection to it. The web app stores your email, a hash of your password, your
Nooks' names, models and rooms, the settings listed above, your photos, your last 100 messages and what each Nook is
playing right now. Deleting the account erases all of it. Music searches go through the web app to Apple's iTunes
catalogue, and album covers load from Apple; your account isn't sent with them.

## Credits

Typeface: Variables, a modified version of [Inter](https://rsms.me/inter/), under the [SIL Open Font License](licenses/Variables-OFL.txt).
Wake word: [Vosk](https://alphacephei.com/vosk/) (Apache 2.0). Dictation: [Kroko](https://huggingface.co/Banafo/Kroko-ASR) community model
(CC-BY-SA), run by [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Apache 2.0).
Offline voices: [Piper](https://huggingface.co/rhasspy/piper-voices) models, turned into sounds with the help of
[eSpeak NG](https://github.com/espeak-ng/espeak-ng) (GPL-3). Jenny is from the
[Jenny (Dioco) dataset](https://github.com/dioco-group/jenny-tts-dataset), Alba is CC-BY 4.0 and Northern is CC-BY-SA 4.0.
Live video: [WebRTC](https://webrtc.org/) (BSD 3-Clause), as [built by webrtc-sdk](https://github.com/webrtc-sdk/android).
Weather data by [Open-Meteo.com](https://open-meteo.com/), stations from [Radio Browser](https://www.radio-browser.info/), lyrics from
[LRCLIB](https://lrclib.net/).
Design pass guided by [unslop](https://github.com/heydamir/unslop) by Damir Sokolovsky (CC BY 4.0).
Claude Code (yes yes, eww ai slop but who cares if it's something actually worth using and is good... right?) was used to help build this

## Licence

Nook is free software under the [GNU General Public License, version 3](LICENSE): you can use, change and share it,
as long as what you share stays under the same licence with its source. It has to be, because the offline voices use
eSpeak NG, which is GPL-3. The typeface, models and libraries listed above keep their own licences.

---

## For development

This part is for building Nook yourself. A copy you build is signed with your own key, so it can't update a copy installed
from the releases, or be updated by them. Uninstall one before installing the other.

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

`scripts/simulator.sh` runs it on a simulated Echo Show; `scripts/simulator.sh play` uses one with Google Play.
Debug builds take commands as text: `adb shell "am broadcast -n app.nook/.SayReceiver --es text 'set a timer for five minutes'"`,
and `--ez demo true` gives a made-up smart home (`--ez ring true` rings its doorbell).

**Tests:** `./gradlew :app:testDebugUnitTest`, and `scripts/make-test-audio.sh && ./gradlew :app:connectedDebugAndroidTest`
for the real speech models (clips need macOS). The web app: `cd web && npm test`.

**Releases:** set your repo once in `scripts/release.conf` (copy `scripts/release.conf.example`), then
`scripts/release.sh 0.6.0 "What changed"` bumps the version, builds the APK, writes `dist/latest.json`, commits and pushes
the source to match, and publishes the release with the GitHub CLI. Keep signing with the same key, or installed copies stop
updating.

**Web app:** `cd web && npm run dev` runs it locally; point a debug build at it with
`adb shell "am broadcast -n app.nook/.SayReceiver --es cloud http://10.0.2.2:8787"`. `npx wrangler deploy` puts it live.

**Smart home:** Google's Home APIs SDK (17.12.0) goes in `~/.m2/repository`; without it smart home is switched off. It needs an
Android OAuth client for `app.nook` with the signing key's SHA-1 (`./gradlew :app:signingReport`). Nest cameras and doorbells
use Device Access instead: a project with a Web OAuth client (redirect `http://localhost:8127`) and a Pub/Sub topic, filled in
under Settings → Assistant.

**Code map:** `Microphone` → `SpeechPipeline` (wake word, then `Dictation`) → `Assistant` → `CommandParser` or `Gemini` →
`Speaker` and the screen. `command/` turns sentences into commands, `voice/` is the service, microphone and speech, `music/`
the players, radio and lyrics, `brain/` Gemini (prompt in `res/raw/gemini_prompt.txt`), `data/` settings, alarms, weather,
updates and the web app connection, and `ui/` the screen (add a clock face by implementing `Face` and listing it in `Faces`).
