# shared

Modules any Total 3 app can include.

## posil

Pure-Kotlin client for the device's peripherals, written from the firmware project's developer
guide: the POSIL wire codec and session (`Posil`, `PosilClient`), the thermal printer job
(`Printer`) and the front display frame format (`FrontPanel`). No `android.*` types, so its tests
run on the host. Commands are limited to an allow-list; PED, PIN and key commands are not in it.

Include it from an app's `settings.gradle.kts`:

```kotlin
include(":posil")
project(":posil").projectDir = file("../../shared/posil")
```

On the device, connect a `LocalSocket` to `posrelay` (reserved namespace) and hand its streams to
`PosilClient`. The system image must admit the app; see `docs/DEVICE.md`.

Status: verified against the guide's byte-exact examples and an in-process fake daemon only.
**Not yet run against the real hardware.**
