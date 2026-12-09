# Tebesa Last: Android app

The Android app for the new Tebesa theme and design (Kotlin, Jetpack Compose, Material 3). The code and package are still named `Sway` / `app.sway` from the design build.

> **Demo build.** Everything runs on built-in sample data. Supabase is not connected yet.

Related repos: `tebesa-last-web` (website, admin panel and phone preview) and `tebesa-last-bot` (bot, not added yet).

## Contents

| Path | What it is |
|---|---|
| `app/` | The Android app |
| `tools/` | Translation files (`strings_*.py`) and `gen_strings.py`, which writes the Android `strings.xml` files |

## Build

Requirements: Android Studio (or JDK 17) and the Android SDK. Create `local.properties` with `sdk.dir=<your SDK path>`, then:

```
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Edit text and translations

Edit `tools/strings_en.py` and the other `tools/strings_*.py` files, then run `python tools/gen_strings.py`.
Translations other than English were machine-drafted and should be reviewed by native speakers.
The same `strings_*.py` files exist in `tebesa-last-web`. Keep them in sync until they are moved to one shared place.

## Configuration

Payment details (Telebirr number, Telegram support handle) are in `PaymentConfig` in `app/src/main/java/app/sway/data/Models.kt`.
All data access goes through `SwayRepository` (`app/src/main/java/app/sway/data/SwayRepository.kt`), so a Supabase implementation can replace `DemoRepository` without changing the screens.
