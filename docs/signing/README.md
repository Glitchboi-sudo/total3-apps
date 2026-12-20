# Signing identity for apps on the Clip Total 3

The system image decides whether an app may use the card readers by package name **and** signing
certificate (see `../DEVICE.md`). So every app that needs the readers is signed with one stable
key, not with the per-machine Android debug key, which changes whenever it is regenerated.

- Public certificate (hex-encoded DER): `total3apps-cert.hex`
- SHA-256: `ED:A6:F8:34:DD:38:4A:57:4E:7A:2B:48:6D:4D:01:26:7D:DE:E0:12:9E:C1:0D:C4:D7:00:49:1D:31:DE:98:E4`
- Subject `CN=total3-apps, O=iwakura.cc`, RSA 3072, valid until 2056-12-12. Created 2026-12-20.
- Keystore: `~/Library/Android/keys/total3-apps.jks` (PKCS12, alias `total3apps`, mode 600). It is
  not in git and must never be. Its password is in KeePass (`kpi`), entry
  "total3-apps firma Android (keystore)".

`tools/build.sh` signs with this key when the keystore exists; otherwise the build falls back to
the debug key and the image will treat the app as an ordinary untrusted app.

If the keystore is lost, apps signed with a new key stop being recognized until the image is
rebuilt with the new certificate. Keep a copy of the `.jks` somewhere safe.
