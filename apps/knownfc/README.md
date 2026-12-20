# knowNFC for Android (Clip Total 3)

Android version of knowNFC (the desktop app in `~/Code/knowNFC`), built for one device: the Clip
Total 3 (Kozen K1352) running AOSP 15. See `../../docs/DEVICE.md` for what that device offers.

## Status (2026-12-20)

Version `0.0.1-probe`. The app only reports what an ordinary app can reach: the standard NFC
feature, the NFC adapter and the `posrelay` socket. It sends nothing to any reader. On the unit
all three are unavailable, so card reading needs a system image change first.

## Build and run

```
tools/setup.sh                                  # once, from the repo root
tools/build.sh apps/knownfc
tools/install.sh -s <serial> --launch apps/knownfc/app/build/outputs/apk/debug/app-debug.apk
adb -s <serial> logcat -d | grep knownfc
```

Pinned: Gradle 9.9.4 (wrapper, with distribution checksum), Android Gradle Plugin 9.5.3,
`compileSdk` 36, build-tools 36.0.0, `minSdk`/`targetSdk` 35, JDK 21. Debug builds are signed
with the local debug key in `~/.android/debug.keystore`.
