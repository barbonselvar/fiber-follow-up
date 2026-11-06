# GameLingo AI — Universal Real-Time Game Translator

Android app that translates text shown inside games while you play, with two modes:

| Mode | What you see | Cost |
|---|---|---|
| **1 · OCR (default)** | An opaque panel (black, 100% by default) that completely covers the original text, with the translation in white on top. | Light: OCR + translation + one bitmap per text region. |
| **2 · AI visual replacement** | The original letters are erased, the background behind them is rebuilt, and the translation is drawn in the same place with the game's colour, outline and weight. | Heavier: adds a text mask and OpenCV reconstruction for each region. |

Mode 2 never pretends to be seamless when it isn't: if the scene is too busy, the reconstruction leaves residue, or it takes too long, that region falls back to a concealing panel and the floating button shows `AI↓` (soft panel) or `OCR↓` (Mode 1 panel) instead of `AI`.

## Install on the phone (Samsung Galaxy S24, Android 16)

1. Copy `GameLingoAI.apk` to the phone (it is already in `Download/GameLingoAI/` if you saved it there) and tap it in **My Files → Downloads**.
2. Allow **Install unknown apps** for My Files (or your browser) when Android asks. Samsung *Auto Blocker* must be off to sideload.
3. Open **GameLingo AI** → allow **Display over other apps** and **Notifications**.
4. Recommended: enable **Settings → Accessibility → Installed apps → GameLingo tap-through overlay**. Without it, Android 12+ blocks taps that land on an opaque translation box (see *Touch* below). Android 13+ may first require *App info → ⋮ → Allow restricted settings* for sideloaded apps.
5. In **Models**, download **Arabic** (and the game's language if it is not English) while on Wi-Fi. After that, translation works offline.

## Use it

1. **Games** tab → tap ⚙ on a game to choose game language, target language, mode and *Manual / Automatic / Dialogue*.
2. Tap **Launch**. The game opens with a small round button floating on top.
3. Tap the button the first time → Android asks to share your screen. **Choose “A single app” and pick the game** (Android 14+). Then GameLingo never captures its own overlay, so automatic translation is flicker-free. “Entire screen” also works; the translation windows are hidden for ~50 ms whenever a frame is grabbed.
4. **Tap** = translate now. **Long-press** = control panel (mode, behaviour, select dialogue region, hide, pause, stop). **Drag** = move (snaps to the edge).
5. For visual novels: long-press → **Select dialogue region**, drag a box around the dialogue → *Dialogue Focus* re-translates only when that box changes.

Button colours: grey `!` = screen sharing not granted yet · teal = ready · amber = working · red = error · `II` = paused. The badge shows what was actually used for the last frame (`OCR`, `AI`, `AI↓`, `OCR↓`).

## How it works

```
MediaProjection (single VirtualDisplay, newest frame only)
        │  captured at 75% resolution by default
        ▼
ML Kit Text Recognition v2 (Latin bundled; Chinese/Japanese/Korean via Play services)
        │  lines → regions (wrapped dialogue lines merged), confidence filter
        ▼
Translation: cache (memory + SQLite) → optional online engine (Claude / DeepL, your key, consent) → ML Kit on-device NMT
        │  glossary terms protected with placeholder tokens; recent lines used as context online
        ▼
Mode 1: opaque StaticLayout panel (Arabic shaping + RTL by Android's text stack)
Mode 2: per-line Otsu text mask (auto polarity) → dilate for outline/shadow → background analysis →
        solid fill | temporal restore from an earlier frame | Telea / Navier-Stokes inpaint | blurred panel
        → residue check → Arabic drawn with sampled colour / outline / weight
        ▼
One small non-touchable overlay window per region (accessibility overlay when available),
added before the old one is removed → no gap, no flicker on unchanged dialogue
```

Automatic / Dialogue modes compare a 48×27 (or 32×8 for the dialogue box) luminance signature of each sampled frame. OCR only runs after the picture changed *and then stayed still for one more sample* (typewriter text finished). Sampling slows down while nothing changes and when the phone heats up (×1.4 moderate, ×2 severe, paused at critical).

## Touch pass-through (important)

Android 12+ blocks touches that pass through another app's ordinary overlay if it is more than 80% opaque. GameLingo handles this two ways:

* **Tap-through helper on** (accessibility service): boxes use `TYPE_ACCESSIBILITY_OVERLAY`, which Android trusts → 100% opaque and taps still reach the game. The service reads no screen content; it only provides that window type and tells GameLingo when you leave the game so the overlay hides.
* **Helper off**: taps that land exactly on a translation box are blocked (everywhere else works). Optionally turn on *Settings → Touch → 80% boxes* so taps pass through, at the cost of slightly see-through boxes.

## Known limitations

* An app cannot read a game's clean render layers. Mode 2 rebuilds the background from the screenshot; over detailed or moving 3D scenes it uses the concealing panel rather than leaving smeared letters.
* There is an unavoidable delay (OCR + translation, typically a few hundred ms) between new dialogue appearing and its translation; the English is visible during that time.
* Games that set `FLAG_SECURE` capture as black; GameLingo does not bypass this.
* Overlays are static images: if a dialogue box moves or a 3D background changes under a Mode 2 patch, the patch is stale until the next refresh.
* ML Kit's offline English→Arabic model is decent but literal; the optional online engines give more natural Arabic.
* Chinese/Japanese/Korean recognition models are delivered by Google Play services on first use.
* If you choose “Entire screen” sharing, Automatic mode can only see changes outside the current boxes between periodic re-checks (default every 3 s), each of which briefly hides the boxes.

## Build from source

Requirements: JDK 17, Android SDK (platform 35). From `android-app/`:

```
./gradlew assembleRelease        # → app/build/outputs/apk/release/app-release.apk
```

The release is signed with the personal key in `android-app/keystore/` so new builds install over old ones. Replace it before distributing the app to anyone else.

## Project layout

```
android-app/                Gradle project (Kotlin, Jetpack Compose, Material 3)
  app/src/main/java/com/gamelingo/ai/
    capture/                MediaProjection + ImageReader
    ocr/                    ML Kit OCR and region grouping
    translate/              Offline-first translation engine, cache, glossary, online engines
    vision/                 Text masks, background analysis, inpainting, style estimation (OpenCV)
    render/                 Mode 1 / Mode 2 bitmap rendering, coordinate mapping
    pipeline/               Frame pipeline, change detection, adaptive sampling, self-test
    overlay/                Foreground service, floating button, control panel, region selector, overlay windows
    access/                 Optional tap-through accessibility helper
    data/                   Settings (DataStore), SQLite (profiles, cache, glossary), Keystore-encrypted API keys
    ui/                     Compose screens
  app/src/androidTest/      Emulator tests on the reference screenshot
documentation/              Architecture and test report
tests/                      Reference screenshot and test outputs
models/                     Notes on the on-device models
```
