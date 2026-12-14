# GPlus Message Bridge

The Android TV app receives messages and media-volume commands from the Android phone app over the local network.

## Build

Open the project in Android Studio and sync Gradle. Build the two debug APKs with **Build → Generate Bundle(s) / APK(s) → Generate APK(s)**, or run:

```sh
./gradlew :tvagent:assembleDebug :mobile:assembleDebug
```

Install `tvagent-debug.apk` on the TV and `mobile-debug.apk` on the phone. Update both apps together.

## Use

1. Connect the TV and phone to the same trusted local network.
2. Open **GPlus TV Agent** on the TV and select **Start remote control**. Note the TV IP and connection code.
3. Enter both values in **GPlus Controller**, then tap **Volume +** or **Volume −**. You can also send a message, which appears when you open the TV app.
4. You can press Home on the TV and switch apps. The foreground service keeps listening while the TV is awake and connected. Select **Stop** in the TV app or its service notification to end the session.

After a TV reboot or force-stop, open the TV app and start it again. The controls adjust Android media volume. Fixed-volume audio output and some HDMI or external sound systems may require their own remote.

## Navigation

For **Back** and **Home**, open **GPlus TV Agent → Navigation settings**, enable **GPlus TV Navigation** under Accessibility, and start remote control. Existing installations retain the service setting.

The arrows and **OK** use Bluetooth HID directly from a compatible Android 9+ phone. In the phone app, select **Bluetooth remote → Pair new TV** and approve temporary discoverability. On the TV, open **Add accessory** and pair this phone. Back in the phone app, open **Bluetooth remote** again and select the paired TV. Keep the remote app in the foreground while using Bluetooth. If Android stops HID while the phone is locked or the app is in the background, the app reconnects to the last successfully connected TV when reopened. The volume, messages, Back, Home, and key report still use TV Agent over Wi-Fi.

## Mouse Pad

Install the updated builds on the phone and TV. Connect both devices to the same local network. In TV Agent, open **Navigation settings**, enable **GPlus TV Navigation** under Accessibility, and start remote control. On the phone, enter the TV IP and connection code. Tap **Mouse Pad** below Back and Home and rotate the phone to move the indicator drawn by TV Agent. Press **OK** to select the item under the pointer. Tap **Mouse Pad** again to hide it. Leaving the remote screen, backgrounding the phone app, or losing the Wi-Fi connection also stops the pointer.

The Wi-Fi pointer requires a phone with a gyroscope. With no TV IP and code configured, Mouse Pad can still use the native Bluetooth mouse on compatible TVs. With Mouse Pad off, **OK** selects the focused item through Bluetooth remote.

## Remote key diagnostics

With TV Agent running, open **Remote key test** on the TV and select **Start 20-second test**. Press the physical remote buttons one at a time. Testing records only events delivered to that screen while it has focus. It stops automatically after 20 seconds, 100 events, or when the screen loses focus. The completed report stays in memory and can be cleared on the TV. To copy it, use **TV connection → Get TV key report** in the phone app.

## Protocol

The TV listens on TCP port `8765`. `GET /health` returns `OK`. The requests below need the `X-Bridge-Code` header with the code displayed on the TV:

- `POST /volume/up` and `POST /volume/down` accept an empty body.
- `POST /navigation/back` and `POST /navigation/home` accept an empty body.
- `GET /diagnostics/keys` returns the completed key test or HTTP 204 if no report is available.
- `POST /message` accepts a UTF-8 plain-text body with `Content-Length`.

The connection uses HTTP for a trusted LAN. Keep port `8765` off the public internet.

## Sound Settings on the phone

Install the updated builds on both devices. On the mobile remote, enter the TV IP and code. Tap **Sound settings** or swipe left to open the second page. Tap **Remote** or swipe right to return. The TV screen and the existing remote, Bluetooth, navigation and messaging controls work as before.

- **Quiet Mode** sets the TV's native Android media-volume index to **6**. While the phone app is in the foreground, it checks the observed volume every few seconds and restores 6 after a manual change and the cooldown. Turn Quiet Mode off to make a manual change stick.
- **Adaptive Mode** uses the phone's foreground microphone after you grant permission. Keep the phone where you are listening and hold TV volume steady while it collects 30 measurements over about 30 seconds. Audio samples stay in memory on the phone and are discarded after measurement. The baseline stays fixed until recalibration. The microphone hears both the room and the TV.
- A sustained increase above +5 dB can add one native volume step above the calibration level. When the smoothed delta drops below +2 dB, the controller returns that step to the calibration level. The ceiling stays one step above that level, including during persistent noise, to prevent the TV from driving its own volume up. Commands respect the TV-reported range and a five-second cooldown. An observed manual TV change stops Adaptive Mode so the user's setting takes precedence.
- Leaving the foreground stops Adaptive Mode and releases the microphone. Enable Adaptive Mode again to start a new session. Turning off either mode returns to Manual and leaves the TV at its current volume. Use **Restart calibration** while Adaptive Mode is active and **Recent measurements and decisions** to inspect the local session.

The existing authenticated protocol also provides `GET /volume` and `POST /volume/set/<index>`. Status and successful writes return `current,min,max,adjustable`. A write may include `X-Expected-Volume`. If that value differs from TV readback, the Agent returns HTTP 412 with the current snapshot before attempting a write.

### Build and install for real-device validation

Run on a machine with the Android SDK and ADB configured. Connect the phone via USB debugging and the TV via its developer settings and ADB connection, then identify the two serials with `adb devices -l`. Substitute the printed identifiers for `PHONE_SERIAL` and `TV_SERIAL`.

```sh
./gradlew :mobile:testDebugUnitTest :mobile:assembleDebug :tvagent:assembleDebug
adb -s PHONE_SERIAL install -r mobile/build/outputs/apk/debug/mobile-debug.apk
adb -s TV_SERIAL install -r tvagent/build/outputs/apk/debug/tvagent-debug.apk
```

Open TV Agent and start remote control after installing. Confirm the phone and TV share a LAN, then start real TV playback. Use the actual phone microphone and the TV's real audio output for this checklist.

1. In Sound Settings, check that the displayed native media volume agrees with the TV. Enable Quiet Mode at a higher volume and verify a readback of exactly 6.
2. While Quiet is active, raise the room noise. Verify the microphone remains stopped and volume stays at 6. Change the volume with the TV remote and verify restoration after readback and cooldown.
3. Turn Quiet off, choose Adaptive, and grant microphone access. Verify Quiet turns off and the microphone status changes to recording.
4. Keep playback level and room sound stable for about 30 seconds. Verify calibration progresses and the controller reports no adjustments until calibration completes.
5. Increase ambient sound for several seconds using a separate sound source. Verify the measured level and smoothed delta increase.
6. With headroom in the TV volume range, verify sustained delta above +5 dB raises the TV by one step, with readback and a five-second cooldown.
7. Keep the TV playing and the elevated noise steady. Verify TV sound does not trigger a second increase. Record the measured and smoothed levels in Diagnostics.
8. Remove the ambient sound. Verify that once the delta drops below +2 dB, volume returns one step toward the calibration level. If TV audio dominates the mic reading, move the phone to the listening position and recalibrate.
9. During Adaptive Mode, change volume with the physical TV remote and then with the mobile remote. Verify the chosen level persists and Adaptive turns off after the manual change.
10. Turn Adaptive off, then repeat by backgrounding the phone app. Verify recording stops, the current TV volume stays unchanged, and Adaptive requires explicit reactivation.
11. In Android app settings revoke microphone access. Decline the next microphone request, and verify that the phone shows the permission error, remains in Manual mode and sends no automatic volume command.
12. Stop TV Agent or disconnect the TV while Adaptive is active. Verify recording and automatic control stop with an error. Verify Quiet activation reports connection failure while disconnected and works again when explicitly selected after reconnecting.
