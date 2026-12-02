# Buds 4

A small Android app that controls **OnePlus Buds 4** noise cancelling and shows battery levels, without HeyMelody and without Google Play Services. Built for and tested on GrapheneOS.

## Features

- **Quick Settings tile**: the title shows the current mode with its icon, the subtitle shows battery (e.g. `100% · case 80%`). Each tap cycles Noise cancelling → Transparency → ANC off. Long-press opens the app.
- **App screen**: battery rings for the left bud, right bud and case; noise-control picker; a button to add the tile.
- **Fast connection**: the GATT session opens as soon as the buds connect to the phone, so the first tile tap responds in under 100 ms.
- **Remembers the mode**: the buds keep their mode through the case and only this app changes it, so the last accepted mode is shown right after connecting.
- **Debug tools** (off by default, enable from the ⋮ menu): send an ANC SET with any mode byte, send raw hex frames, view and copy the TX/RX log.
- English and Polish UI.

## Install

Download the `buds4-apk` artifact from the latest successful [Build APK](../../actions/workflows/build.yml) run, install it, pick your paired buds in the app and add the tile. The buds must stay paired with the phone (audio needs it). If Gadgetbridge is also connected to the buds, disconnect it there while debugging.

## Protocol

Everything below was observed on OnePlus Buds 4 and builds on [cracked-oneplus-buds](https://github.com/AasheeshLikePanner/cracked-oneplus-buds) (Nord Buds 3 Pro).

### Transport

GATT service `0000079A-D102-11E1-9B23-00025B00A5A5`, write `0100079A-…` (write without response), notify `0200079A-…`.

The buds accept LE connections only for a short time after they connect to the phone. **GATT over BR/EDR** (the classic audio link) works at any time and connects in under a second, so the app tries BR/EDR first and remembers whichever transport worked.

### Frames

```
AA | len | 00 00 | category | command | seq | payload length (LE16) | payload
```

`len` counts every byte after itself. A response sets bit `0x80` on the command and echoes `seq`. Unsolicited reports use `seq FF`. Frames can be longer than 20 bytes, so the app reassembles split notifications.

### Session

| Step | Frame |
|---|---|
| HELLO | `AA 07 00 00 00 01 23 00 00 12` → response `00 81 23 …` |
| REGISTER | `AA 0C 00 00 00 85 41 05 00 00 B5 50 A0 69` (Nord Buds 3 Pro token, accepted by Buds 4) |

### Noise control (category `04`)

SET: `AA 0A 00 00 04 04 42 03 00 01 01 <mode>` → `AA 08 00 00 04 84 42 01 00 <status>`

| Mode byte | Nord Buds 3 Pro (upstream) | Buds 4 (tested) |
|---|---|---|
| `01` | ANC | Noise cancelling |
| `02` | Transparency | **ANC off** |
| `04` | ANC off | **Transparency** |
| `08`, `10`, `03` | – | accepted, effect unclear (Adaptive / ANC levels?) |

| Status | Meaning |
|---|---|
| `00` | accepted (also for values that change nothing, so it does not validate the mode) |
| `0E` | buds not ready, seen only before the buds were worn |

There is no known query for the current mode. The mode survives closing the case.

### Battery (category `06`)

Query: `AA 07 00 00 06 01 25 00 00` → payload `00 <count> (<id> <level>)*`, e.g. `00 02 01 64 02 64`.

| id | Part |
|---|---|
| `01` | left bud |
| `02` | right bud |
| `03` | case (only reported while a bud sits in the open case) |

Bit 7 of a level is assumed to be a charging flag and masked off (not yet confirmed).

### Unsolicited reports (category `04`, command `02`, seq `FF`)

The first payload byte is the report type.

| Type | Example payload | Meaning |
|---|---|---|
| `01` | `01 02 01 64 02 64` | battery, same pairs as the query |
| `02` | `02 03 01 07 02 07 03 04` | per-part state (L/R/case); `04` in case, `05` out, `07` in ear (likely) |
| `03` | `03 01 01 10 00` ⇄ `03 01 01 00 01` | wear detection toggling (likely) |
| `06` | `06 02 <MAC> <3 B> <len> <name> …` | multipoint device list with names (sent with `seq` ≠ `FF`) |
| `F1` | `F1 01 01 00 00 03` | unknown; does **not** reflect the ANC mode |

Category `01`, command `05` (`AA 07 00 00 01 05 <n> 00 00`) is an event with an incrementing counter, seen around wear changes and gestures.

### Not decoded yet

Adaptive mode value, gesture configuration, EQ (category `05`), multipoint switching. These need a capture from HeyMelody (btsnoop) or a decompile.

## Building

GitHub Actions builds a release APK on every push to `main` (artifact `buds4-apk`).

Release signing uses repository **Actions** secrets (Settings → Secrets and variables → **Actions**, not Codespaces):

| Secret | Value |
|---|---|
| `BUDS4_KEYSTORE_B64` | `base64 -w0 buds4.jks` (macOS: `base64 -i buds4.jks`) |
| `BUDS4_KEYSTORE_PASSWORD` | keystore password |
| `BUDS4_KEY_ALIAS` | `buds4` |
| `BUDS4_KEY_PASSWORD` | same as the keystore password (PKCS12) |

Create the keystore with:

```sh
keytool -genkeypair -v -keystore buds4.jks -alias buds4 -keyalg RSA -keysize 4096 -validity 10000
```

Without the secrets the APK is signed with the runner's throwaway debug key, and each build has to be installed after uninstalling the previous one.

Locally: `./gradlew assembleRelease` (requires the Android SDK).

Stack: Kotlin, Jetpack Compose (Material 3, dynamic color), coroutines; minSdk 33.
