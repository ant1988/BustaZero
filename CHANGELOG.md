# Changelog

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
