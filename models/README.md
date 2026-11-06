# Models

GameLingo AI ships no model files of its own; every model comes from an official Google ML Kit artifact.

| Purpose | Model | Where it lives |
|---|---|---|
| Latin-script OCR (English, French, …) | ML Kit Text Recognition v2, Latin | Bundled in the APK (`libmlkit_google_ocr_pipeline.so`), works offline from first launch |
| Chinese / Japanese / Korean OCR | ML Kit Text Recognition v2 (Play services) | Downloaded by Google Play services the first time that language is used |
| Translation (59 languages) | ML Kit on-device NMT | ~30 MB per language, downloaded from the **Models** tab, then offline |
| Language detection (source = Auto) | ML Kit Language ID | Bundled |
| Text removal / background reconstruction | OpenCV 4.10 (`org.opencv:opencv`, Maven Central) — Telea and Navier–Stokes inpainting, Otsu masks | Bundled native library |

Neural inpainting models (LaMa, MI-GAN and similar) were evaluated and left out: the mobile-sized ones are 20–200 MB, would need a separate runtime, and take hundreds of milliseconds per crop on a phone GPU. Game dialogue removal is dominated by thin glyph masks over smooth or blurred backgrounds, which classical inpainting handles in a few milliseconds; for busy backgrounds the app uses an honest concealing panel instead.
