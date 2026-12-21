# Wired: the Clip Total 3 as a Wi-Fi access point

<img src="../../docs/icons/wired.png" width="96" alt="Wired icon">

One screen: the hotspot's state, how to join it (network name, passphrase and a QR code), who is
connected, and which network their traffic leaves through.

Status (2026-12-21), version `0.1.1`: working on a unit whose image installs it as a privileged
app. Installed as an ordinary app it only shows the live state and a shortcut to the system's own
hotspot settings.

## What Android allows (measured on the unit, AOSP 15)

| | Ordinary app | Privileged app |
|---|---|---|
| Watch state, upstream and client count | yes | yes |
| Switch the hotspot on and off (`TetheringManager`) | no, blocked hidden API | yes |
| Read or set name, passphrase and band (`SoftApConfiguration`) | no, `SecurityException` | yes |

Verified as a privileged app: on, off, first-use name and passphrase, a new passphrase, 2.4 GHz
(channel at 2412 MHz) and 5 GHz (5805 MHz), the mobile network as upstream, and the on-screen QR
decoded back from a screenshot. An update installed with `adb install -r` and the same signature
keeps the privileges. **Not verified yet:** a real client joining by QR and browsing, and the
list of connected devices.

The privileged install needs `TETHER_PRIVILEGED`, `OVERRIDE_WIFI_CONFIG` and a hidden-API
exemption (see `docs/INSTALL.md`). The image enforces its privileged-permission list, so the
manifest must request exactly the privileged permissions that list names.

## Features

- On and off, with a confirmation that warns when a Wi-Fi client connection will be dropped (the
  radio cannot be client and access point at once).
- Network name `Total3-XXXX` (four random hex digits kept by the app, not a hardware address).
- Random 12-character passphrase without look-alike characters; a new one on request while off.
- Join QR (`WIFI:T:WPA;S:…;P:…;;`), black on white, whole pixels per module.
- 2.4 GHz or 5 GHz.
- Connected devices with the name they announce and their address.
- The network the clients really go out through, or a clear "no way out".

The passphrase is shown on screen because it is the device's own network; it is never logged.

Not here yet: sending the clients through a VPN (needs a routing helper in the image), printing
the QR and showing it on the front display.

## Build, install, test

```
tools/build.sh apps/wired                       # debug APK
tools/build.sh apps/wired assembleRelease       # release APK, the one the image installs
tools/build.sh apps/wired :app:testDebugUnitTest
tools/install.sh -s <serial> --launch apps/wired/app/build/outputs/apk/debug/app-debug.apk
adb -s <serial> logcat -d -s wired
```

Host tests cover the name, the passphrase, the join text and the QR (decoded back with a reader).
