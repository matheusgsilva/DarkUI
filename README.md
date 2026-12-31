# DarkUI

DarkUI is an Android/Samsung utility that automatically creates a single **Dark**
appearance for every launchable app on the phone, builds a standard Android icon-pack
APK on-device, signs it, and opens Samsung Theme Park so the generated pack can be
applied to One UI Home.

## Dark rendering

Two rules (`IosDarkRenderer`):

| Icon | Result |
|---|---|
| White or light gray background (Chrome, Gmail, Samsung Camera) | The background turns dark; black turns white, and the logo is darkened |
| Any other icon (WhatsApp, Bible, games), photos and already dark ones included (Netflix, Steam) | Only darkened, as a whole |

The new background is close to the iOS one, `#2E2E2E` to `#222222` (iOS ends darker, and
the icon would melt into a black wallpaper). The outline is always the
icon shape of the phone, so on a Galaxy it is the One UI one. Small symbols are
enlarged, because Android draws them smaller than the iPhone does.

## Icon-pack pipeline

- Scans launchable apps without requesting `QUERY_ALL_PACKAGES`.
- Generates/caches Dark icons by package, version, and renderer version.
- Uses a precompiled icon-pack template containing **1024 distinct resource slots**.
- Rewrites only the PNG slot payloads and dynamic `assets/appfilter.xml` mapping.
- Preserves 4-byte alignment for uncompressed APK entries during the rewrite.
- Signs the generated APK with an RSA key stored in Android Keystore.
- Verifies the resulting APK signature before offering it for installation.
- Opens Samsung Theme Park for the final One UI application step.

Samsung does not expose a public API for silently applying third-party icon packs to
One UI Home, so Android installation confirmation and the Theme Park apply step remain
user-controlled.

## Build

The project is pinned to Android Gradle Plugin 8.13.2 / Gradle 8.13 / JDK 17 and
compileSdk 36.

```bash
gradle clean
gradle :app:assembleDebug
gradle :app:testDebugUnitTest
gradle :app:lintDebug
```

## Automated checks

GitHub Actions performs all of the following:

1. builds the icon-pack template;
2. verifies that all 1024 PNG slots exist and are byte-distinct (preventing AAPT
   resource deduplication);
3. builds Debug and Release main APKs;
4. checks that the template APK is embedded in the main app;
5. runs the renderer tests;
6. runs Android lint.

## Samsung flow

1. Open DarkUI. Apps are scanned and Dark icons are generated automatically.
2. Review the before/after previews.
3. Tap **Gerar e instalar ícones Dark**.
4. The first time, allow "Install unknown apps" for DarkUI and confirm installation
   of **DarkUI Generated**.
5. Open Theme Park.
6. Icons → Create new → Iconpack → Third party icon packs → **DarkUI Generated**.
7. Save/apply the Theme Park icon theme.

About once an hour DarkUI looks for apps that are not in the installed pack and shows a
notification. Tapping it rebuilds and updates the pack; then apply it again in Theme Park.
