# SnoekieLauncher v2.1 - iOS 16 style

A reconstructed, dependency-free Android launcher (plain Android SDK, one Java file) restyled in the iOS 26 "Liquid Glass" look.

## What's new in v2
- **Glass UI**: translucent panels with a soft sheen and light rim on the clock card, search pill and Dock, drawn over your system wallpaper.
- **iOS-style icons**: every icon is re-rendered as a rounded squircle, whatever shape the app ships (adaptive icons are re-masked, old icons get a light tile).
- **Paged home screen** with swipe-to-snap pages and page dots, plus a big clock/date card and an iOS-style battery glyph (green when charging, red when low).
- **Dock** (up to 4 apps) with sensible defaults (Phone, Messages, Browser, Camera when available).
- **Long-press an app**: Add to / Remove from Dock, App Info, Uninstall. Dock choices are saved.
- **Search pill**: opens a results grid, blurs the wallpaper behind it on Android 12+, Enter launches the top result.
- Press-and-spring animation on icons, zoom-in app launch.
- **Long-press empty space**: switch between the system wallpaper and a built-in Aurora gradient background, or reset the Dock.
- Auto-refreshes when apps are installed/removed. Home button returns to page 1 / closes search.
- Portrait only, edge-to-edge, 12h/24h clock follows system.

## Build
1. Open this folder in Android Studio and let Gradle sync (compileSdk 35, minSdk 23).
2. Build and install the APK.
3. Settings > Apps > Default apps > Home app > SnoekieLauncher.

## Notes
- Not compiled or tested by the author of this package; build it and report any errors.
- Glass is a translucent look, not a live blur of whatever is behind each panel (Android doesn't allow that to ordinary apps). Window blur is only used while searching, on Android 12+ devices that allow it.
- Apps in the Dock are not repeated on the home pages.


## iOS 16-inspired appearance update

This source update adds a classic iOS 16-inspired frosted surface preset by default,
a calmer blue/purple optional Aurora background, and a home-screen menu toggle
between the classic preset and the original Liquid Glass look.

This remains an Android launcher. It does not include Apple's proprietary iOS
source, system apps, or exact copyrighted Apple assets.

### Build the debug APK

The repository includes a GitHub Actions workflow. Upload/push this source project
to a GitHub repository, open **Actions**, run **Build debug APK**, then download
the `SnoekieLauncher-v2-debug` artifact from the completed workflow.

## v2.2
Built-in swirl wallpaper (default), calendar + battery widgets, folders (long-press an app > Add to Folder),
App Library page (last page), and a cosmetic lock-screen overlay (long-press empty space > Preview Lock Screen).
The real Android lock screen, Control Center and Settings cannot be replaced by a launcher app.
