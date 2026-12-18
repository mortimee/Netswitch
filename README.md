# NetSwitch

**NetSwitch** is an Android app built with Kotlin and Jetpack Compose for Samsung One UI and Android devices that lets you choose whether each installed app uses **Auto**, **Wi-Fi Only**, **Mobile Data Only**, or **Off (Blocked)**—including user apps, Samsung One UI apps, and network-capable system apps—without opening system Settings.

## Features

- **Instant Per-App Network Control:** Switch any user or system app between **Auto**, **Wi-Fi**, **Mobile**, and **Off** directly from the main dashboard.
- **Local `VpnService` Router:** Intercepts and enforces per-app rules locally on-device with Room persistence (`netswitch.db`), binding **Mobile Only** apps directly to cellular sockets when Wi-Fi is active.
- **One UI Quick Settings Tile:** Toggle the NetSwitch shield straight from your Quick Panel (`NetSwitchTileService`).
- **One-Tap Routing Profiles:** Apply **Data Saver Shield**, **Public Wi-Fi Guard**, **Focus Offline**, or **Reset All to Auto** in a single tap.
- **Live Traffic Guard:** Inspect real-time routed and blocked packets per app.

## Download the APK via GitHub Actions

1. Open the **Actions** tab in this GitHub repository.
2. Select the latest **Build NetSwitch APK** workflow run.
3. Under **Artifacts**, download **`NetSwitch-debug-apk`**, unzip it, and install `app-debug.apk` on your Android/Samsung device.
