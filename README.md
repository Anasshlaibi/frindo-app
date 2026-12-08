# Duo — Private Photo & Video Space for Two

Production Android app in Kotlin, Jetpack Compose, Material 3, CameraX, Media3, Jetpack Glance, and Firebase.

## Project Structure
```
duo/
├─ gradle/libs.versions.toml      Version catalog
├─ build.gradle.kts, settings.gradle.kts
├─ firebase-blueprint.json        Firestore schema blueprint
├─ firestore.rules, storage.rules, firebase.json
├─ firestore.test.js              Local Firestore security rules test suite
├─ functions/                     Cloud Functions for FCM push notifications
└─ app/
   ├─ build.gradle.kts
   ├─ google-services.json        Provisioned Firebase Android configuration
   └─ src/main/
      ├─ res/
      │  ├─ drawable/             Adaptive icon layers, notification icon & editorial art
      │  ├─ font/                 Bundled Outfit, Plus Jakarta Sans & JetBrains Mono fonts
      │  ├─ mipmap-*/             Adaptive & legacy launcher icons
      │  └─ values/               strings.xml, themes.xml, firebase_applet_config.xml
      └─ java/com/duo/snaps/
         ├─ DuoApp.kt, MainActivity.kt
         ├─ data/                 Models.kt · MediaCompressor.kt · Repository.kt · FirestoreError.kt
         ├─ push/                 DuoMessagingService.kt
         ├─ widget/               PartnerWidget.kt (Jetpack Glance)
         └─ ui/                   AppRoot.kt · theme/Theme.kt · components/VideoPlayer.kt
                                  onboarding/ · home/ · camera/ · viewer/
```

## Firebase Console Setup
Firebase Authentication (Google Sign-In) and Cloud Firestore (Enterprise edition, database ID in `app/src/main/res/values/firebase_applet_config.xml`) are already provisioned and connected via `app/google-services.json`.

To enable media uploads and server-triggered push notifications in the Firebase Console (`gen-lang-client-0386298739`):
1. **Firebase Storage:** Open *Build → Storage → Get started* and deploy `storage.rules` (`firebase deploy --only storage`).
2. **Cloud Messaging & Functions:** FCM HTTP v1 is enabled by default. Deploy `functions/index.js` (`cd functions && npm install && cd .. && firebase deploy --only functions`) on the Blaze plan to push new-snap and live-reaction notifications.
3. **Home Screen Widget:** Long-press the Android home screen → *Widgets* → **Duo**.
