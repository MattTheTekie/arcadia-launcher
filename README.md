# NAS Arcade

Android TV launcher project for browsing a ROM library hosted on an SMB share. Minimum Android version: 7.1 (API 25).

## Current implementation status

This repository contains the Android TV UI shell, SMB connection settings, SMB file transfer code, temporary ROM staging, and a GitHub Actions debug-APK build. **It is not yet a complete emulator product.** No RetroArch/libretro frontend or emulator core is bundled, the game catalog is currently demo data, and end-to-end gameplay/save synchronization has not been validated on hardware. The player screen deliberately reports this limitation instead of pretending to run a game.

## Build

GitHub Actions runs on pushes and pull requests. Open **Actions → Build Android APK** and download the `nas-arcade-debug-apk` artifact after a successful run.

Local requirements: JDK 17, Android SDK 34, Gradle 8.2.1. Run:

```bash
gradle --no-daemon :app:assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`.

## SMB behavior

ROM files are staged in the app cache (not permanent app storage) because common emulator cores require seekable local files. Cache is temporary and Android may clear it. The current save-sync code is a prototype and needs remote directory creation, atomic uploads, periodic checkpoints, conflict handling, and core-specific save mapping before it is safe for real sessions.

## Emulator integration still required

To deliver actual built-in RetroArch/libretro gameplay, this app needs a native libretro host (environment/video/audio/input/disk-control/save-RAM callbacks) and compatible core libraries for each ABI. RetroArch is a GPL application, not a drop-in Android SDK; any upstream-derived code and cores must be integrated with their licenses and corresponding source-distribution obligations. BIOS files and game ROMs are not included.

## Security notes

Prototype SMB credentials are stored in ordinary SharedPreferences; replace with Android Keystore-backed encryption before release. Use SMB2/SMB3 on a trusted LAN or VPN. Never expose SMB directly to the public internet.
