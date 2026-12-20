# Sigint: knowNFC for Android (Clip Total 3)

Android version of knowNFC (the desktop app in `~/Code/knowNFC`), built for one device: the Clip
Total 3 (Kozen K1352) running AOSP 15. See `../../docs/DEVICE.md` for what that device offers.

## Status (2026-12-20)

Version `0.2.0`. The app is shown on the device as **Sigint** (user request, 2026-12-20); the package id stays `cc.iwakura.knownfc` because the system image will admit the app by that id.

- Opens knowNFC backups (and `nfcprobe` FeliCa dumps) and shows the same reports as the desktop
  app. The decoding is the desktop's Rust code, built as a native library (`core/`).
- Shows whether the device's reader is reachable. On the current system image it is not, so
  **the app cannot read a card yet**; that needs the image to admit this package and certificate
  (`../../docs/DEVICE.md`, `../../docs/signing/README.md`).

The look follows the desktop's "Pulso" palette with hard edges: cut-corner plates, a grid
backdrop and the Chakra Petch typeface (bundled, SIL OFL 1.1, `licenses/ChakraPetch-OFL.txt`).
The core hands the UI typed sections (`fields`, `pairs`, `ledger`, `notes`), so money movements
are rows, not fixed-width text.

## Layout

- `app/`: Kotlin UI (`MainActivity`), look (`Pulso`), reader access check (`Reader`), JNI declarations (`Core`).
- `core/`: Rust crate `knownfc-core`. It compiles knowNFC's library modules from the desktop
  checkout, which must be at `~/Code/knowNFC` (a sibling of this repository), without modifying
  it. `src/present.rs` turns a capture into sections; `src/android.rs` is the JNI bridge.

## Build and run

```
tools/setup.sh                                  # once, from the repo root; rustup must be installed
tools/build.sh apps/knownfc                     # also cross-compiles core/ for arm64
tools/install.sh -s <serial> --launch apps/knownfc/app/build/outputs/apk/debug/app-debug.apk
adb -s <serial> logcat -d | grep knownfc
```

Try it without a reader:

```
(cd apps/knownfc/core && cargo test && cargo run --example synthetic_backups -- ../../../data/synthetic)
adb -s <serial> push data/synthetic/. /sdcard/Android/data/cc.iwakura.knownfc/files/backups/
```

Pinned: Gradle 9.9.4 (wrapper, with distribution checksum), Android Gradle Plugin 9.5.3,
`compileSdk` 36, build-tools 36.0.0, `minSdk`/`targetSdk` 35, JDK 21, NDK 27.3.13750724,
Rust 1.100.1. Builds are signed with the stable key when it is present on the machine.
