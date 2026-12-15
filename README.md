# Health OS

Private, event-driven personal health record for Android (Kotlin, Compose). Hebrew (RTL) and English. Built from the Master Specification of 12 Dec 2026.

No real health data in this repository. Fixtures are synthetic (`scripts/make_fixtures.py`).

## Layout
- `core/`: pure Kotlin, fully unit tested. Import schema validation, lab values and units, series and difference rules, English log parser, care scheduling, vault encryption (Tink).
- `app/`: Android app. Encrypted Room database (SQLCipher), encrypted blob store, Keystore-wrapped keys, recovery code, import flow, review, labs, timeline, factual Ask, reminders, encrypted backup and restore.
- `docs/`: import schema, template, extraction prompt, capability matrix.

## Build
Requires JDK 17+ and the Android SDK (platform 36, build tools 35).

```
gradle :core:test :app:testDebugUnitTest   # logic, end-to-end import tests, screen renders in app/build/screens
gradle :app:assembleRelease                  # signed when HOS_KEYSTORE and HOS_KEYSTORE_PASSWORD are set
```

## Install (sideload)
1. Copy the APK to the phone and open it. Allow "install unknown apps" for the app you opened it from, once.
2. First launch: choose Hebrew or English, write down the recovery code, type it back to confirm.
3. Permissions are asked only when needed: microphone on first voice log, notifications on the first reminder.

## Recovery
Settings → Create encrypted backup → choose Google Drive in the picker. On a new phone: install, tap Restore from backup, type the recovery code, pick the file. Everything is verified before anything is written. Losing both the phone and the code means the backup cannot be opened.

## Encryption
A random AES-256-GCM data keyset per vault, wrapped by an Android Keystore key and separately by a 160-bit recovery code (HKDF). Every ciphertext binds format, vault id and object id. The database passphrase is derived from the keyset. OS backups are disabled.

## Updates
Every push to `main` runs the tests, builds, signs with the same key and publishes a GitHub Release. On the phone, Obtainium (free, open source) watches this repository's releases and installs each update over the current version, keeping all data.

## Speech
English voice uses whisper.cpp (pinned in `scripts/fetch-whisper.sh`) with a model downloaded once in Settings and verified by SHA-256. If no model is installed, the app falls back to Android's on-device recognizer, never a cloud one.
