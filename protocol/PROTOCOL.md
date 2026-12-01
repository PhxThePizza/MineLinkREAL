# WSTunnel Protocol

Protocol version: `1`

The transport is one WebSocket connection per Minecraft TCP connection. All WebSocket messages after `connected` are opaque.

## 1. Initialization

The first WebSocket message must be a UTF-8 text frame:

```json
{"v":1,"type":"init","host":"mc.example.net","port":25565,"auth":"optional-token"}
```

`auth` may instead be supplied in `Authorization: Bearer <token>`. An init token takes precedence. The gateway must never log the token.

The hostname is authoritative and is resolved and revalidated by the gateway. Literal IPs are also accepted only by the policy and never bypass allowlists.

## 2. Gateway responses

After successful TCP setup:

```json
{"v":1,"type":"connected"}
```

On failure:

```json
{"v":1,"type":"error","code":"invalid_destination","message":"..."}
```

Safe error codes include `protocol_error`, `authentication_failed`, `invalid_destination`, `timeout`, `capacity`, `upstream_failed`, and `heartbeat_timeout`.

## 3. Binary transport

Every subsequent WebSocket binary frame is raw bytes for the destination TCP stream, in send order. TCP reads are likewise sent as binary frames. One frame is not a Minecraft packet: implementations must concatenate bytes and must tolerate arbitrary frame boundaries.

No compression or protocol interpretation is performed. Buffer limits are enforced by bounded WebSocket/TCP I/O.

## 4. Close and heartbeat

Either side may send a JSON text close message:

```json
{"v":1,"type":"close","reason":"client_shutdown"}
```

Automatic WebSocket ping/pong may be used. A JSON heartbeat is optional:

```json
{"v":1,"type":"heartbeat"}
```

When either WebSocket or TCP side closes, the gateway closes both channels. Maximum frame and idle durations are gateway configuration values.
