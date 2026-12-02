# Harkenizer — Open-Source Always-On Voice Memory, On-Device STT & Gemini Assistant

**Harkenizer** is a native Kotlin + Jetpack Compose Android app for always-on conversation capture, speaker-diarized summarization, and real-time voice assistance. It **works standalone using your phone's built-in microphone** (no external hardware required) and also supports optional **BasedHardware Omi** wearable BLE pendants.

[![Buy Me a Coffee](https://img.shields.io/badge/Buy%20Me%20a%20Coffee-Support%20Harkenizer-FFDD00?logo=buy-me-a-coffee&logoColor=black)](https://buymeacoffee.com/JDubbTX)

---

## In Action

<p align="center">
  <img src="docs/media/harkenizer-walkthrough.gif" alt="Harkenizer app walkthrough" width="280" />
</p>

| Live | Summaries & TODOs | Recordings | Settings & Connectors | Usage & Storage Stats |
| :---: | :---: | :---: | :---: | :---: |
| <img src="docs/media/screen-live.png" alt="Live screen" width="180" /> | <img src="docs/media/screen-summary.png" alt="Summary & TODOs screen" width="180" /> | <img src="docs/media/screen-recordings.png" alt="Recordings screen" width="180" /> | <img src="docs/media/screen-settings.png" alt="Settings & Connectors screen" width="180" /> | <img src="docs/media/screen-stats.png" alt="Usage & Storage Statistics modal" width="180" /> |

---

## Features

- **Standalone Phone Mic + Optional External Pendant**
  - Record and transcribe continuously using your phone's built-in microphone out of the box, or optionally connect a **BasedHardware Omi** BLE pendant with automatic reconnection, battery monitoring, and audio decoding (`Opus`, `Opus FS320`, `PCM16`, `PCM8`, `MuLaw`).
  - Header **Listening / Paused** toggle (or **double-tap** on an Omi pendant button) pauses/resumes capture and dims the pendant LED.
- **Offline On-Device Transcription (Sherpa-ONNX)**
  - Runs a streaming English Zipformer neural model locally on your phone — free, private, and continuous with a configurable silence pause before finalizing a note.
- **Automatic Gemini Summarization, Diarization & Smart Cleanup**
  - Listens directly to each saved `.wav` recording (`gemini-3.8-flash`) to fix STT typos, produce a color-coded speaker script, and generate a **Title**, **Summary**, **Key Points**, **Action Items**, **Category**, and `#tags`.
  - Automatically backs off on transient congestion (`RETRYING`) while surfacing hard daily quota errors immediately.
  - Marks low-substance chatter for optional auto-deletion after *N* days (tap ★ to star/protect any recording).
- **Bluetooth / USB-C Microphones & Extensible BLE Drivers**
  - When recording without a pendant, Harkenizer automatically detects connected **Bluetooth headsets/earbuds (SCO / LE Audio)**, **USB-C microphones**, and **wired headsets**, with quick input switching (`Auto` / `Phone Mic` / `Bluetooth / USB`) right on the Live screen.
  - External BLE wearables use the pluggable `BleWearableDriver` interface (`OmiWearableDriver` built-in), ready for community-contributed drivers.
- **Voice Profiles & Speaker Recognition**
  - Enroll friends, coworkers, or yourself in **Settings → Voice Profiles** (5–10s sample via phone mic or Omi pendant), with **Play**, **Redo**, **Rename**, and **Remove**.
  - When an unrecognized `SPEAKER 1` / `SPEAKER 2` shows up in a transcript, tap **`+ Assign voice`** right inside the recording to listen to an auto-extracted clip, save it as a new voice profile, and immediately update the transcript.
- **Push-Button 2-Way Gemini Live Voice + Live Memory + MCP Tools**
  - **Single-tap** your pendant button to start/stop a real-time 2-way voice conversation (`gemini-3.8-live`) with adaptive speaker-echo protection and automatic earbud routing (**double-tap** pauses/resumes always-on listening).
  - Queries your saved Harkenizer recordings on the fly (`RecordingMemoryTools`) and connects to **Remote Streamable HTTP MCP Servers** (OAuth 2.1 + PKCE, automatic local timezone localization for Microsoft Graph calendar/email times).
- **Daily & Weekly Summaries + Prominent TODOs**
  - View auto-generated or on-demand Daily and Weekly briefings in the **Summaries** tab alongside an interactive **To-Do List** surfaced on both **Summaries** and **Live** screens, with direct links back to source recordings and configurable first-open auto-generation toggles in Settings.
- **Unified Connectors (Phone + Direct Google/M365 OAuth + MCP)**
  - Claude-style **Connectors** hub in Settings with one-tap switches for zero-setup Phone actions (Calendar, Contacts, Calls, Alarms, Notifications), direct **Google** / **Microsoft 365** OAuth connections, and custom **Remote Streamable HTTP MCP Servers**.
- **Usage & Storage Statistics + Smart Cleanup**
  - Tap the top-right Usage Pie badge to view **Daily / Weekly / Monthly** API spend and recorded-time charts, token counts, and total storage used, plus a sortable storage cleanup list in Settings.
- **Android Auto Companion**
  - Hands-free Android Auto interface with a prominent **Start / Stop Vehicle Mic** button and steering-wheel voice interaction powered by Gemini.
- **Native Voice Recorder Import & Quality-of-Life**
  - Import audio files or share directly from Google Pixel Recorder / Android Voice Recorder.
  - Collapsible Settings categories, **About Harkenizer** version info, and **Light / Dark / System** brightness modes + **5 color themes**.

---

## Setup & Real-World Plan Notes

### Google Gemini API Key (and Google AI Pro Plans)
Harkenizer uses the standard **Gemini Developer API** (consumer subscriptions don't provide third-party OAuth directly). The author runs Harkenizer on a **Google AI Pro (5 TB) Family plan**, which includes recurring monthly **Google Developer Program API credits** (`$10/month`) usable in Google AI Studio:
1. Sign into [Google AI Studio](https://aistudio.google.com/apikey) and claim any included monthly developer credits under [Google Developer Program](https://me.developers.google.com/benefits). *(Note: if AI Studio is in `Prepay` mode with `$0.00` cash balance, adding the minimum `$5` top-up with Auto-Reload OFF unlocks your monthly credits, which are spent first before prepay cash.)*
2. Click **Create API key** (`AIza...`).
3. Open **Harkenizer → Settings → Google Gemini API**, paste the key, and tap **Save & Verify Key**.

### Self-Hosted Microsoft 365 MCP Server (Entra + Cloudflare Tunnel)
The author also connects Harkenizer to a self-hosted read-only **Microsoft 365 Mail & Calendar MCP server** using a **Microsoft 365 Family plan** (which includes access to Microsoft Azure / Entra ID for App Registrations) and a **Cloudflare Tunnel** on a personal domain.

Quick checklist (see the full walkthrough in **[docs/M365_MCP_SETUP.md](docs/M365_MCP_SETUP.md)**):
1. Register an app in [Azure Portal → Microsoft Entra ID](https://portal.azure.com/) (`Personal Microsoft accounts only`), add delegated Graph permissions (`Mail.Read`, `Calendars.Read`, `MailboxSettings.Read`, `User.Read`, `offline_access`), and add **`http://localhost:3000/callback`** under **Authentication → Web → Redirect URIs**.
2. Point a cheap or free personal domain to Cloudflare DNS and create a free [Cloudflare Tunnel](https://developers.cloudflare.com/cloudflare-one/connections/connect-networks/) (`cloudflared`) pointing to `http://m365-mcp:3000`.
3. Run `@softeria/ms-365-mcp-server` + `cloudflared` with the Docker Compose config in **[docs/M365_MCP_SETUP.md](docs/M365_MCP_SETUP.md)**.
4. Add your `https://mcp.yourdomain.com` URL in **Harkenizer → Settings → MCP Servers** and sign in once via Chrome.

---

## Architecture

```text
app/src/main/java/com/harkenizer/app/
├── audio/        # Bluetooth SCO/LE Audio & USB-C mic router, WAV recorder, MediaPlayer, multi-format importer
├── auto/         # Android Auto CarAppService & hands-free vehicle mic screen
├── ble/          # Pluggable BleWearableDriver registry, Omi protocol/Opus decoder, GATT manager
├── data/         # Room DB (v6 w/ migrations), DataStore settings, daily/monthly usage tracker
├── gemini/       # Summarizer + speaker matching, Gemini Live WebSocket, memory & digest tools
├── integrations/ # Unified Phone tools + Direct Google / Microsoft 365 OAuth connectors
├── mcp/          # Streamable HTTP MCP client, OAuth 2.1 + PKCE, schema bridge, TZ localizer
├── service/      # Foreground service orchestrating BLE, STT, Live, retries & cleanup
├── stt/          # Sherpa-ONNX streaming recognizer & one-tap model downloader
├── ui/           # Jetpack Compose screens, Summaries/TODOs, Settings/Connectors, Live & charts
└── voice/        # Voice Profile repository, audio clip slicer & mic sample recorder
```

---

## Building from Source

### Prerequisites
- **JDK 17** and **Android SDK (API 35)** (or Android Studio)
- Download the **Sherpa-ONNX v2.0.3 Android AAR** (~51 MB, excluded from git) into `app/libs/`:

```powershell
# Windows PowerShell
.\scripts\download-sherpa-aar.ps1
```
```bash
# macOS / Linux
./scripts/download-sherpa-aar.sh
```

### Build & Run Tests
```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```
Or use the helper script to build and install onto a USB / Wi-Fi ADB connected phone:
```powershell
.\build-and-install.ps1 -Install
```

---

## Adding Support for New Wearables (Contributing)

Harkenizer does not assume you own proprietary hardware, and **external BLE wearables are completely optional**. Today, BasedHardware Omi support is implemented via `OmiWearableDriver`, while non-pendant users can record directly through their phone microphone or any connected Bluetooth / USB-C / wired mic.

Community PRs are warmly welcomed for additional wearables — including **Limitless Pendant**, **Plaud Note / NotePin**, **AI Glasses**, and custom ESP32/nRF BLE microphones — using the pluggable driver interface in [`BleWearableDriver.kt`](app/src/main/java/com/harkenizer/app/ble/BleWearableDriver.kt):

1. **Implement `WearableAudioDecoder`**: Reassemble incoming BLE notifications from your device and decode them into `16 kHz` `16-bit` mono PCM (`ShortArray`) frames.
2. **Implement `BleWearableDriver`**: Define your wearable's BLE service/characteristic UUIDs, `matchesAdvertisement(...)`, `matchesGattServices(...)`, codec decoding, and optional hardware button/LED hooks (`OmiWearableDriver` is a complete reference).
3. **Register in `BleWearableRegistry.drivers`**: Add your driver to `BleWearableRegistry` so `OmiBleManager` automatically discovers, connects, and streams audio from your hardware alongside Omi.

---

## Privacy & Security
- All recordings, offline transcripts, and Voice Profiles stay stored locally on your device (`android:allowBackup="false"` prevents Android Cloud Backup from syncing API keys or OAuth tokens).
- Audio is only sent to Google Gemini when you summarize a recording or activate 2-way Gemini Live.
- No analytics, telemetry, or third-party tracking SDKs.

---

## Support

If you find Harkenizer useful and would like to support ongoing open-source development:

- **[Buy Me a Coffee](https://buymeacoffee.com/JDubbTX)**
- **[GitHub Sponsors](https://github.com/sponsors/jdubbtx)**

---

## License

Released under the **MIT License** — see [LICENSE](LICENSE).
