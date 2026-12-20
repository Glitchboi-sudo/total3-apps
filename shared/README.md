# shared

Modules any Total 3 app can include.

## posil

Pure-Kotlin client for the device's peripherals, written from the firmware project's developer
guide: the POSIL wire codec and session (`Posil`, `PosilClient`), the thermal printer job
(`Printer`), the front display frame format (`FrontPanel`) and the card readers (`Picc`
contactless, `Icc` contact chip, both at APDU level). No `android.*` types, so its tests
run on the host. Commands are limited to an allow-list; PED, PIN and key commands are not in it.

Include it from an app's `settings.gradle.kts`:

```kotlin
include(":posil")
project(":posil").projectDir = file("../../shared/posil")
```

On the device, connect a `LocalSocket` to `posrelay` (reserved namespace) and hand its streams to
`PosilClient`. The system image must admit the app; see `docs/DEVICE.md`.

Reading a card (off the main thread; the reader is released and closed whatever the block does):

```kotlin
PosilClient(socket.inputStream, socket.outputStream).use { client ->
    client.start()
    val chip = Icc.readIfPresent(client) { atr, channel -> channel.exchange(selectApdu) }  // null: empty slot
    val tap = Picc.read(client, waitMs = 30_000) { target, channel -> channel.exchange(selectApdu) }
}
```

`Picc.read` throws `ReaderException` (no card, several cards, reader did not open, cancelled).
`channel.exchange` returns the answer with its status word, or `null` when the card is silent.
`Apdu.refusal` blocks PIN, authentication and cryptogram commands before they leave. A card's
answers can hold cardholder data: do not log them, and truncate card numbers before showing or
storing anything. MIFARE and raw commands (69-75) are not on the allow-list.

Status: verified against the guide's byte-exact examples and an in-process fake daemon only.
**Not yet run against the real hardware.**
