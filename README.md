# MiFitREA

MiFitREA is an independent Android project that aims to bring the **Xiaomi Smart Band 10** and the **Xiaomi Body Composition Scale S400** together in one app. The goal is to keep your workouts, daily activity, sleep, weight, and body composition on your phone, without requiring an account or a cloud service.

Today, you might check a walk in Mi Fitness and your latest weigh-in in Xiaomi Home. We're building a shared **Health** view so you can compare your weight and activity over the same weeks, then tap any entry to see when it was recorded and which device supplied it.

> **Current status — workout demo.** You can explore two simulated workouts in English or Spanish. The app does not yet read real health data, pair with either device, or send data to other apps.

## What we're building

Our long-term goal is to let you use both devices without relying on Mi Fitness or Xiaomi Home. We're working toward feature parity for these two devices wherever the original firmware and offline operation allow it. Each device will have its own tab alongside the shared Health view.

| Area | Goal |
| --- | --- |
| **Band** | Sync workouts and daily activity over Bluetooth. Review heart rate, sleep, blood oxygen, and stress. Manage notifications, alarms, and tracking preferences. |
| **Scale** | Record weigh-ins and track all 25 indicators in the S400 report. Show which values come from the scale and which are estimates or calculations. Keep unassigned readings out of your history until you confirm them. |
| **Health** | Compare trends across both devices, preserve the source of each record, and count a workout only once even if it arrives through multiple apps. |
| **Watch faces** | Create and preview original designs, send several to the band, and switch between them on the band. Explore touch actions and mini-games where the stock firmware allows them. |
| **Sharing** | Choose what to share through Health Connect with compatible apps such as Google Fit and Samsung Health. Export selected workouts for Strava, with the option to leave out location data. |

## First milestone — sync a real workout

We're starting with the Smart Band 10. The first milestone is complete when you can finish a workout, sync it directly over Bluetooth, reopen the app offline, and see the session exactly once after a second sync.

During development, we want to preserve existing pairings with Mi Fitness and Xiaomi Home. We're also building an optional Health Connect importer for workouts that Mi Fitness has already shared. That path still depends on Mi Fitness. Direct sync on the original firmware remains unverified.

## Try the demo

1. Open **Workouts** and tap **Sync demo**.
2. Open **Indoor run** to see how a two-minute pause turns 20 minutes of elapsed time into 18 minutes of active time. The heart rate chart also includes a gap in the readings.
3. Open **Outdoor walk** to inspect three laps and a simulated route. No GPS data is collected.
4. Browse the monthly history, then tap **Sync demo** again. The app should add zero workouts and keep both sessions available after you restart it.

## Privacy

MiFitREA is designed for one person per installation. The demo stores workouts locally in Room. The [Android manifest](app/src/main/AndroidManifest.xml) excludes Internet and network state permissions and disables automatic backups. Uninstalling the app can erase your local history.

Sharing will be off by default. If you choose to export data, the receiving app may keep a copy or sync it to its own cloud service.

## Build and test

The app uses Kotlin, Jetpack Compose, and Room. The current minimum is Android 8.0 (API 26).

- Use JDK 17 or newer. The development setup uses JDK 21, Android SDK Platform 36, and Build Tools 35.0.0.
- Set `ANDROID_HOME` or add `sdk.dir=/path/to/android-sdk` to an untracked `local.properties` file in the project root.
- The included Gradle wrapper downloads Gradle 8.14.9 on first use. The initial build and test run need Internet access to fetch dependencies and Robolectric resources.

Run these commands from the project root.

| Task | Windows (PowerShell or cmd) | Linux or macOS |
| --- | --- | --- |
| Build the debug APK | `.\gradlew.bat assembleDebug` | `sh gradlew assembleDebug` |
| Run unit tests | `.\gradlew.bat testDebugUnitTest` | `sh gradlew testDebugUnitTest` |
| Run Android lint | `.\gradlew.bat lintDebug` | `sh gradlew lintDebug` |

Gradle writes the APK to `app/build/outputs/apk/debug/app-debug.apk`. The JVM and Robolectric tests use synthetic data and run without a phone or emulator. Hardware compatibility requires separate testing on real devices.

## License and affiliation

MiFitREA is an independent project with no affiliation with Xiaomi. A license has not yet been selected.
