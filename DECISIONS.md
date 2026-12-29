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
12. (superseded by 17) Glide decoding is shape matching + language-model context; on simulated finger paths (jitter + cut corners) over 31 common words it gets the word first 29/31 and in the top 3 31/31. Real fingers are noisier: expect lower numbers until tuned on a device.
13. Language: English only (bundled list). No emoji panel, no other layouts (QWERTZ/AZERTY/Dvorak) yet.
14. Undo/redo send Ctrl+Z / Ctrl+Shift+Z; apps that ignore those key events will not undo. Cut/copy/paste/select-all use the app's own context-menu actions first, Ctrl+key as fallback.
15. Added the `VIBRATE` permission (normal, no network) for adjustable key vibration. `INTERNET` is still absent.
16. `-PtestAbi=x86_64` builds an emulator-only variant (used for UI testing in the build sandbox); release builds are arm64-only.

## v1.2.0: language model, autocorrect, next-word prediction

17. Replaced the 20k-word list with an on-device **trigram language model** (assets/lm.bin, 18 MB, 71,000 words, stupid backoff, 8-bit log-probs),
    built by `tools/lm` from open casual + web text (casual text weighted 4x). Not a neural model: Gboard's is larger, trained on far more data and learns per user.
18. **Autocorrect** = candidates from a deletion-neighbourhood index, scored by `log2 P(word | previous words) - keyboard-aware edit cost`, applied only if the typed word is
    not in the vocabulary / learned words, beats "leave as typed" by a margin and beats the runner-up by 1.5 bits. Never corrects capitalised mid-sentence words (names), acronyms, words with digits.
    Backspace right after a correction restores the typed word and remembers it.
19. **Measured on held-out chat text** (1,200+ samples, synthetic typos that keep the first letter: adjacent key, transposition, missing/doubled/extra letter), `LmEvalTest`:
    next word: top-1 23%, top-3 39%; completion after 2 letters: top-1 54%, top-3 65%; autocorrect: 85% fixed correctly, 1.8% fixed wrongly, 13% left alone.
    On real out-of-vocabulary tokens (names, slang, rare words, real typos) about 6% are changed (most are genuine typos such as "becasue", some are slang such as "homie"). Typing the word twice or undoing the correction stops it.
    Not measured: real fingers on a real phone, other writing styles (e.g. code, other languages). Real-word errors (their/there, form/from) are not corrected.
20. Memory/time (build machine): model loads in ~150-350 ms, one suggestion lookup ~0.14 ms, ~35 MB heap. Phone numbers are unmeasured.

## v1.3.0: smarter autocorrect + Gboard-style UI (after real-device feedback)

21. **Feedback:** v1.2.0 autocorrect barely worked on real misspellings (e.g. "significant"). A benchmark of 170 real human misspellings (`MisspellingBenchTest`, each tried alone and after "this is very") showed
    only 22.5% were fixed. Causes: a fixed "unknown word" prior that ignored word length, an error model that treated a wrong vowel or a forgotten double letter like a random slip, single-edit candidate search,
    frequent misspellings living inside the vocabulary (so they counted as real words), and a bar that showed only the typed word.
22. **Fixes:** length-aware prior (long unknown strings are unlikely to be real words), human-slip costs (vowel swaps, doubled letters, ie/ei, swapped letters), candidates within two edits for words of 6+ letters,
    the bar always shows the best corrections (typed word in quotes in the middle when nothing is auto-applied), vocabulary cleaned with a public list of common misspellings (codespell dictionary, CC BY-SA, used only as a build-time filter),
    regular-looking inflections get a bonus so "affordably" is not "corrected", lone "i" / "i'm" become "I" / "I'm".
    Result (338 cases incl. misspellings that used to sit inside the vocabulary): fixed correctly 83.4%, fixed wrongly 4.1%, right word shown in the bar 94.1%. Synthetic keyboard slips: 90.7% fixed, 1.9% wrong.
    Known weak spots: real-word errors (their/there), foreign words and slang that is not in the vocabulary get "corrected" (about a quarter of rare tokens), "colleague"/"liaison"/"tongue" style words with several unusual letters.
23. **UI rework:** chevron opens separate pills (Clipboard, Text editing, Themes, Voice, One-handed, Settings); each opens its own panel with a header; Gboard-like arrow pad; clipboard as cards.
    Row height 52 dp (was 46), bottom gap default 10 dp, and the keyboard pads itself by the navigation-bar inset when the window reports one. Not verified on a phone: the inset behaviour and the real key size feel.
24. Long-press on the full stop now shows only `!` `.` `?` (comma unchanged), as requested. Floating keyboard and per-pill resize are not implemented.

## v1.3.1: capital letters after every gap
25. **Report:** every new piece of text started with a capital letter. **Cause:** voice dictation. Whisper capitalises the first word of every phrase and ends it with a full stop, and the post-processor only ever *added* capitals,
    so each dictation after a pause looked like a new sentence. **Fix:** dictated text is lower-cased at the start when the cursor is mid-sentence (keeping "I", "I'm", acronyms, mixed-case words and proper nouns known to the language model);
    Whisper's final full stop is dropped unless "End each dictation with a full stop" is on (Voice tab); `?`, `!` and `...` are kept.
    Typing auto-capitalise was verified against real Android text fields: only at the start of a field and after `. ` `? ` `! `. Apps can ask for a capital on every word (name/title fields); that is now ignored unless
    "Capital letter on every word when an app asks" is turned on (Keyboard tab -> Typing).

## v1.4.0: copied text / screenshot chip, simpler editing panel, nav-bar colour
26. **Copied text or picture in the suggestion bar:** a rounded chip (clipboard icon + one-line preview, or a thumbnail) replaces the next-word suggestions while no word is being typed; tap to paste/insert, X to dismiss; it expires after 3 minutes
    and is never shown in password fields. Text copies come from the clipboard listener (already kept in memory only). Pictures: copied images (clipboard URI) need no permission; **screenshots** are found with a MediaStore observer and need photo access
    (READ_MEDIA_IMAGES / READ_EXTERNAL_STORAGE<=32), which is only requested when the user taps "Allow photo access" in the app. Pictures are inserted with `commitContent` when the app accepts images; otherwise the picture is put on the clipboard.
    Nothing is uploaded (still no INTERNET permission). Not verified on a phone: actual screenshot detection on each OEM's gallery, and which apps accept pictures from keyboards (WhatsApp, Telegram and Gmail do on Gboard).
27. **Editing panel simplified** to a plus-shaped arrow pad with Select in the middle plus Select all / Copy / Cut / Paste / Backspace; Home, End, Undo, Redo and delete-word buttons removed from the UI (the actions remain in code).
28. **Navigation bar under the keyboard** was white because the keyboard never set the window's navigation-bar colour. It is now set to the keyboard background (with matching light/dark icons). Not verified on a phone; some OEM skins ignore the request.

## Deprecation
29. **LocalFlow is deprecated and no longer developed** (decision by the owner). v1.4.0 is the final release. The README carries a deprecation notice. Nothing was deleted: source, build tools (`tools/lm`), tests and all released APKs remain as they were.
    Known open items at the time of deprecation: floating keyboard not built; screenshot chip, navigation-bar colouring and keyboard height/bottom gap never verified on a real phone; real-word spelling errors (their/there) not corrected; no GitHub repository was ever created (the container's GitHub login was invalid).
