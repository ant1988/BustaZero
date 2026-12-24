# Changelog

## v0.8.8 (2026-12-24)
- Auto-resumed APK installer on return from Android unknown-sources settings and kept verified update APK cached across process restarts.

## v0.8.7 (2026-12-24)
- Read app version dynamically from PackageManager in First Setup and Options & Security headers.

## v0.8.6 (2026-12-24)
- Fixed in-app updater F-Droid repository URL path (/fdroid/repo/index-v2.json).

## v0.8.5 (2026-12-24)
- Added optional send and receive message tones (OFF by default, muted while locked/paused and on blind DTN relays) via ToneGenerator.
- Added manual in-app updater in OPZ/OPT reading F-Droid gh-pages index-v2.json, verifying APK SHA-256 and launching the system installer.

## v0.8.4 (2026-12-22)
- Fixed Send button (`Invia`/`Send`) and composer input hint not updating dynamically when toggling IT/EN language at runtime.

## v0.8.3 (2026-12-21)
- Fixed infinite recursion in `saveActiveVaultSafe()` when saving vault settings (#9).
- Preserved committed `.stage` vault files on atomic replacement failure so recovery succeeds on next open, with JVM regression test (#10).
- Moved Mulo Wi-Fi and Bluetooth packet reception + vault persistence onto a dedicated serial background worker (#11).

## v0.8.2 (2026-12-21)
- Empty-chat placeholder now switches dynamically between OM clear-text and AES-256-GCM (IT/EN) on mode toggle, with Toast confirmation.

## v0.8.1 (2026-12-21)
- Extracted `MessageService` out of `MainActivity` for UI-independent packet handling (#4).
- Added zero-dependency pure-JVM regression test suite (`./test.sh`) and GitHub Actions CI (#8).

## v0.8 (2026-12-21)
- Hardened vault I/O with full reads, fsync + atomic replacement, and rollback on write failure (#1).
- Made PIN updates and vault setup atomic with single checked commit (#2).
- Added persisted expired-ID tombstones to prevent expired messages from resurrecting on sync (#3).
- Made UI rendering and exports thread-safe via vault snapshots (#5) and hardened Mulo/BT/APK socket teardown (#6).
- Removed unused Gradle files to keep the zero-dependency CLI build (`./build.sh`) and updated F-Droid metadata (#7).

## Novita BustaZero v0.6

### 1. Modalita OM (In Chiaro) & Switch Rapido
- Nuovo formato pacchetto `0xB3` in chiaro (UTF-8 fino a 240 B con CRC-16) compatibile con Audio FSK, WAV, Mulo Wi-Fi, Bluetooth e QR, pensato per uso conforme sulle bande radioamatoriali
- Interruttore rapido `OM` / `AES` direttamente accanto al campo messaggio, con card arancioni dedicate (`OM·TX` / `OM·RX`) per distinguere a colpo d occhio i messaggi in chiaro
- Modalita predefinita configurabile in `OPZ`: di fabbrica parte in `OM (In Chiaro)`, commutabile su `AES-256 (Cifrato)` per scelta esplicita

### 2. Avviso Legale In-App
- Dialogo `WARNING · Avviso Legale` con accettazione esplicita al primo avvio o al primo sblocco post-aggiornamento (mai mostrato sopra la calcolatrice finta per preservare il camuffamento)
- Sempre rileggibile in qualsiasi momento dal pulsante `Avviso Legale & Normativa Radio` in `OPZ`

---
**SHA-256 (`BustaZero-v0.6.apk`):** `313ca3384ab5fbde20c465787f6796710c6ae0a7d4dd2dde8a92b0652316cb81`

## Novita BustaZero v0.5

### 1. Blindaggio Sicurezza & Crittografia
- Key wrapping hardware del vault: PIN (PBKDF2-SHA256 100k) + Android Keystore TEE (nessuna chiave salvata in chiaro, migrazione automatica da v0.4)
- Chiave del vault tenuta solo in RAM e azzerata su blocco/chiusura; distruzione crittografica delle chiavi TEE su Panic Wipe
- Audit Anti-Spia (`SecGuard`) per rilevare servizi di Accessibilita attivi e debugger
- Scadenza automatica messaggi locali (`1h`/`6h`/`24h`/`7g`), tastiera incognito (no learning/autofill) e backoff anti brute-force sui PIN

### 2. Offuscazione Rete, Pacchetti & Steganografia
- Pacchetti opachi a taglia fissa (128 B / 250 B) con nonce casuale e keystream SHA-256 (retrocompatibile con v0.2-v0.4)
- Beacon UDP Mulo binario opaco da 16 byte, servizio Bluetooth neutro (`SerialPortService`) e nome APK neutro
- Steganografia LSB su PNG: nascondi ed estrai buste in foto o immagini generate via SAF

### 3. Camuffamento Launcher
- Switch in `OPZ` per cambiare icona e nome nel launcher tra `BustaZero` e `Calcolatrice` tramite `activity-alias`

---
**SHA-256 (`BustaZero-v0.5.apk`):** `c06f840538eba7ff0a61b54d295895c7166361d998063a75b46cb82a649f09ca`

## Novita BustaZero v0.4

### 1. Modem Audio FSK 2.0
- Compressione automatica Deflate (`0xB1`, retrocompatibile con `0xB0`)
- VU-Meter live su Canvas con frequenza portante (1200/2200 Hz) e badge errori Reed-Solomon
- Export/Import `.wav` con file manager Android (SAF) e auto-detect 63/31 baud

### 2. Bluetooth RFCOMM & QR Code
- Sync P2P offline via Bluetooth Classic RFCOMM con peer associati (zero permessi posizione)
- Generatore QR Code ISO/IEC 18004 in Java puro con salvataggio `.png` via SAF

### 3. Multi-Chiave, ECDH P-256 & Mulo Cieco (DTN)
- Rubrica multi-chiave (stanze/contatti) con decifratura automatica e recupero buste `RELAY`
- Scambio chiavi offline ECDH P-256 (`0xB2`) con verifica vocale SAS a 8 caratteri
- Mulo cieco Store-and-Forward con TTL configurabile (`4h`/`8h`/`24h`/`72h`) e scadenza automatica

### 4. Sicurezza & Negabilita Plausibile
- Vault Civetta isolato (`buste_decoy.bin`) sbloccabile con Duress PIN
- Auto-Lock immediato alla Calcolatrice su `onPause`/Home e timer di inattivita

---
**SHA-256 (`BustaZero-v0.4.apk`):** `bcfb5058c3e465a79e110dd672ec2ea47ca038fe2c7acffa29ed063ccc6870e2`

## v0.3 (2026-12-20)
- **Modem FSK con Reed-Solomon GF(256):** correzione errori FEC in Java puro (zero dipendenze) con interleaving 2x, capace di riparare fino a 16 byte corrotti consecutivi (frame `0x55 0xA4` con header lunghezza a tripla copia e voto di maggioranza).
- **Modalita lenta opzionale (31 baud):** selettore rapido `Std 63b` / `Lenta 31b` nella scheda AUDIO con finestra Goertzel doppia per canali rumorosi, radio o chiamate vocali.
- **Retrocompatibilita RX:** piena compatibilita in ricezione con i frame v0.2 (`0x55 0xA3`) e reset automatico su timeout di silenzio.
- **Build:** `versionCode=3`, APK firmato da 77 KB.

## v0.2
- **Vault cifrato:** AES-256-GCM, hash PBKDF2-SHA256, setup al primo avvio senza PIN o chiavi predefinite, `FLAG_SECURE` attivo.
- **Calcolatrice decoy e Panic Wipe:** sblocco nascosto da PIN e cancellazione irreversibile di chiavi e buste.
- **Modulo MULO P2P:** sync buste via Wi-Fi/Hotspot locale e server HTTP integrato per condividere offline lo stesso APK.
- **Modem acustico FSK:** trasmissione e ricezione audio 1200/2200 Hz (UART 8N1 + CRC16).
