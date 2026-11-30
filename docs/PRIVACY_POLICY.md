# Privacy Policy for Harkenizer

**Last updated:** November 29, 2026

Harkenizer ("the App") is an open-source personal audio transcription, summarization, and voice assistant application for Android (`com.harkenizer.app`). We designed Harkenizer so your audio recordings and transcripts stay under your direct control.

## 1. Information Stored Locally on Your Device
By default, Harkenizer stores all of the following **only locally on your device**:
- Audio recordings (`.wav` segments captured from your phone microphone, Bluetooth/USB-C microphone, imported audio files, or an optional connected BLE wearable such as an Omi pendant)
- Offline speech-to-text transcripts and daily/weekly briefings
- Voice profile reference clips and TO-DO items
- App settings, your API keys, and any optional OAuth tokens (stored in private app storage with `android:allowBackup="false"` so Android Cloud Backup does not upload them)

Harkenizer has **no central Harkenizer backend**, **no advertising SDKs**, and **no analytics or telemetry tracking**.

## 2. Optional Third-Party Services You Connect
Depending on which features you choose to enable and configure:
- **Google Gemini API (BYO API Key):** When you enable AI summarization, speaker identification, daily/weekly digests, or Gemini Live 2-way voice, the relevant audio or transcript text is sent directly from your device to Google's Gemini API using your personal API key.
- **On-Device Calendar & Contacts (Optional Permissions):** If you grant Calendar (`READ_CALENDAR` / `WRITE_CALENDAR`) or Contacts (`READ_CONTACTS`) permissions, Harkenizer reads/creates calendar events or looks up contact names on-device to assist your Gemini Live voice requests.
- **Google / Microsoft 365 / Remote MCP Connectors (Optional):** If you explicitly sign in to Google (Gmail, Google Calendar, Google Tasks), Microsoft 365 (Outlook Mail, Calendar, Microsoft To Do), or a custom remote MCP server, Harkenizer exchanges OAuth tokens directly with your authorized provider solely to fulfill requests you initiate.
- **On-Device Speech Model Downloads:** Choosing to download the offline speech-to-text model fetches public model files directly to your device storage.

## 3. Permissions We Request
- **Microphone (`RECORD_AUDIO`)**: Capture audio for on-device transcription, Voice Profiles, and Gemini Live.
- **Bluetooth (`BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`)**: Optional discovery and audio streaming from a supported BLE wearable or Bluetooth headset.
- **Notifications & Foreground Services (`POST_NOTIFICATIONS`, `FOREGROUND_SERVICE_*`)**: Keep always-on transcription or audio playback reliable in the background with a visible notification.
- **Calendar & Contacts (Optional)**: Only requested if you tap **Connect Calendar** or **Connect Contacts** under Settings → Connectors.

## 4. Data Retention & Deletion
- You can delete individual recordings (both audio files and transcripts), Voice Profiles, Daily/Weekly summaries, and TODO items at any time inside the App.
- Uninstalling Harkenizer removes all local app databases, audio files, settings, and OAuth tokens from your device.

## 5. Children's Privacy
Harkenizer is not directed at children under 13 and does not knowingly collect personal data from children.

## 6. Contact & Source Code
Harkenizer is open-source at [https://github.com/JDubbTX/harkenizer](https://github.com/JDubbTX/harkenizer). For privacy questions or deletion inquiries, please open an issue in the repository.
