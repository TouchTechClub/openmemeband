# Camera remote

Status: **not yet confirmed on hardware.** A test Band 10 (M2459B1, fw 3.2.7) never answered the read (`2/7`), so OpenMemeBand never offers this feature on the Band 10. The layout below applies to bands that do answer.

Notation: `T/S` means `Command.type = T`, `Command.subtype = S`. All messages are proto2. Protobuf commands go on channel 1, encrypted (see [transport.md](transport.md)).

## 1. Summary

The camera remote is **not a data channel**. It is a **Bluetooth HID shutter**:

1. The band must be bonded to the phone over Bluetooth Classic. A band used over SPP already is.
2. The phone switches the band's HID mode on with `2/8` (System field 15, `Camera.enabled = true`) and reads it with `2/7`.
3. From then on, the band's Camera app acts like a Bluetooth selfie button. It presses the shutter of **whatever camera app is open on the phone**.

No shutter event, no "camera app opened/closed" event, no preview stream and no photo ack is known to pass over the protobuf link.

## 2. Messages

### 2.1 Fields

| Message | Field | Type | Meaning |
|---|---|---|---|
| Command | 4 | System | as for every type-2 command |
| System | 15 | Camera | camera remote (HID) state |
| Camera | 1 | bool | enabled. Always write it, `false` included |

### 2.2 Commands

| Command | Direction | Body | Notes |
|---|---|---|---|
| `2/7` | phone → band | none | Read the state |
| `2/7` | band → phone | `System{15: Camera{1: enabled}}` | Answer |
| `2/8` | phone → band | `System{15: Camera{1: enabled}}` | Write the state |
| `2/8` | band → phone | status (field 100) | Ack. Whether the band also echoes the body is not known; treat both as an ack. |

Example: write "on" = `08 02 10 08 22 04 7a 02 08 01`.

On Android 9 and later the phone only writes `2/8` and then waits for the band's incoming HID connection (broadcast `android.bluetooth.input.profile.action.CONNECTION_STATE_CHANGED`). If the band is not in the phone's bonded list, bond it first.

## 3. What OpenMemeBand does

- **The switch.** Alerts & calls → Phone → **Camera remote** (`features/CameraRemoteSwitch.kt`, `ui/alerts/CameraRemoteRows.kt`).
- **Reading.** The app sends `2/7` once per connection, after the login settings reads (and when the screen opens, if that hasn't happened yet), with one retry after 5 s.
- **Showing.** The rows appear only once the band has answered `2/7`, in this session or an earlier one (remembered per band, `features/BandSupport.kt`). No answer or a refusal hides them. The Band 10 is on the list of models where the feature is never offered.
- **Writing.** Flipping the switch sends `2/8`, then reads `2/7` back after the ack, or after 5 s with no ack.
- **Nothing automatic.** The app never writes this setting on its own; at login it only reads it.
- **Open phone camera.** While the switch is on, this row opens the phone's camera app in photo mode (`MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA`).
- **Privacy.** No images or camera data pass through the app, and it needs no camera permission.

**Not built: an in-app camera screen.** The link carries no open, shutter or close events, so the app can't bring a camera screen up when the band's app opens, can't see the shutter press, and has nothing to ack. The phone's own camera app already reacts to the HID press.

## 4. Open questions

1. Which HID usage does a supporting band send? Volume-up (consumer control) is typical for selfie remotes. If it registers as a keyboard, Android hides the on-screen keyboard while the HID link is up.
2. Is the HID link up all the time once enabled, or only while the band's Camera app is open?
3. Does Android accept the band's incoming HID connection when the bond was made before HID was on? If not, re-pairing the band in Bluetooth settings may be needed.
4. Does the band send anything over SPP when its Camera app opens or the shutter is pressed? None is known. Unknown commands would show in the app's raw-command inspector.
