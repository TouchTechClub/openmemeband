# Pairing, binding and auth (Band 10)

There are two separate steps:

1. **Bind:** done once. It creates the relationship between the band and an account and produces a 16-byte per-device secret, the "auth key".
2. **Auth:** done on every connection. It proves the phone knows the auth key and derives the session keys.

Usually the band is paired with Mi Fitness first and the auth key imported (§3). An experimental in-app pairing (Setup → *Pair a new or reset band*) runs the local bind of §2b on a factory-reset band instead, with no account or server.

## 1. Per-connection auth

Status: confirmed on a Band 10.

All messages are `Command{type=1}`, sent as plaintext on channel 1 (see [transport.md](transport.md) §3 for framing and field numbers).

| Step | Direction | Subtype | Payload |
|---|---|---|---|
| AppVerify | phone → band | 26 | `nonce_p` (16 random bytes), optional `deviceId` |
| DeviceVerify | band → phone | 26 | `nonce_b`, `hmac` |
| *(error)* | band → phone | 26 | `Account.status` `4` = **device not bound** |
| AppConfirm | phone → band | 27 | `HMAC(encKey, nonce_p‖nonce_b)` and `AES-CCM(encKey, CompanionDevice{type, API level, model, appCapability, region})` |
| DeviceConfirm | band → phone | 27 | `ok`, then two capability words (fields 2 and 3) |

The session keys come from `HKDF-SHA256(salt = nonce_p‖nonce_b, ikm = authKey, info = "miwear-auth")`, which yields 64 bytes:

| Bytes | Use |
|---|---|
| `[0:16]` | dec key |
| `[16:32]` | enc key |
| `[32:36]` | dec nonce prefix |
| `[36:40]` | enc nonce prefix |

- The band's `hmac` must equal `HMAC-SHA256(decKey, nonce_b‖nonce_p)`. If it doesn't, the auth key is wrong.
- AES-CCM (4-byte tag) is used only for the `CompanionDevice` blob in AppConfirm.
- After login, channel-1 commands on the v2 serial transport are AES-128-CTR with no MAC ([transport.md](transport.md) §3).
- The capability word in DeviceConfirm field 2 was `0xf7efff3f` on a test Band 10 (fw 3.2.7). Individual bits are described where a feature depends on them, e.g. `0x800` in [spec-vibration.md](spec-vibration.md) §1.

## 2. Initial bind

Status: not yet confirmed on hardware. Nothing in this section has been run against a Band 10. Running it needs a factory-reset band, because a band that is already bound refuses a new bind.

All bind messages are `Command{type=1}` on an unauthenticated channel-1 session.

- **Bind status:** `1/0`. A band that is already bound says so, and the bind stops there.

### Field numbers

All bind messages live in `Command.account` (field 3). The band reports a failed step as `Account` field 3 (an error code): `1` = already bound, `6` = cancelled on the band, `7` = signature check failed.

| Step | `Account` field | Message fields |
|---|---|---|
| `1/17` request | 11 | 1 `checkDynamicCode` (bool), 2 `MD5(userId)` (16 bytes) |
| `1/17` reply | 12 | 1 `verifyMode`, 2 serial, 3 MAC, 4 model, 5 `oobMode`, 6 bytes, 7 device id |
| `1/18` request | 17 | 1 `appDeviceId` (hex string), 2 `appPubKey` |
| `1/18` reply | 18 | 1 `devicePubKey`, 2 `deviceRandom`, 3 `deviceSign` |
| `1/19` request | 19 | 1 `appRandom`, 2 `appSign` |
| `1/19` reply | 20 | 1 `ok` (bool) |
| `1/25` request | 29 | 1 sealed bind data |

The sealed bind data is `{1 userId, 2 {1 type = 0, 2 API level (float), 3 model}}`. The AES-CCM tag is 4 bytes.

### 2a. The band chooses the bind mode

The phone asks the band how it wants to bind with `1/17` ("get bind info"), sending `{checkDynamicCode, MD5(userId)}`. The band replies with `{verifyMode, oobMode, mac, sn, model, …}`.

| `verifyMode` | `oobMode` | Mode |
|---|---|---|
| 1 | any | PSK bind. The key exchange is signed by Xiaomi's servers, so it cannot be done offline. Not covered here. |
| 2 | 2 or 3 | **Local bind** (§2b). No server is involved. |
| 2 | other | not known |

So whether an offline bind is possible is the band's decision, reported at bind time.

### 2b. Local bind (`verifyMode = 2`)

The phone and band derive the auth key together with ECDH. Primitives: EC **secp256r1 (P-256)**, **ECDH**, **HKDF-SHA256**, **HMAC-SHA256**, **AES-CCM**.

1. The phone generates a P-256 key pair. `appDeviceId = MD5(MAC_upper ‖ userId)`.
2. **verifyDevice** `1/18` → `{appDeviceId, appPubKey (64 bytes, raw X‖Y)}`. With `oobMode = 3` the user confirms with a button on the band. With `oobMode = 2` a pairing code is involved.
3. The band replies `{devicePubKey, deviceSign, deviceRandom}`.
4. The phone computes `S = ECDH(devicePubKey, appPriv)`, then checks `HMAC(S, deviceRandom[‖ oob]) == deviceSign`. This authenticates the band.
5. The phone picks a random 16-byte `appRandom` and derives `HKDF-SHA256(ikm = S, salt = appRandom‖deviceRandom, info = "miwear-bind")` → 56 bytes:

   | Bytes | Use |
   |---|---|
   | `[0:16]` | reserved / check |
   | `[16:32]` | enc key for the bind-data message |
   | `[32:36]`, `[36:40]` | nonces |
   | `[40:56]` | **the 16-byte auth key**, used for every later `miwear-auth` session (§1) |

6. **confirmOOB** `1/19` → `{appRandom, HMAC(S, appRandom[‖ oob])}`. The band checks it and replies `{ok}`.
7. **sendBindResult** `1/25` → `AES-CCM(encKey, nonce = bytes 16..27, {userId, phoneInfo}, aad = "bind-data")`. The band replies ok.

After step 7 the key exists on both sides and the bind is complete.

## 3. Getting the auth key

Pair the band with Mi Fitness first. Mi Fitness can export its own logs (Profile → About → tap the logo 10 times → Share logs), and the auth key appears in that export. The key stays valid as long as the band is not unbound.

### 3a. Where the key sits in the Mi Fitness log export

Confirmed with a test Band 10 (2026-11-13).

- **Files:** the export is a zip of Mi Fitness's log folder. The key is in `XiaomiFit.main.log` and its `.bak.N` rotations. `XiaomiFit.device.log` has the same device record but without keys.
  - Android 11 and later don't let one app read another app's `Android/data`, so the importer takes the exported zip through the share sheet or the system file picker.
- **Format:**
  - Each dump of the device list is one JSON line starting with `{"alias": null, "deviceInfo": {...`.
  - The device sits under `"device": {"detail": {...}, "model": "miwear.watch.o66gl", "name": "Xiaomi Smart Band 10   ", ...}` (the band's name ends with trailing spaces).
  - `detail` holds `authKey` (null), **`encryptKey`** (32 hex), `beaconKey`, `irqKey` and `token` (32 hex each), plus `mac` (masked to its last 2 bytes, e.g. `4A:81`), `sn` (masked) and `phoneId`.
- **The auth key is `detail.encryptKey`.** `authKey` is null and is not the key.
- Other log versions write the same record differently. The importer also accepts:
  - one-line JSON records containing `"mac"`, `"model"` and `"encryptKey"`;
  - multi-line `deviceInfo` blocks, preferring `"isCurrent": true`;
  - a `key=value` style (`mac=… model=… encryptKey=…`).
- **Importer rule:** collect the distinct `encryptKey` values per (mac, model, name). If more than one candidate remains, prefer `isCurrent` and the newest file. Show the name, model and masked MAC to choose from, and never log the key.

## 4. Open questions about the band

1. Does the Band 10 report `verifyMode = 2` (local bind) in the `1/17` reply?
2. If so, which `oobMode`: button confirm (3) or pairing code (2)? Does the `oob` string feed into the HMACs in §2b steps 4 and 6, or is it empty?
3. Does the band still accept the old cleartext login, `1/5` with only a user id? Probably not.
