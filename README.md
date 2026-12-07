<p align="center">
  <img src="assets/logo.png" width="110" alt="SpaceLens Logo" />
</p>

<h1 align="center">SpaceLens</h1>

<p align="center">
  Fast, offline Android storage analyzer and cleaner inspired by SD Maid SE. Built in Kotlin, shrunk with R8, zero ads, zero trackers.
</p>

<p align="center">
  <a href="https://github.com/arjncx-lang/SpaceLens/releases/latest"><strong>Download Latest APK (Releases)</strong></a>
</p>

---

## Why I Built This

Most Android storage cleaners and file managers are either bloated with ads, trackers, and fake "RAM boost" popups, or lock basic features like duplicate finding, orphaned app corpse cleanup, and cache automation behind paywalls. **SpaceLens** gives you all of it in one fast, offline, R8-optimized Kotlin app.

## Screenshot

<p align="center">
  <img src="assets/screenshot.png" width="320" alt="SpaceLens Dashboard" />
</p>

## What It Does

- **StorageAnalyzer**: Drill down into **Folders**, **Extensions** (`.mp4`, `.jpg`, `.pdf`, `.apk`, `.zip`, etc.), **Largest Files**, and **Hidden** (`.dot`) files with live `%` occupancy bars and thumbnails for images, videos, APKs, and PDFs.
- **CorpseFinder**: Detects orphaned `Android/data`, `Android/obb`, and `Android/media` folders left behind by uninstalled apps, plus empty folders.
- **SystemCleaner**: Scans old `.apk` installers, `.tmp`/`.log`/`.bak` files, `.thumbnails`, WhatsApp `Sent` copies, and empty folders for 1-tap cleanup.
- **AppCleaner**: Clears external app caches and `.thumbnails` instantly, trims internal caches silently via **Shizuku**, or automates `Storage & cache > Clear cache` via Accessibility Service (`Auto-Clean`).
- **Deduplicator**: Fast 3-stage duplicate finder (`size` -> `partial 4KB+4KB hash` -> `full SHA-256`) with 1-tap **Keep 1 · Select Dupes**.
- **AppControl**: Inspect User vs System app storage (`App + Data + Cache`), launch apps, open App Info, export APKs to `Download/SpaceLens_APKs/`, or uninstall.
- **Scheduler**: Optional Daily or Weekly background cleanup via `JobScheduler`.
- **File Manager UX**: Normal tap opens files directly (defaulting images to **Galleries** and remembering your **Always / Just once** choice per category); long press opens file details and multi-select actions.

## Permissions Used

- `MANAGE_EXTERNAL_STORAGE`: Full folder, dotfile, duplicate, and corpse scanning.
- `PACKAGE_USAGE_STATS`: Per-app `App + Data + Cache` breakdown via `StorageStatsManager`.
- `REQUEST_INSTALL_PACKAGES`: Launching Android's installer when tapping `.apk` files.
- `BIND_ACCESSIBILITY_SERVICE` (Optional): Automating internal cache clearing if Shizuku is not active.
- **Shizuku** (Optional): Silent `pm trim-caches` without opening Settings screens.

## Build from Source

```bash
./gradlew assembleRelease
```

Requirements: Android SDK (API 35), JDK 17+, Gradle 9.4.1+.


---

## FAQ

- **Is SpaceLens a free, open-source SD Maid SE alternative for Android?**
  Yes. SpaceLens includes a StorageAnalyzer, CorpseFinder (orphaned `Android/data`, `obb`, `media` folders), SystemCleaner, Deduplicator (3-stage SHA-256 duplicate finder), AppCleaner (external caches, Shizuku `pm trim-caches`, and Accessibility automation), AppControl (APK export & app storage breakdown), and Scheduled Cleaner in one offline Kotlin APK with zero ads.
- **Can SpaceLens show hidden `.dot` files and folder occupancy?**
  Yes. With All Files Access (`MANAGE_EXTERNAL_STORAGE`), SpaceLens scans hidden dotfiles and folders, displays exact sizes and `%` occupancy bars, and supports multi-select bulk deletion.
