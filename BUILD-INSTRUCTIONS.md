# Build instructions

## Prerequisites and versions

Windows x64. Node.js with `node:sqlite` support (the build machine uses Node 26.13.0), npm 11.20.0 and Git 2.56.0. Exact npm dependency versions are locked in package-lock.json. Electron 45.5.0, React 19, TypeScript 5, Vite 6, whatsapp-web.js 1.34.x / Puppeteer 24, ExcelJS 4 and SheetJS 0.20.3.

Android uses Java 17, Gradle 8.10.2, Android Gradle Plugin 8.7.3, Android SDK platform 35 and build tools. Min SDK 26 (Android 8), target SDK 35. No Flutter, Dart, Android Studio or Capacitor is required by this implementation.

## Windows build

Run from this project directory in PowerShell:

```powershell
$env:PUPPETEER_SKIP_DOWNLOAD='true'
npm.cmd ci
node node_modules/electron/install.js
npm.cmd test
npm.cmd run build
npm.cmd start
```

Chrome for Testing 146.0.7680.31 is bundled in `tools/chrome/runtime/chrome-win64`. For a clean checkout, download the Windows x64 ZIP from Google's official Chrome for Testing storage and extract into `tools/chrome/runtime`, retaining `chrome-win64/chrome.exe`. URL: https://storage.googleapis.com/chrome-for-testing-public/146.0.7680.31/win64/chrome-win64.zip

```powershell
node scripts/assets.cjs
npm.cmd run package:win
```

electron-builder downloads the matching Electron and official NSIS tooling. Output: `Release/Fiber-Follow-up-Setup.exe`. The Windows package includes Chrome and all runtime libraries. Node, npm and JDK are not needed on an end-user Windows installation. No signing certificate is configured; do not claim a trusted publisher signature.

## Android build

Set JAVA_HOME to your JDK 17 directory and ensure Gradle 8.10.2 is on PATH. Set `sdk.dir=C:/path/to/android-sdk` in `android/local.properties` using forward slashes. The SDK must contain `platforms;android-35` and the requested build tools. The original computer's SDK/JDK/Gradle were reused after inspection; they are development tools, not runtime dependencies on other applications.

```powershell
npm.cmd run build
Copy-Item dist/* android/app/src/main/assets/www -Recurse -Force
gradle.bat -p android assembleRelease --no-daemon --console=plain
Copy-Item android/app/build/outputs/apk/release/app-release.apk Release/Fiber-Follow-up-Android.apk
apksigner.bat verify --verbose --print-certs Release/Fiber-Follow-up-Android.apk
adb.exe install -r Release/Fiber-Follow-up-Android.apk
```

Keep `tools/fiber-release.jks` private and preserve it for future APK updates. Its password is provided locally through FIBER_KEYSTORE_PASSWORD (see scripts/build-android.ps1). Losing the signing key prevents an in-place update to installed APKs. This APK is intended for local sideloading, not a Play Store publication.

## Verification and documentation

```powershell
npm.cmd test
node scripts/qa.cjs
node scripts/docs.cjs
```

The UI suite launches local Chrome with a **simulated** WhatsApp adapter, exercises the real local API, imports XLSX, creates a campaign, processes a synthetic reply and exports a report. `qa/` contains evidence. `scripts/lan-fixture.cjs` runs a temporary fake LAN server for emulator pairing; it never connects to WhatsApp. Stop it after testing. Never use the QA token with production data.

The PDF guides are printed from local HTML with Chromium and were rendered using bundled Poppler for visual review. The final template is also verified by the app's real importer. Development scripts do not execute real WhatsApp tests. Such tests require an explicitly authorized sender and recipient list.

## Official references checked

- https://docs.wwebjs.dev/Client.html
- https://wwebjs.dev/guide/creating-your-bot/authentication
- https://www.electron.build/docs/nsis/
- https://developer.android.com/build/releases/about-agp
- https://developer.android.com/reference/androidx/webkit/WebViewAssetLoader
- https://developer.android.com/develop/ui/views/layout/webapps/load-local-content
