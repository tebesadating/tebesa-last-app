# Tebesa Dating — Android app

Kotlin + Jetpack Compose app for Tebesa Dating. Same backend (Supabase edge functions) as the Telegram Mini App (`tebesa-last-bot`) and the web app (`tebesa-last-web`).

| | |
|---|---|
| Package | `com.tebesadating.app` (since 2.0.15, 2026-12-14). The code namespace is still `app.sway`. |
| Min / target SDK | 26 / 34 |
| Signing key | the "Dec 12" key, SHA-256 `4de231022d7fa18a841eb99a88f34df3e00571886256b632a5c38928e2a4301d` |
| Store | APKPure (same package). Website download: tebesadating.com/download/tebesa-dating.apk |

## Branches
- `main` — every push builds and publishes a release (see below). This is the real app.
- `supabase-wiring` — kept equal to `main`.

## How a release is made (automatic)
`.github/workflows/build-apk.yml` runs on every push to `main`:
1. Version = `2.0.<run number>`, versionCode = `100 + run number`.
2. Unit tests (`./gradlew testDebugUnitTest`, live flows against a fake server).
3. If the signing secrets exist: signed release APK, then a check that it is signed with the key above (the build fails and nothing is published if not), then a GitHub Release `v2.0.x` with `tebesa-dating.apk`. `releases/latest/download/tebesa-dating.apk` always gives the newest signed build.
4. Without the secrets: a debug APK as the `debug-latest` pre-release only.

Repository secrets (Settings → Secrets → Actions), entered by the owner only:
`TEBESA_KEYSTORE_B64` (base64 of the .jks), `TEBESA_KEYSTORE_PASSWORD`, `TEBESA_KEY_ALIAS` (default `tebesa`), `TEBESA_KEY_PASSWORD`.
Never commit a keystore (`.gitignore` blocks `*.jks`, `*.keystore`, `*.p12`).

After a release, copy the APK to the website: `tebesa-site/download/tebesa-dating.apk` (and `store/tebesa-dating.apk`), and upload the new version on APKPure.

## Build locally
JDK 17 + Android SDK. `./gradlew assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`.
Offline demo data: set `AppConfig.LIVE = false` in `app/src/main/java/app/sway/data/LiveApi.kt`.

## Text and translations
All visible text is in `tools/strings_<lang>.py` (en, am, ti, ar, om, so). After editing run `python tools/gen_strings.py`; it rewrites `app/src/main/res/values*/strings.xml`. Do not edit `strings.xml` by hand — the next run would remove the change.
Non-English text was machine-drafted; a native speaker should review it.

## Configuration
- Telebirr number and Telegram support handle: `PaymentConfig` in `app/src/main/java/app/sway/data/Models.kt`. Card payments are off (`PaymentConfig.CARD_PAYMENTS = false`).
- Server calls: `app/src/main/java/app/sway/data/LiveApi.kt` (through `tebesa-gateway` sessions).
