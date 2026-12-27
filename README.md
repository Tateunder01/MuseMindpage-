<div align="center">

![MindPage](docs/images/banner.png)

# MindPage

**A better way to learn from your books.**
Read, listen, translate, summarize and quiz yourself — page by page, chapter by chapter.

[English](README.md) · [فارسی](README.fa.md)

![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.0-7F52FF?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white)
![Version](https://img.shields.io/badge/version-0.1.105-orange)
![License](https://img.shields.io/badge/license-All%20rights%20reserved-lightgrey)

</div>

---

## What is MindPage?

MindPage is an Android study reader for PDF books. Instead of sending a whole
100–500 page book to a chatbot and hoping for the best, MindPage works the way
studying actually works: **one page, one chapter at a time** (a chapter is at
most ~30 pages). Every translation, handout and quiz is grounded in the exact
pages you selected — including their figures, tables and formulas.

It is built for learners who read technical or foreign-language books and want
the book itself to become interactive: tap a word to see its meaning, listen to
the page with sentence highlighting, turn a chapter into a handout, then test
yourself on it.

## Features

- 📖 **Guided first run** — an animated fox mascot walks you through a real
  sample chapter and every tool, in your phone's language (Persian / English).
- 🔊 **Read aloud with highlighting** — natural voices read the page while each
  line is highlighted in sync. Non-Persian reading can use Edge or Gemini
  voices (selectable).
- 👆 **Tap to translate** — tap any word or sentence and see its meaning in place.
- 🌐 **Read + translate** — listen to the page translated into your own
  language, with highlighting.
- 📝 **Range handout / summary** — pick any page range and get a structured
  handout (PDF) that keeps the figures, tables and equations from those pages.
- 🔤 **Range translation** — translate any selected pages of any book, with
  figures and tables carried over. Translation is done chunk by chunk and
  assembled afterwards, which is far more precise than whole-book prompts.
- ❓ **Quiz** — multiple-choice or essay questions generated from the pages you
  choose, right from the main tools.
- 🎙️ **Live AI** — stuck on a paragraph? Ask the AI about the current page and
  hear the answer immediately.
- 🔍 **Persian OCR** — scanned Persian pages are recognized on-device
  (Tesseract) so they can be read, searched and processed like normal text.
- 🎯 **Focus tools** — highlights, notes, auto-scroll and a Pomodoro timer.
- 🔑 **Bring your own key (BYOK)** — start with **one free Google Gemini API
  key**; add more keys from separate Gemini projects later if you want more
  quota. You use your own free tier — there are no ads and no subscription.

## Screenshots

| Reading highlight | Read with translation |
| --- | --- |
|:---:|:---:|:---:|
| ![Reading highlight](docs/images/screenshot-highlight.png) | ![Read with translation](docs/images/screenshot-read-translate.png) |
| ![Quiz](docs/images/screenshot-quiz.png) | ![Essay quiz](docs/images/screenshot-quiz-essay.png) |

## Download

MindPage is not published yet. Planned channels:

- **Myket** — coming soon
- **Cafe Bazaar** — coming soon
- **GitHub Releases** — signed APK/AAB will be attached here after the first
  public release.

Until then, you can build it from source (below).

## Getting started

1. Install MindPage and open it — the fox demo shows you every tool on a
   sample chapter, no key needed.
2. Get **one free Gemini API key** from
   [Google AI Studio](https://aistudio.google.com/apikey).
3. Paste the key in MindPage's settings, open your book, and start studying.
   Add more keys from different Gemini projects later for more daily quota.

## Build from source

Requirements: JDK 17, Android SDK (compileSdk 34).

```bash
git clone https://github.com/Tateunder01/MuseMindpage-.git
cd MuseMindpage-
./gradlew assembleDebug        # debug APK
./gradlew assembleRelease bundleRelease   # release APK + AAB
```

- `applicationId`: `app.pdfreader` · `minSdk 26` · `targetSdk 34`
- Release signing is read from environment variables — never commit a keystore:
  `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
  In GitHub Actions these come from repository secrets
  (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`).
  Without them, release builds fall back to debug signing (installable for
  testing, not suitable for stores).
- CI: `.github/workflows/build-apk.yml` builds signed release APK/AAB plus a
  debug APK and uploads them as artifacts.

## Privacy

- Your books, notes and API keys stay **on your device**.
- When you use an AI feature, only the text/pages needed for that request are
  sent to the AI provider **you** configured (e.g. Google Gemini), using
  **your** key.
- No ads, no analytics SDKs, no account required.
- See [PRIVACY.md](PRIVACY.md) for the full policy draft.

## Known limitations

- AI features need your own API key and an internet connection; free-tier
  quotas apply (that's why multiple keys are supported).
- `targetSdk 34` — an upgrade to API 36 is planned before any Google Play
  submission.
- Highlight timing during read-aloud is sentence-level for some languages.
- OCR quality depends on scan quality.

## Roadmap

- [ ] Publish on Myket and Cafe Bazaar
- [ ] Target API 36
- [ ] Web version (PWA) with the same study flow
- [ ] More narration languages

## Project structure

```
app/                  Android app (Kotlin + Jetpack Compose)
docs/
  changelog/          Historical per-version notes
  images/             README banner and screenshots
  RELEASE_NOTES.md    Release-notes template
PRIVACY.md            Privacy policy draft
```

## Contributing

Issues and pull requests are welcome. Please keep changes focused, describe
what you tested, and never commit API keys, keystores or signing passwords.

## License

License is **to be decided** — all rights reserved until a license file is
added.

## Acknowledgements

Built with Kotlin, Jetpack Compose, PDFium and Tesseract. The fox mascot and
sample chapter were created for MindPage.
