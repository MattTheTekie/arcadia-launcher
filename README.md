# NAS Arcade

Android TV game-library frontend for ROMs hosted on an SMB share. Minimum Android version: 7.1 (API 25).

## What is implemented

- Android TV library UI and SMB connection settings.
- Recursive SMB ROM discovery and system/core-ID mapping.
- SMB ROM staging in the app cache for seekable core access; the staged ROM is deleted when the player closes.
- Native libretro API host built with the Android NDK: dynamic core loading, video-frame presentation to an Android Surface, joypad input, save-RAM restore, and save-RAM export.
- SMB save-file download before play and upload when the player exits.
- Android Keystore AES-GCM encryption for the SMB password.
- CI builds the arm64 FCEUmm NES libretro core from pinned upstream source and packages it in the APK. NES games mapped to FCEUmm can use that bundled core without manual installation.
- The player offers an in-app **Download libretro core** catalog backed by the official Libretro Android buildbot. It downloads the device/app-ABI-matched ZIP, safely extracts the shared library, and installs it under the core ID expected by the frontend. The catalog includes FCEUmm, Snes9x, Gambatte, mGBA, Genesis Plus GX, PCSX ReARMed, melonDS, and Mupen64Plus-Next GLES3.
- **Import core file (.so)** remains available for compatible third-party core builds. Imported files must match the running app ABI and selected core ID.

## Build and APK

GitHub Actions builds the app and runs unit tests on pushes and pull requests. The workflow also builds FCEUmm from upstream source commit fb919fb6fa881aaa6279b765d480220579e5c606, packages the arm64 core, and uploads the APK artifact and a matching FCEUmm source archive for license compliance.

Open Actions → Build Android APK and download nas-arcade-debug-apk after a successful run. Local requirements: JDK 17, Android SDK 34, NDK 27.2.12479018, CMake 3.22.1, and Gradle 8.2.1.

Run :app:testDebugUnitTest and :app:assembleDebug with Gradle.

APK: app/build/outputs/apk/debug/app-debug.apk.

## SMB and save behavior

ROMs are staged in app cache because the current host passes a seekable local file to libretro cores. This is temporary staging, not true SMB random-access streaming. Android may clear the cache.

Save RAM files are downloaded to app-private storage before the core starts. On stop, the host copies the core's RETRO_MEMORY_SAVE_RAM region to the local save file, then NAS Arcade creates the remote Saves directory if needed and uploads the save. This is a basic SRAM sync path, not a complete save-state system: it does not yet support libretro serialization states, autosave checkpoints, conflict resolution, atomic remote replacement, or multi-device locking. A successful CI build does not substitute for testing with real NAS hardware and ROMs.

## Current emulator limitations

This is a libretro frontend host, not the full RetroArch application. The host currently implements a minimal environment callback set, software video presentation, digital joypad input, PCM audio delivery through Android AudioTrack, and save-RAM handling. The audio path is basic and has not been tuned or validated across cores. Advanced libretro environment interfaces/options, disk control, shader/rendering pipelines, analog input, and performance tuning are not yet complete. The bundled FCEUmm core is arm64 only. Downloaded cores are selected for the running app ABI from the official Android buildbot; not every upstream core exists for every ABI. The downloader is an official buildbot integration, not a guarantee that every selected core works with every ROM or that BIOS requirements are satisfied. The project has not yet been validated end-to-end on an Android TV device.

BIOS files and game ROMs are not included.

## Licensing

The libretro API header is MIT-licensed. The bundled FCEUmm core is GPL-licensed; its upstream source is available at https://github.com/libretro/libretro-fceumm and the exact source revision is pinned in the workflow. Its license text is packaged at app/src/main/assets/licenses/FCEUMM-COPYING.txt. Check each additional core's license and source-distribution requirements before bundling it.

## Security

SMB passwords are encrypted with AES-GCM using a non-exportable Android Keystore key. Use SMB2/SMB3 on a trusted LAN or VPN. Never expose SMB directly to the public internet.
