# E.D.I.T.H for Android

Your voice assistant, running **on the phone itself** (no PC needed): calls, answer/reject calls, WhatsApp and SMS, torch, Wi-Fi, Bluetooth, Do Not Disturb, volume, brightness, open apps, play/pause/skip, play songs, alarms and timers, to-do list, web search with source links, routines, and an optional AI model.

> Status: written for Android 8+ (tested nowhere yet). It has not been compiled or run on a real phone by its author. Expect to fix small things on first build; see "If the build fails".

## 1. Get the APK (pick one)

### A. Cloud build with GitHub (no installs)
1. Create a free GitHub account and a new empty repository.
2. Upload the **contents** of this folder (so `settings.gradle.kts` is at the top level of the repo, and `.github/workflows/build-apk.yml` exists).
3. Open the repo > **Actions** > "Build Android APK" > **Run workflow**. Wait ~5 minutes.
4. Open the finished run > **Artifacts** > download `edith-apk` > unzip to get `app-debug.apk`.

### B. Android Studio
1. Install Android Studio. File > Open > choose this folder. Let it sync (it downloads what it needs).
2. Build > Build APK(s). Click "locate" to find `app/build/outputs/apk/debug/app-debug.apk`.

## 2. Install on the phone
Copy the APK to the phone (USB, Google Drive, WhatsApp to yourself). Open it, allow "Install unknown apps" when asked, install.

## 3. One-time setup (the **Setup** tab)
Turn on every item until it shows green:
- **Microphone, Phone, Contacts, SMS, Notifications**: tap Allow.
- **Accessibility service**: Settings opens > Installed apps > E.D.I.T.H > turn on. If it is greyed out: Settings > Apps > E.D.I.T.H > menu (top right) > **Allow restricted settings**, then try again.
- **Display over other apps**: needed so calls and apps can start while you're inside another app.
- **Modify system settings** (brightness), **Do Not Disturb access**, **Unrestricted battery** (keeps wake word alive).
Then in **Settings**, switch on "Always listen for Hey Edith" if you want hands-free.

## 4. Things to say
"Call Mom" · "Answer the call" · "Hang up" · "WhatsApp Priya: I'll be late" · "Text Rahul that I'm on my way" · "Turn on the torch" · "Turn off Wi-Fi" · "Turn on Bluetooth" · "Turn on do not disturb" · "Volume 40" · "Brightness 70" · "Open YouTube" · "Play Believer on Spotify" · "Pause" · "Next song" · "Set an alarm for 7 am" · "Set a timer for 5 minutes" · "Add buy milk to my list" · "What's on my list" · "Go home" · "Take a screenshot" · "Search latest news" · "Run my good morning routine".
Also: Quick Settings tile "Ask EDITH", or the Assist gesture if your phone offers E.D.I.T.H.

## What Android allows (honest limits)
- Calls and messages **ask you to say yes/no first** (turn off in Settings at your own risk).
- Wi-Fi, Bluetooth, mobile data, airplane mode: Android blocks apps from flipping these directly, so E.D.I.T.H opens the settings page and presses the switch through the Accessibility service. Needs that service on; it may differ by phone brand.
- Torch, volume, brightness, DND, alarms, media keys, calls and apps use normal Android APIs.
- WhatsApp: opens the chat with your text, then presses Send. Delivery can't be confirmed.
- Wake word uses Google speech recognition in a loop: uses battery, some phones click or beep each cycle, and it needs internet unless an offline language pack is installed.
- Answering/ending calls needs Android 9+ for ending. Hands-free during a call depends on the phone.
- Hold-the-power-button assistant replacement and Spotify "play anything" are not possible; direct song play works with Spotify or YouTube Music installed.
- iPhone is not supported.

## AI model (optional, Settings)
Questions that aren't commands go to web search; add an AI model to get proper answers.
- Ollama on your PC: start with `OLLAMA_HOST=0.0.0.0`, URL `http://<PC-IP>:11434/v1`, model e.g. `qwen2.5:3b`.
- OpenAI: URL `https://api.openai.com/v1`, your key, model `gpt-4o-mini`.

## If the build fails
Send the first red error lines from the Actions log (or Android Studio Build tab). Most likely culprits: a typo in one Kotlin file or an SDK version prompt.

## What's new in 1.1
- Wake word: matches sound-alikes ("hey edit", "a dish"...) and every alternative the recogniser offers; the Home screen shows what it last heard.
- Songs: opens the search in Spotify/YouTube Music/YouTube, taps the first result that matches what you said, presses Play only if needed, and tells you the title it picked.
- Answers are read in short (set length in Settings); say "more" for the rest. Tap the orb or the notification's Hush button to stop speaking.
- Unknown commands no longer turn into web searches; only real questions do.
- New: named lists, memory ("remember..."), reminders, weather, calculator and unit conversion, phone status/storage/RAM/network, missed calls, read/summarise screen, type/tap/scroll by voice, email drafts, navigation, camera, ring modes, hotspot/location/battery saver/auto-rotate, jokes/coin/dice.
- If updating from 1.0: uninstall the old app first (debug builds from different CI runs are signed with different keys).

## What's new in 1.2
- AI model setup moved to the top of Settings with Groq / OpenAI / My PC presets and a Test AI button. Without a model the app can only show web links, so set one up for direct answers and code.
- Code answers show in the chat as a code block with a Copy button and are never read aloud.
- Optional cloud Whisper speech recognition (Settings) for much better accuracy on names and song titles.
