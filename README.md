# IPSW Explorer

An Android file manager and Apple firmware archive explorer with selectable Material You and Microsoft Fluent Design interfaces, plus read-only APFS browsing.

## Features

- Browse device storage and navigate folders.
- Open IPSW, ZIP, 7z, RAR, TAR, GZIP, XZ, BZIP2, ISO, CPIO, IMG, IPA, APK, JAR, DEB and other formats supported by bundled 7-Zip.
- Browse APFS volumes inside supported UDIF DMG images using a native Rust reader. The reader enumerates volumes, walks directories, reads ordinary and sealed-volume files, and streams selected files to storage.
- Browse every unencrypted APFS volume discovered in a supported DMG, including multiple volumes in one container.
- Preview supported images, audio/video, PDF, property lists, SQLite databases, fonts, Mach-O headers and text/hex data after extracting them from the source image.
- Select individual APFS files or folders, copy them to app storage, open them with Android apps, or export them to `Download/IPSW_Explorer`. Folder export preserves the directory tree.
- Filter file selections by image, video, audio, document or Apple-asset type.
- Search, sort, multi-select, inspect metadata, and manage files.
- Check for new ARM64 releases from the app, review release notes, and open the official GitHub APK download link.
- Switch between two interface systems: Material You (dynamic Android colors and layered Material 3 surfaces) or Microsoft Fluent Design (Fluent blue accent, neutral panels, command bar, thin separators and tighter geometry).
- Configure system/light/dark themes, six accent palettes, list/grid layout, compact rows, hidden-file visibility and file-size labels. Interface selection and settings persist across launches.
- Use a ZArchiver-inspired file workflow with separate Files, Tools and Settings areas, clear breadcrumbs, search, filtering and contextual operations.
- Recover ZIP directory listings through the central directory when an individual entry fails CRC validation, and attempt best-effort extraction only when the recovered byte count matches the declared size.
- ARM64 Android build. Minimum Android version: Android 7.0 (API 24).

## Archive integrity

- CRC is an integrity check. A mismatched CRC means the archive entry may be damaged or incomplete; the app never silently marks such content as verified.
- For ZIP-based IPSW containers, the Java ZIP central-directory fallback can still display the archive index when 7-Zip reports errors for an individual payload.
- Best-effort ZIP extraction is accepted only when the recovered byte count matches the size recorded in the ZIP directory. A separately computed CRC32 is compared against the central-directory CRC; mismatches are reported explicitly. Recovery cannot reconstruct missing or altered bytes.
- DMG/APFS parsing still depends on the image's block structures being readable. Damaged image data may remain impossible to open even when its filename can be listed.

## APFS limits

- APFS support currently targets UDIF `.dmg` files containing an `Apple_APFS` partition. An APFS partition is decoded to an app-managed temporary cache before browsing; the cache can require free space comparable to the uncompressed partition size.
- **Encrypted APFS volumes cannot be decrypted** and are shown as locked/skipped. The reader does not bypass encryption or request device keys.
- The index is capped at 250,000 entries per scan to bound metadata use. APFS names that cannot be represented as valid UTF-8 are skipped by this initial path-based browser.
- Unsupported or damaged DMG block types, unsupported APFS structures, and unsupported file codecs can still fail. The APFS reader is read-only: it does not modify the DMG or IPSW source.
- Preview capability depends on the file type and Android's decoder support. Unsupported previews can still be exported as their original file bytes.

## Download

Open [GitHub Releases](https://github.com/AvoluProject/IPSW-Explorer/releases/latest) and download the APK asset. The release also includes `SHA256SUMS.txt`.

The APK is debug-signed for direct testing, not signed with a Play Store production key.

## Build from source

Requirements:
- JDK 17
- Android SDK platform 37.2 and Build Tools 37.0.0
- Android NDK r27c (`27.2.12479018`)
- Rust stable with target `aarch64-linux-android`
- Gradle 9.9.3

The GitHub Actions workflow builds the Rust APFS/UDIF JNI library, 7-Zip and LZFSE for ARM64, compiles the Compose application, checks the APK archive/signature/manifest, uploads an Actions artifact, and publishes the APK plus SHA-256 checksum to Releases after a successful push to `main`.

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
- Compile SDK: 37.2
- Target SDK: 34

On Android 11 and later, the app requests the broad file-management permission used by its file-manager workflow.

## Third-party components

- [DPP](https://github.com/Dil4rd/dpp) APFS and UDIF reader crates (MIT; license included in `licenses/`).
- [7-Zip](https://github.com/ip7z/7zip), archive listing and extraction.
- [LZFSE](https://github.com/lzfse/lzfse), supported Apple firmware payload decompression.
- [dd-plist](https://github.com/3breadt/dd-plist), property-list parsing.
- AndroidX Activity Compose and Material 3 libraries.
- JetBrains Compose runtime, UI and foundation libraries.

The app does not bundle Apple firmware. Users must provide images and firmware files they are entitled to access.

## Build verification

A successful workflow runs JVM regression tests for ZIP central-directory listing, unsafe-path rejection and CRC-mismatch recovery, in addition to compilation and APK structural/signature checks. It does not replace runtime testing against real APFS DMGs or testing on physical Android devices. In particular, the current release should not be described as supporting encrypted APFS volumes.
