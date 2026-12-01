# Buds 4

Mini aplikacja na Androida do sterowania ANC w **OnePlus Buds 4** bez HeyMelody i bez Google Play Services (działa na GrapheneOS).

## Co robi

- **Kafelek Quick Settings** – każde stuknięcie przełącza tryb: ANC → Transparentny → Wyłączony → ANC. Długie przytrzymanie otwiera aplikację.
- **Ekran aplikacji** – wybór sparowanych słuchawek, przyciski trybów, test dowolnego bajtu trybu (do szukania Adaptive), wysyłanie surowych ramek hex i log TX/RX.
- **Rozgrzewka sesji** – gdy słuchawki połączą się z telefonem (ACL), aplikacja od razu otwiera sesję GATT, żeby pierwsze stuknięcie w kafelek było szybkie.

## Protokół

Usługa GATT `0000079A-D102-11E1-9B23-00025B00A5A5`, zapis na `0100079A-…` (bez odpowiedzi), notyfikacje z `0200079A-…`.

Ramka: `AA | len | 00 00 | kategoria | komenda | seq | długość payloadu (LE16) | payload`. Odpowiedź ma komendę z bitem `0x80` i ten sam `seq`.

Sesja: `HELLO` → `REGISTER` (token `B5 50 A0 69`) → komendy.

ANC SET: `AA 0A 00 00 04 04 42 03 00 01 01 <tryb>`, odpowiedź `AA 08 00 00 04 84 42 01 00 <status>` (`00` = przyjęte).

| Bajt | Nord Buds 3 Pro (repo) | Buds 4 (przetestowane) |
|---|---|---|
| `01` | ANC | ANC |
| `02` | Transparency | **Off** |
| `04` | Off | **Transparency** |
| ? | – | Adaptive (do ustalenia) |

Źródło protokołu: [cracked-oneplus-buds](https://github.com/AasheeshLikePanner/cracked-oneplus-buds).

## Budowanie

GitHub Actions buduje APK przy każdym pushu (artefakt `buds4-apk`).

Bez sekretów APK jest podpisany losowym kluczem debug runnera, więc każdą nową wersję trzeba instalować po odinstalowaniu poprzedniej. Żeby aktualizacje instalowały się na sobie, dodaj stały klucz:

```sh
keytool -genkeypair -v -keystore buds4.jks -alias buds4 -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 buds4.jks   # na macOS: base64 -i buds4.jks
```

W repo → Settings → Secrets and variables → Actions dodaj:

- `BUDS4_KEYSTORE_B64` – wynik `base64`
- `BUDS4_KEYSTORE_PASSWORD`
- `BUDS4_KEY_ALIAS` – `buds4`
- `BUDS4_KEY_PASSWORD`

Lokalnie: `./gradlew assembleRelease` (wymaga Android SDK).
