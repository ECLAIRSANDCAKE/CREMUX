# Changelog

## Unreleased
- Three page transitions chosen per screen (slide for tools, rise for chat, fade for settings/onboarding/terminal) with softer curves and per-tier timings; step changes inside a screen are shorter with less dead time
- Page transitions no longer flash the dark backdrop: the screen underneath stays opaque while the new one slides in, and each window is painted with its real theme colour from the first frame
- REAPER: report of what each decompiled file is for (screens, layouts, text, login/sign-up, network, storage, payments, security, services, ads, libraries), tick categories or single files, search inside files, zip only the ticked files (with their smali/Java twins); report.md and files.tsv are saved with the output
- REAPER: an APK now starts with Quick triage + apktool + radare2 selected; jadx is one tap away; tools run at the same time (switch) and jadx skips resources when apktool is also running
- REAPER always opens on step 1
- Tool installer: packages and the Ghidra zip download in parallel, with percentage, speed and time left in the app dialog
- GitHub Sync opens on the token step when there is no token, and on the zip step when there is one
- Motion system: 120Hz-aware window transitions, dialog animations, tap feedback and wizard steps; shorter, lighter variants on 60Hz devices

## 1.0.0
First public release.
- REAPER decompiler: jadx, apktool, radare2, Ghidra, native triage
- AI assistant with approval for every command
- Rebuild & Sign
- GitHub Sync with workflow tracking and APK download
- Redesigned home, sessions, file manager, packages and command templates
