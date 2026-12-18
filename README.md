# Simple Record

Call recording on Android without root. Records both sides of the call, transcribes it on the phone and keeps everything on your devices: recordings, transcripts and numbers never go to the cloud.

## What it does

- **Records every call automatically, both sides.** Recording starts about half a second after the call connects.
- **Messenger calls (Android 14 and newer, experimental).** WhatsApp and Telegram calls are noticed by the audio mode and recorded as stereo: your microphone on the left, the other side on the right. The app warns when only one side is heard.
- **Takes in the dialer's own recordings.** On phones whose dialer records calls itself (Samsung, Honor, Xiaomi, BCR), pick the folder once: new recordings are converted, named by time and number and transcribed like the app's own. The originals are left alone.
- **Tells the truth about recording.** If a call is not being recorded, or the system hands over only silence, the app says so right away. Interrupted captures continue into a new part, a crash leaves a recoverable file, empty files are never kept.
- **Transcribes on the phone.** Speech recognition runs offline (GigaAM v3 with punctuation via sherpa-onnx): about 4 seconds of work per minute of call on a Snapdragon 8 Elite. Tap a word to play from there; search calls by what was said.
- **Voice notes with live text.** A dictaphone with pause and marks; the text appears as you speak, recognised on the phone with no monthly limit and no network.
- **A player made for conversations.** Skip silence, play at up to 2x, jump 5 seconds, find a word inside a call, see marks on the waveform.
- **After the call.** A card with who called and the first words, dates from the conversation ("до восьми вечера", "в пятницу") with a calendar reminder, marks for important calls.
- **Less noise.** Calls that look like robocalls or ads are hidden and removed after a week; short calls from unknown numbers can be skipped altogether. A call with a contact is never treated as spam.
- **Your own Mac as a second home for recordings.** Pair once with a 6-digit code; recordings are sent over home Wi-Fi after each call and when you get home. Local network addresses only.
- Filters by period, month, direction, starred, interrupted and spam; call statistics.

## How it works

Android hands call audio only to the system and to the `shell` user. Simple Record contains a small ADB client: once paired with the phone's own wireless debugging, it starts a helper process as `shell`, which records the `voice-call` audio source itself, with code ported from [scrcpy](https://github.com/Genymobile/scrcpy); scrcpy-server stays available as the other capture method in the settings. The helper keeps running on its own, survives app restarts and turns wireless debugging back on in known networks when Android switches it off.

Which phones work is up to their firmware. The helper's status screen shows a compatibility report you can copy into a bug report, without numbers or network names.

## Requirements

- Android 11 or newer; messenger calls need Android 14. Tested on OnePlus 15R (OxygenOS 16, Android 16): cellular calls with both capture methods, WhatsApp calls with the own one; other phones are not checked yet. Whether call audio is available depends on the phone's firmware.
- Wireless debugging paired once (the app walks you through it).
- Wi-Fi to start the helper again after a phone restart; recording itself works without Wi-Fi.
- For transcription: about 460 MB on the phone for the speech models (a 340 MB download on request).

## What goes over the network

Recordings, transcripts, contacts and the call log stay on the phone unless you pair a Mac. The app has no analytics, no crash reporting and no account. Exactly these connections exist:

- **The phone's own wireless debugging.** The built-in ADB client talks to the phone it runs on (`127.0.0.1`) to pair once and to start the helper. While pairing, it also looks the pairing service up by mDNS in the local network; nothing else leaves the phone.
- **Speech models, only when you ask.** The settings download the GigaAM v3 speech models (about 340 MB) and, if you turn on the voice check, the ERes2Net voice model (about 40 MB). They come from the [sherpa-onnx releases](https://github.com/k2-fsa/sherpa-onnx/releases) on GitHub; if GitHub cannot be reached or gives a wrong file, the same files are tried from the author's copy at `https://timcode.ru/dl/simple-record/models/`. Every file is checked against a SHA-256 hash written in the code, a partial download is removed.
- **Your Mac, only after you pair it.** The app looks for the Mac in the local network by mDNS (`_simpletalk._tcp`); if mDNS is silent, it tries the Mac's last known addresses, then asks every address of the phone's own Wi-Fi subnet on port 47812 for the paired Mac's id. It talks plain HTTP and refuses any address that is not local. Sent: the recordings, the contact name and number of each call, your marks and notes, topics, tasks, the transcription dictionary and the questions you ask about your calls. Received: the Mac's transcripts, summaries, answers and tasks.
- **Links you tap.** The About screen opens web pages (this repository, the Mac app's site) in your browser.

Recording phone calls may be regulated where you live. Make sure you have the consent you need.

## Building

You need JDK 21 and the Android SDK with platform 36 and build-tools 36.0.0.

```
git clone https://github.com/TimurTurdyev/simple-record.git
cd simple-record
export ANDROID_HOME=~/Library/Android/sdk   # or write sdk.dir to local.properties
./gradlew :app:assembleDebug
```

The APK is in `app/build/outputs/apk/debug/`. Unit tests: `./gradlew :app:testDebugUnitTest`.

Besides the usual Gradle dependencies (Google Maven, Maven Central and, for LibADB and spake2, JitPack), the build downloads three files from GitHub and checks each against a SHA-256 hash in `app/build.gradle.kts`:

| File | From |
|---|---|
| `scrcpy-server-v4.0` | [Genymobile/scrcpy](https://github.com/Genymobile/scrcpy/releases/tag/v4.0) |
| `sherpa-onnx-1.13.8.aar` | [k2-fsa/sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v1.13.8) |
| `silero_vad.onnx` | [k2-fsa/sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models) |

If GitHub is out of reach, the same files are tried from `https://timcode.ru/dl/simple-record/build/`. When no source gives the right file, the build stops and names it.

A build you make yourself is signed with your own key, so Android will not install it over the official app: remove the official one first (its recordings go with it unless you copy them out).

## Bugs and changes

Report a bug in [Issues](https://github.com/TimurTurdyev/simple-record/issues). Whether recording works depends on the phone's firmware, so attach the compatibility report: Settings -> Recording -> Background process -> Copy report ("Настройки -> Запись -> Фоновый процесс -> Скопировать отчёт" in Russian). It has the phone model, Android version, capture plans and the last calls checked, without numbers or network names. Please do not attach recordings of real calls.

Pull requests are welcome for fixes and for support of more phones. For a larger change, open an issue first so we agree on the approach. By sending a pull request you agree that your change is licensed under Apache-2.0, like the rest of the code.

## Name and builds

The name "Simple Record", its icon and the official builds stay with the author. A fork is welcome under its own name and its own application id.

## License

The source code is licensed under the [Apache License 2.0](LICENSE).

The official APK also contains third-party code under other licenses, listed in [NOTICE](NOTICE). Note that sherpa-onnx is built with its text-to-speech part, which includes espeak-ng under GPL-3.0; Simple Record does not use text-to-speech, but those libraries are inside the APK. The spake2 library used to pair with wireless debugging is under LGPL-3.0.
