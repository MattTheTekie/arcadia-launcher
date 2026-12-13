# NAS Arcade

Android TV game-library frontend for ROMs hosted on an SMB share. Version 0.13.1 • Minimum Android version: 7.1 (API 25).

## What is implemented

- Android TV library UI and SMB connection settings.
- Recursive SMB ROM discovery and system/core-ID mapping.
- SMB ROM staging in the app cache for seekable core access; the staged ROM is deleted when the player closes.
- Native libretro API host built with the Android NDK: dynamic core loading, video-frame presentation to an Android Surface, joypad input, save-RAM restore, and save-RAM export.
- SMB save-file download before play and upload when the player exits.
- Libretro serialized save states with five manual slots and an automatic resume state. SMB-backed games sync the automatic state and manual slots to the adjacent `Saves` folder; a core must export the libretro serialization API for states to work.
- Local OpenGL ES 2 CRT scanline shader with Off/Light/Medium/Heavy presets and a software fallback for devices where EGL shader setup is unavailable.
- Local Wi-Fi multiplayer controller server: up to three additional Android phones can pair to the TV player with a six-digit PIN and send independent libretro joypad ports. Phones can use the touch controller or forward a Bluetooth gamepad connected to the phone. Digital buttons and analog sticks are supported. No browser player, cloud relay, WebRTC, or game-video streaming is involved.
- RomM library integration using a Client API Token: browse the RomM ROM catalogue and download the selected ROM directly to local app cache before emulation. ZIP ROM archives are extracted locally with path-traversal and expanded-size limits; multi-file CUE/M3U bundles keep their companion tracks together. RomM's device-sync API registers NAS Arcade as a device, negotiates SRAM saves, uploads/downloads versions, preserves conflicting local SRAM copies as archive saves, and completes the sync session. Five manual save-state slots and automatic resume states are supported locally; RomM snapshot/channel state-bank synchronization is not yet implemented. RomM tokens and SMB passwords are encrypted with separate Android Keystore AES-GCM keys.
- CI builds the arm64 FCEUmm NES libretro core from pinned upstream source and packages it in the APK. NES games mapped to FCEUmm can use that bundled core without manual installation.
- The player offers an in-app **Download libretro core** catalog backed by the official Libretro Android buildbot. It downloads the device/app-ABI-matched ZIP, safely extracts the shared library, and installs it under the core ID expected by the frontend. The catalog includes FCEUmm, Snes9x, Gambatte, mGBA, Genesis Plus GX, PCSX ReARMed, and melonDS.
- Flashpoint catalogue entries are downloaded into app-private storage and handed to the official **native Ruffle Android app** using Android's content-URI intent. The WebView/CDN Flash player is no longer used. Install the official Ruffle app (package `rs.ruffle`) separately; it requires Android 8.0/API 26 or newer. Ruffle's Android app is an early-stage standalone application, not an embeddable library, and its upstream project still lists gamepad support as unfinished.
- Nintendo DS offers **melonDS (libretro)** and, when detected as installed, **DraStic (external app)** in the per-game emulator selector. DraStic is launched as an Android app and is not downloaded or loaded as a libretro shared library.
- **Import core file (.so)** remains available for compatible third-party core builds. Imported files must match the running app ABI and selected core ID.
- The player includes a multi-select **Import BIOS / Firmware** action that copies user-supplied firmware into the private system directory used by libretro cores. BIOS files are never bundled.

## Build and APK

GitHub Actions builds the app and runs unit tests on pushes and pull requests. The workflow also builds FCEUmm from upstream source commit fb919fb6fa881aaa6279b765d480220579e5c606, packages the arm64 core, and uploads the APK artifact and a matching FCEUmm source archive for license compliance.

Open Actions → Build Android APK and download nas-arcade-debug-apk after a successful run. Local requirements: JDK 17, Android SDK 34, NDK 27.2.12479018, CMake 3.22.1, and Gradle 8.2.1.

Run :app:testDebugUnitTest and :app:assembleDebug with Gradle.

APK: app/build/outputs/apk/debug/app-debug.apk.

## RomM integration

Configure the RomM base URL (for example, `http://romm.local:3000`) and a Client API Token with ROM read access. NAS Arcade reads the RomM ROM catalogue through its REST API, identifies common systems from platform metadata when archive filenames are generic, and downloads the selected ROM to local cache for the libretro core. It does not use RomM's browser player or any browser-based streaming. RomM SRAM sync uses the documented device-sync negotiate/upload/download flow. The token needs ROM-read, device-read/write, and asset-read/write scopes. On an SRAM sync conflict, NAS Arcade keeps the local copy as an un-slotted archival save and downloads the server version into the active slot. Manual and automatic save states are core-specific local files and are not uploaded to RomM yet; RomM's separate snapshot/state-bank API is a remaining integration task. RomM API versions and per-user permission settings vary, so a 401/403 is shown as a sync failure while the ROM remains playable locally.

## Local multiplayer

Start a game on the TV and choose **Pair Phone Controllers**. On each phone, install/open NAS Arcade, choose **Phone Controller**, and enter the TV's local IPv4 address and the six-digit PIN shown by the TV. Phones must be on the same trusted LAN. The TV accepts up to three extra controller connections on TCP port 45821; each connection maps to libretro input port 1, 2, or 3. The TV's own controller remains port 0. Pairing is PIN-protected with failed-attempt rate limiting, but the local controller protocol is not encrypted, so use it only on a trusted private network.

## CRT filter

The video output uses a local OpenGL ES 2 fragment shader to darken alternating output rows. Off, Light, Medium, and Heavy presets control scanline strength. This is a basic CRT scanline shader, not a complete RetroArch-compatible shader preset/chain system; GLSL/Slang preset import, curvature, bloom, phosphor masks, and per-game shader profiles are not yet implemented.

## SMB and save behavior

ROMs are staged in app cache because the current host passes a seekable local file to libretro cores. This is temporary staging, not true SMB random-access streaming. Android may clear the cache.

Save RAM files are downloaded to app-private storage before the core starts. On stop, the host copies the core's RETRO_MEMORY_SAVE_RAM region to the local save file, then NAS Arcade creates the remote Saves directory if needed, uploads to a temporary sibling file, and renames it into place so interrupted transfers do not leave a truncated save. SMB save synchronization is a basic SRAM and libretro serialization sync path. The player writes an automatic state when stopping and supports five manual state slots. State files are written atomically locally; SMB upload is best-effort and does not yet include conflict resolution or multi-device locking. RomM-backed games sync SRAM through RomM's device-sync negotiate/upload/download endpoints; local SRAM conflicts are retained as archival copies before the server version is applied. Manual and automatic libretro save states for RomM-backed games remain in app-private local storage. RomM's separate channel/snapshot state-bank API is not yet integrated. A successful CI build does not substitute for testing with real NAS hardware and ROMs.

## Current emulator limitations

This is a libretro frontend host, not the full RetroArch application. The host currently implements a minimal environment callback set, software video presentation with a local GLES2 scanline pass, digital and analog joypad input, PCM audio delivery through Android AudioTrack, save-RAM handling, and optional libretro serialization states. The audio path is basic and has not been tuned or validated across cores. The host reports digital/analog joypad capability, supports joypad bitmask polling, provides log and language callbacks, and accepts legacy and v2 core-option definitions using their defaults. There is not yet a frontend UI for editing core options. Disk control, general GLSL/Slang shader preset chains, rumble, light guns, and performance tuning are not yet complete. The built-in CRT shader only supports the current software-framebuffer output path; cores that request a hardware-rendering context are not yet supported. The bundled FCEUmm core is arm64 only. Downloaded cores are selected for the running app ABI from the official Android buildbot; not every upstream core exists for every ABI. The downloader is an official buildbot integration, not a guarantee that every selected core works with every ROM or that BIOS requirements are satisfied. The project has not yet been validated end-to-end on Android TV hardware or tested with multiple physical phones on a real LAN.

BIOS files and game ROMs are not included.

## Licensing

The libretro API header is MIT-licensed. The bundled FCEUmm core is GPL-licensed; its upstream source is available at https://github.com/libretro/libretro-fceumm and the exact source revision is pinned in the workflow. Its license text is packaged at app/src/main/assets/licenses/FCEUMM-COPYING.txt. Check each additional core's license and source-distribution requirements before bundling it.

## Security

SMB passwords are encrypted with AES-GCM using a non-exportable Android Keystore key. Use SMB2/SMB3 on a trusted LAN or VPN. Never expose SMB directly to the public internet.
