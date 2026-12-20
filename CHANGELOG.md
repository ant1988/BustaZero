# Changelog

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
