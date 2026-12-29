# Publishing Harkenizer to the Google Play Store

Harkenizer's GitHub Actions release pipeline (`.github/workflows/release.yml`) is already configured to build a signed Android App Bundle (`.aab`) and upload it directly to Google Play on every semantic-version release.

Because Google Play requires a few one-time human account & policy steps, follow this checklist once — after that, every future release is **1 click in GitHub Actions**.

---

## Step 1: Create Your Google Play Developer Account
1. Sign up at [Google Play Console](https://play.google.com/console/signup) (\$25 one-time registration fee).
2. Complete Google's **identity verification** (takes a couple of days for new personal accounts).
3. *(Important for new personal accounts)*: Google currently requires **at least 12 opted-in testers for 14 continuous days** on a Closed Testing track before unlocking **Production** publishing. **Internal testing** works immediately for your own Pixel without waiting!

---

## Step 2: Generate Your Upload Keystore (Once on Your PC)
Google Play requires apps to be signed with your private upload key forever. Never lose or commit this file!

Run the helper script in PowerShell from the repo root:
```powershell
.\scripts\generate-upload-keystore.ps1
```
This creates `harkenizer-upload.jks` (git-ignored) and copies the base64 string (`KEYSTORE_BASE64`) to your clipboard. Save a backup copy of `harkenizer-upload.jks` and the password in your password manager!

---

## Step 3: Add Signing Secrets to GitHub
In your GitHub repository → **Settings → Secrets and variables → Actions → New repository secret**, add:
- `KEYSTORE_BASE64`: Paste from your clipboard
- `KEYSTORE_PASSWORD`: The password you entered
- `KEY_ALIAS`: `harkenizer-upload`
- `KEY_PASSWORD`: Same password you entered

Now run **Actions → Release APK & Google Play → Run workflow** (`play_track: none` or `internal`) — your GitHub Release will include **both `harkenizer-vX.Y.Z.apk` and `harkenizer-vX.Y.Z.aab`**!

---

## Step 4: Create the App & Do Your First Manual `.aab` Upload in Play Console
*(Google Play's API rejects automated uploads until an app has had **one** `.aab` uploaded manually through the Play Console web UI.)*

1. In [Google Play Console](https://play.google.com/console/), click **Create app**:
   - **App name:** `Harkenizer`
   - **Default language:** English (United States)
   - **App or game:** App • **Free**
2. Under **App content** (left sidebar), fill out the required declarations:
   - **Privacy Policy URL:** Link to your hosted policy (for example `https://github.com/JDubbTX/harkenizer/blob/main/docs/PRIVACY_POLICY.md` or GitHub Pages).
   - **Data Safety:** Declare that audio recordings, transcripts, and API keys stay local on-device unless the user configures their own Gemini API key / optional connectors; no analytics or ads.
   - **Foreground Service Permissions:** Check **`microphone`** (always-on recording / Gemini Live voice), **`connectedDevice`** (Omi BLE wearable audio), and **`mediaPlayback`** (playing saved audio recordings with lock-screen controls).
   - **Special App Access (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`)**: Either explain clearly in the App Access form that users optionally opt into disabling battery optimization so always-on BLE/mic listening isn't killed overnight — or remove that permission from `AndroidManifest.xml` if reviewers ask to simplify permissions.
   - **Content Rating**, **Target Audience** (18+ / Adults recommended), and **Ads** (No ads).
3. Prepare your **Store Listing** assets:
   - App Icon (`512x512` PNG)
   - Feature Graphic (`1024x500` PNG)
   - At least **2–4 phone screenshots** from your Pixel (Live, Summary/TODOs, Recordings, Settings/Connectors)
4. Download `harkenizer-vX.Y.Z.aab` from your latest GitHub Release and upload it manually once under **Testing → Internal testing → Create new release**. (Let Play App Signing manage the distribution key — it's enabled by default.)

---

## Step 5: Enable Automated Play Store Uploads from GitHub
Once your first manual `.aab` is saved in Play Console:

1. Open [Google Cloud Console](https://console.cloud.google.com/) (select or create a project linked to Play Console), enable the **Google Play Android Developer API**, and create a **Service Account** with a JSON key file.
2. In **Google Play Console → Users and permissions → Invite new users**, paste the Service Account's `client_email` (`...@...iam.gserviceaccount.com`) and grant it **Releases** permissions (`Manage tracks` / `Release to testing tracks` / `Release apps to production`) for **Harkenizer**.
3. Copy the entire contents of that downloaded Service Account `.json` file into a GitHub Secret:
   - `PLAY_SERVICE_ACCOUNT_JSON`

---

## Step 6: Enable Automated Tester Announcement Emails (Google Group)
To automatically email `harkenizer-closed-alpha-testers@googlegroups.com` whenever a release is published:

1. Use a Google account that is allowed to post to `harkenizer-closed-alpha-testers@googlegroups.com`.
2. Ensure **2-Step Verification** is enabled on that Google account, then create a 16-character **Google App Password** at [Google Account → App Passwords](https://myaccount.google.com/apppasswords).
3. In your GitHub repository → **Settings → Secrets and variables → Actions → New repository secret**, add:
   - `SMTP_USERNAME`: Your Gmail address (e.g., `you@gmail.com`)
   - `SMTP_PASSWORD`: The 16-character Google App Password (no spaces required)
4. *(Optional overrides)*:
   - `SMTP_HOST`: Defaults to `smtp.gmail.com`
   - `SMTP_PORT`: Defaults to `587` (uses STARTTLS; port `465` uses SSL)
   - `SMTP_FROM`: Defaults to `Harkenizer Releases <SMTP_USERNAME>`
   - `RELEASE_NOTIFY_TO`: Defaults to `harkenizer-closed-alpha-testers@googlegroups.com`

---

## Step 7: One-Click Automated Releases Forever
From then on:
- Go to **GitHub → Actions → Release APK & Google Play → Run workflow**
- Pick **`bump`** (`patch` / `minor` / `major`), **`play_track`** (`internal`, `alpha`, `beta`, or `production`), and keep **`notify_testers`** checked
- GitHub Actions runs unit tests, builds & signs your `.apk` + `.aab`, creates the SemVer git tag & GitHub Release, uploads the new `.aab` straight to Google Play, and emails your closed alpha testing Google Group!
