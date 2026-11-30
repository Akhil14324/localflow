# Decisions and deviations

## Verification status (be honest about what was and was not tested)

Verified in the build sandbox (no phone, no emulator, no microphone available):
- `./gradlew test`: 63 unit tests pass (PostProcessor 45, VAD 8, model validation 5, ...).
- `assembleDebug` and signed `assembleRelease` succeed; release APK has only `RECORD_AUDIO` (no `INTERNET`), arm64-v8a only, API 26 / target 34, APK signature v2 verified.
- The JNI bridge (`native/whisper_jni.cpp`) compiled for x86 Linux and driven from a JVM with `ggml-base.en-q5_1.bin`
  and `jfk.wav`: correct transcript ("And so my fellow Americans, ask not what your country can do for you, ask what you can do
  for your country."), model load 97 ms, RTF 0.10 on the build machine, invalid path returns 0 (handled as an error).
- The dotprod library contains `sdot` instructions; the fallback library contains none.

NOT verified (needs a real device - see checklist in the hand-off message):
- Anything involving the microphone, the IME in real apps, audio focus / phone calls, rotation, StrictMode output,
  on-device RTF / RAM / battery (M7 targets: <2 s for 10 s of speech, <500 MB). Host RTF is not a phone RTF.

## Deviations

1. **M8 (llama.cpp polish) not implemented.** Plan marks it optional and only after M1-M7 are proven on hardware.
2. **Silero VAD not implemented**; energy VAD only (plan: "upgrade if unreliable in noise" - unknown until tested on device).
   whisper.cpp ships Silero support (`whisper_vad_*`), so it can be added without new dependencies if needed.
3. **Two native libs** (fast dotprod build + plain armv8-a fallback) chosen at runtime, instead of one lib plus "fall back if it crashes".
   A SIGILL inside an IME cannot be caught, so the choice is made up-front from `/proc/cpuinfo` (`asimddp`).
4. **Chunked pseudo-streaming (M7, optional) not implemented.** whisper.cpp already windows audio >30 s internally; max recording is 60 s.
5. **ggml always compiled Release** (`CMAKE_BUILD_TYPE` forced) so Gradle debug builds are not 10x slower.
6. **Maven Central mirror**: the sandbox rate-limits repo.maven.apache.org, so `settings.gradle.kts` uses Google's Maven Central mirror
   plus repo1.maven.org. Contents are identical; change back to `mavenCentral()` if you prefer.
7. Keyboard UI is built with Views in code (plan allowed Compose or XML); avoids Compose-in-IME lifecycle owner issues.
8. The "Try it" tab exists in release builds too (useful for checking mic + model without the keyboard). The bundled `jfk.wav`
   button exists only in debug builds (asset lives in `src/debug/assets`).
9. Spoken commands (all of them, including new line / new paragraph) are behind one setting, default off, per the plan wording.
10. Battery benchmark over 20 dictations and peak RAM measurements are logged (`WhisperEngine` logs RTF and native heap per call, tag `WhisperEngine`)
    but could not be collected without a device. Use `adb logcat -s WhisperEngine`.

## v1.1.0: typing keyboard

11. **Scope change requested by the user**: the IME is now a full typing keyboard plus the voice features (plan section 4.1 / section 9 originally said voice-only, no QWERTY).
12. **Suggestions are prefix completions only; there is no autocorrect** (a wrong autocorrect is worse than none). Glide decoding is shape matching + word frequency;
    on simulated finger paths (jitter + cut corners) over 31 common words it gets the word first 24/31 and in the top 3 31/31. Real fingers are noisier: expect lower numbers until tuned on a device.
13. Language: English only (bundled list). No emoji panel, no other layouts (QWERTZ/AZERTY/Dvorak) yet.
14. Undo/redo send Ctrl+Z / Ctrl+Shift+Z; apps that ignore those key events will not undo. Cut/copy/paste/select-all use the app's own context-menu actions first, Ctrl+key as fallback.
15. Added the `VIBRATE` permission (normal, no network) for adjustable key vibration. `INTERNET` is still absent.
16. `-PtestAbi=x86_64` builds an emulator-only variant (used for UI testing in the build sandbox); release builds are arm64-only.
