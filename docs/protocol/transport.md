# Serial transport (Band 10)

The wire format between the phone and the band, as implemented in `protocol/` (`transport/Frames.kt`, `session/BandSession.kt`). Everything is little-endian.

Status: everything in this file is confirmed on a Band 10 (see §5).

## Connection

Bluetooth Classic RFCOMM to the SPP service `00001101-0000-1000-8000-00805F9B34FB`, on a band that is already bonded to the phone. The band accepts one companion app at a time, so no other companion app (such as Mi Fitness) may be connected while we are.

## 1. Version query (v1 frame)

```
BA DC FE | channel | flags | len u16 | opcode | serial | dataType | payload | EF
```

- `len` counts `opcode + serial + dataType + payload`.
- The phone sends `BA DC FE 00 C0 03 00 00 00 00 EF`: channel 0 (version), flags 0x80 plus 0x40 (needs a response), opcode 0 (read), plain.
- The band replies on channel 0. `payload[0]` is the transport version. If it is ≥ 2, switch to v2 frames. Bands that only speak v1 are not covered here.

## 2. v2 frames

```
A5 A5 | type (low nibble) | seq u8 | len u16 | crc u16 | payload
```

- `crc` is CRC-16/ARC of the payload (poly 0x8005 reflected, init 0; check value of "123456789" = 0xBB3D).
- Frame types:
  - 0 NACK: `seq` is the frame the band wants next, so resend from there.
  - 1 ACK: `seq` is the frame being acknowledged; it is cumulative.
  - 2 SESSION_CONFIG.
  - 3 DATA.
- Both sides ACK every DATA frame. The phone's DATA sequence numbers start at 0 and wrap at 255.

**Session config**
- The phone sends type 2, seq 0. Payload: opcode 1 (start), then TLVs of `key u8, len u16, value`:
  - version `01 00 00`;
  - max packet size `0xFC00`;
  - tx window 32;
  - send timeout 10000 ms.
- The band answers with opcode 2 (start response) and its own TLVs. Login starts after that.

**DATA payload:** `channel u8 | opcode u8 | body`.
- Channels: 1 = protobuf commands, 2 = bulk data, 5 = activity files.
- Opcodes: 1 = plaintext, 2 = encrypted.

## 3. Login (per connection)

All login messages are `Command{type=1}` sent as plaintext on channel 1. The key derivation is also described in [pairing-and-auth.md](pairing-and-auth.md) §1.

1. **Phone sends subtype 26** with `Account.appVerify{nonce: 16 random bytes}`.
2. **Band replies subtype 26** with `Account.deviceVerify{nonce, hmac}`.
   - If `deviceVerify` is missing, `Account.status` 4 means the band is not bound.
3. **Phone derives keys and checks the band.** Run HKDF-SHA256(ikm = authKey, salt = phoneNonce ‖ bandNonce, info "miwear-auth") for 64 bytes:
   - `[0:16]` decryption key, `[16:32]` encryption key;
   - `[32:36]` and `[36:40]` CCM nonce prefixes.

   Then check `hmac == HMAC(decKey, bandNonce ‖ phoneNonce)`. **A mismatch means the auth key is wrong**, and the phone stops before answering.
4. **Phone sends subtype 27** with `Account.appConfirm{1: HMAC(encKey, phoneNonce ‖ bandNonce), 2: CCM(encKey, nonce = encPrefix ‖ 0u32 ‖ 0u32, tag 4 bytes, CompanionDevice)}`.
   - `CompanionDevice` fields:
     - 1 = device type 0, which must be written even though it is zero;
     - 2 = API level as a float;
     - 3 = phone model;
     - 4 = app capability 224;
     - 5 = region (2 letters, upper case).
5. **Band replies subtype 27** with `Account.deviceConfirm{1: ok, 2, 3, 4: capability words}`. The phone is now logged in.

**After login**, channel-1 commands use opcode 2. The body is AES-128-CTR, with the key also used as the initial counter block:
- phone → band uses encKey;
- band → phone uses decKey.

There is no MAC on these packets.

## 4. Protobuf field numbers used so far

| Message | Fields |
|---|---|
| Command | 1 type, 2 subtype, 3 Account, 4 System, 100 status |
| Account | 8 status, 30 appVerify, 31 deviceVerify, 32 appConfirm, 33 deviceConfirm |
| appVerify | 1 nonce (bytes), 2 deviceId (string, optional) |
| deviceVerify | 1 nonce, 2 hmac |
| appConfirm | 1 confirmation HMAC, 2 encrypted CompanionDevice |
| deviceConfirm | 1 ok (bool), 2 and 3 capability words (uint32), 4 third capability word (uint64) |
| System | 2 Power, 3 DeviceInfo, 49 DeviceState |
| Power | 1 Battery |
| Battery | 1 level %, 2 state (1 charging, 2 or 3 not charging), 3 LastCharge |
| LastCharge | 1 state (1 not since pairing, 2 last charge, 3 last full charge), 2 time (seconds since 1970). Not yet confirmed on hardware |
| DeviceState | 1 charging state, as in Battery |
| DeviceInfo | 1 serial, 2 firmware, 3 string (not used), 4 model, 5 product device (string), 6 version channel (uint32), 7 device id (string). Fields 5–7 are not yet confirmed on hardware and OpenMemeBand doesn't read them |
| System (clock) | 4 Clock |
| Clock | 1 Date{1 year, 2 month, 3 day}, 2 Time{1 h, 2 min, 3 s, 4 ms}, 3 TimeZone{1 zone offset, 2 DST offset (both `sint32`, in 15-minute blocks), 3 IANA name}, 4 isNot24hour |

**Requests used so far**
- `type 2 / subtype 1` returns battery.
- `type 2 / subtype 2` returns device info.
- Both are sent with no body.
- The band sends `type 2 / subtype 79` with `System.deviceState` on its own when it goes on or off the charger. OpenMemeBand then asks for the battery again.
- `type 2 / subtype 3` with `System.clock` sets the band's clock. Send local date and time. The zone offset excludes DST (so London in summer is zone 0, DST 4).

## 5. Checked on hardware (2026-11-13)

A test Xiaomi Smart Band 10, model `M2459B1`, firmware `3.2.7`. It was bound with Mi Fitness and bonded to the phone beforehand. The auth key came from the Mi Fitness log export (`encryptKey`, see [pairing-and-auth.md](pairing-and-auth.md) §3a).

- The version query was answered with transport v2 or later.
- The session config, login (26/27) and AES-CTR command stream all worked as described above. Battery (2/1) and device info (2/2) decoded correctly.
- From socket open to logged in took under a second.

**Messages the band sends by itself right after login.** Identified by command type:

| Command | What it is | Described in |
|---|---|---|
| `2/42` | a band setting changed on the band | [spec-weather-music-schedule.md](spec-weather-music-schedule.md) §4.1 |
| `18/0` | music service: the band asking for the player state | [spec-weather-music-schedule.md](spec-weather-music-schedule.md) §2 |
| `17/7` (twice) | schedule service: holiday calendar request for this year and next | [spec-weather-music-schedule.md](spec-weather-music-schedule.md) §3.2 |
| `10/3` (twice) | weather: the band asking for current conditions for a location | [spec-weather-music-schedule.md](spec-weather-music-schedule.md) §1.3 |

So the band asks for weather and music as soon as a phone logs in.
