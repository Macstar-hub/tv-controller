---
type: "architecture"
date: "2026-12-27T18:41:41.613705+00:00"
question: "How does the 4.2.10 manual TV keyboard send text?"
contributor: "graphify"
outcome: "useful"
---

# Q: How does the 4.2.10 manual TV keyboard send text?

## Answer

The mobile remote opens its EditText only when Keyboard is tapped. ManualTvKeyboard converts committed ASCII edits to USB HID keyboard usages via KeyboardStrokes and queues Bluetooth keyboard reports in BluetoothDpad. Search sends Enter; closing the keyboard or losing Bluetooth clears queued reports. TV Agent and Accessibility search detection are not involved. Unicode text such as Persian is unsupported by this HID mapping.

## Outcome

- Signal: useful