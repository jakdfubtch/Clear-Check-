# ClearCheck

ClearCheck is a lightweight, 100% offline native Android security-audit app (`minSdk 26`, `targetSdk 35`, zero `INTERNET` permission). It inspects installed apps for risky permission combinations, active privileged capabilities, install sources, signing fingerprints, and key device security settings — all on-device.

> **Honest scope:** ClearCheck is **not** a traditional antivirus scanner and cannot guarantee detection of all malware or spyware. Android isolates apps from each other's private data and code. A sensitive permission or risk signal is a prompt to review an app, not proof that it is malicious.

## What ClearCheck v1.1 Checks

- **Installed app permissions & combinations** — flags high-risk granted permissions (SMS, call logs, microphone, camera, background location, contacts, sensors) and risky pairings such as SMS read + internet, background location + mic/call log, accessibility + screen overlay, and hidden-icon apps with sensitive access.
- **Active privileged access** — detects enabled **Accessibility Services** (including screen-reading and gesture capabilities), active **Device Admin** apps, and (where readable) **Notification Listeners**.
- **Install source & integrity signals** — highlights apps installed outside known app stores (sideloaded), apps with no home-screen launcher icon, debuggable non-system builds, older target SDKs, and each app's signing certificate **SHA-256** fingerprint.
- **Device security checks** — reviews screen lock, USB debugging, wireless debugging (Android 11+), developer options, and Android security patch date, with direct shortcuts to the relevant Android Settings screens.
- **Offline text report export** — share a plain-text summary using Android's share sheet only when you choose.

## Build

Open the repository folder in Android Studio and sync the project (Android SDK 35, JDK 17). You can also build from a terminal:

```bash
./gradlew :app:assembleDebug
```

The installable debug APK is generated at:

```
app/build/outputs/apk/debug/app-debug.apk
```

## Permissions

ClearCheck declares only `QUERY_ALL_PACKAGES` because reviewing permissions across installed apps is its core feature. It declares **no** `INTERNET` permission, so scan findings never leave your device. Google Play restricts broad package visibility; review current Play policy and disclose this access if distributing through Google Play.