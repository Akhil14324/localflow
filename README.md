> ## DEPRECATED - this project is discontinued
>
> LocalFlow is **no longer maintained**. The last release is **v1.4.0**. There will be no further features, fixes or security updates.
> The source stays here as-is for reference. If you keep using it, you do so at your own risk: it was only ever tested with simulated touches
> and desktop test harnesses, not broadly on real phones (see `DECISIONS.md` for exactly what was and was not verified).
> Your data stays on your phone: the app has no internet permission. Learned words and the clipboard history are local; uninstalling the app removes them.

# LocalFlow - offline typing + voice keyboard for Android

A full keyboard (QWERTY, glide typing, themes, cursor control, copy/paste panel) with built-in offline voice dictation:
hold the mic, speak, release, and cleaned-up text appears in whatever text field you are in.
Speech recognition is whisper.cpp running on the phone. The app **does not declare the INTERNET permission**,
so it cannot send anything off the device.

## Install and use (phone)

1. Install `LocalFlow-1.0.0-release.apk` (allow "install unknown apps" for your file manager/browser).
2. Get a model (English-only, quantised). Recommended: `ggml-base.en-q5_1.bin` (~60 MB).
   Source: https://huggingface.co/ggerganov/whisper.cpp/tree/main (also `ggml-small.en-q5_1.bin`, more accurate, slower).
3. Open **LocalFlow** and follow the **Setup** tab:
   1. Grant microphone permission.
   2. Enable the keyboard (system settings -> LocalFlow Voice).
   3. Select it (picker button).
   4. Import the model (file picker), or `adb push ggml-base.en-q5_1.bin /sdcard/Android/data/com.localflow/files/models/`.
4. In any app, tap the keyboard switcher, choose **LocalFlow Voice**, hold the mic, speak, release.
   Keys: mic, backspace (hold repeats), space, enter, and a button back to your previous keyboard.
   The keyboard refuses to dictate in password fields.

Settings: hold vs tap-to-toggle (with 2 s silence auto-stop), idle model unload time, max recording length,
filler-word removal, spoken commands ("new line", "new paragraph", "period", "comma", "question mark"; off by default),
and a custom dictionary (`spoken=>written`, one per line). The **Try it** tab records and transcribes inside the app.

## Build

Requirements: JDK 17+, Android SDK (platform 34, build-tools 34.0.0), NDK 26.1.10909125, CMake 3.22.1.

```
git clone --recurse-submodules <repo>      # whisper.cpp is a submodule in native/whisper.cpp
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew test                              # 63 unit tests
./gradlew assembleDebug                     # debug build (includes jfk.wav test sample)
./gradlew assembleRelease                   # needs keystore.properties (see below)
```

`keystore.properties` (git-ignored): `storeFile`, `storePassword`, `keyAlias`, `keyPassword`.
Verify privacy: `aapt dump permissions app/build/outputs/apk/release/app-release.apk` must not list `INTERNET`.

Two native libraries are built: `liblocalflow_jni.so` (armv8.2-a+fp16+dotprod, fast) and
`liblocalflow_jni_v8.so` (plain armv8-a). The app picks one at runtime from `/proc/cpuinfo`, so phones without
dot-product instructions do not crash.

## Typing keyboard features

- QWERTY with number row, symbol pages, long-press accents/numbers, shift + caps lock, double-space full stop, auto-capitalise.
- **Glide typing** (shape matching against a bundled 20,000-word list) with up to 3 alternative words in the suggestion bar; word suggestions while tapping.
- **Space bar cursor**: slide on the space bar to move the cursor; turn on *Select* in the edit panel to select text while sliding.
- **Gboard-style toolbar:** tap the chevron `>` to open separate pills: **Clipboard** (cards, tap to paste, trash to clear; last 15 copied items, memory only), **Text editing** (arrow pad with Select, select all, copy, cut, paste, undo, redo, home/end, delete word), **Themes** (one-tap switch), **Voice**, **One-handed** and **Settings**.
- Long-press the full stop: `!` on the left, `.` in the middle, `?` on the right.
- **Voice**: mic key on the bottom row (hold to dictate), or the voice panel (toolbar mic icon). Same offline Whisper engine as before.
- **Themes and customisation** (Keyboard tab, with a live typeable preview): 7 themes incl. pure-black AMOLED, every colour editable, key size/gap/corner/border, font and text size, one-handed mode, vibration strength, click sound, long-press delay, glide trail, toolbar buttons and more.
- **Predictions (offline language model, 71,000 words, trigrams):** next-word suggestions, completions that use the previous words, and
  **autocorrect** that understands which keys are neighbours (backspace right after a correction undoes it and teaches the keyboard that word).
  Glide typing also uses the previous words to choose between look-alike words. Names/slang you type twice are learned and stored only on the phone
  (Keyboard tab -> Typing -> "Forget words learned from my typing"). Offensive words are hidden from suggestions by default.
  Built from open text (see `tools/lm/README.md`); measured quality is in `DECISIONS.md`.

## Layout

```
app/src/main/java/com/localflow/
  ime/       LocalFlowIME                     kb/      typing view, layouts, glide decoder, themes, panels
  audio/   Recorder (AudioRecord), Vad (energy VAD)
  stt/       WhisperEngine, WhisperJni        text/    PostProcessor (pure Kotlin, unit tested)
  models/    ModelManager                     settings/ DataStore preferences
  ui/        Compose: Setup, Keyboard, Voice, Models, Try it
native/      CMakeLists.txt, whisper_jni.cpp, whisper.cpp (submodule)
```

See `DECISIONS.md` for deviations from the plan and what has / has not been verified on hardware.
