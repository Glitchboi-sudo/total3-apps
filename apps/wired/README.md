# Wired: the Clip Total 3 as a Wi-Fi access point

Status (2026-12-20): **probe only**, version `0.0.1`. The app reports, on screen and in logcat
(tag `wired`), which hotspot calls it is allowed to make as installed.

Measured as an ordinary app on AOSP 15:

- May observe: `TetheringManager.registerTetheringEventCallback` (supported, upstream, tethered
  interfaces, client count) and `WifiManager.isWifiApEnabled`.
- May not control: `startTethering` is a blocked hidden API (with or without the modify-settings
  app-op), and reading or setting the hotspot's name and passphrase needs `OVERRIDE_WIFI_CONFIG`.

So the real app has to be installed by the system image as a privileged app with
`TETHER_PRIVILEGED`, `OVERRIDE_WIFI_CONFIG` and a hidden-API exemption. That is a request to the
firmware owner; nothing here changes the image.

```
tools/build.sh apps/wired
tools/install.sh -s <serial> --launch apps/wired/app/build/outputs/apk/debug/app-debug.apk
adb -s <serial> logcat -d -s wired:I
# try to switch tethering (expected to be refused for an ordinary app):
adb -s <serial> shell am start -n cc.iwakura.wired/.MainActivity --ez start true
```

Planned features, following the hotspot of the house's PocketTerm: on/off with a warning,
`Total3-XXXX` network name, random 12-character passphrase, join QR (also printed and shown on
the front display), connected clients, band choice, and the actual upstream.
