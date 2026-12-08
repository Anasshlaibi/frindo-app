# Duo — private photo/video space for two (Kotlin · Compose · Firebase)

## Project structure
```
duo/
├─ gradle/libs.versions.toml      version catalog
├─ build.gradle.kts, settings.gradle.kts
├─ firestore.rules, storage.rules, firebase.json
├─ functions/                     Cloud Function that sends the FCM pushes
├─ app/
│  ├─ build.gradle.kts
│  └─ src/main/java/com/duo/snaps/
│     ├─ DuoApp.kt, MainActivity.kt
│     ├─ data/    Models.kt · MediaCompressor.kt · Repository.kt
│     ├─ push/    DuoMessagingService.kt
│     ├─ widget/  PartnerWidget.kt (Glance)
│     └─ ui/      AppRoot.kt · theme/ · components/VideoPlayer.kt
│                 onboarding/ · home/ · camera/ · viewer/
```
Architecture: MVVM. `Repository` (Firestore/Storage/Auth/compression) → ViewModels (`StateFlow`) → Compose screens.

## Firebase setup
1. **Create project** at console.firebase.google.com → *Add Android app* with package `com.duo.snaps`.
2. **SHA-1** (needed for Google Sign-In): run `./gradlew signingReport`, paste the debug SHA-1 into
   *Project settings → Your apps → SHA certificate fingerprints*.
3. **Download `google-services.json`** (after step 2) and place it in `app/google-services.json`.
4. **Authentication → Sign-in method**: enable **Google** and **Anonymous**.
   (Re-download `google-services.json` after enabling Google so it contains the web client ID.)
5. **Firestore Database → Create database** (production mode, pick a region).
6. **Storage → Get started** (same region ideally).
7. **Cloud Messaging**: nothing to toggle — the FCM HTTP v1 API is on by default.
8. **Deploy rules + function** (Node 20, `npm i -g firebase-tools`):
   ```
   firebase login && firebase use <your-project-id>
   cd functions && npm install && cd ..
   firebase deploy --only firestore:rules,storage,functions
   ```
   - Cloud Functions need the **Blaze** (pay-as-you-go) plan; usage for two people is effectively free.
   - The Storage rules read Firestore (cross-service rules); the CLI will offer to grant the needed IAM role — accept it.
9. Open the project in Android Studio (JDK 17), sync, run on **two devices** (or a device + emulator with Google Play).
   Device A: *Create a Space* → share the code. Device B: *Join a Space*.
10. Long-press the home screen → Widgets → **Duo** to add the widget.

## Behaviour notes / decisions
- **Views:** a view is consumed when the viewer *opens* (so killing the app can't grant free replays); the media expires
  on close once `viewsRemaining == 0`. Timed = one view for N seconds with a circular countdown.
- **Auto-delete:** `Repository.expirePost` → `storageRef.delete()` then `expired = true`, `mediaUrl = ""`.
  A sweep in `HomeViewModel` cleans up anything left behind if the app died mid-view.
- **FLAG_SECURE** is set on the viewer window and lifted only for *Permanent* media.
- **Stars:** +1 on upload; +1 bonus on the first reaction to a partner post made within 1 h of it being sent (once per post).
- **Streak:** day counts when both members posted (device-local date). Warning card appears in the last 6 h.
- **Widget:** shows the partner's latest non-expired photo. Because a View-once/timed photo on a home screen would
  bypass the ephemeral rules, such posts show a "New snap waiting 📸" tile (tap → opens it in the viewer).
  Set `SHOW_EPHEMERAL_ON_WIDGET = true` in `PartnerWidget.kt` to show them anyway.
- **Push:** data-only FCM sent by the Cloud Function (clients can't safely send pushes); the app builds the notification
  and refreshes the widget.
- **Known trade-offs:** scoring/streaks are client-written (fine for two trusting people — move to a Cloud Function if
  you want it cheat-proof); media is served via Firebase download URLs (unguessable token, invalid after deletion);
  video upscaling isn't prevented for sources smaller than 720p; versions in `libs.versions.toml` should be bumped to latest.
- Replace the placeholder launcher icon (`@android:drawable/ic_menu_camera`) before shipping.

# frindo-app
