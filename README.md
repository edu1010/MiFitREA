# MiFitREA

MiFitREA is an independent Android project that aims to bring the **Xiaomi Smart Band 10** and the **Xiaomi Body Composition Scale S400** together in one app. The goal is to keep your workouts, daily activity, sleep, weight, and body composition on your phone, without requiring an account or a cloud service.

Today, you might check a walk in Mi Fitness and your latest weigh-in in Xiaomi Home. We're building a shared **Health** view so you can compare your weight and activity over the same weeks, then tap any entry to see when it was recorded and which device supplied it.

> **Version 0.5.0 · experimental build.** Check the Smart Band 10 connection, review workouts from Health Connect on Android 14 or newer, log weight and browse trends. Direct workout downloads remain under investigation. Watch faces and device preferences stay on the phone.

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

## Check the band without Mi Fitness

Open **Sync** and, when prompted, tap **Check connection**. Android 12 and newer require Nearby devices access. This panel works independently of the Mi Fitness app and Health Connect. It checks paired devices by name and shows an active link only when Android reports one. A name match alone cannot verify identity. The check never scans or changes the pairing.

With an active connection, **Read battery and services** checks for an existing Bluetooth Low Energy link before opening a temporary GATT client. It looks for the standard heart rate and fitness machine services and reads battery level if the band offers it. It makes no writes and subscribes to no notifications. A classic Bluetooth connection alone is insufficient for this check.

The experimental workout decoders accept reassembled sport records and reports. They have been tested with synthetic data. They are separate from the connection check and cannot request a workout or authenticate a new session.

## Import from Mi Fitness

1. Tap **Sync**. If the band has new workouts, choose **Open Mi Fitness**, sync in the Device tab, then return to MiFitREA.
2. Tap **Read the last 7 days**. Allow Exercise access in Health Connect. Heart rate, steps, distance, speed and active calories are optional.
3. Review the sessions, select the ones you want and confirm. Close the results to see your history. Repeating an import matches existing records by source and record ID.

An empty preview means MiFitREA found no eligible records in the window. Check whether Mi Fitness shares workouts with Health Connect. This flow cannot force an export or verify which band recorded a session. It reads no routes and runs only on request. After a real import, the history hides demo sessions to keep them out of totals.

## Weigh-ins

The S400 tab supports manual entry, optional BMI, kg and lb, a target, a report with 25 possible indicators and daily, weekly and monthly trends. Missing fields remain empty. Demo weigh-ins stay separate from saved readings.

On Android 12 or later, **Listen for my S400** offers a foreground test with your scale's Bluetooth address. Grant Nearby devices, enter the address and start a 45-second scan. A blank key checks for a MiBeacon signal only. That check cannot establish identity or read measurements. The app does not connect to the scale or change its pairing.

If you already have your own scale's BLE key, you can enter it locally for one scan. Do not send it to anyone. The experimental reader checks the message and clock, requires a supported product and offers a preview. Save only a result you recognize. With both impedances you can opt into estimates using a temporary profile. The app stores confirmed values and marks estimates. It does not save the key, address, impedance readings or profile inputs. The format and estimates still need comparison with a physical S400. See [NOTICE](NOTICE) for attribution.

## Try the demo

1. Open **Workouts** and tap **Sync demo**.
2. Open **Indoor run** to see how a two-minute pause turns 20 minutes of elapsed time into 18 minutes of active time. The heart rate chart also includes a gap in the readings.
3. Open **Outdoor walk** to inspect three laps and a simulated route. No GPS data is collected.
4. Browse the monthly history, then tap **Sync demo** again. The app should add zero workouts and keep both sessions available after you restart it.

## Privacy

MiFitREA is designed for one person per installation. The app stores confirmed workouts locally in Room. The [Android manifest](app/src/main/AndroidManifest.xml) excludes Internet and network state permissions and disables automatic backups. MiFitREA only requests read access to Health Connect. Revoking access or removing an original record does not delete saved copies. Clearing app storage or uninstalling MiFitREA removes local history. Mi Fitness manages its own data and network settings separately.

Settings can export a JSON summary of saved workouts and weigh-ins to a destination you select. Routes, device identifiers, demo records and sample streams are excluded. Choose a local folder to avoid cloud sync.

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
