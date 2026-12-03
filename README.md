# Buds 4

An Android app for **OnePlus Buds 4**: noise control, sound, gestures, features and tools, without HeyMelody and without Google Play Services. Built for and tested on GrapheneOS.

The protocol knowledge and the panel design come from **[OpenBuds](https://github.com/Yashasewi/openbuds)** (macOS menu bar app and Chrome web app for the same earbuds), which builds on the captures published by **[QuickBuds](https://github.com/spizganed/QuickBuds)**. This app is an independent Kotlin implementation for Android.

## Features

- **Home panel** (modelled on the OpenBuds panel): battery rings for left, right and case with in-ear state and charging; noise control (Noise cancelling, Adaptive, Transparency, Off) with ANC strength (Smart, Deep, Medium, Light); phone media volume; Sound, Controls, Features and Tools pages.
- **Sound**: equalizer presets (Balanced, Serenade, Bass and any custom presets on the buds), BassWave with bass strength, 3D Audio.
- **Controls**: tap, double tap, triple tap, touch-and-hold, slide and long-hold functions per earbud; call controls; which modes touch-and-hold cycles through.
- **Features**: wear detection, smart volume, game mode, prompt volume, dual connection with the list of paired hosts.
- **Tools**: find earbuds (ring) and fit test.
- **Controls notification**: while the buds are connected, an ongoing notification shows Noise cancelling, Transparency and Off buttons with the current mode highlighted, and the battery in its header. It works from the lock screen, appears when the buds connect and goes away when they disconnect. Can be turned off in About.
- **Quick Settings tile**: title shows the current mode with its icon, subtitle shows battery (e.g. `100% · case 80%`). Each tap moves to the next mode of the buds' touch-and-hold cycle, so the tile and the earbuds cycle the same modes. Long-press opens the app.
- **Read-back**: every change waits for the buds to accept it, then reads the setting back, so the app shows what the buds actually do.
- **Debug tools** (About → Debug tools): send any command with any payload, send raw frames, view and copy the TX/RX log.
- English and Polish UI.

## Install

Download `buds4-<version>.apk` from the [latest release](../../releases/latest) (every signed build of `main` is published there), install it, pick your paired buds and add the tile. The buds must stay paired with the phone. Only one app can drive the control link comfortably, so close HeyMelody and disconnect Gadgetbridge from the buds.

## Protocol

Model id `065414`. The authoritative description is OpenBuds' [PROTOCOL.md](https://github.com/Yashasewi/openbuds/blob/main/PROTOCOL.md) and its `protocol.ts`; the notes below cover what this app uses and what was observed on Android.

### Transport

GATT service `0000079A-D102-11E1-9B23-00025B00A5A5`, write `0100079A-…` (without response), notify `0200079A-…`. The same frames also run over RFCOMM (used by QuickBuds and the OpenBuds web app).

On Android the buds accept LE connections only shortly after they connect to the phone. **GATT over BR/EDR** (the classic audio link) works at any time and connects in under a second, so the app tries BR/EDR first and remembers the transport that worked.

### Frames

```
AA | total length (LEB128) | 00 00 | command (LE16) | seq | payload length (LE16) | payload
```

Total length counts every byte after itself (`7 + payload length`). A reply sets bit 15 of the command and echoes `seq`; write replies start with a status byte (`00` accepted, `0E` put at least one earbud in your ear). An accepted write does not prove the setting changed, so the app reads it back. Frames may span several notifications and are reassembled.

### Commands used

| Command | Payload | Purpose |
|---|---|---|
| `0100` | – | handshake (reply carries a capability bitmap) |
| `0103` | – | identity (model `065414`) |
| `0105` | – | firmware version |
| `0106` | – | battery: `00 <n> (<id> <level>)*`; id 1 left, 2 right, 3 case; bit 7 charging |
| `0108` / `0401` | – / whole table | gesture table: `<device> <button> <action> <function>` entries |
| `0109` | – | wear state per part: bit 0 clear in case, bit 1 in ear, bit 2 lid open |
| `010C` | `01 01` / `02 01` | read noise mode / touch-and-hold cycle mask |
| `0404` | `01 01 <LE 1<<bit>` / `02 01 <LE mask>` | set noise mode or ANC strength / set hold cycle |
| `010D` / `0403` | `<n> <ids…>` / `<id> <0/1>` | read / set feature switches |
| `010F` / `0406` | – / `<id>` | read / select EQ preset |
| `0112` | – | paired hosts with names and state |
| `0114` | – | codec |
| `0122` | – | custom EQ presets |
| `0124` / `041B` | – / `FB 05 <level>` | BassWave strength −5…5 |
| `0130` / `0427` | – / `<1…10>` | prompt volume |
| `0200` / `0205` | – / `<n> <ids…>` | offered events / subscribe |
| `0400` | `01` / `00` | ring earbuds / stop |
| `0405` | `01` / `00` | fit test start / stop |
| `0413` | `08 00 <0/1>` | follow-up after a dual-connection toggle |

### Noise control

SET bits (`0404 01 01 <LE 1<<bit>`):

| Mode | Bit | Payload | Reported raw value (`010C 01 01`, event `03`) |
|---|---|---|---|
| Off | 0 | `01 01 01` | 8 |
| Noise cancelling | 1 | `01 01 02` | 2, or the strength below |
| Transparency | 2 | `01 01 04` | 256 (512 voice transparency) |
| ANC deep | 4 | `01 01 10` | 16 |
| ANC medium | 5 | `01 01 20` | 32 |
| ANC light | 6 | `01 01 40` | 64 |
| ANC smart | 7 | `01 01 80` | 128 |
| Adaptive | 11 | `01 01 00 08` | 2048 |

Early ear tests in this project suggested the opposite for `01` and `02`; this table follows OpenBuds, which verifies every write by reading the mode back.

### Events (command `0204`)

| Type | Body | Meaning |
|---|---|---|
| `01` | `<n> (<id> <level>)*` | battery |
| `02` | `<n> (<id> <wear>)*` | wear state |
| `03` | `01 01 <raw LE>` / `02 01 <mask LE>` | noise mode / hold cycle changed (e.g. from a gesture) |
| `04` | `(<side> <status>)*` | fit test: 1 good, 0 average, 6 poor |
| `05` | `<0/1>` | game mode |
| `06` | `<n> <host entries>` | paired hosts |

Command `0504` with one byte reports a new EQ preset.

## Building

GitHub Actions builds a release APK on every push (artifact `buds4-apk`). Signed builds of `main` are also published as GitHub Releases tagged `v0.1.<run number>`, matching the app's `versionName`.

Release signing uses repository **Actions** secrets (Settings → Secrets and variables → **Actions**, not Codespaces):

| Secret | Value |
|---|---|
| `BUDS4_KEYSTORE_B64` | `base64 -w0 buds4.jks` (macOS: `base64 -i buds4.jks`) |
| `BUDS4_KEYSTORE_PASSWORD` | keystore password |
| `BUDS4_KEY_ALIAS` | `buds4` |
| `BUDS4_KEY_PASSWORD` | same as the keystore password (PKCS12) |

```sh
keytool -genkeypair -v -keystore buds4.jks -alias buds4 -keyalg RSA -keysize 4096 -validity 10000
```

Without the secrets the APK is signed with the runner's throwaway debug key, and each build has to be installed after uninstalling the previous one.

Locally: `./gradlew assembleRelease` (requires the Android SDK).

Stack: Kotlin, Jetpack Compose (Material 3), coroutines; minSdk 33.

## Credits

- [OpenBuds](https://github.com/Yashasewi/openbuds) by Yashasewi: protocol reference, command set and the panel design this app follows (GPL-3.0-or-later).
- [QuickBuds](https://github.com/spizganed/QuickBuds): the published protocol captures OpenBuds relies on (GPL-3.0-or-later).
- [cracked-oneplus-buds](https://github.com/AasheeshLikePanner/cracked-oneplus-buds): the first notes on the 079A GATT service that got this project started.

Not affiliated with OnePlus, OPPO or HeyTap. Firmware updates may break things.
