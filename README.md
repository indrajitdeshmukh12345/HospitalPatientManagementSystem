# Clinic Records

An Android tablet app that replaces the paper patient file for a clinic with one doctor. It works without internet. Built for the Samsung Galaxy Tab A7 (SM-T505), and runs on Android 10 or later.

**Never put real patient details, backups, screenshots of real records or the signing key in this repository.**

## What it does

- Finds a patient by any part of a phone number or the start of any word in the name.
- Records a visit with quick picks and typing: complaint, vitals, diagnosis, medicines, notes and follow-up.
- Turns speech into text for the complaint, diagnosis and notes, and finds medicines by voice. Needs internet; typing always works.
- Shows the whole visit for checking before anything is saved. Medicines repeated from an earlier visit must be confirmed again.
- Keeps the earlier version whenever a saved visit is corrected.
- Keeps an unfinished visit if the tablet locks, restarts or runs out of battery.
- Locks with a PIN after 5 minutes without use.
- Backs up to the doctor's own Google Drive, encrypted with a recovery key that only the doctor has.

Reception access, appointments, billing and printed prescriptions are not part of the app yet.

## Build and test

You need JDK 17 or later and the Android SDK. Android Studio includes both.

```
./gradlew :app:testDebugUnitTest          # all tests that run on a computer; screen pictures go to app/build/screens
./gradlew :app:connectedDebugAndroidTest  # encryption and PIN checks on a connected tablet or emulator (debug app only)
./gradlew :app:assembleRelease            # the app to install, in app/build/outputs/apk/release
```

## Signing

An update installs only if it is signed with the same key as the app already on the tablet. If the key is lost, the app must be removed and its records restored from a backup, so keep a copy of the key somewhere safe.

Create `keystore.properties` in the top folder. Git ignores it and the key file.

```
storeFile=/full/path/to/clinic-release.jks
storePassword=...
keyAlias=clinic
keyPassword=...
```

## Connect Google Drive (once)

Google only lets registered apps use Drive. This is free. Until it is done, use **Settings > Backup > Save a backup copy**.

1. In the [Google Cloud console](https://console.cloud.google.com/), create a project and enable the **Google Drive API**.
2. Under **Google Auth Platform**, set up the app as **External**, add the scope `https://www.googleapis.com/auth/drive.file`, and publish it to **Production**. If it stays in Testing, Google signs the app out every 7 days.
3. Create an OAuth client of type **Android** with package name `com.clinic.records` and the SHA-1 of the signing key:
   `keytool -list -v -keystore clinic-release.jks`
4. On the tablet, open **Settings > Backup > Connect Google Drive**.

## Set up voice (once)

Voice uses Whisper large-v3-turbo on Cloudflare Workers AI. The free plan gives 10,000 units a day, which is about 214 minutes of speech, and resets at 5:30 AM India time. On the free plan nothing is charged: voice stops until the reset.

1. Create a free account at [Cloudflare](https://dash.cloudflare.com/sign-up/workers-and-pages) and stay on the free plan.
2. In the dashboard, open [Workers AI](https://dash.cloudflare.com/?to=/:account/ai/workers-ai) and select **Use REST API**.
3. Select **Create a Workers AI API Token**, then **Create API Token**, and copy it. Copy the **Account ID** too.
4. On the tablet, open **Settings > Voice**, paste both and tap **Save**. Tap **Speak** there to try it.

The token is stored encrypted on the tablet. It is not in the code, the install file or the backups, so enter it again on a new tablet. **Never put it in this repository.** If it leaks, delete it in Cloudflare and create a new one.

The app sends only the sound, the language and a short list of common words from the clinic's own lists. The recording stays in memory and is dropped once the text appears. The doctor should not say the patient's name.

## How it is put together

| Folder | What is in it |
| --- | --- |
| `data` | Records, search and the rules for saving. The visit form is stored as JSON (`VisitContent`), so new fields need no database migration. |
| `security` | PIN, recovery key, voice token, and keys sealed by the tablet's hardware |
| `backup` | Encrypted backup file, restore, Google Drive and the daily schedule |
| `voice` | Microphone recording and the speech service. To change the service, replace `CloudflareSpeech`. |
| `ui` | Screens, written with Jetpack Compose |

The database is encrypted with SQLCipher. The PIN controls who can open the app, but it is not the encryption key, so backups can run while the app is locked. Set a screen lock on the tablet as well.
