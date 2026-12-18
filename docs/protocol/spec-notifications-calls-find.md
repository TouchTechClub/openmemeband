# Notifications, calls, find band / find phone, silent mode

**Confirmed on a Band 10** (fw 3.2.7): notifications sent with 7/0, including the "Open on phone" button; incoming calls with reject and mute; the call quick-reply flow (7/12, 7/13, and the 7/2 that follows it); the band's status echo for 2/18. Everything else here is **not yet confirmed on hardware** unless a section says otherwise.

Notation:
- `T/S` means `Command.type = T`, `Command.subtype = S`.
- "phone → band" and "band → phone" give the direction.
- All messages are proto2. Send fields whose value is zero or empty explicitly where noted, because the band may check that the field is present.
- Transport, login and channel framing are in [transport.md](transport.md). Protobuf commands go on channel 1, encrypted (opcode 2).

## 0. Command fields used here

| Command field | Type | Used by |
|---|---|---|
| 1 | uint32 type | all |
| 2 | uint32 subtype | all |
| 4 | System | find band, find phone, silent mode, DND (type 2) |
| 9 | Notification | notifications, calls, canned replies, icons (type 7) |
| 24 | DataUpload | icon upload handshake (type 22) |
| 100 | uint32 status | 0 = success in some acks from the band |

## 1. Notifications (type 7)

### 1.1 Subtypes of type 7

| Subtype | Label | Direction | Notification field used |
|---|---|---|---|
| 0 | NOTIFICATION_SEND | phone → band | 3 (`Notification2`) |
| 1 | NOTIFICATION_DISMISS | both | 4 (`NotificationDismiss`) |
| 2 | CALL_REJECT | band → phone | none |
| 5 | INCOMING_CALL_MUTE | band → phone (mute tapped on the call screen); phone → band (see §2.3) | none |
| 6 | SCREEN_ON_ON_NOTIFICATIONS_GET | phone → band (empty); band → phone (answer) | 7 (bool) |
| 7 | SCREEN_ON_ON_NOTIFICATIONS_SET | phone → band | 7 (bool) |
| 8 | OPEN_ON_PHONE | band → phone | 2 (`NotificationId`) |
| 9 | CANNED_MESSAGES_GET | phone → band (request); band → phone (answer) | 8 (request flag), 9 (`ReplyMsg`) |
| 12 | CANNED_MESSAGES_SET | phone → band | 9 (`ReplyMsg`) |
| 13 | CALL_REPLY_SEND (SMS quick reply) | band → phone | 12 (`NotificationReply`) |
| 14 | REPLY_RESULT | phone → band | 13 (SMS reply result) or 11 (notification action reply result), see §2.3 |
| 15 | NOTIFICATION_ICON_REQUEST | both (see 1.4) | 14 phone → band, 15 band → phone |
| 16 | NOTIFICATION_ICON_QUERY | band → phone | 16 (`NotificationIconPackage`) |

Subtypes 3, 4, 10 and 11 have no known use. Whether one of them is "accept call" or a notification action is not known.

### 1.2 Message `Notification` (Command field 9)

| # | Name | Type | Notes |
|---|---|---|---|
| 2 | openOnPhone | NotificationId | band → phone, with 7/8 |
| 3 | notification2 | Notification2 | wrapper for a new notification or call, with 7/0 |
| 4 | notificationDismiss | NotificationDismiss | 7/1, both directions |
| 7 | screenOnOnNotifications | bool | 7/6 answer, 7/7 set |
| 8 | cannedRequest (unknown8) | uint32 | phone sets 1 when it sends 7/9 |
| 9 | cannedMessages | ReplyMsg | 7/9 answer, 7/12 set |
| 12 | notificationReply | NotificationReply | 7/13 |
| 11 | actionReplyResult | int32 | 7/14 after a reply to a notification action: 0 = ok, 2 = notification not found, 4 = failed. Not used by OpenMemeBand (§1.6) |
| 13 | smsReplyResult | int32 | 7/14 after an SMS quick reply: 0 = ok, 4 = failed (§2.3) |
| 14 | iconReply | NotificationIconPackage | phone → band, 7/15 |
| 15 | iconRequest | NotificationIconRequest | band → phone, 7/15 |
| 16 | iconQuery | NotificationIconPackage | band → phone, 7/16 |

`Notification2` has only one field: 1 = `Notification3`. The extra wrapping is required.

### 1.3 Sending a notification: 7/0, `Notification3`

Status: confirmed on a Band 10.

| # | Name | Type | Required? | Value |
|---|---|---|---|---|
| 1 | package | string | yes | Source app package, e.g. `com.whatsapp`. Use the companion app's own package if unknown. The band uses it to look up the icon. |
| 2 | appName | string | **yes** | App label shown on the band. Always send it, with a fallback such as `"UNKNOWN"`, because the band may show nothing without it. |
| 3 | title | string | yes, may be `""` | Sender or conversation name. Prefer the sender and fall back to the title. |
| 4 | unknown4 | string | send `""` | Always sent empty. Meaning unknown (maybe subtitle or category). |
| 5 | body | string | **yes, may be `""`** | Message text. The band may show nothing without a body, so always send it, even if empty. |
| 6 | timestamp | string | yes | Local wall-clock time as `yyyyMMdd'T'HHmmss`, e.g. `20261113T142530`. No zone or offset. Use the notification's post time. |
| 7 | id | uint32 | yes | The phone's handle for this notification. The band returns it on dismiss and open. Values must be unique and stable while the notification is live. |
| 8 | callType | enum | calls only | 1 = incoming call (see §2), 3 = outgoing call. Values 4 and 5 exist; their meaning is not known. Leave unset for normal notifications. On the wire, 1 is the same byte as a `true` bool. |
| 11 | repliesAllowed | bool | calls only | Shows quick SMS replies on the call screen. It does nothing for normal notifications (§1.6). |
| 12 | key | string | optional | The Android `StatusBarNotification.getKey()` string, shaped `user|package|id|tag|uid` (e.g. `0|com.foo|123|null|10234`). Needed for "open on phone". |
| 13 | openOnPhone | bool | optional | `true` shows an "Open on phone" button. Only works when `key` is set. |

No known field of 7/0 selects a vibration pattern ([spec-vibration.md](spec-vibration.md) §6).

How to implement:
- Use your own positive, increasing `int` counter for `id`, not Android's notification id, which may be negative or reused. Keep a map `id → (package, key, sbn key)`, bounded at about 128 entries, for dismiss and open.
- Keep a list of about 32 recently sent package names. The band truncates package names when it sends them back (see 1.4 and 1.5).
- Apply your own text rules (strip control characters, transliterate if needed) before filling title and body.
- Whether the band answers 7/0 with a `status` ack is not yet confirmed on hardware. If one arrives, accept and ignore it; don't treat it as unknown.

**Size limits: not yet confirmed on hardware.** Suggested:
- truncate the body to about 512 UTF-8 bytes and the title and app name to about 64 bytes, on code-point boundaries;
- the whole Command must fit one channel-1 message (the negotiated max packet size is about 64 KB, so this is not a real limit);
- the band display is 212×520, so long text is cut by the UI anyway.

### 1.4 App icons

The band caches one icon per package. When it shows a notification from a package with no cached icon, it starts the flow below. Exactly when the band asks (first notification only, or also after a cache flush or firmware update) is not known. The icon must be stored on the band, because it cannot be put in the notification itself.

| Step | Direction | Command | Payload |
|---|---|---|---|
| 1 | band → phone | 7/16 | `iconQuery` (field 16) = `NotificationIconPackage{1: package}`. **The package may be truncated.** |
| 2 | phone → band | 7/15 | `iconReply` (field 14) = `NotificationIconPackage{1: full package}`, only if the phone has an icon. If it doesn't, send nothing; the band keeps its generic icon. |
| 3 | band → phone | 7/15 | `iconRequest` (field 15) = `NotificationIconRequest`, see below. |
| 4 | phone → band | 22/0 | `DataUpload{1: DataUploadRequest{1: type = 50, 2: md5 (16 bytes) of raw pixels, 3: size in bytes}}` |
| 5 | band → phone | 22/0 | `DataUpload{2: DataUploadAck{1: md5, 2: errno, 4: resumePosition, 5: chunkSize}}`. If `errno != 0`, abort. If `chunkSize` is absent, use 4096. |
| 6 | phone → band | channel 2 frames | The upload blob, see below. |

`NotificationIconRequest` fields:
- 1 = status (uint32). Only 0 means "go ahead"; ignore the request otherwise.
- 2 = pixelFormat (uint32).
- 3 = size (uint32). The icon is a square, `size × size` pixels.

Pixel formats (raw pixels, row-major, top-left first, no header or compression):

| Value | Format | Bytes per pixel | Layout |
|---|---|---|---|
| 0 | RGB565 LE | 2 | `r5 g6 b5` packed into a u16, little-endian |
| 1 | RGB565 BE | 2 | the same u16, big-endian (byte order not yet confirmed on hardware) |
| 2 | XRGB8888 LE | 4 | ARGB int written little-endian (B, G, R, A byte order) |
| 3 | ARGB8888 LE | 4 | the same as 2, with alpha used |
| 7 | ARGB8565 LE | 3 | RGB565 u16 LE followed by one alpha byte |
| 8 | ABGR8565 LE | 3 | the same as 7 with R and B swapped in the u16 |

Which `pixelFormat` and `size` the Band 10 asks for is not yet confirmed. Log the first request and support all six.

**Upload blob (bulk-data channel 2, opcode 1 = plaintext, not encrypted):**
1. Build `inner = 0x00 | type u8 (50) | md5[16] | length u32 LE | pixels[resumePosition..]`, where `length` is the number of pixel bytes that follow (`size − resumePosition`; the full size when starting from 0). The md5 is always over all the pixels. Resuming is not yet confirmed on hardware ([spec-watchfaces-apps.md](spec-watchfaces-apps.md) §3).
2. Build `blob = inner | crc32(inner) u32 LE`, using standard CRC-32 (zlib).
3. Split `blob` into parts of `chunkSize − 4` bytes each.
4. Send each part as `partCount u16 LE | partIndex u16 LE (1-based) | part bytes` in its own channel-2 DATA frame. Each frame is acked by the transport as usual.

Treat the upload as done once the last part is sent. Whether the band confirms completion is not yet confirmed.

How to implement:
- Run one upload at a time across the whole app, shared with watchface and firmware uploads.
- Remember the package from step 1 or 2, because step 3 does not repeat it.
- If the queried package is truncated, match it by prefix against the recent-package list (§1.3).
- Render the app icon with `PackageManager.getApplicationIcon` scaled to `size`.
- Default to a transparent background where the format has alpha.

### 1.5 Dismissal sync

**Phone dismissed → band: 7/1.** Send `notificationDismiss` (field 4) = `NotificationDismiss{1: repeated NotificationId}`.

`NotificationId` fields:

| # | Name | Type | Notes |
|---|---|---|---|
| 1 | id | uint32 | the `id` sent in 7/0 |
| 2 | package | string | the package sent in 7/0 (band → phone copies may be truncated) |
| 4 | key | string | optional; the `key` sent in 7/0 if there was one; the band may send `""` |

If the phone no longer knows the package for an `id`, skip the dismiss; the band will age it out. Several ids may be batched in one message.

**Band dismissed → phone: 7/1, the same message.** It can list several `NotificationId`s, for example when the user taps "clear all". For each one, look up the `id` and cancel the phone notification with `NotificationListenerService.cancelNotification(sbnKey)`. Make this a user setting ("remove on phone when removed on band"). No reply is sent.

### 1.6 "Open on phone" (band → phone)

7/8 carries `openOnPhone` (field 2) = `NotificationId{1: id, 2: package (maybe truncated), 4: key}`. The band only offers this if 7/0 had `key` and `openOnPhone = true`.

How to implement: look up the `id` and fire the notification's `contentIntent`. If it is missing, launch the app's launcher intent. No reply is sent. Firing a `PendingIntent` from a foreground service or notification listener is allowed under Android's background-start limits.

**Reply actions for normal notifications (e.g. a chat reply): not supported.** Tested on a Band 10 (fw 3.2.7): with `repliesAllowed` (field 11) set on chat notifications, the band showed only dismiss and "Open on phone", and sent nothing new. Field 11 only works for calls. Message replies need a band app of their own.

### 1.7 Canned replies (the quick SMS replies for calls)

`ReplyMsg` fields:
- 1 = minReplies (uint32);
- 2 = reply (repeated string);
- 3 = maxReplies (uint32).

| Action | Command | Payload |
|---|---|---|
| Read from band | phone → band 7/9 with `cannedRequest` (field 8) = 1 | band → phone 7/9 with `cannedMessages` (field 9) = `ReplyMsg` |
| Write to band | phone → band 7/12 | `cannedMessages` = `ReplyMsg{min, replies, max}` |

How to implement:
- Read the list on every connect, to learn `min` and `max`. `max = 0` means the feature is unsupported.
- Write between `min` and `max` replies. Pad up to `min` with a placeholder such as `"-"`, and drop anything beyond `max`. Up to 16 slots is plenty.
- These replies are offered on the call screen only (§1.6).

### 1.8 Screen on for notifications (same service)

Whether the band lights its screen when a notification arrives. Not yet confirmed on hardware.

| Command | Direction | Body |
|---|---|---|
| 7/6 | P→B | none |
| 7/6 | B→P | `Notification{7: bool}`: true = the screen turns on |
| 7/7 | P→B | `Notification{7: bool}` |

- Field 7 is a bare bool, not a message.
- proto2 may leave out a false bool. A 7/6 reply that has the Notification field but no field 7 means false. A reply with no Notification field at all doesn't answer the read.
- No capability bit is known for it. A refusal is a status-only reply (`Command.100` = 1).
- The band answers 7/7 with an echo or a status. Read again with 7/6 to see what it kept.
- The misc notification options in MiscSettingSet field 1 (§5.2) include a separate wakeScreen option. How the two relate is not known.

OpenMemeBand (`SettingKind.SCREEN_ON_NOTIFICATIONS`, `ScreenOnForNotifications`): the row "Light up for notifications" on the Notifications page. The first 7/6 is sent only when that page is opened; once the band has answered, it's read at connect like the other settings.

Related misc settings are in §5.

## 2. Calls

Status: incoming call, reject and mute are confirmed on a Band 10.

### 2.1 Incoming call: 7/0 with these `Notification3` values

| # | Value |
|---|---|
| 1 package | `"phone"` (literal string, not a real package) |
| 2 appName | `"phone"` |
| 3 title | contact name, or the number, or `"?"`; must not be empty |
| 4 unknown4 | `""` |
| 5 body | phone number, or `"?"`; must not be empty |
| 6 timestamp | now, in the same format as §1.3 |
| 7 id | `0` (fixed) |
| 8 callType | `1` (incoming call), which switches the band to its call screen (reject / mute and the call vibration pattern) |
| 11 repliesAllowed | `true` only if the phone holds `SEND_SMS` and canned replies are configured |

No key and no openOnPhone. Outgoing calls are not sent to the band at all. (Mi Fitness sends one with callType 3; what the band shows for it is not yet confirmed on hardware.)

### 2.2 Call answered, ended or missed (phone → band)

For any state other than "incoming" or "outgoing", send 7/1 with `NotificationDismiss{NotificationId{1: 0, 2: "phone"}}`. This includes answered on the phone, ended, rejected elsewhere, and missed. The band then closes its call screen.

No in-call timer message is known.

How to implement: listen to `TelephonyCallback` (API 31+) or `PhoneStateListener`.
- RINGING: send 2.1.
- OFFHOOK or IDLE after RINGING: send 2.2.
- Make sending 2.2 idempotent.

### 2.3 What the band sends when the user acts

| Band button | Command | Payload | Expected phone reaction |
|---|---|---|---|
| Reject | 7/2 | none | End the ringing call: `TelecomManager.endCall()` (API 28+, needs `ANSWER_PHONE_CALLS`). Then send 2.2. |
| Mute / ignore | 7/5 | none | Silence only the ringer and keep the call ringing: `TelecomManager.silenceRinger()` if permitted, otherwise mute the ring stream until the call state changes and then restore it. |

7/5 also exists phone → band, with no body: Mi Fitness sends it when the phone's ringtone stops while a call is still ringing (muted on the phone). It is a report for diagnostics, not a command to mute the band. OpenMemeBand never sends it; what the band does with it is not known.
| Quick reply (SMS) | 7/13 | `notificationReply` (field 12) = `NotificationReply`, see below | Send the SMS, reject the call, then answer with 7/14. |
| Accept | none | The band has no accept command. The Band 10 has no mic or speaker. | See "Answer from the band" below. |

`NotificationReply` fields:
- 1 = unknown1 (uint32, observed 1);
- 2 = message (string, the chosen reply text);
- 3 = unknown3 (uint32, observed 1);
- 4 = number (string, the caller's number).

After a 7/13 reply:
1. Send the SMS to `number` with `SmsManager`.
2. End the call.
3. Send 7/14 with `smsReplyResult` (field 13) = 0 on success or 4 on failure. Send field 13 alone: the Notification fields are a oneof.

Ack after the `SmsManager` sent-intent fires. How long the band waits for 7/14, and what it shows on timeout, is not known. If `number` or `message` is missing, ack 4 at once.

A reply to a notification action (newer firmware, not used by OpenMemeBand, §1.6) is answered with field 11 instead: 0 = ok, 2 = notification not found, 4 = failed. Not yet confirmed on hardware.

**Answer from the band.** OpenMemeBand adds an "Answer call" entry to the canned replies (7/12). A 7/13 with that text answers the call with `TelecomManager.acceptRingingCall()`. Seen on a Band 10: after any quick reply the band itself sends 7/2 (reject) about 60 ms later, so the phone ignores a 7/2 for 5 s after "Answer call". Moving the answered call to the speaker from a companion app doesn't work on Android 17 (`setCommunicationDevice` returns true but the call stays on the earpiece, because the dialer owns the route). It would need an `InCallService` bound through `MANAGE_ONGOING_CALLS`, i.e. the companion-device watch profile.

## 3. Find band (phone makes the band vibrate): 2/18

| Direction | Command | Payload |
|---|---|---|
| phone → band, start | 2/18 | `System{5: findDevice = 0}` |
| phone → band, stop | 2/18 | `System{5: findDevice = 1}` |
| band → phone | 2/18 | `System{5: findDevice}`. Sent when the user dismisses the alert on the band ("found it"); the value seen is 1. |

The band answers the phone's 2/18 with a status-only echo (confirmed on a Band 10). Treat it as an ack.

How to implement:
- On start, send `findDevice = 0`. Write the 0 explicitly, because it is proto2.
- Show a "Stop" button that sends `findDevice = 1`.
- When the band sends 2/18 itself with a System body, mark the search as finished in the UI. Don't reply.
- How long the band keeps vibrating without a stop command is not known.

Hold back find-band until login is complete. Commands sent before then can break the handshake.

## 4. Find phone (band asks the phone to ring): 2/17

| Direction | Command | Payload | Meaning |
|---|---|---|---|
| band → phone | 2/17 | `System{5: findDevice = 0}` | start ringing |
| band → phone | 2/17 | `System{5: findDevice ≠ 0}` (1 seen) | stop: the user cancelled on the band |
| phone → band | 2/17 | `System{5: findDevice = 1}` | stop: the user found the phone and stopped it on the phone, so the band closes its "finding" screen |

The band may also send 2/17 with no System field. Ignore that.

How to implement:
- On start, play a loud ringtone on the alarm stream at full volume, overriding silent and DND, and vibrate.
- Show a full-screen-intent notification with a "Found it" button. That button stops the ringing and sends the 2/17 stop above.
- On a stop from the band, just stop ringing. Don't echo a stop back.
- The phone sends no ack for a start.
- Add a safety timeout (e.g. 60 s), because the band's own timeout is not known.

## 5. Phone silent mode and DND (System, type 2)

### 5.1 Phone silent mode (the "mute phone" toggle on the band)

| Direction | Command | Payload |
|---|---|---|
| band → phone | 2/43 (GET) | `System{36: PhoneSilentModeGet{1: 1}}` asks for the current phone state |
| phone → band | 2/44 (SET_FROM_PHONE) | `System{37: PhoneSilentModeSet{1: PhoneSilentMode{1: silent bool}}}` |
| band → phone | 2/45 (SET_FROM_WATCH) | the same structure as 2/44; the user toggled it on the band |

How to implement:
- Answer every 2/43 with 2/44. This is an unprompted request from the band (see §6).
- On 2/45, set the ringer mode: silent (or vibrate, as a user choice) when `silent = true`, normal when false. Changing silent mode needs notification-policy access (`ACCESS_NOTIFICATION_POLICY`).
- Whether the band accepts an unsolicited 2/44 when the phone's ringer changes on its own is not yet confirmed on hardware. It is likely harmless.

### 5.2 Band DND and DND sync

Status: not yet confirmed on hardware.

| Item | Command | Payload | Notes |
|---|---|---|---|
| DND state, read | 2/22 | phone → band, no body; the band answers with System.11 | |
| DND state, set | 2/23, both directions | `System{11: DoNotDisturb{1: status}}`, where status 0 = enabled and 2 = disabled | Phone → band when the phone's DND changes; band → phone when it's changed on the band (mirror it to the phone's DND). See also [spec-weather-music-schedule.md](spec-weather-music-schedule.md) §4.2. |
| No DND permission | 2/64 | phone → band, `System{45: {1: 1}}` | The phone tells the band it lacks DND access (`ACCESS_NOTIFICATION_POLICY`), so it can't follow the band's DND. |
| DND sync toggle, read | 2/14 | `System{34: MiscSettingGet{1: 2}}`. Field 1 is a bitmask: bit k asks for MiscSettingSet field k+1, so 2 asks for field 2, DND sync (4 asks for field 3, the wearing mode, [spec-band-settings-extra.md](spec-band-settings-extra.md) §6) | the answer is MiscSettingSet with field 2 |
| DND sync toggle, write | 2/15 | `System{35: MiscSettingSet{2: DndSync{1: enabled 0/1}}}` | |
| Misc notification settings | 2/15 | `MiscSettingSet{1: MiscNotificationSettings{1: wakeScreen, 2: onlyWhenPhoneLocked, 3: onlyWhenWorn, 4: wristDrop}}`, each 0 = leave unchanged, 1 = enable, 2 = disable (field 3 uses only 1 and 2; field 4 is an enum 0–2 whose meaning is not known) | |
| Misc change made on the band | 2/42 | `System{35: MiscSettingSet{…}}` | The band reports a change it made (seen: wearing mode; field 2 carries DND sync). Read it and update local preferences. |

Recommendation: don't send any DND command. Accept 2/23 and 2/42 and log them. Do phone-side filtering ("don't forward while the phone is in DND") instead. OpenMemeBand sends none of these DND commands.

## 6. Things the band sends unprompted

Every one of these must be routed to a handler, even if it only logs. Unknown type/subtype pairs must be logged and dropped, never treated as errors that drop the link. The transport layer ACKs every DATA frame anyway, so a missing protobuf reply does not cause a transport retry. Only the replies marked "required" below matter at the application level.

| Command | Meaning | Required reply |
|---|---|---|
| 7/1 | dismissed on the band | none; cancel on the phone if enabled |
| 7/2 | reject call | none; end the call, then send the 2.2 dismiss |
| 7/5 | mute tapped on the call screen | none; silence the ringer |
| 7/8 | open on phone | none |
| 7/13 | SMS quick reply | **required: 7/14** with field 13 = 0 (ok) or 4 (failed) |
| 7/16 | icon query | **required: 7/15** with `iconReply` if the phone has the icon, otherwise nothing |
| 7/15 (field 15) | icon pixel request | **required: start the 22/0 upload** if status is 0 |
| 22/0 (field 2) | upload ack | **required: send the channel-2 parts** if errno is 0 |
| 2/17 | find phone start/stop | none (a stop sent from the phone goes the other way) |
| 2/18 | "found it" pressed on the band | none |
| 2/43 | phone silent mode query | **required: 2/44** |
| 2/45 | phone silent mode set | none; apply it |
| 2/23 | DND changed on the band (not yet confirmed on hardware) | none known |
| 2/42 | misc setting changed on the band | none |

Answers to the phone's own requests (7/6, 7/9, any `status`-only acks) should just update state.

## 7. Connect-time sequence for these services (after login)

1. 7/6: read screen-on-for-notifications. OpenMemeBand sends it at connect only to a band that has answered it before (§1.8).
2. 7/9 with field 8 = 1: read the canned replies and their min/max.
3. Optional: 7/12 to push the user's canned replies if they differ.
4. Keep the id → package/key maps across short reconnects. Don't clear them on reconnect, so dismisses and opens for notifications sent before a drop still resolve.

## 8. Open questions to settle on hardware

- Text length limits for title, body and app name, and how the band truncates them (§1.3).
- The `pixelFormat` and `size` the Band 10 uses in 7/15, and whether it confirms the upload (§1.4).
- Whether the band acks 7/0, and the band's own timeouts for find band and find phone (§1.3, §3, §4).
- Subtypes 7/3, 7/4, 7/10 and 7/11 (§1.1).
- Whether the Band 10 sends 2/23 when its DND changes, and answers 2/22 (§5.2).
- Navigation notifications use a separate path and are out of scope here.
