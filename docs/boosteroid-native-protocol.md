# Boosteroid native streaming protocol (as used by the Android client v1.7.9)

Notes for Glass OS's experimental native Boosteroid view. Derived from analysing the
official Android app (com.boosteroid.streaming 1.7.9) for interoperability. Nothing of
their code is reused; all of Glass OS's implementation is written from this description.
Anything marked **(unverified)** could not be confirmed statically and must be checked on
a device (the client logs every step).

## 1. REST API — `https://cloud.boosteroid.com`

All responses wrap the payload as `{"data": …}`.

Headers sent by the Android client on every call: `Cookie:
boosteroid_entrypoint_source=1;boosteroid_entrypoint_page=1`, `User-Agent: BoosteroidAndroidClient
v.1.7.9; Android <release>; <model>`, `Content-Type`/`Accept: application/json`,
`Accept-Language`, `Device-Name`, `Device-Uniq-Id`, `Device-Info` (JSON fingerprint),
`Authorization: <access token>` (raw token, no "Bearer"), `Authorization-Data: <user_data
from login>`. Login itself (`POST /api/v1/auth/login`) additionally needs an app
client id/secret and a SHA-512 proof-of-work header (`X-Nonce-17`).

**Glass OS does not log in itself.** It reuses the user's own web session: when the
Boosteroid web app in Glass OS calls `cloud.boosteroid.com/api/…`, the `Authorization`
(and `Authorization-Data`, if present) request headers are captured and reused verbatim.
For the queue WebSocket the token is used without a `Bearer ` prefix. **(unverified:
whether the web token is accepted by the streaming endpoints.)**

| Call | Method | Body / query | Response `data` |
|---|---|---|---|
| `/api/v1/user` | GET | – | user, incl. `id` |
| `/api/v1/boostore/applications/installed` | GET | `page`, optional filters | paged list of the user's games |
| `/api/v1/streaming/user/possibility` | GET | `appId` | whether the user may play now |
| `/api/v2/streaming/session/enqueue` | POST | `{"appId": <int>}` | – |
| `/api/v2/streaming/session/dequeue` | POST | – | – (leave the queue) |
| `/api/v2/streaming/session/start` | POST | `{"sessionToken": "<token from queue>"}` | `{"sessionId","status","gateways":[{"address","priority"}]}` |
| `/api/v1/streaming/session/details` | POST | query `session=<sessionId>` | `{"gw","queryString","vmTimeSeconds","userId",…}` |
| `/api/v1/streaming/gateways` | GET | – | `[{"address","priority"}]` |

`queryString` is a JWT; its payload holds the idle timeout.

## 2. Queue WebSocket

`wss://cloud.boosteroid.com/ws?uid=<user id>&token=<url-encoded access token>`, same
User-Agent. Messages are `{"type","action","value"}`:

* `queues/state` → `value: {"appId","position","eta"}` (eta in seconds)
* `queues/added` `{appId}`, `queues/removed` `{reason}`, `queues/canceled`,
  `queues/unavailable` `{reason}`
* `queues/start` → `value: {"appId","token"}` — the `token` is the `sessionToken` for
  `session/start`.
* `session/created|started|ended`, `websocket/closed`.

Flow: open queue WS → `enqueue(appId)` → wait for `queues/start` → `session/start` →
`session/details`.

## 3. Choosing the gateway

If `details.gw` is set, use it. Otherwise ping every gateway (priority ones first): open
`wss://<host:port>/?<queryString>&ping=1`, send `{"type":"settings","action":"ping",
"value":<ms epoch>}`, take the time to the first reply, close. Lowest delay wins.
Gateway addresses look like `https://host:port`.

## 4. Stream control WebSocket

`wss://<host:port>/native?<queryString>&x=<width>&y=<height>&mobile=1` (User-Agent as
above). JSON messages `{"type","action","value"}`.

Client → server:

* on open: `{"type":"stream","action":"page","is_visible":true}`
* on `getstatus`: `{"type":"stream","action":"status","value":"ok","params":{"ver":
  "v.1.7.9","type":"android","proto":5,"codec":"h264|h265|av1","bitrate_max":<bps>,
  "framerate_max":0,"gpu":"<GL renderer>"}}` and `{"type":"stream","action":
  "screenSize","value":{"width":W,"height":H}}`
* on `stream/key`: `{"type":"stream","action":"key","value":"ok"}` (+ optionally
  `{"type":"stream","action":"bandwidth","value":<bps>}`)
* `{"type":"stream","action":"lostkeyframe"}` — request an IDR frame
* `{"type":"stream","action":"lostpackets","value":[<packet numbers>]}` — NACK
* forward the UDP `settings` text (see 5) verbatim
* input (section 7)

Server → client (matched by substring in the original client):

* `settings/udpforward` → `{"ip","videoport","audioport"}`
* `stream/key` → `value`: AES-128 key as hex string (may be re-sent; rebind decryptors)
* `stream/setstatus` → `value: {"codec","proto","svc","framerate","mouse_drv"}`;
  `mouse_drv: true` → mouse moves may be sent every 5 ms, else 1 ms
* `stream/getstatus`, `stream/bitrate` (value bps, or with `time` for RTT),
  `stream/framerate`, `settings/progress` (loading %), `settings/terminating`
* `message/warning|activity|maintenance|time_expired`
* `controller/connected` → assigns `id` to a controller, `controller/rumble`
  `{"id","left","right"}`
* echoes with `time` fields (for latency stats)

The media pipeline starts when both `setstatus` (codec) and `key` have arrived, and
`udpforward` gave the UDP endpoint.

## 5. UDP sockets

One socket each for video (`ip:videoport`) and audio (`ip:audioport`). On creation send
the ASCII bytes `ping` 10 times. Until the first packet containing `settings` arrives,
other datagrams are dropped; forward that one packet's text unchanged over the control
WebSocket, then switch to binary. Every 10 s send `{"type":"keepalive"}` on both.

## 6. Media

### Video packets (exactly 1420 bytes)

| offset | size | field (all little-endian u16) |
|---|---|---|
| 0 | 2 | packet number (wraps at 65536) |
| 2 | 2 | frame number / FEC group (wraps) |
| 4 | 2 | shard index in the group |
| 6 | 2 | data shard count |
| 8 | 2 | total shard count (data + parity) |
| 10 | 1410 | shard |

Shard = `len` (u16 LE, ≤ 1408) + 1408 bytes payload. For data shards the payload is
AES-128-CBC (no padding) encrypted with the stream key; IV = 16 zero bytes with bytes
6–7 = frame number (LE) and bytes 14–15 = shard index (LE). Decrypt the full 1408 bytes,
keep the first `len`.

Parity: Reed–Solomon over GF(2⁸), polynomial 0x11D, systematic: identity rows on top of a
**Cauchy** block `C[j][i] = inv((parity + i) XOR j)` — the variant of `reedsolomon-c` used
by moonlight-common-c before it switched to nanors (confirmed in `libjnirs.so`
`reed_solomon_new`, and byte-exact against that `rs.c`). The plain Vandermonde
construction of the original `reedsolomon-c` does **not** match. Encoding covers the whole
1410-byte shard including `len`. A group can be rebuilt when data + parity received ≥
data count (and data + parity ≤ 256). After reconstruction every data shard's `len` must
be ≤ 1408. Parity shards are not encrypted.

A complete group, its data shards decrypted and concatenated in order, is one access
unit (Annex-B NAL units) for the decoder. Up to 8 groups are tracked (slot = frame % 8);
groups are delivered strictly in frame order. On a keyframe (H.264 SPS, NAL type 7; HEVC
VPS, type 32; AV1: byte 2 has bit 7 clear and bit 3 set) everything older is dropped.
The client starts in (and after a requested IDR re-enters) a "drop until keyframe"
state. When the next group is stuck but later ones are complete, the original client
skips it only if `svc ≠ 1` and the frame number is odd (non-reference frames);
otherwise it sends `lostkeyframe` (at most every 400 ms) and waits for the keyframe. A
jump of ≥ 8 frames resets all slots and requests a keyframe. (Glass OS: skips after
60 ms or 3 newer complete frames, then drops until the next keyframe unless the
skipped frame was a droppable odd one.)
Missing packets of a group can be NACKed: packet number of shard *k* = (number of any
received packet − its shard index + *k*) mod 65536.

### Audio packets (protocol ≥ 5)

`[0] = 0x01`, `[1] = flags`: `count = flags >> 5`, bit 1 must be set, bit 0 = encrypted,
`flags & 0x1F` is used in the IV. `[2..5]` = sequence (u32 big-endian). Then `count`
entries: `[0] & 7` = how many frames back (*k*), `[1..2]` = Opus length (u16 BE, 1…1275),
then the payload — padded to a multiple of 16 if encrypted. Frame sequence = seq − *k*.
Encrypted: AES-128-CBC (no padding), same key, IV = LE32(flags & 0x1F) ‖ LE32(1) ‖
LE32(0) ‖ LE32(frame sequence).

Each entry is one Opus packet, 48 kHz stereo, 20 ms (960 samples). Play frames in
sequence; use the redundant (older) entries to fill gaps of up to 7 frames, otherwise
conceal. Older protocol: RTP (v2, payload type 97) with unencrypted Opus payload.

## 7. Input

Sent as JSON over the control WebSocket. Mouse moves, controller axes and touch are sent
**again** over the video UDP socket with `"from_udp": true`; both copies share an
increasing `id_cmd`. About every 20th event carries `"time": <ms epoch>` and the server
echoes it (latency statistics).

* Mouse connect: `{"type":"mouse","action":"connected","LeftBtnState":false,
  "MiddleBtnState":false,"RightBtnState":false}` and `{"type":"cursor",
  "action":"missed","name":""}`
* Keyboard connect: `{"type":"keyboard","action":"connected", "<L|R><Shift|Ctrl|Alt>
  BtnState":false…, "CapslockState":b, "NumlockState":b}`
* Move (relative, cursor hidden): `{"type":"mouse","action":"move","X":dx,"Y":dy,
  "offsetX":dx,"offsetY":dy,"isVisible":false,"id_cmd":n}`; absolute variant uses
  `isVisible:true`, `X`/`Y` normalised 0…1 and offsets as relative deltas.
* Button: `{"type":"mouse","action":"button","btn":0|1|2|3|4,"isPressed":b}`
  (0 left, 1 middle, 2 right; 3/4 = mouse BACK/FORWARD keys, BACK → 2 below Android 12)
* Wheel: `{"type":"mouse","action":"wheel","deltaY":±1}` (scroll up = −1)
* Key: `{"type":"keyboard","action":"button","code":<Windows virtual-key>,
  "isPressed":b}`
* Controller: `{"type":"controller","action":"connected","name":"<device id>"}` → reply
  with `id`. Buttons `{"type":"controller","action":"button","button":i,"value":0|1,
  "id":n}` with A 0, B 1, X 2, Y 3, LB 4, RB 5, Back 6, Start 7, L3 8, R3 9. Axes
  `{"type":"controller","action":"axes","axes":i,"value":v,"id":n}`: 0/1 left stick,
  3/4 right stick (±32767, sent on change > 1000), 2/5 triggers (−32767…32767). D-pad
  `{"type":"controller","action":"pad","hat":mask,"id":n}` with up 1, right 2, down 4,
  left 8. Disconnect: `{"type":"controller","action":"disconnected","id":n}`.

## 8. Not used by Glass OS (yet)

* Microphone upstream to the audio port: same packet format with flags
  `(count << 5) | 1` (bit 1 clear, so IV word 0 = 1), current frame + up to 2 older ones,
  Opus 48 kHz mono VOIP 20 ms; legacy RTP `80 E1`.
* Bandwidth for `stream/bandwidth`: an NDT7 download test against
  `wss://<gw-host>:4443/ndt/v7/download` (subprotocol `net.measurementlab.ndt.v7`).
* Touch: `{"type":"finger","value":[{"id","action","x","y"}],"id_cmd",…}`.
* `cursor/state`, `settings/terminating` `{icon,title,value,code}` details.
* Gateway fallback order (non-priority gateways only if all priority ones fail).
