# Valorance Vista

A minimalist, widget-first Android launcher built in Kotlin and Jetpack Compose Material 3.

Vista turns your home screen into a calm, personal instrument panel — blending live Android widgets, a curved week rail, inline search-first app launching, background-adaptive colors, and optional full-screen edge gestures (including HyperOS navigation bar hiding).

**Website:** [valorance.net/vista](https://valorance.net/vista/)

## Highlights (v1.0)

- **Widget-first home screen:** Host live Android widgets (mail, tasks, calendar, or any installed widget) with optional background blending so they sit directly on your wallpaper.
- **Interactive drag-to-resize widgets:** Long-press any widget (optional toggle in *Home settings*) to reveal a Lawnchair-style resize frame — drag top/bottom handles to expand or contract height live, drag left/right handles to snap between **Half width** (side-by-side 2-column pairing) and **Full width**, or reorder directly from the frame.
- **Curved week rail & clock:** DM Serif Display clock (opens Clock), next-alarm indicator (opens Alarms), and a 7-day interactive week curve.
- **Background & color customization:** Use your system wallpaper or choose any image from your device with adjustable shade. Colors automatically adapt to your wallpaper/image, or switch to manual swatches and custom Hue/Saturation sliders.
- **Search-first inline app drawer:** No icon clutter — scroll smoothly down past your widgets into the inline search bar (or tap **All** to browse).
- **Optional full-screen edge gestures:** Accessibility-based gesture overlays designed for devices (like HyperOS) that block third-party launchers from native gestures:
  - **Left edge:** Back (elastic bezel wave)
  - **Right edge:** Browser Forward (`Vivaldi`, `Chrome`, `Brave`, `Edge`, `Firefox`, `Opera`, `Samsung Internet`)
  - **Bottom center:** Quick swipe up for Home, slow drag up with animated card preview for Recents
  - **Bottom bar horizontal swipe:** Cycle through open/recent apps in RAM (keyboards/IMEs excluded automatically)
- **Zero internet permission:** Vista runs 100% locally with no analytics, tracking, or network access.

## Build from source

Requirements: JDK 17/21, Gradle 8.11+, Android SDK 36 (build-tools 36.0.0).

```bash
ONLINE=1 bash build.sh
```

`build.sh` generates a local signing keystore (`preview.p12` + `.preview-pass`, both gitignored), compiles the release APK, zipaligns, signs with APK Signature Scheme v3, and runs `verify.sh`.

## Optional ADB / Shizuku enhancements

Vista works without ADB or root. On HyperOS / Xiaomi devices where the OS forces 3-button navigation on third-party launchers:

```bash
# Let Vista keep the HyperOS navigation bar hidden automatically on resume
adb shell pm grant app.valorance.vista.preview android.permission.WRITE_SECURE_SETTINGS

# Seed bottom-bar app switching from active/recent apps in RAM immediately
adb shell cmd appops set app.valorance.vista.preview GET_USAGE_STATS allow
```

## Privacy & Security

See [SECURITY.md](SECURITY.md). Vista requests **no `INTERNET` permission** and stores all preferences locally on-device.

## License

Fonts: DM Serif Display and Manrope (licenses in `src/main/assets/licenses/`).
