---
type: "query"
date: "2026-12-19T18:08:42.907922+00:00"
question: "Which transports own TV navigation, Bluetooth, and playback diagnostics?"
contributor: "graphify"
outcome: "useful"
source_nodes: ["MainActivity", "LanServer", "TvBridgeService", "TvPointerService", "PlaybackCaptureService", "BluetoothRemoteSession", "BluetoothRemoteService"]
---

# Q: Which transports own TV navigation, Bluetooth, and playback diagnostics?

## Answer

The mobile MainActivity hosts the remote and Sound Settings. TvBridgeService and LanServer route authenticated HTTP commands to stream volume, TvPointerService, and Playback Capture diagnostics. BluetoothRemoteSession and BluetoothRemoteService keep the paired TV HID link outside the Activity lifecycle. PlaybackCaptureService uses TV-side MediaProjection consent and captures digital playback. The experimental Sound Reference PCM stream additionally requires opting in on the TV for the current capture.

## Outcome

- Signal: useful

## Source Nodes

- MainActivity
- LanServer
- TvBridgeService
- TvPointerService
- PlaybackCaptureService
- BluetoothRemoteSession
- BluetoothRemoteService