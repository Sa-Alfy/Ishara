# Ishara Remote

Use an Android phone as a **keyboard, mouse, and microphone** for a Windows PC over the same local network (Wi-Fi / Ethernet).

## Features (v1)

- **Touchpad:** Move, left/right click, double click, drag, and scroll
- **Keyboard:** Full Unicode typing from your phone's keyboard (including Bangla) + special keys (`Esc`, `Tab`, `Enter`, `Backspace`, arrows, `Ctrl`, `Alt`, `Shift`, `Win`, `F1`–`F12`)
- **Voice:** Use the phone's microphone as a PC microphone (push-to-talk & always-on) via VB-CABLE
- **Connectivity:** Auto-discovery, 6-digit PIN pairing, TLS + AES-GCM encryption, and auto-reconnect
- **Lightweight:** Single `.exe` tray app on Windows; lightweight Kotlin XML Views APK for Android (`minSdk 26`)

## Tech Stack

- **Android:** Kotlin, XML Views (`minSdk 26`)
- **Windows:** C# / .NET 8 (self-contained single-file `.exe`), Win32 `SendInput`, NAudio (WASAPI) + VB-CABLE

## Project Structure

```
ishara-remote/
├── PROJECT.md            # Full specification, architecture, and milestones
├── protocol/
│   └── PROTOCOL.md       # Wire protocol (UDP discovery, TCP/TLS input, UDP/AES voice)
├── android/              # Android app (net/, input/, audio/, ui/, service/)
└── windows/              # Windows tray receiver (Net/, Input/, Audio/, Tray/)
```

## Documentation

- [PROJECT.md](PROJECT.md) — Architecture, milestones, security, and roadmap
- [protocol/PROTOCOL.md](protocol/PROTOCOL.md) — Network protocol specification

## License

Licensed under the [MIT License](LICENSE). If you copy or distribute this software, you must include the original copyright notice and attribution to **Sa-Alfy** (`https://github.com/Sa-Alfy/Ishara`).
