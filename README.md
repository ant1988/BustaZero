# BustaZero

Offline encrypted store-and-forward messenger for Android (zero external dependencies, GPL-3.0-or-later).

## Architecture
- **Envelope, OM Clear-Text & Obfuscation (max 250 B):** `0xB0` (raw) / `0xB1` (auto-Deflate) + TTL (1B) + ID (4B) + IV (12B) + AES-256-GCM ciphertext + 16B tag (AAD over header); `0xB2` for offline ECDH P-256 key exchange with 8-char SAS verification; `0xB3` for unencrypted **OM (Clear-Text)** messages with CRC-16 (radio-amateur compliant, quick `OM`/`AES` toggle in composer, configurable startup default in `OPZ` defaulting to `OM`). Optional fixed-size packet obfuscation (128 B / 250 B) with random nonce, SHA-256 keystream, random padding and integrity check.
- **Multi-key, Blind DTN Relay & Auto-Expire:** Multiple rooms/contacts with automatic decryption, blind store-and-forward queue with configurable TTL (`4h`/`8h`/`24h`/`72h`), and automatic local chat expiration (`1h`/`6h`/`24h`/`7d`).
- **Mulo Wi-Fi P2P, Bluetooth RFCOMM, QR & Stego PNG:** Opaque 16-byte UDP broadcast discovery (`45888`), TCP queue sync (`45889`), Bluetooth Classic RFCOMM sync (`SerialPortService`), local HTTP APK sharing (`8088`), pure-Java ISO/IEC 18004 QR Code generator (SAF PNG export), and LSB PNG steganography.
- **Acoustic FSK Modem 2.0:** 1200/2200 Hz CPFSK via `AudioTrack` / `AudioRecord` (63/31 baud, interleaved Reed-Solomon FEC, CRC-16/CCITT, live `Canvas` VU-Meter, SAF `.wav` export/import).
- **Hardware-Backed Security, Compliance & Stealth:** First-run setup wizard, mandatory in-app Legal & Radio Compliance Warning (never shown over the decoy calculator), vault keys double-wrapped with PIN (PBKDF2-SHA256 100k) + Android Keystore TEE (RAM-only while unlocked, zeroed on lock), cryptographic key destruction on wipe, calculator PIN backoff, isolated decoy vault (`buste_decoy.bin`) via Duress PIN, instant auto-lock on `onPause` + inactivity timer, `FLAG_SECURE`, incognito IME, Accessibility/debugger audit (`SecGuard`), and switchable Calculator launcher icon.

## Build
- **Official zero-dependency CLI build:** `./build.sh` (pure Java, `aapt2`, `javac 17`, `d8`, `zipalign`, `apksigner` — no Gradle required)

## Testing
- **Pure-JVM regression tests (zero dependencies):** `./test.sh` (covers clear/encrypted deduplication, blind relay, save rollback, vault read/write protection, atomic PIN updates, and two-peer expiry anti-zombie sync; also runs automatically on GitHub Actions).
- **Device-only checks:** Android Keystore TEE wrapping, live Bluetooth RFCOMM / Wi-Fi Mulo P2P sync, and acoustic FSK microphone tests require physical Android device(s).

## Legal Notice
BustaZero is open-source software (GPL-3.0-or-later) built for offline resilience, privacy, and technical experimentation. It operates without central servers or accounts; users are solely responsible for complying with applicable laws and radio spectrum regulations. Transmitting encrypted payloads over amateur radio or PMR446 bands may be restricted or prohibited depending on jurisdiction; use the acoustic FSK modem over wired audio, local WAV files, or legally permitted channels.

## License
GNU General Public License v3.0 or later (`LICENSE`).

## Donations

If you find BustaZero useful and want to support its development, you can donate Monero (XMR):

```
41f1thFy8CxUoqVYsjfKJ94qV4fzUwfJmTgWzL84zr6hSSd5cxZJc29RnTYes82XTmZ3NkUe75a6HJM6s44jxAQo5Kdm92S
```

## Install & Auto-Update (Obtainium)

[![Get it on Obtainium](https://img.shields.io/badge/Get_it_on-Obtainium-6a1b9a?style=for-the-badge&logo=android&logoColor=white)](https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fadd%2Fhttps%3A%2F%2Fgithub.com%2Fant1988%2FBustaZero)

Or add manually in Obtainium using the repository URL: `https://github.com/ant1988/BustaZero`

## F-Droid Repository

Add this custom repository in F-Droid, Droid-ify, or Neo Store:

- **Repo URL:** `https://ant1988.github.io/BustaZero/fdroid/repo`
- **Fingerprint (SHA-256):** `D5B9D262F63A5924E414089828817EF6D7F4B3FB06D2B62121C17AD007CBA04B`

![F-Droid Repo QR](fdroid-repo-qr.png)

## Screenshots

<p align="center">
<img src="screenshots/01.jpg" width="180" alt="BustaZero 1" /> <img src="screenshots/02.jpg" width="180" alt="BustaZero 2" /> <img src="screenshots/03.jpg" width="180" alt="BustaZero 3" /> <img src="screenshots/04.jpg" width="180" alt="BustaZero 4" /> <img src="screenshots/05.jpg" width="180" alt="BustaZero 5" />
</p>
