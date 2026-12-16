# Ishara Remote Protocol

Version: `1`

## Ports

- `47800` (UDP): Discovery
- `47801` (TCP, TLS in M3+): Control & Input (`TCP_NODELAY` enabled)
- `47802` (UDP, AES-GCM): Voice stream

## Input & Control Messages

One JSON object per line (`\n`-delimited) over TCP. Unknown message types (`t`) and unknown fields MUST be ignored.

### Handshake
Exchanged on connect:
```json
{"t":"hello","protocolVersion":1,"capabilities":["input","voice"]}
```

### Mouse & Touchpad
```json
{"t":"move","dx":12,"dy":-4}
{"t":"button","b":"left","down":true}
{"t":"scroll","dy":-120}
```
- `b`: `"left"`, `"right"`, `"middle"`

### Keyboard
```json
{"t":"text","s":"hello"}
{"t":"key","k":"ctrl","down":true}
```

### Keepalive
```json
{"t":"ping"}
{"t":"pong"}
```

## Voice Stream

- Format: PCM 16-bit, mono, 16 kHz, 20 ms frames (640 bytes/frame)
- Packet: `session id | sequence number | AES-GCM encrypted audio + tag`
