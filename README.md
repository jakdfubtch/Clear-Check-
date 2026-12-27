# ClearCheck

ClearCheck is a native Android security-audit starter app. It checks which installed apps currently hold selected sensitive permissions and reviews a few device settings (screen lock, developer options, and USB debugging). Findings are stored and processed on the device.

This is **not** an antivirus scanner: Android does not let an ordinary app reliably inspect other apps' private data or detect all malware and spyware. A sensitive permission is not proof that an app is malicious. ClearCheck does not inspect accessibility services, Play Protect status, or exploit vulnerabilities.

## Build

Open the repository folder in Android Studio and sync the project. Install Android SDK 35 and select JDK 17 as the Gradle JDK, then run the `app` configuration on an Android 8.0+ device or emulator. The Gradle wrapper downloads Gradle 8.11.1 on first use; the project uses Android Gradle Plugin 8.9.2. You can also build from a terminal with `./gradlew :app:assembleDebug` (Windows: `gradlew.bat :app:assembleDebug`).

The app declares `QUERY_ALL_PACKAGES` because reviewing permissions across installed apps is its core feature. Google Play restricts broad package visibility; review current Play policy and disclose this access if distributing through Google Play.