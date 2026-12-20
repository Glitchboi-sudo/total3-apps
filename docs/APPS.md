# Apps

One row per app for the Clip Total 3. Each app other than knowNFC lives in its own repo and
session and reuses this base (`tools/`, `docs/DEVICE.md`, `shared/`).

| App | Package | Repo | Session | Status |
|---|---|---|---|---|
| Sigint (knowNFC for Android) | `cc.iwakura.knownfc` | `apps/knownfc` in this repo | `total3apps` (Rachael) | 2026-12-20: `0.3.0` installed on the unit, shown as "Sigint". Opens backups with the desktop decoders. Card reading is blocked until the system image admits the app in `posrelay` (requested from the firmware owner; see `docs/DEVICE.md`). |
| POS Test | `com.clip.postest` | `~/Code/total3-backup-kit/sources/app` | firmware owner | Ships in the lab image. The only app allowed to use the readers today. Not ours. |

## Starting a new app from this base

1. `tools/setup.sh` (idempotent; installs the pinned JDK and Android SDK in `~/Library`).
2. Copy the Gradle skeleton of `apps/knownfc` (wrapper, `settings.gradle.kts`, `build.gradle.kts`,
   `gradle.properties`) and change the namespace and application id.
3. `tools/build.sh <app-dir>`, `tools/install.sh -s <serial> --launch <apk>`,
   `tools/logcat.sh -s <serial> -p <package>`.
4. Read `docs/DEVICE.md` before designing anything that touches a card reader, the printer or the
   front display: those are not standard Android peripherals on this device.
