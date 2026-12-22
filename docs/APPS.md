# Apps

One row per app for the Clip Total 3. Each app other than knowNFC lives in its own repo and
session and reuses this base (`tools/`, `docs/DEVICE.md`, `shared/`).

| App | Package | Repo | Session | Status |
|---|---|---|---|---|
| Sigint (knowNFC for Android) | `cc.iwakura.knownfc` | `apps/knownfc` in this repo | `total3apps` (Rachael) | 2026-12-20: `0.5.0` installed on the unit, shown as "Sigint". Reads contactless cards (Type A and B), contact chips and magnetic stripes, prints a receipt and animates the front display, all verified on the unit; opens backups with the desktop decoders. |
| Wired (Wi-Fi access point) | `cc.iwakura.wired` | `apps/wired` in this repo | `total3apps` (Rachael) | 2026-12-20: `0.1.0`. Shows the hotspot's live state as an ordinary app; switching it on and the join QR need the image to install it as privileged (requested from the firmware owner, not built yet). |
| EMVy Controller TPV | `cc.lab217.emvy` | `apps/emvy` in this repo | Smaug (pagos) | 2026-12-21: `0.3.0`. Lector EMV/NFC/SIM para la terminal: chip (AFL, barrido de registros, GPO con perfil de terminal editable), sin contacto y banda; PPSE/PSE/AID + AIDs propios; GET DATA; log; TLV con interpretación; CVM/AIP/ODA + certificado de emisor con claves CA del usuario; flags con patrones propios; consola APDU con presets/mutaciones; chip+NIP; SAM 1..4; Calypso/TISC (saldo, movimientos); NDEF Type 4; SIM/USIM por rootd (info + ficheros USIM + AIDs + LEER EF + APDU USIM) y SIM en ranura de chip (Chip & NIP); configuración persistente; **autorizar con NIP** (VERIFY offline en claro al chip o sin contacto + relectura profunda: GPO, barrido completo, GET DATA ampliado, log, challenge; un solo intento, aviso de intentos restantes; merge con la captura anterior) y toggle PERMITIR VERIFY en la consola APDU; export CardDump/LogSession; icono con el logo original de EMVy_Controller. Puente: agente de Lab Master 1.4.0+ (allow_pin en chip y sin contacto; 1.5.0 probado) por loopback :9091 y labrootd (:9092) para SIM. 26 tests JVM; verificado en unidad (SIM rootd, UI, icono); pendiente tarjeta que acepte GPO y Calypso/NDEF físicos. |
| POS Test | `com.clip.postest` | `~/Code/total3-backup-kit/sources/app` | firmware owner | Ships in the lab image. The only app allowed to use the readers today. Not ours. |

## Starting a new app from this base

1. `tools/setup.sh` (idempotent; installs the pinned JDK and Android SDK in `~/Library`).
2. Copy the Gradle skeleton of `apps/knownfc` (wrapper, `settings.gradle.kts`, `build.gradle.kts`,
   `gradle.properties`) and change the namespace and application id.
3. `tools/build.sh <app-dir>`, `tools/install.sh -s <serial> --launch <apk>`,
   `tools/logcat.sh -s <serial> -p <package>`.
4. Read `docs/DEVICE.md` before designing anything that touches a card reader, the printer or the
   front display: those are not standard Android peripherals on this device.
