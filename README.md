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
3. Enter both values in **GPlus Controller**, then tap **Volume +** or **Volume −**. The app also provides YouTube, Zarfilm, and V2Ray shortcuts.
4. You can press Home on the TV and switch apps. The foreground service keeps listening while the TV is awake and connected. Select **Stop** in the TV app or its service notification to end the session.

After a TV reboot or force-stop, open the TV app and start it again. The controls adjust Android media volume. Fixed-volume audio output and some HDMI or external sound systems may require their own remote.

### Phone home-screen widget

After successfully controlling the TV once in the phone app, add **GPlus Controller → TV Volume** from your Android launcher's widget picker. Tap **−** or **+** to adjust the TV media volume without opening the app. The widget uses the last saved TV IP and connection code and shows a short result or connection error after each tap. The TV Agent must be running and reachable on the same local network.

## Navigation

For **Back** and **Home**, open **GPlus TV Agent → Navigation settings**, enable **GPlus TV Navigation** under Accessibility, and start remote control. Existing installations retain the service setting.

The arrows and **OK** use Bluetooth HID directly from a compatible Android 9+ phone. In the phone app, select **Bluetooth remote → Pair new TV** and approve temporary discoverability. On the TV, open **Add accessory** and pair this phone. Back in the phone app, open **Bluetooth remote** again and select the paired TV. The phone saves the last successfully connected TV. The **Bluetooth remote** notification keeps the HID session active when you lock the phone or switch apps. Use **Disconnect** in the notification or the Bluetooth remote picker to end the session. A disconnect keeps the saved TV and disables automatic restoration until you select a TV again. If Android or the TV drops the link, the app uses the saved pairing to recover where supported. To test, connect once, lock the phone, switch back to the app, and verify that the connection stays active and the arrows still work without choosing the TV again. The volume, messages, Back, Home, and key report still use TV Agent over Wi-Fi.

## TV keyboard

Connect the phone to the TV through **Bluetooth remote**. Select the search box or another text field on the TV, then tap **Keyboard** on the phone remote. The phone keyboard opens and sends typed English letters, digits, punctuation, spaces, deletions, and the Search/Enter key as Bluetooth keyboard reports. Tap **Close Keyboard** to finish. The keyboard works without TV app search detection or Accessibility. The phone and TV must remain paired and connected over Bluetooth. Unicode characters such as Persian require a matching TV keyboard layout or a separate TV input method and are not sent by this Bluetooth HID keyboard.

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
- **Adaptive Mode** starts a microphone foreground service after permission is granted. Keep the phone where you are listening and hold TV volume steady during the 30-second calibration. The baseline uses the median of 300 windows and stays fixed until recalibration. Audio windows are processed on the phone and discarded.
- Adaptive v2 uses 100 ms microphone windows, a three-window median, a fast EMA (0.45), and a slow EMA (0.10). It checks decisions every 250 ms. A rise to +3 dB with approximately 300 ms of sustained evidence can add one volume step. Filtering, the decision interval and the network affect when that step is heard. The increase cooldown is 1 second.
- A fall to +1 dB or below on the slow estimate must persist for 3 seconds. Each decrease removes one added step, with an independent three-second decrease cooldown. The controller returns toward the calibration volume.
- Use **Sound Settings → Maximum Adaptive boost** to select a saved limit from +1 to +10 steps above calibration. The default is +3 steps. The TV's native range also limits the boost. Lowering the setting during an active boost returns the volume to the new limit one step at a time.
- Each change uses TV readback and a 650 ms settling period. The phone hears room noise and TV audio together, so further increases require stronger evidence from before the first increase (+6 dB for the second step, +9 dB for the third and later steps), together with sustained high noise. A detected manual TV change stops Adaptive Mode and preserves the user's level.
- Enable Adaptive Mode from **Sound Settings** while the app is visible. The same session continues when you switch apps or lock the phone. The **Adaptive Volume** notification indicates active monitoring and provides **Stop** when Android shows the notification. You can also stop Adaptive Mode from Sound Settings. Both actions release the microphone and leave the TV at its current volume.
- Selecting Quiet Mode, using manual volume, losing the TV connection, or losing microphone access stops Adaptive Mode. If Android stops the service or the app is force-stopped, open Sound Settings to start a new session. Use **Restart calibration** while Adaptive Mode is active and **Recent measurements and decisions** to inspect the local session.

In **Sound Settings → Diagnostics**, use **Recent measurements and decisions** for a quick view or **Export adaptive log (CSV)** to save a report. The app logs a sample every 500 ms during Adaptive Mode, including while locked. Each row includes the phone's local timestamp and UTC offset, microphone level in dBFS, calibration baseline, fast and slow estimates, the last volume confirmed by the TV and its readback age, and the decision reason. Volume commands and acknowledgements have separate rows. The app keeps the latest two rotating log files (up to about 1 MiB total) in private storage. The CSV contains measurements, no audio recordings.

To diagnose a lack of response, keep the second phone quiet until calibration ends. Then play steady sound nearby for several seconds, note the time, and export the CSV. Compare `raw_dbfs` and `fast_delta_db` with `baseline_dbfs` and `increase_threshold_db`, then check `detail`, `requested_tv_volume`, and the TV readback rows. dBFS measures the microphone input relative to its full scale.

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
5. With real TV playback steady, make a short sharp noise and confirm that it produces no increase. Then raise ambient noise with a separate sound source and watch the raw level, fast EMA, slow EMA, and noise deltas in Diagnostics.
6. With volume headroom, verify that a sustained fast delta of +3 dB raises the TV one step. Confirm the settling indicator and one-second increase cooldown. Measure the actual response on the phone and TV since the filter and network add delay.
7. Start a freshly calibrated run and introduce stronger independent room noise. Noise already present before the first adjustment at +6 or +9 dB can allow further changes, one step at a time with the increase cooldown. Remove the independent source and try ordinary TV playback at the higher volume. Verify that TV output after the first step cannot unlock a higher gain tier. Repeat with +10 selected and check that the configured and native ceilings both apply. Lower the setting while Adaptive is boosted and verify one-step returns to the new limit.
8. Remove the ambient noise and watch the slow delta settle to +1 dB or lower. Verify that a brief dip causes no decrease and sustained low noise for three seconds brings the volume down by one step. Verify the three-second decrease cooldown and the return to the original calibration volume after any additional steps. If continued TV playback dominates the mic reading, move the phone to the listening position and recalibrate.
9. During Adaptive Mode, change volume with the physical TV remote and then with the mobile remote. Verify the chosen level persists and Adaptive turns off after the manual change.
10. Enable Adaptive, confirm that it is recording, then lock the phone or switch apps before calibration completes. Verify that calibration continues and the same baseline is retained after unlocking. After calibration, generate sustained room noise with the phone locked and verify that the TV volume changes. Remove the noise to check slow release. Use **Stop** in the notification and confirm recording and automatic changes stop while the TV keeps its current level. Repeat with the off toggle and Quiet Mode. If Android has hidden the notification, use the Sound Settings toggle.
11. In Android app settings revoke microphone access. Decline the next microphone request, and verify that the phone shows the permission error, remains in Manual mode and sends no automatic volume command.
12. Stop TV Agent or disconnect the TV while Adaptive is active. Verify recording and automatic control stop with an error. Verify Quiet activation reports connection failure while disconnected and works again when explicitly selected after reconnecting.

## TV Audio Playback Capture POC

This test runs inside the existing TV Agent and displays diagnostics in **Sound Settings → TV Audio Playback Capture** on the phone. The TV needs Android 10 (API 29) or later. The probe is intended for GPlus 720N running Android 11 (API 30).

Build and install the two APKs. For USB installation on the TV, copy `tvagent-debug.apk` to a USB drive, open the installer on the TV, and authorize installation if prompted. For ADB, substitute the serials from `adb devices -l`.

```sh
./gradlew :tvagent:assembleDebug :mobile:assembleDebug
adb -s TV_SERIAL install -r tvagent/build/outputs/apk/debug/tvagent-debug.apk
adb -s PHONE_SERIAL install -r mobile/build/outputs/apk/debug/mobile-debug.apk
```

Connect both devices to the same network. Open TV Agent, start remote control, and enter the TV IP and code in the phone app. Tap **Start capture** in the phone's Sound Settings. On the TV, use the D-pad to select **Approve / start audio capture** in TV Agent and approve Android's audio permission and MediaProjection prompts. The app captures digital playback using 48 kHz mono PCM16 for MEDIA and GAME usage, then sends only numeric measurements and diagnostics to the phone. The **Stop capture** controls on the phone and TV, and the TV capture notification, end the test.

1. **YouTube**. Start capture, open YouTube on the TV, and play a video. Check whether PCM frames accumulate and whether RMS, Peak, and the meter respond to playback. Use **Copy diagnostics** to record the result.
2. **Mute**. Keep the video playing and mute the TV. Record what happens to RMS and Peak. The captured PCM may come from before the TV applies hardware volume or mute.
3. **Pause**. Pause the video while capture stays active. Check whether the newest PCM windows become silent. Resume playback and check again.
4. **Revoke**. If the TV exposes the system capture control, stop MediaProjection there. Verify the phone reports the revocation and the frame count stops increasing. Repeat with **Stop capture** in the app.
5. **Other apps**. Repeat with another media app, noting which app and content were played. Capture policy, playback usage, protected content, and TV firmware can affect each result.

`AudioRecord initialized: Yes` confirms initialization. An increasing frame count confirms PCM reads, which may contain silence. Evidence of playback capture requires non-zero samples that track playback and pause in the app being tested. The probe cannot identify the app that contributed to the eligible audio mix.

If the phone cannot load diagnostics, check the TV Agent version, network, and connection code. If initialization fails, use **Copy diagnostics** to inspect the TV API level and the last error. If frames accumulate but the meter reads zero during playback, check that content is playing and try another eligible app or video. A successful result on one app or one video does not establish support for all content.

## Adaptive Volume - Sound Reference (experimental)

The existing **Adaptive Mode** is the default. The separate **Sound Settings → Adaptive Volume - Sound Reference** screen runs a foreground-only diagnostic session. Starting this test stops legacy Adaptive Mode if it was listening. Use the existing toggle to switch back. Quiet Mode suppresses experimental suggestions. This experiment reads TV volume and displays suggestions only.

1. Install the two updated APKs and start TV Agent remote control. Approve **Audio Playback Capture** from TV Agent and wait for it to start.
2. Select **Toggle LAN sound reference** on the TV to allow PCM reference sharing for that playback capture session, then return to the media app. Each new playback capture requires opting in again.
3. On the mobile diagnostics screen, select **Start diagnostic test** and grant microphone access. Keep the phone in a fixed listening position. Start in a quiet room so the filter can converge and measure the residual noise floor.
4. Select the matching **Scenario** before each trial, then use **Copy test measurements** to collect the timestamped metrics. When changing TV volume, compare the pre-change ambient estimate to the result after the **relearning** period. Exit the screen to stop microphone capture and network polling, or stop Playback Capture on the TV to revoke the reference. The mobile app retains the recent diagnostic rows until the screen is closed.

Test each scenario separately.

| Scenario | Check |
| --- | --- |
| TV playing, quiet room | A stable delay and lower residual than the microphone alone |
| Talking near the phone | The residual increases during speech if synchronization remains reliable |
| Background noise | Sustained residual increase and a proposed step after the persistence period |
| Change TV volume while playing | Suggestions pause while the filter relearns. A gain change alone should not keep the ambient estimate elevated |
| Mute TV while playing | A digital reference can remain present. Weak microphone or echo evidence should suspend proposals |
| Pause playback | Silent or low TV PCM suspends ambient estimation |
| Stop playback | Reference becomes unavailable or silent and no proposal is shown |
| Sudden transient | Inspect the residual spike and verify there is no immediate increase |
| Interrupt and restore reference | Turn off LAN sound reference, verify the hold, then re-enable and verify relearning |

Both inputs are 48 kHz mono PCM16. TV Agent shares only a short in-memory PCM tail via the existing authenticated local network. Use a trusted LAN since its existing HTTP transport is cleartext. The phone aligns device monotonic clocks from low-latency requests, buffers the mic stream behind the reference, searches for correlation, and downsamples both streams with a low-pass FIR filter to 8 kHz. A 96-tap normalized least-mean-squares (NLMS) adaptive filter estimates a linear echo path. WebRTC APM exposes the reverse and capture streams through a native C++ API and would require wiring JNI and Android ABI builds into this project. The experimental Kotlin path adds no native or external dependency.

The delay includes capture and playback buffering and is approximate. Large room reverberation, clipping, nonlinear TV processing, unstable clocks, highly periodic audio, movement, or loud speech can prevent reliable cancellation. The correlation and echo-reduction values are diagnostic estimates. Evidence of convergence and actual suppression must be checked on the TV and phone. No raw samples are written to disk.
