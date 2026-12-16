# Ishara Remote

Use an Android phone as a **keyboard, mouse and microphone** for a PC on the same router.

---

## 1. Context

| Item | Status |
|---|---|
| PC | Windows (assumed), connected to the router by Ethernet |
| PC Bluetooth | None |
| Phone | Oppo A1k (low-end, slow), on Wi-Fi from the same router |
| Monitor | Partially broken but still usable, so no screen streaming is needed in v1 |

## 2. Scope

### In v1 (must have)
- Touchpad: move, left/right click, double click, drag, scroll
- Keyboard: typing with the phone's own keyboard (Unicode, including Bangla)
- Special keys: Esc, Tab, Enter, Backspace, arrows, Ctrl, Alt, Shift, Win, F1-F12
- Voice: the phone mic works as a PC mic (push-to-talk and always-on)
- Auto-discovery, PIN pairing, auto-reconnect
- A single `.exe` on the PC (tray app)

### Not in v1 (added later, see section 12)
- Camera / video
- Showing the PC screen on the phone
- Control over the internet
- Wake-on-LAN
- iOS, Linux, macOS
- Our own audio driver (v1 uses VB-CABLE)

### Ideas for later
Clipboard sync, media keys, custom shortcut buttons.

## 3. Architecture

```
  Phone (Kotlin APK)                    PC (C# .exe)
 +--------------------+               +-------------------------+
 | Touchpad/Keyboard  |--TCP + TLS--> | Input injector          |--> Windows
 |                    |    47801      | (SendInput)             |
 | Mic (AudioRecord)  |--UDP (AES)--> | Audio player (NAudio)   |--> CABLE Input
 |                    |    47802      |                         |        |
 | Discovery          |<---UDP------> | Discovery responder     |   CABLE Output
 +--------------------+    47800      +-------------------------+   (mic for apps)
              \________________ Router _________________/
```

```mermaid
flowchart LR
  subgraph Phone[Android App]
    UI[Touchpad + Keyboard UI]
    MIC[Mic capture]
    SVC[Foreground Service]
    UI --> SVC
    MIC --> SVC
  end
  subgraph PC[Windows Receiver]
    NET[Network server]
    INP[SendInput]
    AUD[NAudio playback]
    NET --> INP
    NET --> AUD
  end
  SVC -- TCP TLS: input --> NET
  SVC -- UDP AES: voice --> NET
  AUD --> VB[VB-CABLE] --> APPS[Discord / Zoom]
```

### Connection flow

```mermaid
sequenceDiagram
  participant P as Phone
  participant C as PC
  P->>C: UDP broadcast DISCOVER
  C-->>P: name, IP, port
  P->>C: TLS connect
  alt First time
    P->>C: PIN (shown on the PC screen)
    C-->>P: device token
    Note over P: save certificate fingerprint
  else Already paired
    P->>C: token
  end
  C-->>P: session id + voice key
  loop Every 2 seconds
    P->>C: ping
    C-->>P: pong
  end
```

## 4. Tech stack

| Part | Choice | Reason |
|---|---|---|
| Android | Kotlin, XML Views | Lighter than Compose, better for a weak phone |
| minSdk | 26 | Runs on the Oppo A1k |
| PC | C# .NET 10 (LTS), self-contained single-file publish | No separate runtime to install |
| Input | Win32 `SendInput` | Standard |
| Audio | NAudio (WASAPI) | Easy playback into CABLE Input |
| Virtual mic | VB-CABLE | Installed once, separately |

## 5. Protocol

**Input:** one JSON message per line over TLS, with `TCP_NODELAY` on.

```json
{"t":"move","dx":12,"dy":-4}
{"t":"button","b":"left","down":true}
{"t":"scroll","dy":-120}
{"t":"text","s":"hello"}
{"t":"key","k":"ctrl","down":true}
{"t":"ping"}
```

**Voice:** PCM 16-bit, mono, 16 kHz, 20 ms frames (640 bytes). About 256 kbps on LAN, so no codec is needed.

Packet: `session id | sequence number | AES-GCM encrypted audio + tag`. The PC keeps a small jitter buffer (40-60 ms) and drops late packets.

## 6. Reliability

- No pong for 6 seconds means disconnected; reconnect after 1s, 2s, 4s, up to 10s
- On disconnect the PC **releases all held keys and mouse buttons**
- Try the last known IP first, then discovery, then manual IP entry
- Foreground service (type: microphone) with an ongoing notification
- The app explains how to turn off battery optimization on ColorOS
- Backup connection: USB tethering (same code)

## 7. Security

- No input is accepted without pairing
- 6-digit PIN, expires in 2 minutes, new PIN after 5 wrong tries
- A new voice key every session; a nonce is never reused
- Firewall rule for Private networks only
- No port forwarding to the internet
- Typed keys are never logged

## 8. Known limitations

- Running normally, the app cannot send input to admin windows
- It will not work on UAC prompts or the Windows lock/login screen; a real keyboard/mouse or another method is needed
- It does not work while the PC is off or asleep
- It cannot connect if AP isolation is on in the router
- Predictive text on the phone keyboard can duplicate characters, so the text diff must be handled carefully

## 9. Folder structure

```
ishara-remote/
  PROJECT.md
  protocol/PROTOCOL.md
  android/   (net/, input/, audio/, ui/, service/)
  windows/   (Net/, Input/, Audio/, Tray/)
```

## 10. Milestones

| # | Work | Pass condition (on the real phone and PC) |
|---|---|---|
| M1 | Connect by typing the IP, mouse move and click (test build only, no pairing) | Notepad can be opened |
| M2 | Keyboard, special keys, scroll, drag | Bangla and English type correctly, Ctrl+C / Ctrl+V work |
| M3 | TLS, PIN pairing, discovery, reconnect | An unpaired phone is rejected; reconnects by itself after Wi-Fi off/on |
| M4 | Voice | Clear sound in Discord/Recorder; runs 10 minutes with the screen off |
| M5 | Tray app, single exe, auto-start, APK | A fresh install works within 5 minutes |
| M6 | Online updates (GitHub Releases: Obtainium for signed APK, Velopack for Windows) and version-mismatch "please update" message | Phone updates via Obtainium and PC updates via Velopack without losing pairing/settings; incompatible versions show "please update" |

### M3 notes (security & session handling)
- An unauthenticated connection must never replace an authenticated session.
- Incoming line length must be limited to prevent unbounded memory allocation.

### M6 notes (online updates)
- Distribute through public GitHub Releases; never put a GitHub token or the signing keystore in the app or the repo.
- Android: signed release APK with the same key and a higher `versionCode` each time, installed and updated through Obtainium (no in-app updater).
- Windows: Velopack (`Setup.exe` + `.nupkg` on GitHub Releases). Note: Velopack manages an installed app directory (`VelopackApp.Build().Run()`), so distribution switches from a raw portable `.exe` to a Velopack installer (`Setup.exe`), which can still wrap a self-contained (`PublishSingleFile` or multi-file) `.NET 10` build.
- Handshake compatibility: if phone and PC are on incompatible `protocolVersion`s, show a clear `"please update"` message.

Targets (to be measured, not guaranteed): input delay under 50 ms, voice delay under 150 ms.

## 11. Rules for the coding agent

1. One milestone at a time
2. Show a short plan before writing code
3. Before saying "it works", show proof: build output, logs or test results
4. State clearly what could not be tested
5. Do not add features outside the scope
6. If the protocol changes, update `PROTOCOL.md` first

## 12. Future updates

**Rule:** no code for the features below until v1 is stable. v1 only prepares for them.

**Stable means:** M1-M5 pass, plus one week of real use with no crash, stuck key or manual reconnect.

### What v1 must already do
- Exchange `protocolVersion` and `capabilities` (e.g. `["input","voice"]`) in the handshake
- Ignore unknown messages and fields instead of crashing
- Put OS-specific code behind interfaces (`IInputInjector`, `IAudioSink`); no Windows API in network or protocol code
- Keep networking in a separate `Transport` layer and each feature in its own module
- Save the PC's MAC address on the phone during pairing (for Wake-on-LAN)
- Always use the same signing key and `applicationId`, and raise `versionCode` every release. **Back up the keystore**: without it, new versions cannot be installed over the old app
- Version the settings and paired-device data
- Use Git and tag every stable version

### After v1, one at a time
| Suggested order | Feature | Approach | Difficulty |
|---|---|---|---|
| v1.1 | Wake-on-LAN | Magic packet from the phone; must be enabled in BIOS and Windows | Easy |
| v1.2 | Control over the internet | Tailscale, no open router ports; saved address instead of discovery | Easy to medium |
| v1.3 | Camera / video | New video stream plus a virtual camera (e.g. OBS) | Medium to hard |
| v1.4 | PC screen on the phone | H.264 stream in the other direction | Hard |
| v2 | Linux, macOS, iOS | New adapters for Linux/macOS; separate iOS app, which needs a Mac to build | Hard |
| Optional | Our own audio driver | Only if installing VB-CABLE becomes a real problem; needs driver development and signing | Very hard |

Waking the PC from outside your home also needs an always-on device or router support.
