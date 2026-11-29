# Fiber Follow-up architecture

## Components

```
Windows renderer (React/TypeScript, sandbox, CSP, no Node)
    -> constrained Electron preload IPC
    -> authenticated HTTP on 127.0.0.1, ephemeral port
    -> Express API -> SQLite Store -> persistent queue Engine
                                 -> whatsapp-web.js -> bundled Chrome -> WhatsApp

Android (Java, local assets through AndroidX WebViewAssetLoader)
    -> constrained JavaScript bridge -> native HTTPS client
    -> private LAN Windows API on TCP 47832
       TLS certificate SHA-256 pinned at pairing
```

Android and desktop share the compiled React frontend. Android provides document picker/save, camera QR scan, UDP discovery, secure credential storage and native network requests. No hosting, domain, cloud database, analytics or AI service is used. Runtime customer data is sent only to the paired Windows computer and the intended WhatsApp service/recipients.

## WhatsApp choice and Android dependency

whatsapp-web.js uses the WhatsApp Web linked-device protocol with a real Chromium environment and LocalAuth profile. QR is the primary linking route. Pairing-code support is exposed through the library but is not asserted to work on an untested real account. Entering a phone number never authenticates a session. On `ready`, the adapter compares `client.info.wid.user` to the normalized expected number. A mismatch prevents queue sends.

Baileys was considered as a lighter alternative. It still requires a Node runtime and an unofficial protocol, and does not establish a stable native Android engine by itself. A supported, tested autonomous Android engine was not available in this environment. Android therefore controls the Windows engine. No fake on-device engine is advertised. Background Android execution is opportunistic; the persistent queue runs on Windows.

## Queue model and delivery semantics

- Campaigns snapshot the message template and language at creation; later edits do not change queued campaign messages.
- Each job belongs to one customer/campaign. Phones are ordered and null entries are skipped.
- Unregistered numbers create an attempt record and advance to the next number without sending.
- A successful first send ends attempts by default. Optional fallback changes the job to WAITING until the configured time. It never sends to all customer numbers concurrently.
- An incoming message is matched only to a contacted phone, a recent corresponding job and a recorded send attempt; groups, own messages and unrelated chats are ignored. Incoming event IDs are deduplicated in SQLite.
- Any reply marks ANSWERED and clears fallback. Exact normalized choices 1/2/3, Arabic digits and keycap emoji set the internet result. Free text/media stops fallback but does not invent a result.
- One auto-reply is attempted per follow-up. Later choices can update the classification. Media metadata is recorded; voice playback remains in WhatsApp.
- The worker serializes sends, checks campaign/reply state again after asynchronous number lookups, respects local Windows hours and enforces a configurable interval.
- A transport exception during send is UNCERTAIN, not retried automatically. A crash in SENDING recovers to UNCERTAIN on SQLite open. This avoids claiming exactly-once delivery, which the remote transport cannot guarantee.
- Pause/cancel affects future attempts; an already submitted network call may complete. Retrying an uncertain job requires desktop review. Cancelled campaigns cannot be resumed.
- Electron single-instance locking prevents two normal application engines for the same user profile. Background operation continues when the window is closed into the tray. Tray Quit exits. Startup is opt-in.

## Database

`customers`, `campaigns`, `jobs`, `attempts`, `inbound`, `settings`, `devices`, `logs`. SQLite WAL, foreign keys, transactions and busy timeout. Internal IDs are UUIDs. Dates are ISO UTC; display uses the selected locale and actual scheduling uses Windows local time.

Customer rows retain original phone strings, normalized phone arrays, import validation issues and creation date. Jobs retain contacted number/index, delivery state, message ID, send/reply dates, internet result, auto-reply status and errors. Attempts retain each tried number. Incoming records retain text/media flag and timestamp. Logs are capped at 1,000 records. Retention cleanup runs hourly and excludes queued/sending/waiting jobs.

## Import and reporting

SheetJS reads XLSX/XLS and UTF-8 CSV without numeric reformatting; libphonenumber-js validates international numbers and reconstructs the ordinary missing Moroccan trunk zero where possible. Full Arabic/French header detection, editable mappings, preview, duplicates, repeated phones, shared ownership and missing data checks precede insertion. Shared numbers and duplicate customers are excluded rather than assigning incoming replies ambiguously.

ExcelJS creates the in-app template and XLSX reports with frozen headers, filters, text phone cells, date cells and status colors. Daily/weekly/monthly reports mean rolling 24 hours, 7 days and 30 days, as labelled in the UI. Reports show the latest follow-up for each customer; historical campaign/attempt details remain in the database and backup.

## Local security

- Desktop API token is random per process, retained in the main process and never exposed to renderer storage. Preload accepts constrained methods/routes from the expected webContents only.
- LAN is disabled by default. The listener and discovery respond only to RFC1918/loopback addresses. IPv6 LAN is not enabled. Nothing configures router port forwarding.
- Pair codes are cryptographically random 8-digit values, expire after two minutes, are single-use and are rate-limited. Android device bearer tokens are 256-bit; only hashes are stored server-side. Devices are revocable.
- HTTPS TLS 1.2+ uses a local self-signed certificate. Android pins the exact certificate SHA-256 from the Windows QR/manual entry and permits only private literal IPv4 addresses. Discovery never automatically trusts a discovered certificate.
- Android credentials are encrypted with a non-exportable Android Keystore AES-GCM key; Android backup is disabled. WebView only serves bundled assets and blocks remote navigation/network resources. FLAG_SECURE prevents capturing customer screens. API traffic uses native Java HTTPS, not a permissive WebView SSL bypass.
- Windows userData and session directory ACLs are restricted to the current user and SYSTEM. This is account isolation, not encryption of SQLite/Chromium at rest. A compromised current user can read them; use full-disk encryption for stronger offline protection.
- Backup format FFB1 uses scrypt-derived AES-256-GCM with random salt/IV and authenticated ciphertext. Backups contain customers and history, excluding WhatsApp session/device credentials. Restore requires WhatsApp disconnected, atomically replaces data and pauses campaigns. Current settings are preserved.
- Deleting records/VACUUM is logical cleanup, not guaranteed physical SSD erasure. The session can be explicitly deleted/relinked.

## Deployment and remaining validation

NSIS Windows installer includes Electron, Node runtime and Chrome; no paid signing service is configured. Android release APK is signed by the local project key. Updates are manual and preserve userData unless the user deletes it. Real WhatsApp linking/send/receive/session restoration and a physical Galaxy S24 test require authorized user participation and are not represented by simulated tests.
