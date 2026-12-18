# NetSwitch

**NetSwitch** is an Android app built with Kotlin and Jetpack Compose for Samsung One UI and Android devices that lets you choose whether each installed app uses **Auto**, **Wi-Fi Only**, **Mobile Data Only**, or **Off (Blocked)**—including user apps, Samsung One UI apps, and network-capable system apps—without opening system Settings.

## Features

- **All Packages & UID Grouping:** Queries installed, disabled, and hidden system packages (`MATCH_UNINSTALLED_PACKAGES | MATCH_DISABLED_COMPONENTS` with `QUERY_ALL_PACKAGES`) and groups shared-UID packages (such as `UID 1000` Android System, Samsung GNSS/Fused Location, and MDM agents) together just like InviZible Pro.
- **Instant Per-App & Per-UID Control:** Switch any user app, Samsung One UI app, or system UID group between **Auto**, **Wi-Fi**, **Mobile**, and **Off** directly from the main dashboard.
- **Dual-Stack IPv4 + IPv6 `VpnService` Router:** Routes both IPv4 (`0.0.0.0/0`) and IPv6 (`::/0`) with dual-stack DNS and Room-persisted rules (`netswitch.db`), blocking leaks on either protocol and binding **Mobile Only** apps directly to cellular sockets when Wi-Fi is active.
- **One UI Quick Settings Tile:** Toggle the NetSwitch shield straight from your Quick Panel (`NetSwitchTileService`).
- **One-Tap Routing Profiles:** Apply **Data Saver Shield**, **Public Wi-Fi Guard**, **Focus Offline**, or **Reset All to Auto** in a single tap.
- **Live Traffic Guard:** Inspect real-time routed and blocked packets per app.

## Download the APK via GitHub Actions

1. Open the **Actions** tab in this GitHub repository.
2. Select the latest **Build NetSwitch APK** workflow run.
3. Under **Artifacts**, download **`NetSwitch-debug-apk`**, unzip it, and install `app-debug.apk` on your Android/Samsung device.
