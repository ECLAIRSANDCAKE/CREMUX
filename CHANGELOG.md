# Changelog

All notable changes to Crémux are listed here.

## 3.0.0 - 2026-12-10

### Added
- GitHub Sync can upload an APK or a finished zip straight to a GitHub release (creates the release if the tag is new, replaces a file with the same name)
- Easter egg: tap the logo on Home three times within a second
- REAPER report showing what each decompiled file is for (screens, login, network, storage, payments, ads, libraries and more)
- Tick categories or single files, search inside files, and zip only what you ticked, including smali/Java twins
- `report.md` and `files.tsv` saved with the decompile output
- REAPER runs decompilers in parallel (switchable)
- Packages and the Ghidra zip download in parallel, with percentage, speed and time left

### Changed
- Three page transitions, chosen per screen: slide for tools, rise for chat, fade for settings, onboarding and terminal
- Softer animation curves and shorter step changes
- APKs start with Quick triage, apktool and radare2 selected; jadx is one tap away
- jadx skips resources when apktool is also running
- GitHub Sync opens on the token step without a token, and on the zip step with one

### Fixed
- Dark flash during page transitions
- REAPER now always opens on step 1
- Release workflow now has permission to upload APKs to the release

## 2.0.0 - 2026-12-02

### Added
- Antisplit: merge `.apks`, `.apkm`, `.xapk` or split APKs into one signed APK
- "Skip errors & try anyway" option when a rebuild fails
- Onboarding screens with storage and background permission setup
- Step-by-step wizard for REAPER
- Motion system with 120Hz-aware transitions, dialog animations and tap feedback
- Project website on GitHub Pages

### Changed
- Consistent corners, buttons and type across the app
- Step headers so pages no longer feel empty
- Faster APK scanning and zipping
- jadx uses up to 4 threads, depending on the phone
- GitHub Sync skips to the repository step when you are signed in, and shows workflow runs without picking files first

### Fixed
- Onboarding label spacing and card layout
- Release workflow now sets up JDK 11 for attaching APKs

## 1.0.0 - 2026-11-24

First public release.

- REAPER decompiler: jadx, apktool, radare2, Ghidra and native triage
- AI assistant that asks for approval before every command
- Rebuild & Sign
- GitHub Sync with workflow tracking and APK download
- Redesigned home, sessions, file manager, packages and command templates
