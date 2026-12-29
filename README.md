# IPSW Explorer

An Android file manager and firmware archive explorer focused on IPSW files and the formats commonly found inside Apple firmware packages.

## Features

- Browse device storage and navigate folders.
- Open and inspect IPSW, ZIP, 7z, RAR, TAR, GZIP, XZ, BZIP2, ISO, CPIO, DMG, IMG, IPA, APK, JAR, DEB and related archive formats supported by the bundled 7-Zip engine.
- List archive entries, search files, sort, select, extract and manage files.
- Filter folders and readable archives by image, video, audio, document, or Apple-asset type; review the matching paths, unselect anything you do not need, then export the selected files.
- Preview supported property lists, SQLite databases, Mach-O headers, fonts, CAF audio and Apple asset catalogs.
- Inspect file bytes with a paged hexadecimal viewer.
- Decode supported LZFSE and LZSS payloads.
- ARM64 Android build. Minimum Android version: Android 7.0 (API 24).

> Format support depends on the actual compression/container variant. APFS-formatted DMGs are not yet browsable as filesystems in this build; recognizing a DMG container is not the same as reading its APFS volume. Encrypted, damaged, or unsupported payloads may not be readable.

## Download

Open [GitHub Releases](https://github.com/AvoluProject/IPSW-Explorer/releases/latest) and download the APK asset. The release also includes `SHA256SUMS.txt`.

The APK is currently distributed as a debug-signed build for direct testing. It is not a Play Store production signing key.

## Build from source

Requirements:
- JDK 17
- Android SDK
- Android NDK r27c (`27.2.12479018`)
- Gradle 8.7

The GitHub Actions workflow builds the ARM64 7-Zip and LZFSE command-line engines, compiles the Android app, checks the APK archive/signature/manifest, uploads an Actions artifact, and publishes the APK plus SHA-256 checksum to Releases after a successful push to `main`.

Run locally:

```bash
gradle --no-daemon clean testDebugUnitTest assembleDebug
```

Output:

```
app/build/outputs/apk/debug/app-debug.apk
```

## Compatibility

- ABI: `arm64-v8a`
- Minimum SDK: 24
- Target SDK: 34

This project uses Android's storage integration as implemented in the app. Access to shared storage may require granting the relevant Android system permission.

## Third-party components

- [7-Zip](https://github.com/ip7z/7zip), used for archive listing and extraction.
- [LZFSE](https://github.com/lzfse/lzfse), used for supported Apple firmware payload decompression.
- [dd-plist](https://github.com/3breadt/dd-plist), used for property-list parsing.
- AndroidX Core.

See upstream repositories for their respective licenses and notices. The app does not include Apple firmware files; users must provide files they are entitled to access.

## Build verification

A successful workflow confirms compilation and APK structural/signature checks. It does not replace runtime testing on physical Android devices or guarantee every firmware archive variant is supported.
