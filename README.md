# LocalFlow - offline voice dictation keyboard for Android

Hold the mic, speak, release: cleaned-up text appears in whatever text field you are in.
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

## Layout

```
app/src/main/java/com/localflow/
  ime/       LocalFlowIME + KeyboardView      audio/   Recorder (AudioRecord), Vad (energy VAD)
  stt/       WhisperEngine, WhisperJni        text/    PostProcessor (pure Kotlin, unit tested)
  models/    ModelManager                     settings/ DataStore preferences
  ui/        Compose: Setup, Models, Settings, Try it
native/      CMakeLists.txt, whisper_jni.cpp, whisper.cpp (submodule)
```

See `DECISIONS.md` for deviations from the plan and what has / has not been verified on hardware.
