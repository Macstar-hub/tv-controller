# Changelog

## 4.2.10

### Mobile volume widget

- Added a resizable home-screen widget with volume down and up controls using the saved TV IP and connection code.
- Gave the widget a compact translucent background, the app name, matching larger buttons, and command status or connection errors.
- Widget volume presses count as manual control and stop an active Adaptive Volume session.

### Manual TV keyboard

- Added a **Keyboard** button to the mobile remote. It opens the phone keyboard on demand and sends English letters, digits, punctuation, spaces, Backspace, and Search/Enter through the existing Bluetooth HID connection.
- Supports typed edits and pasted ASCII text, and stops queued keystrokes when the keyboard closes or Bluetooth disconnects.
- Removed the experimental automatic search-field detection. The TV Agent does not need an update for this keyboard.
- Bluetooth HID keyboard reports use the TV's physical keyboard layout. Unicode text such as Persian is not sent by this implementation.

### Verification

- Built the mobile debug APK and ran mobile unit tests, including the printable ASCII HID mapping tests.
- The manual keyboard and widget were not verified on a physical phone and TV in this environment.

## 4.2.2

### Mobile sound cleanup

- Removed the experimental NLMS Sound Reference screen, session, DSP, microphone/reference transport, policy, and related unit tests from the mobile module.
- Reduced Sound Settings to Quiet Mode, Adaptive Volume on/off, and the configurable Maximum Adaptive Boost. The existing adaptive volume controller and background microphone service remain available.
- Removed the playback capture panel, calibration/history controls, CSV export, and duplicate volume rocker from the mobile Sound Settings screen.

### TV app shortcuts

- Replaced the mobile Message panel with YouTube, Zarfilm, and V2Ray shortcuts using the supplied icons.
- Added authenticated TV Agent commands to launch the matching installed app. The agent looks up launcher activities by known package or app label and reports an unavailable app instead of silently opening something else.

### v2rayNG VPN control and status

- Added V2Ray VPN On and Off buttons on mobile. TV Agent sends these commands to the exported v2rayNG Tasker receiver (`com.v2ray.ang`) and reports missing or unsupported installations.
- Added an authenticated TV VPN status endpoint and a mobile status indicator that refreshes every three seconds and after a VPN command. Unreachable or outdated TV Agents show an unavailable/update state instead of a stale status.
- The status reflects whether **any** Android VPN is active on the TV. Android does not expose the VPN owner's identity to TV Agent through this network check. A sent Start/Stop command does not itself confirm that v2rayNG connected or disconnected.

### Verification

- Built mobile and TV Agent debug APKs and ran mobile unit tests with Gradle 8.12 and Android Studio's bundled JDK.
- Device-level app launch, v2rayNG control, and VPN status were not verified on a physical TV.
