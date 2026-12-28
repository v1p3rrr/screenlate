# Screenlate

<img src="docs/images/icon.svg" width="96" height="96" alt="">

A pop-up dictionary for Android with lookup in 70 languages. Pull the bubble out from the edge of the screen and point it at a word to look it up in a browser, game, manga reader or paused video. You can also take a photo or open a saved image and look up words directly on it.

<p>
  <img src="docs/images/popup.webp" height="419" alt="An entry for an inflected verb over a web page">
  <img src="docs/images/vertical.webp" height="419" alt="An entry next to vertical text">
  <img src="docs/images/dictionaries.webp" height="419" alt="The dictionary list and the download catalog">
</p>
<p>
  <img src="docs/images/camera-lookup.webp" height="480" alt="Screenlate recognizes vertical Japanese text on a photographed book page and shows a dictionary entry">
  <img src="docs/images/english-lookup.webp" height="480" alt="Screenlate looks up the English phrasal verb crack down in an e-book">
</p>
<p>
  <img src="docs/images/landscape.webp" width="728" alt="An entry beside a game dialogue in landscape">
</p>

<sub>The English lookup uses Wiktionary data via Kaikki. The camera lookup uses Kolobok 400k. The other Japanese lookup examples use entries from Jitendex (CC BY-SA 4.0), frequencies from Jiten and pitch accents from Kanjium.</sub>

## Features

- **On-screen lookup.** Look up horizontal or vertical text in portrait or landscape, with the aim point above, centered on, or below the floating bubble. Hold the bubble to copy a paragraph or interactively select text on screen to copy or share.
- **Video auto-pause.** Automatically pause supported video players when pulling the bubble away from the screen edge.
- **Text recognition.** Use cloud recognition, on-device recognition, or both. Choose from the ML Kit, PaddleOCR and Tesseract models available for each language. Screenlate can also use text exposed by the app on screen, including an app-text-only mode for e-ink readers.
- **Camera and images.** Take a photo, pick an image, or share one to Screenlate. Pan and zoom while looking up words on the image, reread small text with high-accuracy recognition, and save images with their recognized text in a private history.
- **Language profiles.** Switch between favorite languages from Home or the bubble's hold menu. Each language has its own dictionaries and lookup, popup, Anki and audio settings.
- **Dictionaries.** Download dictionaries from the built-in catalog, including Japanese dictionaries such as JMdict, Jitendex and KANJIDIC. Choose the languages of definitions and add word forms, frequencies, pronunciation or character dictionaries where available. Import Yomitan `.zip` archives, whole dictionary collections or settings exports.
- **Dictionary entries.** See structured definitions, examples and images, inflections and pronunciation where supported. Look up Chinese by pinyin or Cantonese by Jyutping, tap characters for separate entries, and optionally color Japanese pitch accents or Chinese and Cantonese tones.
- **Search, translation, and sentence editing.** Type a word in Search (switching language independently of the bubble) or use “Look up in Screenlate” from another app's text selection menu. Tap the popup's source line to adjust sentence boundaries or edit text manually; translate sentences directly in the popup or open them in DeepL, Papago, or Yandex Translate.
- **AI integration.** Explain and break down words and sentences or translate them in the popup (reusable in Anki) through popular, local, or custom API providers with configurable prompts, or send requests to external AI apps.
- **Pronunciation and sentence audio.** Play online recordings, import offline word audio collections (with catalog downloads available for Russian and French), or use text-to-speech. Record on-screen sentence audio and edit it before export — trimming, fine boundary adjustments, silence suggestions, speed control, and loudness normalization — with a visual editor guide.
- **Flashcards (AnkiDroid & Naminori).** Create multiple flashcard profiles per language with configurable fields, duplicate checks (including cross-deck awareness), colored pitch accents and tones, audio, and card images from the screen, original photo crop, gallery, clipboard, search, or another screen capture. For Japanese, optionally export cards and context examples directly to [Naminori](https://naminori.fun). Switch the active profile from the bubble menu or Search, and jump back to the last saved note from the bubble's hold menu.
- **Help, appearance, and backups.** Includes a first-launch overview and a help section summarizing gestures and less obvious settings. Customize the popup font, size, weight and CSS, or use light, dark or e-ink mode. Back up selected language profiles, settings, fonts, dictionaries and recognition models in one file. Check for app updates from About and view changelogs for available and just-installed updates.

## Supported languages

**Dictionary lookup (70 languages)**

- **A–C** Afrikaans, Albanian, Arabic, Armenian, Azerbaijani, Bashkir, Belarusian, Bengali, Bulgarian, Cantonese, Catalan, Chinese (Simplified and Traditional), Croatian, Czech
- **D–H** Danish, Dutch, English, Esperanto, Estonian, Filipino (Tagalog), Finnish, French, Galician, Georgian, German, Greek, Hebrew, Hindi, Hungarian
- **I–L** Icelandic, Indonesian, Irish, Italian, Japanese, Kannada, Kazakh, Khmer, Korean, Kyrgyz, Latin, Latvian, Lithuanian
- **M–R** Macedonian, Malay, Marathi, Mongolian, Norwegian (Bokmål and Nynorsk), Persian, Polish, Portuguese, Romanian, Russian
- **S–W** Sanskrit, Scottish Gaelic, Serbian, Slovak, Slovenian, Spanish, Swahili, Swedish, Tamil, Tatar, Telugu, Thai, Turkish, Ukrainian, Urdu, Uzbek, Vietnamese, Welsh

Available recognition models, definition languages and supplementary dictionaries vary by language.

**Interface (27 languages)**

Arabic, Bengali, Chinese (Simplified), Chinese (Traditional), Czech, English, French, German, Greek, Hebrew, Hindi, Hungarian, Indonesian, Italian, Japanese, Korean, Persian, Polish, Portuguese (Brazil), Romanian, Russian, Spanish, Thai, Turkish, Ukrainian, Urdu and Vietnamese.

Translations of the interface were made with AI and have not been reviewed by native speakers. Corrections are welcome: open an issue or a pull request with the fixed `strings.xml`.

## Install

This README describes the current source tree. See the release notes for the changes available in each APK.

1. Download an APK from [Releases](https://github.com/v1p3rrr/screenlate/releases/latest). Use `arm64-v8a` for most phones, `armeabi-v7a` for older 32-bit devices, `x86_64` for compatible emulators or `universal` for all supported architectures. Obtainium can track the releases too.
2. Open Screenlate and choose a language and dictionaries to download. For bubble lookup, enable the accessibility service from Home. The service draws the bubble and reads the screen when you scan.
3. If the switch is greyed out after installing from a file: App info → ⋮ → Allow restricted settings.
4. On phones with aggressive battery management, let Screenlate run in the background, or the system may stop the service.

[docs/usage.md](docs/usage.md) explains the gestures and every setting.

## Requirements

- Android 7.0 or newer (sentence audio recording requires Android 10 or newer).
- AnkiDroid (for local Anki cards) or a Naminori API token (optional, for Japanese Naminori export).
- A network connection for cloud recognition, sentence translation, online audio and downloads. Installed dictionaries, on-device recognition where a model is available, and text exposed by apps work offline.

## Limitations

- Cloud recognition uses an unofficial service that may change or stop working. On-device recognition accuracy varies with the model, script and text size.
- Screens that block screenshots (some banking apps, protected video) cannot be scanned. "Read app text" and "App text only" can still read apps that expose their text.
- The bubble runs in an accessibility service; some phones stop such services in the background (see Install). The start screen then reports it and links to the switch; an optional persistent notification reduces how often this happens.
- Developed and tested on a small number of devices.

## Privacy

- No accounts, ads or analytics.
- Cloud recognition sends a screen capture when you scan or image data when you recognize a photo. On-device recognition and text exposed by apps are processed locally.
- Camera history stores photos and their recognized text in Screenlate's private storage. Saving a photo to the gallery makes a separate copy.
- Sentence translation sends the sentence to an online translator when you ask for it in the popup or a note template uses it.
- AI actions send the looked-up word or sentence (with your prompt) to your configured AI provider or chosen external AI app only when you invoke them.
- Audio sources receive the word being played. Dictionary downloads and update checks contact the dictionary hosts and GitHub.
- Optional Naminori flashcard integration (Japanese only, off until you configure a Naminori profile with your API token): looks up duplicate status and creates or updates cards (word, reading, meaning, sentence, translation, audio, and image) on `naminori.fun`. Your Naminori API token is stored encrypted in the Android Keystore, is never written to logs or Screenlate backups, and requests stop whenever Forced Offline Mode is enabled.
- The accessibility service reads the screen only when you scan. It also notices which app is in front, to hide the bubble in the apps you choose. The app shows this before opening the accessibility settings and under About.
- The app's log never contains recognized text or looked-up words and leaves the phone only when shared by the user.

## License

Screenlate is free software under the GPL-3.0 ([LICENSE](LICENSE)). [NOTICE](NOTICE) lists the third-party code and data with their licenses; the app shows the same under About.

Dictionaries, on-device recognition models, and offline audio packs offered in the catalog or imported manually are third-party works created and maintained by their respective authors under their own licenses, not by Screenlate.

Screenlate is an independent project, not affiliated with the dictionary, model, or audio authors, Anki, AnkiDroid, Yomitan or the cloud recognition provider.

## Building from source

```
git submodule update --init --recursive
./gradlew assembleDebug
```

Needs JDK 17+, the Android SDK with platform 37, NDK 29.0.14206865 and CMake 3.31.6. [docs/development.md](docs/development.md) covers tests, releases and signing; [docs/architecture.md](docs/architecture.md) the internals.
