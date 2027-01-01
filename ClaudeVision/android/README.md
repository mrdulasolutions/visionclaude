# VisionClaude for Android

An Android version of the [VisionClaude](https://github.com/mrdulasolutions/visionclaude) iPhone app. Point the phone's camera at something, talk, and Claude Code on your Mac sees the frame and answers out loud, with all your MCP tools and skills.

The app talks to the same channel server as the iPhone app (`ClaudeVision/channel/server.ts`). Nothing changes on the Mac.

It can look through the phone's camera or through Ray-Ban Meta glasses.

## What you need

- The VisionClaude channel running on your Mac (steps 1–3 of the main README): Claude Code started with `--dangerously-load-development-channels "server:visionclaude"`.
- An Android phone on Android 10 or newer (Meta's glasses toolkit needs it), on the same Wi-Fi as the Mac.
- To build: JDK 17 or newer and the Android SDK (platform 37). A current Android Studio has both.

## Build and install

With Android Studio: open this folder, then Run.

From the command line, with the Android SDK in `local.properties` (`sdk.dir=/path/to/sdk`) and the phone plugged in with USB debugging on:

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)   # or your JDK 17/21 path
./gradlew installRelease
```

Install the release build on a phone. It is shrunk and optimized with R8 and scrolls smoothly; the debug build (`installDebug`) is several times slower in Compose and stutters. The release build is signed with your local debug key, so it installs without a keystore and replaces a debug install in place.

## Connect

1. On the Mac, open http://localhost:18790. The dashboard shows the Mac's IP address and the channel token.
2. In the app, Settings opens on first launch. Enter the IP address and the token, then tap **Test connection**, then **Connect**.
3. Close Settings. The status pill turns green and says Ready.

If you change the address or the token while connected, the app reconnects with them when you close Settings.

Tap the round button and speak. After a short pause the app sends what you said, with the latest camera frame, to Claude Code. The reply shows on screen and is read aloud, then the app listens again. You can also type, or tap one of the suggested questions that appear when you switch modes.

You can also enter an `https://` address, for example one from `tailscale serve`. The app then connects with encryption, on port 443 unless the address names another, and works away from home.

## Use Ray-Ban Meta glasses

Works with the glasses that Meta's [Device Access Toolkit](https://github.com/facebook/meta-wearables-dat-android) supports, including Ray-Ban Meta Gen 1 and Gen 2.

1. Update the glasses in the Meta AI app.
2. Turn on Developer Mode there: Settings → App Info, tap the version number five times, then switch it on. Since December 9, 2026 Meta asks for a [verified developer account](https://wearables.developer.meta.com/docs/develop/verification/) first.
3. In this app, Settings → **Look through the glasses**, and allow nearby devices.
4. Follow the button: **Open Meta AI** connects the app, then **Ask Meta AI** allows the camera. **Update in Meta AI** appears if the toolkit software on the glasses is too old.

The screen shows the glasses' live view. After opening, the app looks for the glasses for up to 20 seconds before it says they are off or out of reach.

Each question takes one photo with the glasses, scaled to 1568 pixels on the long side, and Claude sees it with `source="rayban"`. If the glasses give no photo, the message says so, so Claude doesn't describe something it wasn't shown. The glasses' light is on while their camera is ready, and the camera stops when you leave the app.

**Talk through the glasses** listens through any connected Bluetooth headset and works without Developer Mode, together with the phone's camera (Android 12 or newer; before that the phone's microphone is used). Replies come from the glasses' speakers whenever they are the phone's sound output.

## How it maps to the iPhone app

| iPhone (Swift) | Android (Kotlin) |
|---|---|
| `ClaudeBridge` | `ChannelClient`: OkHttp WebSocket to `/ws`, `POST /upload` for frames over 100 KB, reconnects 5 times |
| `CameraManager` | `CameraController`: CameraX at 1080p, an upright JPEG every frame interval, ML Kit for QR and barcodes |
| `RayBanManager` | `GlassesCamera`: Meta's toolkit; a small live view, and one full photo per question instead of the latest video frame |
| `SpeechManager` (speech to text) | `SpeechController`: Android `SpeechRecognizer` with the same pause-to-send timer |
| `AudioSessionManager` | `HeadsetMicrophone`: holds the headset only while listening, so replies keep full sound quality |
| `SpeechManager` (voice) | `VoiceOutput`: plays the Mac's ElevenLabs MP3, or calls ElevenLabs from the phone, or uses the phone's text-to-speech |
| `SessionViewModel` | `SessionViewModel` |
| `VisionMode`, `ModeManager` | Same names. The nine built-in modes and their prompts are the same |
| SwiftUI views | Jetpack Compose (`ui/`) |

Messages reach Claude Code with `source="android"` (the iPhone sends `"iphone"`), or `"rayban"` with the glasses on.

## Differences from the iPhone app

- **Speech recognition** comes from the phone's speech service, usually the Google app's. Phones without one can still type. By default it listens in the phone's language; pick another in Settings → Voice → Speech language (the iPhone app listens in US English only). The phone's voice reads replies in that language too, and every message asks Claude to answer in the language you speak. It may beep when it starts listening.
- **Listening stops when the app goes to the background.** Android doesn't let an app keep the microphone in the background without a foreground service.
- **The screen stays on only while you talk** (listening, waiting for Claude, speaking) and for a minute after; then the phone's own screen timeout applies. With the screen off the camera and the microphone stop. The iPhone app keeps the screen on the whole time it's open, which on Android left the camera running nonstop and heated the phone.
- **The camera pauses while Settings is open.** Settings covers the preview, and a running preview can hold the screen at 60 Hz while you scroll.
- **Waiting for Claude ends** when you tap the round button, or on its own after 3 minutes without a reply (the iPhone app stays stuck until a reply comes). A late reply is still shown and spoken.
- **An edited reply** (`edit_message`) replaces the text on screen instead of being spoken again as a new message.
- **A barcode held in view** is reported once, not every 3 seconds.
- **Test connection** also checks the token, not only that the server answers.
- **Gateway mode** (the REST server in `ClaudeVision/server`) isn't included. The iPhone app connects only through the channel too.
- **The third button** flips between the back and front cameras. Glasses are switched on in Settings.

## Not done yet

- Listening in the background, so the phone's screen has to be on while you talk through the glasses.

## Tests

```bash
./gradlew testDebugUnitTest
```

The unit tests check the messages the app sends and reads against what `server.ts` expects: the token on the WebSocket, the JSON message with its base64 frame, the multipart upload, replies with and without audio, a rejected token, and reconnecting.
