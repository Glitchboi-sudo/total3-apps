# total3-apps

Android apps for a Clip Total 3 terminal (Kozen K1352, MT6768) running AOSP.

- `apps/knownfc/`: knowNFC for Android. Other apps live in their own repos and reuse this base.
- `shared/`: modules reused across apps (NFC access, house theme, device helpers).
- `tools/`: idempotent scripts (SDK setup, build, adb install, logcat capture).
- `docs/DEVICE.md`: measured facts about the device. `docs/APPS.md`: app index and status.
