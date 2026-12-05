# VisionClaude for Android

An Android version of the [VisionClaude](https://github.com/mrdulasolutions/visionclaude) iPhone app. Point the phone's camera at something, talk, and Claude Code on your Mac sees the frame and answers out loud, with all your MCP tools and skills.

The app talks to the same channel server as the iPhone app (`ClaudeVision/channel/server.ts`). Nothing changes on the Mac.

This version uses the phone camera only. Meta Ray-Ban glasses are not supported yet.

## What you need

- The VisionClaude channel running on your Mac (steps 1–3 of the main README): Claude Code started with `--dangerously-load-development-channels "server:visionclaude"`.
- An Android phone on Android 8.0 or newer, on the same Wi-Fi as the Mac.
- To build: JDK 17 or 21 and the Android SDK (platform 34). Android Studio has both.

## Build and install

With Android Studio: open this folder, then Run.

From the command line, with the Android SDK in `local.properties` (`sdk.dir=/path/to/sdk`) and the phone plugged in with USB debugging on:

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)   # or your JDK 17/21 path
./gradlew installRelease
```

The wrapper uses Gradle 8.9, which can't run on Java 23 or newer.

Install the release build on a phone. It is shrunk and optimized with R8 and scrolls smoothly; the debug build (`installDebug`) is several times slower in Compose and stutters. The release build is signed with your local debug key, so it installs without a keystore and replaces a debug install in place.

## Connect

1. On the Mac, open http://localhost:18790. The dashboard shows the Mac's IP address and the channel token.
2. In the app, Settings opens on first launch. Enter the IP address and the token, then tap **Test connection**, then **Connect**.
3. Close Settings. The status pill turns green and says Ready.

If you change the address or the token while connected, the app reconnects with them when you close Settings.

Tap the round button and speak. After a short pause the app sends what you said, with the latest camera frame, to Claude Code. The reply shows on screen and is read aloud, then the app listens again. You can also type, or tap one of the suggested questions that appear when you switch modes.

## How it maps to the iPhone app

| iPhone (Swift) | Android (Kotlin) |
|---|---|
| `ClaudeBridge` | `ChannelClient`: OkHttp WebSocket to `/ws`, `POST /upload` for frames over 100 KB, reconnects 5 times |
| `CameraManager` | `CameraController`: CameraX at 1080p, an upright JPEG every frame interval, ML Kit for QR and barcodes |
| `SpeechManager` (speech to text) | `SpeechController`: Android `SpeechRecognizer` with the same pause-to-send timer |
| `SpeechManager` (voice) | `VoiceOutput`: plays the Mac's ElevenLabs MP3, or calls ElevenLabs from the phone, or uses the phone's text-to-speech |
| `SessionViewModel` | `SessionViewModel` |
| `VisionMode`, `ModeManager` | Same names. The nine built-in modes and their prompts are the same |
| SwiftUI views | Jetpack Compose (`ui/`) |

Messages reach Claude Code with `source="android"` (the iPhone sends `"iphone"`).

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
- **The third button** flips between the back and front cameras, instead of switching to glasses.

## Not done yet

- Meta Ray-Ban glasses, through Meta's Wearables Device Access Toolkit for Android, with the glasses' microphone over Bluetooth.
- Listening in the background.

## Tests

```bash
./gradlew testDebugUnitTest
```

The unit tests check the messages the app sends and reads against what `server.ts` expects: the token on the WebSocket, the JSON message with its base64 frame, the multipart upload, replies with and without audio, a rejected token, and reconnecting.
